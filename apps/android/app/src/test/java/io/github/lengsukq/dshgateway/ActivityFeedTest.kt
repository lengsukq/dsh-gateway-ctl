package io.github.lengsukq.dshgateway

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ActivityFeedTest {
    private val sample = """
        {
          "ok": true,
          "freshness": { "state": "stale", "observedAt": "2026-12-27T12:00:00Z" },
          "readEventIds": ["n1"],
          "events": [
            {"seq":2,"eventId":"n2","kind":"session_finished","sessionId":"s2","sessionTitle":"已完成","summary":"已完成"},
            {"seq":1,"eventId":"n1","kind":"needs_input","sessionId":"s1","sessionTitle":"待审批","summary":"等待审批"}
          ],
          "tasks": [
            {"sessionId":"s2","title":"已完成","state":"completed","updatedAt":"2026-12-27T11:00:00Z"},
            {"sessionId":"s1","title":"待审批","state":"needs_input","pendingKinds":["approval"],"updatedAt":"2026-12-27T12:00:00Z","turn":2,"step":3,"tool":"bash"},
            {"sessionId":"s3","title":"运行中","state":"running","updatedAt":"2026-12-27T11:30:00Z"}
          ]
        }
    """.trimIndent()

    @Test fun parsesFreshnessCountsAndUnreadPerCredential() {
        val snapshot = ActivitySnapshot.fromJson(sample)
        assertEquals(1, snapshot.waitingCount)
        assertEquals(1, snapshot.runningCount)
        assertEquals(1, snapshot.endedCount)
        assertEquals(1, snapshot.unreadCount)
        assertEquals(SnapshotFreshness.STALE, snapshot.freshness)
        assertEquals("2026-12-27T12:00:00Z", snapshot.observedAt)
    }

    @Test fun cacheKeepsDeviceSpecificTasksReadMarkersAndFreshness() {
        val first = ActivitySnapshot.fromJson(sample)
        val second = first.copy(
            tasks = first.tasks.take(1), readEventIds = setOf("n1", "n2"),
            freshness = SnapshotFreshness.LIVE, observedAt = "2026-12-27T12:05:00Z",
        )
        val cache = mapOf(
            GatewayPrefs.workbenchCacheKey("a") to first.toCacheJson(),
            GatewayPrefs.workbenchCacheKey("b") to second.toCacheJson(),
        )
        fun restore(id: String) = ActivitySnapshot.fromJson(cache.getValue(GatewayPrefs.workbenchCacheKey(id)))
        assertEquals(first, restore("a"))
        assertEquals(second, restore("b"))
        assertEquals(1, restore("a").unreadCount)
        assertEquals(0, restore("b").unreadCount)
    }

    @Test fun waitsSortBeforeRunningAndCompleted() {
        val snapshot = ActivitySnapshot.fromJson(sample)
        assertEquals(listOf("s1", "s3", "s2"), snapshot.tasksFor(TaskFilter.ALL).map { it.sessionId })
        assertEquals(listOf("s1"), snapshot.tasksFor(TaskFilter.WAITING).map { it.sessionId })
        assertEquals(listOf("s2"), snapshot.tasksFor(TaskFilter.ENDED).map { it.sessionId })
        assertEquals("等待审批", snapshot.tasksFor(TaskFilter.WAITING).single().statusLabel())
        assertEquals("project · 第 2 轮 · 第 3 步 · 工具 bash",
            snapshot.tasksFor(TaskFilter.WAITING).single().copy(workspace = "project").progressLabel())
    }

    @Test fun oldGatewayWithoutFreshnessIsNotPresentedAsLive() {
        val snapshot = ActivitySnapshot.fromJson("""{"tasks":[],"events":[],"tasksStale":true,"latestSeq":0}""")
        assertEquals(SnapshotFreshness.STALE, snapshot.freshness)
        assertFalse(snapshot.unreadCount > 0)
        val unknown = ActivitySnapshot.fromJson("""{"tasks":[],"events":[]}""")
        assertEquals(SnapshotFreshness.UNAVAILABLE, unknown.freshness)
        assertTrue(unknown.readEventIds.isEmpty())
    }

    @Test fun searchRespectsStatusAndOrdering() {
        val feed = ActivitySnapshot.fromJson(sample)
        assertEquals(listOf("s1"), feed.searchTasks(TaskFilter.ALL, " BASH ", false).map { it.sessionId })
        assertTrue(feed.searchTasks(TaskFilter.ENDED, "审批", true).isEmpty())
        val reversed = feed.copy(tasks = feed.tasks.map { if (it.sessionId == "s2") it.copy(updatedAt = "2026-12-28T00:00:00Z") else it })
        assertEquals("s2", reversed.searchTasks(TaskFilter.ALL, "", true).first().sessionId)
        assertEquals("s1", reversed.searchTasks(TaskFilter.ALL, "", false).first().sessionId)
    }
}
