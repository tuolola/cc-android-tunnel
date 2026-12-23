// Copyright 2026 CC Android Tunnel contributors. Apache-2.0.
package dev.ccdesk.nativeapp.core

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class SubagentTest {
    private fun event(n: Int) = json("sessionId" to "s", "runId" to "s", "sequence" to n,
        "createdAt" to "2026-12-22T00:00:00Z", "payload" to json(
            "type" to "text.delta", "text" to "Part $n", "messageId" to "m$n"))
    private fun page(vararg ids: Int) = json("type" to "subagent.page", "sessionId" to "s", "agentId" to "agent_1",
        "firstSequence" to (ids.firstOrNull() ?: 0), "hasEarlier" to ((ids.firstOrNull() ?: 0) > 1),
        "events" to JSONArray(ids.map(::event)))
    private fun decode(value: JSONObject, before: Long? = null) = SubagentPage.from(value, "s", "agent_1", before)

    @Test fun summaryRequiresOpaqueIdAndKnownStatus() {
        val valid = json("agentId" to "task-A_1", "agentType" to "Explore", "toolUseId" to "tool",
            "status" to "running", "background" to true)
        val entry = Subagent.from(valid)
        assertEquals("Explore", entry.label)
        assertTrue(entry.background)
        assertEquals("搜索项目", Subagent.from(valid.put("description", "搜索项目")).label)
        for ((key, bad) in listOf("agentId" to "../task", "agentId" to "a/b", "agentId" to "a".repeat(129),
                "status" to "complete", "toolUseId" to "", "background" to "true", "description" to "x".repeat(301))) {
            assertTrue(key, runCatching { Subagent.from(JSONObject(valid.toString()).put(key, bad)) }.isFailure)
        }
        val session = Session.from(json("id" to "s", "subagentCount" to 2, "subagentRevision" to 3_000_000_000L))
        assertEquals(2, session.subagentCount)
        assertEquals(3_000_000_000L, session.subagentRevision)
    }

    @Test fun preparingAndTruncatedFlagsSurvivePagingWithoutDuplicatingTheOverlap() {
        val empty = decode(page().put("preparing", true))
        assertTrue(empty.preparing)
        assertFalse(empty.hasEarlier)
        assertEquals(0L, empty.firstSequence)
        val before = decode(page(1, 2).put("truncated", true), 3L)
        val later = decode(page(3, 4))
        val both = later.withEarlier(before)
        assertEquals((1L..4L).toList(), both.events.map { it.sequence })
        assertTrue(both.truncated)
        assertFalse(both.hasEarlier)
        val refreshed = decode(page(4, 5, 6))
        val merged = refreshed.withEarlier(both)
        assertEquals((1L..6L).toList(), merged.events.map { it.sequence })
        assertSame(refreshed.events.first(), merged.events[3])
        assertSame(refreshed, refreshed.withEarlier(before))
        assertSame(refreshed, refreshed.withEarlier(both.copy(agentId = "agent_2")))
        assertSame(refreshed, refreshed.withEarlier(both.copy(sessionId = "another")))
    }

    @Test fun rejectsMismatchedScopeOrderTypesAndCursor() {
        val invalid = listOf(page(1).put("sessionId", "other"), page(1).put("agentId", "other"),
            page(2).put("events", JSONArray().put(event(2).put("sessionId", "other"))),
            page(1, 3), page(2, 1), page(1, 1), page(0), page(1).put("hasEarlier", true),
            page().put("hasEarlier", true), page(2).put("firstSequence", 1),
            page(1).put("firstSequence", "1"), page(1).put("truncated", 1),
            page(1).put("events", JSONArray().put(event(1).put("sequence", 1.5))))
        invalid.forEach { assertTrue(it.toString(), runCatching { decode(it) }.isFailure) }
        for (n in listOf(1L, 3L)) assertTrue(runCatching { decode(page(1), n) }.isFailure)
    }
}
