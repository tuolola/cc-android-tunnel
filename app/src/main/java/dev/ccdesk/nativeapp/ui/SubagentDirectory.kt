// Copyright 2026 CC Android Tunnel contributors. Apache-2.0.
package dev.ccdesk.nativeapp.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.ccdesk.nativeapp.core.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

internal val Subagent.statusText: String get() = when (status) {
    "running" -> if (background) "后台运行中" else "运行中"
    "completed" -> "已完成"
    "failed" -> "失败"
    "stopped" -> "已停止"
    else -> "状态未知"
}

internal data class AgentDirectory(
    val repo: WorkbenchRepository,
    val parent: String?,
    val entries: List<Subagent>,
    val loading: Boolean,
    val error: String?,
    val refresh: () -> Unit,
    val open: (String, Subagent?) -> Unit,
    val approvalJump: Int,
    val viewing: Boolean,
)

internal val LocalAgents = compositionLocalOf<AgentDirectory?> { null }

@Composable
internal fun SubagentHost(
    repo: WorkbenchRepository, state: WorkbenchState, showChat: () -> Unit, content: @Composable () -> Unit,
) {
    val parent = state.sessions.find { it.id == state.selectedId }
    val connected = state.status == "online"
    var choice by remember(state.connectionId) { mutableStateOf<Pair<String, Subagent?>?>(null) }
    var retry by remember(parent?.id, state.connectionId) { mutableIntStateOf(0) }
    var error by remember(parent?.id, state.connectionId) { mutableStateOf<String?>(null) }
    var loading by remember(parent?.id, state.connectionId) { mutableStateOf(false) }
    var approvalJump by remember(parent?.id) { mutableIntStateOf(0) }
    val cache = remember(parent?.id, state.connectionId) { AgentPageCache() }
    val available = parent != null && connected && (state.adapter == "claude-code" || parent.subagentCount > 0)
    LaunchedEffect(parent?.id, state.connectionId, available, retry) {
        if (available) {
            loading = true
            error = null
            try { repo.refreshSubagents(parent.id) }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { error = e.message ?: "读取子代理列表失败。" }
            finally { loading = false }
        }
    }
    // The CLI can notify a start before persisting the launching tool ID.
    val missingTool = state.subagents.firstOrNull { it.status == "running" && it.toolUseId == null }?.agentId
    LaunchedEffect(parent?.id, parent?.activeRun?.surface, missingTool, state.connectionId) {
        if (parent?.activeRun?.surface == "terminal" && missingTool != null) {
            delay(1_800)
            retry++
        }
    }
    LaunchedEffect(parent?.id) { if (choice?.first != parent?.id) choice = null }
    fun open(sessionId: String, agent: Subagent?) {
        if (!connected) return
        if (sessionId != state.selectedId) repo.openSession(sessionId)
        choice = sessionId to agent
        showChat()
    }
    val visible = parent != null && choice?.first == parent.id && connected
    val directory = AgentDirectory(repo, parent?.id, state.subagents, loading, error, { retry++ }, ::open, approvalJump, visible)
    CompositionLocalProvider(LocalAgents provides directory.takeIf { connected }) { content() }
    val close = { choice = null }
    val selected = choice?.second
    val agent = selected?.let { old -> state.subagents.firstOrNull { it.agentId == old.agentId } ?: old }
    val back = { if (agent != null && parent != null) choice = parent.id to null else close() }
    DeskSheetOverlay(visible, close, onBack = back, heightFraction = .94f, scrimLabel = "关闭子代理") { motion ->
        if (parent == null || !visible) return@DeskSheetOverlay
        SheetHeader(if (agent == null) "子代理" else "子代理 · 只读", motion, closeLabel = "返回主会话",
            leading = if (agent == null) null else ({ DeskIconButton("arrow-left", "返回子代理列表", onClick = back) }))
        if (parent.activeRun?.activity == "waiting") {
            DeskText("主会话等待确认，请到电脑终端处理。", Modifier.padding(16.dp), size = 14, color = LocalDeskColors.current.primary)
        } else if (parent.activeRun?.status == "awaiting_approval") {
            DeskAction("主会话等待确认，返回处理", primary = true, modifier = Modifier.padding(horizontal = 16.dp)) {
                approvalJump++
                close()
            }
        }
        if (agent == null) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                DeskText(parent.title, Modifier.weight(1f), size = 15, maxLines = 1, weight = FontWeight.Medium)
                DeskIconButton("refresh-cw", "刷新子代理列表", !loading) { retry++ }
            }
            LazyColumn(Modifier.fillMaxWidth().weight(1f), contentPadding = PaddingValues(16.dp)) {
                if (loading) item { DeskText("正在读取子代理…") }
                error?.let { item { DeskText(it, size = 14) } }
                if (!loading && error == null && state.subagents.isEmpty()) item { DeskText("没有可用的子代理记录。") }
                items(state.subagents.asReversed().sortedByDescending { it.status == "running" }, key = { it.agentId }) { entry ->
                    AgentRow(entry) { open(parent.id, entry) }
                }
            }
        } else key(parent.id, agent.agentId, agent.toolUseId) {
            AgentTranscript(repo, parent.id, agent, cache)
        }
    }
}

