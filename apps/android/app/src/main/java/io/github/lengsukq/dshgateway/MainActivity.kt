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
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.util.Log
import android.view.View
import android.view.Gravity
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.view.animation.PathInterpolator
import android.webkit.CookieManager
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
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
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.view.AccessibilityDelegateCompat
import androidx.core.view.ViewCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.Executors

class MainActivity : AppCompatActivity() {
    companion object {
        private const val TAG = "DshGatewayMain"
        private const val STATE_PENDING_SESSION = "pending_session_id"
        private const val STATE_SETUP = "showing_setup"
        private const val STATE_MANUAL = "showing_manual"
        private const val CONNECTION_PAGE = "CONNECTION"
        private const val STATE_TAB = "selected_tab"
        private const val STATE_DEVICE = "pending_device"
        private const val NEW_SESSION = "@new"
        private const val LOGIN_PATH = "/__gw/login"
        private const val PAIR_PATH = "/__gw/pair"
    }

    private val addresses by lazy { GatewayAddresses(this, connectionPanel) }
    private lateinit var rootView: FrameLayout
    private lateinit var webContainer: LinearLayout
    private lateinit var setupPanel: ScrollView
    private lateinit var webView: WebView
    private lateinit var serverUrlInput: EditText
    private lateinit var setupCancelButton: Button
    private lateinit var pageProgress: ProgressBar
    private lateinit var connectionPanel: GatewayConnectionView
    private lateinit var settingsPanel: GatewaySettingsView
    private lateinit var workbenchPanel: GatewayWorkbenchView
    private lateinit var bottomNav: GatewayBottomBar
    private var currentTab: GatewayTab? = null
    private val handler = Handler(Looper.getMainLooper())
    private val uploadExecutor = Executors.newSingleThreadExecutor()

    private var serverBaseUrl: String? = null
    private var inForeground = false
    private var pageLoaded = false
    private var pageProblem: WebProblem? = null
    private var pageProblemUrl: String? = null
    private val sessionNavigation = SessionNavigation()
    private val pendingSessionId: String? get() = sessionNavigation.pending
    private var filePathCallback: ValueCallback<Array<Uri>>? = null
    private var statusReceiverRegistered = false
    private var networkCallbackRegistered = false
    private var lastRouteSyncAtMs = 0L
    private var notificationStartFailed = false
    private var enterWorkbenchOnReady = true

