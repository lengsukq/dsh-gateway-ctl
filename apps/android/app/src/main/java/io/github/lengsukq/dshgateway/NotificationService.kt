package io.github.lengsukq.dshgateway

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.core.graphics.createBitmap
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.sse.EventSource
import okhttp3.sse.EventSourceListener
import okhttp3.sse.EventSources
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Keeps each enabled gateway's SSE stream alive independently of the WebView.
 * The WebView session supplies the gateway cookie; it is never written to logs.
 */
class NotificationService : Service() {
    companion object {
        const val CHANNEL_SERVICE = "dsh_service"
        const val CHANNEL_NEEDS_ACTION = "dsh_needs_action"
        const val CHANNEL_SESSION_DONE = "dsh_session_done"
        const val STATUS_ACTION = "io.github.lengsukq.dshgateway.NOTIFICATION_STATUS"
        const val EXTRA_STATUS = "status"
        const val EXTRA_MESSAGE = "message"
        const val EXTRA_SESSION_ID = "session_id"
        const val EXTRA_DEVICE_ID = "device_id"

        const val STATUS_CONNECTING = "connecting"
        const val STATUS_CONNECTED = "connected"
        const val STATUS_RECONNECTING = "reconnecting"
        const val STATUS_AUTH_REQUIRED = "auth_required"
        const val STATUS_UNSUPPORTED = "unsupported"
        const val STATUS_DISABLED = "disabled"

        private const val TAG = "DshNotificationService"
        private const val ACTION_START = "io.github.lengsukq.dshgateway.NOTIFICATION_START"
        private const val ACTION_RESTART = "io.github.lengsukq.dshgateway.NOTIFICATION_RESTART"
        private const val FOREGROUND_ID = 1001
        private const val SNAPSHOT_TIMEOUT_SECONDS = 20L
        private const val CONNECT_TIMEOUT_SECONDS = 15L

        private fun targets(context: Context, restartId: String?) = GatewayPrefs.devices(context)
            .filter { device ->
                GatewayPrefs.notificationsEnabled(context, device.id) &&
                    (device.id == restartId || when (GatewayPrefs.notificationStatus(context, device.id)) {
                        STATUS_AUTH_REQUIRED, STATUS_UNSUPPORTED -> false
                        else -> true
                    })
            }
            .associate { it.id to it.base }

        fun start(context: Context) = sync(context, null)

        fun restart(context: Context, deviceId: String? = GatewayPrefs.activeId(context)) = sync(context, deviceId)

        private fun sync(context: Context, restartId: String?) {
            if (targets(context, restartId).isEmpty()) return stop(context)
            val action = if (restartId == null) ACTION_START else ACTION_RESTART
            val intent = Intent(context, NotificationService::class.java).setAction(action)
                .putExtra(EXTRA_DEVICE_ID, restartId)
            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, NotificationService::class.java))
        }
    }

    private val handler = Handler(Looper.getMainLooper())
    private val connections = NotificationConnections()
    private var lastStartId = 0
    private var foregroundText: String? = null

    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            // Never forward a manually supplied gateway cookie to a redirect target.
            .followRedirects(false)
            .connectTimeout(CONNECT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .readTimeout(0, TimeUnit.MILLISECONDS)
            .build()
    }
    private val snapshotClient: OkHttpClient by lazy {
        httpClient.newBuilder().readTimeout(SNAPSHOT_TIMEOUT_SECONDS, TimeUnit.SECONDS).build()
    }

    override fun onCreate() {
        super.onCreate()
        createNotificationChannels()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        lastStartId = startId
        if (foregroundText == null) ensureForeground("正在连接…")
        val restartId = intent?.takeIf { it.action == ACTION_RESTART }?.getStringExtra(EXTRA_DEVICE_ID)
        val targets = targets(this, restartId)
        // Long-lived SSE calls must not exhaust OkHttp's default per-host queue.
        httpClient.dispatcher.apply {
            maxRequests = maxOf(maxRequests, targets.size)
            maxRequestsPerHost = maxOf(maxRequestsPerHost, targets.size)
        }
        connections.reconcile(targets, restartId).forEach(::connect)
        updateForeground()
        return if (connections.size == 0) START_NOT_STICKY else START_STICKY
    }

    override fun onDestroy() {
        connections.reconcile(emptyMap())
        handler.removeCallbacksAndMessages(null)
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    private fun isCurrent(connection: NotificationConnection): Boolean =
        connections.isCurrent(connection) && GatewayPrefs.notificationsEnabled(this, connection.deviceId) &&
            GatewayPrefs.serverBaseUrl(this, connection.deviceId) == connection.base

    private fun connect(connection: NotificationConnection) {
        val cookie = GatewayPrefs.cookieHeader(this, connection.deviceId)
        if (cookie.isNullOrBlank() || cookie.any { it != '\t' && it !in ' '..'~' }) {
            fail(connection, STATUS_AUTH_REQUIRED, "请先在 App 内登录网关")
            return
        }
        if (connection.base.toHttpUrlOrNull() == null) {
            fail(connection, STATUS_UNSUPPORTED, "网关地址无效，请重新设置地址")
            return
        }
        setStatus(connection, STATUS_CONNECTING)
        val seq = GatewayPrefs.lastSeq(this, connection.deviceId)
        if (seq < 0) fetchSnapshot(connection, cookie) else openEventStream(connection, cookie, seq)
    }

    private fun retry(connection: NotificationConnection) {
        if (!isCurrent(connection)) return
        connections.retry(connection)?.let(::connect)
        updateForeground()
    }

    private fun fetchSnapshot(connection: NotificationConnection, cookie: String) {
        val url = "${connection.base.trimEnd('/')}/__gw/notify/snapshot"
        val request = Request.Builder()
            .url(url)
            .header("Cookie", cookie)
            .header("Accept", "application/json")
            .build()
        val call = snapshotClient.newCall(request)
        connection.cancel = call::cancel
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                handler.post {
                    if (isCurrent(connection)) scheduleReconnect(connection, "无法连接网关")
                }
            }

            override fun onResponse(call: Call, response: Response) {
                val body = try {
                    response.use { if (!it.isSuccessful) null else it.body?.string() }
                } catch (error: IOException) {
                    Log.w(TAG, "snapshot response could not be read", error)
                    null
                }
                handler.post {
                    if (!isCurrent(connection)) return@post
                    val code = response.code
                    if (code !in 200..299) return@post httpFailure(connection, code)
                    val latestSeq = try {
                        body?.let { JSONObject(it).optLong("latestSeq", -1L) } ?: -1L
                    } catch (error: Exception) {
                        Log.w(TAG, "snapshot was not valid JSON", error)
                        -1L
                    }
                    if (latestSeq < 0) {
                        scheduleReconnect(connection, "网关响应异常")
                        return@post
                    }
                    GatewayPrefs.setLastSeq(this@NotificationService, latestSeq, connection.deviceId)
                    openEventStream(connection, cookie, latestSeq)
                }
            }
        })
    }

    private fun openEventStream(connection: NotificationConnection, cookie: String, afterSeq: Long) {
        val url = "${connection.base.trimEnd('/')}/__gw/notify/stream?after=$afterSeq"
        val request = Request.Builder()
            .url(url)
            .header("Cookie", cookie)
            .header("Accept", "text/event-stream")
            .build()
        val listener = object : EventSourceListener() {
            override fun onOpen(eventSource: EventSource, response: Response) {
                handler.post {
                    if (!isCurrent(connection)) return@post
                    connection.backoff.reset()
                    connection.connected = true
                    setStatus(connection, STATUS_CONNECTED)
                    updateForeground()
                }
            }

            override fun onEvent(eventSource: EventSource, id: String?, type: String?, data: String) {
                handler.post {
                    if (isCurrent(connection)) handleEvent(connection, type, data)
                }
            }

            override fun onClosed(eventSource: EventSource) {
                handler.post {
                    if (isCurrent(connection)) scheduleReconnect(connection, "连接已关闭")
                }
            }

            override fun onFailure(eventSource: EventSource, t: Throwable?, response: Response?) {
                val code = response?.code
                response?.close()
                handler.post {
                    if (isCurrent(connection)) httpFailure(connection, code)
                }
            }
        }
        val stream = EventSources.createFactory(httpClient).newEventSource(request, listener)
        connection.cancel = stream::cancel
    }

    private fun handleEvent(connection: NotificationConnection, type: String?, data: String) {
        when (type) {
            "resync" -> {
                Log.i(TAG, "notification cursor is too old; requesting a fresh snapshot")
                GatewayPrefs.setLastSeq(this, -1L, connection.deviceId)
                retry(connection)
            }
            "notification" -> {
                val event = NotificationEventParser.parse(data)
                if (event == null) {
                    Log.w(TAG, "ignored invalid notification event")
                    return
                }
                if (event.seq <= GatewayPrefs.lastSeq(this, connection.deviceId)) return
                val device = GatewayPrefs.devices(this).firstOrNull { it.id == connection.deviceId } ?: return
                GatewayPrefs.setLastSeq(this, event.seq, device.id)
                postEventNotification(device, event)
            }
            else -> Unit
        }
    }

    private fun scheduleReconnect(connection: NotificationConnection, reason: String) {
        val waiting = connections.retry(connection) ?: return
        val delay = waiting.backoff.nextDelayMillis()
        setStatus(waiting, STATUS_RECONNECTING, "$reason，${(delay / 1000).coerceAtLeast(1)} 秒后重试")
        updateForeground()
        val runnable = Runnable { retry(waiting) }
        waiting.cancel = { handler.removeCallbacks(runnable) }
        handler.postDelayed(runnable, delay)
    }

    private fun httpFailure(connection: NotificationConnection, code: Int?) {
        when (code) {
            401, 403 -> fail(connection, STATUS_AUTH_REQUIRED, "登录已失效，请在 App 内重新登录")
            404 -> fail(connection, STATUS_UNSUPPORTED, "网关不支持通知接口，请升级网关插件")
            else -> scheduleReconnect(connection, if (code == null) "连接失败" else "连接异常 (HTTP $code)")
        }
    }

    private fun fail(connection: NotificationConnection, status: String, message: String) {
        connections.remove(connection)
        setStatus(connection, status, message)
        updateForeground()
    }

    private fun setStatus(connection: NotificationConnection, next: String, message: String? = null) {
        GatewayPrefs.setNotificationStatus(this, next, connection.deviceId)
        val intent = Intent(STATUS_ACTION).setPackage(packageName)
            .putExtra(EXTRA_DEVICE_ID, connection.deviceId)
            .putExtra(EXTRA_STATUS, next)
        if (message != null) intent.putExtra(EXTRA_MESSAGE, message)
        sendBroadcast(intent)
    }

    private fun updateForeground() {
        if (connections.size == 0) {
            stopSelf(lastStartId)
            return
        }
        val connected = connections.connectedCount
        val pending = connections.size - connected
        val text = if (pending == 0) "已连接 $connected 台设备 · 点按查看" else "已连接 $connected 台 · $pending 台连接中"
        if (text != foregroundText) ensureForeground(text)
    }

    private fun ensureForeground(text: String) {
        val notification = buildForegroundNotification(text)
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
        } else {
            0
        }
        ServiceCompat.startForeground(this, FOREGROUND_ID, notification, type)
        foregroundText = text
    }

    private fun buildForegroundNotification(text: String): Notification {
        return NotificationCompat.Builder(this, CHANNEL_SERVICE)
            .setSmallIcon(R.drawable.ic_stat_dsh)
            .setLargeIcon(whaleLargeIcon())
            .setColor(ContextCompat.getColor(this, R.color.brand))
            .setContentTitle("DSH 网关通知")
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setContentIntent(activityIntent())
            .build()
    }

    private fun postEventNotification(device: GatewayDevice, event: NotificationEvent) {
        val key = notificationKey(device.id, event.sessionId, event.seq)
        val contentIntent = activityIntent(key, device.id, event.sessionId)
        val publicVersion = NotificationCompat.Builder(this, event.channelId)
            .setSmallIcon(R.drawable.ic_stat_dsh)
            .setContentTitle("DSH 有新的会话提醒")
            .setContentText("解锁后查看详情")
            .build()
        val notification = NotificationCompat.Builder(this, event.channelId)
            .setSmallIcon(R.drawable.ic_stat_dsh)
            .setLargeIcon(whaleLargeIcon())
            .setColor(ContextCompat.getColor(this, R.color.brand))
            .setContentTitle("${device.name} · ${event.notificationTitle}")
            .setContentText(event.notificationBody)
            .setStyle(
                NotificationCompat.BigTextStyle()
                    .bigText(event.detailText),
            )
            .setWhen(event.createdAtMillis ?: System.currentTimeMillis())
            .addAction(0, event.actionLabel, contentIntent)
            .setPriority(
                if (event.isNeedsInput) NotificationCompat.PRIORITY_HIGH else NotificationCompat.PRIORITY_DEFAULT,
            )
            .setCategory(
                if (event.isNeedsInput) NotificationCompat.CATEGORY_REMINDER else NotificationCompat.CATEGORY_STATUS,
            )
            .setAutoCancel(true)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(publicVersion)
            .setContentIntent(contentIntent)
            .build()
        try {
            NotificationManagerCompat.from(this)
                .notify(key, event.seq.toInt(), notification)
        } catch (error: SecurityException) {
            Log.w(TAG, "notification could not be shown", error)
        }
    }

    private fun whaleLargeIcon(): Bitmap? {
        val drawable = ContextCompat.getDrawable(this, R.drawable.ic_launcher) ?: return null
        val size = (64 * resources.displayMetrics.density).toInt().coerceAtLeast(128)
        val bitmap = createBitmap(size, size, Bitmap.Config.ARGB_8888)
        drawable.setBounds(0, 0, size, size)
        drawable.draw(Canvas(bitmap))
        return bitmap
    }

    private fun activityIntent(key: String? = null, deviceId: String? = null, sessionId: String? = null): PendingIntent {
        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            action = key
            if (deviceId != null) putExtra(EXTRA_DEVICE_ID, deviceId)
            if (sessionId != null) putExtra(EXTRA_SESSION_ID, sessionId)
        }
        return PendingIntent.getActivity(
            this,
            0,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun createNotificationChannels() {
        val manager = getSystemService(NotificationManager::class.java)
        val serviceChannel = NotificationChannel(
            CHANNEL_SERVICE,
            getString(R.string.notification_channel_service),
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = "保持与 DSH 网关的通知连接"
            setShowBadge(false)
        }
        val needsAction = NotificationChannel(
            CHANNEL_NEEDS_ACTION,
            getString(R.string.notification_channel_needs_action),
            NotificationManager.IMPORTANCE_HIGH,
        ).apply {
            description = "等待你审批或回答的会话"
            lockscreenVisibility = Notification.VISIBILITY_PRIVATE
            enableVibration(true)
        }
        val finished = NotificationChannel(
            CHANNEL_SESSION_DONE,
            getString(R.string.notification_channel_session_done),
            NotificationManager.IMPORTANCE_DEFAULT,
        ).apply {
            description = "会话完成、失败或停止通知"
            lockscreenVisibility = Notification.VISIBILITY_PRIVATE
        }
        manager.createNotificationChannels(listOf(serviceChannel, needsAction, finished))
    }
}
