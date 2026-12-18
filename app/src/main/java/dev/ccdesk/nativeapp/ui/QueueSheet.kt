// Copyright 2026 CC Android Tunnel contributors. Apache-2.0.
package dev.ccdesk.nativeapp.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.ccdesk.nativeapp.core.MessageQueue
import dev.ccdesk.nativeapp.core.QueueItem
import dev.ccdesk.nativeapp.core.QueueSummary

internal fun QueueSummary.label() = if (paused) "已暂停 · $count" else "排队中 · $count"

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun QueueSheet(
    visible: Boolean, queue: MessageQueue?, terminal: Boolean, mayInterrupt: Boolean,
    enabled: Boolean, busy: Boolean, error: String, close: () -> Unit, resume: () -> Unit,
    change: (String, QueueItem, Int?) -> Unit,
) {
    val c = LocalDeskColors.current
    val items = queue?.items.orEmpty()
    var confirming by remember(visible, queue) { mutableStateOf<String?>(null) }
    DeskSheetOverlay(visible, close, dismissible = !busy, scrimLabel = "关闭消息队列") { motion ->
        SheetHeader("消息队列 · ${items.size}/20", motion, closeEnabled = !busy)
        NativeScrollContent(Modifier.fillMaxWidth(), PaddingValues(horizontal = 16.dp, vertical = 12.dp), 10.dp) {
            val hint = when {
                queue == null -> "正在同步队列…"
                items.isEmpty() -> "队列已清空。"
                terminal -> "当前会话由电脑终端持有。退出终端后才能继续发送。"
                queue.paused -> "队列已暂停。继续后按顺序发送，未完成的对话会先恢复。"
                else -> "当前回复结束后按顺序发送。撤回的文字会放在草稿末尾。"
            }
            DeskText(hint, size = 14, color = c.mutedForeground, lineHeight = 21)
            if (queue?.paused == true && !terminal && items.isNotEmpty()) {
                DeskAction("继续队列", enabled, primary = true, onClick = resume)
            }
            if (error.isNotEmpty()) DeskText(error, size = 14, color = c.primary)
            items.forEachIndexed { index, item ->
                key(item.id) {
                    var expanded by remember { mutableStateOf(false) }
                    Column(Modifier.fillMaxWidth().background(c.muted, RoundedCornerShape(16.dp)).padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            DeskText("${index + 1} · " + if (item.compact) "压缩上下文" else "消息",
                                Modifier.weight(1f), size = 14, weight = FontWeight.SemiBold)
                            DeskIconButton("chevron-up", "上移第 ${index + 1} 条", enabled && index > 0) {
                                change("queue.move", item, index - 1)
                            }
                            DeskIconButton("chevron-down", "下移第 ${index + 1} 条", enabled && index < items.lastIndex) {
                                change("queue.move", item, index + 1)
                            }
                        }
                        item.text?.let { text ->
                            SelectionContainer { DeskText(if (expanded) text else text.take(320), size = 15, lineHeight = 22) }
                            if (text.length > 320) DeskAction(if (expanded) "收起" else "展开全文") { expanded = !expanded }
                        }
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            if (confirming == item.id) {
                                DeskAction("确认删除", enabled) { change("queue.remove", item, null) }
                                DeskAction("取消", !busy) { confirming = null }
                            } else {
                                if (!item.compact) {
                                    if (!terminal) DeskAction("立即发送", enabled && mayInterrupt) { change("queue.send", item, null) }
                                    DeskAction("撤回到草稿", enabled) { change("withdraw", item, null) }
                                }
                                DeskAction("删除", enabled) { confirming = item.id }
                            }
                        }
                    }
                }
            }
        }
    }
}
