/** 轨道 A 随机码字符表（排除 0/O/1/I/l），与 Rust airhand_proto::PAIRING_CHARSET 一致 */
const PAIRING_CHARSET = new Set("23456789ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz");

/** 清洗控制码输入：仅保留数字，最多 6 位 */
export function normalizeCodeDigits(raw: string): string {
  return raw.replace(/\D/g, "").slice(0, 6);
}

/** 校验是否为合法的 6 位控制码（100000..=999999） */
export function isValidControlCode(code: string): boolean {
  return /^[1-9]\d{5}$/.test(code);
}

/** 判断仅去除空白字符后是否为 8 位轨道 A 临时配对码（不剥离连字符，以免误伤含 `-` 的固定密码） */
export function isTempPairingCode(raw: string): boolean {
  const stripped = raw.replace(/\s+/g, "");
  return stripped.length === 8 && [...stripped].every((ch) => PAIRING_CHARSET.has(ch));
}

/**
 * 规范化发起连接时提交的配对码/固定密码：
 * - 若为轨道 A 8 位临时码（如 "Ab23 Cd45"），去掉空白字符（保留大小写）
 * - 否则保留固定密码原文（含 `-`）并只去首尾空白
 */
export function normalizePairingInput(raw: string): string {
  const trimmed = raw.trim();
  if (!trimmed) return "";
  if (isTempPairingCode(trimmed)) return trimmed.replace(/\s+/g, "");
  const digitsOnly = trimmed.replace(/[\s-]+/g, "");
  if (/^\d{6}$/.test(digitsOnly)) return digitsOnly;
  return trimmed;
}

/** 校验配对码或固定密码是否可用于发送（8位临时码 或 8..64位固定密码） */
export function isValidPairingInput(raw: string): boolean {
  const norm = normalizePairingInput(raw);
  if (norm.length === 8 && isTempPairingCode(norm)) return true;
  return norm.length >= 8 && norm.length <= 64 && !/[\s\p{C}]/u.test(norm);
}

/** 格式化「复制并分享」文案 */
export function formatShareInvite(formattedControlCode: string, formattedPairingCode?: string | null): string {
  const lines = ["Airhand 远程协助", `设备 ID：${formattedControlCode}`];
  if (formattedPairingCode?.trim()) {
    const raw = formattedPairingCode.trim();
    const formatted = isTempPairingCode(raw)
      ? (() => {
          const clean = raw.replace(/\s+/g, "");
          return `${clean.slice(0, 4)} ${clean.slice(4)}`;
        })()
      : raw;
    lines.push(`验证码：${formatted}`);
  }
  return lines.join("\n");
}

export interface ParsedInvite {
  code: string;
  pairing: string | null;
}

/**
 * 从剪贴板文本中解析分享的设备 ID（与可选验证码）。
 * 例如：
 *   Airhand 远程协助
 *   设备 ID：123 456
 *   验证码：Ab23 Cd45
 */
export function parseInviteText(text: string): ParsedInvite | null {
  const raw = text.trim();
  if (!raw) return null;

  // 优先匹配带“设备 ID / Device ID / ID”标签的行
  let code: string | null = null;
  const idMatch = raw.match(/(?:设备\s*ID|Device\s*ID|控制码|Code|ID)\s*[:：]\s*([1-9](?:[\s-]?\d){5})/i);
  if (idMatch) {
    const digits = idMatch[1].replace(/\D/g, "");
    if (isValidControlCode(digits)) code = digits;
  }

  // 若无明确标签但带有 Airhand 分享上下文，匹配独立 6 位数字组（如 123 456 或 123456）
  if (!code && /airhand/i.test(raw)) {
    const fallbackId = raw.match(/\b([1-9]\d{2}\s*-?\s*\d{3})\b/);
    if (fallbackId) {
      const digits = fallbackId[1].replace(/\D/g, "");
      if (isValidControlCode(digits)) code = digits;
    }
  }

  if (!code) return null;

  let pairing: string | null = null;
  const pairMatch = raw.match(/(?:验证码|配对码|固定密码|密码|Pairing(?:\s*Code)?|Password|PIN)\s*[:：]\s*([^\s\r\n]+(?:[ \t]+[^\s\r\n]+)?)/i);
  if (pairMatch) {
    const lineTail = pairMatch[1].trim();
    // 轨道 A 临时码使用空格分隔（"Ab23 Cd45"）；含 `-` 的视为轨道 B 固定密码原文
    const spaceTwoGroup = lineTail.match(/^([2-9A-Za-z]{4}[ \t]+[2-9A-Za-z]{4})(?:[ \t]|$)/);
    const candidate =
      spaceTwoGroup && isTempPairingCode(spaceTwoGroup[1])
        ? spaceTwoGroup[1]
        : lineTail.split(/\s+/)[0];
    const norm = normalizePairingInput(candidate);
    if (isValidPairingInput(norm)) pairing = norm;
  }

  return { code, pairing };
}
