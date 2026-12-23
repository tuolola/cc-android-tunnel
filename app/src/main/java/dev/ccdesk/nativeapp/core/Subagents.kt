// Copyright 2026 CC Android Tunnel contributors. Apache-2.0.
package dev.ccdesk.nativeapp.core

import org.json.JSONObject

private val agentIdPattern = Regex("[A-Za-z0-9_-]{1,128}")
private val agentStatuses = setOf("running", "completed", "failed", "stopped", "unknown")

internal fun JSONObject.sequenceNumber(name: String): Long {
    val value = opt(name)
    require(value is Int || value is Long)
    return (value as Number).toLong().also { require(it >= 0) }
}

private fun JSONObject.optionalText(key: String, limit: Int): String? {
    if (!has(key)) return null
    return (get(key) as String).also { require(it.length <= limit) }
}

data class Subagent(
    val agentId: String, val status: String, val toolUseId: String? = null,
    val description: String? = null, val agentType: String? = null, val background: Boolean = false,
) {
    val label get() = description?.takeIf(String::isNotBlank) ?: agentType?.takeIf(String::isNotBlank) ?: agentId

    companion object {
        internal fun from(value: JSONObject): Subagent {
            val id = value.get("agentId") as String
            val status = value.get("status") as String
            val tool = value.optionalText("toolUseId", 256)
            require(id.matches(agentIdPattern) && status in agentStatuses && tool != "")
            return Subagent(id, status, tool, value.optionalText("description", 300),
                value.optionalText("agentType", 100), value.has("background") && value.get("background") as Boolean)
        }
    }
}

// A list page can be empty even with more entries. The server filters out internal CLI tasks.
internal suspend fun WorkbenchRepository.subagentList(sessionId: String): List<Subagent> {
    val agents = linkedMapOf<String, Subagent>()
    val connection = state.value.connectionId
    var offset = 0
    do {
        val current = state.value
        check(current.connectionId == connection && current.sessions.any { it.id == sessionId }) { "会话已变化，请重试。" }
        val frame = command("subagent.list", json("sessionId" to sessionId, "offset" to offset))
        check(frame.opt("type") == "subagent.list" && frame.opt("sessionId") == sessionId) { "子代理列表与会话不匹配。" }
        val list = frame.getJSONArray("agents")
        for (i in 0 until list.length()) {
            val agent = Subagent.from(list.getJSONObject(i))
            agents[agent.agentId] = agent
        }
        if (!frame.has("nextOffset")) break
        val next = frame.opt("nextOffset")
        check(next is Int && next > offset) { "子代理分页位置无效。" }
        offset = next
    } while (true)
    return agents.values.toList()
}

internal data class SubagentPage(
    val sessionId: String, val agentId: String, val events: List<DeskEvent>,
    val hasEarlier: Boolean, val preparing: Boolean = false, val truncated: Boolean = false,
) {
    val firstSequence: Long get() = events.firstOrNull()?.sequence ?: 0L

    // A live refresh can overlap older pages or skip ahead. Never stitch across a gap or another parent.
    fun withEarlier(older: SubagentPage?): SubagentPage {
        if (older == null || !hasEarlier || sessionId != older.sessionId || agentId != older.agentId ||
            older.firstSequence !in 1L until firstSequence || older.events.last().sequence < firstSequence - 1) return this
        return copy(events = older.events.takeWhile { it.sequence < firstSequence } + events,
            hasEarlier = older.hasEarlier, truncated = truncated || older.truncated)
    }

    companion object {
        fun from(frame: JSONObject, sessionId: String, agentId: String, before: Long? = null): SubagentPage {
            check(frame.opt("type") == "subagent.page" && frame.opt("sessionId") == sessionId &&
                frame.opt("agentId") == agentId && agentId.matches(agentIdPattern)) { "子代理记录与请求不匹配。" }
            val array = frame.getJSONArray("events")
            val events = List(array.length()) { i ->
                val value = array.getJSONObject(i)
                val sequence = value.sequenceNumber("sequence")
                check(value.opt("sessionId") == sessionId && sequence > 0 && (before == null || sequence < before)) {
                    "子代理记录归属或序号错误。"
                }
                DeskEvent.from(value)
            }
            val first = events.firstOrNull()?.sequence ?: 0L
            val earlier = frame.get("hasEarlier") as Boolean
            check(frame.sequenceNumber("firstSequence") == first && (!earlier || first > 1) &&
                (before == null || events.lastOrNull()?.sequence == before - 1) &&
                events.zipWithNext().all { (a, b) -> a.sequence + 1 == b.sequence }) { "子代理记录不连续，请刷新。" }
            return SubagentPage(sessionId, agentId, events, earlier,
                frame.has("preparing") && frame.get("preparing") as Boolean,
                frame.has("truncated") && frame.get("truncated") as Boolean)
        }
    }
}

internal suspend fun WorkbenchRepository.subagentPage(sessionId: String, agentId: String, before: Long? = null): SubagentPage {
    require(agentId.matches(agentIdPattern) && (before == null || before > 0)) { "子代理标识或分页位置无效。" }
    val stateBefore = state.value
    check(stateBefore.selectedId == sessionId) { "主会话已切换。" }
    val fields = json("sessionId" to sessionId, "agentId" to agentId)
    if (before != null) fields.put("beforeSequence", before)
    val frame = command("subagent.history", fields)
    check(state.value.selectedId == sessionId && state.value.connectionId == stateBefore.connectionId) { "主会话已切换。" }
    return SubagentPage.from(frame, sessionId, agentId, before)
}
