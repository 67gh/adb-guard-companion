package com.adbguard.companion.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

data class HttpResult(val code: Int, val body: String)

fun interface HttpTransport {
    fun post(url: String, headers: Map<String, String>, body: String): HttpResult
}

object UrlConnectionTransport : HttpTransport {
    override fun post(url: String, headers: Map<String, String>, body: String): HttpResult {
        val connection = URL(url).openConnection() as HttpURLConnection
        return try {
            connection.requestMethod = "POST"
            connection.connectTimeout = 15_000
            connection.readTimeout = 120_000
            connection.doOutput = true
            headers.forEach { (k, v) -> connection.setRequestProperty(k, v) }
            connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            HttpResult(code, stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty())
        } catch (e: IOException) {
            HttpResult(-1, e.message ?: "erreur réseau")
        } finally {
            connection.disconnect()
        }
    }
}

/** Client de l'API Messages d'Anthropic. La clé n'apparaît jamais dans les messages d'erreur. */
class AnthropicClient(
    private val apiKey: String,
    private val model: String,
    private val transport: HttpTransport = UrlConnectionTransport,
) : ModelClient {

    override suspend fun complete(system: String, messages: List<JSONObject>, tools: JSONArray): ModelReply =
        withContext(Dispatchers.IO) {
            val body = JSONObject()
                .put("model", model)
                .put("max_tokens", MAX_TOKENS)
                .put("system", system)
                .put("tools", tools)
                .put("messages", JSONArray(messages))
            val headers = mapOf(
                "x-api-key" to apiKey,
                "anthropic-version" to API_VERSION,
                "content-type" to "application/json",
            )
            val result = transport.post(URL, headers, body.toString())
            if (result.code !in 200..299) return@withContext ModelReply(error = describeError(result))
            parse(result.body)
        }

    internal fun parse(raw: String): ModelReply = try {
        val json = JSONObject(raw)
        val content = json.getJSONArray("content")
        val text = StringBuilder()
        val calls = mutableListOf<ToolCall>()
        for (i in 0 until content.length()) {
            val block = content.getJSONObject(i)
            when (block.optString("type")) {
                "text" -> text.append(block.optString("text"))
                "tool_use" -> calls += ToolCall(
                    block.getString("id"), block.getString("name"), block.optJSONObject("input") ?: JSONObject(),
                )
            }
        }
        ModelReply(content, text.toString(), calls, json.optString("stop_reason"))
    } catch (e: JSONException) {
        ModelReply(error = "Réponse illisible de l'API")
    }

    private fun describeError(r: HttpResult): String {
        val detail = runCatching { JSONObject(r.body).getJSONObject("error").getString("message") }.getOrNull()
        val prefix = when (r.code) {
            -1 -> return "Réseau indisponible : ${r.body.take(120)}"
            401 -> "Clé API refusée (401)"
            403 -> "Accès refusé (403)"
            429 -> "Trop de requêtes (429)"
            in 500..599 -> "Service Anthropic indisponible (${r.code})"
            else -> "Erreur API (${r.code})"
        }
        return if (detail.isNullOrBlank()) prefix else "$prefix : ${detail.take(300)}"
    }

    companion object {
        const val URL = "https://api.anthropic.com/v1/messages"
        const val API_VERSION = "2023-06-01"
        const val MAX_TOKENS = 2048

        /** Modèles proposés : identifiant, libellé. */
        val MODELS = listOf(
            "claude-haiku-5-5" to "Haiku (rapide, économique)",
            "claude-sonnet-5-5" to "Sonnet (équilibré)",
            "claude-opus-5-5" to "Opus (le plus capable)",
        )
        const val DEFAULT_MODEL = "claude-sonnet-5-5"
    }
}
