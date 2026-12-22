//! Windows Media Foundation 硬件编码（NVENC / Intel Quick Sync / AMD AMF 都以硬件 MFT 形式提供）。
//!
//! * 低延迟模式、无 B 帧、超长 GOP（只在需要时插入关键帧）；
//! * 硬件 MFT 通常是异步的，这里用事件轮询把它变成"一进一出"的同步调用；
//! * 画面的两种来路：
//!   * **GPU 零拷贝**（[`GpuInput`]）：采集的纹理在同一个 D3D11 设备上用视频处理器（`ID3D11VideoProcessor`）
//!     缩放、旋转、转成 NV12，`MFCreateDXGISurfaceBuffer` 包起来直接交给编码器（`IMFDXGIDeviceManager` 共用设备）。
//!     只用和采集同一块显卡上的编码器（双显卡的笔记本上另一块显卡的编码器拿不到这个设备的纹理）；
//!   * **内存**：BGRA 直接转换进 MF 缓冲区（NV12），编码器自己再传到显卡上。

use std::mem::ManuallyDrop;
use std::sync::OnceLock;
use std::time::{Duration, Instant};

use airhand_proto::session::{Codec, EncoderInfo};
use anyhow::{Context, Result, anyhow, bail};
use windows::Win32::Foundation::{RECT, SIZE};
use windows::Win32::Graphics::Direct3D11::*;
use windows::Win32::Graphics::Dxgi::Common::*;
use windows::Win32::Graphics::Dxgi::{CreateDXGIFactory1, IDXGIAdapter1, IDXGIFactory1};
use windows::Win32::Media::MediaFoundation::*;
use windows::Win32::System::Com::{COINIT_MULTITHREADED, CoInitializeEx, CoTaskMemFree};
use windows::Win32::System::Variant::VARIANT;
use windows::core::{GUID, Interface, PWSTR};
use yuvutils_rs::{YuvBiPlanarImageMut, YuvConversionMode, YuvRange, YuvStandardMatrix};

use super::{
    EncodedFrame, EncoderDetails, LtrControl, LtrReport, VideoEncoder, annexb_nal_types,
};
use crate::host::capture::{D3dSource, GpuFrame, create_device, with_high_performance_gpu};

fn subtype(c: Codec) -> GUID {
    match c {
        // 不认识的格式不会走到这里：Encoder::new 只用认识的格式
        Codec::H264 | Codec::Unknown(_) => MFVideoFormat_H264,
        Codec::H265 => MFVideoFormat_HEVC,
        Codec::AV1 => MFVideoFormat_AV1,
    }
}

/// mfplat.dll 是延迟加载的：先确认系统里有它（Windows N 版可能没有），否则调用会直接崩溃。
fn mf_available() -> bool {
    use windows::Win32::System::LibraryLoader::{LOAD_LIBRARY_SEARCH_SYSTEM32, LoadLibraryExW};
    static OK: OnceLock<bool> = OnceLock::new();
    *OK.get_or_init(|| unsafe {
        LoadLibraryExW(
            windows::core::w!("mfplat.dll"),
            None,
            LOAD_LIBRARY_SEARCH_SYSTEM32,
        )
        .is_ok()
    })
}

fn ensure_init() -> Result<()> {
    static MF: OnceLock<bool> = OnceLock::new();
    if !mf_available() {
        bail!("Media Foundation (mfplat.dll) is missing");
    }
    unsafe {
        // 每个线程都需要初始化 COM（重复调用是安全的）
        let _ = CoInitializeEx(None, COINIT_MULTITHREADED);
    }
    if *MF.get_or_init(|| unsafe { MFStartup(MF_VERSION, MFSTARTUP_LITE).is_ok() }) {
        Ok(())
    } else {
        bail!("MFStartup failed")
    }
}

fn enum_hardware(codec: Codec) -> Vec<IMFActivate> {
    if ensure_init().is_err() {
        return Vec::new();
    }
    let output = MFT_REGISTER_TYPE_INFO {
        guidMajorType: MFMediaType_Video,
        guidSubtype: subtype(codec),
    };
    let mut pp: *mut Option<IMFActivate> = std::ptr::null_mut();
    let mut n = 0u32;
    unsafe {
        if MFTEnumEx(
            MFT_CATEGORY_VIDEO_ENCODER,
            MFT_ENUM_FLAG_HARDWARE | MFT_ENUM_FLAG_SORTANDFILTER,
            None,
            Some(&output),
            &mut pp,
            &mut n,
        )
        .is_err()
            || pp.is_null()
        {
            return Vec::new();
        }
        let list = std::slice::from_raw_parts_mut(pp, n as usize)
            .iter_mut()
            .filter_map(Option::take)
            .collect();
        CoTaskMemFree(Some(pp as *const _));
        list
    }
}

/// 硬件编码器能力实测探测超时：放宽至 8s，避免笔记本混合显卡模式下独显休眠冷唤醒
/// （首次 D3D11CreateDevice / 激活 NVENC AV1 MFT / 试编关键帧）误触发超时导致永久漏判 AV1。
const HARDWARE_PROBE_TIMEOUT: Duration = Duration::from_secs(8);

/// 枚举指定编码格式的硬件 MFT；若默认偏好下未列举出任何 NVIDIA 候选（常见于混合显卡核显默认），
/// 在当前线程临时切换高性能显卡偏好后补枚举并按 `(name, luid)` 去重。
fn enum_hardware_for_probe(codec: Codec) -> Vec<IMFActivate> {
    let mut list = enum_hardware(codec);
    let has_nvidia = list.iter().any(|a| {
        let name = friendly_name(a);
        let luid = unsafe { a.GetUINT64(&MFT_ENUM_ADAPTER_LUID) }.ok();
        let vid = luid.and_then(find_adapter_by_luid).map(|(_, v)| v);
        classify_vendor(&name, vid) == GpuVendor::Nvidia
    });
    if !has_nvidia {
        let hp_list = with_high_performance_gpu(|| enum_hardware(codec));
        for act in hp_list {
            let name = friendly_name(&act);
            let luid = unsafe { act.GetUINT64(&MFT_ENUM_ADAPTER_LUID) }.ok();
            let dup = list.iter().any(|existing| {
                friendly_name(existing) == name
                    && unsafe { existing.GetUINT64(&MFT_ENUM_ADAPTER_LUID) }.ok() == luid
            });
            if !dup {
                list.push(act);
            }
        }
    }
    list
}

/// 在独立线程执行探测并在超时后立即返回 `None`，避免主流程或启动探测被异常驱动永久阻塞。
fn run_with_timeout<T: Send + 'static>(
    timeout: Duration,
    f: impl FnOnce() -> T + Send + 'static,
) -> Option<T> {
    let (tx, rx) = std::sync::mpsc::channel();
    std::thread::Builder::new()
        .name("airhand-enc-probe".into())
        .spawn(move || {
            let _ = tx.send(f());
        })
        .ok()?;
    rx.recv_timeout(timeout).ok()
}

