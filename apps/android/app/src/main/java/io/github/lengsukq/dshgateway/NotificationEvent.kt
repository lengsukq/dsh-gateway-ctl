package io.github.lengsukq.dshgateway

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

data class NotificationEvent(
    val seq: Long,
    val eventId: String,
    val kind: String,
    val outcome: String?,
    val pendingKinds: List<String>,
    val sessionId: String,
    val sessionTitle: String,
    val workspace: String?,
    val summary: String,
    val createdAt: String,
    val lastReply: String?,
) {
    val isNeedsInput: Boolean get() = kind == "needs_input"
    val isSessionFinished: Boolean get() = kind == "session_finished"
    val channelId: String
        get() = if (isNeedsInput) NotificationService.CHANNEL_NEEDS_ACTION else NotificationService.CHANNEL_SESSION_DONE

    val notificationTitle: String
        get() {
            val name = sessionTitle.trim().ifEmpty { "DSH 会话" }
            return when {
                isNeedsInput -> "需要你处理 · $name"
                outcome == "completed" -> "会话已完成 · $name"
                outcome == "error" -> "会话执行失败 · $name"
                else -> "会话已停止 · $name"
            }
        }

    val notificationBody: String
        get() {
            val reply = lastReply?.trim().orEmpty()
            if (isSessionFinished && reply.isNotEmpty()) return reply
            return summary.trim().ifEmpty { if (isNeedsInput) "请打开 DSH 处理" else "点击查看会话" }
        }

    val detailText: String
        get() {
            val lines = mutableListOf<String>()
            if (isNeedsInput || outcome != "completed") {
                summary.trim().takeIf { it.isNotEmpty() }?.let(lines::add)
            }
            val reply = lastReply?.trim().orEmpty()
            if (reply.isNotEmpty()) {
                lines += "最近回复：$reply"
            } else if (isSessionFinished) {
                lines += "这一轮没有文字回复。"
            }
            workspace?.trim()?.takeIf { it.isNotEmpty() }?.let { lines += "工作区：$it" }
            return lines.joinToString("\n").ifEmpty { notificationBody }
        }

    val actionLabel: String
        get() = if (isNeedsInput) "打开并处理" else "查看会话"

    val createdAtMillis: Long?
        get() = try {
            java.time.Instant.parse(createdAt).toEpochMilli()
        } catch (_: Exception) {
            null
        }
}

object NotificationEventParser {
    private val allowedKinds = setOf("needs_input", "session_finished")
    private val allowedPending = setOf("approval", "question", "other")

    fun parse(data: String): NotificationEvent? {
        return try {
            val json = JSONObject(data)
            val kind = json.optString("kind")
            if (kind !in allowedKinds) return null
            val seq = json.optLong("seq", -1L)
            val eventId = json.optString("eventId")
            val sessionId = json.optString("sessionId")
            if (seq <= 0L || eventId.isBlank() || sessionId.isBlank()) return null
            val pending = linkedSetOf<String>()
            val pendingArray = json.optJSONArray("pendingKinds")
            if (pendingArray != null) addPendingKinds(pendingArray, pending)
            NotificationEvent(
                seq = seq,
                eventId = eventId,
                kind = kind,
                outcome = json.optString("outcome").takeIf { it.isNotBlank() },
                pendingKinds = pending.toList(),
                sessionId = sessionId,
                sessionTitle = json.optString("sessionTitle"),
                workspace = json.optString("workspace").takeIf { it.isNotBlank() },
                summary = json.optString("summary"),
                createdAt = json.optString("createdAt"),
                lastReply = json.optString("lastReply").takeIf { it.isNotBlank() },
            )
        } catch (_: JSONException) {
            null
        }
    }

    private fun addPendingKinds(array: JSONArray, target: MutableSet<String>) {
        for (index in 0 until array.length()) {
            val kind = array.optString(index)
            if (kind in allowedPending) target.add(kind)
        }
    }
}
