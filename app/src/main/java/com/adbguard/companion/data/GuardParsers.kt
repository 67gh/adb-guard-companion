package com.adbguard.companion.data

enum class AuditStatus {
    ALLOWED, BLOCKED, REQUIRE_CONFIRM, CONFIRM_UI, APPROVED, DENIED, TIMEOUT, UNSUPPORTED, UNKNOWN;

    companion object {
        fun parse(raw: String): AuditStatus = entries.firstOrNull { it.name == raw.trim() } ?: UNKNOWN
    }
}

data class AuditEntry(
    val timestamp: String,
    val status: AuditStatus,
    val rawStatus: String,
    val id: String,
    val command: String,
)

data class PendingRequest(
    val id: String,
    val status: AuditStatus,
    val created: String,
    val timeoutSeconds: Int,
    val command: String,
)

/** Moyen d'exécution choisi : ADB sans fil ou su (KernelSU / Magisk / APatch). */
enum class Backend { ADB, ROOT }

/** Résultat de termux-root-check.sh (root-check.txt). null = non testé. */
data class RootCheck(val root: Boolean, val shellUid: Boolean, val date: String, val detail: String)

/** Résultat écrit par termux-install.sh (install-status.txt) ou termux-pair.sh (pair-status.txt). */
data class ScriptStatus(val ok: Boolean, val date: String, val detail: String)

data class PolicyIssue(val line: Int, val message: String, val blocking: Boolean)

/** Analyse des formats écrits par adb-guard.sh. Code pur, testé sur la JVM. */
object GuardParsers {
    private val ID_REGEX = Regex("^[A-Za-z0-9-]{1,64}$")

    fun isValidId(id: String): Boolean = ID_REGEX.matches(id)

    /** Ligne : horodatage \t STATUT \t id \t commande */
    fun parseAuditLine(line: String): AuditEntry? {
        val parts = line.trimEnd('\r').split('\t', limit = 4)
        if (parts.size < 4) return null
        return AuditEntry(parts[0], AuditStatus.parse(parts[1]), parts[1], parts[2], parts[3])
    }

    /** Renvoie au plus [max] entrées, la plus récente en premier. */
    fun parseAudit(text: String, max: Int): List<AuditEntry> =
        text.lineSequence()
            .filter { it.isNotBlank() }
            .mapNotNull { parseAuditLine(it) }
            .toList()
            .takeLast(max)
            .reversed()

    /** Fichier pending/<id>.req au format clé=valeur. */
    fun parsePending(text: String): PendingRequest? {
        val map = text.lineSequence().mapNotNull { line ->
            val i = line.indexOf('=')
            if (i <= 0) null else line.substring(0, i).trim() to line.substring(i + 1).trimEnd('\r')
        }.toMap()
        val id = map["id"] ?: return null
        if (!isValidId(id)) return null
        val status = AuditStatus.parse(map["status"].orEmpty())
        if (status != AuditStatus.REQUIRE_CONFIRM && status != AuditStatus.CONFIRM_UI) return null
        return PendingRequest(
            id = id,
            status = status,
            created = map["created"].orEmpty(),
            timeoutSeconds = map["timeout"]?.toIntOrNull() ?: 0,
            command = map["command"].orEmpty(),
        )
    }

    private fun keyValues(text: String): Map<String, String> = text.lineSequence().mapNotNull { line ->
        val i = line.indexOf('=')
        if (i <= 0) null else line.substring(0, i).trim() to line.substring(i + 1).trimEnd('\r')
    }.toMap()

    /** Contenu de guard.conf lu par adb-guard.sh. Seules des valeurs fixes sont écrites. */
    val TIMEOUT_CHOICES = listOf(30, 60, 120, 300, 600)

    fun buildGuardConf(backend: Backend, rootUid: Int, timeoutSeconds: Int = 120): String {
        val uid = if (rootUid == 0) 0 else 2000
        val timeout = timeoutSeconds.coerceIn(5, 3600)
        return "# Écrit par ADB Guard Companion\n" +
            "BACKEND=${if (backend == Backend.ROOT) "root" else "adb"}\n" +
            "ROOT_UID=$uid\nSU_BIN=su\nTIMEOUT=$timeout\nAUDIT_MAX_KB=1024\n"
    }

    fun parseScriptStatus(text: String): ScriptStatus? {
        val map = keyValues(text)
        val status = map["STATUS"] ?: return null
        return ScriptStatus(status == "ok", map["DATE"].orEmpty(), map["DETAIL"].orEmpty())
    }

    fun parseRootCheck(text: String): RootCheck? {
        val map = keyValues(text)
        val root = map["ROOT"] ?: return null
        return RootCheck(
            root = root == "ok",
            shellUid = map["UID2000"] == "ok",
            date = map["DATE"].orEmpty(),
            detail = map["DETAIL"].orEmpty(),
        )
    }

    /** "primary:Documents/adb-guard" -> chemin vu depuis Termux, ou null hors stockage interne. */
    fun toTermuxPath(treeDocumentId: String): String? {
        if (!treeDocumentId.startsWith("primary:")) return null
        val rel = treeDocumentId.removePrefix("primary:").trim('/')
        return if (rel.isEmpty()) "\$HOME/storage/shared" else "\$HOME/storage/shared/$rel"
    }

    /** Chemin absolu vu par Termux, utilisable dans les arguments RUN_COMMAND. */
    fun toTermuxAbsolutePath(treeDocumentId: String): String? =
        toTermuxPath(treeDocumentId)?.replace("\$HOME", TERMUX_HOME)

    const val TERMUX_HOME = "/data/data/com.termux/files/home"

    private val POLICY_ACTIONS = setOf("ALLOW", "BLOCK", "CONFIRM", "CONFIRM_UI")

    /**
     * Vérifie policy.conf avec les mêmes règles de découpage qu'adb-guard.sh.
     * Les regex sont compilées en syntaxe Java : un échec n'est qu'un avertissement,
     * car bash utilise les expressions régulières étendues POSIX.
     */
    fun validatePolicy(text: String): List<PolicyIssue> = buildList {
        text.lines().forEachIndexed { index, raw ->
            val line = raw.trimEnd('\r')
            if (line.isBlank() || line.startsWith("#")) return@forEachIndexed
            val n = index + 1
            val space = line.indexOf(' ')
            if (space <= 0) {
                add(PolicyIssue(n, "règle sans expression régulière", true))
                return@forEachIndexed
            }
            val action = line.substring(0, space)
            val regex = line.substring(space + 1)
            when {
                action !in POLICY_ACTIONS -> add(PolicyIssue(n, "action inconnue « $action »", true))
                regex.isBlank() -> add(PolicyIssue(n, "expression régulière vide", true))
                runCatching { Regex(regex) }.isFailure ->
                    add(PolicyIssue(n, "expression à vérifier (syntaxe bash différente de Java)", false))
            }
        }
    }
}
