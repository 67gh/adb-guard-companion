package com.adbguard.companion

import android.content.ActivityNotFoundException
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import com.adbguard.companion.data.EnvironmentChecker
import com.adbguard.companion.data.SystemIntents
import com.adbguard.companion.ui.GuardApp
import com.adbguard.companion.ui.GuardTheme

class MainActivity : ComponentActivity() {
    private val vm: GuardViewModel by viewModels()

    private val pickFolder = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) vm.onFolderPicked(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // Les extras de l'intent sont ignorés : « am start » depuis Termux ne fait qu'afficher l'app.
        setContent {
            GuardTheme {
                GuardApp(
                    vm = vm,
                    onPickFolder = { pickFolder.launch(null) },
                    onLaunch = ::launchSafely,
                    onOpenTermux = {
                        val intent = packageManager.getLaunchIntentForPackage(EnvironmentChecker.TERMUX)
                        if (intent != null) launchSafely(intent)
                        else Toast.makeText(this, "Termux n'est pas installé", Toast.LENGTH_SHORT).show()
                    },
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        vm.refreshChecks()
        vm.startPolling()
    }

    override fun onPause() {
        vm.stopPolling()
        super.onPause()
    }

    private fun launchSafely(intent: Intent) {
        try {
            startActivity(intent)
        } catch (e: ActivityNotFoundException) {
            try {
                startActivity(SystemIntents.fallback())
            } catch (e2: ActivityNotFoundException) {
                Toast.makeText(this, "Écran indisponible sur cet appareil", Toast.LENGTH_SHORT).show()
            }
        }
    }
}
