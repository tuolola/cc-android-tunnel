// Copyright 2026 CC Android Tunnel contributors. Apache-2.0.
package dev.ccdesk.nativeapp.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.ccdesk.nativeapp.core.History
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.withContext

internal val LocalSearchHit = compositionLocalOf<SearchHit?> { null }

@Stable
internal class FindState {
    var query by mutableStateOf("")
    var options by mutableStateOf(SearchOptions())
    var result by mutableStateOf(SearchResults())
    var index by mutableIntStateOf(0)
    var reading by mutableStateOf(false)
    val current get() = result.hits.getOrNull(index)
    fun move(delta: Int) {
        val count = result.hits.size
        if (count > 0) index = (index + count + delta) % count
    }
}

@Composable
internal fun rememberFindState(
    sessionId: String, visible: Boolean, rows: List<ChatRow>, list: LazyListState, history: History?,
    online: Boolean, stopFollowing: () -> Unit, loadEarlier: () -> Unit,
): FindState {
    val find = remember(sessionId, visible) { FindState() }
    val query = find.query
    val options = find.options
    val header = if (history?.hasEarlier == true && online) 1 else 0
    val latestHeader by rememberUpdatedState(header)
    val latestRows by rememberUpdatedState(rows)
    val stop by rememberUpdatedState(stopFollowing)
    val earlier by rememberUpdatedState(loadEarlier)
    LaunchedEffect(find, query, options) {
        find.result = SearchResults()
        find.reading = query.isNotEmpty()
        if (query.isEmpty()) return@LaunchedEffect
        delay(160)
        val engine = withContext(Dispatchers.Default) { ConversationSearch(query, options) }
        snapshotFlow { latestRows.map { SearchRow(it.id, it.kind, it.content, it.tool) } }.conflate().collect { page ->
            val previous = find.current
            val result = withContext(Dispatchers.Default) { engine.find(page) { ensureActive() } }
            val retained = result.hits.indexOfFirst {
                previous != null && it.id == previous.id && it.kind == previous.kind && it.start == previous.start && it.text == previous.text
            }
            val visibleItems = list.layoutInfo.visibleItemsInfo
            val center = visibleItems.getOrNull(visibleItems.size / 2)?.index ?: list.firstVisibleItemIndex
            find.index = if (retained >= 0) retained else result.nearest(center - latestHeader)
            find.result = result
            find.reading = false
        }
    }
    val hit = find.current
    LaunchedEffect(find, hit, header) {
        if (hit != null) {
            stop()
            list.scrollToItem(hit.row + header, scrollOffset = -(list.layoutInfo.viewportSize.height * .18f).toInt())
        }
    }
    val cursor = history?.events?.firstOrNull()?.sequence
    var attempted by remember(find, query, options) { mutableStateOf<Long?>(null) }
    LaunchedEffect(find, query, options, find.reading, find.result, cursor, header, history?.loading) {
        if (query.isNotEmpty() && !find.reading && find.result.error == null && find.result.hits.isEmpty() &&
            header > 0 && history?.loading == false && cursor != null && attempted != cursor) {
            delay(280)
            attempted = cursor
            earlier()
        }
    }
    return find
}

@Composable
internal fun ConversationFindBar(find: FindState, loading: Boolean, close: () -> Unit) {
    val c = LocalDeskColors.current
    var filters by remember { mutableStateOf(false) }
    val options = find.options
    val hits = find.result.hits
    val hit = find.current
    Column(Modifier.fillMaxWidth().background(c.card).padding(horizontal = 8.dp, vertical = 4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            DeskField(find.query, { find.query = it }, "查找对话内容", Modifier.weight(1f).padding(horizontal = 4.dp),
                autoFocus = true, maxLength = 512)
            if (find.query.isNotEmpty() && find.result.error == null) DeskText(when {
                loading || find.reading -> "查找中"
                hits.isEmpty() -> "无匹配"
                else -> "${find.index + 1}/${hits.size}" + if (hits.size == MATCH_LIMIT) "+" else ""
            }, size = 12, color = c.mutedForeground)
            DeskIconButton("settings", "查找选项", selected = filters || options != SearchOptions()) { filters = !filters }
            DeskIconButton("chevron-up", "上一个结果", hits.size > 1) { find.move(-1) }
            DeskIconButton("chevron-down", "下一个结果", hits.size > 1) { find.move(1) }
            DeskIconButton("x", "关闭查找", onClick = close)
        }
        if (filters) {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                SearchKind.entries.forEach { kind ->
                    val selected = kind in options.scope
                    SOption(kind.label, selected) {
                        find.options = options.copy(scope = if (selected) options.scope - kind else options.scope + kind)
                    }
                }
            }
            Row(Modifier.padding(top = 4.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                SOption("区分大小写", options.caseSensitive) { find.options = options.copy(caseSensitive = !options.caseSensitive) }
                SOption("全字", options.wholeWord) { find.options = options.copy(wholeWord = !options.wholeWord) }
                SOption("正则", options.regex) { find.options = options.copy(regex = !options.regex) }
            }
            if (options.regex) DeskText("RE2 语法，不支持反向引用和环视。", size = 12, color = c.mutedForeground)
        }
        find.result.error?.let { DeskText(it, size = 13, color = c.primary) }
        if (hit != null) {
            // Also show the precise occurrence when it is inside very long output or code.
            BasicText(buildAnnotatedString {
                append(hit.kind.label + " · ")
                append(hit.text.substring((hit.start - 14).coerceAtLeast(0), hit.start).replace('\n', ' '))
                withStyle(SpanStyle(color = c.onPrimary, background = c.primary, fontWeight = FontWeight.Bold)) {
                    append(hit.text.substring(hit.start, minOf(hit.end, hit.start + 70)).replace('\n', ' '))
                }
                append(hit.text.substring(hit.end, minOf(hit.text.length, hit.end + 24)).replace('\n', ' '))
            }, Modifier.padding(4.dp), style = TextStyle(color = c.foreground, fontSize = 13.sp, lineHeight = 18.sp), maxLines = 2)
        }
    }
}
