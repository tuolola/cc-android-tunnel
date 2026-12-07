// Copyright 2026 CC Android Tunnel contributors. Apache-2.0.
package dev.ccdesk.nativeapp.core

import java.text.NumberFormat
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject

/** Resolves protocol phrases using the upstream Chinese service catalog bundled with the app. */
private object ServicePhrases {
    val catalog by lazy {
        val stream = checkNotNull(javaClass.getResourceAsStream("/ccdesk/service-zh.json"))
        stream.bufferedReader(Charsets.UTF_8).use { JSONObject(it.readText()) }
    }
    val slot = Regex("""\{\{\s*(\w+)(?:,\s*(\w+))?\s*}}""")

    fun render(value: Any?, fallback: String, depth: Int = 0): String {
        if (value !is JSONObject) return when (value) {
            is Number, is String -> value.toString()
            else -> fallback
        }
        val key = value.optString("key")
        if (depth >= 16 || !key.startsWith("service:")) return fallback.ifEmpty { key }
        val path = key.substringAfter(':').split('.')
        var node = catalog
        for (part in path.dropLast(1)) node = node.optJSONObject(part) ?: return fallback.ifEmpty { key }
        val params = value.optJSONObject("params")
        val leaf = path.last()
        val template = (node.opt(leaf) as? String) ?: (node.opt(leaf + "_other") as? String)
            ?: return fallback.ifEmpty { key }
        return slot.replace(template) { match ->
            val item = params?.opt(match.groupValues[1])
            val format = match.groupValues[2]
            when {
                item is JSONArray -> {
                    val items = (0 until item.length()).map { render(item.opt(it), "", depth + 1) }
                    when (format) {
                        "quoted" -> items.joinToString("") { "「$it」" }
                        "series" -> items.joinToString("、")
                        "parts" -> items.joinToString("；")
                        else -> items.joinToString("，")
                    }
                }
                item is Number && format == "number" -> NumberFormat.getInstance(Locale.CHINA).format(item)
                else -> render(item, "", depth + 1)
            }
        }
    }
}

internal fun JSONObject?.words(field: String, fallback: String = "") =
    ServicePhrases.render(this?.opt(field), fallback)
