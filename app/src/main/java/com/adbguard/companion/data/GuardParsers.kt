package com.adbguard.companion.data

enum class AuditStatus {
    ALLOWED, BLOCKED, REQUIRE_CONFIRM, CONFIRM_UI, APPROVED, DENIED, TIMEOUT, UNKNOWN;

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
