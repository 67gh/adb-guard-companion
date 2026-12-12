package com.adbguard.companion

import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.adbguard.companion.data.AuditEntry
import com.adbguard.companion.data.Backend
import com.adbguard.companion.data.CheckItem
import com.adbguard.companion.data.EnvironmentChecker
import com.adbguard.companion.data.GuardFolder
import com.adbguard.companion.data.GuardParsers
import com.adbguard.companion.data.GuardPolicy
import com.adbguard.companion.data.PolicyAction
import com.adbguard.companion.data.RootExecutor
import com.adbguard.companion.data.Translation
import com.adbguard.companion.data.GuardPrefs
import com.adbguard.companion.data.PendingRequest
import com.adbguard.companion.data.PolicyIssue
import com.adbguard.companion.data.RootCheck
import com.adbguard.companion.data.ScriptStatus
import com.adbguard.companion.service.GuardNotifications
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.net.InetSocketAddress
import java.net.Socket
import java.time.Instant
import java.time.temporal.ChronoUnit

/** Fichier ouvert dans l'éditeur intégré. */
data class EditorState(
    val name: String,
    val text: String,
    val issues: List<PolicyIssue> = emptyList(),
)

enum class LineKind { INPUT, OUTPUT, ERROR, INFO }

data class ConsoleLine(val text: String, val kind: LineKind)

/** Commande saisie dans la console, en attente d'approbation. */
data class LocalRequest(val command: String, val action: PolicyAction)

data class UiState(
    val checks: List<CheckItem> = emptyList(),
    val hasFolder: Boolean = false,
    val folderLabel: String? = null,
    val termuxPath: String? = null,
    val termuxAbsolutePath: String? = null,
    val pending: List<PendingRequest> = emptyList(),
    val audit: List<AuditEntry> = emptyList(),
    val deployLog: List<String> = emptyList(),
    val portResult: String? = null,
    val watchEnabled: Boolean = false,
    val backend: Backend = Backend.ADB,
    val rootUid: Int = 2000,
    val rootCheck: RootCheck? = null,
    val installStatus: ScriptStatus? = null,
    val pairStatus: ScriptStatus? = null,
    val selftestStatus: ScriptStatus? = null,
    val timeoutSeconds: Int = 120,
    val requireAuth: Boolean = true,
    val showConsole: Boolean = false,
    val advanced: Boolean = false,
    val consoleLines: List<ConsoleLine> = emptyList(),
    val consoleBusy: Boolean = false,
    val localRequest: LocalRequest? = null,
    val focusRequestId: String? = null,
    val editor: EditorState? = null,
    val busy: Boolean = false,
    val message: String? = null,
)

private class Loaded(
    val checks: List<CheckItem>,
    val rootCheck: RootCheck?,
    val install: ScriptStatus?,
    val pair: ScriptStatus?,
    val selftest: ScriptStatus?,
)

class GuardViewModel(app: Application) : AndroidViewModel(app) {
    private val _state = MutableStateFlow(
        UiState(
            watchEnabled = GuardPrefs.watchEnabled(app),
            backend = GuardPrefs.backend(app),
            rootUid = GuardPrefs.rootUid(app),
            timeoutSeconds = GuardPrefs.timeout(app),
            requireAuth = GuardPrefs.requireAuth(app),
            showConsole = GuardPrefs.showConsole(app),
            advanced = GuardPrefs.advanced(app),
            rootCheck = GuardPrefs.rootCheck(app),
        ),
    )
    val state: StateFlow<UiState> = _state.asStateFlow()

    private var folder: GuardFolder? = GuardPrefs.folder(app)
    private var pollJob: Job? = null

    init {
        updateFolderInfo()
    }

    private fun updateFolderInfo() {
        val f = folder
        val docId = f?.let { runCatching { it.treeDocumentId() }.getOrNull() }
        _state.update {
            it.copy(
                hasFolder = f != null,
                folderLabel = docId,
                termuxPath = docId?.let(GuardParsers::toTermuxPath),
                termuxAbsolutePath = docId?.let(GuardParsers::toTermuxAbsolutePath),
            )
        }
    }

