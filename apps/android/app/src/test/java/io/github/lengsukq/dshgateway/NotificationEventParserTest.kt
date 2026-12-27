package io.github.lengsukq.dshgateway

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationEventParserTest {
    @Test
    fun parsesNeedsInputNotification() {
        val event = NotificationEventParser.parse(
            """
            {"seq":12,"eventId":"evt-1","kind":"needs_input","pendingKinds":["approval","question"],
             "sessionId":"sess-1","sessionTitle":"Build feature","workspace":"project",
             "summary":"等待你批准操作","createdAt":"2026-12-27T09:30:00.000Z",
             "lastReply":"请确认是否执行这条命令。"}
            """.trimIndent(),
        )
        requireNotNull(event)
        assertEquals(12L, event.seq)
        assertEquals("needs_input", event.kind)
        assertEquals(listOf("approval", "question"), event.pendingKinds)
        assertEquals(NotificationService.CHANNEL_NEEDS_ACTION, event.channelId)
        assertEquals("需要你处理 · Build feature", event.notificationTitle)
        assertTrue(event.notificationBody.contains("等待你批准操作"))
        assertTrue(event.detailText.contains("最近回复：请确认是否执行这条命令。"))
        assertEquals("打开并处理", event.actionLabel)
        assertEquals("project", event.workspace)
    }

    @Test
    fun parsesFinishedNotificationAndChoosesTheDoneChannel() {
        val event = NotificationEventParser.parse(
            """
            {"seq":13,"eventId":"evt-2","kind":"session_finished","outcome":"completed",
             "sessionId":"sess-2","sessionTitle":"Review","summary":"会话已完成",
             "lastReply":"已修复 3 个问题，并补充回归测试。",
             "createdAt":"2026-12-27T09:31:00.000Z"}
            """.trimIndent(),
        )
        requireNotNull(event)
        assertEquals("session_finished", event.kind)
        assertEquals("completed", event.outcome)
        assertEquals(NotificationService.CHANNEL_SESSION_DONE, event.channelId)
        assertEquals("会话已完成 · Review", event.notificationTitle)
        assertTrue(event.notificationBody.contains("已修复 3 个问题"))
        assertTrue(event.detailText.contains("最近回复：已修复 3 个问题"))
        assertEquals("查看会话", event.actionLabel)
    }

    @Test
    fun rejectsMissingRequiredFieldsAndUnknownKinds() {
        assertNull(NotificationEventParser.parse("{}"))
        assertNull(
            NotificationEventParser.parse(
                """{"seq":1,"eventId":"e","kind":"exec","sessionId":"s"}""",
            ),
        )
        assertNull(
            NotificationEventParser.parse(
                """{"seq":0,"eventId":"e","kind":"needs_input","sessionId":"s"}""",
            ),
        )
        assertNull(NotificationEventParser.parse("not json"))
    }
}
