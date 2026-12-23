package app.airhand.android.ui.session

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** 手势：触控板 / 触屏 / 直通三种方式下，手指动作变成什么鼠标操作 */
class GesturesTest {
    private val log = ArrayList<String>()
    private val timers = FakeTimers()
    private lateinit var g: Gestures

    /** 视图 1000×500，画面占满（没有黑边） */
    private val out = object : Gestures.Out {
        override fun toRemote(x: Float, y: Float) = (x / 1000f) to (y / 500f)
        override fun contentSize() = 1000f to 500f
        override fun move(nx: Float, ny: Float) {
            log += "move %.2f %.2f".format(nx, ny)
        }

        override fun delta(nx: Float, ny: Float) {
            log += "delta %.3f %.3f".format(nx, ny)
        }

        override fun button(button: String, down: Boolean) {
            log += "$button ${if (down) "down" else "up"}"
        }

        override fun wheel(dx: Int, dy: Int) {
            log += "wheel $dx $dy"
        }

        override fun zoom(factor: Float, fx: Float, fy: Float) {
            log += "zoom"
        }

        override fun pan(dx: Float, dy: Float) {}
        override fun follow() {}
        override fun haptic() {}
        override fun ripple(x: Float, y: Float) {}
        override fun toggleKeyboard() {
            log += "keyboard"
        }

        override fun touch(id: Int, phase: String, nx: Float, ny: Float) {
            log += "touch %d %s %.2f %.2f".format(id, phase, nx, ny)
        }
    }

    class FakeTimers : Gestures.Timers {
        var now = 0L
        private val pending = ArrayList<Pair<Long, () -> Unit>>()
        override fun after(ms: Long, r: () -> Unit): Any {
            val p = (now + ms) to r
            pending += p
            return p
        }

        override fun cancel(token: Any?) {
            pending.remove(token)
        }

        fun advance(ms: Long) {
            val target = now + ms
            while (true) {
                val next = pending.filter { it.first <= target }.minByOrNull { it.first } ?: break
                pending.remove(next)
                now = next.first
                next.second()
            }
            now = target
        }
    }

    private fun p(x: Float, y: Float, id: Int = 0) = Gestures.P(id, x, y)
    private fun buttons() = log.filter { it.startsWith("left") || it.startsWith("right") || it.startsWith("middle") }

    @Before
    fun setUp() {
        g = Gestures(out, timers, slop = 10f)
    }

    @Test
    fun trackpadTapClicksAtThePointer() {
        g.mode = Gestures.Mode.TRACKPAD
        g.setCursor(0.25f, 0.5f)
        g.down(p(800f, 400f), 0)
        g.up(p(800f, 400f), 80)
        assertEquals(listOf("move 0.25 0.50", "left down", "left up"), log)
    }

    @Test
    fun trackpadSlideMovesThePointerRelatively() {
        g.mode = Gestures.Mode.TRACKPAD
        g.down(p(100f, 100f), 0)
        g.move(listOf(p(150f, 100f)), 100)
        g.move(listOf(p(200f, 100f)), 200)
        g.up(p(200f, 100f), 250)
        assertTrue(g.cursorX > 0.55f)
        assertEquals(0.5f, g.cursorY, 0.001f)
        assertTrue("no clicks: $log", buttons().isEmpty())
    }

    @Test
    fun hiddenRemoteCursorMakesTheTrackpadRelative() {
        g.mode = Gestures.Mode.TRACKPAD
        g.setCursor(0.25f, 0.5f)
        g.relative = true
        // 点一下：不先把光标挪到本机指针的位置（游戏里视角会跳）
        g.down(p(800f, 400f), 0)
        g.up(p(800f, 400f), 80)
        assertEquals(listOf("left down", "left up"), log)
        log.clear()
        // 滑动：发移动量（画面的几分之几），本机画的指针不动
        g.down(p(100f, 100f), 1000)
        g.move(listOf(p(150f, 100f)), 1100)
        g.move(listOf(p(200f, 120f)), 1200)
        g.up(p(200f, 120f), 1250)
        assertTrue("$log", log.isNotEmpty() && log.all { it.startsWith("delta ") })
        assertTrue("$log", log.any { it.startsWith("delta 0.") && !it.startsWith("delta 0.000") })
        assertEquals(0.25f, g.cursorX, 0.001f)
        assertEquals(0.5f, g.cursorY, 0.001f)
    }

