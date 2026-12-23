package dev.ccdesk.nativeapp.ui

import dev.ccdesk.nativeapp.core.*
import org.junit.Assert.*
import org.junit.Test

class TranscriptTest {
    private fun event(sequence:Long,type:String,vararg fields:Pair<String,Any?>,run:String="r")=DeskEvent("s",run,sequence,"",json("type" to type,*fields))
    @Test fun servicePhrasesAndTimedApprovalsFollowRecordedEvents() {
        val projection = TranscriptProjection()
        val reason = json("key" to "service:bg.notFound", "params" to json("name" to "watch"))
        val initial = listOf(event(1,"native.notice","text" to reason),
            event(2,"approval.requested","toolId" to "tool","approvalId" to "approval","deadline" to "2026-12-07T00:00:00Z"))
        projection.update(initial, emptyList(), "r")
        assertEquals("没有名为“watch”的后台服务。", projection.rows.first().content)
        assertTrue(projection.rows.last().tool!!.deadline.isNotBlank())
        val held = initial + event(3,"approval.held","approvalId" to "approval")
        projection.update(held, emptyList(), "r")
        assertEquals("", projection.rows.last().tool!!.deadline)
        projection.update(held + event(4,"approval.resolved","approvalId" to "approval","allowed" to false,"expired" to true), emptyList(), "r")
        assertTrue(projection.rows.last().tool!!.expired)
    }

