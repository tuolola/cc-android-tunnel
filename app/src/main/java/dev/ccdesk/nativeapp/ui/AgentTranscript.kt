// Copyright 2026 CC Android Tunnel contributors. Apache-2.0.
package dev.ccdesk.nativeapp.ui

import android.os.SystemClock
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import dev.ccdesk.nativeapp.core.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

internal data class SavedAgentPage(
    val agent: Subagent, val page: SubagentPage, val index: Int, val offset: Int, val freshUntil: Long,
)

/** One parent and one connection own each cache. Never retain an unbounded transcript. */
internal class AgentPageCache {
    private val entries = linkedMapOf<String, SavedAgentPage>()
    fun get(agent: Subagent): SavedAgentPage? = entries[agent.agentId]?.takeIf {
        it.agent.toolUseId == agent.toolUseId && (it.agent == agent || it.agent.status == "running")
    }

    fun put(saved: SavedAgentPage) {
        val events = saved.page.events
        entries.remove(saved.agent.agentId)
        if (events.isEmpty() || events.size > 2_000) return
        var left = 2 * 1024 * 1024
        for (event in events) {
            left -= event.payload.toString().length + 160
            if (left < 0) return
        }
        entries[saved.agent.agentId] = saved
        if (entries.size > 3) entries.remove(entries.keys.first())
    }
}

