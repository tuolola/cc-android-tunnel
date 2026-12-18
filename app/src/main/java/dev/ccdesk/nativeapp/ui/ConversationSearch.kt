// Copyright 2026 CC Android Tunnel contributors. Apache-2.0.
package dev.ccdesk.nativeapp.ui

import com.google.re2j.Pattern
import com.google.re2j.PatternSyntaxException
import org.commonmark.ext.gfm.strikethrough.StrikethroughExtension
import org.commonmark.ext.gfm.tables.TableCell
import org.commonmark.ext.gfm.tables.TablesExtension
import org.commonmark.node.*
import org.commonmark.parser.Parser
import org.json.JSONObject

internal const val MATCH_LIMIT = 5_000
internal enum class SearchKind(val label: String) {
    USER("我的消息"), REPLY("Claude 回复"), THINKING("思考"), INPUT("工具输入"), OUTPUT("工具输出")
}

internal data class SearchOptions(
    val scope: Set<SearchKind> = setOf(SearchKind.USER, SearchKind.REPLY),
    val caseSensitive: Boolean = false, val wholeWord: Boolean = false, val regex: Boolean = false,
)

internal data class SearchRow(val id: String, val kind: String, val text: String, val tool: ToolData?)
internal data class SearchHit(val row: Int, val id: String, val kind: SearchKind, val text: String, val start: Int, val end: Int)
internal data class SearchResults(val hits: List<SearchHit> = emptyList(), val error: String? = null) {
    fun nearest(visibleRow: Int) = hits.indices.minByOrNull { kotlin.math.abs(hits[it].row - visibleRow) } ?: 0
}

private fun wordChar(code: Int): Boolean {
    if (code == '_'.code) return true
    if (!Character.isLetterOrDigit(code) && Character.getType(code) !in markTypes) return false
    return when (Character.UnicodeScript.of(code)) {
        Character.UnicodeScript.HAN, Character.UnicodeScript.HIRAGANA, Character.UnicodeScript.KATAKANA -> false
        else -> true
    }
}
private val markTypes = setOf(Character.COMBINING_SPACING_MARK.toInt(), Character.NON_SPACING_MARK.toInt(),
    Character.ENCLOSING_MARK.toInt(), Character.LETTER_NUMBER.toInt(), Character.OTHER_NUMBER.toInt())
private fun String.boundary(index: Int) = index == 0 || index == length ||
    !wordChar(codePointBefore(index)) || !wordChar(codePointAt(index))

// Search the displayed words, keeping links, emphasis and inline code in the same
// paragraph but separating cells, paragraphs and code blocks.
private val parser by lazy {
    Parser.builder().extensions(listOf(TablesExtension.create(), StrikethroughExtension.create())).build()
}
private fun markdownBlocks(source: String): List<String> {
    val blocks = mutableListOf<String>()
    val inline = StringBuilder()
    fun flush() {
        if (inline.isNotEmpty()) blocks.add(inline.toString())
        inline.setLength(0)
    }
    val root = parser.parse(source)
    var next = root.firstChild
    while (next != null) {
        val node = next
        when (node) {
            is Paragraph, is Heading, is TableCell -> flush()
            is Text -> inline.append(node.literal)
            is Code -> inline.append(node.literal)
            is SoftLineBreak, is HardLineBreak -> inline.append('\n')
            is FencedCodeBlock -> { flush(); blocks.add(node.literal.trimEnd('\n')) }
            is IndentedCodeBlock -> { flush(); blocks.add(node.literal.trimEnd('\n')) }
        }
        next = node.firstChild
        if (next == null) {
            var parent: Node? = node
            while (parent != null && parent.next == null) parent = parent.parent
            next = parent?.next
        }
    }
    flush()
    return blocks
}

private fun SearchRow.parts(scope: Set<SearchKind>): List<Pair<SearchKind, String>> = buildList {
    fun part(type: SearchKind, value: String) {
        if (type in scope && value.isNotEmpty()) add(type to value)
    }
    fun reply(value: String) {
        if (SearchKind.REPLY in scope) markdownBlocks(value).forEach { part(SearchKind.REPLY, it) }
    }
    when (kind) {
        "user" -> part(SearchKind.USER, text)
        "thinking" -> part(SearchKind.THINKING, text)
        "reply" -> reply(text)
        "tool" -> if (tool != null) {
            val plan = if (tool.name == "ExitPlanMode") runCatching { JSONObject(tool.input).optString("plan") }.getOrNull() else null
            if (!plan.isNullOrBlank()) reply(plan)
            else {
                part(SearchKind.INPUT, tool.name)
                part(SearchKind.INPUT, tool.input)
            }
            if (SearchKind.OUTPUT in scope) {
                listOf(tool.output, tool.result).distinct().filter(String::isNotEmpty).forEach { raw ->
                    val displayed = if (raw.trimStart().startsWith("[")) parseToolOutput(raw) else null
                    if (displayed == null) part(SearchKind.OUTPUT, raw)
                    else displayed.filter { it.optString("type") == "text" }.forEach { part(SearchKind.OUTPUT, it.optString("text")) }
                }
            }
        }
        else -> part(SearchKind.REPLY, text)
    }
}

/** Each search owns one index. A streaming change only reparses its affected row. */
internal class ConversationSearch(private val query: String, private val options: SearchOptions) {
    private data class Indexed(val row: SearchRow, val parts: List<Pair<SearchKind, String>>)
    private val cache = mutableMapOf<String, Indexed>()
    private val pattern = try {
        val flags = Pattern.MULTILINE or if (options.caseSensitive) 0 else Pattern.CASE_INSENSITIVE
        Pattern.compile(if (options.regex) query else Pattern.quote(query), flags)
    } catch (_: PatternSyntaxException) { null }

    fun find(rows: List<SearchRow>, checkActive: () -> Unit = {}): SearchResults {
        if (query.isEmpty()) return SearchResults()
        if (options.scope.isEmpty()) return SearchResults(error = "请选择查找范围")
        val compiled = pattern ?: return SearchResults(error = "正则表达式无效或不受支持")
        val hits = mutableListOf<SearchHit>()
        rows.forEachIndexed { index, row ->
            checkActive()
            val entry = cache[row.id]?.takeIf { it.row == row }
                ?: Indexed(row, row.parts(options.scope)).also { cache[row.id] = it }
            entry.parts.forEach { (kind, text) ->
                val matcher = compiled.matcher(text)
                while (matcher.find()) {
                    checkActive()
                    val start = matcher.start()
                    val end = matcher.end()
                    if (start == end || options.wholeWord && !(text.boundary(start) && text.boundary(end))) continue
                    hits += SearchHit(index, row.id, kind, text, start, end)
                    if (hits.size == MATCH_LIMIT) return SearchResults(hits)
                }
            }
        }
        return SearchResults(hits)
    }
}
