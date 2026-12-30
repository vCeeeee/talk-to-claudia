package personal.cartalk

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.os.Build
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import personal.cartalk.AndroidPhone.Companion.CLAUDE
import personal.cartalk.core.ClaudeScreen
import personal.cartalk.core.PinPad
import personal.cartalk.core.UiNode

/**
 * Presses buttons in the Claude app and, if the owner turned that on, the digit keys of the lock screen. It looks at no
 * other app, stores nothing it reads, and the app has no internet permission, so nothing can be sent anywhere.
 */
class HelperService : AccessibilityService() {
    private var awake: View? = null
    private var present: View? = null
    private var warned = false

    override fun onServiceConnected() {
        instance = this
        Report.add("Helper on")
        app.talk.helperChanged()
        app.ears.begin()
    }

    override fun onUnbind(intent: Intent?): Boolean {
        gone()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        gone()
        super.onDestroy()
    }

    private fun gone() {
        if (instance !== this) return
        keepAwake(false)
        stayPresent(false)
        instance = null
        Report.add("Helper off")
        app.talk.helperChanged()
        app.ears.refresh()
    }

    override fun onInterrupt() {}

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        if (event.packageName?.contentEquals(CLAUDE) == true) app.talk.claudeChanged()
    }

    /** Copies what Claude is showing. Windows of other apps are skipped without being read. */
    fun claudeScreen(): ClaudeScreen {
        val began = SystemClock.elapsedRealtime()
        forgetOldScreen()
        val roots = mutableListOf<UiNode>()
        try {
            val copier = Copier()
            windows.mapNotNull { it.root }.filter { it.isClaude }.mapTo(roots) { copier.copy(it) }
            if (roots.isEmpty()) rootInActiveWindow?.takeIf { it.isClaude }?.let { roots += copier.copy(it) }
        } catch (e: RuntimeException) {
            Report.add("Couldn't read Claude's screen: ${e.javaClass.simpleName}")
        }
        val took = SystemClock.elapsedRealtime() - began
        if (took > 250) Report.add("Reading Claude's screen took $took ms")
        return ClaudeScreen(roots)
    }

    /**
     * Android keeps a saved copy of other apps' screens for services like this one, and it can be seconds out of date.
     * Switching the copy off and on again empties it, so the next look is at the real screen.
     */
    private fun forgetOldScreen() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        val off = setCacheEnabled(false)
        val on = setCacheEnabled(true)
        if (!(off && on) && !warned) {
            warned = true
            Report.add("Couldn't clear Android's saved copy of the screen")
        }
    }

    private val AccessibilityNodeInfo.isClaude get() = packageName?.contentEquals(CLAUDE) == true

    /** Copies elements out of Android's tree, up to a limit for all windows together. */
    private class Copier {
        private var left = 2500

        fun copy(node: AccessibilityNodeInfo, depth: Int = 0): UiNode {
            val at = Rect().also(node::getBoundsInScreen)
            val copy = UiNode(
                text = node.text?.toString().orEmpty(),
                label = node.contentDescription?.toString().orEmpty(),
                clickable = node.isClickable,
                enabled = node.isEnabled,
                left = at.left,
                top = at.top,
                right = at.right,
                bottom = at.bottom,
                source = node,
            )
            left--
            if (depth < 60) {
                for (i in 0 until node.childCount) {
                    if (left <= 0) break
                    node.getChild(i)?.let { copy.add(copy(it, depth + 1)) }
                }
            }
            return copy
        }
    }

    fun press(node: UiNode): Boolean =
        (node.source as? AccessibilityNodeInfo)?.performAction(AccessibilityNodeInfo.ACTION_CLICK) ?: false

    /** Gestures are global. Confirm the target still belongs to the active Claude window immediately before tapping. */
    fun touch(node: UiNode): Boolean {
        val target = node.source as? AccessibilityNodeInfo ?: return false
        return try {
            val metrics = resources.displayMetrics
            if (!node.canTouch(metrics.widthPixels, metrics.heightPixels)) return false
            if (!target.refresh() || !target.isClaude || !target.isVisibleToUser || !target.isEnabled) return false
            if (target.text?.toString().orEmpty() != node.text) return false
            if (target.contentDescription?.toString().orEmpty() != node.label) return false
            val bounds = Rect().also(target::getBoundsInScreen)
            if (bounds != Rect(node.left, node.top, node.right, node.bottom)) return false
            val active = rootInActiveWindow ?: return false
            if (!active.isClaude || active.windowId != target.windowId) return false
            val path = Path().apply { moveTo(node.centerX.toFloat(), node.centerY.toFloat()) }
            val tap = GestureDescription.StrokeDescription(path, 0, 60)
            dispatchGesture(GestureDescription.Builder().addStroke(tap).build(), null, null)
        } catch (e: RuntimeException) {
            Report.add("Skipped resume gesture: ${e.javaClass.simpleName}")
            false
        }
    }

    /** The digit keys of Android's own unlock screen. Asked for only by [AutoUnlock]'s owner, see there. */
    fun pinPad(): PinPad? = try {
        forgetOldScreen()
        val copier = Copier()
        PinPad.find(windows.mapNotNull { it.root }.filter { it.isSystem }.map { copier.copy(it) })
    } catch (e: RuntimeException) {
        Report.add("Couldn't read the unlock screen: ${e.javaClass.simpleName}")
        null
    }

    private val AccessibilityNodeInfo.isSystem get() = packageName?.contentEquals("com.android.systemui") == true

    fun goBack() =rootInActiveWindow?.isClaude == true && performGlobalAction(GLOBAL_ACTION_BACK)

    fun goHome() = performGlobalAction(GLOBAL_ACTION_HOME)

    fun lock() = performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN)

    /** A one-pixel invisible view that stops the phone's screen from switching off mid-conversation. */
    fun keepAwake(on: Boolean) {
        awake = overlay(awake, on, WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    /**
     * The same without keeping the screen on. Xiaomi's system freezes apps that show and record nothing, and a frozen app
     * doesn't notice that a phone call is over and it could listen again.
     */
    fun stayPresent(on: Boolean) {
        present = overlay(present, on, 0)
    }

    /** What is there afterwards. */
    private fun overlay(view: View?, on: Boolean, flags: Int): View? {
        val windows = getSystemService(WindowManager::class.java)
        try {
            if (on && view == null) {
                val layout = WindowManager.LayoutParams(
                    1,
                    1,
                    WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                    flags or
                        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                        WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
                    PixelFormat.TRANSLUCENT,
                )
                layout.gravity = Gravity.TOP or Gravity.START
                return View(this).also { windows.addView(it, layout) }
            }
            if (!on && view != null) {
                windows.removeView(view)
                return null
            }
            return view
        } catch (e: RuntimeException) {
            Report.add("Keep-awake failed: $e")
            return null
        }
    }

    companion object {
        /** The running helper, or null while it's switched off. */
        var instance: HelperService? = null
            private set
    }
}
