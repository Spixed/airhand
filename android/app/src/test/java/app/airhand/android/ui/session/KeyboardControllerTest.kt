package app.airhand.android.ui.session

import android.view.InputDevice
import android.view.KeyEvent
import app.airhand.android.controller.HardwareKeyFilter
import app.airhand.android.controller.KeyMap
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 软键盘的文字、粘滞修饰键、外接键盘的按键变成什么输入事件 */
class KeyboardControllerTest {
    private val sent = ArrayList<String>()
    private var swap = false
    private val kb = KeyboardController({ swap }) { events -> events.forEach { sent += describe(it) } }

    private fun describe(e: Any): String {
        if (e !is JSONObject) return e.toString()
        return when (e.optString("type")) {
            "key" -> "${e.getString("code")}${if (e.getBoolean("down")) "↓" else "↑"}"
            "text" -> "text:${e.getString("text")}"
            else -> e.toString()
        }
    }

    @Test
    fun plainTextIsSentAsText() {
        kb.text("你好 world")
        assertEquals(listOf("text:你好 world"), sent)
    }

    @Test
    fun newlinesBecomeEnter() {
        kb.text("ls\n")
        assertEquals(listOf("text:ls", "Enter↓", "Enter↑"), sent)
    }

    @Test
    fun stickyCtrlAppliesToTheNextCharacterOnly() {
        kb.toggle(KeyboardController.Mod.CTRL)
        kb.text("c")
        kb.text("c")
        assertEquals(listOf("ControlLeft↓", "KeyC↓", "KeyC↑", "ControlLeft↑", "text:c"), sent)
        assertEquals(KeyboardController.Sticky.OFF, kb.state(KeyboardController.Mod.CTRL))
    }

    @Test
    fun lockedModifierStays() {
        kb.toggle(KeyboardController.Mod.ALT)
        kb.toggle(KeyboardController.Mod.ALT)
        assertEquals(KeyboardController.Sticky.LOCK, kb.state(KeyboardController.Mod.ALT))
        kb.press("Tab")
        kb.press("Tab")
        assertEquals(listOf("AltLeft↓", "Tab↓", "Tab↑", "AltLeft↑", "AltLeft↓", "Tab↓", "Tab↑", "AltLeft↑"), sent)
        kb.toggle(KeyboardController.Mod.ALT)
        assertEquals(KeyboardController.Sticky.OFF, kb.state(KeyboardController.Mod.ALT))
    }

    @Test
    fun shiftedSymbolsUseShift() {
        kb.toggle(KeyboardController.Mod.CTRL)
        kb.text("?")
        assertEquals(listOf("ControlLeft↓", "ShiftLeft↓", "Slash↓", "Slash↑", "ShiftLeft↑", "ControlLeft↑"), sent)
    }

    // ───────────── 外接键盘 ─────────────

    @Test
    fun physicalKeysAreSentAsPressed() {
        kb.keyDown("ShiftLeft", KeyEvent.META_SHIFT_ON)
        kb.keyDown("KeyA", KeyEvent.META_SHIFT_ON)
        kb.keyDown("KeyA", KeyEvent.META_SHIFT_ON)
        kb.keyUp("KeyA")
        kb.keyUp("ShiftLeft")
        assertEquals(listOf("ShiftLeft↓", "KeyA↓", "KeyA↓", "KeyA↑", "ShiftLeft↑"), sent)
    }

    /** Ctrl 的按下被输入法或者系统拿走了，只能从 C 的 metaState 看出来：和 C 一起按一下，C 的抬起不再发 */
    @Test
    fun modifierMissedByTheAppIsAddedFromMetaState() {
        kb.keyDown("KeyC", KeyEvent.META_CTRL_ON)
        kb.keyUp("KeyC")
        assertEquals(listOf("ControlLeft↓", "KeyC↓", "KeyC↑", "ControlLeft↑"), sent)
    }

    @Test
    fun rightModifierCountsAsHeld() {
        kb.keyDown("ControlRight", KeyEvent.META_CTRL_ON)
        kb.keyDown("KeyC", KeyEvent.META_CTRL_ON)
        assertEquals(listOf("ControlRight↓", "KeyC↓"), sent)
    }

    @Test
    fun swapTurnsCtrlIntoCommandAndBack() {
        swap = true
        kb.keyDown("ControlLeft", KeyEvent.META_CTRL_ON)
        kb.keyDown("KeyC", KeyEvent.META_CTRL_ON)
        kb.keyUp("KeyC")
        kb.keyUp("ControlLeft")
        kb.keyDown("MetaRight", KeyEvent.META_META_ON)
        kb.keyUp("MetaRight")
        assertEquals(listOf("MetaLeft↓", "KeyC↓", "KeyC↑", "MetaLeft↑", "ControlRight↓", "ControlRight↑"), sent)
    }

    @Test
    fun swapAppliesToModifierMissedByTheApp() {
        swap = true
        kb.keyDown("KeyC", KeyEvent.META_CTRL_ON)
        kb.keyUp("KeyC")
        assertEquals(listOf("MetaLeft↓", "KeyC↓", "KeyC↑", "MetaLeft↑"), sent)
    }

    /** 按着时改了开关：松开的还是按下时发的那个，对方那边不会卡着 ⌘ */
    @Test
    fun releaseMatchesWhatWasPressed() {
        swap = true
        kb.keyDown("ControlLeft", KeyEvent.META_CTRL_ON)
        swap = false
        kb.keyUp("ControlLeft")
        assertEquals(listOf("MetaLeft↓", "MetaLeft↑"), sent)
    }