@Composable
internal fun ColumnScope.AgentTranscript(
    repo: WorkbenchRepository, sessionId: String, agent: Subagent, cache: AgentPageCache,
) {
    val c = LocalDeskColors.current
    val saved = remember { cache.get(agent) }
    var page by remember { mutableStateOf(saved?.page) }
    var freshUntil by remember { mutableLongStateOf(saved?.freshUntil ?: 0L) }
    var wasRunning by remember { mutableStateOf(saved?.agent?.status == "running") }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var retry by remember { mutableIntStateOf(0) }
    var earlierCursor by remember { mutableStateOf<Long?>(null) }
    var earlierError by remember { mutableStateOf<String?>(null) }
    var searching by remember { mutableStateOf(false) }
    val list = rememberLazyListState(saved?.index ?: 0, saved?.offset ?: 0)
    val scope = rememberCoroutineScope()
    var following by remember { mutableStateOf(saved == null) }
    val latestAgent by rememberUpdatedState(agent)
    LaunchedEffect(list) {
        snapshotFlow { list.isScrollInProgress to list.canScrollForward }.collect { (moving, below) ->
            if (moving) following = !below
        }
    }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(cache) {
        onDispose {
            page?.let {
                cache.put(SavedAgentPage(latestAgent, it, list.firstVisibleItemIndex, list.firstVisibleItemScrollOffset, freshUntil))
            }
        }
    }
    LaunchedEffect(lifecycle, agent.status, retry) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            val running = agent.status == "running"
            val finished = wasRunning && !running
            wasRunning = running
            if (retry == 0 && !running && !finished && freshUntil > SystemClock.elapsedRealtime()) return@repeatOnLifecycle
            freshUntil = 0L
            error = null
            var last = 0L
            var interval = 2_000L
            var settled = false
            try {
                while (isActive) {
                    loading = true
                    val latest = repo.subagentPage(sessionId, agent.agentId)
                    page = latest.withEarlier(page)
                    loading = false
                    val answered = agent.status == "completed" &&
                        latest.events.lastOrNull { it.payload.opt("type") != "run.status" }?.payload?.opt("type") == "text.delta"
                    if (running) {
                        val tail = latest.events.lastOrNull()?.sequence ?: 0L
                        interval = if (last > 0 && last == tail) minOf(interval * 2, 10_000L) else 2_000L
                        last = tail
                        delay(interval)
                    } else if (!settled && (finished || latest.preparing || latest.events.isEmpty() ||
                            (agent.status == "completed" && !answered))) {
                        // The final CLI transcript can be flushed after the completion notification.
                        settled = true
                        delay(1_500)
                    } else {
                        if (answered) freshUntil = SystemClock.elapsedRealtime() + 30_000
                        break
                    }
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { error = e.message ?: "读取子代理记录失败。" }
            finally { loading = false }
        }
    }
    LaunchedEffect(earlierCursor) {
        val before = earlierCursor ?: return@LaunchedEffect
        earlierError = null
        try {
            val older = repo.subagentPage(sessionId, agent.agentId, before)
            page = page?.withEarlier(older)
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { earlierError = e.message ?: "读取更早记录失败。" }
        finally { earlierCursor = null }
    }
    val snapshot = page
    fun earlier() {
        // Search can request an earlier page well after the first composition.
        val current = page ?: return
        if (earlierCursor == null && current.hasEarlier) {
            following = false
            earlierCursor = current.firstSequence
        }
    }
    val history = remember(snapshot, earlierCursor) {
        History(events = snapshot?.events.orEmpty(), hasEarlier = snapshot?.hasEarlier == true, loading = earlierCursor != null)
    }
    val projection = remember { TranscriptProjection() }
    LaunchedEffect(snapshot) {
        // Status comes from the directory. The CLI's synthetic final event may describe an unknown state as completed.
        projection.update(history.events.filterNot { it.payload.opt("type") == "run.status" }, emptyList(), null)
    }
    val find = rememberFindState(agent.agentId, searching, projection.rows, list, history, true, { following = false }, { earlier() })
    LaunchedEffect(snapshot?.events?.lastOrNull()?.sequence, projection.rows.size) {
        if (following && !searching && projection.rows.isNotEmpty()) {
            withFrameNanos { }
            if (following && !searching) list.alignTranscriptEnd()
        }
    }
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            DeskText(agent.label, size = 16, weight = FontWeight.SemiBold, maxLines = 3)
            DeskText(listOfNotNull(agent.agentType?.takeIf { it != agent.label }, agent.statusText).joinToString(" · "),
                size = 13, color = c.mutedForeground)
        }
        DeskIconButton("search", "查找子代理记录", selected = searching) { searching = !searching }
        DeskIconButton("refresh-cw", "刷新子代理记录", !loading) { retry++ }
    }
    if (searching) ConversationFindBar(find, earlierCursor != null) { searching = false }
    val problem = error ?: earlierError
    if (problem != null) DeskText(problem, Modifier.padding(horizontal = 16.dp, vertical = 8.dp), size = 13, color = c.primary)
    if (snapshot?.truncated == true) DeskText("工作台截短了部分过长的内容。", Modifier.padding(16.dp), size = 13)
    if (snapshot?.events.isNullOrEmpty() && problem == null) {
        DeskText(if (loading || snapshot == null) "正在读取记录…" else if (snapshot.preparing || agent.status == "running")
            "子代理正在准备记录…" else "没有可用的子代理记录。", Modifier.padding(16.dp), size = 14, color = c.mutedForeground)
    }
    Box(Modifier.fillMaxWidth().weight(1f)) {
        LazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = PaddingValues(16.dp)) {
            if (snapshot?.hasEarlier == true) item("earlier") {
                DeskAction("加载更早的子代理记录", earlierCursor == null, loading = earlierCursor != null) { earlier() }
            }
            itemsIndexed(projection.rows, key = { _, row -> row.id }, contentType = { _, row -> row.kind }) { i, row ->
                val hit = find.current?.takeIf { it.row == i && it.id == row.id }
                CompositionLocalProvider(LocalSearchHit provides hit) {
                    ChatTranscriptRow(row, active = false, disabled = true, current = hit != null, send = { _, _ -> })
                }
            }
        }
        JumpToLatestButton(list.canScrollForward, Modifier.align(Alignment.BottomEnd).padding(12.dp)) {
            scope.launch {
                searching = false
                list.alignTranscriptEnd(animated = true)
                following = true
            }
        }
    }
}