    @Test
    fun touchDragBecomesRelativeWhenTheGameHidesTheCursor() {
        g.mode = Gestures.Mode.TOUCH
        g.down(p(500f, 250f), 0)
        assertFalse(g.pressing)
        g.move(listOf(p(540f, 250f)), 50)
        // 拖动开始时还是绝对坐标：移到按下的位置、按下左键
        assertEquals(listOf("move 0.50 0.50", "move 0.50 0.50", "left down", "move 0.54 0.50"), log)
        // 按着左键（RemoteView 据此在松开之前不因为光标出现就改回发位置）
        assertTrue(g.pressing)
        log.clear()
        // 游戏开始转视角，光标隐藏了：之后发手指移动了多少
        g.relative = true
        g.move(listOf(p(640f, 300f)), 100)
        g.up(p(640f, 300f), 150)
        assertEquals(listOf("delta 0.100 0.100", "left up"), log)
        assertFalse(g.pressing)
    }

    @Test
    fun trackpadLongPressDragsWithLeftButton() {
        var haptics = 0
        val trackOut = object : Gestures.Out by out {
            override fun haptic() { haptics++ }
        }
        val tg = Gestures(trackOut, timers, slop = 10f)
        tg.mode = Gestures.Mode.TRACKPAD
        tg.setCursor(0.25f, 0.5f)
        tg.down(p(100f, 100f), 0)
        timers.advance(Gestures.LONG_PRESS_MS)
        assertEquals(1, haptics)
        assertEquals(listOf("left down"), buttons())
        assertTrue(tg.pressing)
        tg.move(listOf(p(160f, 100f)), 400)
        tg.move(listOf(p(220f, 100f)), 450)
        tg.up(p(220f, 100f), 500)
        assertEquals(listOf("left down", "left up"), buttons())
        assertFalse(tg.pressing)
        assertTrue(log.any { it.startsWith("move") && it != "move 0.25 0.50" })
    }

    @Test
    fun trackpadLongPressWithoutMoveReleasesOnlyLeftButton() {
        g.mode = Gestures.Mode.TRACKPAD
        g.down(p(100f, 100f), 0)
        timers.advance(Gestures.LONG_PRESS_MS + 10)
        g.up(p(100f, 100f), 500)
        assertEquals(listOf("left down", "left up"), buttons())
        assertTrue("must not send right click: $log", log.none { it.startsWith("right") })
    }

    @Test
    fun trackpadDoubleTapDragDoesNotTriggerLeftDrag() {
        g.mode = Gestures.Mode.TRACKPAD
        g.down(p(100f, 100f), 0)
        g.up(p(100f, 100f), 60)
        g.down(p(102f, 101f), 150)
        g.move(listOf(p(160f, 101f)), 200)
        g.move(listOf(p(220f, 101f)), 250)
        g.up(p(220f, 101f), 300)
        assertEquals(listOf("left down", "left up"), buttons())
        assertFalse(g.pressing)
    }

    @Test
    fun twoFingerTapIsARightClick() {
        g.mode = Gestures.Mode.TRACKPAD
        g.down(p(100f, 100f), 0)
        g.pointerDown(p(200f, 100f, 1), listOf(p(100f, 100f), p(200f, 100f, 1)), 20)
        g.pointerUp(p(0f, 0f, 1), 1, 120)
        g.up(p(100f, 100f), 130)
        assertEquals(listOf("right down", "right up"), buttons())
    }

