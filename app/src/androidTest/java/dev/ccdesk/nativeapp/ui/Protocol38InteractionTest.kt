// Copyright 2026 CC Android Tunnel contributors. Apache-2.0.
package dev.ccdesk.nativeapp.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.ccdesk.nativeapp.core.*
import kotlinx.coroutines.flow.first
import org.json.JSONArray
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class Protocol38InteractionTest {
    @get:Rule val compose = createComposeRule()
    private val transport = FixtureTransport()
    private val repo = WorkbenchRepository(transport)
    @After fun dispose() { compose.runOnIdle { repo.dispose() } }

    @Test fun enqueueAndWithdrawPreserveTheCurrentDraft() {
        val session = "session-1"
        transport.sessions[0] = transport.session(session, "Queue", activeRun = json("id" to "run", "status" to "running"))
        compose.setContent {
            LaunchedEffect(Unit) {
                repo.start()
                repo.state.first { it.status == "online" }
                repo.selectSession(session)
            }
            WorkbenchApp(repo)
        }
        compose.waitUntil(5_000) { repo.state.value.queue != null && repo.state.value.histories[session]?.loading == false }
        val editor = compose.onNodeWithContentDescription("给 Claude 发消息…")
        editor.performTextReplacement("排在后面")
        compose.onNodeWithText("排队发送").assertIsEnabled().performClick()
        compose.waitUntil(5_000) { transport.sentOf("queue.add").size == 1 }
        val request = transport.sentOf("queue.add").single()
        assertEquals("排在后面", request.getString("text"))
        assertTrue(transport.sentOf("message.send").isEmpty())
        editor.assertTextEquals("")
        val item = json("id" to request.getString("itemId"), "text" to "排在后面")
        transport.frame(json("type" to "session.queue", "sessionId" to session,
            "queue" to json("paused" to false, "items" to JSONArray().put(item))))
        editor.performTextReplacement("新草稿")
        compose.onNodeWithText("排队中 · 1").performClick()
        compose.onNodeWithText("撤回到草稿").performClick()
        compose.waitUntil(5_000) { transport.sentOf("queue.remove").isNotEmpty() }
        assertEquals(item.getString("id"), transport.sentOf("queue.remove").single().getString("itemId"))
        editor.assertTextEquals("新草稿\n\n排在后面")
    }

    @Test fun chooseSearchScopeAndPatternOptions() {
        val state = FindState()
        compose.setContent { DeskTheme { ConversationFindBar(state, false) {} } }
        compose.onNodeWithContentDescription("查找选项").assertIsDisplayed().performClick()
        compose.onNodeWithText("正则").performClick()
        compose.onNodeWithText("全字").performClick()
        compose.onNodeWithText("思考").performClick()
        compose.runOnIdle {
            assertTrue(state.options.regex)
            assertTrue(state.options.wholeWord)
            assertTrue(SearchKind.THINKING in state.options.scope)
        }
    }

    @Test fun findLooksInEarlierPagesAndKeepsEachOccurrenceReachable() {
        val rows = mutableStateListOf(ChatRow("last", "run", "reply", "recent"))
        var reads = 0
        lateinit var find: FindState
        compose.setContent {
            val list = rememberLazyListState()
            var hasEarlier by remember { mutableStateOf(true) }
            val history = History(listOf(DeskEvent("s", "run", 5, "time", json("type" to "text.delta"))),
                hasEarlier = hasEarlier, loaded = true)
            find = rememberFindState("s", true, rows, list, history, true, {}) {
                reads++
                hasEarlier = false
                rows.add(0, ChatRow("first", "run", "reply", "hello **needle** and needle"))
            }
            DeskTheme {
                Column(Modifier.fillMaxSize()) {
                    ConversationFindBar(find, false) {}
                    LazyColumn(Modifier.weight(1f), state = list) {
                        if (hasEarlier) item { DeskText("older") }
                        items(rows.size) { DeskText(rows[it].content) }
                    }
                }
            }
        }
        compose.onNodeWithContentDescription("查找对话内容").performTextInput("needle")
        compose.waitUntil(5_000) { find.result.hits.size == 2 }
        compose.runOnIdle {
            assertEquals(1, reads)
            assertEquals("first", find.current?.id)
            assertEquals(6, find.current?.start)
        }
        compose.onNodeWithContentDescription("下一个结果").performClick()
        compose.runOnIdle { assertEquals(17, find.current?.start) }
    }

    @Test fun longPressSendQueuesOnlyOnce() {
        var sent = 0
        var queued = 0
        compose.setContent {
            DeskTheme { SendButton(SendMode.Send, true, false, onQueue = { queued++ }) { sent++ } }
        }
        compose.onNodeWithContentDescription("发送").performTouchInput { longClick() }
        compose.runOnIdle {
            assertEquals(1, queued)
            assertEquals(0, sent)
        }
    }

    @Test fun memoryChangeNeedsConfirmationAndAddressesTheOtherComputer() {
        val source = json("device" to json("id" to "a", "name" to "A"), "root" to "a", "path" to "/demo", "name" to "原项目")
        val target = json("device" to json("id" to "b", "name" to "B"), "root" to "b", "path" to "/demo", "name" to "目标项目")
        compose.setContent {
            LaunchedEffect(Unit) {
                repo.start()
                repo.state.first { it.status == "online" }
                transport.frame(json("type" to "projects", "projects" to JSONArray().put(source).put(target)))
            }
            val state by repo.state.collectAsState()
            DeskTheme { OverlayHost { MemorySheet(repo, state, project = state.projects.firstOrNull()) {} } }
        }
        compose.waitUntil(5_000) { repo.state.value.projects.size == 2 }
        compose.onNodeWithText("目标项目").performClick()
        assertTrue(transport.sentOf("project.memory.link").isEmpty())
        compose.onNodeWithText("确认更改").performClick()
        compose.waitUntil(5_000) { transport.sentOf("project.memory.link").isNotEmpty() }
        val request = transport.sentOf("project.memory.link").single()
        assertEquals("a", request.getString("deviceId"))
        assertEquals("b", request.getJSONObject("to").getString("deviceId"))
    }

    @Test fun keyRemovalRequiresASecondClick() {
        compose.setContent {
            LaunchedEffect(Unit) {
                repo.start()
                repo.state.first { it.status == "online" }
                transport.frame(json("type" to "account.state", "loggedIn" to true, "use" to "api-key", "apiKey" to json("hint" to "1234")))
            }
            val state by repo.state.collectAsState()
            DeskTheme { Column { CredentialSection(state, repo) } }
        }
        compose.waitUntil(5_000) { repo.state.value.usesApiKey }
        compose.onNodeWithText("删除 API Key").performClick()
        assertTrue(transport.sentOf("account.apiKey.remove").isEmpty())
        compose.onNodeWithText("确认删除 API Key").performClick()
        compose.waitUntil(5_000) { transport.sentOf("account.apiKey.remove").size == 1 }
    }

    private fun startNativeConversation() {
        transport.adapter = "claude-code"
        compose.setContent {
            LaunchedEffect(Unit) {
                repo.start()
                repo.state.first { it.status == "online" }
                repo.selectSession("session-1")
            }
            WorkbenchApp(repo)
        }
        compose.waitUntil(5_000) { repo.state.value.queue != null && repo.state.value.histories["session-1"]?.loading == false }
    }

    @Test fun pendingInputsAreSeparateFromTheQueueAndRestoreInOrderBeforeTheDraft() {
        transport.sessions[0] = transport.session("session-1", "补充指示", activeRun = json("id" to "run", "status" to "running"))
        fun input(id: String, text: String) = json("type" to "message.user", "messageId" to id, "text" to text)
        fun delivery(id: String) = json("type" to "message.delivery", "messageId" to id, "status" to "queued")
        transport.events.put(transport.event(1, input("start", "主问题")))
            .put(transport.event(2, json("type" to "tool.requested", "toolId" to "cmd", "name" to "Bash")))
            .put(transport.event(3, json("type" to "tool.task", "toolId" to "cmd", "taskId" to "task")))
            .put(transport.event(4, input("one", "第一条"))).put(transport.event(5, delivery("one")))
            .put(transport.event(6, input("two", "第二条"))).put(transport.event(7, delivery("two")))
        startNativeConversation()
        compose.onNodeWithText("SDK").assertIsDisplayed()
        compose.onAllNodesWithText("第一条").assertCountEquals(1)
        compose.onNodeWithText("立即生效").performClick()
        compose.waitUntil(5_000) { transport.sentOf("run.task.background").isNotEmpty() }
        val request = transport.sentOf("run.task.background").single()
        assertEquals("cmd", request.getString("toolId"))
        assertEquals("run", request.getString("runId"))
        compose.waitForIdle()
        val editor = compose.onNodeWithContentDescription("给 Claude 发消息…")
        editor.performTextReplacement("原有草稿")
        compose.onNodeWithText("撤回修改").performScrollTo().assertIsEnabled().performClick()
        // Each withdrawal waits for the main-thread acknowledgement of the previous one.
        compose.waitForIdle()
        compose.waitUntil(5_000) { transport.sentOf("message.withdraw").size == 2 }
        assertEquals(listOf("one", "two"), transport.sentOf("message.withdraw").map { it.getString("messageId") })
        editor.assertTextEquals("第一条\n第二条\n原有草稿")
        compose.onNodeWithText("撤回修改").assertDoesNotExist()
        assertTrue(transport.sentOf("queue.remove").isEmpty())
        assertTrue(transport.sentOf("message.send").isEmpty())
    }

    @Test fun readOnlyAgentLoadsEarlierHistoryAndReturnsToTheParentForApproval() {
        val parent = transport.session("session-1", "父会话", activeRun = json("id" to "run", "status" to "running"))
            .put("subagentCount", 1).put("subagentRevision", 1)
        transport.sessions[0] = parent
        transport.agents.put(json("agentId" to "task_a", "toolUseId" to "call-a",
            "status" to "completed", "description" to "读取本地记录"))
        transport.events.put(transport.event(1, json("type" to "tool.requested", "toolId" to "call-a", "name" to "Agent")))
        transport.earlierAgentEvents.put(transport.event(1, json("type" to "message.user", "messageId" to "u", "text" to "早期任务")))
        transport.agentEvents.put(transport.event(2, json("type" to "text.delta", "messageId" to "a", "text" to "子任务回答")))
        startNativeConversation()
        compose.waitUntil(5_000) { repo.state.value.subagents.size == 1 }
        compose.onNodeWithText("子代理 1").performClick()
        compose.onNodeWithText("读取本地记录").performClick()
        compose.waitUntil(5_000) { transport.sentOf("subagent.history").isNotEmpty() }
        compose.onNodeWithContentDescription("返回子代理列表").assertIsDisplayed()
        compose.onNodeWithContentDescription("查找子代理记录").performClick()
        val search = compose.onNodeWithContentDescription("查找对话内容")
        search.performTextInput("子任务回答")
        compose.waitUntil(5_000) { compose.onAllNodesWithText("1/1").fetchSemanticsNodes().isNotEmpty() }
        assertEquals(1, transport.sentOf("subagent.history").size)
        search.performTextReplacement("早期任务")
        compose.waitUntil(5_000) {
            val hit = compose.onAllNodesWithText("1/1").fetchSemanticsNodes().isNotEmpty()
            hit && transport.sentOf("subagent.history").any { it.optLong("beforeSequence") == 2L }
        }
        transport.update(parent.put("activeRun", json("id" to "run", "status" to "awaiting_approval")))
        compose.onNodeWithText("主会话等待确认，返回处理").performClick()
        compose.onNodeWithContentDescription("返回子代理列表").assertDoesNotExist()
        assertEquals(1, transport.sentOf("session.subscribe").size)
        assertTrue(transport.sentOf("approval.reply").isEmpty())
        assertTrue(transport.sentOf("message.send").isEmpty())
        assertEquals("session-1", repo.state.value.selectedId)
        assertEquals(1, repo.state.value.histories.getValue("session-1").events.size)
    }

    @Test fun renameSendsOnlyTheAliasAndKeepsTheOriginalAddressVisible() {
        compose.setContent {
            LaunchedEffect(Unit) {
                repo.start()
                repo.state.first { it.status == "online" }
                transport.frame(json("type" to "devices", "devices" to JSONArray().put(
                    json("id" to "pc", "name" to "书房", "hostname" to "desk", "host" to "stable-host", "ready" to true))))
            }
            val state by repo.state.collectAsState()
            DeskTheme { OverlayHost { DeviceNames(state, repo) } }
        }
        compose.waitUntil(5_000) { repo.state.value.devices.any { it.id == "pc" } }
        compose.onNodeWithContentDescription("重命名书房").performClick()
        compose.onNodeWithText("会话连接地址 · stable-host").assertIsDisplayed()
        compose.onNodeWithContentDescription("电脑名称").performTextReplacement("  工作机  ")
        compose.onNodeWithText("保存名称").performClick()
        compose.waitUntil(5_000) { transport.sentOf("device.rename").isNotEmpty() }
        val request = transport.sentOf("device.rename").single()
        assertEquals("pc", request.getString("deviceId"))
        assertEquals("工作机", request.getString("name"))
        assertFalse(request.has("host") || request.has("hostname"))
    }

    @Test fun projectArrowsRespectPinsAndDraggingToAnEdgeScrollsBeyondTheViewport() {
        val projects = List(14) { Project(Device("pc"), "/项目$it", "root$it") }
        var ordered: List<Project> = emptyList()
        compose.setContent {
            DeskTheme {
                Column(Modifier.height(300.dp)) {
                    ProjectOrder(projects, listOf("root0"), projects.first(), true) { ordered = it }
                }
            }
        }
        compose.onNodeWithContentDescription("下移项目0").assertIsNotEnabled()
        compose.onNodeWithContentDescription("上移项目1").assertIsNotEnabled()
        compose.onNodeWithContentDescription("下移项目1").performClick()
        compose.runOnIdle {
            assertEquals(projects[1], ordered[2])
            ordered = emptyList()
        }
        val handle = compose.onNodeWithContentDescription("拖动项目1")
        handle.performTouchInput {
            down(center)
            advanceEventTime(700)
            moveBy(Offset(0f, height * 4f))
        }
        compose.mainClock.advanceTimeBy(1_000)
        compose.onRoot().performTouchInput { up() }
        compose.runOnIdle {
            assertEquals(projects.toSet(), ordered.toSet())
            assertEquals(projects.first(), ordered.first())
            assertTrue("Expected edge scroll, got $ordered", ordered.indexOf(projects[1]) >= 5)
        }
    }

    @Test fun cliTakeoverNeedsConfirmationBoundToTheDisplayedTerminal() {
        fun terminal(id: String) = transport.session("session-1", "终端会话",
            activeRun = json("id" to id, "status" to "running", "surface" to "terminal",
                "holder" to "开发电脑", "activity" to "working"))
        transport.sessions[0] = terminal("term-1")
        startNativeConversation()
        compose.onNodeWithText("CLI").performClick()
        compose.onNodeWithText("开发电脑").assertIsDisplayed()
        compose.onNodeWithText("接着聊").performClick()
        assertTrue(transport.sentOf("terminal.close").isEmpty())
        transport.update(terminal("term-2"))
        compose.waitForIdle()
        compose.runOnIdle { assertEquals("term-2", repo.state.value.sessions.single().activeRun?.id) }
        compose.onNodeWithText("关闭终端").assertIsNotEnabled()
        compose.onNodeWithContentDescription("关闭").performClick()
        compose.onNodeWithText("CLI").performClick()
        compose.onNodeWithText("接着聊").performClick()
        compose.onNodeWithText("关闭终端").assertIsEnabled().performClick()
        compose.waitForIdle()
        val close = transport.sentOf("terminal.close").single()
        assertEquals("term-2", close.getString("terminalId"))
        assertEquals("session-1", close.getString("sessionId"))
        assertTrue(transport.sentOf("run.cancel").isEmpty())
    }

    @Test fun turnStoppedReenablesStopWhenTheSameRunProcessesTheNextInstruction() {
        transport.sessions[0] = transport.session("session-1", "继续处理",
            activeRun = json("id" to "run", "status" to "running"))
        startNativeConversation()
        val stop = compose.onNodeWithContentDescription("停止运行")
        stop.assertIsEnabled().performClick()
        compose.waitForIdle()
        stop.assertIsNotEnabled()
        transport.frame(json("type" to "session.event", "event" to transport.event(1,
            json("type" to "turn.stopped", "reason" to "已停止这一轮"))))
        compose.waitForIdle()
        compose.onNodeWithText("已停止这一轮").assertIsDisplayed()
        stop.assertIsEnabled().performClick()
        compose.waitForIdle()
        assertEquals(listOf("run", "run"), transport.sentOf("run.cancel").map { it.getString("runId") })
    }
}
