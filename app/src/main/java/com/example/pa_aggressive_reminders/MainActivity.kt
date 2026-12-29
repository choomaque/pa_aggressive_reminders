package com.example.pa_aggressive_reminders

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.example.pa_aggressive_reminders.ui.PermissionsScreen
import com.example.pa_aggressive_reminders.ui.theme.ReminderTheme

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val overlayController = (application as ReminderApp).container.overlayController
        setContent {
            ReminderTheme {
                PermissionsScreen(
                    onTestOverlay = {
                        overlayController.show(
                            title = getString(R.string.test_overlay_title),
                            description = getString(R.string.test_overlay_description),
                        )
                    },
                )
            }
        }
    }
}