pub fn has_hardware(codec: Codec) -> bool {
    let list = enum_hardware_for_probe(codec);
    if list.is_empty() {
        tracing::warn!(
            ?codec,
            "no hardware encoder MFT enumerated (including high-performance GPU preference)"
        );
        return false;
    }
    let candidate_names: Vec<String> = list.iter().map(friendly_name).collect();
    match codec {
        Codec::H264 => true,
        // 对 HEVC / AV1 启动前做带 8s 超时的实际建编码器/试编码探测：
        // 拦截驱动假列举（如仅支持 AV1 解码的核显或异常阻塞的 MFT），
        // 探测失败或超时时输出详细日志并返回 false，由 available_codecs() 自动回退 H.265 / H.264。
        Codec::H265 | Codec::AV1 | Codec::Unknown(_) => {
            let started = Instant::now();
            match run_with_timeout(HARDWARE_PROBE_TIMEOUT, move || {
                MfEncoder::open_probe(codec, 640, 360, 30, 2000).map(|e| e.info.name.clone())
            }) {
                Some(Ok(name)) => {
                    tracing::info!(
                        ?codec,
                        encoder = %name,
                        elapsed_ms = started.elapsed().as_millis() as u64,
                        candidates = ?candidate_names,
                        "hardware encoder probe succeeded"
                    );
                    true
                }
                Some(Err(e)) => {
                    tracing::warn!(
                        ?codec,
                        elapsed_ms = started.elapsed().as_millis() as u64,
                        candidates = ?candidate_names,
                        error = %format!("{e:#}"),
                        "hardware encoder probe failed across all candidates; falling back"
                    );
                    false
                }
                None => {
                    tracing::warn!(
                        ?codec,
                        timeout_ms = HARDWARE_PROBE_TIMEOUT.as_millis() as u64,
                        candidates = ?candidate_names,
                        "hardware encoder probe timed out; falling back"
                    );
                    false
                }
            }
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
enum GpuVendor {
    Nvidia,
    Amd,
    Intel,
    Other,
}

impl GpuVendor {
    fn label(self) -> &'static str {
        match self {
            Self::Nvidia => "Nvidia",
            Self::Amd => "Amd",
            Self::Intel => "Intel",
            Self::Other => "Other",
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
enum EncoderPath {
    ZeroCopy,
    CrossGpu,
    CpuMem,
}

impl EncoderPath {
    fn label(self) -> &'static str {
        match self {
            Self::ZeroCopy => "zero_copy",
            Self::CrossGpu => "cross_gpu",
            Self::CpuMem => "cpu_mem",
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
enum EncoderPrefer {
    Auto,
    Nvidia,
    Intel,
    Amd,
}

fn parse_encoder_prefer(raw: Option<&str>) -> EncoderPrefer {
    match raw.map(str::trim).map(str::to_ascii_lowercase).as_deref() {
        Some("nvidia") => EncoderPrefer::Nvidia,
        Some("intel") => EncoderPrefer::Intel,
        Some("amd") => EncoderPrefer::Amd,
        _ => EncoderPrefer::Auto,
    }
}

fn encoder_prefer() -> EncoderPrefer {
    let raw = std::env::var("AIRHAND_ENCODER_PREFER").ok();
    parse_encoder_prefer(raw.as_deref())
}

fn vendor_from_id(id: u32) -> GpuVendor {
    match id {
        0x10DE => GpuVendor::Nvidia,
        0x1002 => GpuVendor::Amd,
        0x8086 => GpuVendor::Intel,
        _ => GpuVendor::Other,
    }
}

fn classify_vendor(name: &str, vendor_id: Option<u32>) -> GpuVendor {
    if let Some(id) = vendor_id {
        let v = vendor_from_id(id);
        if v != GpuVendor::Other {
            return v;
        }
    }
    let lower = name.to_ascii_lowercase();
    if lower.contains("nvidia") || lower.contains("nvenc") {
        GpuVendor::Nvidia
    } else if lower.contains("amd") || lower.contains("radeon") || lower.contains("amf") {
        GpuVendor::Amd
    } else if lower.contains("intel") || lower.contains("quick sync") || lower.contains("qsv") {
        GpuVendor::Intel
    } else {
        GpuVendor::Other
    }
}

fn find_adapter_by_luid(target_luid: u64) -> Option<(IDXGIAdapter1, u32)> {
    unsafe {
        let factory: IDXGIFactory1 = CreateDXGIFactory1().ok()?;
        let mut i = 0;
        while let Ok(adapter) = factory.EnumAdapters1(i) {
            i += 1;
            let Ok(desc) = adapter.GetDesc1() else {
                continue;
            };
            let l = desc.AdapterLuid;
            let luid = ((l.HighPart as u32 as u64) << 32) | l.LowPart as u64;
            if luid == target_luid {
                return Some((adapter, desc.VendorId));
            }
        }
    }
    None
}

fn find_adapter_by_vendor(target: GpuVendor) -> Option<(IDXGIAdapter1, u32)> {
    if target == GpuVendor::Other {
        return None;
    }
    unsafe {
        let factory: IDXGIFactory1 = CreateDXGIFactory1().ok()?;
        let mut i = 0;
        while let Ok(adapter) = factory.EnumAdapters1(i) {
            i += 1;
            let Ok(desc) = adapter.GetDesc1() else {
                continue;
            };
            if vendor_from_id(desc.VendorId) == target {
                return Some((adapter, desc.VendorId));
            }
        }
    }
    None
}

fn maybe_high_perf<T>(vendor: GpuVendor, f: impl FnOnce() -> T) -> T {
    if vendor == GpuVendor::Nvidia {
        with_high_performance_gpu(f)
    } else {
        f()
    }
}

fn quality_vs_speed(vendor: GpuVendor) -> u32 {
    match vendor {
        GpuVendor::Amd | GpuVendor::Nvidia => 0,
        GpuVendor::Intel => 15,
        GpuVendor::Other => 25,
    }
}

unsafe fn set_rate_control(api: &ICodecAPI, vendor: GpuVendor) -> &'static str {
    let candidates: &[(eAVEncCommonRateControlMode, &'static str)] = match vendor {
        // AMD AMF 不兼容 LowDelayVBR（触发 0x4 并退化为固定填充 CBR）
        GpuVendor::Amd => &[
            (
                eAVEncCommonRateControlMode_PeakConstrainedVBR,
                "PeakConstrainedVBR",
            ),
            (
                eAVEncCommonRateControlMode_UnconstrainedVBR,
                "UnconstrainedVBR",
            ),
            (eAVEncCommonRateControlMode_CBR, "CBR"),
        ],
        GpuVendor::Intel | GpuVendor::Nvidia | GpuVendor::Other => &[
            (eAVEncCommonRateControlMode_LowDelayVBR, "LowDelayVBR"),
            (
                eAVEncCommonRateControlMode_PeakConstrainedVBR,
                "PeakConstrainedVBR",
            ),
            (eAVEncCommonRateControlMode_CBR, "CBR"),
        ],
    };
    for &(mode, label) in candidates {
        if unsafe {
            api.SetValue(
                &CODECAPI_AVEncCommonRateControlMode,
                &VARIANT::from(mode.0 as u32),
            )
        }
        .is_ok()
        {
            return label;
        }
    }
    "default"
}

fn max_bitrate(bps: u32, vendor: GpuVendor) -> u32 {
    match vendor {
        GpuVendor::Amd => bps.saturating_mul(6) / 5,
        GpuVendor::Intel | GpuVendor::Nvidia | GpuVendor::Other => bps.saturating_mul(3) / 2,
    }
}

fn rank_candidate(
    prefer: EncoderPrefer,
    gpu_pref: crate::config::EncoderGpuPreference,
    vendor: GpuVendor,
    same_gpu: bool,
    idx: usize,
) -> (u8, bool, u8, usize) {
    if prefer != EncoderPrefer::Auto {
        let prefer_tier = match prefer {
            EncoderPrefer::Auto => 0,
            EncoderPrefer::Nvidia => u8::from(vendor != GpuVendor::Nvidia),
            EncoderPrefer::Intel => u8::from(vendor != GpuVendor::Intel),
            EncoderPrefer::Amd => u8::from(vendor != GpuVendor::Amd),
        };
        let vendor_rank = match vendor {
            GpuVendor::Nvidia => 0,
            GpuVendor::Intel => 1,
            GpuVendor::Amd => 2,
            GpuVendor::Other => 3,
        };
        return (prefer_tier, !same_gpu, vendor_rank, idx);
    }
    match gpu_pref {
        crate::config::EncoderGpuPreference::Auto => {
            let vendor_rank = match vendor {
                GpuVendor::Nvidia => 0,
                GpuVendor::Intel => 1,
                GpuVendor::Amd => 2,
                GpuVendor::Other => 3,
            };
            (0, !same_gpu, vendor_rank, idx)
        }
        crate::config::EncoderGpuPreference::Integrated => {
            let vendor_rank = match vendor {
                GpuVendor::Intel => 0,
                GpuVendor::Amd => 1,
                GpuVendor::Other => 2,
                GpuVendor::Nvidia => 3,
            };
            (u8::from(vendor == GpuVendor::Nvidia), !same_gpu, vendor_rank, idx)
        }
        crate::config::EncoderGpuPreference::Discrete => {
            // 优先选择独立显卡硬件编码（NVIDIA NVENC 或非采显卡的跨卡硬件编码器）；无独显时平滑回退到可用编码器
            let tier = if vendor == GpuVendor::Nvidia {
                0
            } else if !same_gpu {
                1
            } else {
                2
            };
            let vendor_rank = match vendor {
                GpuVendor::Nvidia => 0,
                GpuVendor::Amd => 1,
                GpuVendor::Intel => 2,
                GpuVendor::Other => 3,
            };
            (tier, same_gpu && vendor != GpuVendor::Nvidia, vendor_rank, idx)
        }
    }
}

/// Windows 被标记成了 Windows To Go：`HKLM\SYSTEM\CurrentControlSet\Control` 的 `PortableOperatingSystem` 不为 0。
/// mfplat 这时一个硬件编码器也不列出来（`MFTEnumEx`、`MFTEnum2` 都是 0 个，注册表里的硬件 MFT 都是完整的）。
/// 它只看这个值，不管系统是不是真的从移动硬盘启动：不是 Windows To Go 的电脑上这个值多半是装机工具、克隆系统、
/// “优化”软件留下的，改成 0 再重启就好了（issue #43）。只读注册表，不碰 Media Foundation
pub fn windows_to_go() -> bool {
    use windows::Win32::System::Registry::{HKEY_LOCAL_MACHINE, RRF_RT_REG_DWORD, RegGetValueW};
    let mut value = 0u32;
    let mut len = size_of::<u32>() as u32;
    let r = unsafe {
        RegGetValueW(
            HKEY_LOCAL_MACHINE,
            windows::core::w!(r"SYSTEM\CurrentControlSet\Control"),
            windows::core::w!("PortableOperatingSystem"),
            RRF_RT_REG_DWORD,
            None,
            Some((&raw mut value).cast()),
            Some(&mut len),
        )
    };
    r.is_ok() && value != 0
}

fn friendly_name(a: &IMFActivate) -> String {
    unsafe {
        let mut p = PWSTR::null();
        let mut len = 0u32;
        if a.GetAllocatedString(&MFT_FRIENDLY_NAME_Attribute, &mut p, &mut len)
            .is_ok()
            && !p.is_null()
        {
            let s = p.to_string().unwrap_or_default();
            CoTaskMemFree(Some(p.0 as *const _));
            return s;
        }
    }
    "Media Foundation encoder".into()
}

/// 这个编码器的长期参考帧信得过吗。恢复帧在报告里说只参考了长期参考帧、实际上却还参考了被放弃的短期参考帧的话，
/// 控制端解出来是花屏，而且看不出来（只看报告的冒烟测试也看不出来）。所以只用在：
///
/// * H.264：微软的文档只规定了 H.264 编码器怎么做，实测 NVIDIA、Intel 的编码器都照做；
/// * NVIDIA 的 AV1：实测照做。
///
/// HEVC 不用：NVIDIA 的编码器恢复之后还在参考被放弃的帧（解出来和不丢帧时不一样），Intel 的不支持。
/// 别的编码器用 `ltr_recovery_decodes_without_the_lost_frames` 测过之后再加
fn ltr_trusted(codec: Codec, name: &str) -> bool {
    match codec {
        Codec::H264 => true,
        Codec::AV1 => name.contains("NVIDIA"),
        Codec::H265 | Codec::Unknown(_) => false,
    }
}

fn pack(hi: u32, lo: u32) -> u64 {
    ((hi as u64) << 32) | lo as u64
}

// ───────────────────────────── GPU 零拷贝 ─────────────────────────────

/// 视频处理器输出的 NV12 纹理轮流用几个：编码器可能还拿着上一帧
const GPU_TARGETS: usize = 3;

/// GPU 零拷贝：采集的纹理（BGRA，没有旋转过）在同一个设备上用视频处理器缩放、旋转、转成 NV12（BT.709 有限范围，
/// 和内存那条路一样），直接交给编码器。
pub(crate) struct GpuInput {
    /// 只处理这一路采集的画面（见 [`GpuFrame::source`]）
    source: u64,
    manager: IMFDXGIDeviceManager,
    video_device: ID3D11VideoDevice,
    video_ctx: ID3D11VideoContext,
    proc_enum: ID3D11VideoProcessorEnumerator,
    processor: ID3D11VideoProcessor,
    targets: Vec<(ID3D11Texture2D, ID3D11VideoProcessorOutputView)>,
    next: usize,
}

impl GpuInput {
    /// 处理 `g` 这样的画面（同一路采集、同样的尺寸和旋转方向），输出 `w`×`h`。
    /// 显卡的视频处理器不支持需要的格式、旋转时出错
    pub(crate) fn new(g: &GpuFrame, w: u32, h: u32, fps: u8) -> Result<Self> {
        let d3d: &D3dSource = g.d3d();
        let (in_w, in_h) = g.texture_size();
        let degrees = g.rotation_degrees();
        unsafe {
            let video_device: ID3D11VideoDevice = d3d.device().cast()?;
            let video_ctx: ID3D11VideoContext = d3d.context().cast()?;
            let rate = DXGI_RATIONAL {
                Numerator: fps.max(1) as u32,
                Denominator: 1,
            };
            let desc = D3D11_VIDEO_PROCESSOR_CONTENT_DESC {
                InputFrameFormat: D3D11_VIDEO_FRAME_FORMAT_PROGRESSIVE,
                InputFrameRate: rate,
                InputWidth: in_w,
                InputHeight: in_h,
                OutputFrameRate: rate,
                OutputWidth: w,
                OutputHeight: h,
                // 使用速度优先，减少核显在高分屏缩放与色彩转换时的阻塞
                Usage: D3D11_VIDEO_USAGE_OPTIMAL_SPEED,
            };
            let proc_enum = video_device
                .CreateVideoProcessorEnumerator(&desc)
                .context("CreateVideoProcessorEnumerator")?;
            let input = proc_enum.CheckVideoProcessorFormat(DXGI_FORMAT_B8G8R8A8_UNORM)?;
            if input & D3D11_VIDEO_PROCESSOR_FORMAT_SUPPORT_INPUT.0 as u32 == 0 {
                bail!("the video processor can't read BGRA");
            }
            let output = proc_enum.CheckVideoProcessorFormat(DXGI_FORMAT_NV12)?;
            if output & D3D11_VIDEO_PROCESSOR_FORMAT_SUPPORT_OUTPUT.0 as u32 == 0 {
                bail!("the video processor can't write NV12");
            }
            if degrees != 0 {
                let mut caps = D3D11_VIDEO_PROCESSOR_CAPS::default();
                proc_enum.GetVideoProcessorCaps(&mut caps)?;
                if caps.FeatureCaps & D3D11_VIDEO_PROCESSOR_FEATURE_CAPS_ROTATION.0 as u32 == 0 {
                    bail!("the video processor can't rotate");
                }
            }
            let processor = video_device
                .CreateVideoProcessor(&proc_enum, 0)
                .context("CreateVideoProcessor")?;

            let vp = &processor;
            video_ctx.VideoProcessorSetStreamFrameFormat(
                vp,
                0,
                D3D11_VIDEO_FRAME_FORMAT_PROGRESSIVE,
            );
            // 不要驱动自作主张的"画质增强"（降噪、锐化、肤色……）
            video_ctx.VideoProcessorSetStreamAutoProcessingMode(vp, 0, false);
            let (src, dst) = scaled_source_and_dest_rects(in_w, in_h, w, h, degrees);
            video_ctx.VideoProcessorSetStreamSourceRect(vp, 0, true, Some(&src));
            video_ctx.VideoProcessorSetStreamDestRect(vp, 0, true, Some(&dst));
            video_ctx.VideoProcessorSetOutputTargetRect(vp, true, Some(&dst));
            if degrees != 0 {
                let r = match degrees {
                    90 => D3D11_VIDEO_PROCESSOR_ROTATION_90,
                    180 => D3D11_VIDEO_PROCESSOR_ROTATION_180,
                    _ => D3D11_VIDEO_PROCESSOR_ROTATION_270,
                };
                video_ctx.VideoProcessorSetStreamRotation(vp, 0, true, r);
            }
            // 桌面是全范围的 sRGB；输出 BT.709 有限范围（和内存那条路、控制端的解码器一致）
            match video_ctx.cast::<ID3D11VideoContext1>() {
                Ok(c1) => {
                    c1.VideoProcessorSetStreamColorSpace1(
                        vp,
                        0,
                        DXGI_COLOR_SPACE_RGB_FULL_G22_NONE_P709,
                    );
                    c1.VideoProcessorSetOutputColorSpace1(
                        vp,
                        DXGI_COLOR_SPACE_YCBCR_STUDIO_G22_LEFT_P709,
                    );
                }
                Err(_) => {
                    // 位域：Usage(1) RGB_Range(1) YCbCr_Matrix(1) YCbCr_xvYCC(1) Nominal_Range(2)
                    let rgb_full = D3D11_VIDEO_PROCESSOR_COLOR_SPACE { _bitfield: 0 };
                    let bt709_limited = D3D11_VIDEO_PROCESSOR_COLOR_SPACE {
                        _bitfield: (1 << 2) | (1 << 4),
                    };
                    video_ctx.VideoProcessorSetStreamColorSpace(vp, 0, &rgb_full);
                    video_ctx.VideoProcessorSetOutputColorSpace(vp, &bt709_limited);
                }
            }

            let mut targets = Vec::with_capacity(GPU_TARGETS);
            for _ in 0..GPU_TARGETS {
                let tex = nv12_texture(d3d.device(), w, h)?;
                let desc = D3D11_VIDEO_PROCESSOR_OUTPUT_VIEW_DESC {
                    ViewDimension: D3D11_VPOV_DIMENSION_TEXTURE2D,
                    Anonymous: D3D11_VIDEO_PROCESSOR_OUTPUT_VIEW_DESC_0 {
                        Texture2D: D3D11_TEX2D_VPOV { MipSlice: 0 },
                    },
                };
                let mut view = None;
                video_device
                    .CreateVideoProcessorOutputView(&tex, &proc_enum, &desc, Some(&mut view))
                    .context("CreateVideoProcessorOutputView")?;
                let view = view.ok_or_else(|| anyhow!("the output view is null"))?;
                targets.push((tex, view));
            }

            let mut token = 0u32;
            let mut manager = None;
            MFCreateDXGIDeviceManager(&mut token, &mut manager)
                .context("MFCreateDXGIDeviceManager")?;
            let manager = manager.ok_or_else(|| anyhow!("the device manager is null"))?;
            manager
                .ResetDevice(d3d.device(), token)
                .context("IMFDXGIDeviceManager::ResetDevice")?;
            Ok(Self {
                source: g.source(),
                manager,
                video_device,
                video_ctx,
                proc_enum,
                processor,
                targets,
                next: 0,
            })
        }
    }

    /// 把 `g` 缩放、转换进下一个 NV12 纹理（只是排进显卡的命令队列，编码器在同一个设备上按顺序执行）
    fn convert(&mut self, g: &GpuFrame) -> Result<ID3D11Texture2D> {
        if g.source() != self.source {
            bail!("the frame comes from another capture device");
        }
        let (tex, out_view) = &self.targets[self.next];
        self.next = (self.next + 1) % self.targets.len();
        let desc = D3D11_VIDEO_PROCESSOR_INPUT_VIEW_DESC {
            FourCC: 0,
            ViewDimension: D3D11_VPIV_DIMENSION_TEXTURE2D,
            Anonymous: D3D11_VIDEO_PROCESSOR_INPUT_VIEW_DESC_0 {
                Texture2D: D3D11_TEX2D_VPIV {
                    MipSlice: 0,
                    ArraySlice: 0,
                },
            },
        };
        unsafe {
            // 输入视图很便宜，每帧建一个（帧缓冲池里的纹理会轮流用，不必缓存）
            let mut in_view = None;
            self.video_device
                .CreateVideoProcessorInputView(
                    g.texture(),
                    &self.proc_enum,
                    &desc,
                    Some(&mut in_view),
                )
                .context("CreateVideoProcessorInputView")?;
            let mut stream = D3D11_VIDEO_PROCESSOR_STREAM {
                Enable: true.into(),
                pInputSurface: ManuallyDrop::new(in_view),
                ..Default::default()
            };
            let r = self.video_ctx.VideoProcessorBlt(
                &self.processor,
                out_view,
                0,
                std::slice::from_ref(&stream),
            );
            ManuallyDrop::drop(&mut stream.pInputSurface);
            r.context("VideoProcessorBlt")?;
        }
        Ok(tex.clone())
    }
}

fn scaled_source_and_dest_rects(
    in_w: u32,
    in_h: u32,
    w: u32,
    h: u32,
    degrees: u32,
) -> (RECT, RECT) {
    // 奇数尺寸多出来的 1 像素裁掉（和内存那条路一样），并严格钳制源/目标矩形避免 AV1 缩放边缘采样越界出现绿条
    let (fw, fh) = if degrees % 180 == 90 {
        (in_h, in_w)
    } else {
        (in_w, in_h)
    };
    let (cw, ch) = if super::crop_only((fw, fh), (w, h)) {
        (w, h)
    } else {
        (fw, fh)
    };
    // 源矩形是旋转之前的纹理坐标，且必须严格落在原始纹理 [0..in_w, 0..in_h] 内
    let (cw, ch) = if degrees % 180 == 90 {
        (ch.min(in_w), cw.min(in_h))
    } else {
        (cw.min(in_w), ch.min(in_h))
    };
    let src = RECT {
        left: 0,
        top: 0,
        right: cw.max(1) as i32,
        bottom: ch.max(1) as i32,
    };
    let dst = RECT {
        left: 0,
        top: 0,
        right: (w & !1).max(2) as i32,
        bottom: (h & !1).max(2) as i32,
    };
    (src, dst)
}

/// 构造 `MF_MT_MINIMUM_DISPLAY_APERTURE` / `MF_MT_GEOMETRIC_APERTURE` 区域，
/// 告知 AV1/HEVC 等硬件编解码器可见画面边界，避免编码器内部按 8/16/64 对齐填充引发右侧/底部绿边。
fn visible_video_area(w: u32, h: u32) -> [u8; size_of::<MFVideoArea>()] {
    let area = MFVideoArea {
        OffsetX: MFOffset { value: 0, fract: 0 },
        OffsetY: MFOffset { value: 0, fract: 0 },
        Area: SIZE {
            cx: w as i32,
            cy: h as i32,
        },
    };
    // SAFETY: MFVideoArea is a plain POD C struct with no padding invariants to uphold.
    unsafe { std::mem::transmute::<MFVideoArea, [u8; size_of::<MFVideoArea>()]>(area) }
}

/// 标记 BT.709 Limited Range 色彩元数据，与 GPU VideoProcessor、CPU yuvutils 及 OpenH264 VUI 保持一致，
/// 避免软/硬编切换时画面发灰或偏色。
unsafe fn set_bt709_limited_color(mt: &IMFMediaType) {
    unsafe {
        let _ = mt.SetUINT32(&MF_MT_VIDEO_PRIMARIES, MFVideoPrimaries_BT709.0 as u32);
        let _ = mt.SetUINT32(&MF_MT_TRANSFER_FUNCTION, MFVideoTransFunc_709.0 as u32);
        let _ = mt.SetUINT32(&MF_MT_YUV_MATRIX, MFVideoTransferMatrix_BT709.0 as u32);
        let _ = mt.SetUINT32(&MF_MT_VIDEO_NOMINAL_RANGE, MFNominalRange_16_235.0 as u32);
    }
}

unsafe fn clear_color_metadata(mt: &IMFMediaType) {
    unsafe {
        let _ = mt.DeleteItem(&MF_MT_VIDEO_PRIMARIES);
        let _ = mt.DeleteItem(&MF_MT_TRANSFER_FUNCTION);
        let _ = mt.DeleteItem(&MF_MT_YUV_MATRIX);
        let _ = mt.DeleteItem(&MF_MT_VIDEO_NOMINAL_RANGE);
    }
}

/// 视频处理器的输出、编码器的输入
fn nv12_texture(device: &ID3D11Device, w: u32, h: u32) -> Result<ID3D11Texture2D> {
    let mut desc = D3D11_TEXTURE2D_DESC {
        Width: w,
        Height: h,
        MipLevels: 1,
        ArraySize: 1,
        Format: DXGI_FORMAT_NV12,
        SampleDesc: DXGI_SAMPLE_DESC {
            Count: 1,
            Quality: 0,
        },
        Usage: D3D11_USAGE_DEFAULT,
        // 视频处理器的输出视图要 RENDER_TARGET；声明给编码器用（有的驱动据此放在编码器读起来快的地方），不认就不要
        BindFlags: (D3D11_BIND_RENDER_TARGET.0 | D3D11_BIND_VIDEO_ENCODER.0) as u32,
        CPUAccessFlags: 0,
        MiscFlags: 0,
    };
    let mut tex = None;
    unsafe {
        if device.CreateTexture2D(&desc, None, Some(&mut tex)).is_err() {
            desc.BindFlags = D3D11_BIND_RENDER_TARGET.0 as u32;
            device
                .CreateTexture2D(&desc, None, Some(&mut tex))
                .context("CreateTexture2D(NV12)")?;
        }
    }
    tex.ok_or_else(|| anyhow!("the NV12 texture is null"))
}

fn staging_nv12(device: &ID3D11Device, w: u32, h: u32, write: bool) -> Result<ID3D11Texture2D> {
    let desc = D3D11_TEXTURE2D_DESC {
        Width: w,
        Height: h,
        MipLevels: 1,
        ArraySize: 1,
        Format: DXGI_FORMAT_NV12,
        SampleDesc: DXGI_SAMPLE_DESC {
            Count: 1,
            Quality: 0,
        },
        Usage: D3D11_USAGE_STAGING,
        BindFlags: 0,
        CPUAccessFlags: if write {
            D3D11_CPU_ACCESS_WRITE.0 as u32
        } else {
            D3D11_CPU_ACCESS_READ.0 as u32
        },
        MiscFlags: 0,
    };
    let mut tex = None;
    unsafe { device.CreateTexture2D(&desc, None, Some(&mut tex)) }
        .context("CreateTexture2D(staging NV12)")?;
    tex.ok_or_else(|| anyhow!("the staging NV12 texture is null"))
}

struct MappedTexture<'a> {
    ctx: &'a ID3D11DeviceContext,
    tex: &'a ID3D11Texture2D,
    mapped: D3D11_MAPPED_SUBRESOURCE,
}

impl<'a> MappedTexture<'a> {
    unsafe fn map(
        ctx: &'a ID3D11DeviceContext,
        tex: &'a ID3D11Texture2D,
        kind: D3D11_MAP,
    ) -> Result<Self> {
        let mut mapped = D3D11_MAPPED_SUBRESOURCE::default();
        unsafe { ctx.Map(tex, 0, kind, 0, Some(&mut mapped)) }.context("ID3D11DeviceContext::Map")?;
        Ok(Self { ctx, tex, mapped })
    }
}

impl Drop for MappedTexture<'_> {
    fn drop(&mut self) {
        unsafe {
            self.ctx.Unmap(self.tex, 0);
        }
    }
}

/// 跨卡传输子阶段耗时（仅 CrossGpu 路径使用）
#[derive(Debug, Default, Clone, Copy)]
struct CrossGpuTiming {
    src_map: Duration,
    copy: Duration,
    dst_map: Duration,
}

/// 双缓冲异步流水线状态机：决定每次提交后从哪个 staging 槽位读回，避免同步帧重复消费或漏掉预热
#[derive(Debug, Default)]
struct StagingRing {
    write_idx: usize,
    has_pending: bool,
}

impl StagingRing {
    /// 提交当前帧到 `write_idx` 后，决定本轮读回槽位并推进状态机，返回 `(write_idx, read_idx)`
    fn step(&mut self, sync_current: bool) -> (usize, usize) {
        let curr = self.write_idx;
        let read_idx = if sync_current {
            self.has_pending = false;
            curr
        } else if !self.has_pending {
            self.has_pending = true;
            curr
        } else {
            self.has_pending = true;
            1 - curr
        };
        self.write_idx = 1 - curr;
        (curr, read_idx)
    }

    fn reset(&mut self) {
        self.has_pending = false;
    }
}

/// 跨卡硬件编码输入：采集卡（通常为核显）用 VideoProcessor 完成缩放、旋转与 NV12 转换后，
/// 经异步双缓冲 staging 纹理重叠核显拷贝与独显编码，将紧凑的 NV12 平面上传至编码卡独立 D3D11 设备的纹理池。
struct CrossGpuInput {
    src: GpuInput,
    src_ctx: ID3D11DeviceContext,
    src_stagings: [ID3D11Texture2D; 2],
    ring: StagingRing,
    last_convert: Option<Instant>,
    enc_ctx: ID3D11DeviceContext,
    enc_stagings: [ID3D11Texture2D; 2],
    enc_idx: usize,
    manager: IMFDXGIDeviceManager,
    targets: Vec<ID3D11Texture2D>,
    next: usize,
    w: u32,
    h: u32,
}

impl CrossGpuInput {
    fn new(
        g: &GpuFrame,
        enc_adapter: &IDXGIAdapter1,
        vendor: GpuVendor,
        w: u32,
        h: u32,
        fps: u8,
    ) -> Result<Self> {
        let src = GpuInput::new(g, w, h, fps)?;
        let src_device = g.d3d().device().clone();
        let src_ctx = g.d3d().context().clone();
        let src_stagings = [
            staging_nv12(&src_device, w, h, false)?,
            staging_nv12(&src_device, w, h, false)?,
        ];

        let (enc_device, enc_ctx, has_video) = maybe_high_perf(vendor, || {
            create_device(enc_adapter).context("create cross-GPU D3D11 device")
        })?;
        let enc_desc = unsafe { enc_adapter.GetDesc1() }.ok();
        let enc_name = enc_desc
            .as_ref()
            .map(|d| {
                String::from_utf16_lossy(&d.Description)
                    .trim_end_matches('\0')
                    .to_string()
            })
            .unwrap_or_default();
        tracing::debug!(
            %enc_name,
            has_video,
            ?vendor,
            w,
            h,
            "created cross-GPU D3D11 device"
        );
        unsafe {
            if let Ok(mt) = enc_ctx.cast::<ID3D11Multithread>() {
                let _ = mt.SetMultithreadProtected(true);
            }
        }
        let enc_stagings = [
            staging_nv12(&enc_device, w, h, true)?,
            staging_nv12(&enc_device, w, h, true)?,
        ];
        let mut targets = Vec::with_capacity(GPU_TARGETS);
        for _ in 0..GPU_TARGETS {
            targets.push(nv12_texture(&enc_device, w, h)?);
        }

        let manager = maybe_high_perf(vendor, || -> Result<IMFDXGIDeviceManager> {
            let mut token = 0u32;
            let mut manager = None;
            unsafe {
                MFCreateDXGIDeviceManager(&mut token, &mut manager)
                    .context("MFCreateDXGIDeviceManager")?;
                let manager = manager.ok_or_else(|| anyhow!("the device manager is null"))?;
                manager
                    .ResetDevice(&enc_device, token)
                    .context("IMFDXGIDeviceManager::ResetDevice")?;
                Ok(manager)
            }
        })?;

        Ok(Self {
            src,
            src_ctx,
            src_stagings,
            ring: StagingRing::default(),
            last_convert: None,
            enc_ctx,
            enc_stagings,
            enc_idx: 0,
            manager,
            targets,
            next: 0,
            w,
            h,
        })
    }

    fn reset_pipeline(&mut self) {
        self.ring.reset();
        self.last_convert = None;
    }

    fn convert(
        &mut self,
        g: &GpuFrame,
        sync_current: bool,
    ) -> Result<(ID3D11Texture2D, CrossGpuTiming)> {
        let src_tex = self.src.convert(g)?;
        let (curr, read_idx) = self.ring.step(sync_current);
        let enc_idx = self.enc_idx;
        let dst_tex = self.targets[self.next].clone();
        self.next = (self.next + 1) % self.targets.len();

        let (src_map_dur, copy_dur, dst_map_dur) = unsafe {
            // 先提交当前帧给采集卡异步拷贝并立即 Flush，不等待完成
            self.src_ctx
                .CopyResource(&self.src_stagings[curr], &src_tex);
            self.src_ctx.Flush();

            let t_src_map = Instant::now();
            let src_map = MappedTexture::map(
                &self.src_ctx,
                &self.src_stagings[read_idx],
                D3D11_MAP_READ,
            )?;
            let src_map_dur = t_src_map.elapsed();

            let t_dst_map = Instant::now();
            let dst_map = MappedTexture::map(
                &self.enc_ctx,
                &self.enc_stagings[enc_idx],
                D3D11_MAP_WRITE,
            )?;
            let dst_map_dur = t_dst_map.elapsed();

            let t_copy = Instant::now();
            let src_pitch = src_map.mapped.RowPitch as usize;
            let dst_pitch = dst_map.mapped.RowPitch as usize;
            let src_base = src_map.mapped.pData as *const u8;
            let dst_base = dst_map.mapped.pData as *mut u8;
            let rows = (self.h + self.h / 2) as usize;
            let row_bytes = self.w as usize;
            if src_pitch == dst_pitch && src_pitch >= row_bytes {
                std::ptr::copy_nonoverlapping(src_base, dst_base, src_pitch * rows);
            } else {
                for y in 0..rows {
                    std::ptr::copy_nonoverlapping(
                        src_base.add(y * src_pitch),
                        dst_base.add(y * dst_pitch),
                        row_bytes,
                    );
                }
            }
            drop(dst_map);
            drop(src_map);
            self.enc_ctx
                .CopyResource(&dst_tex, &self.enc_stagings[enc_idx]);
            self.enc_ctx.Flush();
            let copy_dur = t_copy.elapsed();
            (src_map_dur, copy_dur, dst_map_dur)
        };

        self.enc_idx = 1 - enc_idx;
        self.last_convert = Some(Instant::now());
        Ok((
            dst_tex,
            CrossGpuTiming {
                src_map: src_map_dur,
                copy: copy_dur,
                dst_map: dst_map_dur,
            },
        ))
    }
}

enum GpuEncoderInput {
    ZeroCopy(GpuInput),
    CrossGpu(CrossGpuInput),
}

impl GpuEncoderInput {
    fn manager(&self) -> &IMFDXGIDeviceManager {
        match self {
            Self::ZeroCopy(g) => &g.manager,
            Self::CrossGpu(g) => &g.manager,
        }
    }

    fn convert(
        &mut self,
        g: &GpuFrame,
        sync_current: bool,
    ) -> Result<(ID3D11Texture2D, Option<CrossGpuTiming>)> {
        match self {
            Self::ZeroCopy(inp) => Ok((inp.convert(g)?, None)),
            Self::CrossGpu(inp) => {
                let (tex, timing) = inp.convert(g, sync_current)?;
                Ok((tex, Some(timing)))
            }
        }
    }

    fn reset_pipeline(&mut self) {
        if let Self::CrossGpu(inp) = self {
            inp.reset_pipeline();
        }
    }

    fn path(&self) -> EncoderPath {
        match self {
            Self::ZeroCopy(_) => EncoderPath::ZeroCopy,
            Self::CrossGpu(_) => EncoderPath::CrossGpu,
        }
    }
}

// ───────────────────────────── 编码器 ─────────────────────────────

/// 长期参考帧要几个槽位（见 `airhand_link::refs`）：一个是控制端确认收到了的，另一个轮流标最近的帧
const LTR_SLOTS: u8 = 2;

/// 超过该提交间隔视为从桌面静止恢复，改用按 1/fps 步进的虚拟时间戳以防 VBV 空桶突发
const IDLE_PTS_GAP: Duration = Duration::from_millis(500);

#[derive(Debug, Default)]
struct PtsClock {
    last_submit: Option<Instant>,
    last_pts_hns: i64,
}

impl PtsClock {
    fn next(&mut self, now: Instant, fps: u8) -> (i64, i64) {
        let dur = 10_000_000i64 / fps.max(1) as i64;
        let pts = match self.last_submit {
            None => 0,
            Some(prev) => {
                let dt = now.saturating_duration_since(prev);
                if dt > IDLE_PTS_GAP {
                    self.last_pts_hns + dur
                } else {
                    self.last_pts_hns + (dt.as_nanos() as i64 / 100).max(1)
                }
            }
        };
        self.last_submit = Some(now);
        self.last_pts_hns = pts;
        (pts, dur)
    }
}

#[derive(Debug, Default)]
struct EncodeBreakdown {
    window_start: Option<Instant>,
    frames: u32,
    convert_sum: Duration,
    convert_max: Duration,
    input_sum: Duration,
    input_max: Duration,
    output_sum: Duration,
    output_max: Duration,
    cross_frames: u32,
    src_map_sum: Duration,
    copy_sum: Duration,
    dst_map_sum: Duration,
}

impl EncodeBreakdown {
    fn reset(&mut self) {
        *self = Self::default();
    }

    fn record(
        &mut self,
        encoder: &str,
        path: &str,
        convert: Duration,
        input: Duration,
        output: Duration,
        cross: Option<CrossGpuTiming>,
    ) {
        let now = Instant::now();
        let start = *self.window_start.get_or_insert(now);
        self.frames += 1;
        self.convert_sum += convert;
        self.convert_max = self.convert_max.max(convert);
        self.input_sum += input;
        self.input_max = self.input_max.max(input);
        self.output_sum += output;
        self.output_max = self.output_max.max(output);
        if let Some(c) = cross {
            self.cross_frames += 1;
            self.src_map_sum += c.src_map;
            self.copy_sum += c.copy;
            self.dst_map_sum += c.dst_map;
        }

        if now.saturating_duration_since(start) >= Duration::from_secs(1) {
            let n = self.frames.max(1) as f64;
            let avg_convert = self.convert_sum.as_secs_f64() * 1000.0 / n;
            let max_convert = self.convert_max.as_secs_f64() * 1000.0;
            let avg_input = self.input_sum.as_secs_f64() * 1000.0 / n;
            let max_input = self.input_max.as_secs_f64() * 1000.0;
            let avg_output = self.output_sum.as_secs_f64() * 1000.0 / n;
            let max_output = self.output_max.as_secs_f64() * 1000.0;
            if self.cross_frames > 0 {
                let cn = self.cross_frames as f64;
                tracing::debug!(
                    encoder,
                    path,
                    frames = self.frames,
                    avg_convert_ms = format_args!("{avg_convert:.2}"),
                    max_convert_ms = format_args!("{max_convert:.2}"),
                    avg_src_map_ms = format_args!("{:.2}", self.src_map_sum.as_secs_f64() * 1000.0 / cn),
                    avg_copy_ms = format_args!("{:.2}", self.copy_sum.as_secs_f64() * 1000.0 / cn),
                    avg_dst_map_ms = format_args!("{:.2}", self.dst_map_sum.as_secs_f64() * 1000.0 / cn),
                    avg_input_ms = format_args!("{avg_input:.2}"),
                    max_input_ms = format_args!("{max_input:.2}"),
                    avg_output_ms = format_args!("{avg_output:.2}"),
                    max_output_ms = format_args!("{max_output:.2}"),
                    "mf encode breakdown"
                );
            } else {
                tracing::debug!(
                    encoder,
                    path,
                    frames = self.frames,
                    avg_convert_ms = format_args!("{avg_convert:.2}"),
                    max_convert_ms = format_args!("{max_convert:.2}"),
                    avg_input_ms = format_args!("{avg_input:.2}"),
                    max_input_ms = format_args!("{max_input:.2}"),
                    avg_output_ms = format_args!("{avg_output:.2}"),
                    max_output_ms = format_args!("{max_output:.2}"),
                    "mf encode breakdown"
                );
            }
            self.reset();
            self.window_start = Some(now);
        }
    }
}

pub struct MfEncoder {
    activate: IMFActivate,
    transform: IMFTransform,
    events: Option<IMFMediaEventGenerator>,
    codec_api: Option<ICodecAPI>,
    vendor: GpuVendor,
    info: EncoderInfo,
    details: EncoderDetails,
    seq_header: Vec<u8>,
    need_input: u32,
    have_output: u32,
    provides_samples: bool,
    out_size: u32,
    kbps: u32,
    fps: u8,
    pts: PtsClock,
    breakdown: EncodeBreakdown,
    /// GPU 输入（同卡零拷贝或跨卡独立设备上传，编码器关掉之后才释放，见 Drop）
    gpu: Option<GpuEncoderInput>,
    /// 长期参考帧的槽位数：编码器认了 `CODECAPI_AVEncVideoLTRBufferControl`、输出的样本上又带着
    /// `MFSampleExtension_LongTermReferenceFrameInfo`（说明它真的在控制）才不是 0
    ltr_slots: u8,
    /// 下一帧的长期参考帧控制
    next_ltr: LtrControl,
}

impl MfEncoder {
    /// `gpu`：采集的画面在 GPU 上时，先按候选策略尝试 GPU 编码（同卡零拷贝或跨卡上传），不行再用内存里的画面
    pub fn new(
        codec: Codec,
        w: u32,
        h: u32,
        fps: u8,
        kbps: u32,
        gpu: Option<&GpuFrame>,
    ) -> Result<Self> {
        ensure_init()?;
        if let Some(g) = gpu {
            match Self::open_any(codec, w, h, fps, kbps, Some(g)) {
                Ok(e) => return Ok(e),
                Err(e) => {
                    tracing::warn!(
                        ?codec,
                        "GPU encoder path unavailable, encoding frames from memory: {e:#}"
                    )
                }
            }
        }
        Self::open_any(codec, w, h, fps, kbps, None)
    }

    fn open_probe(codec: Codec, w: u32, h: u32, fps: u8, kbps: u32) -> Result<Self> {
        Self::open_any_opts(codec, w, h, fps, kbps, None, false)
    }

    fn open_any(
        codec: Codec,
        w: u32,
        h: u32,
        fps: u8,
        kbps: u32,
        gpu: Option<&GpuFrame>,
    ) -> Result<Self> {
        Self::open_any_opts(codec, w, h, fps, kbps, gpu, true)
    }

    fn open_any_opts(
        codec: Codec,
        w: u32,
        h: u32,
        fps: u8,
        kbps: u32,
        gpu: Option<&GpuFrame>,
        probe_ltr: bool,
    ) -> Result<Self> {
        let prefer = encoder_prefer();
        let gpu_pref = crate::config::encoder_gpu();
        let capture_vendor = gpu
            .and_then(|g| find_adapter_by_luid(g.d3d().luid()))
            .map(|(_, vid)| vendor_from_id(vid));

        struct Candidate {
            activate: IMFActivate,
            name: String,
            luid: Option<u64>,
            adapter: Option<IDXGIAdapter1>,
            vendor: GpuVendor,
            same_gpu: bool,
            idx: usize,
        }

        let mut candidates: Vec<Candidate> = enum_hardware_for_probe(codec)
            .into_iter()
            .enumerate()
            .map(|(idx, activate)| {
                let name = friendly_name(&activate);
                let luid = unsafe { activate.GetUINT64(&MFT_ENUM_ADAPTER_LUID) }.ok();
                let mut adapter_info = luid.and_then(find_adapter_by_luid);
                let vendor =
                    classify_vendor(&name, adapter_info.as_ref().map(|&(_, vid)| vid));
                if adapter_info.is_none() {
                    adapter_info = find_adapter_by_vendor(vendor);
                }
                let same_gpu = match (gpu, luid) {
                    (Some(g), Some(l)) => l == g.d3d().luid(),
                    // 部分 MFT（如 NVIDIA NVENC）不填 MFT_ENUM_ADAPTER_LUID，按厂商判定是否同卡
                    (Some(_), None) => capture_vendor == Some(vendor),
                    (None, _) => false,
                };
                Candidate {
                    activate,
                    name,
                    luid,
                    adapter: adapter_info.map(|(a, _)| a),
                    vendor,
                    same_gpu,
                    idx,
                }
            })
            .collect();

        candidates.sort_by_key(|c| rank_candidate(prefer, gpu_pref, c.vendor, c.same_gpu, c.idx));

        let mut last_err = anyhow!("no hardware encoder available");
        for c in candidates {
            let input = match gpu {
                None => None,
                Some(g) if c.same_gpu || (c.luid.is_none() && c.vendor == GpuVendor::Other) => {
                    match GpuInput::new(g, w, h, fps) {
                        Ok(inp) => Some(GpuEncoderInput::ZeroCopy(inp)),
                        Err(e) => {
                            last_err = e.context("the GPU can't scale and convert the frames");
                            continue;
                        }
                    }
                }
                Some(g) => {
                    let Some(adapter) = c.adapter.as_ref() else {
                        last_err = anyhow!("{} adapter for cross-GPU not found", c.name);
                        continue;
                    };
                    match CrossGpuInput::new(g, adapter, c.vendor, w, h, fps) {
                        Ok(inp) => Some(GpuEncoderInput::CrossGpu(inp)),
                        Err(e) => {
                            tracing::warn!(
                                encoder = %c.name,
                                "cross-GPU input unavailable, trying next candidate: {e:#}"
                            );
                            last_err = e.context(c.name);
                            continue;
                        }
                    }
                }
            };

            match unsafe {
                Self::open_opts(
                    c.activate.clone(),
                    &c.name,
                    codec,
                    w,
                    h,
                    fps,
                    kbps,
                    input,
                    gpu,
                    probe_ltr,
                )
            } {
                Ok(e) => return Ok(e),
                Err(e) => {
                    tracing::warn!(
                        ?codec,
                        encoder = %c.name,
                        vendor = c.vendor.label(),
                        luid = ?c.luid,
                        same_gpu = c.same_gpu,
                        probe = !probe_ltr,
                        error = %format!("{e:#}"),
                        "hardware encoder candidate failed; trying next adapter"
                    );
                    unsafe {
                        let _ = maybe_high_perf(c.vendor, || c.activate.ShutdownObject());
                    }
                    last_err = e.context(c.name);
                }
            }
        }
        Err(last_err)
    }

    #[allow(clippy::too_many_arguments)]
    unsafe fn open_opts(
        activate: IMFActivate,
        name: &str,
        codec: Codec,
        w: u32,
        h: u32,
        fps: u8,
        kbps: u32,
        gpu: Option<GpuEncoderInput>,
        first: Option<&GpuFrame>,
        probe_ltr: bool,
    ) -> Result<Self> {
        unsafe {
            let luid = activate.GetUINT64(&MFT_ENUM_ADAPTER_LUID).ok();
            let vendor_id = luid.and_then(find_adapter_by_luid).map(|(_, vid)| vid);
            let vendor = classify_vendor(name, vendor_id);
            let path = gpu
                .as_ref()
                .map_or(EncoderPath::CpuMem, GpuEncoderInput::path);

            let (transform, attrs, is_async, codec_api, ltr_slots, qvs, rate_control, seq_header, osi, provides_samples) =
                maybe_high_perf(vendor, || -> Result<_> {
                    let transform: IMFTransform =
                        activate.ActivateObject().context("ActivateObject")?;
                    let attrs = transform.GetAttributes().context("GetAttributes")?;
                    let is_async = attrs.GetUINT32(&MF_TRANSFORM_ASYNC).unwrap_or(0) != 0;
                    if is_async {
                        attrs
                            .SetUINT32(&MF_TRANSFORM_ASYNC_UNLOCK, 1)
                            .context("ASYNC_UNLOCK")?;
                    }
                    let _ = attrs.SetUINT32(&MF_LOW_LATENCY, 1);
                    // GPU 输入：编码器绑定同一块设备（同卡零拷贝或跨卡独立 D3D11 设备）
                    if let Some(input) = &gpu {
                        if attrs.GetUINT32(&MF_SA_D3D11_AWARE).unwrap_or(0) == 0 {
                            bail!("the encoder can't take Direct3D 11 textures");
                        }
                        transform
                            .ProcessMessage(
                                MFT_MESSAGE_SET_D3D_MANAGER,
                                input.manager().as_raw() as usize,
                            )
                            .context("MFT_MESSAGE_SET_D3D_MANAGER")?;
                    }

                    let codec_api: Option<ICodecAPI> = transform.cast().ok();
                    let bps = kbps.saturating_mul(1000);
                    let mut ltr_slots = 0;
                    let qvs = quality_vs_speed(vendor);
                    let mut rate_control = "default";
                    if let Some(api) = &codec_api {
                        let set = |k: &GUID, v: VARIANT| api.SetValue(k, &v).is_ok();
                        set(&CODECAPI_AVLowLatencyMode, VARIANT::from(true));
                        rate_control = set_rate_control(api, vendor);
                        set(&CODECAPI_AVEncCommonMeanBitRate, VARIANT::from(bps));
                        set(
                            &CODECAPI_AVEncCommonMaxBitRate,
                            VARIANT::from(max_bitrate(bps, vendor)),
                        );
                        set(&CODECAPI_AVEncCommonBufferSize, VARIANT::from(bps / 4));
                        set(&CODECAPI_AVEncMPVDefaultBPictureCount, VARIANT::from(0u32));
                        set(&CODECAPI_AVEncMPVGOPSize, VARIANT::from(fps as u32 * 600));
                        set(&CODECAPI_AVEncCommonQualityVsSpeed, VARIANT::from(qvs));
                        ltr_slots = if ltr_trusted(codec, name)
                            && set(
                                &CODECAPI_AVEncVideoLTRBufferControl,
                                VARIANT::from(LTR_SLOTS as u32 | 1 << 16),
                            ) {
                            LTR_SLOTS
                        } else {
                            0
                        };
                        if codec == Codec::H264 {
                            set(&CODECAPI_AVEncH264CABACEnable, VARIANT::from(true));
                        }
                    }

                    // 编码器必须先设置输出类型
                    let out = MFCreateMediaType()?;
                    out.SetGUID(&MF_MT_MAJOR_TYPE, &MFMediaType_Video)?;
                    out.SetGUID(&MF_MT_SUBTYPE, &subtype(codec))?;
                    out.SetUINT32(&MF_MT_AVG_BITRATE, bps)?;
                    out.SetUINT64(&MF_MT_FRAME_SIZE, pack(w, h))?;
                    out.SetUINT64(&MF_MT_FRAME_RATE, pack(fps as u32, 1))?;
                    out.SetUINT64(&MF_MT_PIXEL_ASPECT_RATIO, pack(1, 1))?;
                    out.SetUINT32(&MF_MT_INTERLACE_MODE, MFVideoInterlace_Progressive.0 as u32)?;
                    match codec {
                        Codec::H264 => {
                            out.SetUINT32(&MF_MT_MPEG2_PROFILE, eAVEncH264VProfile_High.0 as u32)?
                        }
                        Codec::H265 => {
                            out.SetUINT32(
                                &MF_MT_MPEG2_PROFILE,
                                eAVEncH265VProfile_Main_420_8.0 as u32,
                            )?
                        }
                        Codec::AV1 | Codec::Unknown(_) => {}
                    }
                    let area_blob = visible_video_area(w, h);
                    let _ = out.SetBlob(&MF_MT_MINIMUM_DISPLAY_APERTURE, &area_blob);
                    let _ = out.SetBlob(&MF_MT_GEOMETRIC_APERTURE, &area_blob);
                    set_bt709_limited_color(&out);
                    if transform.SetOutputType(0, &out, 0).is_err() {
                        clear_color_metadata(&out);
                        transform
                            .SetOutputType(0, &out, 0)
                            .context("SetOutputType")?;
                    }

                    let inp = MFCreateMediaType()?;
                    inp.SetGUID(&MF_MT_MAJOR_TYPE, &MFMediaType_Video)?;
                    inp.SetGUID(&MF_MT_SUBTYPE, &MFVideoFormat_NV12)?;
                    inp.SetUINT64(&MF_MT_FRAME_SIZE, pack(w, h))?;
                    inp.SetUINT64(&MF_MT_FRAME_RATE, pack(fps as u32, 1))?;
                    inp.SetUINT64(&MF_MT_PIXEL_ASPECT_RATIO, pack(1, 1))?;
                    inp.SetUINT32(&MF_MT_INTERLACE_MODE, MFVideoInterlace_Progressive.0 as u32)?;
                    inp.SetUINT32(&MF_MT_DEFAULT_STRIDE, w)?;
                    let _ = inp.SetBlob(&MF_MT_MINIMUM_DISPLAY_APERTURE, &area_blob);
                    let _ = inp.SetBlob(&MF_MT_GEOMETRIC_APERTURE, &area_blob);
                    set_bt709_limited_color(&inp);
                    if transform.SetInputType(0, &inp, 0).is_err() {
                        clear_color_metadata(&inp);
                        transform
                            .SetInputType(0, &inp, 0)
                            .context("SetInputType(NV12)")?;
                    }

                    let seq_header = Self::sequence_header(&transform);
                    let osi = transform.GetOutputStreamInfo(0)?;
                    let provides_samples = osi.dwFlags
                        & (MFT_OUTPUT_STREAM_PROVIDES_SAMPLES.0
                            | MFT_OUTPUT_STREAM_CAN_PROVIDE_SAMPLES.0) as u32
                        != 0;

                    transform.ProcessMessage(MFT_MESSAGE_COMMAND_FLUSH, 0)?;
                    transform.ProcessMessage(MFT_MESSAGE_NOTIFY_BEGIN_STREAMING, 0)?;
                    transform.ProcessMessage(MFT_MESSAGE_NOTIFY_START_OF_STREAM, 0)?;
                    Ok((
                        transform,
                        attrs,
                        is_async,
                        codec_api,
                        ltr_slots,
                        qvs,
                        rate_control,
                        seq_header,
                        osi,
                        provides_samples,
                    ))
                })?;
            let _ = attrs;

            let events = if is_async {
                Some(transform.cast::<IMFMediaEventGenerator>()?)
            } else {
                None
            };
            let mut enc = Self {
                activate,
                transform,
                events,
                codec_api,
                vendor,
                info: EncoderInfo {
                    codec,
                    name: name.to_string(),
                    hardware: true,
                    width: w,
                    height: h,
                    // 第几路画面由编码管线填（见 pipeline）
                    stream: 0,
                },
                details: EncoderDetails {
                    vendor: vendor.label(),
                    path: path.label(),
                    rate_control,
                    quality_vs_speed: qvs,
                    ltr_slots,
                    smoke_ms: 0,
                },
                seq_header,
                need_input: 0,
                have_output: 0,
                provides_samples,
                out_size: osi.cbSize.max(w * h * 3 / 2),
                kbps,
                fps,
                pts: PtsClock::default(),
                breakdown: EncodeBreakdown::default(),
                gpu,
                ltr_slots,
                next_ltr: LtrControl::default(),
            };
            // 冒烟测试：编码一帧（GPU 路径时用第一帧画面，整条路都走一遍），严格校验必须输出非空关键帧
            let gpu_first = first.filter(|_| enc.gpu.is_some());
            let black = vec![
                0u8;
                if gpu_first.is_some() {
                    0
                } else {
                    (w * h * 4) as usize
                }
            ];
            let test = |enc: &mut Self, key: bool| match gpu_first {
                Some(g) => enc.encode_gpu(g, key),
                None => enc.encode(&black, key),
            };
            let smoke_start = Instant::now();
            let smoke = maybe_high_perf(vendor, || test(&mut enc, true)).context("test encode failed")?;
            match smoke {
                Some(f) if !f.data.is_empty() && f.key => {}
                Some(f) => bail!(
                    "smoke test did not produce a valid keyframe (key={}, bytes={})",
                    f.key,
                    f.data.len()
                ),
                None => bail!("smoke test produced no output"),
            }
            let smoke_ms = smoke_start.elapsed().as_millis() as u64;
            enc.details.smoke_ms = smoke_ms;
            // 长期参考帧：标一帧、再只参考它编一帧，编码器报告的要和要求的一样才用（有的编码器认了属性却不照做，
            // 例如 Intel 的 AV1 编码器每一帧都说自己标进了 0 号槽位）。之后的第一帧总是关键帧，这几帧不会发出去
            if probe_ltr && enc.ltr_slots > 0 {
                let slot = enc.ltr_slots - 1;
                let probe = |enc: &mut Self, ctl| {
                    enc.set_ltr(ctl);
                    test(enc, false).map(|f| f.and_then(|f| f.ltr))
                };
                let marked = probe(
                    &mut enc,
                    LtrControl {
                        mark: Some(slot),
                        recover: None,
                    },
                );
                // 标的那一帧就没编出来（例如编码器卡住了，每次都要等到超时）：不用再试一次
                let used = match &marked {
                    Ok(_) => probe(
                        &mut enc,
                        LtrControl {
                            mark: None,
                            recover: Some(slot),
                        },
                    ),
                    Err(_) => Ok(None),
                };
                let ok = matches!(marked, Ok(Some(r)) if r.marked == Some(slot))
                    && matches!(used, Ok(Some(r)) if r.used == 1 << slot);
                if !ok {
                    tracing::info!(
                        encoder = name,
                        ?marked,
                        ?used,
                        "the encoder doesn't follow long-term reference frame controls, not using them"
                    );
                    enc.ltr_slots = 0;
                    enc.details.ltr_slots = 0;
                }
            }
            tracing::info!(
                encoder = name,
                ?codec,
                vendor = enc.details.vendor,
                path = enc.details.path,
                rate_control = enc.details.rate_control,
                quality_vs_speed = enc.details.quality_vs_speed,
                ltr_slots = enc.details.ltr_slots,
                smoke_ms = enc.details.smoke_ms,
                "Media Foundation encoder initialized"
            );
            enc.breakdown.reset();
            if let Some(gpu) = enc.gpu.as_mut() {
                gpu.reset_pipeline();
            }
            Ok(enc)
        }
    }

    unsafe fn sequence_header(t: &IMFTransform) -> Vec<u8> {
        unsafe {
            let Ok(ty) = t.GetOutputCurrentType(0) else {
                return Vec::new();
            };
            let Ok(n) = ty.GetBlobSize(&MF_MT_MPEG_SEQUENCE_HEADER) else {
                return Vec::new();
            };
            let mut buf = vec![0u8; n as usize];
            if ty
                .GetBlob(&MF_MT_MPEG_SEQUENCE_HEADER, &mut buf, None)
                .is_ok()
            {
                buf
            } else {
                Vec::new()
            }
        }
    }

    fn pump(&mut self, wait_start: Instant, deadline: Instant) -> Result<()> {
        let ev = self.events.as_ref().expect("async");
        match unsafe { ev.GetEvent(MF_EVENT_FLAG_NO_WAIT) } {
            Ok(e) => {
                let t = unsafe { e.GetType()? } as i32;
                if t == METransformNeedInput.0 {
                    self.need_input += 1;
                } else if t == METransformHaveOutput.0 {
                    self.have_output += 1;
                } else if let Ok(status) = unsafe { e.GetStatus() }
                    && status.is_err()
                {
                    bail!("the hardware encoder reported an error: {status:?}");
                }
                Ok(())
            }
            Err(e) if e.code() == MF_E_NO_EVENTS_AVAILABLE => {
                let now = Instant::now();
                if now > deadline {
                    bail!("the hardware encoder didn't respond in time");
                }
                // 配合管线里的 timeBeginPeriod(1)：前 1 ms 内极短让出时间片以便亚毫秒返回，随后 1 ms 睡眠退避
                if now.saturating_duration_since(wait_start) < Duration::from_millis(1) {
                    std::thread::yield_now();
                } else {
                    std::thread::sleep(Duration::from_millis(1));
                }
                Ok(())
            }
            Err(e) => Err(anyhow!("GetEvent: {e}")),
        }
    }

    /// 带上时间戳的输入样本
    fn sample(&mut self, buf: &IMFMediaBuffer) -> Result<IMFSample> {
        unsafe {
            let sample = MFCreateSample()?;
            sample.AddBuffer(buf)?;
            let (pts, dur) = self.pts.next(Instant::now(), self.fps);
            sample.SetSampleTime(pts)?;
            sample.SetSampleDuration(dur)?;
            Ok(sample)
        }
    }

    /// GPU 上的 NV12 纹理（不复制，编码器直接读）
    fn texture_input(&mut self, tex: &ID3D11Texture2D) -> Result<IMFSample> {
        unsafe {
            let buf = MFCreateDXGISurfaceBuffer(&ID3D11Texture2D::IID, tex, 0, false)
                .context("MFCreateDXGISurfaceBuffer")?;
            // 不设置长度的话有的编码器当它是空的
            if let Ok(b2) = buf.cast::<IMF2DBuffer>()
                && let Ok(len) = b2.GetContiguousLength()
            {
                buf.SetCurrentLength(len)?;
            }
            self.sample(&buf)
        }
    }

    fn make_input(&mut self, bgra: &[u8]) -> Result<IMFSample> {
        let (w, h) = (self.info.width, self.info.height);
        let y_len = (w * h) as usize;
        let len = y_len + y_len / 2;
        unsafe {
            let buf = MFCreateMemoryBuffer(len as u32)?;
            let mut ptr = std::ptr::null_mut();
            buf.Lock(&mut ptr, None, None)?;
            let dst = std::slice::from_raw_parts_mut(ptr, len);
            let (y, uv) = dst.split_at_mut(y_len);
            let mut img = YuvBiPlanarImageMut {
                y_plane: yuvutils_rs::BufferStoreMut::Borrowed(y),
                y_stride: w,
                uv_plane: yuvutils_rs::BufferStoreMut::Borrowed(uv),
                uv_stride: w,
                width: w,
                height: h,
            };
            let r = yuvutils_rs::bgra_to_yuv_nv12(
                &mut img,
                bgra,
                w * 4,
                YuvRange::Limited,
                YuvStandardMatrix::Bt709,
                YuvConversionMode::Balanced,
            );
            buf.Unlock()?;
            r.map_err(|e| anyhow!("color conversion failed: {e:?}"))?;
            buf.SetCurrentLength(len as u32)?;
            self.sample(&buf)
        }
    }

    /// 交给编码器一帧，等它编完
    fn submit(
        &mut self,
        sample: IMFSample,
        force_key: bool,
        convert_dur: Duration,
        input_start: Instant,
        cross: Option<CrossGpuTiming>,
    ) -> Result<Option<EncodedFrame>> {
        let ltr = std::mem::take(&mut self.next_ltr);
        if let Some(api) = &self.codec_api {
            unsafe {
                if force_key {
                    let _ = api.SetValue(&CODECAPI_AVEncVideoForceKeyFrame, &VARIANT::from(1u32));
                } else if self.ltr_slots > 0 {
                    // 低 16 位是可以参考的槽位，高 16 位 1：之后的帧也不再参考这之前的短期参考帧、别的槽位
                    if let Some(i) = ltr.recover {
                        api.SetValue(
                            &CODECAPI_AVEncVideoUseLTRFrame,
                            &VARIANT::from(1u32 << i | 1 << 16),
                        )
                        .context("CODECAPI_AVEncVideoUseLTRFrame")?;
                    }
                    if let Some(i) = ltr.mark {
                        api.SetValue(&CODECAPI_AVEncVideoMarkLTRFrame, &VARIANT::from(i as u32))
                            .context("CODECAPI_AVEncVideoMarkLTRFrame")?;
                    }
                }
            }
        }
        if self.events.is_none() {
            unsafe { self.transform.ProcessInput(0, &sample, 0) }.context("ProcessInput")?;
            let input_dur = input_start.elapsed();
            let output_start = Instant::now();
            let out = self.pull()?;
            self.breakdown.record(
                &self.info.name,
                self.details.path,
                convert_dur,
                input_dur,
                output_start.elapsed(),
                cross,
            );
            return Ok(out);
        }

        let deadline = Instant::now() + Duration::from_millis(1500);
        let input_wait = Instant::now();
        while self.need_input == 0 {
            self.pump(input_wait, deadline)?;
        }
        unsafe { self.transform.ProcessInput(0, &sample, 0) }.context("ProcessInput")?;
        self.need_input -= 1;
        let input_dur = input_start.elapsed();
        let output_start = Instant::now();
        // 低延迟模式下每输入一帧都会立即输出一帧
        loop {
            let output_wait = Instant::now();
            while self.have_output == 0 {
                self.pump(output_wait, deadline)?;
            }
            self.have_output -= 1;
            if let Some(f) = self.pull()? {
                self.breakdown.record(
                    &self.info.name,
                    self.details.path,
                    convert_dur,
                    input_dur,
                    output_start.elapsed(),
                    cross,
                );
                return Ok(Some(f));
            }
        }
    }

    /// 取一帧输出。`Ok(None)` 表示需要更多输入；流格式变化时会自动重新协商。
    fn pull(&mut self) -> Result<Option<EncodedFrame>> {
        for _ in 0..3 {
            let sample = if self.provides_samples {
                None
            } else {
                unsafe {
                    let s = MFCreateSample()?;
                    s.AddBuffer(&MFCreateMemoryBuffer(self.out_size)?)?;
                    Some(s)
                }
            };
            let mut out = [MFT_OUTPUT_DATA_BUFFER {
                dwStreamID: 0,
                pSample: ManuallyDrop::new(sample),
                dwStatus: 0,
                pEvents: ManuallyDrop::new(None),
            }];
            let mut status = 0u32;
            let r = unsafe { self.transform.ProcessOutput(0, &mut out, &mut status) };
            let sample = unsafe { ManuallyDrop::take(&mut out[0].pSample) };
            drop(unsafe { ManuallyDrop::take(&mut out[0].pEvents) });
            match r {
                Ok(()) => {}
                Err(e) if e.code() == MF_E_TRANSFORM_NEED_MORE_INPUT => return Ok(None),
                Err(e) if e.code() == MF_E_TRANSFORM_STREAM_CHANGE => {
                    unsafe {
                        let ty = self.transform.GetOutputAvailableType(0, 0)?;
                        self.transform.SetOutputType(0, &ty, 0)?;
                        self.seq_header = Self::sequence_header(&self.transform);
                    }
                    if self.events.is_some() {
                        // 异步 MFT 会再发一次 HaveOutput
                        return Ok(None);
                    }
                    continue;
                }
                Err(e) => bail!("ProcessOutput: {e}"),
            }
            let Some(sample) = sample else {
                return Ok(None);
            };
            return unsafe { self.read_sample(&sample) }.map(Some);
        }
        bail!("the hardware encoder keeps changing its output format")
    }

    unsafe fn read_sample(&mut self, sample: &IMFSample) -> Result<EncodedFrame> {
        unsafe {
            let buf = sample.ConvertToContiguousBuffer()?;
            let mut ptr = std::ptr::null_mut();
            let mut len = 0u32;
            buf.Lock(&mut ptr, None, Some(&mut len))?;
            let mut data = std::slice::from_raw_parts(ptr, len as usize).to_vec();
            buf.Unlock()?;
            let clean = sample.GetUINT32(&MFSampleExtension_CleanPoint).unwrap_or(0) != 0;
            // 低 16 位：这一帧标进了哪个槽位（0xFFFF：没有标）；高 16 位：参考了哪些槽位
            let ltr = sample
                .GetUINT32(&MFSampleExtension_LongTermReferenceFrameInfo)
                .ok()
                .map(|v| LtrReport {
                    marked: (v & 0xffff != 0xffff).then_some((v & 0xffff) as u8),
                    used: (v >> 16) as u16,
                });
            let key = match self.info.codec {
                Codec::H264 => clean || annexb_nal_types(&data, false).any(|t| t == 5),
                Codec::H265 => {
                    clean || annexb_nal_types(&data, true).any(|t| (16..=21).contains(&t))
                }
                Codec::AV1 | Codec::Unknown(_) => clean,
            };
            // 部分编码器只把参数集放在媒体类型里，关键帧前补上，保证控制端可以从任意关键帧开始解码
            if key && !self.seq_header.is_empty() {
                let has_ps = match self.info.codec {
                    Codec::H264 => annexb_nal_types(&data, false).any(|t| t == 7),
                    Codec::H265 => annexb_nal_types(&data, true).any(|t| t == 33),
                    // AV1 编码器会在关键帧中自带 Sequence Header OBU
                    Codec::AV1 | Codec::Unknown(_) => true,
                };
                if !has_ps {
                    let mut v = Vec::with_capacity(self.seq_header.len() + data.len());
                    v.extend_from_slice(&self.seq_header);
                    v.extend_from_slice(&data);
                    data = v;
                }
            }
            Ok(EncodedFrame { data, key, ltr })
        }
    }
}

impl VideoEncoder for MfEncoder {
    fn info(&self) -> &EncoderInfo {
        &self.info
    }

    fn details(&self) -> Option<EncoderDetails> {
        Some(self.details)
    }

    fn ltr_slots(&self) -> u8 {
        self.ltr_slots
    }

    fn set_ltr(&mut self, ctl: LtrControl) {
        self.next_ltr = ctl;
    }

    fn set_bitrate(&mut self, kbps: u32) {
        if kbps == self.kbps {
            return;
        }
        self.kbps = kbps;
        if let Some(api) = &self.codec_api {
            let bps = kbps.saturating_mul(1000);
            unsafe {
                let _ = api.SetValue(&CODECAPI_AVEncCommonMeanBitRate, &VARIANT::from(bps));
                let _ = api.SetValue(
                    &CODECAPI_AVEncCommonMaxBitRate,
                    &VARIANT::from(max_bitrate(bps, self.vendor)),
                );
                let _ = api.SetValue(&CODECAPI_AVEncCommonBufferSize, &VARIANT::from(bps / 4));
            }
        }
    }

    fn encode(&mut self, bgra: &[u8], force_key: bool) -> Result<Option<EncodedFrame>> {
        if self.gpu.is_some() {
            bail!("this encoder takes textures on the GPU");
        }
        let t0 = Instant::now();
        let sample = self.make_input(bgra)?;
        let convert_dur = t0.elapsed();
        let input_start = Instant::now();
        self.submit(sample, force_key, convert_dur, input_start, None)
    }

    fn takes_gpu(&self) -> bool {
        self.gpu.is_some()
    }

    fn encode_gpu(&mut self, frame: &GpuFrame, force_key: bool) -> Result<Option<EncodedFrame>> {
        let sync_current = force_key
            || match &self.gpu {
                Some(GpuEncoderInput::CrossGpu(inp)) => inp
                    .last_convert
                    .is_none_or(|t| t.elapsed() >= Duration::from_millis(300)),
                _ => false,
            };
        let t0 = Instant::now();
        let (tex, cross) = self
            .gpu
            .as_mut()
            .ok_or_else(|| anyhow!("this encoder takes frames in memory"))?
            .convert(frame, sync_current)?;
        let convert_dur = t0.elapsed();
        let input_start = Instant::now();
        let sample = self.texture_input(&tex)?;
        self.submit(sample, force_key, convert_dur, input_start, cross)
    }
}

impl Drop for MfEncoder {
    fn drop(&mut self) {
        self.events.take();
        self.codec_api.take();
        unsafe {
            let _ = self
                .transform
                .ProcessMessage(MFT_MESSAGE_NOTIFY_END_OF_STREAM, 0);
            let _ = self
                .transform
                .ProcessMessage(MFT_MESSAGE_NOTIFY_END_STREAMING, 0);
            if let Ok(s) = self.transform.cast::<IMFShutdown>() {
                let _ = s.Shutdown();
            }
            let _ = self.activate.ShutdownObject();
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::host::capture::{Rotation, create_device};
    use std::sync::Arc;
    use windows::Win32::Graphics::Dxgi::{
        CreateDXGIFactory1, DXGI_ADAPTER_FLAG_SOFTWARE, IDXGIFactory1,
    };

    /// 每块显卡（不含软件渲染）上带视频支持的设备。没有显卡的机器上为空
    fn sources() -> Vec<(String, Arc<D3dSource>)> {
        let mut out = Vec::new();
        unsafe {
            let Ok(factory) = CreateDXGIFactory1::<IDXGIFactory1>() else {
                return out;
            };
            let mut i = 0;
            while let Ok(adapter) = factory.EnumAdapters1(i) {
                i += 1;
                let Ok(desc) = adapter.GetDesc1() else {
                    continue;
                };
                if desc.Flags & DXGI_ADAPTER_FLAG_SOFTWARE.0 as u32 != 0 {
                    continue;
                }
                let name = String::from_utf16_lossy(&desc.Description)
                    .trim_end_matches('\0')
                    .to_string();
                match create_device(&adapter) {
                    Ok((d, c, true)) => out.push((name, Arc::new(D3dSource::new(d, c).unwrap()))),
                    Ok(_) => println!("{name}: no video support"),
                    Err(e) => println!("{name}: {e:#}"),
                }
            }
        }
        out
    }

    /// GPU 上的画面（没有旋转过的方向）：左半边红、右半边蓝
    fn two_colors(src: &Arc<D3dSource>, w: u32, h: u32, rotation: Rotation) -> GpuFrame {
        let g = GpuFrame::new(src.clone(), w, h, rotation).unwrap();
        let mut px = vec![0u8; (w * h * 4) as usize];
        for (i, p) in px.as_chunks_mut::<4>().0.iter_mut().enumerate() {
            let x = i as u32 % w;
            *p = if x < w / 2 {
                [0, 0, 255, 255]
            } else {
                [255, 0, 0, 255]
            };
        }
        unsafe {
            src.context()
                .UpdateSubresource(g.texture(), 0, None, px.as_ptr().cast(), w * 4, 0);
        }
        g
    }

    /// NV12 纹理读回来：(Y 平面, UV 平面)，都是紧密排列的
    fn read_nv12(src: &D3dSource, tex: &ID3D11Texture2D, w: u32, h: u32) -> (Vec<u8>, Vec<u8>) {
        let desc = D3D11_TEXTURE2D_DESC {
            Width: w,
            Height: h,
            MipLevels: 1,
            ArraySize: 1,
            Format: DXGI_FORMAT_NV12,
            SampleDesc: DXGI_SAMPLE_DESC {
                Count: 1,
                Quality: 0,
            },
            Usage: D3D11_USAGE_STAGING,
            BindFlags: 0,
            CPUAccessFlags: D3D11_CPU_ACCESS_READ.0 as u32,
            MiscFlags: 0,
        };
        unsafe {
            let mut staging = None;
            src.device()
                .CreateTexture2D(&desc, None, Some(&mut staging))
                .unwrap();
            let staging = staging.unwrap();
            let ctx = src.context();
            ctx.CopyResource(&staging, tex);
            let mut m = D3D11_MAPPED_SUBRESOURCE::default();
            ctx.Map(&staging, 0, D3D11_MAP_READ, 0, Some(&mut m))
                .unwrap();
            let pitch = m.RowPitch as usize;
            let base = m.pData as *const u8;
            let rows = |offset: usize, n: u32| -> Vec<u8> {
                (0..n as usize)
                    .flat_map(|y| {
                        std::slice::from_raw_parts(base.add(offset + y * pitch), w as usize)
                            .to_vec()
                    })
                    .collect()
            };
            // UV 平面紧接在 Y 平面后面
            let planes = (rows(0, h), rows(pitch * h as usize, h / 2));
            ctx.Unmap(&staging, 0);
            planes
        }
    }

    /// 视频处理器缩放、旋转、转换颜色：BT.709 有限范围（和内存那条路的 yuvutils 一样），
    /// 旋转方向和读回内存时转的（`capture/dxgi.rs` 的 copy_rotated）一致
    #[test]
    fn video_processor_scales_rotates_and_converts() {
        // BT.709 有限范围：红 Y=63 U=102 V=240；蓝 Y=32 U=240 V=118
        const RED: [u8; 3] = [63, 102, 240];
        const BLUE: [u8; 3] = [32, 240, 118];
        for (name, src) in sources() {
            for (rotation, (w, h)) in [
                (Rotation::None, (128u32, 64u32)),
                (Rotation::R90, (64, 128)),
                (Rotation::R180, (128, 64)),
                (Rotation::R270, (64, 128)),
            ] {
                // 256×128 的画面缩小一半
                let g = two_colors(&src, 256, 128, rotation);
                let mut input = match GpuInput::new(&g, w, h, 30) {
                    Ok(i) => i,
                    Err(e) if rotation != Rotation::None => {
                        println!("{name} {rotation:?}: {e:#}");
                        continue;
                    }
                    Err(e) => panic!("{name}: {e:#}"),
                };
                let tex = input.convert(&g).unwrap();
                let (y, uv) = read_nv12(&src, &tex, w, h);
                let at = |x: u32, yy: u32| {
                    let c = ((yy / 2) * w + (x / 2) * 2) as usize;
                    [y[(yy * w + x) as usize], uv[c], uv[c + 1]]
                };
                // 用户看到的方向：顺时针转 90° 时画面的左边到了上边
                let (first, second) = match rotation {
                    Rotation::None => ((w / 4, h / 2), (w * 3 / 4, h / 2)),
                    Rotation::R90 => ((w / 2, h / 4), (w / 2, h * 3 / 4)),
                    Rotation::R180 => ((w * 3 / 4, h / 2), (w / 4, h / 2)),
                    Rotation::R270 => ((w / 2, h * 3 / 4), (w / 2, h / 4)),
                };
                let close = |got: [u8; 3], want: [u8; 3]| {
                    got.iter().zip(want).all(|(g, w)| g.abs_diff(w) <= 3)
                };
                let (red, blue) = (at(first.0, first.1), at(second.0, second.1));
                println!("{name} {rotation:?}: red {red:?} blue {blue:?}");
                assert!(close(red, RED), "{name} {rotation:?}: red is {red:?}");
                assert!(close(blue, BLUE), "{name} {rotation:?}: blue is {blue:?}");
            }
        }
    }

    /// 每个硬件编码器的长期参考帧：打印它报告了什么（调查用）
    #[test]
    #[ignore]
    fn ltr_probe() {
        ensure_init().unwrap();
        let (w, h) = (640u32, 360u32);
        let frame = |i: u32| {
            let mut px = vec![0u8; (w * h * 4) as usize];
            for (j, p) in px.as_chunks_mut::<4>().0.iter_mut().enumerate() {
                let (x, y) = (j as u32 % w, j as u32 / w);
                *p = [
                    ((x + i * 7) % 256) as u8,
                    ((y + i * 3) % 256) as u8,
                    (x ^ y) as u8,
                    255,
                ];
            }
            px
        };
        for codec in [Codec::H264, Codec::H265, Codec::AV1] {
            for activate in enum_hardware(codec) {
                let name = friendly_name(&activate);
                let mut e = match unsafe {
                    MfEncoder::open_opts(
                        activate.clone(),
                        &name,
                        codec,
                        w,
                        h,
                        30,
                        2000,
                        None,
                        None,
                        true,
                    )
                } {
                    Ok(e) => e,
                    Err(err) => {
                        println!("{name} {codec:?}: {err:#}");
                        continue;
                    }
                };
                println!("{name} {codec:?}: ltr_slots {}", e.ltr_slots);
                e.ltr_slots = LTR_SLOTS;
                for i in 0..16u32 {
                    let ctl = match i {
                        5 => LtrControl {
                            mark: Some(1),
                            recover: None,
                        },
                        8 => LtrControl {
                            mark: Some(0),
                            recover: None,
                        },
                        12 => LtrControl {
                            mark: None,
                            recover: Some(1),
                        },
                        _ => LtrControl::default(),
                    };
                    e.set_ltr(ctl);
                    match e.encode(&frame(i), i == 0) {
                        Ok(Some(f)) => println!(
                            "  {i}: key {} {} bytes {:?} ctl {ctl:?}",
                            f.key,
                            f.data.len(),
                            f.ltr
                        ),
                        Ok(None) => println!("  {i}: none"),
                        Err(err) => println!("  {i}: {err:#}"),
                    }
                }
            }
        }
    }

    /// ffmpeg 严格模式（`-err_detect explode`：码流有一点问题就报错）解出来的每一帧的 MD5。没装 ffmpeg 时为 `None`
    fn ffmpeg_md5(codec: Codec, stream: &[u8], tag: &str) -> Option<Vec<String>> {
        let path = std::env::temp_dir().join(format!("airhand-{}-{tag}.bin", std::process::id()));
        std::fs::write(&path, stream).unwrap();
        let format = match codec {
            Codec::H265 => "hevc",
            Codec::AV1 => "obu",
            _ => "h264",
        };
        // HEVC 的参考帧集里可以列着不再用来预测、只是留着的帧（RefPicSetStFoll），恢复帧就列着被放弃的帧：标准允许它们不在，
        // ffmpeg 的严格模式却当它是错。HEVC 只看解出来的对不对
        let strict: &[&str] = if codec == Codec::H265 {
            &[]
        } else {
            &["-err_detect", "explode"]
        };
        let out = std::process::Command::new("ffmpeg")
            .args(["-hide_banner", "-loglevel", "error"])
            .args(strict)
            .args(["-f", format, "-i"])
            .arg(&path)
            .args(["-f", "framemd5", "-"])
            .output();
        let _ = std::fs::remove_file(&path);
        let out = out.ok()?;
        let stderr = String::from_utf8_lossy(&out.stderr);
        assert!(out.status.success(), "ffmpeg ({tag}): {stderr}");
        if !stderr.is_empty() {
            println!("  ffmpeg ({codec:?} {tag}): {}", stderr.trim());
        }
        assert!(
            strict.is_empty() || stderr.is_empty(),
            "ffmpeg ({tag}): {stderr}"
        );
        let text = String::from_utf8(out.stdout).unwrap();
        Some(
            text.lines()
                .filter(|l| !l.starts_with('#'))
                .filter_map(|l| l.rsplit(',').next().map(|m| m.trim().to_string()))
                .collect(),
        )
    }

    /// 长期参考帧恢复（参考帧失效）：丢掉中间几帧，从长期参考帧恢复的那一帧和之后的帧照样解得出来，
    /// 而且和一帧不丢时解出来的一模一样（它们只参考了那个长期参考帧）。每个支持长期参考帧的硬件编码器都检查它报告的；
    /// 装了 ffmpeg 的话再用它解一遍（浏览器的软件 H.264 解码也是它）。OpenH264 的解码器不支持这样用长期参考帧
    /// （一帧不丢也报参考帧丢了），不能拿来对照
    #[test]
    fn ltr_recovery_decodes_without_the_lost_frames() {
        ensure_init().unwrap();
        let (w, h) = (640u32, 360u32);
        let picture = |i: u32| {
            let mut px = vec![0u8; (w * h * 4) as usize];
            for (j, p) in px.as_chunks_mut::<4>().0.iter_mut().enumerate() {
                let (x, y) = (j as u32 % w, j as u32 / w);
                *p = [
                    ((x + i * 9) % 256) as u8,
                    ((y + i * 5) % 256) as u8,
                    ((x ^ y) + i) as u8,
                    255,
                ];
            }
            px
        };
        let mut tested = 0;
        let encoders = [Codec::H264, Codec::H265, Codec::AV1]
            .into_iter()
            .flat_map(|c| enum_hardware(c).into_iter().map(move |a| (c, a)));
        for (codec, activate) in encoders {
            let name = format!("{} ({codec:?})", friendly_name(&activate));
            let Ok(mut e) = (unsafe {
                MfEncoder::open_opts(
                    activate.clone(),
                    &name,
                    codec,
                    w,
                    h,
                    30,
                    3000,
                    None,
                    None,
                    true,
                )
            }) else {
                continue;
            };
            if e.ltr_slots() == 0 {
                println!("{name}: no long-term reference frames");
                continue;
            }
            // 第 6 帧标进 1 号槽位；第 7、8、9 帧"丢了"；第 10 帧只参考 1 号槽位（第 6 帧）
            let mut frames = Vec::new();
            for i in 0..15u32 {
                let ctl = match i {
                    6 => LtrControl {
                        mark: Some(1),
                        recover: None,
                    },
                    10 => LtrControl {
                        mark: None,
                        recover: Some(1),
                    },
                    _ => LtrControl::default(),
                };
                e.set_ltr(ctl);
                let f = e.encode(&picture(i), i == 0).unwrap().expect("no output");
                assert_eq!(f.key, i == 0, "{name}: frame {i}");
                if i == 6 {
                    assert_eq!(f.ltr.unwrap().marked, Some(1), "{name}");
                }
                if i == 10 {
                    assert_eq!(f.ltr.unwrap().used, 0b10, "{name}");
                }
                frames.push(f.data);
            }
            let stream = |skip: &[usize]| -> Vec<u8> {
                let kept = frames.iter().enumerate().filter(|(i, _)| !skip.contains(i));
                kept.flat_map(|(_, f)| f.clone()).collect()
            };
            let (Some(all), Some(lossy)) = (
                ffmpeg_md5(codec, &stream(&[]), "full"),
                ffmpeg_md5(codec, &stream(&[7, 8, 9]), "lossy"),
            ) else {
                println!("{name}: ffmpeg isn't installed, not decoding");
                continue;
            };
            assert_eq!((all.len(), lossy.len()), (15, 12), "{name}");
            assert_eq!(all[..7], lossy[..7], "{name}");
            assert_eq!(
                all[10..],
                lossy[7..],
                "{name}: the frames after the recovery decode differently without frames 7-9"
            );
            println!("{name}: recovered from a long-term reference frame");
            tested += 1;
        }
        println!("{tested} encoders decoded");
    }

    /// 每块显卡上：同一块显卡的硬件编码器直接编码 GPU 上的画面；只要有硬件 H.264 编码器，至少一块显卡上要成功
    #[test]
    fn gpu_zero_copy_on_every_adapter() {
        let mut any = false;
        for (name, src) in sources() {
            for codec in [Codec::H264, Codec::H265, Codec::AV1] {
                let g = two_colors(&src, 1920, 1080, Rotation::None);
                let mut e = match MfEncoder::open_any(codec, 1280, 720, 30, 4000, Some(&g)) {
                    Ok(e) => e,
                    Err(e) => {
                        println!("{name} {codec:?}: {e:#}");
                        continue;
                    }
                };
                assert!(e.takes_gpu());
                any |= codec == Codec::H264;
                let mut sizes = Vec::new();
                for i in 0..6 {
                    let t = Instant::now();
                    let f = e
                        .encode_gpu(&g, i == 0 || i == 4)
                        .unwrap()
                        .expect("no output");
                    assert!(!f.data.is_empty());
                    if i == 0 || i == 4 {
                        assert!(f.key, "{name} {codec:?}: frame {i} isn't a keyframe");
                    }
                    sizes.push((f.data.len(), t.elapsed()));
                }
                // 内存里的画面不收
                assert!(e.encode(&[0; 1280 * 720 * 4], false).is_err());
                println!("{name} {codec:?}: {} {sizes:?}", e.info.name);
            }
        }
        let hw = has_hardware(Codec::H264);
        assert!(
            any || !hw,
            "there's a hardware H.264 encoder but GPU zero-copy didn't work"
        );
    }

    #[test]
    fn pts_clock_clamps_long_idle_gaps() {
        let mut pts = PtsClock::default();
        let t0 = Instant::now();
        let (p0, dur) = pts.next(t0, 60);
        assert_eq!(p0, 0);
        assert_eq!(dur, 166_666);
        let (p1, _) = pts.next(t0 + Duration::from_millis(16), 60);
        assert_eq!(p1, 160_000);
        // 桌面静止 5 秒后恢复，按 1/fps 步进而不是跳变 5 秒
        let (p2, _) = pts.next(t0 + Duration::from_secs(5), 60);
        assert_eq!(p2, p1 + dur);
        let (p3, _) = pts.next(t0 + Duration::from_secs(5) + Duration::from_millis(16), 60);
        assert_eq!(p3, p2 + 160_000);
    }

    #[test]
    fn vendor_classification_and_candidate_ranking() {
        assert_eq!(classify_vendor("Unknown", Some(0x10DE)), GpuVendor::Nvidia);
        assert_eq!(classify_vendor("Unknown", Some(0x1002)), GpuVendor::Amd);
        assert_eq!(classify_vendor("Unknown", Some(0x8086)), GpuVendor::Intel);
        assert_eq!(
            classify_vendor("NVIDIA H.264 Encoder MFT", None),
            GpuVendor::Nvidia
        );
        assert_eq!(classify_vendor("AMDh264Encoder", None), GpuVendor::Amd);
        assert_eq!(
            classify_vendor("Intel(R) Quick Sync Video H.264 Encoder MFT", None),
            GpuVendor::Intel
        );
        assert_eq!(quality_vs_speed(GpuVendor::Amd), 0);
        assert_eq!(quality_vs_speed(GpuVendor::Intel), 15);
        assert_eq!(quality_vs_speed(GpuVendor::Nvidia), 0);

        assert_eq!(parse_encoder_prefer(None), EncoderPrefer::Auto);
        assert_eq!(parse_encoder_prefer(Some("NVIDIA")), EncoderPrefer::Nvidia);
        assert_eq!(parse_encoder_prefer(Some("amd")), EncoderPrefer::Amd);
        assert_eq!(parse_encoder_prefer(Some("Intel")), EncoderPrefer::Intel);

        assert_eq!(max_bitrate(10_000_000, GpuVendor::Amd), 12_000_000);
        assert_eq!(max_bitrate(10_000_000, GpuVendor::Intel), 15_000_000);
        assert_eq!(max_bitrate(10_000_000, GpuVendor::Nvidia), 15_000_000);

        // 默认 auto 下：同卡 zero_copy 严格优先于跨卡 cross_gpu（即使跨卡是 NVIDIA）
        let auto = crate::config::EncoderGpuPreference::Auto;
        let nv_cross = rank_candidate(EncoderPrefer::Auto, auto, GpuVendor::Nvidia, false, 1);
        let amd_same = rank_candidate(EncoderPrefer::Auto, auto, GpuVendor::Amd, true, 0);
        assert!(amd_same < nv_cross);
        let intel_same = rank_candidate(EncoderPrefer::Auto, auto, GpuVendor::Intel, true, 0);
        assert!(intel_same < nv_cross);
        let nv_same = rank_candidate(EncoderPrefer::Auto, auto, GpuVendor::Nvidia, true, 1);
        assert!(nv_same < amd_same);

        // 偏好 Integrated 时：核显同卡零拷贝优先于独显跨卡
        let integrated = crate::config::EncoderGpuPreference::Integrated;
        assert!(
            rank_candidate(EncoderPrefer::Auto, integrated, GpuVendor::Amd, true, 0)
                < rank_candidate(EncoderPrefer::Auto, integrated, GpuVendor::Nvidia, false, 1)
        );
        assert!(
            rank_candidate(EncoderPrefer::Auto, integrated, GpuVendor::Intel, true, 0)
                < rank_candidate(EncoderPrefer::Auto, integrated, GpuVendor::Nvidia, false, 1)
        );

        // 偏好 Discrete 时：独显（NVIDIA / 跨卡独显）优先于核显同卡
        let discrete = crate::config::EncoderGpuPreference::Discrete;
        assert!(
            rank_candidate(EncoderPrefer::Auto, discrete, GpuVendor::Nvidia, false, 1)
                < rank_candidate(EncoderPrefer::Auto, discrete, GpuVendor::Amd, true, 0)
        );
        assert!(
            rank_candidate(EncoderPrefer::Auto, discrete, GpuVendor::Amd, false, 1)
                < rank_candidate(EncoderPrefer::Auto, discrete, GpuVendor::Intel, true, 0)
        );

        // 显式指定 AIRHAND_ENCODER_PREFER=nvidia 时，NVIDIA 优先于 AMD 同卡
        let nv_pref = rank_candidate(EncoderPrefer::Nvidia, auto, GpuVendor::Nvidia, false, 1);
        let amd_pref_nv = rank_candidate(EncoderPrefer::Nvidia, auto, GpuVendor::Amd, true, 0);
        assert!(nv_pref < amd_pref_nv);

        // 显式指定 AIRHAND_ENCODER_PREFER=amd 时，AMD 优先于 NVIDIA
        let nv_pref_amd = rank_candidate(EncoderPrefer::Amd, auto, GpuVendor::Nvidia, false, 1);
        let amd_pref_amd = rank_candidate(EncoderPrefer::Amd, auto, GpuVendor::Amd, true, 0);
        assert!(amd_pref_amd < nv_pref_amd);

        // 均不可同卡零拷贝时（如 cross_gpu AV1 或 cpu_mem）：NVIDIA > Intel > AMD
        let intel_cross = rank_candidate(EncoderPrefer::Auto, auto, GpuVendor::Intel, false, 0);
        let amd_cross = rank_candidate(EncoderPrefer::Auto, auto, GpuVendor::Amd, false, 1);
        assert!(nv_cross < intel_cross);
        assert!(intel_cross < amd_cross);
    }

    #[test]
    fn cross_gpu_staging_ring_state_machine() {
        let mut ring = StagingRing::default();
        assert!(!ring.has_pending);

        // sync_current=true 时同步读回 curr，并清零 has_pending（不把已消费的帧留到下一轮）
        assert_eq!(ring.step(true), (0, 0));
        assert!(!ring.has_pending);

        // 随后连续动态帧先预热一帧（!has_pending -> 同步读回 curr 并置 has_pending=true）
        assert_eq!(ring.step(false), (1, 1));
        assert!(ring.has_pending);

        // 从第三帧起进入异步双缓冲重叠：写 curr，读上一轮提交的 1 - curr
        assert_eq!(ring.step(false), (0, 1));
        assert!(ring.has_pending);
        assert_eq!(ring.step(false), (1, 0));
        assert!(ring.has_pending);

        // 再次遇到 sync_current=true 时丢弃旧缓存、同步读回 curr，并置 has_pending=false
        assert_eq!(ring.step(true), (0, 0));
        assert!(!ring.has_pending);
    }

    #[test]
    fn run_with_timeout_returns_none_on_hung_probe() {
        assert_eq!(
            run_with_timeout(Duration::from_millis(500), || 42),
            Some(42)
        );
        assert_eq!(
            run_with_timeout(Duration::from_millis(50), || {
                std::thread::sleep(Duration::from_millis(300));
                true
            }),
            None
        );
    }

    #[test]
    fn scaled_rects_clamp_av1_bounds_and_aperture() {
        let (src, dst) = scaled_source_and_dest_rects(1921, 1081, 1920, 1080, 0);
        assert_eq!((src.right, src.bottom), (1920, 1080));
        assert_eq!((dst.right, dst.bottom), (1920, 1080));

        let (src_rot, dst_rot) = scaled_source_and_dest_rects(1081, 1921, 1920, 1080, 90);
        assert_eq!((src_rot.right, src_rot.bottom), (1080, 1920));
        assert_eq!((dst_rot.right, dst_rot.bottom), (1920, 1080));

        let (src_ns, dst_ns) = scaled_source_and_dest_rects(1366, 768, 1280, 720, 0);
        assert_eq!((src_ns.right, src_ns.bottom), (1366, 768));
        assert_eq!((dst_ns.right, dst_ns.bottom), (1280, 720));

        let blob = visible_video_area(1366, 768);
        assert_eq!(blob.len(), size_of::<MFVideoArea>());
    }
}