    fun onFolderPicked(uri: Uri) {
        val app = getApplication<Application>()
        try {
            app.contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
            )
        } catch (e: SecurityException) {
            showMessage("Permission refusée sur ce dossier")
            return
        }
        GuardPrefs.setTreeUri(app, uri)
        folder = GuardFolder(app, uri)
        updateFolderInfo()
        refreshChecks()
    }

    fun refreshChecks() {
        viewModelScope.launch {
            val s = _state.value
            val f = folder
            val loaded = withContext(Dispatchers.IO) {
                val fromFile = f?.let { runCatching { it.readRootCheck() }.getOrNull() }
                val rc = listOfNotNull(fromFile, GuardPrefs.rootCheck(getApplication())).maxByOrNull { it.date }
                val install = f?.let { runCatching { it.readStatus("install-status.txt") }.getOrNull() }
                val pair = f?.let { runCatching { it.readStatus("pair-status.txt") }.getOrNull() }
                val selftest = f?.let { runCatching { it.readStatus("selftest-status.txt") }.getOrNull() }
                Loaded(EnvironmentChecker.run(getApplication(), f, s.backend, rc), rc, install, pair, selftest)
            }
            _state.update {
                it.copy(
                    checks = loaded.checks,
                    rootCheck = loaded.rootCheck,
                    installStatus = loaded.install,
                    pairStatus = loaded.pair,
                    selftestStatus = loaded.selftest,
                )
            }
        }
    }

    private fun privateAuditFile() = File(getApplication<Application>().filesDir, "audit.log")

    private suspend fun loadQueue() {
        val f = folder
        val result = withContext(Dispatchers.IO) {
            runCatching {
                if (f != null) {
                    f.listPending() to f.readAudit(MAX_AUDIT)
                } else {
                    val file = privateAuditFile()
                    emptyList<PendingRequest>() to
                        (if (file.exists()) GuardParsers.parseAudit(file.readText(), MAX_AUDIT) else emptyList())
                }
            }.getOrNull()
        } ?: return
        _state.update { it.copy(pending = result.first, audit = result.second) }
    }

    fun startPolling() {
        if (pollJob?.isActive == true) return
        pollJob = viewModelScope.launch {
            while (isActive) {
                loadQueue()
                delay(POLL_MS)
            }
        }
    }

    fun stopPolling() {
        pollJob?.cancel()
        pollJob = null
    }

    fun deploy(overwritePolicy: Boolean) {
        val f = folder ?: return showMessage("Choisissez d'abord un dossier")
        viewModelScope.launch {
            _state.update { it.copy(busy = true) }
            val result = withContext(Dispatchers.IO) {
                runCatching { f.deploy(getApplication<Application>().assets, overwritePolicy, guardConf()) }
            }
            _state.update {
                it.copy(
                    busy = false,
                    deployLog = result.getOrElse { e -> listOf("Échec : ${e.message}") },
                    message = if (result.isSuccess) "Fichiers déployés" else "Échec du déploiement",
                )
            }
            refreshChecks()
        }
    }

    fun respond(id: String, approve: Boolean) {
        val f = folder ?: return
        viewModelScope.launch {
            val ok = withContext(Dispatchers.IO) { runCatching { f.respond(id, approve) } }
            GuardNotifications.cancelRequest(getApplication(), id)
            _state.update { if (it.focusRequestId == id) it.copy(focusRequestId = null) else it }
            showMessage(
                when {
                    ok.isFailure -> "Erreur : ${ok.exceptionOrNull()?.message}"
                    ok.getOrDefault(false) -> if (approve) "Commande approuvée" else "Commande refusée"
                    else -> "Demande expirée ou déjà traitée"
                },
            )
            loadQueue()
        }
    }

    private fun guardConf(): String =
        _state.value.let { GuardParsers.buildGuardConf(it.backend, it.rootUid, it.timeoutSeconds) }

    /** Enregistre la configuration et met à jour guard.conf immédiatement si le dossier est choisi. */
    private fun applyConfig(backend: Backend, rootUid: Int, timeout: Int) {
        val app = getApplication<Application>()
        GuardPrefs.setBackend(app, backend)
        GuardPrefs.setRootUid(app, rootUid)
        GuardPrefs.setTimeout(app, timeout)
        _state.update { it.copy(backend = backend, rootUid = rootUid, timeoutSeconds = timeout) }
        val f = folder
        viewModelScope.launch {
            if (f != null) {
                val r = withContext(Dispatchers.IO) { runCatching { f.writeFile("guard.conf", guardConf()) } }
                if (r.isFailure) showMessage("guard.conf non écrit : ${r.exceptionOrNull()?.message}")
            }
            refreshChecks()
        }
    }

    fun setBackend(backend: Backend) = _state.value.let { applyConfig(backend, it.rootUid, it.timeoutSeconds) }

    fun setRootUid(uid: Int) = _state.value.let { applyConfig(it.backend, uid, it.timeoutSeconds) }

    fun setTimeout(seconds: Int) = _state.value.let { applyConfig(it.backend, it.rootUid, seconds) }

    fun setRequireAuth(on: Boolean) {
        GuardPrefs.setRequireAuth(getApplication(), on)
        _state.update { it.copy(requireAuth = on) }
    }

    fun focusRequest(id: String) = _state.update { it.copy(focusRequestId = id) }

    fun clearFocus() = _state.update { it.copy(focusRequestId = null) }

    fun setWatchEnabled(on: Boolean) {
        GuardPrefs.setWatchEnabled(getApplication(), on)
        _state.update { it.copy(watchEnabled = on) }
    }

    /** Politique effective : dossier partagé, sinon copie privée, sinon version fournie avec l'application. */
    private fun policyText(): String {
        val app = getApplication<Application>()
        folder?.let { f -> runCatching { f.readFile(POLICY) }.getOrNull()?.let { return it } }
        val private = File(app.filesDir, POLICY)
        if (private.exists()) return private.readText()
        return app.assets.open(POLICY).use { it.readBytes().toString(Charsets.UTF_8) }
    }

    fun openEditor(name: String) {
        if (name != POLICY && folder == null) return showMessage("Choisissez d'abord un dossier")
        viewModelScope.launch {
            val text = withContext(Dispatchers.IO) {
                runCatching { if (name == POLICY) policyText() else folder?.readFile(name) }.getOrNull()
            }
            if (text == null) {
                showMessage("$name absent : lancez d'abord le déploiement")
            } else {
                _state.update { it.copy(editor = EditorState(name, text, issuesFor(name, text))) }
            }
        }
    }

    private fun issuesFor(name: String, text: String) =
        if (name == POLICY) GuardParsers.validatePolicy(text) else emptyList()

    fun updateEditor(text: String) = _state.update { s ->
        s.copy(editor = s.editor?.let { it.copy(text = text, issues = issuesFor(it.name, text)) })
    }

    fun closeEditor() = _state.update { it.copy(editor = null) }

    fun saveEditor() {
        val f = folder
        val editor = _state.value.editor ?: return
        if (editor.issues.any { it.blocking }) return showMessage("Corrigez les erreurs avant d'enregistrer")
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    when {
                        f != null -> f.writeFile(editor.name, editor.text)
                        editor.name == POLICY ->
                            File(getApplication<Application>().filesDir, POLICY).writeText(editor.text)
                        else -> error("Choisissez d'abord un dossier")
                    }
                }
            }
            if (result.isSuccess) {
                _state.update { it.copy(editor = null, message = "${editor.name} enregistré") }
            } else {
                showMessage("Échec : ${result.exceptionOrNull()?.message}")
            }
        }
    }

    fun clearAudit() {
        val f = folder
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching { if (f != null) f.clearAudit() else privateAuditFile().writeText("") }
            }
            showMessage(if (result.isSuccess) "Journal vidé" else "Échec : ${result.exceptionOrNull()?.message}")
            loadQueue()
        }
    }

    // ---------- Console intégrée et configuration automatique (mode root, sans Termux) ----------

    fun setShowConsole(on: Boolean) {
        GuardPrefs.setShowConsole(getApplication(), on)
        _state.update { it.copy(showConsole = on) }
    }

    fun setAdvanced(on: Boolean) {
        GuardPrefs.setAdvanced(getApplication(), on)
        _state.update { it.copy(advanced = on) }
    }

    fun clearConsole() = _state.update { it.copy(consoleLines = emptyList()) }

    private fun addLine(text: String, kind: LineKind) =
        _state.update { it.copy(consoleLines = (it.consoleLines + ConsoleLine(text, kind)).takeLast(MAX_CONSOLE_LINES)) }

    /** Journalise une ligne au même format qu'adb-guard.sh. À appeler hors du fil principal. */
    private fun audit(status: String, command: String) {
        val line = "${Instant.now().truncatedTo(ChronoUnit.SECONDS)}\t$status\tc-${System.currentTimeMillis()}\t" +
            command.replace(Regex("[\\t\\r\\n]"), " ")
        val f = folder
        runCatching { if (f != null) f.appendAudit(line) else privateAuditFile().appendText(line + "\n") }
    }

    /** Entrée de la console : mêmes règles que adb-guard (BLOCK / ALLOW / validation humaine). */
    fun runConsole(input: String) {
        val command = GuardPolicy.normalize(input)
        if (command.isEmpty() || _state.value.consoleBusy) return
        addLine("adb-guard $command", LineKind.INPUT)
        if (_state.value.backend != Backend.ROOT) {
            addLine("La console intégrée exige le mode root (Réglages). En mode ADB, utilisez Termux.", LineKind.ERROR)
            return
        }
        viewModelScope.launch {
            val action = withContext(Dispatchers.IO) { GuardPolicy.classify(policyText(), command) }
            when (action) {
                PolicyAction.BLOCK -> {
                    withContext(Dispatchers.IO) { audit("BLOCKED", command) }
                    addLine("BLOQUÉ par la politique", LineKind.ERROR)
                }
                PolicyAction.ALLOW -> {
                    withContext(Dispatchers.IO) { audit("ALLOWED", command) }
                    execute(command)
                }
                PolicyAction.CONFIRM, PolicyAction.CONFIRM_UI -> {
                    withContext(Dispatchers.IO) {
                        audit(if (action == PolicyAction.CONFIRM_UI) "CONFIRM_UI" else "REQUIRE_CONFIRM", command)
                    }
                    _state.update { it.copy(localRequest = LocalRequest(command, action)) }
                }
            }
        }
    }

    /** Réponse à la fenêtre de validation de la console (l'authentification est faite par l'activité). */
    fun resolveConsole(approved: Boolean) {
        val request = _state.value.localRequest ?: return
        _state.update { it.copy(localRequest = null) }
        viewModelScope.launch {
            if (approved) {
                withContext(Dispatchers.IO) { audit("APPROVED", request.command) }
                execute(request.command)
            } else {
                withContext(Dispatchers.IO) { audit("DENIED", request.command) }
                addLine("Refusé", LineKind.ERROR)
            }
            loadQueue()
        }
    }

    private suspend fun execute(command: String) {
        when (val t = RootExecutor.translate(command)) {
            is Translation.Local -> addLine(t.text, LineKind.OUTPUT)
            is Translation.Unsupported -> {
                withContext(Dispatchers.IO) { audit("UNSUPPORTED", command) }
                addLine("Non pris en charge : ${t.reason}", LineKind.ERROR)
            }
            is Translation.Run -> {
                _state.update { it.copy(consoleBusy = true) }
                val result = withContext(Dispatchers.IO) { RootExecutor.run(t.shellCommand, _state.value.rootUid) }
                _state.update { it.copy(consoleBusy = false) }
                val text = result.output.trimEnd()
                if (text.isNotEmpty()) addLine(text, if (result.exitCode == 0) LineKind.OUTPUT else LineKind.ERROR)
                when {
                    result.timedOut -> addLine("Délai dépassé (30 s)", LineKind.ERROR)
                    result.exitCode != 0 -> addLine("Code de sortie ${result.exitCode}", LineKind.INFO)
                }
            }
        }
        loadQueue()
    }

    /** Test du root par l'application elle-même, puis réglage du mode et de l'utilisateur. */
    fun autoSetupRoot() {
        val app = getApplication<Application>()
        viewModelScope.launch {
            _state.update { it.copy(busy = true) }
            val rc = withContext(Dispatchers.IO) { RootExecutor.check() }
            GuardPrefs.setRootCheck(app, rc)
            _state.update { it.copy(busy = false, rootCheck = rc) }
            if (rc.root) {
                val s = _state.value
                applyConfig(Backend.ROOT, if (rc.shellUid) 2000 else 0, s.timeoutSeconds)
                showMessage(
                    if (rc.shellUid) "Root détecté : tout est prêt"
                    else "Root détecté, mais su ne gère pas l'uid 2000 : exécution en root complet",
                )
            } else {
                showMessage("Root refusé ou absent : accordez-le à ADB Guard dans KernelSU, Magisk ou APatch, puis réessayez")
                refreshChecks()
            }
        }
    }

    fun testPort(portText: String) {
        val port = portText.toIntOrNull()
        if (port == null || port !in 1..65535) return showMessage("Port invalide")
        viewModelScope.launch {
            val open = withContext(Dispatchers.IO) {
                runCatching { Socket().use { it.connect(InetSocketAddress("127.0.0.1", port), 800) } }.isSuccess
            }
            _state.update {
                it.copy(
                    portResult = if (open) {
                        "127.0.0.1:$port répond (un service écoute ; cela ne prouve pas que c'est adbd)"
                    } else {
                        "127.0.0.1:$port ne répond pas"
                    },
                )
            }
        }
    }

    fun showMessage(text: String) = _state.update { it.copy(message = text) }

    fun consumeMessage() = _state.update { it.copy(message = null) }

    companion object {
        const val POLICY = "policy.conf"
        const val MEMORY = "AGENT_MEMORY.md"
        private const val POLL_MS = 2_000L
        private const val MAX_AUDIT = 300
        private const val MAX_CONSOLE_LINES = 300
    }
}
