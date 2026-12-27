package io.github.lengsukq.dshgateway

import android.Manifest
import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.util.Log
import android.view.Menu
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.webkit.CookieManager
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.EditText
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.PopupMenu
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import org.json.JSONObject

class MainActivity : AppCompatActivity() {
    companion object {
        private const val TAG = "DshGatewayMain"
        private const val STATE_PENDING_SESSION = "pending_session_id"
        private const val MENU_TOGGLE_NOTIFICATIONS = 1
        private const val MENU_RETRY_NOTIFICATIONS = 2
        private const val MENU_RELOAD = 3
        private const val MENU_SCAN = 4
        private const val MENU_CHANGE_SERVER = 5
        private const val MENU_NOTIFICATION_SETTINGS = 6
        private const val MENU_BATTERY_OPTIMIZATION = 7
        private const val MENU_CLEAR_LOGIN = 8
    }

    private lateinit var rootView: View
    private lateinit var webContainer: LinearLayout
    private lateinit var setupPanel: ScrollView
    private lateinit var webView: WebView
    private lateinit var statusText: TextView
    private lateinit var statusDetail: TextView
    private lateinit var statusDot: View
    private lateinit var serverUrlInput: EditText
    private lateinit var setupCancelButton: Button
    private lateinit var pageProgress: ProgressBar
    private val handler = Handler(Looper.getMainLooper())

    private var serverBaseUrl: String? = null
    private var inForeground = false
    private var pageLoaded = false
    private var pendingSessionId: String? = null
    private var pluginOpenAttempts = 0
    private var openFallbackAttempted = false
    private var filePathCallback: ValueCallback<Array<Uri>>? = null
    private var statusReceiverRegistered = false
    private var lastServiceMessage: String? = null

