package com.adbguard.companion.data

import android.content.Context
import android.content.res.AssetManager
import android.net.Uri
import android.provider.DocumentsContract
import androidx.documentfile.provider.DocumentFile
import java.io.IOException

/**
 * Dossier partagé avec Termux, accédé via le Storage Access Framework
 * (aucune permission de stockage globale demandée).
 */
class GuardFolder(private val context: Context, val treeUri: Uri) {
    private val resolver = context.contentResolver

    private fun root(): DocumentFile? = DocumentFile.fromTreeUri(context, treeUri)

    fun treeDocumentId(): String = DocumentsContract.getTreeDocumentId(treeUri)

    fun isAccessible(): Boolean = root()?.let { it.isDirectory && it.canWrite() } ?: false

    fun hasFile(name: String): Boolean = root()?.findFile(name)?.isFile == true

    private fun directory(name: String): DocumentFile {
        val r = root() ?: throw IOException("Dossier inaccessible")
        r.findFile(name)?.let { if (it.isDirectory) return it }
        return r.createDirectory(name) ?: throw IOException("Création impossible : $name/")
    }

    private fun writeText(parent: DocumentFile, name: String, text: String) {
        val file = parent.findFile(name)
            ?: parent.createFile("application/octet-stream", name)
            ?: throw IOException("Création impossible : $name")
        val out = resolver.openOutputStream(file.uri, "wt") ?: throw IOException("Écriture impossible : $name")
        out.use { it.write(text.toByteArray(Charsets.UTF_8)) }
    }

    private fun readText(file: DocumentFile, maxBytes: Long = Long.MAX_VALUE): String {
        val input = resolver.openInputStream(file.uri) ?: return ""
        return input.use { stream ->
            val length = file.length()
            val skipped = length > maxBytes
            if (skipped) stream.skip(length - maxBytes)
            val text = stream.readBytes().toString(Charsets.UTF_8)
            if (skipped) text.substringAfter('\n', "") else text
        }
    }

    /** Écrit les fichiers de base. Renvoie la liste des actions effectuées. */
    fun deploy(assets: AssetManager, overwritePolicy: Boolean, guardConf: String): List<String> {
        val r = root() ?: throw IOException("Dossier inaccessible")
        val log = mutableListOf<String>()
        fun asset(name: String) = assets.open(name).use { it.readBytes().toString(Charsets.UTF_8) }

        writeText(r, "adb-guard.sh", asset("adb-guard.sh")); log += "adb-guard.sh écrit"
        writeText(r, "README-TERMUX.txt", asset("README-TERMUX.txt")); log += "README-TERMUX.txt écrit"
        writeText(r, "termux-install.sh", asset("termux-install.sh")); log += "termux-install.sh écrit"
        writeText(r, "termux-pair.sh", asset("termux-pair.sh")); log += "termux-pair.sh écrit"
        writeText(r, "termux-root-check.sh", asset("termux-root-check.sh")); log += "termux-root-check.sh écrit"
        writeText(r, "termux-selftest.sh", asset("termux-selftest.sh")); log += "termux-selftest.sh écrit"
        writeText(r, "guard.conf", guardConf); log += "guard.conf écrit"

        if (overwritePolicy || !hasFile("policy.conf")) {
            writeText(r, "policy.conf", asset("policy.conf")); log += "policy.conf écrit"
        } else log += "policy.conf conservé (déjà présent)"

        if (!hasFile("AGENT_MEMORY.md")) {
            writeText(r, "AGENT_MEMORY.md", asset("AGENT_MEMORY.md")); log += "AGENT_MEMORY.md créé"
        } else log += "AGENT_MEMORY.md conservé"

        if (!hasFile("audit.log")) {
            writeText(r, "audit.log", ""); log += "audit.log créé"
        } else log += "audit.log conservé"

        directory("pending"); directory("responses"); log += "dossiers pending/ et responses/ prêts"
        return log
    }

    fun listPending(): List<PendingRequest> {
        val dir = root()?.findFile("pending") ?: return emptyList()
        return dir.listFiles()
            .filter { it.isFile && it.name?.endsWith(".req") == true }
            .mapNotNull { runCatching { GuardParsers.parsePending(readText(it, 64_000)) }.getOrNull() }
            .sortedBy { it.created }
    }

    /** false si la demande n'existe plus (expirée ou déjà traitée). */
    fun respond(id: String, approve: Boolean): Boolean {
        require(GuardParsers.isValidId(id)) { "Identifiant invalide" }
        val pending = root()?.findFile("pending") ?: return false
        if (pending.findFile("$id.req") == null) return false
        writeText(directory("responses"), "$id.resp", if (approve) "APPROVE\n" else "DENY\n")
        return true
    }

    fun readAudit(max: Int): List<AuditEntry> {
        val file = root()?.findFile("audit.log") ?: return emptyList()
        return GuardParsers.parseAudit(readText(file, 512_000), max)
    }

    fun readFile(name: String): String? =
        root()?.findFile(name)?.takeIf { it.isFile }?.let { readText(it, 1_000_000) }

    fun writeFile(name: String, text: String) {
        writeText(root() ?: throw IOException("Dossier inaccessible"), name, text)
    }

    fun readStatus(name: String): ScriptStatus? = readFile(name)?.let(GuardParsers::parseScriptStatus)

    fun readRootCheck(): RootCheck? = readFile("root-check.txt")?.let(GuardParsers::parseRootCheck)

    /** Ajoute une ligne à audit.log (mode « wa » : n'écrase pas ce qu'écrit adb-guard). */
    fun appendAudit(line: String) {
        val r = root() ?: throw IOException("Dossier inaccessible")
        val file = r.findFile("audit.log")
            ?: r.createFile("application/octet-stream", "audit.log")
            ?: throw IOException("Création impossible : audit.log")
        val out = resolver.openOutputStream(file.uri, "wa") ?: throw IOException("Écriture impossible : audit.log")
        out.use { it.write((line + "\n").toByteArray(Charsets.UTF_8)) }
    }

    fun clearAudit() = writeFile("audit.log", "")

    fun auditSize(): Long = root()?.findFile("audit.log")?.length() ?: -1
}