    @Test
    fun twoFingerDragScrollsNaturally() {
        g.mode = Gestures.Mode.TRACKPAD
        g.down(p(100f, 100f), 0)
        g.pointerDown(p(200f, 100f, 1), listOf(p(100f, 100f), p(200f, 100f, 1)), 10)
        // 手指往下 = 内容往下 = 往上滚（滚轮为正）
        g.move(listOf(p(100f, 130f), p(200f, 130f, 1)), 40)
        g.move(listOf(p(100f, 160f), p(200f, 160f, 1)), 70)
        g.pointerUp(p(0f, 0f, 1), 1, 80)
        g.up(p(100f, 160f), 90)
        val wheel = log.filter { it.startsWith("wheel") }.map { it.split(" ")[2].toInt() }
        assertTrue("wheel: $log", wheel.isNotEmpty() && wheel.all { it > 0 })
        assertTrue(buttons().isEmpty())
    }

    /** 双指滑动按屏幕密度 dp 归一化，且受 touchScrollPercent、WHEEL_STEP 和惯性开关控制 */
    @Test
    fun twoFingerScrollRespectsDensitySpeedAndFlingToggle() {
        val highDpi = Gestures(out, timers, slop = 10f, density = 3f)
        highDpi.mode = Gestures.Mode.TRACKPAD
        highDpi.touchScrollPercent = 50
        highDpi.touchScrollFling = false
        highDpi.down(p(100f, 100f), 0)
        highDpi.pointerDown(p(200f, 100f, 1), listOf(p(100f, 100f), p(200f, 100f, 1)), 10)
        // 60px / density(3) * 1.5 * 50% = 15 (< WHEEL_STEP 30，暂存余数不发小碎步)
        highDpi.move(listOf(p(100f, 160f), p(200f, 160f, 1)), 30)
        assertEquals(0, log.filter { it.startsWith("wheel") }.sumOf { it.split(" ")[2].toInt() })
        // 再滑 60px，累计 120px -> 30（正好 1 个 WHEEL_STEP）
        highDpi.move(listOf(p(100f, 220f), p(200f, 220f, 1)), 50)
        highDpi.pointerUp(p(0f, 0f, 1), 1, 60)
        highDpi.up(p(100f, 220f), 70)
        val beforeFling = log.filter { it.startsWith("wheel") }.sumOf { it.split(" ")[2].toInt() }
        assertEquals(Gestures.WHEEL_STEP, beforeFling)
        timers.advance(500L)
        val afterFling = log.filter { it.startsWith("wheel") }.sumOf { it.split(" ")[2].toInt() }
        assertEquals("fling disabled should stop immediately", beforeFling, afterFling)
    }

    /** 双指滚动每次发射均为 WHEEL_STEP 的整数倍，且多轮大行程等幅度上下滚动（即使速度不同）严格归零无漂移 */
    @Test
    fun twoFingerScrollEmitsMultiplesOfWheelStepAndIsSymmetric() {
        val g = Gestures(out, timers, slop = 10f, density = 3f)
        g.mode = Gestures.Mode.TRACKPAD
        g.touchScrollPercent = 100
        g.touchScrollFling = false
        var t = 0L
        // 10 轮大行程：先慢速下滑 810px（27 步×30px），再快速上滑 810px（9 步×90px），跨过 slop 与 WHEEL_STEP
        repeat(10) {
            g.down(p(200f, 100f), t)
            g.pointerDown(p(400f, 100f, 1), listOf(p(200f, 100f), p(400f, 100f, 1)), t + 10)
            t += 20
            var y = 100f
            repeat(27) {
                y += 30f
                g.move(listOf(p(200f, y), p(400f, y, 1)), t)
                t += 16
            }
            repeat(9) {
                y -= 90f
                g.move(listOf(p(200f, y), p(400f, y, 1)), t)
                t += 16
            }
            g.pointerUp(p(400f, y, 1), 1, t)
            g.up(p(200f, y), t + 10)
            t += 40
        }
        val events = log.filter { it.startsWith("wheel") }.map {
            val parts = it.split(" ")
            parts[1].toInt() to parts[2].toInt()
        }
        assertTrue("expected wheel events", events.isNotEmpty())
        for ((dx, dy) in events) {
            assertEquals("dx=$dx must be multiple of WHEEL_STEP", 0, dx % Gestures.WHEEL_STEP)
            assertEquals("dy=$dy must be multiple of WHEEL_STEP", 0, dy % Gestures.WHEEL_STEP)
        }
        assertEquals("symmetric up/down scroll must not drift", 0, events.sumOf { it.second })
    }

