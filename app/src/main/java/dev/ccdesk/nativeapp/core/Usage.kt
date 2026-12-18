// Copyright 2026 CC Android Tunnel contributors. Apache-2.0.
package dev.ccdesk.nativeapp.core

import org.json.JSONObject

/** Keep a single time range and device/model pair for every page of a query. */
internal data class UsageFilter(
    val from: String,
    val to: String,
    val offsetMinutes: Int,
    val model: String = "",
    val deviceId: String = "",
) {
    fun summaryFields() = JSONObject().apply { if (deviceId.isNotEmpty()) put("deviceId", deviceId) }

    fun pageFields(offset: Int) = summaryFields().apply {
        put("from", from)
        put("to", to)
        put("offsetMinutes", offsetMinutes)
        put("limit", 25)
        put("offset", offset)
        if (model.isNotEmpty()) put("model", model)
    }
}

internal suspend fun WorkbenchRepository.usagePage(filter: UsageFilter, offset: Int = 0): JSONObject {
    val page = command("usage.query", filter.pageFields(offset))
    check(page.opt("type") == "usage.page" && page.optJSONArray("rows") != null &&
        page.optJSONArray("byDevice") != null && page.optJSONArray("byModel") != null &&
        page.optJSONObject("totals") != null && page.optJSONArray("models") != null) {
        "工作台未返回完整的用量明细。"
    }
    return page
}
