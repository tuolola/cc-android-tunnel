// Copyright 2026 CC Android Tunnel contributors. Apache-2.0.
package dev.ccdesk.nativeapp.ui

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.ccdesk.nativeapp.core.*

@Composable
internal fun DeviceNames(state: WorkbenchState, repo: WorkbenchRepository) {
    val computers = remoteComputers(state)
    var editing by remember(state.connectionId) { mutableStateOf<Device?>(null) }
    SSection("设备名称") {
        if (computers.isEmpty()) SRow("还没有可命名的电脑", "电脑连接工作台后会显示在这里。", last = true)
        computers.forEachIndexed { index, computer ->
            val device = computer.device
            val context = listOfNotNull(device.hostname, device.host, device.id.take(8).takeIf { computer.duplicateName })
            SRow(computer.name, context.joinToString(" · ").ifEmpty { null }, "monitor",
                last = index == computers.lastIndex, accessibilityLabel = "重命名${computer.name}") { editing = device }
        }
    }
    SHint("名称会同步给使用这个工作台的其他设备。修改名称不会改变电脑的主机名或 Claude 连接它的地址。")
    DeviceNameSheet(repo, editing) { editing = null }
}

@Composable
internal fun DeviceNameSheet(repo: WorkbenchRepository, device: Device?, close: () -> Unit) {
    val action = rememberAction()
    var input by remember(device) { mutableStateOf(if (device?.hostname == null) "" else device.name) }
    LaunchedEffect(device) { action.error = "" }
    val dismiss = { if (!action.busy) close() }
    DeskSheetOverlay(device != null, dismiss, dismissible = !action.busy, scrimLabel = "关闭设备名称") { motion ->
        SheetHeader("重命名电脑", motion, closeEnabled = !action.busy)
        if (device == null) return@DeskSheetOverlay
        fun save(name: String) {
            action.run {
                repo.renameDevice(device, name)
                close()
            }
        }
        NativeScrollContent(Modifier.fillMaxWidth(), PaddingValues(16.dp), 12.dp) {
            DeskText("主机名 · ${device.hostname ?: device.name}", size = 14)
            device.host?.let { DeskText("会话连接地址 · $it", size = 14) }
            SField("电脑名称", input, { input = it }, "留空恢复主机名", enabled = !action.busy, maxLength = 40)
            SHint("最多 40 个字符，名称在所有客户端同步。")
            SHint(action.error, true)
            SAction("保存名称", busy = action.busy, enabled = input.trim() != device.name &&
                (device.hostname != null || input.isNotBlank())) { save(input) }
            if (device.hostname != null) SAction("恢复主机名", secondary = true, enabled = !action.busy) { save("") }
        }
    }
}