    private val statusReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action != NotificationService.STATUS_ACTION) return
            lastServiceMessage = intent.getStringExtra(NotificationService.EXTRA_MESSAGE)
            refreshToolbar()
        }
    }

    private val scanLauncher = registerForActivityResult(ScanContract()) { result ->
        if (result.contents != null) handleScannedText(result.contents)
    }

    private val notificationPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) {
                GatewayPrefs.setNotificationsEnabled(this, true)
                GatewayPrefs.setNotificationStatus(this, NotificationService.STATUS_CONNECTING)
                refreshToolbar()
                ensureNotificationService(force = true)
            } else {
                GatewayPrefs.setNotificationsEnabled(this, false)
                Toast.makeText(this, "未授予通知权限，可在系统设置中开启。", Toast.LENGTH_LONG).show()
                refreshToolbar()
            }
        }

    private val fileChooserLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            val callback = filePathCallback
            filePathCallback = null
            if (callback != null) {
                val payload = if (result.resultCode == RESULT_OK) {
                    WebChromeClient.FileChooserParams.parseResult(result.resultCode, result.data)
                } else {
                    null
                }
                callback.onReceiveValue(payload)
            }
        }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        setContentView(R.layout.activity_main)
        bindViews()
        applyWindowInsets()
        configureWebView()
        setupListeners()
        registerStatusReceiver()
        pendingSessionId = savedInstanceState?.getString(STATE_PENDING_SESSION)
        serverBaseUrl = GatewayPrefs.serverBaseUrl(this)
        handleSessionIntent(intent)
        if (serverBaseUrl != null) {
            showWebPanel()
            webView.loadUrl("${serverBaseUrl}/")
        } else {
            showSetupPanel()
        }
        refreshToolbar()
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                when {
                    setupPanel.visibility == View.VISIBLE ->
                        if (serverBaseUrl != null) showWebPanel() else finish()
                    webView.canGoBack() -> webView.goBack()
                    else -> {
                        isEnabled = false
                        onBackPressedDispatcher.onBackPressed()
                    }
                }
            }
        })
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        Log.d(TAG, "onNewIntent")
        setIntent(intent)
        handleSessionIntent(intent)
        attemptOpenPendingSession()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(STATE_PENDING_SESSION, pendingSessionId)
    }

    override fun onResume() {
        super.onResume()
        inForeground = true
        if (serverBaseUrl != null) syncWebSession()
        ensureNotificationService(force = false)
        refreshToolbar()
        attemptOpenPendingSession()
    }

    override fun onPause() {
        inForeground = false
        CookieManager.getInstance().flush()
        super.onPause()
    }

    override fun onDestroy() {
        filePathCallback?.onReceiveValue(null)
        filePathCallback = null
        if (statusReceiverRegistered) {
            try { unregisterReceiver(statusReceiver) } catch (_: IllegalArgumentException) { /* already gone */ }
            statusReceiverRegistered = false
        }
        handler.removeCallbacksAndMessages(null)
        webView.stopLoading()
        webView.destroy()
        super.onDestroy()
    }

    private fun bindViews() {
        rootView = findViewById(R.id.root)
        webContainer = findViewById(R.id.web_container)
        setupPanel = findViewById(R.id.setup_panel)
        webView = findViewById(R.id.web_view)
        statusText = findViewById(R.id.status_text)
        statusDetail = findViewById(R.id.status_detail)
        statusDot = findViewById(R.id.status_dot)
        serverUrlInput = findViewById(R.id.server_url_input)
        setupCancelButton = findViewById(R.id.setup_cancel_button)
        pageProgress = findViewById(R.id.page_progress)
    }

    private fun applyWindowInsets() {
        ViewCompat.setOnApplyWindowInsetsListener(rootView) { view, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime(),
            )
            view.setPadding(0, bars.top, 0, bars.bottom)
            insets
        }
        val night = (resources.configuration.uiMode and
            android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
            android.content.res.Configuration.UI_MODE_NIGHT_YES
        WindowInsetsControllerCompat(window, window.decorView).isAppearanceLightStatusBars = !night
    }

    private fun setupListeners() {
        setupCancelButton.setOnClickListener { showWebPanel() }
        findViewById<Button>(R.id.open_login_button).setOnClickListener { openServerFromInput() }
        findViewById<Button>(R.id.scan_button).setOnClickListener { launchScanner() }
        findViewById<ImageButton>(R.id.menu_button).setOnClickListener { showMenu() }
        serverUrlInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_GO) {
                openServerFromInput()
                true
            } else {
                false
            }
        }
    }

    private fun registerStatusReceiver() {
        if (statusReceiverRegistered) return
        ContextCompat.registerReceiver(
            this,
            statusReceiver,
            IntentFilter(NotificationService.STATUS_ACTION),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        statusReceiverRegistered = true
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun configureWebView() {
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(webView, false)
        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = true
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            javaScriptCanOpenWindowsAutomatically = false
            setSupportMultipleWindows(false)
            safeBrowsingEnabled = true
            userAgentString = "$userAgentString DSHGatewayAndroid/0.1"
        }
        webView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                val uri = request?.url ?: return false
                val scheme = uri.scheme?.lowercase()
                val currentHost = serverBaseUrl?.let { GatewayUrl.hostOf(it) }
                if (scheme == "about" || scheme == "data" || scheme == "blob" || scheme == "javascript") {
                    return false
                }
                if ((scheme == "http" || scheme == "https") && uri.host?.lowercase() == currentHost) return false
                openExternally(uri)
                return true
            }

            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                pageLoaded = false
                super.onPageStarted(view, url, favicon)
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                pageLoaded = true
                pageProgress.progress = 100
                syncWebSession()
                ensureNotificationService(force = false)
                attemptOpenPendingSession()
            }

            override fun onReceivedError(
                view: WebView?,
                request: WebResourceRequest?,
                error: WebResourceError?,
            ) {
                if (request?.isForMainFrame == true) {
                    pageLoaded = false
                    Toast.makeText(
                        this@MainActivity,
                        "页面加载失败：${error?.description ?: "网络错误"}",
                        Toast.LENGTH_SHORT,
                    ).show()
                }
            }
        }
        webView.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                pageProgress.progress = newProgress
                pageProgress.visibility = if (newProgress >= 100) View.INVISIBLE else View.VISIBLE
            }

            override fun onShowFileChooser(
                webView: WebView?,
                filePathCallback: ValueCallback<Array<Uri>>?,
                fileChooserParams: FileChooserParams?,
            ): Boolean {
                this@MainActivity.filePathCallback?.onReceiveValue(null)
                this@MainActivity.filePathCallback = filePathCallback
                return try {
                    fileChooserLauncher.launch(
                        fileChooserParams?.createIntent()
                            ?: Intent(Intent.ACTION_GET_CONTENT)
                                .addCategory(Intent.CATEGORY_OPENABLE)
                                .setType("*/*"),
                    )
                    true
                } catch (error: ActivityNotFoundException) {
                    this@MainActivity.filePathCallback = null
                    filePathCallback?.onReceiveValue(null)
                    false
                }
            }
        }
        webView.setDownloadListener { url, _, _, _, _ ->
            try {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
            } catch (error: Exception) {
                Log.w(TAG, "download could not be handed to a browser", error)
                Toast.makeText(this, "无法打开下载链接", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun handleSessionIntent(intent: Intent?) {
        val source = intent ?: return
        val sessionId = source.getStringExtra(NotificationService.EXTRA_SESSION_ID) ?: return
        Log.d(TAG, "session notification for $sessionId")
        source.removeExtra(NotificationService.EXTRA_SESSION_ID)
        setIntent(Intent(source))
        if (!GatewayUrl.isValidSessionId(sessionId)) return
        pendingSessionId = sessionId
        pluginOpenAttempts = 0
        openFallbackAttempted = false
    }

    private fun attemptOpenPendingSession() {
        val sessionId = pendingSessionId ?: return
        if (!pageLoaded || !inForeground) return
        val base = serverBaseUrl ?: return
        val current = webView.url ?: return
        val uri = Uri.parse(current)
        val baseHost = GatewayUrl.hostOf(base) ?: return
        if (uri.host != baseHost) return
        if (uri.path?.startsWith("/__gw/login") == true || uri.path?.startsWith("/__gw/pair") == true) return
        if (GatewayPrefs.cookieHeader(this).isNullOrBlank()) return
        Log.d(TAG, "opening pending session $sessionId")
        val quoted = JSONObject.quote(sessionId)
        webView.evaluateJavascript(
            "(function(){try{return !!(window.__dshGatewayOpenSession && window.__dshGatewayOpenSession($quoted));}catch(e){return false;}})()",
        ) { result ->
            if (pendingSessionId != sessionId) return@evaluateJavascript
            Log.d(TAG, "session bridge result: $result")
            if (result == "true") {
                pendingSessionId = null
                return@evaluateJavascript
            }
            pluginOpenAttempts += 1
            if (pluginOpenAttempts <= 3) {
                handler.postDelayed({ attemptOpenPendingSession() }, 450)
            } else if (!openFallbackAttempted) {
                openFallbackAttempted = true
                pendingSessionId = null
                webView.loadUrl("$base/?dsh_session=${Uri.encode(sessionId)}")
            }
        }
    }

    private fun syncWebSession() {
        val base = serverBaseUrl ?: return
        val cookie = GatewayUrl.filterGatewayCookieHeader(
            CookieManager.getInstance().getCookie("$base/"),
        )
        val previous = GatewayPrefs.cookieHeader(this) ?: ""
        if (cookie == previous) return
        if (!GatewayPrefs.saveCookie(this, cookie.ifBlank { null })) {
            Toast.makeText(this, "无法保存加密登录状态，请重试。", Toast.LENGTH_LONG).show()
            return
        }
        CookieManager.getInstance().flush()
        GatewayPrefs.setLastSeq(this, -1L)
        if (cookie.isBlank()) {
            NotificationService.stop(this)
            GatewayPrefs.setNotificationStatus(this, NotificationService.STATUS_DISABLED)
            refreshToolbar()
            return
        }
        if (previous.isBlank()) {
            Toast.makeText(this, "已登录网关；可在菜单中开启后台通知。", Toast.LENGTH_SHORT).show()
        }
        refreshToolbar()
        if (GatewayPrefs.notificationsEnabled(this)) ensureNotificationService(force = true)
    }

    private fun ensureNotificationService(force: Boolean) {
        if (!inForeground) return
        if (!GatewayPrefs.notificationsEnabled(this)) return
        if (GatewayPrefs.cookieHeader(this).isNullOrBlank()) return
        if (!hasNotificationPermission()) return
        val currentStatus = GatewayPrefs.notificationStatus(this)
        if (!force && (currentStatus == NotificationService.STATUS_AUTH_REQUIRED ||
                currentStatus == NotificationService.STATUS_UNSUPPORTED)) {
            return
        }
        try {
            if (force) NotificationService.restart(this) else NotificationService.start(this)
        } catch (error: RuntimeException) {
            Log.e(TAG, "foreground notification service could not be started", error)
            Toast.makeText(this, "系统暂时不允许启动后台通知服务。", Toast.LENGTH_SHORT).show()
        }
    }

    private fun enableNotifications() {
        if (!hasNotificationPermission()) {
            GatewayPrefs.setNotificationsEnabled(this, true)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
            return
        }
        GatewayPrefs.setNotificationsEnabled(this, true)
        GatewayPrefs.setNotificationStatus(this, NotificationService.STATUS_CONNECTING)
        refreshToolbar()
        if (GatewayPrefs.cookieHeader(this).isNullOrBlank()) {
            Toast.makeText(this, "请先登录网关，登录后会自动连接通知。", Toast.LENGTH_SHORT).show()
            return
        }
        ensureNotificationService(force = true)
    }

    private fun disableNotifications() {
        GatewayPrefs.setNotificationsEnabled(this, false)
        GatewayPrefs.setNotificationStatus(this, NotificationService.STATUS_DISABLED)
        NotificationService.stop(this)
        refreshToolbar()
    }

    private fun hasNotificationPermission(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
        return ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
    }

    private fun refreshToolbar() {
        val enabled = GatewayPrefs.notificationsEnabled(this)
        val status = GatewayPrefs.notificationStatus(this)
        val presentation = when {
            !enabled -> Triple(
                "通知未开启",
                "打开菜单即可开启后台提醒",
                R.color.status_muted,
            )
            !hasNotificationPermission() -> Triple(
                "需要通知权限",
                "允许通知后才能在后台提醒你",
                R.color.status_warning,
            )
            GatewayPrefs.cookieHeader(this).isNullOrBlank() -> Triple(
                "等待登录",
                "登录网关后会自动连接通知",
                R.color.status_warning,
            )
            status == NotificationService.STATUS_CONNECTED -> Triple(
                "通知已连接",
                "任务进度与完成提醒会实时送达",
                R.color.status_connected,
            )
            status == NotificationService.STATUS_CONNECTING -> Triple(
                "正在连接…",
                "正在同步通知服务",
                R.color.brand,
            )
            status == NotificationService.STATUS_RECONNECTING -> Triple(
                "连接重试中",
                "网络恢复后会自动重连",
                R.color.status_warning,
            )
            status == NotificationService.STATUS_AUTH_REQUIRED -> Triple(
                "登录已失效",
                "打开菜单，重新登录网关",
                R.color.status_error,
            )
            status == NotificationService.STATUS_UNSUPPORTED -> Triple(
                "网关版本过旧",
                "升级网关插件后重新连接",
                R.color.status_error,
            )
            else -> Triple(
                "通知未连接",
                "打开菜单可重试连接",
                R.color.status_muted,
            )
        }
        statusText.text = presentation.first
        val message = lastServiceMessage
        statusDetail.text = if (message.isNullOrBlank() || message == presentation.first) {
            presentation.second
        } else {
            message
        }
        statusDot.backgroundTintList = ColorStateList.valueOf(
            ContextCompat.getColor(this, presentation.third),
        )
    }

    private fun openServerFromInput() {
        val raw = serverUrlInput.text?.toString().orEmpty()
        val typedUri = runCatching { Uri.parse(raw.trim()) }.getOrNull()
        val typedPath = typedUri?.path
        if (typedUri?.scheme?.lowercase() in setOf("http", "https") &&
            (typedPath == "/__gw/pair" || typedPath == "/__gw/login")) {
            handleScannedText(raw)
            return
        }
        val base = GatewayUrl.normalizeBase(raw)
        if (base == null) {
            Toast.makeText(this, "服务器地址无效。", Toast.LENGTH_SHORT).show()
            return
        }
        if (GatewayUrl.isInsecurePublicHttp(base)) {
            Toast.makeText(this, "公网 HTTP 会明文传输登录 Cookie，建议使用 HTTPS。", Toast.LENGTH_LONG)
                .show()
        }
        hideKeyboard()
        switchServer(base)
        showWebPanel()
        webView.loadUrl("$base/")
    }

    private fun handleScannedText(raw: String) {
        val text = raw.trim()
        val base = GatewayUrl.normalizeBase(text)
        if (base == null) {
            Toast.makeText(this, "二维码不是有效的网关地址。", Toast.LENGTH_SHORT).show()
            return
        }
        if (GatewayUrl.isInsecurePublicHttp(base)) {
            Toast.makeText(this, "公网 HTTP 会明文传输登录 Cookie，建议使用 HTTPS。", Toast.LENGTH_LONG)
                .show()
        }
        hideKeyboard()
        switchServer(base)
        showWebPanel()
        webView.loadUrl(text)
    }

    private fun hideKeyboard() {
        getSystemService(InputMethodManager::class.java)
            ?.hideSoftInputFromWindow(serverUrlInput.windowToken, 0)
        serverUrlInput.clearFocus()
        rootView.requestFocus()
    }

    private fun switchServer(base: String) {
        if (base == serverBaseUrl) return
        NotificationService.stop(this)
        GatewayPrefs.saveCookie(this, null)
        GatewayPrefs.setLastSeq(this, -1L)
        GatewayPrefs.setNotificationStatus(this, NotificationService.STATUS_DISABLED)
        GatewayPrefs.setServerBaseUrl(this, base)
        serverBaseUrl = base
        pendingSessionId = null
        pageLoaded = false
        webView.stopLoading()
        webView.clearHistory()
        refreshToolbar()
    }

    private fun showWebPanel() {
        setupPanel.visibility = View.GONE
        webContainer.visibility = View.VISIBLE
    }

    private fun showSetupPanel() {
        serverUrlInput.setText(serverBaseUrl.orEmpty())
        setupCancelButton.visibility = if (serverBaseUrl == null) View.GONE else View.VISIBLE
        webContainer.visibility = View.GONE
        setupPanel.visibility = View.VISIBLE
    }

    private fun launchScanner() {
        val options = ScanOptions()
            .setDesiredBarcodeFormats(ScanOptions.QR_CODE)
            .setBeepEnabled(false)
            .setOrientationLocked(false)
            .setPrompt("扫描网关面板的配对二维码")
        scanLauncher.launch(options)
    }

    private fun showMenu() {
        val popup = PopupMenu(this, findViewById(R.id.menu_button))
        val menu = popup.menu
        val notificationsEnabled = GatewayPrefs.notificationsEnabled(this)
        if (notificationsEnabled) {
            menu.add(Menu.NONE, MENU_TOGGLE_NOTIFICATIONS, 0, "关闭后台通知")
            menu.add(Menu.NONE, MENU_RETRY_NOTIFICATIONS, 1, "重试通知连接")
        } else {
            menu.add(Menu.NONE, MENU_TOGGLE_NOTIFICATIONS, 0, "开启后台通知")
        }
        menu.add(Menu.NONE, MENU_RELOAD, 2, "刷新网页")
        menu.add(Menu.NONE, MENU_SCAN, 3, "扫码重新配对")
        menu.add(Menu.NONE, MENU_CHANGE_SERVER, 4, "更换服务器地址")
        val more = menu.addSubMenu(Menu.NONE, Menu.NONE, 5, "更多设置")
        more.add(Menu.NONE, MENU_NOTIFICATION_SETTINGS, 0, "系统通知设置")
        more.add(Menu.NONE, MENU_BATTERY_OPTIMIZATION, 1, "电池优化设置")
        more.add(Menu.NONE, MENU_CLEAR_LOGIN, 2, "清除本机登录")

        popup.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                MENU_TOGGLE_NOTIFICATIONS -> if (notificationsEnabled) disableNotifications() else enableNotifications()
                MENU_RETRY_NOTIFICATIONS -> {
                    GatewayPrefs.setNotificationStatus(this, NotificationService.STATUS_CONNECTING)
                    ensureNotificationService(force = true)
                    refreshToolbar()
                }
                MENU_RELOAD -> webView.reload()
                MENU_SCAN -> launchScanner()
                MENU_CHANGE_SERVER -> showSetupPanel()
                MENU_NOTIFICATION_SETTINGS -> openNotificationSettings()
                MENU_BATTERY_OPTIMIZATION -> openBatteryOptimizationSettings()
                MENU_CLEAR_LOGIN -> confirmClearLocalLogin()
            }
            true
        }
        popup.show()
    }

    private fun openNotificationSettings() {
        try {
            startActivity(
                Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, packageName),
            )
        } catch (error: ActivityNotFoundException) {
            Toast.makeText(this, "无法打开系统通知设置。", Toast.LENGTH_SHORT).show()
        }
    }

    private fun openBatteryOptimizationSettings() {
        val power = getSystemService(PowerManager::class.java)
        if (power?.isIgnoringBatteryOptimizations(packageName) == true) {
            Toast.makeText(this, "已在电池优化白名单中。", Toast.LENGTH_SHORT).show()
            return
        }
        try {
            startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
        } catch (error: ActivityNotFoundException) {
            Toast.makeText(this, "无法打开电池优化设置。", Toast.LENGTH_SHORT).show()
        }
    }

    private fun confirmClearLocalLogin() {
        AlertDialog.Builder(this)
            .setTitle("清除本机登录？")
            .setMessage("会清除 App 内的网关 Cookie，并停止后台通知。设备凭证如需撤销，请在网关的「安全与设置」中操作。")
            .setPositiveButton("清除") { _, _ ->
                disableNotifications()
                GatewayPrefs.saveCookie(this, null)
                GatewayPrefs.setLastSeq(this, -1L)
                CookieManager.getInstance().removeAllCookies(null)
                CookieManager.getInstance().flush()
                pendingSessionId = null
                webView.clearHistory()
                refreshToolbar()
                serverBaseUrl?.let { webView.loadUrl("$it/") }
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun openExternally(uri: Uri) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, uri))
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(this, "没有可以打开该链接的应用。", Toast.LENGTH_SHORT).show()
        }
    }
}
