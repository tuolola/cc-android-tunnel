// Copyright 2026 CC Android Tunnel contributors. Apache-2.0.
package dev.ccdesk.nativeapp.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.ccdesk.nativeapp.core.*
import org.json.JSONObject

private val identityColors = mapOf(
    "violet" to ("紫" to Color(0xff8055c9)), "blue" to ("蓝" to Color(0xff3465c8)),
    "cyan" to ("青" to Color(0xff007a8e)), "green" to ("绿" to Color(0xff16814c)),
    "lime" to ("青柠" to Color(0xff5a781b)), "yellow" to ("黄" to Color(0xff946500)),
    "orange" to ("橙" to Color(0xffb75216)), "red" to ("红" to Color(0xffbd3947)),
    "pink" to ("粉" to Color(0xffb2357d)), "gray" to ("灰" to Color(0xff606975)),
)

@Composable
internal fun IdentityBadge(identity: ServiceIdentity, modifier: Modifier = Modifier) {
    val color = identityColors[identity.color]?.second ?: LocalDeskColors.current.primary
    val mark = identity.mark ?: identity.name.takeIf { it.isNotBlank() }?.let { it.substring(0, it.offsetByCodePoints(0, 1)) } ?: "CC"
    Box(modifier.size(44.dp).background(color, CircleShape), contentAlignment = Alignment.Center) {
        DeskText(mark, size = 16, color = Color.White, weight = FontWeight.SemiBold, maxLines = 1)
    }
}

@Composable
internal fun ServiceMenuBadge(identity: ServiceIdentity, open: () -> Unit) {
    IdentityBadge(identity, Modifier.deskPressable(LocalDeskColors.current.accent, 24.dp, onClick = open)
        .semantics { role = Role.Button; contentDescription = "工作台菜单，${identity.name}" })
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ServiceSettings(state: WorkbenchState, repo: WorkbenchRepository) {
    val identity = state.identity
    var name by remember(identity) { mutableStateOf(identity?.name.orEmpty()) }
    var mark by remember(identity) { mutableStateOf(identity?.mark.orEmpty()) }
    var color by remember(identity) { mutableStateOf(identity?.color ?: "violet") }
    val action = rememberAction()
    SSection("工作台标识") {
        Column(Modifier.padding(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                IdentityBadge(ServiceIdentity(name, color, mark.takeIf { it.isNotBlank() }))
                SNativeText(name.ifBlank { "未命名工作台" }, Modifier.weight(1f), size = 16, weight = FontWeight.Medium)
            }
            SHint("同步到连接此工作台的手机、电脑和终端。")
            SField("工作台名称", name, { name = it }, "最多 40 个字符", enabled = !action.busy, maxLength = 40)
            SField("标记（可选）", mark, { mark = it }, "1 至 2 个字或表情", enabled = !action.busy, maxLength = 16)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                identityColors.forEach { (value, style) -> SOption(style.first, value == color) { color = value } }
            }
            SHint(action.error, true)
            val next = ServiceIdentity(name.trim(), color, mark.ifEmpty { null })
            SAction("保存标识", busy = action.busy, enabled = name.isNotBlank() && identity != next) {
                action.run { repo.command("identity.update", json("identity" to next.fields())) }
            }
            if (identity != null) SAction("清除标识", secondary = true, enabled = !action.busy) {
                action.run { repo.command("identity.update", json("identity" to null)) }
            }
        }
    }
    if (state.adapter == "claude-code") ClaudeVersionSection(state.claudeVersions, repo)
}

