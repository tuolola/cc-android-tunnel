// Copyright 2026 CC Android Tunnel contributors. Apache-2.0.
package dev.ccdesk.nativeapp.core

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class Protocol38ModelsTest {
    @Test fun projectsAndSessionOverridesUseDeviceAndNormalizedPath() {
        val memory = json("group" to "group", "overfull" to true, "manual" to true)
        val project = Project.from(json("path" to "C:/Work/Project/", "root" to "root",
            "device" to json("id" to "A"), "memory" to memory, "remote" to "example.test/team/project"))
        val session = Session.from(json("id" to "s",
            "memory" to json("device" to "A", "path" to "c:\\work\\project"),
            "queued" to json("count" to 2, "paused" to true)))
        assertEquals(QueueSummary(2,true), session.queued)
        assertEquals(ProjectMemory("group",manual = true,overfull = true), project.memory)
        assertEquals("example.test/team/project",project.remote)
        assertTrue(session.memory!!.matches(project))
        assertFalse(session.memory.matches(project.copy(device = Device("B"))))
        assertFalse(project.sharesMemoryWith(project.copy(memory = null)))
        assertFalse(project.copy(memory = null).sharesMemoryWith(project.copy(memory = null)))
        assertTrue(project.sharesMemoryWith(project.copy(device = Device("B"), memory = ProjectMemory("group"))))
        assertTrue(project.reference().has("deviceId"))
        assertFalse(project.reference().has("device"))
    }

    @Test fun usagePagingPreservesTimeRangeAndOmitsUnselectedFilters() {
        val all = UsageFilter("from", "to", 480)
        assertEquals(0, all.summaryFields().length())
        assertFalse(all.pageFields(0).has("deviceId"))
        assertFalse(all.pageFields(0).has("model"))
        val selected = all.copy(model = "opus", deviceId = "desk")
        val fields = selected.pageFields(25)
        assertEquals("desk",fields.getString("deviceId"))
        assertEquals("desk",selected.summaryFields().getString("deviceId"))
        assertEquals(1,selected.summaryFields().length())
        assertEquals("opus",fields.getString("model"))
        assertEquals(25,fields.getInt("offset"))
        assertEquals("to",fields.getString("to"))
        assertEquals(480,fields.getInt("offsetMinutes"))
    }

    @Test fun identityAndKeyInputFollowTheOfficialServiceFormats() {
        val identity = ServiceIdentity("  本机  ", "violet", "🌙蓝")
        assertEquals(identity.copy(name = "本机"),ServiceIdentity.from(identity.fields()))
        assertFalse(identity.copy(mark = null).fields().has("mark"))
        listOf(identity.copy(name = "a\tb"), identity.copy(name = "  "), identity.copy(mark = "abc"),
            identity.copy(mark = "A "), identity.copy(color = "gray2")).forEach {
            assertThrows(IllegalArgumentException::class.java) { it.fields() }
        }
        val prefix = "sk-ant-" + "api00-"
        assertEquals(prefix + "example",apiKeyFields(" $prefix" + "example ").getString("key"))
        listOf("", "abc", "sk-ant-admin-01", prefix + "ab cd", prefix + "x".repeat(1024)).forEach {
            val error = assertThrows(IllegalArgumentException::class.java) { apiKeyFields(it) }
            if (it.isNotEmpty()) assertFalse(error.message.orEmpty().contains(it))
        }
    }

    @Test fun subscriptionAndApiKeyAvailabilityAreIndependent() {
        val account = WorkbenchState(account = json("loggedIn" to false, "use" to "api-key",
            "apiKey" to json("hint" to "5678"), "login" to JSONObject.NULL))
        assertTrue(account.accountReady)
        assertTrue(account.usesApiKey)
        val inactive = account.copy(account = json("loggedIn" to false, "apiKey" to json("hint" to "5678")))
        assertFalse(inactive.accountReady)
        assertFalse(inactive.usesApiKey)
        assertTrue(account.copy(account = json("loggedIn" to true)).accountReady)
    }

    @Test fun renamedDevicesKeepTheirHostAddressesAndOfflineSearchKeys() {
        val device = Device.from(json("id" to "d", "name" to "工作机", "hostname" to "DESKTOP-A",
            "host" to "linux.ccdt", "ready" to true))
        val p = Project(device, "/demo", "r")
        val online = WorkbenchState(status = "online", devices = listOf(device), projects = listOf(p))
        for (query in listOf("工作机", "desktop-a", "Linux.CCDT")) {
            assertEquals(device, remoteComputers(online, query).single().device)
        }
        val offline = online.copy(devices = emptyList(), projects = listOf(p.copy(device = device.copy(host = null))))
        assertEquals(RemoteComputerStatus.OFFLINE, remoteComputers(offline, "desktop").single().status)
    }

    @Test fun projectOrderMustStayWithinOneCompleteDeviceAndItsPinGroups() {
        val device = Device("desktop")
        val a = Project(device, "/a", "a")
        val b = Project(device, "/b", "b")
        val other = Project(Device("other"), "/b", "c")
        val state = WorkbenchState(projects = listOf(a, b, other), projectPins = listOf(b.root))
        assertEquals(listOf(b, a), state.orderedProjects("desktop"))
        for (invalid in listOf(listOf(b), listOf(b, b), listOf(a, b), listOf(b, other))) {
            assertTrue(runCatching { state.orderFields("desktop", invalid) }.isFailure)
        }
        assertTrue(runCatching { state.copy(serverDeviceId = "desktop").orderFields("desktop", listOf(b, a)) }.isFailure)
        val fields = state.orderFields("desktop", listOf(b, a))
        assertEquals("desktop", fields.getString("deviceId"))
        assertEquals(listOf("/b", "/a"), fields.getJSONArray("paths").strings())
    }

    @Test fun currentModelAliasesUseTheVersionResolvedByTheWorkbench() {
        val opus = ModelInfo("opus", "Opus", resolvedModel = "claude-opus-5-6")
        val sonnet = ModelInfo("sonnet", "Sonnet", resolvedModel = "claude-sonnet-5-6")
        val rows = listOf(opus, sonnet)
        assertEquals("Opus 5.6", modelName(modelForChoice(rows, "opus")))
        assertEquals("Sonnet 5.6", modelName(modelForChoice(rows, null, sonnet.resolvedModel)))
    }
}
