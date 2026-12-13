package com.adbguard.companion

import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.adbguard.companion.data.AgentEvent
import com.adbguard.companion.data.AgentLoop
import com.adbguard.companion.data.AgentTools
import com.adbguard.companion.data.AnthropicClient
import com.adbguard.companion.data.AuditEntry
import com.adbguard.companion.data.Backend
import com.adbguard.companion.data.CheckItem
import com.adbguard.companion.data.EnvironmentChecker
import com.adbguard.companion.data.GuardFolder
import com.adbguard.companion.data.GuardParsers
import com.adbguard.companion.data.GuardPolicy
import com.adbguard.companion.data.PolicyAction
import com.adbguard.companion.data.ProvisionStep
import com.adbguard.companion.data.Provisioner
import com.adbguard.companion.data.ShellSession
import com.adbguard.companion.data.TerminalInput
import com.adbguard.companion.data.RootExecutor
import com.adbguard.companion.data.Translation
import com.adbguard.companion.data.GuardPrefs
import com.adbguard.companion.data.PendingRequest
import com.adbguard.companion.data.PolicyIssue
import com.adbguard.companion.data.RootCheck
import com.adbguard.companion.data.ScreenParser
import com.adbguard.companion.data.ScriptStatus
import com.adbguard.companion.data.SecretStore
import com.adbguard.companion.data.ToolResult
import com.adbguard.companion.service.GuardNotifications
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.IOException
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

enum class AgentRole { USER, ASSISTANT, TOOL, OUTPUT, ERROR }

data class AgentMessage(val role: AgentRole, val text: String)

enum class LineKind { INPUT, OUTPUT, ERROR, INFO }

data class ConsoleLine(val text: String, val kind: LineKind)