    @Test fun aggregateReplacementRetainsRowIdentityAndDoesNotDuplicateText(){
        val p=TranscriptProjection();val events=listOf(event(1,"message.user","messageId" to "m","text" to "hello"))
        val a=event(-1,"text.delta","messageId" to "reply","text" to "A");p.update(events,listOf(a),"r")
        val first=p.rows[0];val reply=p.rows[1]
        val b=event(-1,"text.delta","messageId" to "reply","text" to "AB");p.update(events,listOf(b),"r")
        assertSame(first,p.rows[0]);assertSame(reply,p.rows[1]);assertEquals("AB",reply.content)
        p.update(events+event(2,"text.delta","messageId" to "reply","text" to "AB"),emptyList(),"r")
        assertEquals(listOf("hello","AB"),p.rows.map{it.content})
    }
    @Test fun replacementInActiveRunKeepsOlderRunRows(){
        val old=listOf(event(1,"message.user","messageId" to "old","text" to "old",run="old"),event(2,"run.status","status" to "completed",run="old"))
        val current=old+event(3,"tool.requested","toolId" to "t","name" to "Read","input" to "{}")
        val p=TranscriptProjection();p.update(current,listOf(event(-1,"tool.output","toolId" to "t","text" to "one")),"r");val first=p.rows.first()
        p.update(current,listOf(event(-1,"tool.output","toolId" to "t","text" to "one two")),"r")
        assertSame(first,p.rows.first());assertEquals("one two",p.rows.last().tool?.output)
    }
    @Test fun approvalToolAndBackgroundFramesAreResolved(){
        val p=TranscriptProjection();p.update(listOf(event(1,"tool.requested","toolId" to "t","name" to "Bash","input" to "{}"),event(2,"approval.requested","toolId" to "t","approvalId" to "a"),event(3,"approval.resolved","approvalId" to "a","allowed" to false),event(4,"tool.result","toolId" to "t","status" to "denied","output" to "no","exitCode" to 1)),emptyList(),"r")
        assertEquals(1,p.rows.size);val tool=p.rows.single().tool!!;assertEquals(false,tool.allowed);assertEquals("a",tool.approvalId);assertEquals(1,tool.exitCode);assertEquals("denied",tool.status)
    }
    @Test fun planAndSafetyApprovalsPreserveTheProtocolDetails() {
        val projection = TranscriptProjection()
        val events = listOf(
            event(1, "tool.requested", "toolId" to "plan", "name" to "ExitPlanMode"),
            event(2, "approval.requested", "toolId" to "plan", "approvalId" to "a"),
            event(3, "approval.resolved", "approvalId" to "a", "allowed" to true, "mode" to "acceptEdits", "edited" to true),
            event(4, "native.mode", "permissionMode" to "acceptEdits"),
            event(5, "tool.requested", "toolId" to "tool", "name" to "Bash"),
            event(6, "approval.requested", "toolId" to "tool", "approvalId" to "b", "reason" to "需要确认执行目标", "safetyCheck" to true),
        )
        projection.update(events, emptyList(), "r")
        val plan = projection.rows.first().tool!!
        assertEquals(true, plan.allowed)
        assertEquals("acceptEdits", plan.planMode)
        assertTrue(plan.planEdited)
        assertEquals("审批模式已切换为自动接受编辑", projection.rows[1].content)
        val tool = projection.rows.last().tool!!
        assertEquals("需要确认执行目标", tool.approvalReason)
        assertTrue(tool.safetyCheck)
        assertNull(tool.allowed)
    }
    @Test fun prependHistoryMaintainsChronologicalTextBlocks(){
        val later=event(20,"text.delta","messageId" to "x","text" to " world");val earlier=event(10,"text.delta","messageId" to "x","text" to "Hello")
        val p=TranscriptProjection();p.update(listOf(later),emptyList(),null);p.update(listOf(earlier,later),emptyList(),null)
        assertEquals("Hello world",p.rows.single().content)
    }
    @Test fun duplicateTransientSequenceDoesNotMixToolStreams(){
        val events=listOf(event(1,"tool.requested","toolId" to "a","name" to "A"),event(2,"tool.requested","toolId" to "b","name" to "B"))
        val a=event(-2,"tool.output","toolId" to "a","text" to "first");val b=event(-2,"tool.output","toolId" to "b","text" to "second")
        val p=TranscriptProjection();p.update(events,listOf(a,b),"r");p.update(events,listOf(event(-2,"tool.output","toolId" to "a","text" to "first!"),b),"r")
        assertEquals(listOf("first!","second"),p.rows.map{it.tool?.output})
    }
    @Test fun snapshotCorrectingAnEarlierEventIsNotIgnored(){
        val tail=event(2,"run.status","status" to "completed")
        val p=TranscriptProjection();p.update(listOf(event(1,"message.user","messageId" to "m","text" to "old"),tail),emptyList(),null)
        p.update(listOf(event(1,"message.user","messageId" to "m","text" to "corrected"),tail),emptyList(),null)
        assertEquals("corrected",p.rows.first().content)
    }
    @Test fun malformedQuestionsCannotProduceAnApprovalAnswer(){
        assertTrue(questionsFrom("not JSON").isEmpty());assertTrue(questionsFrom("{\"questions\":[null,{}, {\"question\":\"\"}]}").isEmpty())
        val q=questionsFrom("{\"questions\":[{\"question\":\"Choose\",\"multiSelect\":true,\"options\":[{\"label\":\"A\"},{\"description\":\"bad\"}]}]}").single()
        assertTrue(q.multi);assertEquals(listOf("A"),q.options.map{it.first})
    }
    @Test fun malformedToolImagesKeepTheOriginalTextVisible(){
        assertNull(parseToolOutput("[{\"type\":\"image\",\"source\":{\"type\":\"base64\",\"media_type\":\"image/png\",\"data\":123}}]"))
        assertNull(parseToolOutput("[{\"type\":\"image\",\"source\":{\"type\":\"base64\",\"media_type\":\"image/svg+xml\",\"data\":\"abc\"}}]"))
        assertEquals("text",parseToolOutput("[{\"type\":\"text\",\"text\":\"result\"}]")!!.single().getString("type"))
    }