    /** 双指滚动速度的上限正好到按 dp 换算之前的速度（每像素 3），再大也不超过 */
    @Test
    fun twoFingerScrollTopsOutAtTheOldSpeed() {
        assertEquals(600, Gestures.maxScrollPercent(3f, 5))
        assertEquals(525, Gestures.maxScrollPercent(2.625f, 5))
        assertEquals(550, Gestures.maxScrollPercent(2.75f, 5))
        // 密度不到 1 的按 1 算
        assertEquals(200, Gestures.maxScrollPercent(0.75f, 5))
        for (percent in listOf(600, 1000)) {
            log.clear()
            val g = Gestures(out, timers, slop = 10f, density = 3f)
            g.mode = Gestures.Mode.TRACKPAD
            g.touchScrollPercent = percent
            g.down(p(100f, 100f), 0)
            g.pointerDown(p(200f, 100f, 1), listOf(p(100f, 100f), p(200f, 100f, 1)), 10)
            g.move(listOf(p(100f, 160f), p(200f, 160f, 1)), 30)
            g.pointerUp(p(0f, 0f, 1), 1, 40)
            g.up(p(100f, 160f), 50)
            // 60 px × 3
            assertEquals("$percent%", 180, log.filter { it.startsWith("wheel") }.sumOf { it.split(" ")[2].toInt() })
        }
    }

    @Test
    fun pinchZoomsTheView() {
        g.mode = Gestures.Mode.TOUCH
        g.down(p(400f, 200f), 0)
        g.pointerDown(p(500f, 200f, 1), listOf(p(400f, 200f), p(500f, 200f, 1)), 10)
        g.move(listOf(p(350f, 200f), p(550f, 200f, 1)), 40)
        g.pointerUp(p(0f, 0f, 1), 1, 60)
        g.up(p(350f, 200f), 70)
        assertTrue(log.contains("zoom"))
        assertTrue(buttons().isEmpty())
    }

    @Test
    fun touchTapClicksWhereTheFingerIs() {
        g.mode = Gestures.Mode.TOUCH
        g.down(p(500f, 250f), 0)
        g.up(p(500f, 250f), 60)
        assertEquals(listOf("move 0.50 0.50", "move 0.50 0.50", "left down", "left up"), log)
    }

    @Test
    fun touchLongPressDoesNotRightClick() {
        g.mode = Gestures.Mode.TOUCH
        g.down(p(250f, 125f), 0)
        timers.advance(Gestures.LONG_PRESS_MS + 10)
        g.up(p(250f, 125f), 600)
        assertTrue("touch long press must not send right or left click: $log", buttons().isEmpty())
        assertEquals(0.25f, g.cursorX, 0.001f)
    }

    @Test
    fun touchDragHoldsTheLeftButtonFromTheStart() {
        g.mode = Gestures.Mode.TOUCH
        g.down(p(100f, 100f), 0)
        g.move(listOf(p(300f, 100f)), 50)
        g.up(p(400f, 100f), 100)
        val down = log.indexOf("left down")
        assertEquals("move 0.10 0.20", log[down - 1])
        assertEquals("left up", log.last())
        assertEquals(0.4f, g.cursorX, 0.001f)
    }

    @Test
    fun passthroughQuickTap() {
        g.mode = Gestures.Mode.PASSTHROUGH
        g.down(p(100f, 100f), 0)
        g.up(p(100f, 100f), 30)
        assertEquals(listOf("left down", "left up"), buttons())
    }

