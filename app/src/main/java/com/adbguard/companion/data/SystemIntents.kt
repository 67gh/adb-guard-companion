package com.adbguard.companion.data

import android.content.Intent
import android.net.Uri
import android.provider.Settings

/** Intents publics uniquement. Le débogage sans fil n'a pas d'action publique dédiée. */
object SystemIntents {
    fun developerOptions() = Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)
    fun wifiSettings() = Intent(Settings.ACTION_WIFI_SETTINGS)
    fun termuxAppDetails() =
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${EnvironmentChecker.TERMUX}"))
    fun batteryOptimizationList() = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
    fun fallback() = Intent(Settings.ACTION_SETTINGS)
}
