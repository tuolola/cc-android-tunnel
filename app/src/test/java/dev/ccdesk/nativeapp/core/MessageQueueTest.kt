// Copyright 2026 CC Android Tunnel contributors. Apache-2.0.
package dev.ccdesk.nativeapp.core

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

internal fun queueFrame(session: String = "s", paused: Boolean = false, items: JSONArray = JSONArray()) =
    json("type" to "session.queue", "sessionId" to session, "queue" to json("paused" to paused, "items" to items))
internal fun queuedText(text: String) = json("id" to UUID.randomUUID().toString(), "text" to text)

class MessageQueueTest {
    @Test fun acceptsBothKindsOfQueueContentAndHonorsBothLimits() {
        val compact = json("id" to UUID.randomUUID().toString(), "compact" to true)
        val items = JSONArray().put(queuedText("   abc  ").put("scenario", "question")).put(compact)
        val queue = MessageQueue.from(queueFrame(paused = true, items = items), "s")
        assertTrue(queue.paused)
        assertEquals(3, queue.textLength)
        assertEquals("question", queue.items.first().scenario)
        assertTrue(queue.items.last().compact)
        assertEquals("draft\n\nabc", withdrawnDraft("draft", queue.items.first()))
        assertThrows(IllegalArgumentException::class.java) { withdrawnDraft("x".repeat(15999), queue.items.first()) }

        val full = JSONArray(List(20) { queuedText("x".repeat(2000)) })
        val limit = MessageQueue.from(queueFrame(items = full), "s")
        assertEquals(40_000, limit.textLength)
        assertThrows(IllegalArgumentException::class.java) { limit.checkSpace(null) }
        assertThrows(IllegalArgumentException::class.java) { MessageQueue.from(queueFrame(items = full.put(compact)), "s") }
    }

    @Test fun rejectsMalformedContentAndDuplicateIdsWithoutLosingAnItem() {
        val item = queuedText("valid")
        val bad = listOf(
            JSONArray().put(JSONObject.NULL), JSONArray().put(item).put(item),
            JSONArray().put(queuedText("x").put("compact",true)), JSONArray().put(queuedText(" ")),
            JSONArray().put(queuedText("bad").put("scenario","other")), JSONArray().put(queuedText("abc").put("extra",true)),
            JSONArray().put(json("id" to UUID.randomUUID().toString(), "compact" to false)),
            JSONArray().put(queuedText("x".repeat(16001))), JSONArray(List(3) { queuedText("x".repeat(14000)) })
        )
        bad.forEach { assertTrue(runCatching { MessageQueue.from(queueFrame(items = it), "s") }.isFailure) }
        assertTrue(runCatching { MessageQueue.from(queueFrame().apply { getJSONObject("queue").put("paused","true") }, "s") }.isFailure)
    }
}
