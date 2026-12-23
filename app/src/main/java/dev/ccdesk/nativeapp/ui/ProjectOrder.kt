// Copyright 2026 CC Android Tunnel contributors. Apache-2.0.
package dev.ccdesk.nativeapp.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.ccdesk.nativeapp.core.*
import kotlin.math.roundToInt

/** Drag in the complete per-computer list, even if the remote screen is filtered. */
@Composable
internal fun ColumnScope.ProjectOrder(
    projects: List<Project>, pins: List<String>, initial: Project, enabled: Boolean, commit: (List<Project>) -> Unit,
) {
    val c = LocalDeskColors.current
    val height = 64.dp
    val pixels = with(LocalDensity.current) { height.roundToPx() }
    val scroll = rememberScrollState()
    var viewport by remember { mutableIntStateOf(0) }
    var drag by remember(projects, enabled) { mutableIntStateOf(-1) }
    var pointer by remember { mutableFloatStateOf(0f) }
    val latestCommit by rememberUpdatedState(commit)
    val pinned = projects.count { it.root in pins }
    fun limits(index: Int) = if (index < pinned) 0 until pinned else pinned..projects.lastIndex
    fun destination() = if (drag < 0) -1 else ((pointer + scroll.value) / pixels - .5f)
        .roundToInt().coerceIn(limits(drag))
    fun move(from: Int, to: Int) {
        if (!enabled || from == to || from !in projects.indices || to !in limits(from)) return
        latestCommit(projects.toMutableList().apply { add(to, removeAt(from)) })
    }
    LaunchedEffect(initial.root) {
        scroll.scrollTo((projects.indexOfFirst { it.root == initial.root } - 1).coerceAtLeast(0) * pixels)
    }
    // Only request animation frames when the pointer can actually scroll the list.
    val edge = minOf(viewport / 3f, pixels.toFloat())
    val speed = when {
        drag < 0 || edge <= 0f -> 0f
        pointer < edge && scroll.canScrollBackward -> (pointer - edge) / edge
        pointer > viewport - edge && scroll.canScrollForward -> (pointer - viewport + edge) / edge
        else -> 0f
    }.coerceIn(-1f, 1f)
    val velocity by rememberUpdatedState(speed)
    LaunchedEffect(drag, speed != 0f) {
        if (speed == 0f) return@LaunchedEffect
        var previous = withFrameNanos { it }
        while (drag >= 0 && velocity != 0f) {
            val now = withFrameNanos { it }
            scroll.scrollBy(velocity * pixels * 9 * ((now - previous) / 1e9f).coerceAtMost(.05f))
            previous = now
        }
    }
    DeskText("长按左侧图标拖动，或点上下箭头。顺序会同步到其他设备，置顶项目排在前面。", size = 13, lineHeight = 19, color = c.mutedForeground)
    Column(Modifier.fillMaxWidth().weight(1f, fill = false).onSizeChanged { viewport = it.height }
        .verticalScroll(scroll, enabled = drag < 0)) {
        projects.forEachIndexed { index, project ->
            key(project.root) {
                val target = destination()
                Box(Modifier.fillMaxWidth().height(height)) {
                    Row(Modifier.fillMaxSize().background(if (drag == index) c.accent else c.card), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(44.dp).semantics { contentDescription = "拖动${project.label}" }
                            .pointerInput(projects, enabled, index, pixels) {
                                if (enabled) detectDragGesturesAfterLongPress(
                                    onDragStart = {
                                        drag = index
                                        pointer = (index + .5f) * pixels - scroll.value
                                    },
                                    onDragCancel = { drag = -1 },
                                    onDragEnd = {
                                        val to = destination()
                                        drag = -1
                                        move(index, to)
                                    },
                                    onDrag = { change, amount -> change.consume(); pointer += amount.y },
                                )
                            }, contentAlignment = Alignment.Center) {
                            DeskIcon(if (project.root in pins) "pin" else "menu", size = 18.dp, tint = c.mutedForeground)
                        }
                        Column(Modifier.weight(1f)) {
                            DeskText(project.label, size = 15, weight = FontWeight.Medium, maxLines = 1)
                            DeskText(project.path, size = 12, maxLines = 1, color = c.mutedForeground)
                        }
                        DeskIconButton("chevron-up", "上移${project.label}", enabled && index - 1 in limits(index)) { move(index, index - 1) }
                        DeskIconButton("chevron-down", "下移${project.label}", enabled && index + 1 in limits(index)) { move(index, index + 1) }
                    }
                    if (index == target && target != drag) Box(Modifier.align(if (target < drag) Alignment.TopStart else Alignment.BottomStart)
                        .fillMaxWidth().height(3.dp).background(c.primary))
                }
            }
        }
    }
}
