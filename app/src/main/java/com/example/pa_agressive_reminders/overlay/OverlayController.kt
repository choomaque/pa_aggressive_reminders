package com.example.pa_agressive_reminders.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.provider.Settings
import android.view.ContextThemeWrapper
import android.view.Display
import android.view.LayoutInflater
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.view.WindowManager.LayoutParams
import android.widget.Button
import android.widget.TextView
import androidx.annotation.MainThread
import com.example.pa_agressive_reminders.R

/** Shows at most one full-screen overlay above other apps. */
@MainThread
class OverlayController(private val context: Context) {

    private var dismissCurrent: (() -> Unit)? = null

    /** Returns false, showing nothing, when the overlay permission is missing. Does nothing if already showing. */
    fun show(title: String, description: String): Boolean {
        if (!Settings.canDrawOverlays(context)) return false
        if (dismissCurrent != null) return true

        val display = context.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)
        val windowContext = ContextThemeWrapper(
            context.createWindowContext(display, LayoutParams.TYPE_APPLICATION_OVERLAY, null),
            R.style.Theme_Pa_agressive_reminders,
        )
        val windowManager = windowContext.getSystemService(WindowManager::class.java)
        val view = createView(windowContext, title, description)

        windowManager.addView(view, fullScreenParams())
        dismissCurrent = { windowManager.removeView(view) }
        return true
    }

    fun dismiss() {
        dismissCurrent?.invoke()
        dismissCurrent = null
    }

    @SuppressLint("InflateParams") // A window's root view has no parent.
    private fun createView(windowContext: Context, title: String, description: String): View {
        val view = LayoutInflater.from(windowContext).inflate(R.layout.overlay_nag, null)
        view.findViewById<TextView>(R.id.overlay_title).text = title
        view.findViewById<TextView>(R.id.overlay_description).text = description
        view.findViewById<Button>(R.id.overlay_close).setOnClickListener { dismiss() }
        view.setOnApplyWindowInsetsListener { root, insets ->
            val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            root.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        return view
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
}