/** Commande saisie dans la console, en attente d'approbation. */
data class LocalRequest(val id: String, val command: String, val action: PolicyAction)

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
    val terminalPartial: String = "",
    val agentMessages: List<AgentMessage> = emptyList(),
    val agentBusy: Boolean = false,
    val apiKeySet: Boolean = false,
    val agentModel: String = AnthropicClient.DEFAULT_MODEL,
    val agentConsent: Boolean = false,
    val provisioning: Boolean = false,
    val provisioned: Boolean = false,
    val provisionSteps: List<ProvisionStep> = emptyList(),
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
            provisioned = GuardPrefs.provisioned(app) >= Provisioner.VERSION,
            apiKeySet = SecretStore.has(app),
            agentModel = GuardPrefs.agentModel(app),
            agentConsent = GuardPrefs.agentConsent(app),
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

    // ---------- Terminal intégré : environnement, shell, pont vers le moteur ----------

    fun setShowConsole(on: Boolean) {
        GuardPrefs.setShowConsole(getApplication(), on)
        _state.update { it.copy(showConsole = on) }
    }

    fun setAdvanced(on: Boolean) {
        GuardPrefs.setAdvanced(getApplication(), on)
        _state.update { it.copy(advanced = on) }
    }

    fun clearConsole() = _state.update { it.copy(consoleLines = emptyList(), terminalPartial = "") }

    private fun provisioner(): Provisioner {
        val app = getApplication<Application>()
        return Provisioner(app.filesDir, { name -> app.assets.open(name).use { it.readBytes().toString(Charsets.UTF_8) } })
    }

    /**
     * Installe (ou répare) l'environnement du terminal : dossiers, scripts, profil, politique, vérifications,
     * puis test de bout en bout. Lancé automatiquement au premier démarrage et après une mise à jour.
     */
    fun provision(reset: Boolean = false) {
        if (_state.value.provisioning) return
        val app = getApplication<Application>()
        viewModelScope.launch {
            _state.update { it.copy(provisioning = true) }
            val steps = withContext(Dispatchers.IO) {
                val p = provisioner()
                val base = p.run(reset)
                if (base.all { it.ok }) base + p.selfTest() else base
            }
            val ok = steps.all { it.ok }
            if (ok) GuardPrefs.setProvisioned(app, Provisioner.VERSION)
            _state.update { it.copy(provisioning = false, provisionSteps = steps, provisioned = ok) }
            showMessage(if (ok) "Environnement installé et vérifié" else "Installation incomplète : voir Préparation")
        }
    }

    private fun addLine(text: String, kind: LineKind) =
        _state.update { it.copy(consoleLines = (it.consoleLines + ConsoleLine(text, kind)).takeLast(MAX_CONSOLE_LINES)) }

    private val ansi = Regex("\u001B\\[[0-9;?]*[ -/]*[@-~]")
    private val partialLock = Any()
    private var partial = ""
    private var shell: ShellSession? = null

    private fun onShellOutput(chunk: String) = synchronized(partialLock) {
        val parts = (partial + chunk.replace("\r", "").replace(ansi, "")).split('\n')
        partial = parts.last()
        val complete = parts.dropLast(1).map { ConsoleLine(it, LineKind.OUTPUT) }
        _state.update {
            it.copy(consoleLines = (it.consoleLines + complete).takeLast(MAX_CONSOLE_LINES), terminalPartial = partial)
        }
    }

    fun ensureShell() {
        if (shell?.isAlive != true && _state.value.provisioned) startShell()
    }

    private fun startShell() {
        shell?.stop()
        val p = provisioner()
        val session = ShellSession(
            "/system/bin/sh", p.home, p.environment(), ::onShellOutput,
            onExit = { code -> addLine("[shell terminé, code $code]", LineKind.INFO) },
        )
        try {
            session.start()
        } catch (e: IOException) {
            addLine("Shell impossible à lancer : ${e.message}", LineKind.ERROR)
            return
        }
        shell = session
        session.send(". \"\$HOME/.profile\"")
    }

    fun restartShell() {
        shell?.stop()
        startShell()
    }

    /** Ligne saisie dans le terminal. « adb-guard … » en début de ligne passe par le moteur. */
    fun sendToShell(line: String) {
        if (line.isBlank()) return
        if (!_state.value.provisioned) return showMessage("Environnement non installé : voir Préparation")
        if (shell?.isAlive != true) startShell()
        addLine(line, LineKind.INPUT)
        if (shell?.send(TerminalInput.rewrite(line)) != true) addLine("Envoi impossible : shell arrêté", LineKind.ERROR)
    }

    /** Journalise une ligne au même format qu'adb-guard.sh. À appeler hors du fil principal. */
    private fun audit(status: String, command: String) {
        val line = "${Instant.now().truncatedTo(ChronoUnit.SECONDS)}\t$status\tc-${System.currentTimeMillis()}\t" +
            command.replace(Regex("[\\t\\r\\n]"), " ")
        val f = folder
        runCatching { if (f != null) f.appendAudit(line) else privateAuditFile().appendText(line + "\n") }
    }

    // --- Pont : le script adb-guard du terminal dépose une demande, le moteur répond ---

    private fun runDir() = File(File(getApplication<Application>().filesDir, "home"), "run")

    /** Réponse atomique : sortie d'abord, code en dernier (le client attend le code). */
    private fun respond(id: String, code: Int, text: String) {
        val resp = File(runDir(), "resp")
        File(resp, ".$id.out.tmp").apply { writeText(text) }.renameTo(File(resp, "$id.out"))
        File(resp, ".$id.code.tmp").apply { writeText("$code\n") }.renameTo(File(resp, "$id.code"))
    }

    private fun takeRequest(): Pair<String, String>? {
        val files = File(runDir(), "req").listFiles { f -> f.isFile && f.name.endsWith(".req") } ?: return null
        val file = files.minByOrNull { it.lastModified() } ?: return null
        val id = file.name.removeSuffix(".req")
        val text = runCatching { file.readText() }.getOrDefault("")
        file.delete()
        return if (GuardParsers.isValidId(id)) id to text.trim() else null
    }

    private suspend fun bridgeLoop() {
        while (currentCoroutineContext().isActive) {
            val request = runCatching { takeRequest() }.getOrNull()
            if (request == null) delay(if (shell?.isAlive == true) 250 else 1_000)
            else runCatching { handleBridgeRequest(request.first, request.second) }
                .onFailure { respond(request.first, 1, "adb-guard: erreur interne : ${it.message}\n") }
        }
    }

    /** Résultat d'une commande passée par la politique : code de sortie style adb-guard et texte. */
    data class GuardedResult(val code: Int, val output: String)

    private suspend fun handleBridgeRequest(id: String, raw: String) {
        val command = GuardPolicy.normalize(raw)
        val result = if (command.isEmpty()) GuardedResult(2, "adb-guard: commande vide\n") else runGuarded(command)
        respond(id, result.code, result.output)
    }

    private val approvalMutex = Mutex()

    /**
     * Chemin unique des commandes (terminal et assistant) : politique, validation humaine, journal, exécution.
     * Codes : 0 ok, 2 invalide, 3 bloqué, 4 refusé, 5 délai expiré, 6 non pris en charge.
     */
    private suspend fun runGuarded(command: String): GuardedResult {
        val action = GuardPolicy.classify(policyText(), command)
        return when (action) {
            PolicyAction.BLOCK -> {
                audit("BLOCKED", command)
                GuardedResult(3, "adb-guard: BLOQUÉ par la politique : adb $command\n")
            }
            PolicyAction.ALLOW -> {
                audit("ALLOWED", command)
                executeGuarded(command)
            }
            PolicyAction.CONFIRM, PolicyAction.CONFIRM_UI -> approvalMutex.withLock {
                audit(if (action == PolicyAction.CONFIRM_UI) "CONFIRM_UI" else "REQUIRE_CONFIRM", command)
                val decision = CompletableDeferred<Boolean>()
                approval = decision
                _state.update { it.copy(localRequest = LocalRequest("g-${System.nanoTime()}", command, action)) }
                val answer = try {
                    withTimeoutOrNull(_state.value.timeoutSeconds * 1_000L) { decision.await() }
                } finally {
                    approval = null
                    _state.update { it.copy(localRequest = null) }
                }
                when (answer) {
                    true -> {
                        audit("APPROVED", command)
                        executeGuarded(command)
                    }
                    false -> {
                        audit("DENIED", command)
                        GuardedResult(4, "adb-guard: refusé par l'utilisateur\n")
                    }
                    null -> {
                        audit("TIMEOUT", command)
                        GuardedResult(5, "adb-guard: délai de validation expiré\n")
                    }
                }
            }
        }.also { loadQueue() }
    }

    private suspend fun executeGuarded(command: String): GuardedResult = withContext(Dispatchers.IO) {
        when (val t = RootExecutor.translate(command)) {
            is Translation.Local -> GuardedResult(0, t.text + "\n")
            is Translation.Unsupported -> {
                audit("UNSUPPORTED", command)
                GuardedResult(6, "adb-guard: non pris en charge : ${t.reason}\n")
            }
            is Translation.Run -> {
                val s = _state.value
                if (s.backend != Backend.ROOT) {
                    GuardedResult(6, "adb-guard: le terminal intégré exige le mode root (Accueil > Détecter le root)\n")
                } else {
                    val r = RootExecutor.run(t.shellCommand, s.rootUid)
                    GuardedResult(if (r.timedOut) 124 else r.exitCode, r.output + if (r.timedOut) "\n[délai dépassé]\n" else "")
                }
            }
        }
    }

    private var approval: CompletableDeferred<Boolean>? = null

    // ---------- Assistant IA intégré ----------

    private val agentHistory = mutableListOf<JSONObject>()
    private var agentJob: Job? = null

    private val agentTools = object : AgentTools {
        // Hors du fil principal : la politique et le journal lisent et écrivent des fichiers.
        override suspend fun run(name: String, input: JSONObject): ToolResult = withContext(Dispatchers.IO) {
          when (name) {
            "adb_guard" -> {
                val command = GuardPolicy.normalize(input.optString("command"))
                if (command.isEmpty()) ToolResult("commande vide", true) else toToolResult(runGuarded(command))
            }
            "read_screen" -> readScreen()
            "wait" -> {
                val seconds = input.optDouble("seconds", 1.0).coerceIn(0.2, 10.0)
                delay((seconds * 1000).toLong())
                ToolResult("attendu $seconds s", false)
            }
            else -> ToolResult("outil inconnu : $name", true)
          }
        }
    }

    private fun toToolResult(r: GuardedResult): ToolResult {
        val text = r.output.trim().ifEmpty { "(aucune sortie)" }
        return if (r.code == 0) ToolResult(text, false) else ToolResult("code ${r.code}\n$text", true)
    }

    /** Lecture de l'écran : la commande d'extraction passe par la politique, la lecture du fichier est interne. */
    private suspend fun readScreen(): ToolResult {
        val dump = runGuarded("shell uiautomator dump $DUMP_PATH")
        if (dump.code != 0) return toToolResult(dump)
        val xml = withContext(Dispatchers.IO) { RootExecutor.run("cat $DUMP_PATH", _state.value.rootUid) }
        if (xml.exitCode != 0) return ToolResult("lecture de l'écran impossible : ${xml.output.take(200)}", true)
        return ToolResult(ScreenParser.parse(xml.output), false)
    }

    private fun addAgentMessage(role: AgentRole, text: String) =
        _state.update { it.copy(agentMessages = (it.agentMessages + AgentMessage(role, text)).takeLast(200)) }

    fun saveApiKey(key: String, consent: Boolean) {
        val app = getApplication<Application>()
        val clean = key.trim()
        if (!consent) return showMessage("Acceptez l'envoi des données à l'API pour continuer")
        if (clean.length < 20 || clean.any { it.isWhitespace() }) return showMessage("Clé API invalide")
        val saved = runCatching { SecretStore.save(app, clean) }
        if (saved.isFailure) return showMessage("Enregistrement chiffré impossible : ${saved.exceptionOrNull()?.message}")
        GuardPrefs.setAgentConsent(app, true)
        _state.update { it.copy(apiKeySet = true, agentConsent = true) }
    }

    fun clearApiKey() {
        stopAgent()
        SecretStore.clear(getApplication())
        agentHistory.clear()
        _state.update { it.copy(apiKeySet = false, agentMessages = emptyList()) }
    }

    fun setAgentModel(model: String) {
        GuardPrefs.setAgentModel(getApplication(), model)
        _state.update { it.copy(agentModel = model) }
    }

    fun resetAgent() {
        stopAgent()
        agentHistory.clear()
        _state.update { it.copy(agentMessages = emptyList()) }
    }

    fun stopAgent() {
        agentJob?.cancel()
        agentJob = null
        approval?.complete(false)
        _state.update { it.copy(agentBusy = false) }
    }

    fun askAgent(text: String) {
        val app = getApplication<Application>()
        val request = text.trim()
        if (request.isEmpty() || _state.value.agentBusy) return
        val key = SecretStore.load(app) ?: return showMessage("Clé API absente : saisissez-la à nouveau")
        addAgentMessage(AgentRole.USER, request)
        _state.update { it.copy(agentBusy = true) }
        val loop = AgentLoop(AnthropicClient(key, _state.value.agentModel), agentTools)
        agentJob = viewModelScope.launch {
            try {
                loop.run(agentHistory, request) { event ->
                    when (event) {
                        is AgentEvent.Say -> addAgentMessage(AgentRole.ASSISTANT, event.text)
                        is AgentEvent.Tool -> addAgentMessage(AgentRole.TOOL, event.summary)
                        is AgentEvent.ToolOutput ->
                            addAgentMessage(if (event.isError) AgentRole.ERROR else AgentRole.OUTPUT, event.text.take(600))
                        is AgentEvent.Failure -> addAgentMessage(AgentRole.ERROR, event.message)
                        AgentEvent.Finished -> Unit
                    }
                }
            } finally {
                _state.update { it.copy(agentBusy = false) }
            }
        }
    }

    /** Réponse à la fenêtre de validation (l'authentification est faite par l'activité). */
    fun resolveLocalRequest(approved: Boolean) {
        approval?.complete(approved)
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

    // Placé après toutes les propriétés : le pont et l'installation utilisent leur état.
    init {
        viewModelScope.launch(Dispatchers.IO) { bridgeLoop() }
        // Premier démarrage, ou mise à jour qui change les fichiers : installation automatique.
        if (GuardPrefs.provisioned(getApplication()) < Provisioner.VERSION) provision()
    }

    companion object {
        const val POLICY = "policy.conf"
        const val MEMORY = "AGENT_MEMORY.md"
        private const val DUMP_PATH = "/sdcard/adbguard_dump.xml"
        private const val POLL_MS = 2_000L
        private const val MAX_AUDIT = 300
        private const val MAX_CONSOLE_LINES = 300
    }
}
