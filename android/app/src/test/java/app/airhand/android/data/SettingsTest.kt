package app.airhand.android.data

import app.airhand.android.core.Codec
import app.airhand.android.core.Preset
import app.airhand.android.core.ShortcutItem
import app.airhand.android.core.ThemeMode
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsTest {
    /** 拖动窗口时显示本地光标：默认打开（保存的设置里没有这一项也是打开），关掉之后记得住 */
    @Test
    fun localCursorIsOnByDefaultAndRemembered() {
        assertTrue(Settings().localCursor)
        assertTrue(Settings.parse(JSONObject().put("navKeys", false)).localCursor)
        val off = Settings(localCursor = false)
        assertFalse(Settings.parse(off.toJson()).localCursor)
        assertEquals(off, Settings.parse(off.toJson()))
    }

    /** 外接鼠标滚轮与双指滑动偏好：默认值、范围校验与持久化 */
    @Test
    fun wheelPreferences() {
        val old = Settings.parse(JSONObject())
        assertFalse(old.reverseWheel)
        assertEquals(100, old.wheelSpeed)
        assertEquals(WheelMode.ADAPTIVE, old.wheelMode)
        assertFalse(old.smoothWheel)
        assertEquals(100, old.touchScrollSpeed)
        assertFalse(old.touchScrollFling)
        val custom = Settings(
            reverseWheel = true,
            wheelSpeed = 5,
            wheelMode = WheelMode.LINEAR,
            smoothWheel = true,
            touchScrollSpeed = 10,
            touchScrollFling = true,
        )
        assertEquals(custom, Settings.parse(custom.toJson()))
        assertEquals(100, Settings.parse(JSONObject().put("wheelSpeed", 0)).wheelSpeed)
        assertEquals(100, Settings.parse(JSONObject().put("touchScrollSpeed", 1)).touchScrollSpeed)
        // 双指滚动能设到按 dp 换算之前的速度（密度 3 的手机是 600%）
        assertEquals(600, Settings.parse(JSONObject().put("touchScrollSpeed", 600)).touchScrollSpeed)
    }

    /** 顶部状态浮窗、屏幕方向模式与双击浮标开关键盘：默认值与持久化 */
    @Test
    fun displayAndInteractionPreferences() {
        val def = Settings()
        assertFalse(def.showStats)
        assertEquals(OrientationMode.AUTO, def.orientationMode)
        assertTrue(def.autoRotate)
        assertFalse(def.autoRotateVirtualDisplay)
        assertFalse(def.useSurfaceView)
        assertFalse(def.doubleTapKeyboard)
        val parsedEmpty = Settings.parse(JSONObject())
        assertFalse(parsedEmpty.showStats)
        assertEquals(OrientationMode.AUTO, parsedEmpty.orientationMode)
        assertFalse(parsedEmpty.autoRotateVirtualDisplay)
        assertFalse(parsedEmpty.useSurfaceView)
        assertFalse(parsedEmpty.doubleTapKeyboard)
        val custom = Settings(
            showStats = true,
            orientationMode = OrientationMode.LOCK_LANDSCAPE,
            autoRotateVirtualDisplay = true,
            useSurfaceView = true,
            doubleTapKeyboard = true,
        )
        assertEquals(custom, Settings.parse(custom.toJson()))
    }

    /** orientationMode 四态序列化与旧版 autoRotate 字段向下兼容迁移 */
    @Test
    fun orientationModeSerializationAndLegacyMigration() {
        for (mode in OrientationMode.entries) {
            val json = Settings(orientationMode = mode).toJson()
            assertEquals(mode.id, json.getString("orientationMode"))
            assertFalse(json.has("autoRotate"))
            assertEquals(mode, Settings.parse(json).orientationMode)
        }

        // 旧版 JSON 仅有 autoRotate 时平滑迁移
        val legacyTrue = Settings.parse(JSONObject().put("autoRotate", true))
        assertEquals(OrientationMode.AUTO, legacyTrue.orientationMode)
        assertTrue(legacyTrue.autoRotate)

        val legacyFalse = Settings.parse(JSONObject().put("autoRotate", false))
        assertEquals(OrientationMode.FOLLOW_REMOTE, legacyFalse.orientationMode)
        assertFalse(legacyFalse.autoRotate)

        // 同时存在 orientationMode 与 autoRotate 时以 orientationMode 为准
        val both = Settings.parse(
            JSONObject()
                .put("orientationMode", OrientationMode.LOCK_PORTRAIT.id)
                .put("autoRotate", true),
        )
        assertEquals(OrientationMode.LOCK_PORTRAIT, both.orientationMode)

        // 未知值回退到 AUTO
        val unknown = Settings.parse(JSONObject().put("orientationMode", "unknown_future_mode"))
        assertEquals(OrientationMode.AUTO, unknown.orientationMode)
    }

    @Test
    fun phase1bThemeCustomQualityAndShortcuts() {
        val def = Settings()
        assertEquals(ThemeMode.SYSTEM, def.themeMode)
        assertEquals(ThemeMode.SYSTEM, Settings.parse(JSONObject()).themeMode)
        assertEquals(ShortcutItem.DEFAULTS, def.shortcuts)
        val q = Preset.ULTRA.quality(Codec.H265)
        val customShortcuts = listOf(
            ShortcutItem("esc", "Esc", listOf("Escape"), "退出"),
            ShortcutItem("copy", "Ctrl+C", listOf("ControlLeft", "KeyC"), "复制"),
        )
        val updated = def.withQuality(q).copy(
            themeMode = ThemeMode.DARK,
            shortcuts = customShortcuts,
        )
        val parsed = Settings.parse(updated.toJson())
        assertEquals(updated, parsed)
        assertEquals("退出", parsed.shortcuts[0].subtitle)
        assertEquals(120, parsed.resolvedQuality(Codec.H264).fps)
        assertEquals(ThemeMode.DARK, parsed.themeMode)

        // 旧版无 subtitle 的 JSON 向后兼容，且重复按键/超长按键被过滤并上限 4 键
        val legacyJson = JSONObject().put(
            "shortcuts",
            JSONArray()
                .put(
                    JSONObject()
                        .put("id", "legacy_cut")
                        .put("label", "Ctrl+X")
                        .put("keys", JSONArray().put("ControlLeft").put("KeyX")),
                )
                .put(
                    JSONObject()
                        .put("id", "five")
                        .put("label", "5Keys")
                        .put("keys", JSONArray().put("ControlLeft").put("ControlLeft").put("ShiftLeft").put("AltLeft").put("KeyA").put("KeyB")),
                ),
        )
        val legacyParsed = Settings.parse(legacyJson).shortcuts
        assertEquals(2, legacyParsed.size)
        assertEquals("", legacyParsed[0].subtitle)
        assertEquals(listOf("ControlLeft", "KeyX"), legacyParsed[0].keys)
        assertEquals(listOf("ControlLeft", "ShiftLeft", "AltLeft", "KeyA"), legacyParsed[1].keys)

        // 默认编码为 auto（空字符串），且修改参数不锁死 H.264
        val autoSettings = def.withQualityParams(Preset.ULTRA.quality(Codec.H264))
        assertEquals("", autoSettings.codec)
        assertEquals(Codec.AV1, autoSettings.resolvedQuality(Codec.AV1).codec)
    }

    @Test
    fun stepD1RadialStatsCursorAndVirtualMouseSettings() {
        val def = Settings()
        assertEquals(StatsMode.OFF, def.effectiveStatsMode())
        assertTrue(def.cursorFeedback)
        assertFalse(def.virtualMouseBar)
        assertTrue(def.edgeHandleAtEnd)
        assertEquals(0.35f, def.edgeHandleYFraction, 0.001f)
        assertEquals(RadialAction.EXIT_REMOTE, def.radialUp)
        assertEquals(RadialAction.KEYBOARD, def.radialMid)
        assertEquals(RadialAction.PRIVACY_MODE, def.radialDown)

        // 旧版 showStats 布尔值兼容迁移
        assertEquals(StatsMode.COMPACT, Settings.parse(JSONObject().put("showStats", true)).effectiveStatsMode())
        assertEquals(StatsMode.OFF, Settings.parse(JSONObject().put("showStats", false)).effectiveStatsMode())

        val custom = def.withStatsMode(StatsMode.DETAILED).copy(
            cursorFeedback = false,
            virtualMouseBar = true,
            edgeHandleAtEnd = false,
            edgeHandleYFraction = 0.62f,
            radialUp = RadialAction.RESET_ZOOM,
            radialMid = RadialAction.PC_KEYBOARD,
            radialDown = RadialAction.VIRTUAL_MOUSE,
        )
        val parsed = Settings.parse(custom.toJson())
        assertEquals(custom, parsed)
        assertTrue(parsed.showStats)
        assertEquals(StatsMode.DETAILED, parsed.statsMode)

        // 越界位置与未知扇区动作回退安全值
        val clamped = Settings.parse(
            JSONObject()
                .put("edgeHandleYFraction", 99.0)
                .put("radialUp", "unknown_action"),
        )
        assertEquals(0.92f, clamped.edgeHandleYFraction, 0.001f)
        assertEquals(RadialAction.EXIT_REMOTE, clamped.radialUp)
    }
}
