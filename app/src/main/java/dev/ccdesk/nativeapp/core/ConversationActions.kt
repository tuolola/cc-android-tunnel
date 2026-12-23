// Copyright 2026 CC Android Tunnel contributors. Apache-2.0.
package dev.ccdesk.nativeapp.core

import org.json.JSONArray
import org.json.JSONObject

internal data class PendingMessage(val id: String, val text: String)

/** The first message starts the run. Only subsequent, unconsumed SDK inputs may be taken back. */
internal fun pendingMessages(events: List<DeskEvent>, run: ActiveRun?): List<PendingMessage> {
    if (run == null || run.surface == "terminal") return emptyList()
    var first = true
    val messages = linkedMapOf<String, PendingMessage>()
    val delivery = mutableMapOf<String, String>()
    for (event in events) {
        if (event.runId != run.id) continue
        val payload = event.payload
        when (payload.opt("type")) {
            "message.user" -> {
                val id = payload.stringOrNull("messageId")
                if (!first && !payload.optBoolean("continued") && id != null)
                    messages[id] = PendingMessage(id, payload.optString("text"))
                first = false
            }
            "message.delivery" -> delivery[payload.optString("messageId")] = payload.optString("status")
        }
    }
    return messages.values.filter { delivery[it.id] == "submitted" || delivery[it.id] == "queued" }
}

internal fun restoredInput(messages: List<PendingMessage>, draft: String) =
    (messages.map { it.text } + draft).filter(String::isNotEmpty).joinToString("\n")

/** Never let the editor's length filter silently discard the tail of a restored message. */
internal fun fittingMessages(messages: List<PendingMessage>, draft: String): List<PendingMessage> {
    var used = draft.length
    return messages.takeWhile {
        used += it.text.length + if (used > 0) 1 else 0
        used <= MESSAGE_LIMIT
    }
}

/** A receipt can win a race with any request. Restore only the acknowledged prefix, once, in order. */
internal suspend fun WorkbenchRepository.withdrawPending(
    sessionId: String, runId: String, pending: List<PendingMessage>, draft: String,
    restore: (List<PendingMessage>) -> Unit,
) {
    check(restoredInput(pending, draft).length <= MESSAGE_LIMIT) { "合并后超过 16000 个字符，请先处理当前草稿。" }
    val connection = state.value.connectionId
    val withdrawn = mutableListOf<PendingMessage>()
    try {
        for (message in pending) {
            val state = state.value
            val session = state.sessions.find { it.id == sessionId }
            val history = state.histories[sessionId]
            check(state.connectionId == connection && state.selectedId == sessionId &&
                session?.activeRun?.id == runId && history != null &&
                !history.loading && message in pendingMessages(history.events, session.activeRun)) {
                "插话已生效或会话已变化，请核对当前对话。"
            }
            command("message.withdraw", json("sessionId" to sessionId, "messageId" to message.id))
            withdrawn += message
        }
    } finally {
        if (withdrawn.isNotEmpty()) restore(withdrawn)
    }
}

internal suspend fun WorkbenchRepository.renameDevice(device: Device, input: String) {
    val current = state.value
    val computer = remoteComputers(current).find { it.device.id == device.id }?.device
    check(computer != null && computer.name == device.name && computer.hostname == device.hostname) { "电脑名称已变化，请重新选择。" }
    val name = input.trim()
    require(name.length <= 40 && input.none(Char::isISOControl)) { "电脑名称最多 40 个字符，不能包含控制字符。" }
    command("device.rename", json("deviceId" to device.id, "name" to name))
}

internal fun WorkbenchState.orderedProjects(deviceId: String, pinned: List<String> = projectPins) =
    projects.filter { it.device.id == deviceId }.sortedByDescending { it.root in pinned }

internal fun WorkbenchState.orderFields(deviceId: String, ordered: List<Project>, pins: List<String> = projectPins): JSONObject {
    val actual = projects.filter { it.device.id == deviceId }
    require(ordered.size <= 1000) { "一次最多可排序 1000 个项目。" }
    check(deviceId !in excludedComputerDeviceIds() && actual.isNotEmpty() && actual.size == ordered.size &&
        actual.toSet() == ordered.toSet() && ordered == ordered.sortedByDescending { it.root in pins }) {
        "项目列表已变化，请重新排序。"
    }
    return json("deviceId" to deviceId, "paths" to JSONArray(ordered.map { it.path }))
}
