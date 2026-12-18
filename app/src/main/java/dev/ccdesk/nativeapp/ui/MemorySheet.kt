// Copyright 2026 CC Android Tunnel contributors. Apache-2.0.
package dev.ccdesk.nativeapp.ui

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.ccdesk.nativeapp.core.*

private fun Project.location(state: WorkbenchState): String {
    val name = if (device.id == state.serverDeviceId) "服务端" else device.name.ifBlank { "未命名电脑" }
    val ambiguous = state.projects.any { it.device.name == device.name && it.device.id != device.id }
    return if (ambiguous) "$name · ${device.id.take(8)} · $path" else "$name · $path"
}

@Composable
internal fun MemorySheet(
    repo: WorkbenchRepository, state: WorkbenchState, project: Project? = null, session: Session? = null,
    close: () -> Unit,
) {
    val visible = project != null || session != null
    val c = LocalDeskColors.current
    val action = rememberAction()
    var target by remember(project?.root, session?.id) { mutableStateOf<Project?>(null) }
    var confirm by remember(project?.root, session?.id) { mutableStateOf(false) }
    var search by remember(project?.root, session?.id) { mutableStateOf("") }
    LaunchedEffect(visible) { if (visible) action.error = "" }
    val own = if (session == null) state.projects.find { it.root == project?.root } else state.projects.find { it.contains(session) }
    val current = session?.memory?.let { source -> state.projects.find(source::matches) } ?: own.takeIf { session?.memory == null }
    val members = state.projects.filter { it.root != current?.root && it.sharesMemoryWith(current) }
    val enabled = state.status == "online" && !action.busy && (session != null || own != null)
    fun select(choice: Project?) {
        action.error = ""
        target = choice
        confirm = true
    }
    DeskSheetOverlay(visible, { if (!action.busy) close() }, dismissible = !action.busy, scrimLabel = "关闭记忆设置") { motion ->
        SheetHeader(if (session != null) "会话记忆" else "项目共享记忆", motion, closeEnabled = !action.busy)
        NativeScrollContent(Modifier.fillMaxWidth(), PaddingValues(16.dp), 10.dp) {
            if (session == null && own == null) {
                DeskText("项目已移除。")
                return@NativeScrollContent
            }
            val source = current?.label ?: session?.memory?.path ?: "当前会话"
            DeskText("正在使用 · $source", weight = FontWeight.SemiBold)
            current?.let {
                DeskText(it.location(state), size = 13, color = c.mutedForeground)
                it.remote?.let { remote -> DeskText("Git · $remote", size = 13, color = c.mutedForeground) }
                if (it.memory?.overfull == true) {
                    DeskText("记忆索引过长，Claude 启动时只能读取一部分。可让 Claude 整理 MEMORY.md。", size = 14, color = c.primary)
                }
            }
            if (members.isNotEmpty()) {
                DeskText("与以下项目共享记忆", size = 14, weight = FontWeight.SemiBold)
                members.forEach {
                    val via = if (current?.remote != null && it.remote == current.remote) "同一仓库" else "手动关联"
                    DeskText("${it.label} · $via\n${it.location(state)}", size = 13, lineHeight = 19, color = c.mutedForeground)
                }
            } else if (current?.memory?.manual == true) {
                DeskText("使用独立记忆，已停止按仓库自动关联。", size = 14, color = c.mutedForeground)
            }
            if (confirm) {
                val next = target
                val message = when {
                    session != null && next == null -> "恢复默认记忆，仅影响这个会话。"
                    session != null -> "这个会话将读写「${next?.label}」的记忆。其他会话不受影响。"
                    next == null -> "将共享记忆复制一份留给本项目，之后不再按仓库自动关联。"
                    else -> "将「${own?.label}」的记忆合入「${next.label}」，此后两个项目会读写同一份记忆。"
                }
                DeskText(message, lineHeight = 22)
                next?.let { DeskText(it.location(state), size = 13, color = c.mutedForeground) }
                DeskText("从下次运行起生效。", size = 14, color = c.mutedForeground)
                DeskAction("确认更改", enabled, primary = true, loading = action.busy) {
                    action.run {
                        if (session != null) repo.setSessionMemory(session.id, next)
                        else repo.setProjectMemory(requireNotNull(own), next)
                        close()
                    }
                }
                DeskAction("返回选择", !action.busy) { confirm = false; action.error = "" }
                if (action.error.isNotEmpty()) DeskText(action.error, size = 14, color = c.primary)
            } else {
                if (session?.memory != null) DeskAction("恢复默认记忆", enabled) { select(null) }
                if (session == null && members.isNotEmpty()) DeskAction("取消共享并保留副本", enabled) { select(null) }
                DeskText(if (session != null) "让这个会话使用其他项目的记忆" else "与其他项目共享记忆", weight = FontWeight.SemiBold)
                val options = state.projects.filter { candidate ->
                    candidate.root != own?.root && candidate.root != current?.root &&
                        (session != null || !candidate.sharesMemoryWith(own))
                }
                if (options.size > 6) DeskField(search, { search = it }, "查找电脑、项目或路径", Modifier.fillMaxWidth())
                if (options.isEmpty()) DeskText("暂无其他可选项目。", size = 14, color = c.mutedForeground)
                options.filter { options.size <= 6 || it.label.contains(search, true) || it.location(state).contains(search, true) }
                    .forEach { choice ->
                        SheetRow("folder", choice.label, detail = choice.location(state), enabled = enabled) { select(choice) }
                    }
            }
        }
    }
}
