package com.adbguard.companion.data

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentTest {
    private fun toolUse(id: String, name: String, input: JSONObject) = ModelReply(
        content = JSONArray().put(JSONObject().put("type", "tool_use").put("id", id).put("name", name).put("input", input)),
        toolCalls = listOf(ToolCall(id, name, input)),
        stopReason = "tool_use",
    )

    private fun say(text: String) = ModelReply(
        content = JSONArray().put(JSONObject().put("type", "text").put("text", text)),
        text = text,
        stopReason = "end_turn",
    )

    private class ScriptedModel(private val replies: List<ModelReply>) : ModelClient {
        var calls = 0
        val seenMessageCounts = mutableListOf<Int>()
        override suspend fun complete(system: String, messages: List<JSONObject>, tools: JSONArray): ModelReply {
            seenMessageCounts += messages.size
            return replies[minOf(calls++, replies.size - 1)]
        }
    }

    private class FakeTools(val result: ToolResult = ToolResult("root-local\tdevice", false)) : AgentTools {
        val calls = mutableListOf<Pair<String, JSONObject>>()
        override suspend fun run(name: String, input: JSONObject): ToolResult {
            calls += name to input
            return result
        }
    }

    @Test fun toolRoundTripBuildsValidHistory() = runBlocking {
        val model = ScriptedModel(listOf(toolUse("t1", "adb_guard", JSONObject().put("command", "devices")), say("Terminé")))
        val tools = FakeTools()
        val history = mutableListOf<JSONObject>()
        val events = mutableListOf<AgentEvent>()
        AgentLoop(model, tools).run(history, "liste les appareils") { events += it }

        assertEquals(listOf("adb_guard" to "devices"), tools.calls.map { it.first to it.second.getString("command") })
        // user, assistant(tool_use), user(tool_result), assistant(text)
        assertEquals(listOf("user", "assistant", "user", "assistant"), history.map { it.getString("role") })
        val result = history[2].getJSONArray("content").getJSONObject(0)
        assertEquals("tool_result", result.getString("type"))
        assertEquals("t1", result.getString("tool_use_id"))
        assertFalse(result.getBoolean("is_error"))
        assertTrue(events.last() === AgentEvent.Finished)
        assertTrue(events.any { it is AgentEvent.Say && it.text == "Terminé" })
    }

    @Test fun toolErrorsAreReportedToTheModel() = runBlocking {
        val model = ScriptedModel(listOf(toolUse("t1", "adb_guard", JSONObject().put("command", "shell reboot")), say("Bloqué")))
        val history = mutableListOf<JSONObject>()
        AgentLoop(model, FakeTools(ToolResult("code 3\nBLOQUÉ", true))).run(history, "redémarre") {}
        assertTrue(history[2].getJSONArray("content").getJSONObject(0).getBoolean("is_error"))
    }

    @Test fun apiErrorStopsAndRollsHistoryBack() = runBlocking {
        val model = ScriptedModel(listOf(ModelReply(error = "Clé API refusée (401)")))
        val history = mutableListOf<JSONObject>()
        val events = mutableListOf<AgentEvent>()
        AgentLoop(model, FakeTools()).run(history, "bonjour") { events += it }
        assertTrue(history.isEmpty())
        assertEquals("Clé API refusée (401)", (events.single() as AgentEvent.Failure).message)
    }

    @Test fun stepLimitStopsRunawayLoops() = runBlocking {
        val model = ScriptedModel(listOf(toolUse("t", "wait", JSONObject().put("seconds", 1))))
        val tools = FakeTools(ToolResult("ok", false))
        val events = mutableListOf<AgentEvent>()
        AgentLoop(model, tools, maxSteps = 3).run(mutableListOf(), "boucle") { events += it }
        assertEquals(3, tools.calls.size)
        assertTrue((events.last() as AgentEvent.Failure).message.contains("3"))
    }

    @Test fun cancellationDuringToolLeavesNoDanglingToolUse() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val tools = object : AgentTools {
            override suspend fun run(name: String, input: JSONObject): ToolResult {
                started.complete(Unit)
                CompletableDeferred<Unit>().await() // attend indéfiniment, comme une validation sans réponse
                return ToolResult("", false)
            }
        }
        val model = ScriptedModel(listOf(toolUse("t1", "adb_guard", JSONObject().put("command", "shell input tap 1 1"))))
        val history = mutableListOf<JSONObject>()
        val job = launch(start = CoroutineStart.UNDISPATCHED) { AgentLoop(model, tools).run(history, "touche") {} }
        started.await()
        job.cancelAndJoin()
        assertTrue(history.isEmpty())
    }

    @Test fun anthropicClientParsesTextAndToolUse() = runBlocking {
        var captured: Triple<String, Map<String, String>, String>? = null
        val transport = HttpTransport { url, headers, body ->
            captured = Triple(url, headers, body)
            HttpResult(
                200,
                """{"stop_reason":"tool_use","content":[{"type":"text","text":"Je regarde."},
                    {"type":"tool_use","id":"toolu_1","name":"read_screen","input":{}}]}""",
            )
        }
        val reply = AnthropicClient("sk-test-key-0123456789", "claude-sonnet-5-5", transport)
            .complete("système", listOf(JSONObject().put("role", "user").put("content", "salut")), AgentPrompt.TOOLS)

        assertNull(reply.error)
        assertEquals("Je regarde.", reply.text)
        assertEquals("read_screen", reply.toolCalls.single().name)
        assertEquals("tool_use", reply.stopReason)
        val (url, headers, body) = captured!!
        assertEquals("https://api.anthropic.com/v1/messages", url)
        assertEquals("sk-test-key-0123456789", headers["x-api-key"])
        assertEquals("2023-06-01", headers["anthropic-version"])
        val json = JSONObject(body)
        assertEquals("claude-sonnet-5-5", json.getString("model"))
        assertEquals(3, json.getJSONArray("tools").length())
        assertEquals("salut", json.getJSONArray("messages").getJSONObject(0).getString("content"))
    }

    @Test fun anthropicClientErrorsNeverLeakTheKey() = runBlocking {
        val key = "sk-secret-key-0123456789"
        fun client(code: Int, body: String) = AnthropicClient(key, "m", HttpTransport { _, _, _ -> HttpResult(code, body) })
        val auth = client(401, """{"error":{"type":"authentication_error","message":"invalid x-api-key"}}""")
            .complete("", emptyList(), JSONArray()).error!!
        assertTrue(auth, auth.startsWith("Clé API refusée (401)"))
        assertFalse(auth.contains(key))
        assertTrue(client(429, "{}").complete("", emptyList(), JSONArray()).error!!.contains("429"))
        assertTrue(client(-1, "timeout").complete("", emptyList(), JSONArray()).error!!.startsWith("Réseau indisponible"))
        assertNotNull(client(200, "pas du json").complete("", emptyList(), JSONArray()).error)
    }

    @Test fun screenParserListsVisibleElementsWithCenters() {
        val xml = """<?xml version='1.0' encoding='UTF-8' standalone='yes' ?>
            <hierarchy rotation="0">
            <node index="0" text="" resource-id="" class="android.widget.FrameLayout" clickable="false" bounds="[0,0][1080,2400]">
            <node index="1" text="Wi-Fi &amp; réseaux" resource-id="com.android.settings:id/title" clickable="true" bounds="[100,200][500,300]" />
            <node index="2" text="" content-desc="Retour" resource-id="" clickable="true" bounds="[0,100][100,200]" />
            <node index="3" text="" resource-id="" clickable="false" bounds="[0,0][10,10]" />
            </node></hierarchy>"""
        val out = ScreenParser.parse(xml)
        assertTrue(out, out.contains("(300,250) \"Wi-Fi & réseaux\" id=title cliquable"))
        assertTrue(out, out.contains("(50,150) desc=\"Retour\" cliquable"))
        assertFalse(out, out.contains("(5,5)"))
        assertTrue(ScreenParser.parse("<hierarchy/>").startsWith("Aucun élément"))
    }
}