    @Test
    fun passthroughHoldIsALongPressOnTheOtherSide() {
        g.mode = Gestures.Mode.PASSTHROUGH
        g.down(p(100f, 100f), 0)
        timers.advance(Gestures.PASSTHROUGH_DELAY_MS + 5)
        assertEquals(listOf("left down"), buttons())
        timers.advance(800)
        g.up(p(100f, 100f), 900)
        assertEquals(listOf("left down", "left up"), buttons())
    }

    @Test
    fun passthroughPinchDoesNotTouchTheOtherPhone() {
        g.mode = Gestures.Mode.PASSTHROUGH
        g.down(p(400f, 200f), 0)
        g.pointerDown(p(500f, 200f, 1), listOf(p(400f, 200f), p(500f, 200f, 1)), 20)
        timers.advance(200)
        g.move(listOf(p(380f, 200f), p(520f, 200f, 1)), 60)
        g.pointerUp(p(0f, 0f, 1), 1, 100)
        g.up(p(380f, 200f), 110)
        assertTrue(buttons().isEmpty())
        assertTrue(log.contains("zoom"))
    }

    @Test
    fun passthroughSwipeStartsRightAway() {
        g.mode = Gestures.Mode.PASSTHROUGH
        g.down(p(500f, 400f), 0)
        g.move(listOf(p(500f, 300f)), 16)
        g.up(p(500f, 100f), 40)
        assertEquals(listOf("left down", "left up"), buttons())
        val down = log.indexOf("left down")
        assertEquals("move 0.50 0.80", log[down - 1])
    }

    @Test
    fun threeFingerTapTogglesTheKeyboard() {
        g.mode = Gestures.Mode.TRACKPAD
        g.down(p(100f, 100f), 0)
        g.pointerDown(p(200f, 100f, 1), listOf(p(100f, 100f), p(200f, 100f, 1)), 10)
        g.pointerDown(p(300f, 100f, 2), listOf(p(100f, 100f), p(200f, 100f, 1), p(300f, 100f, 2)), 20)
        g.pointerUp(p(0f, 0f, 2), 2, 100)
        g.pointerUp(p(0f, 0f, 1), 1, 110)
        g.up(p(100f, 100f), 120)
        assertEquals(listOf("keyboard"), log.filter { it == "keyboard" })
        assertTrue(buttons().isEmpty())
    }

    @Test
    fun multitouchPassesEveryFingerThrough() {
        g.mode = Gestures.Mode.MULTITOUCH
        g.down(p(400f, 250f, id = 5), 0)
        g.pointerDown(p(600f, 250f, id = 9), listOf(p(400f, 250f, 5), p(600f, 250f, 9)), 10)
        g.move(listOf(p(300f, 250f, 5), p(700f, 250f, 9)), 30)
        // 没动的手指不重复发
        g.move(listOf(p(300f, 250f, 5), p(750f, 250f, 9)), 40)
        g.pointerUp(p(750f, 250f, 9), 1, 60)
        g.up(p(300f, 250f, 5), 70)
        assertEquals(
            listOf(
                "touch 0 down 0.40 0.50",
                "touch 1 down 0.60 0.50",
                "touch 0 move 0.30 0.50",
                "touch 1 move 0.70 0.50",
                "touch 1 move 0.75 0.50",
                "touch 1 up 0.75 0.50",
                "touch 0 up 0.30 0.50",
            ),
            log,
        )
    }

    @Test
    fun multitouchReusesFreeSlotsAndCancels() {
        g.mode = Gestures.Mode.MULTITOUCH
        g.down(p(100f, 100f, id = 0), 0)
        g.pointerDown(p(200f, 100f, id = 1), listOf(p(100f, 100f, 0), p(200f, 100f, 1)), 10)
        g.pointerUp(p(100f, 100f, 0), 1, 20)
        // 新手指用空出来的 0 号
        g.pointerDown(p(300f, 100f, id = 2), listOf(p(200f, 100f, 1), p(300f, 100f, 2)), 30)
        // 三指手势也传给对方，不开键盘
        g.pointerDown(p(400f, 100f, id = 3), listOf(p(200f, 100f, 1), p(300f, 100f, 2), p(400f, 100f, 3)), 35)
        g.cancel()
        val events = log.map { it.split(" ").take(3).joinToString(" ") }
        assertEquals(listOf("touch 0 down", "touch 1 down", "touch 0 up", "touch 0 down", "touch 2 down"), events.take(5))
        // 打断时还按着的三个点都松开（顺序不重要）
        assertEquals(setOf("touch 0 cancel", "touch 1 cancel", "touch 2 cancel"), events.drop(5).toSet())
        assertEquals(8, events.size)
        assertTrue(log.none { it == "keyboard" })
        assertTrue(buttons().isEmpty())
    }

