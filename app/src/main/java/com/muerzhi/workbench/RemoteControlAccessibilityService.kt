package com.muerzhi.workbench

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Path
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import org.json.JSONObject

class RemoteControlAccessibilityService : AccessibilityService() {

    companion object {
        @Volatile
        var instance: RemoteControlAccessibilityService? = null
            private set

        fun isRunning(): Boolean = instance != null
    }

    private val mainHandler = Handler(Looper.getMainLooper())

    // 连续触控状态机（支持真实拖拽与快速点击）
    private var gestureSeq = 0L
    private var isTouchDown = false
    private var gestureInFlight = false
    private var activeStroke: GestureDescription.StrokeDescription? = null
    private var lastX = 0f
    private var lastY = 0f
    private var pendingMoveX: Float? = null
    private var pendingMoveY: Float? = null
    private var pendingUp = false

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // 无需主动监听事件，仅用于执行远程手势与全局按键
    }

    override fun onInterrupt() {}

    override fun onDestroy() {
        if (instance === this) {
            instance = null
        }
        super.onDestroy()
    }

    fun handleCommand(json: JSONObject) {
        when (json.optString("type")) {
            "touch" -> {
                val action = json.optString("action")
                val nx = json.optDouble("x", 0.5).toFloat().coerceIn(0f, 1f)
                val ny = json.optDouble("y", 0.5).toFloat().coerceIn(0f, 1f)
                mainHandler.post { handleTouch(action, nx, ny) }
            }
            "scroll" -> {
                val nx = json.optDouble("x", 0.5).toFloat().coerceIn(0f, 1f)
                val ny = json.optDouble("y", 0.5).toFloat().coerceIn(0f, 1f)
                val dy = json.optInt("dy", 1)
                mainHandler.post { handleScroll(nx, ny, dy) }
            }
            "key" -> {
                val code = json.optString("code")
                mainHandler.post { handleKey(code) }
            }
            "text" -> {
                val text = json.optString("text", "")
                if (text.isNotEmpty()) {
                    mainHandler.post { handleText(text) }
                }
            }
        }
    }

    private fun getScreenSize(): Pair<Float, Float> {
        val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = wm.maximumWindowMetrics.bounds
            bounds.width().toFloat() to bounds.height().toFloat()
        } else {
            val dm = android.util.DisplayMetrics()
            @Suppress("DEPRECATION")
            wm.defaultDisplay.getRealMetrics(dm)
            dm.widthPixels.toFloat() to dm.heightPixels.toFloat()
        }
    }

    private fun toScreenCoords(nx: Float, ny: Float): Pair<Float, Float> {
        val (w, h) = getScreenSize()
        return (nx * w).coerceIn(1f, (w - 1f).coerceAtLeast(1f)) to
            (ny * h).coerceIn(1f, (h - 1f).coerceAtLeast(1f))
    }

    private fun handleTouch(action: String, nx: Float, ny: Float) {
        val (px, py) = toScreenCoords(nx, ny)
        when (action) {
            "down" -> {
                val seq = ++gestureSeq
                isTouchDown = true
                pendingUp = false
                pendingMoveX = null
                pendingMoveY = null
                lastX = px
                lastY = py

                val path = Path().apply { moveTo(px, py) }
                val stroke = GestureDescription.StrokeDescription(path, 0L, 16L, true)
                activeStroke = stroke
                gestureInFlight = true
                dispatchStroke(stroke, seq)
            }
            "move" -> {
                if (!isTouchDown) return
                if (gestureInFlight) {
                    pendingMoveX = px
                    pendingMoveY = py
                } else if (px != lastX || py != lastY) {
                    continueTouchMove(px, py, willContinue = true, seq = gestureSeq)
                }
            }
            "up", "cancel" -> {
                if (!isTouchDown) return
                isTouchDown = false
                if (gestureInFlight) {
                    pendingMoveX = px
                    pendingMoveY = py
                    pendingUp = true
                } else {
                    continueTouchMove(px, py, willContinue = false, seq = gestureSeq)
                    activeStroke = null
                }
            }
        }
    }

    private fun continueTouchMove(px: Float, py: Float, willContinue: Boolean, seq: Long) {
        val prev = activeStroke ?: return
        val path = Path().apply {
            moveTo(lastX, lastY)
            lineTo(px, py)
        }
        lastX = px
        lastY = py
        val next = prev.continueStroke(path, 0L, 16L, willContinue)
        activeStroke = if (willContinue) next else null
        gestureInFlight = true
        dispatchStroke(next, seq)
    }

    private fun dispatchStroke(stroke: GestureDescription.StrokeDescription, seq: Long) {
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        val ok = dispatchGesture(gesture, object : GestureResultCallback() {
            override fun onCompleted(gestureDescription: GestureDescription?) {
                if (seq != gestureSeq) return
                gestureInFlight = false
                val mx = pendingMoveX
                val my = pendingMoveY
                val up = pendingUp
                pendingMoveX = null
                pendingMoveY = null
                pendingUp = false

                if (up) {
                    val targetX = mx ?: lastX
                    val targetY = my ?: lastY
                    continueTouchMove(targetX, targetY, willContinue = false, seq = seq)
                    activeStroke = null
                } else if (isTouchDown && mx != null && my != null) {
                    continueTouchMove(mx, my, willContinue = true, seq = seq)
                }
            }

            override fun onCancelled(gestureDescription: GestureDescription?) {
                if (seq != gestureSeq) return
                gestureInFlight = false
                isTouchDown = false
                pendingMoveX = null
                pendingMoveY = null
                pendingUp = false
                activeStroke = null
            }
        }, null)
        if (!ok && seq == gestureSeq) {
            gestureInFlight = false
            isTouchDown = false
            activeStroke = null
        }
    }

    private fun handleScroll(nx: Float, ny: Float, dy: Int) {
        val (px, py) = toScreenCoords(nx, ny)
        val (_, h) = getScreenSize()
        val dist = (h * 0.18f).coerceIn(120f, 380f)
        // 向下滚动 = 手指向上滑
        val targetY = if (dy > 0) (py - dist).coerceAtLeast(10f) else (py + dist).coerceAtMost(h - 10f)
        val path = Path().apply {
            moveTo(px, py)
            lineTo(px, targetY)
        }
        val stroke = GestureDescription.StrokeDescription(path, 0L, 160L)
        dispatchGesture(GestureDescription.Builder().addStroke(stroke).build(), null, null)
    }

    private fun handleKey(code: String) {
        when (code) {
            "back" -> performGlobalAction(GLOBAL_ACTION_BACK)
            "home" -> performGlobalAction(GLOBAL_ACTION_HOME)
            "recents" -> performGlobalAction(GLOBAL_ACTION_RECENTS)
            "notifications" -> performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS)
            "lock" -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN)
            }
            "power_dialog" -> performGlobalAction(GLOBAL_ACTION_POWER_DIALOG)
        }
    }

    private fun handleText(text: String) {
        val focused = findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
            ?: rootInActiveWindow?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
            ?: return

        // 密码框的 node.text 可能是掩码圆点，优先走粘贴避免覆盖真实密码
        if (!focused.isPassword) {
            val existing = if (focused.isShowingHintText) "" else focused.text?.toString().orEmpty()
            val args = Bundle().apply {
                putCharSequence(
                    AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,
                    existing + text,
                )
            }
            if (focused.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) {
                return
            }
        }

        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("muerzhi", text))
        if (!focused.performAction(AccessibilityNodeInfo.ACTION_PASTE) && focused.isPassword) {
            val args = Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
            }
            focused.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        }
    }
}
