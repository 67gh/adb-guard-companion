package com.adbguard.companion

import android.app.Application
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.adbguard.companion.data.AuditEntry
import com.adbguard.companion.data.CheckItem
import com.adbguard.companion.data.EnvironmentChecker
import com.adbguard.companion.data.GuardFolder
import com.adbguard.companion.data.GuardParsers
import com.adbguard.companion.data.PendingRequest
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

data class UiState(
    val checks: List<CheckItem> = emptyList(),
    val hasFolder: Boolean = false,
    val folderLabel: String? = null,
    val termuxPath: String? = null,
    val pending: List<PendingRequest> = emptyList(),
    val audit: List<AuditEntry> = emptyList(),
    val deployLog: List<String> = emptyList(),
    val portResult: String? = null,
    val busy: Boolean = false,
    val message: String? = null,
)

class GuardViewModel(app: Application) : AndroidViewModel(app) {
    private val prefs = app.getSharedPreferences("guard", Context.MODE_PRIVATE)
    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    private var folder: GuardFolder? = prefs.getString(KEY_TREE, null)?.let { GuardFolder(app, Uri.parse(it)) }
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
        prefs.edit().putString(KEY_TREE, uri.toString()).apply()
        folder = GuardFolder(app, uri)
        updateFolderInfo()
        refreshChecks()
    }

    fun refreshChecks() {
        viewModelScope.launch {
            val items = withContext(Dispatchers.IO) { EnvironmentChecker.run(getApplication(), folder) }
            _state.update { it.copy(checks = items) }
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
                runCatching { f.deploy(getApplication<Application>().assets, overwritePolicy) }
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

    private fun showMessage(text: String) = _state.update { it.copy(message = text) }

    fun consumeMessage() = _state.update { it.copy(message = null) }

    private companion object {
        const val KEY_TREE = "tree_uri"
        const val POLL_MS = 2_000L
        const val MAX_AUDIT = 300
    }
}
