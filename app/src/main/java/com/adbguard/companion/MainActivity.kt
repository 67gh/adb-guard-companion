package com.adbguard.companion

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import com.adbguard.companion.data.EnvironmentChecker
import com.adbguard.companion.data.GuardParsers
import com.adbguard.companion.data.SystemIntents
import com.adbguard.companion.data.TermuxBridge
import com.adbguard.companion.service.GuardWatchService
import com.adbguard.companion.ui.GuardActions
import com.adbguard.companion.ui.GuardApp
import com.adbguard.companion.ui.GuardTheme

/** FragmentActivity (sous-classe de ComponentActivity) : requise par BiometricPrompt. */
class MainActivity : FragmentActivity() {
    private val vm: GuardViewModel by viewModels()
    private var afterTermuxGrant: (() -> Unit)? = null

    private val pickFolder = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) vm.onFolderPicked(uri)
    }

    private val requestTermux = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val action = afterTermuxGrant
        afterTermuxGrant = null
        if (granted) action?.invoke()
        else vm.showMessage("Permission Termux refusée : utilisez les commandes manuelles")
    }

    private val requestNotifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) enableWatch()
        else vm.showMessage("Notifications refusées : la surveillance ne pourrait pas vous alerter")
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) handleIntent(intent)
        val actions = GuardActions(
            pickFolder = { pickFolder.launch(null) },
            launch = ::launchSafely,
            openTermux = ::openTermux,
            installInTermux = ::installInTermux,
            pairInTermux = ::pairInTermux,
            rootCheckInTermux = ::rootCheckInTermux,
            selftestInTermux = ::selftestInTermux,
            approve = ::approve,
            authenticate = ::authenticate,
            shareText = ::shareText,
            setWatch = ::setWatch,
        )
        setContent { GuardTheme { GuardApp(vm, actions) } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    /** Seul extra lu : un identifiant de demande, validé. Il ouvre une confirmation, il n'approuve rien. */
    private fun handleIntent(intent: Intent?) {
        val id = intent?.getStringExtra(EXTRA_REQUEST_ID) ?: return
        if (GuardParsers.isValidId(id)) vm.focusRequest(id)
    }

    override fun onResume() {
        super.onResume()
        vm.refreshChecks()
        vm.startPolling()
        if (vm.state.value.watchEnabled && notificationsAllowed()) startWatchService()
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
                vm.showMessage("Écran indisponible sur cet appareil")
            }
        }
    }

    private fun openTermux() {
        val intent = packageManager.getLaunchIntentForPackage(EnvironmentChecker.TERMUX)
        if (intent != null) launchSafely(intent) else vm.showMessage("Termux n'est pas installé")
    }

    private fun withTermuxPermission(action: () -> Unit) {
        if (ContextCompat.checkSelfPermission(this, TermuxBridge.PERMISSION) == PackageManager.PERMISSION_GRANTED) {
            action()
        } else {
            afterTermuxGrant = action
            requestTermux.launch(TermuxBridge.PERMISSION)
        }
    }

    private fun runTermuxScript(script: String, args: (String) -> List<String>) {
        val dir = vm.state.value.termuxAbsolutePath
            ?: return vm.showMessage("Choisissez un dossier du stockage interne")
        withTermuxPermission {
            TermuxBridge.runScript(this, "$dir/$script", args(dir))
                .onSuccess { vm.showMessage("Commande envoyée : le résultat s’affiche dans Termux") }
                .onFailure { vm.showMessage("Termux : ${it.message}") }
        }
    }

    private fun installInTermux() = runTermuxScript("termux-install.sh") { dir -> listOf(dir) }

    private fun pairInTermux(pairPort: String, code: String, connectPort: String) =
        runTermuxScript("termux-pair.sh") {
            listOf(pairPort.ifBlank { "-" }, code.ifBlank { "-" }) + listOfNotNull(connectPort.ifBlank { null })
        }

    private fun selftestInTermux() = runTermuxScript("termux-selftest.sh") { dir -> listOf(dir) }

    /**
     * Approbation : authentification de l'appareil (empreinte, visage ou code) si l'option est active.
     * Sans verrouillage d'écran configuré, l'approbation est refusée plutôt que contournée en silence.
     */
    private fun approve(id: String) = authenticate { vm.respond(id, true) }

    /** Exécute [onSuccess] après authentification de l'appareil (ou directement si l'option est désactivée). */
    private fun authenticate(onSuccess: () -> Unit) {
        if (!vm.state.value.requireAuth) {
            onSuccess()
            return
        }
        val authenticators = BiometricManager.Authenticators.BIOMETRIC_WEAK or
            BiometricManager.Authenticators.DEVICE_CREDENTIAL
        if (BiometricManager.from(this).canAuthenticate(authenticators) != BiometricManager.BIOMETRIC_SUCCESS) {
            vm.showMessage("Aucun verrouillage d'écran : définissez-en un, ou désactivez l'authentification (onglet Validation)")
            return
        }
        val prompt = BiometricPrompt(
            this,
            ContextCompat.getMainExecutor(this),
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    onSuccess()
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    vm.showMessage("Approbation annulée : $errString")
                }
            },
        )
        val info = BiometricPrompt.PromptInfo.Builder()
            .setTitle("Approuver la commande ADB")
            .setSubtitle("Confirmez votre identité")
            .setAllowedAuthenticators(authenticators)
            .build()
        prompt.authenticate(info)
    }

    private fun shareText(text: String) {
        val send = Intent(Intent.ACTION_SEND)
            .setType("text/plain")
            .putExtra(Intent.EXTRA_SUBJECT, "Journal ADB Guard")
            .putExtra(Intent.EXTRA_TEXT, text)
        launchSafely(Intent.createChooser(send, "Exporter le journal"))
    }

    private fun rootCheckInTermux() = runTermuxScript("termux-root-check.sh") { dir -> listOf(dir) }

    private fun notificationsAllowed() = Build.VERSION.SDK_INT < 33 ||
        ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    private fun setWatch(on: Boolean) {
        when {
            !on -> {
                vm.setWatchEnabled(false)
                stopService(Intent(this, GuardWatchService::class.java))
            }
            notificationsAllowed() -> enableWatch()
            else -> requestNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    private fun enableWatch() {
        vm.setWatchEnabled(true)
        startWatchService()
    }

    private fun startWatchService() {
        try {
            ContextCompat.startForegroundService(this, Intent(this, GuardWatchService::class.java))
        } catch (e: IllegalStateException) {
            vm.showMessage("Impossible de démarrer la surveillance : ${e.message}")
        }
    }

    companion object {
        const val EXTRA_REQUEST_ID = "com.adbguard.companion.extra.REQUEST_ID"
    }
}