    /** 快捷键栏上的修饰键写的是什么就发什么，不跟着互换 */
    @Test
    fun stickyKeysAreNotSwapped() {
        swap = true
        kb.toggle(KeyboardController.Mod.META)
        kb.keyDown("KeyC")
        kb.keyUp("KeyC")
        kb.toggle(KeyboardController.Mod.CTRL)
        kb.text("c")
        assertEquals(
            listOf("MetaLeft↓", "KeyC↓", "KeyC↑", "MetaLeft↑", "ControlLeft↓", "KeyC↓", "KeyC↑", "ControlLeft↑"),
            sent,
        )
    }

    @Test
    fun stickyModifierAlreadyHeldIsNotPressedTwice() {
        kb.keyDown("ControlLeft", KeyEvent.META_CTRL_ON)
        kb.toggle(KeyboardController.Mod.CTRL)
        kb.keyDown("KeyC", KeyEvent.META_CTRL_ON)
        kb.keyUp("KeyC")
        assertEquals(listOf("ControlLeft↓", "KeyC↓", "KeyC↑"), sent)
        assertEquals(KeyboardController.Sticky.OFF, kb.state(KeyboardController.Mod.CTRL))
    }

    /** 窗口失去焦点：按着的都松开（后按的先松），之后才到的抬起不再发 */
    @Test
    fun releaseKeysLetsGoOfEverything() {
        swap = true
        kb.keyDown("ControlLeft", KeyEvent.META_CTRL_ON)
        kb.keyDown("KeyW", KeyEvent.META_CTRL_ON)
        kb.releaseKeys()
        kb.keyUp("KeyW")
        kb.keyUp("ControlLeft")
        assertEquals(listOf("MetaLeft↓", "KeyW↓", "KeyW↑", "MetaLeft↑"), sent)
    }

    @Test
    fun dpadArrowsMapToRemoteArrowKeys() {
        assertEquals("ArrowUp", KeyMap.code(KeyEvent.KEYCODE_DPAD_UP))
        assertEquals("ArrowDown", KeyMap.code(KeyEvent.KEYCODE_DPAD_DOWN))
        assertEquals("ArrowLeft", KeyMap.code(KeyEvent.KEYCODE_DPAD_LEFT))
        assertEquals("ArrowRight", KeyMap.code(KeyEvent.KEYCODE_DPAD_RIGHT))
        for (code in listOf("ArrowUp", "ArrowDown", "ArrowLeft", "ArrowRight")) {
            kb.keyDown(code)
            kb.keyUp(code)
        }
        assertEquals(
            listOf("ArrowUp↓", "ArrowUp↑", "ArrowDown↓", "ArrowDown↑", "ArrowLeft↓", "ArrowLeft↑", "ArrowRight↓", "ArrowRight↑"),
            sent,
        )
    }

    @Test
    fun hardwareKeyFilterForwardsBluetoothAndVirtualDpadArrows() {
        // 物理键盘（isVirtual = false）：普通键与方向键都直接转发
        assertTrue(HardwareKeyFilter.shouldForwardHardwareKey(KeyEvent.KEYCODE_A, false, false, InputDevice.SOURCE_KEYBOARD))
        assertTrue(HardwareKeyFilter.shouldForwardHardwareKey(KeyEvent.KEYCODE_DPAD_UP, false, false, InputDevice.SOURCE_KEYBOARD))

        // 本地系统键绝不拦截转发
        assertFalse(HardwareKeyFilter.shouldForwardHardwareKey(KeyEvent.KEYCODE_BACK, true, false, InputDevice.SOURCE_KEYBOARD))
        assertFalse(HardwareKeyFilter.shouldForwardHardwareKey(KeyEvent.KEYCODE_DPAD_UP, true, true, InputDevice.SOURCE_DPAD))

        // 部分蓝牙/USB 键盘方向键挂在 virtual/null InputDevice 下：非组字状态必须转发，避免被焦点系统吞掉
        assertTrue(HardwareKeyFilter.shouldForwardHardwareKey(KeyEvent.KEYCODE_DPAD_LEFT, false, true, InputDevice.SOURCE_KEYBOARD, composing = false))
        assertTrue(HardwareKeyFilter.shouldForwardHardwareKey(KeyEvent.KEYCODE_DPAD_RIGHT, false, true, InputDevice.SOURCE_DPAD, composing = false))
        assertTrue(HardwareKeyFilter.shouldForwardHardwareKey(KeyEvent.KEYCODE_DPAD_DOWN, false, null, InputDevice.SOURCE_KEYBOARD, composing = false))
        assertTrue(HardwareKeyFilter.shouldForwardHardwareKey(KeyEvent.KEYCODE_DPAD_UP, false, null, 0, composing = false))

        // 输入法正在组字（选候选词）时把方向键留给 IME
        assertFalse(HardwareKeyFilter.shouldForwardHardwareKey(KeyEvent.KEYCODE_DPAD_RIGHT, false, true, InputDevice.SOURCE_KEYBOARD, composing = true))

        // 非方向键的虚拟设备事件不绕过 IME
        assertFalse(HardwareKeyFilter.shouldForwardHardwareKey(KeyEvent.KEYCODE_A, false, true, InputDevice.SOURCE_KEYBOARD, composing = false))
    }
}
