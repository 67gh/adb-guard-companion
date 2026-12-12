package com.adbguard.companion.data

enum class PolicyAction { ALLOW, BLOCK, CONFIRM, CONFIRM_UI }

/** Même logique que classify() dans adb-guard.sh : première règle correspondante, défaut CONFIRM. */
object GuardPolicy {
    fun classify(policyText: String, command: String): PolicyAction {
        for (raw in policyText.lineSequence()) {
            val line = raw.trimEnd('\r')
            if (line.isEmpty() || line.startsWith("#")) continue
            val space = line.indexOf(' ')
            if (space <= 0) continue
            val action = runCatching { PolicyAction.valueOf(line.substring(0, space)) }.getOrNull() ?: continue
            val regex = runCatching { Regex(line.substring(space + 1)) }.getOrNull() ?: continue
            if (regex.containsMatchIn(command)) return action
        }
        return PolicyAction.CONFIRM
    }

    /** « adb-guard shell ls » ou « adb shell ls » -> « shell ls », sur une seule ligne. */
    fun normalize(input: String): String {
        val oneLine = input.replace(Regex("[\\t\\r\\n]"), " ").trim()
        return oneLine.removePrefix("adb-guard ").removePrefix("adb ").trim()
    }
}