    @Test fun sdkReceiptsMoveOnlyAtConsumptionAndInterleavedTextKeepsOneRow() {
        val run = ActiveRun("r", "running")
        val messages = listOf(
            event(1,"message.user","messageId" to "start","text" to "start"),
            event(2,"message.delivery","messageId" to "start","status" to "submitted"),
            event(3,"text.delta","messageId" to "a","text" to "A"),
            event(4,"message.user","messageId" to "b","text" to "B"),
            event(5,"message.delivery","messageId" to "b","status" to "queued"),
            event(6,"text.delta","messageId" to "a","text" to "a"),
            event(7,"message.user","messageId" to "c","text" to "C"),
            event(8,"message.delivery","messageId" to "c","status" to "submitted"),
            event(9,"text.delta","messageId" to "d","text" to "D"),
        )
        assertEquals(listOf("B", "C"), pendingMessages(messages, run).map { it.text })
        assertTrue(pendingMessages(messages, null).isEmpty())
        assertTrue(pendingMessages(messages, run.copy(surface = "terminal")).isEmpty())
        assertTrue(pendingMessages(messages, run.copy(id = "another")).isEmpty())
        val p = TranscriptProjection()
        p.update(messages, emptyList(), run.id)
        assertEquals(listOf("start", "Aa", "B", "C", "D"), p.rows.map { it.content })
        val received = messages + event(10, "message.delivery", "messageId" to "c", "status" to "received") +
            event(11, "turn.stopped", "reason" to "停止本轮") +
            event(12, "message.delivery", "messageId" to "b", "status" to "received", "here" to true)
        p.update(received, emptyList(), run.id)
        assertEquals(listOf("start", "Aa", "C", "D", "停止本轮", "B"), p.rows.map { it.content })
        assertEquals("received", p.rows.last().delivery)
        assertTrue(pendingMessages(received, run).isEmpty())
    }

    @Test fun withdrawnMessageStaysOutOfTranscriptAfterReplayAndUnconfirmedInputIsNeverOfferedAgain() {
        val events = listOf(
            event(1,"message.user","messageId" to "a","continued" to true),
            event(2,"message.user","messageId" to "b","text" to "back"),
            event(3,"message.delivery","messageId" to "b","status" to "withdrawn"),
            event(4,"message.user","messageId" to "c","text" to "unknown"),
            event(5,"message.delivery","messageId" to "c","status" to "unconfirmed"),
            event(6,"message.user","messageId" to "d","continued" to true),
            event(7,"message.delivery","messageId" to "d","status" to "queued"),
        )
        val projection = TranscriptProjection()
        projection.update(events.drop(2), emptyList(), "r")
        projection.update(events, emptyList(), "r")
        assertEquals(listOf("a","c","d"), projection.rows.map { it.messageId })
        assertEquals("unconfirmed", projection.rows[1].delivery)
        assertTrue(pendingMessages(events, ActiveRun("r","running")).isEmpty())
        projection.update(emptyList(), emptyList(), null)
        assertTrue(projection.rows.isEmpty())
    }

    @Test fun onlyWholePendingMessagesThatFitCanReturnToTheComposer() {
        val first = PendingMessage("a", "A")
        val second = PendingMessage("b", "B".repeat(MESSAGE_LIMIT - 3))
        val pending = listOf(first, second)
        assertEquals(pending, fittingMessages(pending, ""))
        assertEquals(listOf(first), fittingMessages(pending, "草稿"))
        assertTrue(fittingMessages(pending, "X".repeat(MESSAGE_LIMIT)).isEmpty())
        assertEquals("A\n草稿", restoredInput(listOf(first), "草稿"))
    }

    @Test fun cachedChildPagesKeepTheThreeMostRecentEntriesAndRequireTheSameTool() {
        val cache = AgentPageCache()
        val active = Subagent("agent", "running", "tool")
        val page = SubagentPage("s", "agent", listOf(event(1,"text.delta","messageId" to "m","text" to "hi")), false)
        val saved = SavedAgentPage(active, page, 2, 10, 0)
        cache.put(saved)
        assertSame(saved, cache.get(active.copy(status = "completed")))
        assertNull(cache.get(active.copy(toolUseId = "different")))
        repeat(3) { i ->
            val child = active.copy(agentId = "child$i")
            cache.put(saved.copy(agent = child, page = page.copy(agentId = child.agentId)))
        }
        assertNull(cache.get(active))
        cache.put(saved.copy(page = page.copy(events = List(2001) { page.events.single() })))
        assertNull(cache.get(active))
    }
}
