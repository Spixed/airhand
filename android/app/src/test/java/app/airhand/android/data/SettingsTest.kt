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

    /** 顶部状态浮窗、自动旋转与双击浮标开关键盘：默认值与持久化 */
    @Test
    fun displayAndInteractionPreferences() {
        val def = Settings()
        assertFalse(def.showStats)
        assertTrue(def.autoRotate)
        assertFalse(def.doubleTapKeyboard)
        val parsedEmpty = Settings.parse(JSONObject())
        assertFalse(parsedEmpty.showStats)
        assertTrue(parsedEmpty.autoRotate)
        assertFalse(parsedEmpty.doubleTapKeyboard)
        val custom = Settings(showStats = true, autoRotate = false, doubleTapKeyboard = true)
        assertEquals(custom, Settings.parse(custom.toJson()))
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
}