    // ───────────── 开着游戏按键：空白处拖动转视角 ─────────────

    @Test
    fun gameKeysTouchDragTurnsTheViewWithoutTheLeftButton() {
        g.mode = Gestures.Mode.TOUCH
        g.relative = true
        g.lookGain = 2f
        g.down(p(500f, 250f), 0)
        g.move(listOf(p(540f, 250f)), 50)
        g.move(listOf(p(590f, 275f)), 100)
        g.up(p(590f, 275f), 150)
        // 不按左键（拖一下视角不该开枪），移动量乘上灵敏度；松手也不算点击
        assertEquals(listOf("delta 0.080 0.000", "delta 0.100 0.100"), log)
        assertFalse(g.pressing)
    }

    @Test
    fun gameKeysTapStillClicks() {
        g.mode = Gestures.Mode.TOUCH
        g.relative = true
        g.lookGain = 1f
        g.down(p(500f, 250f), 0)
        g.up(p(500f, 250f), 80)
        assertEquals(listOf("left down", "left up"), log)
    }

    @Test
    fun gameKeysRestingThumbNeitherRightClicksNorClicks() {
        // 转视角时拇指常常搭在屏幕上不动：不能因此开镜（右键）或者松手时开枪（左键）
        for (m in listOf(Gestures.Mode.TOUCH, Gestures.Mode.TRACKPAD)) {
            log.clear()
            g.mode = m
            g.relative = true
            g.lookGain = 1f
            val t0 = timers.now
            g.down(p(500f, 250f), t0)
            timers.advance(Gestures.LONG_PRESS_MS + 500)
            g.up(p(500f, 250f), timers.now)
            assertTrue("$m: $log", buttons().isEmpty())
        }
    }

    @Test
    fun gameKeysTrackpadLookHasNoAcceleration() {
        g.mode = Gestures.Mode.TRACKPAD
        g.relative = true
        g.lookGain = 1f
        g.down(p(100f, 100f), 0)
        g.move(listOf(p(120f, 100f)), 10)
        // 很快地划：平时会加速，转视角时不加速
        g.move(listOf(p(320f, 100f)), 20)
        g.up(p(320f, 100f), 30)
        assertEquals(listOf("delta 0.020 0.000", "delta 0.200 0.000"), log)
    }

    @Test
    fun gameKeysLeaveTheVisibleCursorAlone() {
        // 被控端显示着光标（游戏菜单）：和平时一样，拖动 = 按着左键拖
        g.mode = Gestures.Mode.TOUCH
        g.lookGain = 1f
        g.down(p(500f, 250f), 0)
        g.move(listOf(p(540f, 250f)), 50)
        g.up(p(540f, 250f), 100)
        assertEquals(listOf("left down", "left up"), buttons())
    }

    @Test
    fun accelerationIsBounded() {
        assertEquals(0.7f, Gestures.accel(0f), 0.001f)
        assertEquals(2.4f, Gestures.accel(100f), 0.001f)
        assertTrue(Gestures.accel(1f) > 1f)
    }

