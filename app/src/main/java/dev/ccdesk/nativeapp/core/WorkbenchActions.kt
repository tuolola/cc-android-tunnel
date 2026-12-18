// Copyright 2026 CC Android Tunnel contributors. Apache-2.0.
package dev.ccdesk.nativeapp.core

import org.json.JSONObject
import java.text.BreakIterator
import java.util.Locale
import java.util.UUID

data class ServiceIdentity(val name: String, val color: String, val mark: String? = null) {
    fun fields(): JSONObject {
        val trimmed = name.trim()
        require(trimmed.length in 1..40 && name.none(Char::isISOControl)) { "名称应为 1 至 40 个字符，不能含控制字符。" }
        require(color in colors) { "请选择工作台颜色。" }
        val result = json("name" to trimmed, "color" to color)
        if (mark != null) {
            val chars = BreakIterator.getCharacterInstance(Locale.ROOT).apply { setText(mark) }
            require(mark.length in 1..16 && mark.none { it.isISOControl() || it.isWhitespace() } &&
                (chars.next(2) == BreakIterator.DONE || chars.next() == BreakIterator.DONE)) { "标记限 1 至 2 个字或表情，不能含空格。" }
            result.put("mark", mark)
        }
        return result
    }

    companion object {
        val colors = listOf("violet", "blue", "cyan", "green", "lime", "yellow", "orange", "red", "pink", "gray")
        fun from(value: JSONObject) = ServiceIdentity(value.getString("name"), value.getString("color"), value.stringOrNull("mark"))
    }
}

internal fun apiKeyFields(input: String): JSONObject {
    val key = input.trim()
    require(key.length in 1..1024 && key.all { it in '!'..'~' }) { "API Key 应为 1 至 1024 个可见英文字符，不能含空格。" }
    require(key.matches(Regex("""sk-ant-api[0-9]{2}-[A-Za-z0-9_-]+"""))) { "请使用 Anthropic 官方 API Key，不能使用登录令牌或管理密钥。" }
    return json("key" to key)
}

internal fun Project.reference() = json("deviceId" to device.id, "path" to path)

internal fun Project.sharesMemoryWith(project: Project?) =
    memory != null && memory.group == project?.memory?.group

internal suspend fun WorkbenchRepository.setProjectMemory(project: Project, target: Project?) {
    val projects = state.value.projects
    check(project in projects && (target == null || target in projects)) { "项目已变化，请重新选择。" }
    val fields = project.reference()
    if (target == null) command("project.memory.unlink", fields)
    else {
        check(target.root != project.root && !target.sharesMemoryWith(project)) { "项目已共享记忆。" }
        command("project.memory.link", fields.put("to", target.reference()))
    }
}

internal suspend fun WorkbenchRepository.setSessionMemory(sessionId: String, target: Project?) {
    val current = state.value
    check(current.sessions.any { it.id == sessionId } && (target == null || target in current.projects)) { "会话或项目已变化，请重新选择。" }
    command("session.memory", json("sessionId" to sessionId, "project" to target?.reference()))
}

private fun WorkbenchRepository.currentQueue(id: String): MessageQueue {
    val current = state.value
    return current.queue?.takeIf { current.selectedId == id && it.sessionId == id && current.histories[id]?.loading != true }
        ?: error("请等待本会话的消息队列加载完成。")
}

internal suspend fun WorkbenchRepository.enqueue(sessionId: String, text: String?, itemId: String = UUID.randomUUID().toString()) {
    val value = text?.trim()
    require(value == null || value.length in 1..MESSAGE_LIMIT) { "请输入 1 至 16000 个字符。" }
    currentQueue(sessionId).checkSpace(value)
    val fields = json("sessionId" to sessionId, "itemId" to itemId)
    if (value == null) fields.put("compact", true) else fields.put("text", value)
    command("queue.add", fields)
}

internal suspend fun WorkbenchRepository.changeQueue(sessionId: String, item: QueueItem, type: String, index: Int? = null) {
    val queue = currentQueue(sessionId)
    check(item in queue.items) { "这条消息已不在队列中。" }
    val fields = json("sessionId" to sessionId, "itemId" to item.id)
    when (type) {
        "queue.move" -> {
            require(index != null && index in queue.items.indices)
            fields.put("index", index)
        }
        "queue.send" -> {
            val run = state.value.sessions.first { it.id == sessionId }.activeRun
            check(!item.compact && run?.surface != "terminal") { "当前不能立即发送这条消息。" }
            check(run == null || state.value.adapter == "claude-code") { "模拟会话运行中只能排队。" }
        }
        "queue.remove" -> Unit
        else -> error("不支持的队列操作。")
    }
    command(type, fields)
}

internal suspend fun WorkbenchRepository.resumeQueue(sessionId: String, continueTurn: Boolean) {
    val queue = currentQueue(sessionId)
    val fields = json("sessionId" to sessionId)
    if (continueTurn) command("run.continue", fields)
    if (queue.paused && currentQueue(sessionId).paused) command("queue.resume", fields)
}

internal suspend fun WorkbenchRepository.compact(sessionId: String, expectedRun: ActiveRun?) {
    val session = state.value.sessions.firstOrNull { it.id == sessionId } ?: error("会话已不存在。")
    val run = session.activeRun
    check(run?.id == expectedRun?.id) { "运行状态已变化，请核对后重试。" }
    when {
        run == null -> command("session.compact", json("sessionId" to sessionId))
        run.surface == "terminal" -> {
            check(run.activity == "idle") { "请等待终端空闲再压缩。" }
            sendSessionText(sessionId, "/compact", run.id)
        }
        else -> enqueue(sessionId, null)
    }
}
