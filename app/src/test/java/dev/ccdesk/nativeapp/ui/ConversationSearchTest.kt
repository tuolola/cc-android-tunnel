// Copyright 2026 CC Android Tunnel contributors. Apache-2.0.
package dev.ccdesk.nativeapp.ui

import org.junit.Assert.*
import org.junit.Test

class ConversationSearchTest {
    private val rows = listOf(
        SearchRow("u", "user", "API API中文api ApiKey", null),
        SearchRow("a", "reply", "The **API** `key` costs money.\n\n```js\nconst API = 1;\n```", null),
        SearchRow("b", "thinking", "API", null),
        SearchRow("t", "tool", "", ToolData("t", "Read", input = "API", output = "API", result = "API")),
    )

    @Test fun defaultsCountEachVisibleOccurrenceAndStartNearTheViewport() {
        val result = ConversationSearch("API", SearchOptions()).find(rows)
        assertEquals(6, result.hits.size)
        assertEquals(4, result.nearest(1))
        assertEquals("API", result.hits[4].let { it.text.substring(it.start, it.end) })
        assertEquals(1, ConversationSearch("API key", SearchOptions()).find(rows).hits.size)
        assertEquals(5, ConversationSearch("API", SearchOptions(wholeWord = true)).find(rows).hits.size)
        assertEquals(4, ConversationSearch("API", SearchOptions(caseSensitive = true)).find(rows).hits.size)
        assertEquals(1, ConversationSearch("中文", SearchOptions(wholeWord = true)).find(rows).hits.size)
    }

    @Test fun canLimitToThinkingInputAndOutputAndIgnoreEmptyAndMalformedRegexes() {
        val onlyTools = SearchOptions(setOf(SearchKind.INPUT, SearchKind.OUTPUT, SearchKind.THINKING), regex = true)
        val found = ConversationSearch("^a.i$", onlyTools).find(rows)
        assertEquals(listOf(SearchKind.THINKING, SearchKind.INPUT, SearchKind.OUTPUT), found.hits.map { it.kind })
        assertTrue(ConversationSearch("^", onlyTools).find(rows).hits.isEmpty())
        assertNotNull(ConversationSearch("[", onlyTools).find(rows).error)
        assertNotNull(ConversationSearch("a", SearchOptions(emptySet())).find(rows).error)
        assertEquals(1, ConversationSearch("const API", SearchOptions()).find(rows).hits.size)
    }

    @Test fun boundedResultsAndUpdatedStreamingTextDoNotPoisonNextLookup() {
        val engine = ConversationSearch("x", SearchOptions())
        assertEquals(MATCH_LIMIT, engine.find(listOf(rows.first().copy(text = "x".repeat(5200)))).hits.size)
        assertTrue(engine.find(rows).hits.isEmpty())
        val output = """[{"type":"image","source":{"type":"base64","data":"hidden","media_type":"image/png"}},{"type":"text","text":"visible"}]"""
        val tool = listOf(rows.last().copy(tool = ToolData("t", result = output)))
        val options = SearchOptions(setOf(SearchKind.OUTPUT))
        assertTrue(ConversationSearch("hidden", options).find(tool).hits.isEmpty())
        assertEquals(1, ConversationSearch("visible", options).find(tool).hits.size)
    }
}
