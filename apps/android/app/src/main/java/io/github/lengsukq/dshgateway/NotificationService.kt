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
 * Keeps the notification SSE stream alive independently of the WebView.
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

        const val STATUS_CONNECTING = "connecting"
        const val STATUS_CONNECTED = "connected"
        const val STATUS_RECONNECTING = "reconnecting"
        const val STATUS_AUTH_REQUIRED = "auth_required"
        const val STATUS_UNSUPPORTED = "unsupported"
        const val STATUS_DISABLED = "disabled"

        private const val TAG = "DshNotificationService"
        private const val ACTION_START = "io.github.lengsukq.dshgateway.NOTIFICATION_START"
        private const val ACTION_RESTART = "io.github.lengsukq.dshgateway.NOTIFICATION_RESTART"
        private const val ACTION_STOP = "io.github.lengsukq.dshgateway.NOTIFICATION_STOP"
        private const val FOREGROUND_ID = 1001
        private const val SNAPSHOT_TIMEOUT_SECONDS = 20L
        private const val CONNECT_TIMEOUT_SECONDS = 15L

        fun start(context: Context) {
            ContextCompat.startForegroundService(
                context,
                Intent(context, NotificationService::class.java).setAction(ACTION_START),
            )
        }

        fun restart(context: Context) {
            ContextCompat.startForegroundService(
                context,
                Intent(context, NotificationService::class.java).setAction(ACTION_RESTART),
            )
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, NotificationService::class.java).setAction(ACTION_STOP))
        }
    }

    private val handler = Handler(Looper.getMainLooper())
    private val reconnectPolicy = ReconnectPolicy()
    private var generation = 0L
    private var stopped = false
    private var eventSource: EventSource? = null
    private var snapshotCall: Call? = null
    private var retryRunnable: Runnable? = null
    private var status = STATUS_DISABLED

    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(CONNECT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .readTimeout(0, TimeUnit.MILLISECONDS)
            .build()
    }
    private val snapshotClient: OkHttpClient by lazy {
        httpClient.newBuilder().readTimeout(SNAPSHOT_TIMEOUT_SECONDS, TimeUnit.SECONDS).build()
    }

    override fun onCreate() {
        super.onCreate()
        status = GatewayPrefs.notificationStatus(this)
        createNotificationChannels()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_RESTART -> {
                ensureForeground("正在重新连接…")
                reconnectPolicy.reset()
                startFreshConnection()
                return START_STICKY
            }
        }
        if (connectionActive()) {
            ensureForeground(foregroundText())
        } else {
            ensureForeground("正在连接…")
            startFreshConnection()
        }
        return START_STICKY
    }

    override fun onDestroy() {
        stopped = true
        generation += 1
        cancelCurrentConnection()
        handler.removeCallbacksAndMessages(null)
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    private fun connectionActive(): Boolean =
        eventSource != null || snapshotCall != null || retryRunnable != null

    private fun startFreshConnection() {
        if (stopped) return
        cancelCurrentConnection()
        generation += 1
        val token = generation
        val baseUrl = GatewayPrefs.serverBaseUrl(this)
        val cookie = GatewayPrefs.cookieHeader(this)
        if (baseUrl.isNullOrBlank() || cookie.isNullOrBlank()) {
            setStatus(STATUS_AUTH_REQUIRED, "请先在 App 内登录网关")
            stopSelf()
            return
        }
        if (GatewayPrefs.lastSeq(this) < 0) {
            fetchSnapshot(token, baseUrl, cookie)
        } else {
            openEventStream(token, baseUrl, cookie, GatewayPrefs.lastSeq(this))
        }
    }

    private fun cancelCurrentConnection() {
        eventSource?.cancel()
        eventSource = null
        snapshotCall?.cancel()
        snapshotCall = null
        retryRunnable?.let { handler.removeCallbacks(it) }
        retryRunnable = null
    }

    private fun fetchSnapshot(token: Long, baseUrl: String, cookie: String) {
        setStatus(STATUS_CONNECTING)
        val url = "${baseUrl.trimEnd('/')}/__gw/notify/snapshot"
        val request = Request.Builder()
            .url(url)
            .header("Cookie", cookie)
            .header("Accept", "application/json")
            .build()
        val call = snapshotClient.newCall(request)
        snapshotCall = call
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                handler.post {
                    if (token != generation) return@post
                    snapshotCall = null
                    scheduleReconnect("无法连接网关")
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
                    if (token != generation) return@post
                    snapshotCall = null
                    val code = response.code
                    if (code == 401 || code == 403) {
                        failForAuth()
                        return@post
                    }
                    if (code == 404) {
                        failUnsupported()
                        return@post
                    }
                    val latestSeq = try {
                        body?.let { JSONObject(it).optLong("latestSeq", -1L) } ?: -1L
                    } catch (error: Exception) {
                        Log.w(TAG, "snapshot was not valid JSON", error)
                        -1L
                    }
                    if (code !in 200..299 || latestSeq < 0) {
                        scheduleReconnect("网关响应异常")
                        return@post
                    }
                    GatewayPrefs.setLastSeq(this@NotificationService, latestSeq)
                    reconnectPolicy.reset()
                    openEventStream(token, baseUrl, cookie, latestSeq)
                }
            }
        })
    }

    private fun openEventStream(token: Long, baseUrl: String, cookie: String, afterSeq: Long) {
        setStatus(STATUS_CONNECTING)
        val url = "${baseUrl.trimEnd('/')}/__gw/notify/stream?after=$afterSeq"
        val request = Request.Builder()
            .url(url)
            .header("Cookie", cookie)
            .header("Accept", "text/event-stream")
            .build()
        val listener = object : EventSourceListener() {
            override fun onOpen(eventSource: EventSource, response: Response) {
                handler.post {
                    if (token != generation) return@post
                    reconnectPolicy.reset()
                    setStatus(STATUS_CONNECTED)
                    ensureForeground("已连接 · 点按查看")
                }
            }

            override fun onEvent(eventSource: EventSource, id: String?, type: String?, data: String) {
                handler.post {
                    if (token != generation) return@post
                    handleEvent(type, data)
                }
            }

            override fun onClosed(eventSource: EventSource) {
                handler.post {
                    if (token != generation) return@post
                    eventSourceFieldClear(eventSource)
                    scheduleReconnect("连接已关闭")
                }
            }

            override fun onFailure(eventSource: EventSource, t: Throwable?, response: Response?) {
                val code = response?.code
                response?.close()
                handler.post {
                    if (token != generation) return@post
                    eventSourceFieldClear(eventSource)
                    when (code) {
                        401, 403 -> failForAuth()
                        404 -> failUnsupported()
                        else -> scheduleReconnect(
                            if (code == null) "连接失败" else "连接异常 (HTTP $code)",
                        )
                    }
                }
            }
        }
        eventSource = EventSources.createFactory(httpClient).newEventSource(request, listener)
    }

    private fun eventSourceFieldClear(source: EventSource) {
        if (eventSource === source) eventSource = null
    }

    private fun handleEvent(type: String?, data: String) {
        when (type) {
            "resync" -> {
                Log.i(TAG, "notification cursor is too old; requesting a fresh snapshot")
                GatewayPrefs.setLastSeq(this, -1L)
                startFreshConnection()
            }
            "notification" -> {
                val event = NotificationEventParser.parse(data)
                if (event == null) {
                    Log.w(TAG, "ignored invalid notification event")
                    return
                }
                if (event.seq <= GatewayPrefs.lastSeq(this)) return
                GatewayPrefs.setLastSeq(this, event.seq)
                postEventNotification(event)
            }
            else -> Unit
        }
    }

    private fun scheduleReconnect(reason: String) {
        if (stopped || retryRunnable != null) return
        val delay = reconnectPolicy.nextDelayMillis()
        setStatus(STATUS_RECONNECTING, "$reason，${(delay / 1000).coerceAtLeast(1)} 秒后重试")
        ensureForeground("重连中…")
        val runnable = Runnable {
            retryRunnable = null
            if (!stopped) startFreshConnection()
        }
        retryRunnable = runnable
        handler.postDelayed(runnable, delay)
    }

    private fun failForAuth() {
        setStatus(STATUS_AUTH_REQUIRED, "登录已失效，请在 App 内重新登录")
        stopSelf()
    }

    private fun failUnsupported() {
        setStatus(STATUS_UNSUPPORTED, "网关不支持通知接口，请升级网关插件")
        stopSelf()
    }

    private fun setStatus(next: String, message: String? = null) {
        status = next
        GatewayPrefs.setNotificationStatus(this, next)
        val intent = Intent(STATUS_ACTION).setPackage(packageName)
            .putExtra(EXTRA_STATUS, next)
        if (message != null) intent.putExtra(EXTRA_MESSAGE, message)
        sendBroadcast(intent)
    }

    private fun foregroundText(): String = when (status) {
        STATUS_CONNECTED -> "已连接 · 点按查看"
        STATUS_RECONNECTING -> "重连中…"
        STATUS_CONNECTING -> "正在连接…"
        STATUS_AUTH_REQUIRED -> "登录已失效"
        STATUS_UNSUPPORTED -> "网关未升级"
        else -> "正在连接…"
    }

    private fun ensureForeground(text: String) {
        val notification = buildForegroundNotification(text)
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
        } else {
            0
        }
        ServiceCompat.startForeground(this, FOREGROUND_ID, notification, type)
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
            .setContentIntent(activityIntent(null, 0))
            .build()
    }

    private fun postEventNotification(event: NotificationEvent) {
        val contentIntent = activityIntent(event.sessionId, event.seq.toInt())
        val publicVersion = NotificationCompat.Builder(this, event.channelId)
            .setSmallIcon(R.drawable.ic_stat_dsh)
            .setContentTitle("DSH 有新的会话提醒")
            .setContentText("解锁后查看详情")
            .build()
        val notification = NotificationCompat.Builder(this, event.channelId)
            .setSmallIcon(R.drawable.ic_stat_dsh)
            .setLargeIcon(whaleLargeIcon())
            .setColor(ContextCompat.getColor(this, R.color.brand))
            .setContentTitle(event.notificationTitle)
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
                .notify(event.sessionId, event.seq.toInt(), notification)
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

    private fun activityIntent(sessionId: String?, requestCode: Int): PendingIntent {
        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            if (sessionId != null) putExtra(EXTRA_SESSION_ID, sessionId)
        }
        return PendingIntent.getActivity(
            this,
            requestCode,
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
