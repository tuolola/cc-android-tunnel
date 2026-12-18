// Copyright 2026 CC Android Tunnel contributors. Apache-2.0.
package dev.ccdesk.nativeapp.core

import org.json.JSONObject
import java.util.UUID

const val MESSAGE_LIMIT = 16_000
const val QUEUE_ITEM_LIMIT = 20
const val QUEUE_TEXT_LIMIT = 40_000

data class QueueSummary(val count: Int, val paused: Boolean) {
    companion object {
        fun from(value: JSONObject): QueueSummary {
            val count = value.opt("count")
            require(count is Int && count in 1..QUEUE_ITEM_LIMIT)
            return QueueSummary(count, value.opt("paused") as Boolean)
        }
    }
}

data class QueueItem(val id: String, val text: String?, val scenario: String = "chat") {
    val compact: Boolean get() = text == null

    companion object {
        private val fields = setOf("id", "text", "compact", "scenario")
        private val scenarios = setOf("chat", "tool", "question", "plan", "error")
        fun from(item: JSONObject): QueueItem {
            require(item.keys().asSequence().all { it in fields })
            val id = item.opt("id") as String
            require(UUID.fromString(id).toString().equals(id, ignoreCase = true))
            val scenario = if (item.has("scenario")) item.opt("scenario") as String else "chat"
            require(scenario in scenarios)
            val text = if (item.has("text")) {
                require(!item.has("compact"))
                (item.opt("text") as String).trim().also { require(it.length in 1..MESSAGE_LIMIT) }
            } else {
                require(item.opt("compact") == true)
                null
            }
            return QueueItem(id, text, scenario)
        }
    }
}

/** Queue details belong only to the selected subscription. The list uses Session.queued. */
data class MessageQueue(val sessionId: String, val paused: Boolean, val items: List<QueueItem>) {
    val textLength = items.sumOf { it.text?.length ?: 0 }

    fun checkSpace(text: String?) {
        require(items.size < QUEUE_ITEM_LIMIT) { "队列最多可放 20 条消息。" }
        require(textLength + (text?.length ?: 0) <= QUEUE_TEXT_LIMIT) { "队列文字总长不能超过 40000 个字符。" }
    }

    companion object {
        fun from(frame: JSONObject, sessionId: String): MessageQueue {
            require(frame.opt("type") == "session.queue" && frame.opt("sessionId") == sessionId)
            val queue = frame.getJSONObject("queue")
            val array = queue.getJSONArray("items")
            require(array.length() <= QUEUE_ITEM_LIMIT)
            val items = List(array.length()) { QueueItem.from(array.getJSONObject(it)) }
            require(items.distinctBy { it.id }.size == items.size)
            return MessageQueue(sessionId, queue.opt("paused") as Boolean, items).also {
                require(it.textLength <= QUEUE_TEXT_LIMIT)
            }
        }
    }
}

internal fun withdrawnDraft(draft: String, item: QueueItem): String {
    val text = requireNotNull(item.text)
    val combined = if (draft.isEmpty()) text else "$draft\n\n$text"
    require(combined.length <= MESSAGE_LIMIT) { "合并后超过 16000 个字符，请先处理当前草稿。" }
    return combined
}