    /** #351：虚拟鼠标按键按住时，另一根手指在画布上滑动仅移动光标，屏蔽单击、长按与右键 */
    @Test
    fun virtualButtonHeldAllowsMoveOnlyWithoutSpuriousClicks() {
        for (m in listOf(Gestures.Mode.TRACKPAD, Gestures.Mode.TOUCH)) {
            log.clear()
            g.mode = m
            g.virtualButtonHeld = true
            g.down(p(200f, 150f), 0)
            g.move(listOf(p(320f, 180f)), 40)
            timers.advance(Gestures.LONG_PRESS_MS + 100)
            g.move(listOf(p(400f, 200f)), 500)
            // 先松开虚拟按键再抬起手指（交错顺序）也不应误发点击或 left up
            g.virtualButtonHeld = false
            g.up(p(400f, 200f), 520)
            assertTrue("$m must emit move: $log", log.any { it.startsWith("move ") })
            assertTrue("$m must not emit buttons: $log", buttons().isEmpty())

            // 双指点按也不应触发右键
            log.clear()
            g.virtualButtonHeld = true
            g.down(p(200f, 150f), 600)
            g.pointerDown(p(300f, 150f, 1), listOf(p(200f, 150f), p(300f, 150f, 1)), 620)
            g.pointerUp(p(300f, 150f, 1), 1, 680)
            g.up(p(200f, 150f), 700)
            g.virtualButtonHeld = false
            assertTrue("$m must not emit right click while held: $log", buttons().isEmpty())
        }
    }

    /** #331：双指滚动期间禁止向远端发送任何多余的光标位移事件 */
    @Test
    fun twoFingerScrollEmitsNoCursorMovement() {
        g.mode = Gestures.Mode.TRACKPAD
        g.touchScrollFling = false
        g.down(p(200f, 200f), 0)
        g.pointerDown(p(320f, 200f, 1), listOf(p(200f, 200f), p(320f, 200f, 1)), 10)
        g.move(listOf(p(200f, 240f), p(320f, 240f, 1)), 30)
        g.move(listOf(p(200f, 300f), p(320f, 300f, 1)), 50)
        g.move(listOf(p(200f, 220f), p(320f, 220f, 1)), 70)
        g.pointerUp(p(320f, 220f, 1), 1, 90)
        g.up(p(200f, 220f), 110)
        assertTrue("expected wheel events: $log", log.any { it.startsWith("wheel ") })
        assertTrue("must not move cursor while scrolling: $log", log.none { it.startsWith("move ") || it.startsWith("delta ") })
        assertTrue("must not emit buttons: $log", buttons().isEmpty())
    }

    @Test
    fun twoFingerLongPressClicksMiddleButton() {
        var haptics = 0
        val trackOut = object : Gestures.Out by out {
            override fun haptic() { haptics++ }
        }
        val tg = Gestures(trackOut, timers, slop = 10f)
        tg.mode = Gestures.Mode.TRACKPAD
        tg.down(p(200f, 200f), 0)
        tg.pointerDown(p(320f, 200f, 1), listOf(p(200f, 200f), p(320f, 200f, 1)), 20)
        timers.advance(Gestures.LONG_PRESS_MS - 10)
        assertTrue("must not fire early: $log", buttons().isEmpty())
        timers.advance(10)
        assertEquals(1, haptics)
        assertEquals(listOf("middle down"), buttons())
        assertTrue(tg.pressing)
        tg.pointerUp(p(320f, 200f, 1), 1, 420)
        tg.up(p(200f, 200f), 430)
        assertEquals(listOf("middle down", "middle up"), buttons())
        assertFalse(tg.pressing)
    }

    @Test
    fun twoFingerLongPressThenDragHoldsMiddleButtonAndMovesCursor() {
        g.mode = Gestures.Mode.TRACKPAD
        g.setCursor(0.5f, 0.5f)
        g.down(p(200f, 200f), 0)
        g.pointerDown(p(320f, 200f, 1), listOf(p(200f, 200f), p(320f, 200f, 1)), 20)
        timers.advance(Gestures.LONG_PRESS_MS)
        assertEquals(listOf("middle down"), buttons())
        g.move(listOf(p(260f, 200f), p(380f, 200f, 1)), 400)
        g.move(listOf(p(320f, 220f), p(440f, 220f, 1)), 450)
        assertTrue("middle drag must move cursor: $log", log.any { it.startsWith("move ") })
        assertTrue("middle drag must not scroll or zoom: $log", log.none { it.startsWith("wheel ") || it == "zoom" })
        g.pointerUp(p(440f, 220f, 1), 1, 500)
        g.up(p(320f, 220f), 510)
        assertEquals(listOf("middle down", "middle up"), buttons())
        assertFalse(g.pressing)
    }