    private val networkRecoveryRunnable = Runnable {
        if (!inForeground) return@Runnable
        val base = serverBaseUrl ?: return@Runnable
        syncRoutes(base, force = true)
        if (webContainer.visibility == View.VISIBLE && pageProblem == WebProblem.NETWORK) {
            recoverWebPage()
        }
    }

    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            handler.removeCallbacks(networkRecoveryRunnable)
            handler.postDelayed(networkRecoveryRunnable, 700L)
        }

        override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
            if (networkCapabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) {
                handler.removeCallbacks(networkRecoveryRunnable)
                handler.postDelayed(networkRecoveryRunnable, 700L)
            }
        }
    }

    private enum class WebProblem(val title: String, val detail: String) {
        NETWORK("无法打开网关", "检查手机网络和网关是否在线，再试一次。"),
        CERTIFICATE("无法验证网关身份", "请检查网关的 HTTPS 证书或使用正确的地址。"),
        PAIR_EXPIRED("配对码已失效", "请在电脑端网关面板刷新二维码，再用手机扫描。"),
        PAIR_UNAVAILABLE("暂时无法配对", "确认电脑上的 DSH 正在运行后，刷新二维码再扫描。"),
    }

    private val statusReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action != NotificationService.STATUS_ACTION) return
            notificationStartFailed = false
            refreshToolbar()
            if (connectionPanel.isShown) connectionPanel.renderDevices()
        }
    }

    private val downloads by lazy { DownloadCenter(this) { directoryPicker.launch(null) } }
    private val directoryPicker: androidx.activity.result.ActivityResultLauncher<Uri?> =
        registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
            if (uri != null) downloads.directory(uri)
        }

    private val scanLauncher = registerForActivityResult(ScanContract()) { result ->
        if (result.contents != null) handleScannedText(result.contents)
        else if (result.originalIntent?.getBooleanExtra(GatewayScannerActivity.EXTRA_USE_MANUAL, false) == true) {
            showSetupPanel(manual = true)
        }
    }

    private val cameraPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) openScanner() else showScanFallback("未允许使用相机。你仍可以输入地址或粘贴配对链接。")
        }

    private val notificationPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) {
                ensureNotificationService(force = false)
                refreshToolbar()
            } else {
                // Keep the user's preference; Android permission is shown separately in Settings.
                refreshToolbar()
            }
        }

    private val fileChooserLauncher =
        registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
            val callback = filePathCallback ?: return@registerForActivityResult
            filePathCallback = null
            if (uris.isEmpty()) {
                callback.onReceiveValue(null)
                return@registerForActivityResult
            }
            val owner = webView
            uploadExecutor.execute {
                try {
                    val staged = uris.map { UploadStaging.stage(this, it) }
                    handler.post {
                        if (isDestroyed || owner !== webView) callback.onReceiveValue(null)
                        else callback.onReceiveValue(staged.map { it.uri }.toTypedArray())
                    }
                } catch (error: IOException) {
                    Log.w(TAG, "selected upload could not be read", error)
                    handler.post {
                        if (owner !== webView || isDestroyed) {
                            callback.onReceiveValue(null)
                        } else {
                            Toast.makeText(this, "无法读取所选文件：${error.message ?: "请重新选择"}", Toast.LENGTH_LONG).show()
                            callback.onReceiveValue(null)
                        }
                    }
                }
            }
        }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        setContentView(R.layout.activity_main)
        bindViews()
        uploadExecutor.execute { UploadStaging.prune(this) }
        applyWindowInsets()
        configureWebView()
        setupListeners()
        registerStatusReceiver()
        registerNetworkCallback()
        if (savedInstanceState?.getString(STATE_DEVICE) == GatewayPrefs.activeId(this)) {
            savedInstanceState?.getString(STATE_PENDING_SESSION)?.let {
                sessionNavigation.replace(it)
                enterWorkbenchOnReady = false
            }
        }
        serverBaseUrl = GatewayPrefs.serverBaseUrl(this)
        handleSessionIntent(intent)
        val savedBase = serverBaseUrl
        val savedCookie = if (savedBase != null) GatewayPrefs.cookieHeader(this) else null
        savedBase?.let(::clearGatewayCookies)
        if (savedBase != null && !savedCookie.isNullOrBlank()) {
            restoreWebViewCookie(savedBase, savedCookie)
        }
        if (savedInstanceState == null || pendingSessionId != null) {
            when {
                savedBase != null && pendingSessionId == null && !savedCookie.isNullOrBlank() -> {
                    enterWorkbenchOnReady = false
                    showWorkbench()
                    syncRoutes(savedBase, force = true)
                }
                savedBase != null -> {
                    showWebPanel()
                }
                else -> showSetupPanel()
            }
        } else if (savedBase != null) {
            if (savedInstanceState.getBoolean(STATE_SETUP)) {
                showSetupPanel(
                    manual = savedInstanceState.getBoolean(STATE_MANUAL),
                    preserveInput = true,
                )
            } else {
                when (savedInstanceState.getString(STATE_TAB)) {
                    GatewayTab.WORKBENCH.name -> showWorkbench()
                    CONNECTION_PAGE -> showConnection()
                    GatewayTab.SETTINGS.name -> showSettings()
                    GatewayTab.SESSION.name -> {
                        enterWorkbenchOnReady = false
                        showWebPanel()
                    }
                    else -> {
                        if (!savedCookie.isNullOrBlank()) showWorkbench()
                        else showWebPanel()
                    }
                }
            }
        } else {
            showSetupPanel()
        }
        refreshToolbar()
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                when {
                    GatewayPrefs.isAdding(this@MainActivity) -> cancelAdding()
                    workbenchPanel.visibility == View.VISIBLE -> {
                        isEnabled = false
                        onBackPressedDispatcher.onBackPressed()
                    }
                    connectionPanel.visibility == View.VISIBLE -> showSettings()
                    settingsPanel.visibility == View.VISIBLE -> showWorkbench()
                    setupPanel.visibility == View.VISIBLE ->
                        if (findViewById<View>(R.id.manual_form).visibility == View.VISIBLE) showManualForm(false)
                        else if (serverBaseUrl != null) showConnection() else finish()
                    pageProblem != null && webView.canGoBack() -> webView.goBack()
                    webView.canGoBack() -> webView.goBack()
                    webContainer.visibility == View.VISIBLE && serverBaseUrl != null -> showWorkbench()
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
        if (serverBaseUrl != null && pendingSessionId != null) showWebPanel()
        attemptOpenPendingSession()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(STATE_PENDING_SESSION, pendingSessionId)
        outState.putBoolean(STATE_SETUP, setupPanel.visibility == View.VISIBLE)
        outState.putBoolean(STATE_MANUAL, findViewById<View>(R.id.manual_form).visibility == View.VISIBLE)
        currentTab?.let { outState.putString(STATE_TAB, if (connectionPanel.visibility == View.VISIBLE) CONNECTION_PAGE else it.name) }
        outState.putString(STATE_DEVICE, GatewayPrefs.activeId(this))
    }

    override fun onResume() {
        super.onResume()
        inForeground = true
        serverBaseUrl?.let {
            syncWebSession()
            syncRoutes(it, force = false)
        }
        if (workbenchPanel.visibility == View.VISIBLE) workbenchPanel.start()
        ensureNotificationService(force = false)
        refreshToolbar()
        attemptOpenPendingSession()
    }

    override fun onPause() {
        inForeground = false
        workbenchPanel.stop()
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
        unregisterNetworkCallback()
        addresses.stop()
        workbenchPanel.stop()
        uploadExecutor.shutdownNow()
        handler.removeCallbacksAndMessages(null)
        webView.stopLoading()
        webView.destroy()
        super.onDestroy()
    }

    private fun bindViews() {
        rootView = findViewById(R.id.root)
        webContainer = findViewById(R.id.web_container)
        webContainer.background = tideOutlineBackground(20)
        webContainer.clipToOutline = true
        setupPanel = findViewById(R.id.setup_panel)
        webView = findViewById(R.id.web_view)
        serverUrlInput = findViewById(R.id.server_url_input)
        setupCancelButton = findViewById(R.id.setup_cancel_button)
        pageProgress = findViewById(R.id.page_progress)
        ViewCompat.setAccessibilityHeading(findViewById(R.id.setup_title), true)
        ViewCompat.setAccessibilityHeading(findViewById(R.id.web_error_title), true)
        workbenchPanel = GatewayWorkbenchView(this).apply {
            visibility = View.GONE
            onOpenSession = ::openSessionFromWorkbench
            onNewSession = { openSessionFromWorkbench(NEW_SESSION) }
            onSwitchDevice = ::switchDevice
            onOpenConnection = { showConnection() }
            onUnreadChange = { count -> if (::bottomNav.isInitialized) bottomNav.setUnread(count) }
            onScrollChanged = { _, _ -> bottomNav.requestBackdropRefresh() }
        }
        rootView.addView(workbenchPanel, FrameLayout.LayoutParams(-1, -1))
        connectionPanel = GatewayConnectionView(this).apply {
            visibility = View.GONE
            onRefreshAddresses = { serverBaseUrl?.let { addresses.refresh(it, silent = false) } }
            onAutoChanged = { enabled ->
                addresses.automatic = enabled
                if (enabled) serverBaseUrl?.let { addresses.refresh(it, silent = false) }
            }
            onPickAddress = { target ->
                val base = serverBaseUrl
                if (base == null) showSetupPanel(manual = true)
                else if (target == base) showWorkbench()
                else addresses.pick(target) { connectToGateway(target, "$target/", route = true) }
            }
            onManual = { showSetupPanel(manual = true) }
            onSwitchDevice = ::switchDevice
            onRemoveDevice = ::removeDevice
            onRenameDevice = { id, name ->
                GatewayPrefs.rename(this@MainActivity, id, name)
                connectionPanel.renderDevices()
                workbenchPanel.renderDevices()
                ensureNotificationService(force = false)
            }
            onScan = ::launchScanner
            onLogin = ::showGatewayLogin
            onScrollChanged = { _, _ -> bottomNav.requestBackdropRefresh() }
        }
        rootView.addView(connectionPanel, FrameLayout.LayoutParams(-1, -1))
        addresses.onBestRoute = { best ->
            if (best != serverBaseUrl) switchRouteSmoothly(best)
        }
        connectionPanel.setAutoEnabled(addresses.automatic)
        settingsPanel = GatewaySettingsView(this).apply {
            onDownloads = { downloads.show() }
            onOpenConnection = { showConnection() }
            visibility = View.GONE
            onRefreshSession = {
                showWebPanel()
                if (pageProblem != null) recoverWebPage() else webView.reload()
            }
            onDisableNotifications = ::disableNotifications
            onSystemNotificationSettings = ::openNotificationSettings
            onBatterySettings = ::openBatteryOptimizationSettings
            onClearLogin = ::confirmClearLocalLogin
            onScrollChanged = { _, _ -> bottomNav.requestBackdropRefresh() }
        }
        rootView.addView(settingsPanel, FrameLayout.LayoutParams(-1, -1))
        bottomNav = GatewayBottomBar(this).apply {
            visibility = View.GONE
            onSelect = ::selectGatewayTab
        }
        rootView.addView(bottomNav)
        updateNavigationLayout(resources.configuration.screenWidthDp)
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        updateNavigationLayout(newConfig.screenWidthDp)
    }

    private var sideNavigation = false

    private fun updateNavigationLayout(widthDp: Int) {
        sideNavigation = widthDp >= 600
        for (id in listOf(R.id.setup_column, R.id.error_column)) {
            val column = findViewById<View>(id)
            val available = if (id == R.id.error_column) widthDp - 144 else widthDp
            column.layoutParams = column.layoutParams.apply { width = if (available >= 480) dp(480) else -1 }
        }
        bottomNav.setVertical(sideNavigation)
        bottomNav.layoutParams = if (sideNavigation) {
            FrameLayout.LayoutParams(dp(86), -2, Gravity.START or Gravity.CENTER_VERTICAL).apply {
                marginStart = dp(12)
            }
        } else {
            val gutter = if (widthDp <= 320) Tide.COMPACT_GUTTER else Tide.GUTTER
            val dockWidth = minOf(widthDp - gutter * 2, Tide.MAX_DOCK_WIDTH_DP).coerceAtLeast(200)
            FrameLayout.LayoutParams(dp(dockWidth), dp(Tide.DOCK_HEIGHT), Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
                bottomMargin = dp(Tide.DOCK_GAP)
            }
        }
        val contentInset = if (sideNavigation) dp(104) else 0
        for (panel in listOf(webContainer, workbenchPanel, settingsPanel, connectionPanel)) {
            val params = panel.layoutParams as FrameLayout.LayoutParams
            params.marginStart = contentInset
            panel.layoutParams = params
        }
        bottomNav.setBackdropSource(listOf(workbenchPanel, settingsPanel, connectionPanel).firstOrNull {
            it.visibility == View.VISIBLE
        })
        updateSessionNavigation()
    }

    private var keyboardVisible = false

    private fun updateSessionNavigation() {
        if (currentTab != GatewayTab.SESSION) return
        bottomNav.visibility = if (GatewayPrefs.isAdding(this) || (keyboardVisible && !sideNavigation)) View.GONE else View.VISIBLE
        val params = webContainer.layoutParams as FrameLayout.LayoutParams
        val margin = if (keyboardVisible || sideNavigation) 0 else dp(Tide.DOCK_HEIGHT + Tide.DOCK_GAP * 2)
        if (params.bottomMargin != margin) {
            params.bottomMargin = margin
            webContainer.layoutParams = params
        }
    }

    private fun applyWindowInsets() {
        ViewCompat.setOnApplyWindowInsetsListener(rootView) { view, insets ->
            keyboardVisible = insets.isVisible(WindowInsetsCompat.Type.ime())
            updateSessionNavigation()
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime() or
                    WindowInsetsCompat.Type.displayCutout(),
            )
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        val night = (resources.configuration.uiMode and
            android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
            android.content.res.Configuration.UI_MODE_NIGHT_YES
        WindowInsetsControllerCompat(window, window.decorView).apply {
            isAppearanceLightStatusBars = !night
            isAppearanceLightNavigationBars = !night
        }
    }

    private fun setupListeners() {
        setupCancelButton.setOnClickListener { if (GatewayPrefs.isAdding(this)) cancelAdding() else showConnection() }
        findViewById<Button>(R.id.manual_toggle).setOnClickListener {
            showManualForm(findViewById<View>(R.id.manual_form).visibility != View.VISIBLE)
        }
        findViewById<Button>(R.id.open_login_button).setOnClickListener { openServerFromInput() }
        val roleButton = object : AccessibilityDelegateCompat() {
            override fun onInitializeAccessibilityNodeInfo(
                host: View,
                info: AccessibilityNodeInfoCompat,
            ) {
                super.onInitializeAccessibilityNodeInfo(host, info)
                info.className = Button::class.java.name
            }
        }
        findViewById<View>(R.id.scan_button).apply {
            ViewCompat.setAccessibilityDelegate(this, roleButton)
            setOnClickListener { launchScanner() }
        }
        findViewById<Button>(R.id.web_retry_button).setOnClickListener { recoverWebPage() }
        findViewById<Button>(R.id.web_edit_button).setOnClickListener { showSetupPanel(manual = true) }
        findViewById<Button>(R.id.web_rescan_button).setOnClickListener { launchScanner() }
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
            setSupportZoom(true)
            builtInZoomControls = true
            displayZoomControls = false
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
                if (view !== webView) return true
                val uri = request?.url ?: return false
                val scheme = uri.scheme?.lowercase()
                if (scheme == "dshapk") {
                    val base = serverBaseUrl?.toHttpUrlOrNull()
                    val path = if (uri.isHierarchical) uri.getQueryParameter("path") else null
                    if (uri.host == "download" && request.isForMainFrame && request.hasGesture() &&
                        base != null && view?.url?.toHttpUrlOrNull()?.resolve("/") == base.resolve("/") && !path.isNullOrEmpty()) {
                        val target = base.newBuilder().encodedPath("/api/file").query(null).addQueryParameter("path",path).build()
                        downloads.offer(target.toString(),null,null,serverBaseUrl)
                    }
                    return true
                }
                val origin = serverBaseUrl?.toHttpUrlOrNull()?.resolve("/")
                if (scheme == "about" || scheme == "data" || scheme == "blob" || scheme == "javascript") {
                    return false
                }
                if ((scheme == "http" || scheme == "https") && origin != null && uri.toString().toHttpUrlOrNull()?.resolve("/") == origin) return false
                openExternally(uri)
                return true
            }

            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                if (view !== webView) return
                pageLoaded = false
                if (url != null && url == pageProblemUrl) {
                    super.onPageStarted(view, url, favicon)
                    return
                }
                pageProblemUrl = null
                renderWebProblem(null)
                super.onPageStarted(view, url, favicon)
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                if (view !== webView || pageProblem != null) return
                val origin = serverBaseUrl?.toHttpUrlOrNull()?.resolve("/")
                if (origin == null || url?.toHttpUrlOrNull()?.resolve("/") != origin) return
                run {
                    val script = assets.open("file-actions.js").bufferedReader().use { it.readText() }
                    webView.evaluateJavascript("if(location.origin+'/'===${JSONObject.quote(origin.toString())}) { $script }", null)
                }
                pageLoaded = true
                pageProgress.progress = 100
                syncWebSession()
                ensureNotificationService(force = false)
                attemptOpenPendingSession()
                val path = url?.let { Uri.parse(it).path }.orEmpty()
                if (path != LOGIN_PATH && path != PAIR_PATH &&
                    GatewayUrl.hasGatewayCredential(GatewayPrefs.cookieHeader(this@MainActivity).orEmpty())) {
                    serverBaseUrl?.let { syncRoutes(it, force = false) }
                }
                if (pendingSessionId == null && enterWorkbenchOnReady &&
                    settingsPanel.visibility != View.VISIBLE && connectionPanel.visibility != View.VISIBLE &&
                    path != LOGIN_PATH && path != PAIR_PATH &&
                    GatewayUrl.hasGatewayCredential(GatewayPrefs.cookieHeader(this@MainActivity).orEmpty())) {
                    enterWorkbenchOnReady = false
                    showWorkbench()
                }
            }

            override fun onReceivedError(
                view: WebView?,
                request: WebResourceRequest?,
                error: WebResourceError?,
            ) {
                if (view !== webView) return
                if (request?.isForMainFrame == true) {
                    renderWebProblem(
                        if (error?.errorCode == ERROR_FAILED_SSL_HANDSHAKE) WebProblem.CERTIFICATE
                        else WebProblem.NETWORK,
                    )
                }
            }

            override fun onReceivedHttpError(
                view: WebView?, request: WebResourceRequest?, response: WebResourceResponse?,
            ) {
                if (view !== webView) return
                if (request?.isForMainFrame != true) return
                val path = request.url.path
                val code = response?.statusCode ?: return
                // The gateway owns password errors and its lockout page.
                if (path == LOGIN_PATH) return
                val problem = when {
                    path == PAIR_PATH && code == 400 -> WebProblem.PAIR_EXPIRED
                    path == PAIR_PATH && code >= 500 -> WebProblem.PAIR_UNAVAILABLE
                    code >= 500 -> WebProblem.NETWORK
                    else -> null
                } ?: return
                pageProblemUrl = request.url.toString()
                renderWebProblem(problem)
            }
        }
        webView.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                if (view !== webView) return
                pageProgress.progress = newProgress
                pageProgress.visibility = if (newProgress >= 100 || pageProblem != null) View.INVISIBLE else View.VISIBLE
            }

            override fun onShowFileChooser(
                webView: WebView?,
                filePathCallback: ValueCallback<Array<Uri>>?,
                fileChooserParams: FileChooserParams?,
            ): Boolean {
                if (webView !== this@MainActivity.webView) return false
                this@MainActivity.filePathCallback?.onReceiveValue(null)
                this@MainActivity.filePathCallback = filePathCallback
                return try {
                    fileChooserLauncher.launch(UploadRequest.mimeTypes(fileChooserParams?.acceptTypes))
                    true
                } catch (error: RuntimeException) {
                    Log.w(TAG, "file chooser could not be opened", error)
                    this@MainActivity.filePathCallback = null
                    filePathCallback?.onReceiveValue(null)
                    Toast.makeText(this@MainActivity, "无法打开文件选择器", Toast.LENGTH_SHORT).show()
                    false
                }
            }
        }
        webView.setDownloadListener { url, _, disposition, mime, _ ->
            downloads.offer(url, disposition, mime, serverBaseUrl)
        }
    }

    private fun renderWebProblem(problem: WebProblem?) {
        pageProblem = problem
        val panel = findViewById<View>(R.id.web_error_panel)
        panel.visibility = if (problem == null) View.GONE else View.VISIBLE
        webView.visibility = if (problem == null) View.VISIBLE else View.INVISIBLE
        if (problem == null) return
        pageLoaded = false
        pageProgress.visibility = View.INVISIBLE
        findViewById<TextView>(R.id.web_error_title).text = problem.title
        findViewById<TextView>(R.id.web_error_message).text = problem.detail
        val pair = problem == WebProblem.PAIR_EXPIRED || problem == WebProblem.PAIR_UNAVAILABLE ||
            webView.url?.let { Uri.parse(it).path == PAIR_PATH } == true
        findViewById<Button>(R.id.web_rescan_button).visibility = if (pair) View.VISIBLE else View.GONE
        findViewById<Button>(R.id.web_retry_button).text = if (pair) "改用口令登录" else "重试"
    }

    private fun recoverWebPage() {
        val base = serverBaseUrl ?: return
        val pair = findViewById<Button>(R.id.web_rescan_button).visibility == View.VISIBLE
        pageProblemUrl = null
        renderWebProblem(null)
        showWebPanel()
        if (pair) {
            webView.loadUrl("$base$LOGIN_PATH")
            return
        }
        GatewayPrefs.cookieHeader(this)?.let { restoreWebViewCookie(base, it) }
        if (webView.url?.toHttpUrlOrNull()?.encodedPath == LOGIN_PATH) webView.loadUrl("$base/")
        else webView.reload()
    }

    private fun handleSessionIntent(intent: Intent?) {
        val source = intent ?: return
        val sessionId = source.getStringExtra(NotificationService.EXTRA_SESSION_ID) ?: return
        source.removeExtra(NotificationService.EXTRA_SESSION_ID)
        setIntent(Intent(source))
        if (!GatewayUrl.isValidSessionId(sessionId)) return
        val id = source.getStringExtra(NotificationService.EXTRA_DEVICE_ID)
        if (id == null || GatewayPrefs.devices(this).none { it.id == id }) {
            Toast.makeText(this, "通知来源已失效，请从工作台打开会话。", Toast.LENGTH_LONG).show()
            return
        }
        if (id != GatewayPrefs.activeId(this) && !activateDevice(id)) return
        queueNavigation(sessionId)
    }

    private fun queueNavigation(target: String?) {
        sessionNavigation.replace(target)
        enterWorkbenchOnReady = false
    }

    private fun attemptOpenPendingSession() {
        if (!pageLoaded || !inForeground || currentTab != GatewayTab.SESSION) return
        val base = serverBaseUrl ?: return
        val current = webView.url?.toHttpUrlOrNull() ?: return
        if (current.resolve("/") != base.toHttpUrlOrNull()?.resolve("/")) return
        if (current.encodedPath in setOf(LOGIN_PATH, PAIR_PATH)) return
        if (GatewayPrefs.cookieHeader(this).isNullOrBlank()) return
        val attempt = sessionNavigation.next() ?: return
        val call = if (attempt.target == NEW_SESSION) "window.__dshGatewayStartSession()"
            else "window.__dshGatewayOpenSession(${JSONObject.quote(attempt.target)})"
        val origin = JSONObject.quote(current.resolve("/").toString())
        webView.evaluateJavascript(
            "(function(){try{return location.origin+'/'===$origin && !!$call;}catch(e){return false;}})()",
        ) { result ->
            if (isDestroyed) return@evaluateJavascript
            when (sessionNavigation.complete(attempt, result == "true")) {
                SessionAttemptResult.ACCEPTED, SessionAttemptResult.IGNORED -> Unit
                SessionAttemptResult.RETRY -> handler.postDelayed({
                    if (sessionNavigation.isCurrent(attempt)) attemptOpenPendingSession()
                }, 450)
                SessionAttemptResult.FALLBACK -> {
                    if (attempt.target == NEW_SESSION) {
                        Toast.makeText(this, "无法快捷新建，请在会话页手动新建，或更新电脑端网关插件。", Toast.LENGTH_LONG).show()
                    } else webView.loadUrl("$base/?dsh_session=${Uri.encode(attempt.target)}")
                }
            }
        }
    }

    private fun syncWebSession() {
        val base = serverBaseUrl ?: return
        val current = webView.url?.toHttpUrlOrNull() ?: return
        if (!pageLoaded || current.resolve("/") != base.toHttpUrlOrNull()?.resolve("/")) return
        if (current.encodedPath == LOGIN_PATH || current.encodedPath == PAIR_PATH) return
        val cookie = GatewayUrl.filterGatewayCookieHeader(
            CookieManager.getInstance().getCookie("$base/"),
        )
        val previous = GatewayPrefs.cookieHeader(this) ?: ""
        if (cookie.isBlank()) {
            if (previous.isNotBlank()) restoreWebViewCookie(base, previous)
            return
        }
        if (cookie == previous) return
        val adding = GatewayPrefs.isAdding(this)
        if (!GatewayPrefs.saveCookie(this, cookie)) {
            Toast.makeText(this, "无法保存加密登录状态，请重试。", Toast.LENGTH_LONG).show()
            return
        }
        CookieManager.getInstance().flush()
        lastRouteSyncAtMs = 0L
        if (adding) updateSessionNavigation()
        refreshToolbar()
        if (GatewayPrefs.notificationsEnabled(this)) ensureNotificationService(force = true)
    }

    private fun restoreWebViewCookie(base: String, cookieHeader: String) {
        val manager = CookieManager.getInstance()
        val secure = base.startsWith("https://")
        for (part in cookieHeader.split(';')) {
            val item = part.trim()
            if (item.isEmpty()) continue
            val attrs = buildString {
                append(item).append("; Path=/; HttpOnly; SameSite=Lax")
                if (secure) append("; Secure")
            }
            manager.setCookie("$base/", attrs)
        }
        manager.flush()
    }

    private fun syncRoutes(base: String, force: Boolean) {
        if (GatewayPrefs.isAdding(this)) return
        val now = android.os.SystemClock.elapsedRealtime()
        if (!force && lastRouteSyncAtMs != 0L && now - lastRouteSyncAtMs < 20_000L) return
        if (connectionPanel.visibility == View.VISIBLE) return
        lastRouteSyncAtMs = now
        addresses.refresh(base, silent = true)
    }

    private fun registerNetworkCallback() {
        if (networkCallbackRegistered) return
        val cm = getSystemService(ConnectivityManager::class.java) ?: return
        try {
            val request = NetworkRequest.Builder()
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .build()
            cm.registerNetworkCallback(request, networkCallback)
            networkCallbackRegistered = true
        } catch (error: RuntimeException) {
            Log.w(TAG, "could not register network callback", error)
        }
    }

    private fun unregisterNetworkCallback() {
        if (!networkCallbackRegistered) return
        val cm = getSystemService(ConnectivityManager::class.java) ?: return
        try {
            cm.unregisterNetworkCallback(networkCallback)
        } catch (_: IllegalArgumentException) {
        } finally {
            networkCallbackRegistered = false
        }
    }

    private fun ensureNotificationService(force: Boolean) {
        if (!inForeground) return
        if (!hasNotificationPermission() || GatewayPrefs.devices(this).none { GatewayPrefs.notificationsEnabled(this, it.id) }) {
            NotificationService.stop(this)
            return
        }
        try {
            if (force) NotificationService.restart(this) else NotificationService.start(this)
            notificationStartFailed = false
        } catch (error: RuntimeException) {
            Log.e(TAG, "foreground notification service could not be started", error)
            notificationStartFailed = true
            refreshToolbar()
        }
    }

    private fun offerNotifications() {
        GatewayPrefs.markNotificationInvitationSeen(this)
        TideConfirmDialog(
            this,
            heading = "接收会话提醒？",
            message = "会话需要你处理或结束时，手机会提醒你。开启后会显示一条后台运行通知。",
            confirmLabel = "开启通知",
            onConfirm = ::enableNotifications,
        ).show()
    }

    private fun enableNotifications() {
        GatewayPrefs.setNotificationsEnabled(this, true)
        if (hasNotificationPermission()) {
            retryNotifications()
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            openNotificationSettings()
        }
        refreshToolbar()
    }

    private fun retryNotifications() {
        if (GatewayPrefs.cookieHeader(this).isNullOrBlank() || !hasNotificationPermission()) return
        notificationStartFailed = false
        GatewayPrefs.setNotificationStatus(this, NotificationService.STATUS_CONNECTING)
        ensureNotificationService(force = true)
        refreshToolbar()
    }

    private fun disableNotifications() {
        GatewayPrefs.setNotificationsEnabled(this, false)
        GatewayPrefs.setNotificationStatus(this, NotificationService.STATUS_DISABLED)
        notificationStartFailed = false
        ensureNotificationService(force = false)
        refreshToolbar()
    }

    private fun hasNotificationPermission(): Boolean = NotificationManagerCompat.from(this).areNotificationsEnabled()

    private fun notificationPresentation(): NotificationPresentation {
        val enabled = GatewayPrefs.notificationsEnabled(this)
        val status = GatewayPrefs.notificationStatus(this)
        return when {
            status == NotificationService.STATUS_AUTH_REQUIRED -> NotificationPresentation(
                "登录已失效", "重新登录或重新配对，才能继续接收提醒。", R.color.status_error,
                "重新登录", ::showGatewayLogin,
            )
            !enabled -> NotificationPresentation(
                "通知未开启", "要在离开 App 后收到会话提醒，请开启通知。", R.color.status_muted,
                "开启后台通知", ::enableNotifications,
            )
            !hasNotificationPermission() -> NotificationPresentation(
                "需要通知权限", "系统不允许显示通知。你仍可以正常使用会话。", R.color.status_warning,
                "打开系统通知设置", ::openNotificationSettings,
            )
            GatewayPrefs.cookieHeader(this).isNullOrBlank() -> NotificationPresentation(
                "等待登录", "登录网关后会连接通知服务。", R.color.status_warning,
                "打开网关登录", ::showGatewayLogin,
            )
            notificationStartFailed -> NotificationPresentation(
                "通知未启动", "系统暂时无法启动后台服务。请留在 App 内重试。", R.color.status_error,
                "重试通知连接", ::retryNotifications,
            )
            status == NotificationService.STATUS_CONNECTED -> NotificationPresentation(
                "通知已连接", "会话需要处理或结束时，你会收到提醒。", R.color.status_connected,
            )
            status == NotificationService.STATUS_CONNECTING -> NotificationPresentation(
                "通知连接中", "正在连接网关的通知服务。", R.color.brand,
            )
            status == NotificationService.STATUS_RECONNECTING -> NotificationPresentation(
                "通知重连中", "网络恢复后会自动重连，不影响继续使用已打开的页面。", R.color.status_warning,
                "立即重试", ::retryNotifications,
            )
            status == NotificationService.STATUS_UNSUPPORTED -> NotificationPresentation(
                "网关不支持通知", "在电脑端更新网关插件，再重试连接。", R.color.status_error,
                "重试通知连接", ::retryNotifications,
            )
            else -> NotificationPresentation(
                "通知未连接", "后台提醒未连接，可以手动重试。", R.color.status_muted,
                "重试通知连接", ::retryNotifications,
            )
        }
    }

    private fun refreshToolbar() {
        val presentation = notificationPresentation()
        val gateway = GatewayPrefs.devices(this).firstOrNull { it.id == GatewayPrefs.activeId(this) }?.name
            ?: serverBaseUrl?.substringAfter("://").orEmpty()
        settingsPanel.render(gateway, presentation, GatewayPrefs.notificationsEnabled(this))
    }

    private fun openServerFromInput() {
        val raw = serverUrlInput.text?.toString().orEmpty().trim()
        val base = GatewayUrl.normalizeBase(raw)
        if (base == null) {
            showSetupError(if (raw.isEmpty()) "请输入网关地址或粘贴配对链接。" else "网关地址无效，请检查域名、端口和协议。")
            serverUrlInput.requestFocus()
            return
        }
        val path = Uri.parse(raw).path
        val target = if (path == PAIR_PATH || path == LOGIN_PATH) raw else "$base/"
        val origin = serverBaseUrl
        if (path != PAIR_PATH && origin != null && origin != base && addresses.knownRoute(origin, base)) {
            addresses.pick(base, ::showSetupError) { connectToGateway(base, "$base/", route = true) }
        } else connectToGateway(base, target)
    }

    private fun handleScannedText(raw: String) {
        val text = raw.trim()
        val base = GatewayUrl.normalizeBase(text)
        if (base == null || Uri.parse(text).scheme?.lowercase() !in setOf("http", "https")) {
            showScanFallback("这不是网关配对码。请扫描电脑端网关面板中的二维码，或输入地址。")
            return
        }
        connectToGateway(base, text)
    }

    private fun connectToGateway(base: String, target: String, route: Boolean = false) {
        fun connect() {
            hideKeyboard()
            pageProblemUrl = null
            renderWebProblem(null)
            if (route) switchServer(base) else {
                val existing = GatewayPrefs.devices(this).firstOrNull { it.base == base }
                if (existing != null && target == "$base/") {
                    switchDevice(existing.id)
                    return
                }
                if (GatewayPrefs.isAdding(this)) GatewayPrefs.cancelAdd(this)
                GatewayPrefs.beginAdd(this, base)
                resetDevicePage()
            }
            enterWorkbenchOnReady = true
            showWebPanel(target)
        }
        if (!GatewayUrl.isInsecurePublicHttp(base)) {
            connect()
            return
        }
        TideConfirmDialog(
            this,
            heading = "此网关未使用 HTTPS",
            message = "连接 $base 时，登录凭证可能在网络中被读取。建议返回并使用 HTTPS 地址。",
            confirmLabel = "仍然连接",
            onConfirm = ::connect,
        ).show()
    }

    private fun hideKeyboard() {
        getSystemService(InputMethodManager::class.java)
            ?.hideSoftInputFromWindow(serverUrlInput.windowToken, 0)
        serverUrlInput.clearFocus()
        rootView.requestFocus()
    }

    private fun clearGatewayCookies(base: String) {
        // WebView shares cookies across ports and a plain-text cookie cannot overwrite a Secure
        // one, so expire both schemes for this host before restoring the selected device.
        val manager = CookieManager.getInstance()
        val url = base.toHttpUrlOrNull() ?: return
        for (scheme in listOf("http", "https")) {
            val secure = if (scheme == "https") "; Secure" else ""
            val origin = url.newBuilder().scheme(scheme)
                .port(if (scheme == "https") 443 else 80)
                .encodedPath("/").query(null).fragment(null).build().toString()
            val names = manager.getCookie(origin).orEmpty().split(';')
                .map { it.substringBefore('=').trim() }
                .filter { it.isNotBlank() }
                .toSet() + listOf("gw_session", "gw_device")
            for (name in names) {
                manager.setCookie(origin, "$name=; Max-Age=0; Path=/; HttpOnly$secure")
            }
        }
    }

    private fun resetDevicePage() {
        addresses.stop()
        workbenchPanel.stop()
        lastRouteSyncAtMs = 0L
        queueNavigation(null)
        filePathCallback?.onReceiveValue(null)
        filePathCallback = null
        pageLoaded = false
        pageProblemUrl = null
        val previous = webView
        val parent = previous.parent as FrameLayout
        val index = parent.indexOfChild(previous)
        previous.stopLoading()
        parent.removeView(previous)
        webView = WebView(this).apply {
            id = R.id.web_view
            setBackgroundResource(R.color.surface)
        }
        parent.addView(webView, index, FrameLayout.LayoutParams(-1, -1))
        previous.destroy()
        configureWebView()
        renderWebProblem(null)
        serverBaseUrl?.let(::clearGatewayCookies)
        serverBaseUrl = GatewayPrefs.serverBaseUrl(this)
        serverBaseUrl?.let { base ->
            clearGatewayCookies(base)
            GatewayPrefs.cookieHeader(this)?.let { restoreWebViewCookie(base, it) }
        }
        workbenchPanel.renderDevices()
        connectionPanel.renderDevices()
        refreshToolbar()
        ensureNotificationService(force = false)
    }

    private fun activateDevice(id: String): Boolean {
        if (GatewayPrefs.isAdding(this)) GatewayPrefs.cancelAdd(this)
        if (!GatewayPrefs.select(this, id)) return false
        resetDevicePage()
        return true
    }

    private fun switchDevice(id: String) {
        val fromConnections = connectionPanel.isShown
        if (id != GatewayPrefs.activeId(this) && !activateDevice(id)) return
        if (fromConnections) {
            showConnection()
            return
        }
        showWorkbench()
        serverBaseUrl?.let { syncRoutes(it, force = true) }
    }

    private fun cancelAdding() {
        GatewayPrefs.cancelAdd(this)
        resetDevicePage()
        if (serverBaseUrl == null) showSetupPanel() else showConnection()
    }

    private fun removeDevice(id: String) {
        val current = id == GatewayPrefs.activeId(this)
        val bases = GatewayPrefs.bases(this, id)
        GatewayPrefs.remove(this, id)
        bases.forEach { base ->
            clearGatewayCookies(base)
            android.webkit.WebStorage.getInstance().deleteOrigin(base)
        }
        if (current) {
            resetDevicePage()
            if (serverBaseUrl == null) showSetupPanel() else showConnection()
        } else {
            serverBaseUrl?.let { base -> GatewayPrefs.cookieHeader(this)?.let { restoreWebViewCookie(base, it) } }
            connectionPanel.renderDevices()
            ensureNotificationService(force = false)
        }
    }

    private fun switchServer(base: String) {
        if (base == serverBaseUrl) return
        val pending = pendingSessionId
        GatewayPrefs.setServerBaseUrl(this, base)
        resetDevicePage()
        if (pending != null) queueNavigation(pending)
    }

    private fun switchRouteSmoothly(best: String) {
        if (best == serverBaseUrl) return
        if (sessionNavigation.isBusy || GatewayPrefs.isAdding(this)) return
        switchServer(best)
        if (workbenchPanel.visibility == View.VISIBLE) {
            workbenchPanel.stop()
            workbenchPanel.start()
        }
        if (connectionPanel.visibility == View.VISIBLE) {
            connectionPanel.showMessage("已自动切换到延迟最低的地址：${best.substringAfter("://")}")
            addresses.refresh(best, silent = true)
        }
        if (webContainer.visibility == View.VISIBLE || pageProblem == WebProblem.NETWORK || webView.url != null) {
            pageProblemUrl = null
            renderWebProblem(null)
            webView.loadUrl("$best/")
        }
    }

    private fun showWebPanel(target: String? = null) {
        workbenchPanel.stop()
        connectionPanel.visibility = View.GONE
        settingsPanel.visibility = View.GONE
        setupPanel.visibility = View.GONE
        workbenchPanel.visibility = View.GONE
        webContainer.visibility = View.VISIBLE
        bottomNav.visibility = View.VISIBLE
        bottomNav.select(GatewayTab.SESSION)
        currentTab = GatewayTab.SESSION
        updateSessionNavigation()
        bottomNav.setBackdropSource(null)
        revealPage(webContainer)
        val base = serverBaseUrl
        if (target != null) webView.loadUrl(target)
        else if (base != null && webView.url == null) {
            GatewayPrefs.cookieHeader(this)?.let { restoreWebViewCookie(base, it) }
            webView.loadUrl("$base/")
        }
    }

    private fun showWorkbench() {
        if (serverBaseUrl == null) {
            showSetupPanel()
            return
        }
        connectionPanel.visibility = View.GONE
        settingsPanel.visibility = View.GONE
        setupPanel.visibility = View.GONE
        webContainer.visibility = View.GONE
        queueNavigation(null)
        workbenchPanel.visibility = View.VISIBLE
        bottomNav.visibility = View.VISIBLE
        bottomNav.select(GatewayTab.WORKBENCH)
        currentTab = GatewayTab.WORKBENCH
        bottomNav.setBackdropSource(workbenchPanel)
        revealPage(workbenchPanel)
        workbenchPanel.start()
    }

    private fun selectGatewayTab(tab: GatewayTab) {
        when (tab) {
            GatewayTab.WORKBENCH -> showWorkbench()
            GatewayTab.SESSION -> {
                enterWorkbenchOnReady = false
                showWebPanel()
            }
            GatewayTab.SETTINGS -> showSettings()
        }
    }

    private fun openSessionFromWorkbench(sessionId: String) {
        if (sessionId != NEW_SESSION && !GatewayUrl.isValidSessionId(sessionId)) return
        if (serverBaseUrl == null || pendingSessionId == sessionId) return
        queueNavigation(sessionId)
        showWebPanel()
        attemptOpenPendingSession()
    }

    private fun showSetupPanel(manual: Boolean = false, preserveInput: Boolean = false) {
        if (!preserveInput) serverUrlInput.setText(if (connectionPanel.isShown) "" else serverBaseUrl.orEmpty())
        setupCancelButton.visibility = if (serverBaseUrl == null) View.GONE else View.VISIBLE
        webContainer.visibility = View.GONE
        workbenchPanel.stop()
        workbenchPanel.visibility = View.GONE
        bottomNav.visibility = View.GONE
        addresses.stop()
        connectionPanel.visibility = View.GONE
        settingsPanel.visibility = View.GONE
        setupPanel.visibility = View.VISIBLE
        currentTab = null
        showManualForm(manual)
    }

    private fun showManualForm(visible: Boolean) {
        findViewById<View>(R.id.manual_form).visibility = if (visible) View.VISIBLE else View.GONE
        findViewById<Button>(R.id.manual_toggle).run {
            setText(if (visible) R.string.manual_address_hide else R.string.manual_address_show)
            ViewCompat.setStateDescription(this, if (visible) "已展开" else "已收起")
        }
        showSetupError(null)
        if (!visible) hideKeyboard()
    }

    private fun showSetupError(message: String?) {
        findViewById<TextView>(R.id.setup_error).apply {
            text = message
            visibility = if (message == null) View.GONE else View.VISIBLE
        }
    }

    private fun showScanFallback(message: String) {
        showSetupPanel(manual = true)
        showSetupError(message)
    }

    private fun launchScanner() {
        if (!packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)) {
            showScanFallback("设备没有可用相机。你仍可以输入地址或粘贴配对链接。")
        } else if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            openScanner()
        } else {
            cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    private fun openScanner() {
        scanLauncher.launch(ScanOptions().setCaptureActivity(GatewayScannerActivity::class.java)
            .setDesiredBarcodeFormats(ScanOptions.QR_CODE).setBeepEnabled(false).setOrientationLocked(false))
    }

    private fun showConnection() {
        val base = serverBaseUrl ?: return
        enterWorkbenchOnReady = false
        workbenchPanel.stop()
        webContainer.visibility = View.GONE
        setupPanel.visibility = View.GONE
        workbenchPanel.visibility = View.GONE
        settingsPanel.visibility = View.GONE
        connectionPanel.visibility = View.VISIBLE
        connectionPanel.renderDevices()
        connectionPanel.setAutoEnabled(addresses.automatic)
        bottomNav.visibility = View.VISIBLE
        bottomNav.select(GatewayTab.SETTINGS)
        currentTab = GatewayTab.SETTINGS
        bottomNav.setBackdropSource(connectionPanel)
        revealPage(connectionPanel)
        addresses.refresh(base, silent = false)
        refreshToolbar()
    }

    private fun showSettings() {
        if (serverBaseUrl == null) {
            showSetupPanel()
            return
        }
        enterWorkbenchOnReady = false
        workbenchPanel.stop()
        webContainer.visibility = View.GONE
        setupPanel.visibility = View.GONE
        workbenchPanel.visibility = View.GONE
        connectionPanel.visibility = View.GONE
        settingsPanel.visibility = View.VISIBLE
        bottomNav.visibility = View.VISIBLE
        bottomNav.select(GatewayTab.SETTINGS)
        currentTab = GatewayTab.SETTINGS
        bottomNav.setBackdropSource(settingsPanel)
        revealPage(settingsPanel)
        refreshToolbar()
    }

    private fun revealPage(view: View) {
        view.animate().cancel()
        if (!Tide.motionEnabled()) {
            view.alpha = 1f
            view.translationY = 0f
            return
        }
        view.alpha = 0f
        view.translationY = dp(8).toFloat()
        view.animate()
            .alpha(1f)
            .translationY(0f)
            .setDuration(Tide.MOTION_STANDARD)
            .setInterpolator(PathInterpolator(0.2f, 0.8f, 0.2f, 1f))
            .start()
    }

    private fun showGatewayLogin() {
        val base = serverBaseUrl ?: return
        enterWorkbenchOnReady = false
        showWebPanel("$base$LOGIN_PATH")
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
        TideConfirmDialog(
            this,
            heading = "清除本机登录？",
            message = "只退出当前设备的登录，并关闭它的后台通知。此操作不会撤销电脑端的设备凭证。",
            confirmLabel = "清除",
            destructive = true,
            onConfirm = {
                addresses.clear()
                disableNotifications()
                GatewayPrefs.clearLogins(this)
                GatewayPrefs.setLastSeq(this, -1L)
                resetDevicePage()
                showGatewayLogin()
            },
        ).show()
    }

    private fun openExternally(uri: Uri) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, uri))
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(this, "没有可以打开该链接的应用。", Toast.LENGTH_SHORT).show()
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
