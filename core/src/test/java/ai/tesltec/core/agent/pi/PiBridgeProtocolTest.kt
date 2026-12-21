package ai.tesltec.core.agent.pi

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PiBridgeProtocolTest {
    @Test
    fun requestEscapesControlCharactersAndPreservesNestedPayload() {
        val request = PiBridgeRequest(
            id = "id-1",
            type = "prompt",
            payload = JSONObject()
                .put("text", "line 1\nline 2\t\"quoted\"")
                .put("nested", JSONObject().put("enabled", true))
                .put("items", org.json.JSONArray().put(1).put("two"))
        )

        val encoded = request.toJsonLine()
        val decoded = JSONObject(encoded)

        assertEquals("id-1", decoded.getString("id"))
        assertEquals("prompt", decoded.getString("type"))
        assertEquals("line 1\nline 2\t\"quoted\"", decoded.getJSONObject("payload").getString("text"))
        assertTrue(decoded.getJSONObject("payload").getJSONObject("nested").getBoolean("enabled"))
        assertEquals("two", decoded.getJSONObject("payload").getJSONArray("items").getString(1))
    }

    @Test
    fun frameParserReadsSuccessAndErrorFrames() {
        val success = PiBridgeFrame.parse(
            """{"type":"response","id":"a","ok":true,"payload":{"answer":"ready"}}"""
        ).getOrThrow()
        val failure = PiBridgeFrame.parse(
            """{"type":"error","id":"b","ok":false,"error":{"code":"denied","message":"No access"}}"""
        ).getOrThrow()

        assertTrue(success.ok)
        assertEquals("ready", success.payload.getString("answer"))
        assertFalse(failure.ok)
        assertEquals("denied", failure.error?.code)
        assertEquals("No access", failure.error?.message)
    }

    @Test
    fun jsonlParserHandlesFragmentedChunksAndCrLf() {
        val frames = mutableListOf<PiBridgeFrame>()
        val parser = PiJsonlParser(onFrame = frames::add)

        parser.accept("""{"type":"event","id":"1","ok":true}""" .take(18))
        parser.accept("""{"type":"event","id":"1","ok":true}""".drop(18) + "\r\n")
        parser.accept("""{"type":"response","id":"1","ok":true}""" + "\n")

        assertEquals(2, frames.size)
        assertEquals("event", frames[0].type)
        assertEquals("response", frames[1].type)
    }

    @Test
    fun jsonlParserReportsMalformedLinesAndContinues() {
        val frames = mutableListOf<PiBridgeFrame>()
        val invalid = mutableListOf<String>()
        val parser = PiJsonlParser(
            onFrame = frames::add,
            onInvalidLine = { line, _ -> invalid += line }
        )

        parser.accept("not-json\n" + """{"type":"response","id":"ok","ok":true}""" + "\n")

        assertEquals(listOf("not-json"), invalid)
        assertEquals(1, frames.size)
        assertEquals("ok", frames.single().id)
    }

    @Test
    fun flushParsesFinalLineWithoutNewline() {
        val frames = mutableListOf<PiBridgeFrame>()
        val parser = PiJsonlParser(onFrame = frames::add)

        parser.accept("""{"type":"response","id":"last","ok":true}""")
        parser.flush()

        assertEquals("last", frames.single().id)
    }
}
