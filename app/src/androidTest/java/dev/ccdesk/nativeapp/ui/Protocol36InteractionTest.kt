// Copyright 2026 CC Android Tunnel contributors. Apache-2.0.
package dev.ccdesk.nativeapp.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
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
class Protocol36InteractionTest {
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
}
