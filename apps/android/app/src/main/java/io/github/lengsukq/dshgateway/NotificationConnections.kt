package io.github.lengsukq.dshgateway

/** Each attempt owns exactly one snapshot, stream or delayed retry. Main thread only. */
internal class NotificationConnection(
    val deviceId: String,
    val base: String,
    val backoff: ReconnectPolicy = ReconnectPolicy(),
) {
    var cancel: (() -> Unit)? = null
    var connected = false
}

internal class NotificationConnections {
    private val current = mutableMapOf<String, NotificationConnection>()
    val size get() = current.size
    val connectedCount get() = current.values.count { it.connected }

    fun isCurrent(connection: NotificationConnection) = current[connection.deviceId] === connection

    fun reconcile(targets: Map<String, String>, restartId: String? = null): List<NotificationConnection> {
        for (connection in current.values.toList()) {
            if (connection.deviceId == restartId || targets[connection.deviceId] != connection.base) {
                remove(connection)
            }
        }
        return targets.mapNotNull { (id, base) ->
            if (id in current) null else NotificationConnection(id, base).also { current[id] = it }
        }
    }

    fun retry(previous: NotificationConnection): NotificationConnection? {
        if (!isCurrent(previous)) return null
        remove(previous)
        return NotificationConnection(previous.deviceId, previous.base, previous.backoff).also {
            current[it.deviceId] = it
        }
    }

    fun remove(connection: NotificationConnection) {
        if (!isCurrent(connection)) return
        current.remove(connection.deviceId)
        connection.cancel?.invoke()
        connection.cancel = null
    }
}

// Intent extras do not participate in PendingIntent identity. Use the full sequence, not its low 32 bits.
internal fun notificationKey(deviceId: String, sessionId: String, seq: Long) =
    "dsh.notify:${deviceId.length}:$deviceId:$seq:$sessionId"
