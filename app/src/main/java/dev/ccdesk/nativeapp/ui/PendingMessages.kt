// Copyright 2026 CC Android Tunnel contributors. Apache-2.0.
package dev.ccdesk.nativeapp.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.ccdesk.nativeapp.core.PendingMessage
import kotlinx.coroutines.delay

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PendingMessages(
    messages: List<PendingMessage>, fitting: Int, enabled: Boolean, foreground: List<String>,
    takeBack: () -> Unit, background: (List<String>) -> Unit,
) {
    val c = LocalDeskColors.current
    var requested by remember { mutableStateOf(emptySet<String>()) }
    LaunchedEffect(requested) {
        if (requested.isNotEmpty()) {
            delay(5_000)
            requested = emptySet()
        }
    }
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalAlignment = Alignment.End,
        verticalArrangement = Arrangement.spacedBy(6.dp)) {
        messages.forEach { message ->
            SelectionContainer {
                DeskText(message.text, Modifier.background(c.userBubble.copy(alpha = .55f), RoundedCornerShape(16.dp))
                    .padding(horizontal = 14.dp, vertical = 10.dp), size = 16, lineHeight = 24, color = c.mutedForeground)
            }
        }
        DeskText("待生效 · Claude 下一步会读取", size = 12, color = c.mutedForeground)
        if (fitting < messages.size) DeskText(
            if (fitting == 0) "合并会超过 16000 个字符，请先处理草稿。" else "草稿最多 16000 个字符，可分批撤回。",
            size = 12, color = c.mutedForeground)
        if (foreground.isNotEmpty()) DeskText("立即生效会将当前等待的任务转入后台。", size = 12, color = c.mutedForeground)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (foreground.isNotEmpty()) {
                val ready = foreground.filterNot(requested::contains)
                DeskAction("立即生效", enabled && ready.isNotEmpty()) {
                    requested = requested + ready
                    background(ready)
                }
            }
            DeskAction(if (fitting in 1 until messages.size) "撤回前 $fitting 条" else "撤回修改", enabled && fitting > 0) { takeBack() }
        }
    }
}
