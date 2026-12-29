package com.telegramtv

import com.telegramtv.ai.*
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Test

/** Runs the client against a local server that answers in each provider's format. */
class AiClientTest {
    private val answer = """{"lines":[{"n":1,"original":"നീ എവിടെ?","translation":"Where are you?"},{"n":2,"original":"","translation":""}]}"""
    private val expected = listOf(Line("നീ എവിടെ?", "Where are you?"), Line("", ""))
    private val server = MockWebServer().apply { start() }

    @After fun stop() = server.shutdown()

    private fun client(provider: Provider) = AiClient(provider, "http://127.0.0.1:${server.port}/v1", "secret-key")
    private fun reply(status: Int, text: String) = server.enqueue(MockResponse().setResponseCode(status).setBody(text))
    private fun quoted(text: String) = JSONObject.quote(text)
    private fun read(provider: Provider, model: String, reply: String): List<Line> {
        reply(200, reply)
        return runBlocking { client(provider).read(model, listOf("QUJD", "REVG"), "English") }
    }

    @Test fun claude() {
        val lines = read(Provider.CLAUDE, "claude-opus-5-6",
            """{"stop_reason":"end_turn","content":[{"type":"thinking","thinking":""},{"type":"text","text":${quoted(answer)}}]}""")
        assertEquals(expected, lines)
        val request = server.takeRequest()
        assertEquals("/v1/messages", request.path)
        assertEquals("secret-key", request.getHeader("x-api-key"))
        val body = JSONObject(request.body.readUtf8())
        assertEquals("default", body.getString("fallbacks"))
        assertEquals("server-side-fallback-2026-07-01", request.getHeader("anthropic-beta"))
        assertEquals("json_schema", body.getJSONObject("output_config").getJSONObject("format").getString("type"))
        val content = body.getJSONArray("messages").getJSONObject(0).getJSONArray("content")
        assertEquals("REVG", content.getJSONObject(3).getJSONObject("source").getString("data"))
    }

    @Test fun olderClaudeModelsGetNoUnsupportedSettings() {
        val body = buildRequest(Provider.CLAUDE, "claude-haiku-4-5", "s", listOf("QUJD"), "t").body
        assertFalse(body.has("fallbacks"))
        assertFalse(body.getJSONObject("output_config").has("effort"))
    }

    @Test fun gemini() {
        val lines = read(Provider.GEMINI, "gemini-x",
            """{"candidates":[{"content":{"parts":[{"text":"hmm","thought":true},{"text":${quoted(answer)}}]}}]}""")
        assertEquals(expected, lines)
        val request = server.takeRequest()
        assertEquals("/v1/models/gemini-x:generateContent", request.path)
        assertEquals("secret-key", request.getHeader("x-goog-api-key"))
    }

    @Test fun geminiSaysWhyItFailed() {
        reply(404, """{"error":{"message":"This model models/gemini-2.5-flash-lite is no longer available to new users. Please update your code to use models/gemini-3.5-flash-lite for the latest features."}}""")
        val gone = assertThrows(AiException::class.java) { runBlocking { client(Provider.GEMINI).translate("gemini-3.5-flash", listOf("a"), "English") } }
        assertTrue(gone.message!!.contains("Choose another model") && gone.permanent)
        assertEquals("gemini-3.5-flash-lite", gone.replacement)
        reply(200, """{"candidates":[{"finishReason":"SAFETY"}]}""")
        val blocked = assertThrows(AiException::class.java) { runBlocking { client(Provider.GEMINI).translate("gemini-3.5-flash", listOf("a"), "English") } }
        assertTrue(blocked.message!!.contains("SAFETY"))
        val config = buildRequest(Provider.GEMINI, "gemini-3.5-flash", "s", emptyList(), "t").body.getJSONObject("generationConfig")
        assertEquals("low", config.getJSONObject("thinkingConfig").getString("thinkingLevel"))
        assertTrue(config.has("responseJsonSchema"))
    }

    @Test fun openAi() {
        val lines = read(Provider.OPENAI, "gpt-x",
            """{"output":[{"type":"reasoning"},{"type":"message","content":[{"type":"output_text","text":${quoted(answer)}}]}]}""")
        assertEquals(expected, lines)
        val request = server.takeRequest()
        assertEquals("/v1/responses", request.path)
        assertEquals("Bearer secret-key", request.getHeader("authorization"))
        assertFalse(JSONObject(request.body.readUtf8()).getBoolean("store"))
    }

    @Test fun otherServicesMayWrapTheJson() {
        val lines = read(Provider.CUSTOM, "some/model",
            """{"choices":[{"message":{"content":${quoted("Here you go:\n```json\n$answer\n```")}}}]}""")
        assertEquals(expected, lines)
        val request = server.takeRequest()
        assertEquals("/v1/chat/completions", request.path)
    }

    @Test fun retriesWhenBusyAndWhenALineIsMissing() {
        reply(503, "busy")
        reply(200, """{"choices":[{"message":{"content":"{\"lines\":[]}"}}]}""")
        assertEquals(expected, read(Provider.CUSTOM, "m", """{"choices":[{"message":{"content":${quoted(answer)}}}]}"""))
        assertEquals(3, server.requestCount)
    }

    @Test fun aRejectedKeyIsReportedOnceAndNeverShown() {
        reply(401, """{"error":{"message":"bad key secret-key"}}""")
        val error = assertThrows(AiException::class.java) { runBlocking { client(Provider.OPENAI).models() } }
        assertTrue(error.message!!.contains("rejected the key"))
        assertFalse(error.message!!.contains("secret-key"))
        assertEquals(1, server.requestCount)
    }

    @Test fun modelListsKeepOnlyUsefulModels() {
        val openAi = parseModels(Provider.OPENAI, JSONObject("""{"data":[{"id":"gpt-6-luna"},{"id":"gpt-audio-1.5"},{"id":"whisper-1"}]}"""))
        assertEquals(listOf("gpt-6-luna"), openAi.map { it.id })
        val gemini = parseModels(Provider.GEMINI, JSONObject("""{"models":[
            {"name":"models/gemini-a","displayName":"A","supportedGenerationMethods":["generateContent"]},
            {"name":"models/gemini-embedding","supportedGenerationMethods":["embedContent"]}]}"""))
        assertEquals(listOf(AiModel("gemini-a", "A")), gemini)
    }
}
