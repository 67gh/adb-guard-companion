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
import java.net.InetSocketAddress
import java.net.Socket

/** Fichier ouvert dans l'éditeur intégré. */
data class EditorState(
    val name: String,
    val text: String,
    val issues: List<PolicyIssue> = emptyList(),
)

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
                val rc = f?.let { runCatching { it.readRootCheck() }.getOrNull() }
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

    private suspend fun loadQueue() {
        val f = folder ?: return
        val result = withContext(Dispatchers.IO) {
            runCatching { f.listPending() to f.readAudit(MAX_AUDIT) }.getOrNull()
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

    fun openEditor(name: String) {
        val f = folder ?: return showMessage("Choisissez d'abord un dossier")
        viewModelScope.launch {
            val text = withContext(Dispatchers.IO) { runCatching { f.readFile(name) }.getOrNull() }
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
        val f = folder ?: return
        val editor = _state.value.editor ?: return
        if (editor.issues.any { it.blocking }) return showMessage("Corrigez les erreurs avant d'enregistrer")
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { f.writeFile(editor.name, editor.text) } }
            if (result.isSuccess) {
                _state.update { it.copy(editor = null, message = "${editor.name} enregistré") }
            } else {
                showMessage("Échec : ${result.exceptionOrNull()?.message}")
            }
        }
    }

    fun clearAudit() {
        val f = folder ?: return
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { f.clearAudit() } }
            showMessage(if (result.isSuccess) "Journal vidé" else "Échec : ${result.exceptionOrNull()?.message}")
            loadQueue()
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
    }
}