@Composable
private fun ClaudeVersionSection(versions: JSONObject?, repo: WorkbenchRepository) {
    val action = rememberAction()
    var requested by remember { mutableStateOf("") }
    var confirm by remember(versions) { mutableStateOf<String?>(null) }
    LaunchedEffect(repo) { action.run { repo.command("claude.versions.get") } }
    val custom = versions?.stringOrNull("custom")
    val status = versions?.optString("state")
    val idle = !action.busy && status !in listOf("checking", "installing")
    SSection("服务端 Claude Code") {
        Column(Modifier.padding(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (versions == null) {
                if (action.busy) SHint("正在读取版本…")
                else SAction("读取版本", secondary = true) { action.run { repo.command("claude.versions.get") } }
            } else {
                SNativeText("内置版本 · ${versions.stringOrNull("bundled") ?: "未知"}")
                custom?.let { SNativeText("自定义版本 · $it") }
                versions.stringOrNull("latest")?.let { SNativeText("最新版本 · $it") }
                if (versions.optBoolean("available")) {
                    SHint("只影响新启动的会话进程，正在运行的聊天和终端保持原版本。")
                    val uses = versions.optJSONObject("uses")
                    if (custom != null) listOf("chat" to "聊天", "terminal" to "终端").forEach { (surface, title) ->
                        val isCustom = uses?.optString(surface) == "custom"
                        SAction("$title · 改用" + if (isCustom) "内置版" else "自定义版", enabled = idle, secondary = true) {
                            action.run {
                                repo.command("claude.versions.use", json("uses" to json(surface to if (isCustom) "bundled" else "custom")))
                            }
                        }
                    }
                    SAction(if (status == "checking") "正在检查…" else "检查最新版本", enabled = idle, secondary = true) {
                        action.run { repo.command("claude.versions.get", json("check" to true)) }
                    }
                    if (status == "installing") SHint("正在安装 ${versions.stringOrNull("target").orEmpty()}…")
                    if (confirm == null) {
                        SField("指定版本", requested, { requested = it }, "例如 2.1.0，留空安装最新版", enabled = idle, maxLength = 32)
                        SAction("安装自定义版本", enabled = idle) { confirm = requested.trim().ifEmpty { "latest" } }
                        if (custom != null) SAction("移除自定义版本", enabled = idle, secondary = true) { confirm = "" }
                    } else {
                        val remove = confirm == ""
                        SHint(if (remove) "从服务端移除自定义版本并恢复内置版本？"
                            else "在服务端安装 ${if (confirm == "latest") "最新版" else confirm} 并替换现有自定义版本？")
                        SAction(if (remove) "确认移除" else "确认安装", enabled = idle, busy = action.busy) {
                            val version = requireNotNull(confirm)
                            action.run {
                                if (remove) repo.command("claude.versions.remove")
                                else {
                                    require(version == "latest" || version.matches(Regex("""\d+\.\d+\.\d+"""))) { "请输入如 2.1.0 的版本号。" }
                                    repo.command("claude.versions.install", json("version" to version))
                                    requested = ""
                                }
                                confirm = null
                            }
                        }
                        SAction("取消", enabled = idle, secondary = true) { confirm = null; action.error = "" }
                    }
                } else SHint("当前服务安装方式不支持自定义版本。")
                SHint(versions.words("detail"), status == "failed")
            }
            SHint(action.error, true)
        }
    }
}

@Composable
internal fun CredentialSection(state: WorkbenchState, repo: WorkbenchRepository) {
    val account = state.account ?: return
    val hint = account.optJSONObject("apiKey")?.stringOrNull("hint")?.takeLast(4)
    val action = rememberAction()
    var edit by remember(hint, state.usesApiKey) { mutableStateOf(false) }
    var remove by remember(hint, state.usesApiKey) { mutableStateOf(false) }
    // Never save this input to instance state, preferences, autofill, or the workbench model.
    var secret by remember(edit, state.endpoint, state.status) { mutableStateOf("") }
    SSection("Claude 凭据") {
        Column(Modifier.padding(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            SNativeText(if (state.usesApiKey) "当前使用 API Key · 按量计费" else "当前使用订阅", weight = FontWeight.Medium)
            if (hint != null) SHint("已保存的 API Key · ••••$hint")
            SHint("此工作台的新聊天进程和终端使用所选凭据，正在运行的进程保持原设置。")
            if (edit) {
                SField("Anthropic API Key", secret, { secret = it }, "sk-ant-api…", secure = true,
                    allowAutofill = false, enabled = !action.busy)
                SHint("保存后立即切换到 API Key。密钥只提交给当前工作台并由服务端保存。")
                SAction("保存并使用 API Key", busy = action.busy, enabled = secret.isNotBlank()) {
                    action.run {
                        val payload = apiKeyFields(secret)
                        secret = ""
                        try {
                            repo.command("account.apiKey", payload)
                            edit = false
                        } finally { payload.remove("key") }
                    }
                }
                SAction("取消", secondary = true, enabled = !action.busy) { secret = ""; edit = false; action.error = "" }
            } else if (remove) {
                SHint(if (account.optBoolean("loggedIn")) "从工作台删除密钥后将使用订阅。" else "订阅未登录，删除密钥后需先在工作台登录才能继续使用 Claude。")
                SAction("确认删除 API Key", busy = action.busy) {
                    action.run { repo.command("account.apiKey.remove"); remove = false }
                }
                SAction("取消", secondary = true, enabled = !action.busy) { remove = false; action.error = "" }
            } else {
                if (hint != null) {
                    val use = if (state.usesApiKey) "subscription" else "api-key"
                    if (state.usesApiKey && !account.optBoolean("loggedIn")) SHint("订阅尚未登录，切换后需要在工作台登录。")
                    SAction(if (state.usesApiKey) "切换到订阅" else "切换到 API Key（按量计费）",
                        busy = action.busy) {
                        action.run { repo.command("account.use", json("use" to use)) }
                    }
                }
                SAction(if (hint == null) "添加 API Key" else "更换 API Key", secondary = true, enabled = !action.busy) {
                    edit = true; action.error = ""
                }
                if (hint != null) SAction("删除 API Key", secondary = true, enabled = !action.busy) { remove = true; action.error = "" }
            }
            SHint(action.error, true)
        }
    }
}
