package com.example.pa_aggressive_reminders.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.ContextThemeWrapper
import android.view.Display
import android.view.LayoutInflater
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.view.WindowManager.LayoutParams
import android.widget.Button
import android.widget.TextView
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import androidx.annotation.MainThread
import com.example.pa_aggressive_reminders.R

/** Shows at most one full-screen overlay above other apps. */
@MainThread
class OverlayController(private val context: Context) {

    private var activeOverlay: ActiveOverlay? = null

    val isShowing: Boolean get() = activeOverlay != null

    /**
     * Returns false, showing nothing, when the overlay permission is missing. Does nothing if already showing,
     * so check [isShowing] first when [onClosed] matters.
     *
     * Close stays disabled for [cooldownSeconds], clamped to 0..60. [onClosed] runs once the overlay is fully
     * removed, so it may call [show] again; `dismissedByUser` is true only for a tap on Close.
     */
    fun show(
        title: String,
        description: String,
        cooldownSeconds: Int = OverlayCooldown.DEFAULT_SECONDS,
        onClosed: ((dismissedByUser: Boolean) -> Unit)? = null,
    ): Boolean {
        if (!Settings.canDrawOverlays(context)) return false
        if (activeOverlay != null) return true

        val display = context.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)
        val windowContext = ContextThemeWrapper(
            context.createWindowContext(display, LayoutParams.TYPE_APPLICATION_OVERLAY, null),
            R.style.Theme_Pa_aggressive_reminders,
        )
        val windowManager = windowContext.getSystemService(WindowManager::class.java)
        val view = createView(windowContext, title, description)
        val deadlineMs = OverlayCooldown.deadlineMillis(SystemClock.elapsedRealtime(), cooldownSeconds)
        val session = ActiveOverlay(view, windowManager, deadlineMs, onClosed)

        windowManager.addView(view, fullScreenParams())
        activeOverlay = session
        return true
    }

    fun dismiss() {
        activeOverlay?.let { teardown(it, removeFromWindow = true, dismissedByUser = false) }
    }

    private fun teardown(session: ActiveOverlay, removeFromWindow: Boolean, dismissedByUser: Boolean) {
        if (activeOverlay !== session) return
        activeOverlay = null // First, so a detach triggered below can't re-enter.
        session.release()
        if (removeFromWindow) {
            try {
                session.windowManager.removeView(session.view)
            } catch (_: IllegalArgumentException) {
                // The system already removed the window.
            }
        }
        session.onClosed?.invoke(dismissedByUser)
    }

    @SuppressLint("InflateParams") // A window's root view has no parent.
    private fun createView(windowContext: Context, title: String, description: String): View {
        val view = LayoutInflater.from(windowContext).inflate(R.layout.overlay_nag, null)
        view.findViewById<TextView>(R.id.overlay_title).text = title
        view.findViewById<TextView>(R.id.overlay_description).text = description
        view.setOnApplyWindowInsetsListener { root, insets ->
            val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            root.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            syncSystemBarIcons(root)
            WindowInsets.CONSUMED
        }
        return view
    }

    /** Dark icons in light mode, light icons in dark mode. */
    private fun syncSystemBarIcons(view: View) {
        val lightBars = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
            WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
        val nightMode = view.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
        val appearance = if (nightMode == Configuration.UI_MODE_NIGHT_YES) 0 else lightBars
        view.windowInsetsController?.setSystemBarsAppearance(appearance, lightBars)
    }

    private fun fullScreenParams() = LayoutParams(
        LayoutParams.MATCH_PARENT,
        LayoutParams.MATCH_PARENT,
        LayoutParams.TYPE_APPLICATION_OVERLAY,
        LayoutParams.FLAG_LAYOUT_IN_SCREEN,
        PixelFormat.OPAQUE,
    ).apply {
        // Draw behind the system bars and cutout; the root view pads its content instead.
        fitInsetsTypes = 0
        layoutInDisplayCutoutMode = LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
    }

    /** One shown overlay: its window, countdown and Back callback. */
    private inner class ActiveOverlay(
        val view: View,
        val windowManager: WindowManager,
        private val deadlineMs: Long,
        val onClosed: ((dismissedByUser: Boolean) -> Unit)?,
    ) : View.OnAttachStateChangeListener {

        private val closeButton = view.findViewById<Button>(R.id.overlay_close)
        private val handler = Handler(Looper.getMainLooper())
        private val tick = Runnable { updateAndScheduleTick() }

        // Swallows Back even after the countdown; only Close dismisses.
        private val backCallback = OnBackInvokedCallback {}
        private var backDispatcher: OnBackInvokedDispatcher? = null

        init {
            updateCloseButton(SystemClock.elapsedRealtime())
            closeButton.setOnClickListener {
                if (OverlayCooldown.remainingSeconds(SystemClock.elapsedRealtime(), deadlineMs) == 0) {
                    teardown(this, removeFromWindow = true, dismissedByUser = true)
                }
            }
            view.addOnAttachStateChangeListener(this)
        }

        override fun onViewAttachedToWindow(attachedView: View) {
            if (activeOverlay !== this) return
            // The dispatcher is null until the view is attached.
            backDispatcher = attachedView.findOnBackInvokedDispatcher()?.also {
                it.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_OVERLAY, backCallback)
            }
            attachedView.windowInsetsController?.apply {
                systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                // Status bar too: its icon color follows the app underneath, so it can be unreadable here.
                hide(WindowInsets.Type.statusBars() or WindowInsets.Type.navigationBars())
            }
            syncSystemBarIcons(attachedView)
            attachedView.requestApplyInsets()
            updateAndScheduleTick()
        }

        override fun onViewDetachedFromWindow(detachedView: View) =
            teardown(this, removeFromWindow = false, dismissedByUser = false)

        fun release() {
            handler.removeCallbacks(tick)
            view.removeOnAttachStateChangeListener(this)
            backDispatcher?.unregisterOnBackInvokedCallback(backCallback)
            backDispatcher = null
        }

        private fun updateAndScheduleTick() {
            // One reading for both: if the deadline passed in between, Close would never unlock.
            val nowMs = SystemClock.elapsedRealtime()
            updateCloseButton(nowMs)
            OverlayCooldown.nextTickDelayMillis(nowMs, deadlineMs)?.let { handler.postDelayed(tick, it) }
        }

        private fun updateCloseButton(nowMs: Long) {
            val remaining = OverlayCooldown.remainingSeconds(nowMs, deadlineMs)
            closeButton.isEnabled = remaining == 0
            closeButton.text = if (remaining == 0) {
                view.context.getString(R.string.overlay_close)
            } else {
                view.context.getString(R.string.overlay_close_countdown, remaining)
            }
        }
    }
}
