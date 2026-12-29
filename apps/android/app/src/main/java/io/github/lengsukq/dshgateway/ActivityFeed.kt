package io.github.lengsukq.dshgateway

import org.json.JSONArray
import org.json.JSONObject

internal enum class TaskFilter { ALL, WAITING, RUNNING, ENDED }
internal enum class SnapshotFreshness { LIVE, STALE, UNAVAILABLE }

internal data class ActivityTask(
    val sessionId: String,
    val title: String,
    val workspace: String,
    val state: String,
    val pendingKinds: List<String>,
    val turn: Int?,
    val step: Int?,
    val tool: String?,
    val updatedAt: String?,
    val lastReply: String?,
)

internal data class ActivityNotice(
    val seq: Long,
    val eventId: String,
    val kind: String,
    val sessionId: String,
    val title: String,
    val workspace: String,
    val summary: String,
    val createdAt: String?,
)

internal data class ActivitySnapshot(
    val tasks: List<ActivityTask>,
    val events: List<ActivityNotice>,
    val readEventIds: Set<String>,
    val latestSeq: Long,
    val freshness: SnapshotFreshness,
    val observedAt: String?,
) {
    val waitingCount: Int get() = tasks.count { it.state == "needs_input" }
    val runningCount: Int get() = tasks.count { it.state == "running" }
    val endedCount: Int get() = tasks.count { it.state != "needs_input" && it.state != "running" }
    val unreadCount: Int get() = events.count { it.eventId !in readEventIds }

    fun tasksFor(filter: TaskFilter): List<ActivityTask> = when (filter) {
        TaskFilter.ALL -> tasks
        TaskFilter.WAITING -> tasks.filter { it.state == "needs_input" }
        TaskFilter.RUNNING -> tasks.filter { it.state == "running" }
        TaskFilter.ENDED -> tasks.filter { it.state != "needs_input" && it.state != "running" }
    }.sortedWith(compareBy<ActivityTask> { taskPriority(it.state) }.thenByDescending { it.updatedAt.orEmpty() })

    fun searchTasks(filter: TaskFilter, query: String, newestFirst: Boolean): List<ActivityTask> {
        val keyword = query.trim()
        val matches = tasksFor(filter).filter { task ->
            keyword.isEmpty() || listOfNotNull(task.title, task.workspace, task.tool, task.lastReply)
                .any { it.contains(keyword, ignoreCase = true) }
        }
        return if (newestFirst) matches.sortedByDescending { it.updatedAt.orEmpty() } else matches
    }

    companion object {
        fun fromJson(raw: String): ActivitySnapshot {
            val root = JSONObject(raw)
            val tasks = root.optJSONArray("tasks").objects().mapNotNull(::task)
            val events = root.optJSONArray("events").objects().mapNotNull(::notice)
            val readIds = root.optJSONArray("readEventIds").strings().toSet()
            val freshness = root.optJSONObject("freshness")?.optString("state")?.let {
                runCatching { SnapshotFreshness.valueOf(it.uppercase()) }.getOrNull()
            } ?: when {
                root.optBoolean("tasksStale", false) -> SnapshotFreshness.STALE
                !root.isNull("tasksUpdatedAt") && root.optString("tasksUpdatedAt").isNotBlank() -> SnapshotFreshness.LIVE
                else -> SnapshotFreshness.UNAVAILABLE
            }
            return ActivitySnapshot(
                tasks = tasks,
                events = events,
                readEventIds = readIds,
                latestSeq = root.optLong("latestSeq", 0L),
                freshness = freshness,
                observedAt = root.optJSONObject("freshness")?.optStringOrNull("observedAt")
                    ?: root.optStringOrNull("tasksUpdatedAt"),
            )
        }

        private fun JSONArray?.objects(): List<JSONObject> =
            if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }

        private fun JSONArray?.strings(): List<String> =
            if (this == null) emptyList() else (0 until length()).mapNotNull { optString(it).takeIf(String::isNotBlank) }

        private fun JSONObject.optStringOrNull(name: String): String? =
            if (isNull(name)) null else optString(name).takeIf { it.isNotBlank() }

        private fun task(value: JSONObject): ActivityTask? {
            val sessionId = value.optStringOrNull("sessionId") ?: return null
            return ActivityTask(
                sessionId = sessionId,
                title = value.optString("title").ifBlank { "未命名会话" },
                workspace = value.optString("workspace"),
                state = value.optString("state"),
                pendingKinds = value.optJSONArray("pendingKinds").strings(),
                turn = value.optInt("turn").takeIf { value.has("turn") && !value.isNull("turn") },
                step = value.optInt("step").takeIf { value.has("step") && !value.isNull("step") },
                tool = value.optStringOrNull("tool"),
                updatedAt = value.optStringOrNull("updatedAt"),
                lastReply = value.optStringOrNull("lastReply"),
            )
        }

        private fun notice(value: JSONObject): ActivityNotice? {
            val sessionId = value.optStringOrNull("sessionId") ?: return null
            val eventId = value.optStringOrNull("eventId") ?: return null
            return ActivityNotice(
                seq = value.optLong("seq", 0L),
                eventId = eventId,
                kind = value.optString("kind"),
                sessionId = sessionId,
                title = value.optString("sessionTitle").ifBlank { "DSH 会话" },
                workspace = value.optString("workspace"),
                summary = value.optString("summary"),
                createdAt = value.optStringOrNull("createdAt"),
            )
        }

        private fun taskPriority(state: String): Int = when (state) {
            "needs_input" -> 0
            "running" -> 1
            "failed" -> 2
            "stopped" -> 3
            else -> 4
        }
    }
}

internal fun ActivityTask.statusLabel(): String = when (state) {
    "needs_input" -> when {
        "approval" in pendingKinds -> "等待审批"
        "question" in pendingKinds -> "等待回答"
        else -> "需要你处理"
    }
    "running" -> "运行中"
    "completed" -> "已完成"
    "failed" -> "执行失败"
    "stopped" -> "已停止"
    else -> "状态未知"
}

internal fun ActivityTask.progressLabel(): String = buildList {
    if (!workspace.isBlank()) add(workspace)
    val round = turn
    val stage = step
    if (round != null && stage != null) add("第 $round 轮 · 第 $stage 步")
    if (!tool.isNullOrBlank()) add("工具 $tool")
}.joinToString(" · ")