@Composable
private fun AgentRow(agent: Subagent, onClick: () -> Unit) {
    val c = LocalDeskColors.current
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).deskPressable(c.muted, 10.dp, onClick = onClick)
        .semantics { role = Role.Button }.padding(vertical = 8.dp, horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        DeskText(agent.label, Modifier.weight(1f), size = 14, lineHeight = 20, maxLines = 2)
        DeskText(agent.statusText, size = 12, color = if (agent.status == "running") c.primary else c.mutedForeground)
        DeskIcon("chevron-right", size = 14.dp, tint = c.mutedForeground)
    }
}

/** Expanding an unselected row reads its directory without touching the main subscription. */
@Composable
internal fun SessionSubagents(session: Session, modifier: Modifier = Modifier) {
    val directory = LocalAgents.current ?: return
    val selected = directory.parent == session.id
    val count = maxOf(session.subagentCount, if (selected) directory.entries.size else 0)
    if (count == 0) return
    var expanded by remember(session.id) { mutableStateOf<Boolean?>(null) }
    var other by remember(session.id) { mutableStateOf(emptyList<Subagent>()) }
    var loading by remember(session.id) { mutableStateOf(false) }
    var failed by remember(session.id) { mutableStateOf(false) }
    var retry by remember(session.id) { mutableIntStateOf(0) }
    val open = expanded ?: (selected && directory.entries.any { it.status == "running" })
    LaunchedEffect(selected, open, session.id, session.subagentRevision, count, retry) {
        if (open && !selected) {
            loading = true
            failed = false
            try { other = directory.repo.subagentList(session.id) }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { failed = true }
            finally { loading = false }
        }
    }
    Column(modifier) {
        val c = LocalDeskColors.current
        Row(Modifier.fillMaxWidth().heightIn(min = 40.dp).deskPressable(c.muted, 8.dp) { expanded = !open }
            .semantics { role = Role.Button }, verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            DeskChevron(open, size = 14.dp)
            DeskText("子代理 · $count", size = 13, color = c.mutedForeground)
        }
        if (open) {
            val entries = if (selected) directory.entries else other
            val visible = entries.asReversed().sortedByDescending { it.status == "running" }.take(5)
            val reading = if (selected) directory.loading else loading
            val hasError = if (selected) directory.error != null else failed
            when {
                reading -> DeskText("读取中…", size = 13)
                hasError -> DeskAction("重试读取子代理") { if (selected) directory.refresh() else retry++ }
                entries.isEmpty() -> DeskText("没有可用的子代理记录。", size = 13)
            }
            visible.forEach { agent -> AgentRow(agent) { directory.open(session.id, agent) } }
            if (entries.size > visible.size) DeskAction("查看全部子代理（${entries.size}）") {
                directory.open(session.id, null)
            }
        }
    }
}

@Composable
internal fun AgentToolLink(tool: ToolData) {
    val directory = LocalAgents.current ?: return
    val sessionId = directory.parent ?: return
    val agent = directory.entries.find { it.toolUseId == tool.id } ?: return
    DeskAction("查看子代理 · ${agent.statusText}") { directory.open(sessionId, agent) }
}