    @Test
    fun twoFingerLongPressInTouchModeClicksAndDragsMiddleButton() {
        g.mode = Gestures.Mode.TOUCH
        g.down(p(200f, 200f), 0)
        g.pointerDown(p(400f, 200f, 1), listOf(p(200f, 200f), p(400f, 200f, 1)), 10)
        timers.advance(Gestures.LONG_PRESS_MS)
        assertEquals(listOf("middle down"), buttons())
        g.move(listOf(p(300f, 250f), p(500f, 250f, 1)), 420)
        assertTrue("touch middle drag must move to centroid: $log", log.contains("move 0.40 0.50"))
        assertTrue("touch middle drag must not scroll: $log", log.none { it.startsWith("wheel ") })
        g.pointerUp(p(500f, 250f, 1), 1, 460)
        g.up(p(300f, 250f), 470)
        assertEquals(listOf("middle down", "middle up"), buttons())
    }

    @Test
    fun twoFingerScrollOrThreeFingerTapCancelsMiddleLongPress() {
        g.mode = Gestures.Mode.TRACKPAD
        g.down(p(200f, 200f), 0)
        g.pointerDown(p(320f, 200f, 1), listOf(p(200f, 200f), p(320f, 200f, 1)), 10)
        g.move(listOf(p(200f, 260f), p(320f, 260f, 1)), 50)
        timers.advance(Gestures.LONG_PRESS_MS + 100)
        g.pointerUp(p(320f, 260f, 1), 1, 500)
        g.up(p(200f, 260f), 510)
        assertTrue("scroll before 350ms must cancel middle click: $log", buttons().isEmpty())
        assertTrue("expected wheel events: $log", log.any { it.startsWith("wheel ") })

        log.clear()
        g.down(p(100f, 100f), 600)
        g.pointerDown(p(200f, 100f, 1), listOf(p(100f, 100f), p(200f, 100f, 1)), 610)
        g.pointerDown(p(300f, 100f, 2), listOf(p(100f, 100f), p(200f, 100f, 1), p(300f, 100f, 2)), 620)
        timers.advance(Gestures.LONG_PRESS_MS + 100)
        g.pointerUp(p(300f, 100f, 2), 2, 700)
        g.pointerUp(p(200f, 100f, 1), 1, 710)
        g.up(p(100f, 100f), 720)
        assertEquals(listOf("keyboard"), log.filter { it == "keyboard" })
        assertTrue("3-finger gesture must not trigger middle click: $log", buttons().isEmpty())
    }

    @Test
    fun twoFingerLongPressDisabledInPassthroughAndWhileVirtualHeld() {
        g.mode = Gestures.Mode.PASSTHROUGH
        g.down(p(200f, 200f), 0)
        g.pointerDown(p(320f, 200f, 1), listOf(p(200f, 200f), p(320f, 200f, 1)), 10)
        timers.advance(Gestures.LONG_PRESS_MS + 100)
        g.pointerUp(p(320f, 200f, 1), 1, 500)
        g.up(p(200f, 200f), 510)
        assertTrue("passthrough must not trigger middle click: $log", buttons().isEmpty())

        log.clear()
        g.mode = Gestures.Mode.TRACKPAD
        g.virtualButtonHeld = true
        g.down(p(200f, 200f), 600)
        g.pointerDown(p(320f, 200f, 1), listOf(p(200f, 200f), p(320f, 200f, 1)), 610)
        timers.advance(Gestures.LONG_PRESS_MS + 100)
        g.pointerUp(p(320f, 200f, 1), 1, 1100)
        g.up(p(200f, 200f), 1110)
        g.virtualButtonHeld = false
        assertTrue("virtualButtonHeld must block middle click: $log", buttons().isEmpty())
    }
}
