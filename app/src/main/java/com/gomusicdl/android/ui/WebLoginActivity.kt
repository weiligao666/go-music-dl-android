package com.gomusicdl.android.ui

import android.annotation.SuppressLint
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.os.Message
import android.webkit.CookieManager
import android.webkit.DownloadListener
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.DesktopWindows
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.gomusicdl.android.GoMusicApp
import com.gomusicdl.android.auth.CapturedCookieResult
import com.gomusicdl.android.auth.WebLoginCatalog
import com.gomusicdl.android.auth.WebLoginSpec
import com.gomusicdl.android.auth.WebNavigationAction
import com.gomusicdl.android.model.MusicSource
import com.gomusicdl.android.ui.theme.GoMusicSystemBars
import com.gomusicdl.android.ui.theme.GoMusicTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Mobile-first in-app WebView login screen.
 *
 * Loads the official login page for the chosen [MusicSource], allows SMS/password/QQ/WeChat
 * quick authorization inside or via external auth app intents, blocks hijack redirects to
 * music-player apps/app-stores, and automatically extracts & returns cookies (including HttpOnly)
 * via [CookieManager] as soon as login succeeds.
 */
class WebLoginActivity : ComponentActivity() {

    private var mainWebView: WebView? = null
    private var popupWebView: WebView? = null
    private var resumeCheckTrigger: (() -> Unit)? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val sourceId = intent.getStringExtra(EXTRA_SOURCE_ID)
        val source = MusicSource.fromId(sourceId)
        if (source == null || source == MusicSource.LOCAL) {
            setResult(Activity.RESULT_CANCELED)
            finish()
            return
        }
        val spec = WebLoginCatalog.specFor(source)
        val app = application as? GoMusicApp
        val themeMode = app?.repository?.settings?.value?.themeMode ?: com.gomusicdl.android.model.ThemeMode.SYSTEM

        setContent {
            GoMusicTheme(themeMode = themeMode) {
                GoMusicSystemBars(window, splashVisible = false)
                WebLoginScreen(
                    spec = spec,
                    onBindMainWebView = { mainWebView = it },
                    onBindPopupWebView = { popupWebView = it },
                    onBindResumeCheck = { resumeCheckTrigger = it },
                    onLaunchExternalAuth = { rawUrl -> launchExternalAuthUrl(rawUrl) },
                    onSuccess = { cookieHeader ->
                        setResult(
                            Activity.RESULT_OK,
                            Intent().apply {
                                putExtra(EXTRA_SOURCE_ID, source.id)
                                putExtra(EXTRA_COOKIE, cookieHeader)
                            },
                        )
                        finish()
                    },
                    onCancel = {
                        setResult(Activity.RESULT_CANCELED)
                        finish()
                    },
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        mainWebView?.onResume()
        popupWebView?.onResume()
        CookieManager.getInstance().flush()
        resumeCheckTrigger?.invoke()
    }

    override fun onPause() {
        CookieManager.getInstance().flush()
        popupWebView?.onPause()
        mainWebView?.onPause()
        super.onPause()
    }

    override fun onDestroy() {
        resumeCheckTrigger = null
        destroyWebViewSafely(popupWebView)
        popupWebView = null
        destroyWebViewSafely(mainWebView)
        mainWebView = null
        super.onDestroy()
    }

    private fun destroyWebViewSafely(wv: WebView?) {
        if (wv == null) return
        runCatching {
            wv.stopLoading()
            wv.webChromeClient = null
            wv.webViewClient = WebViewClient()
            wv.removeAllViews()
            wv.destroy()
        }
    }

    private fun launchExternalAuthUrl(rawUrl: String): Boolean {
        val intent = runCatching {
            if (rawUrl.startsWith("intent:", ignoreCase = true)) {
                Intent.parseUri(rawUrl, Intent.URI_INTENT_SCHEME).apply {
                    addCategory(Intent.CATEGORY_BROWSABLE)
                    component = null
                    selector = null
                }
            } else {
                Intent(Intent.ACTION_VIEW, Uri.parse(rawUrl))
            }
        }.getOrNull() ?: return false

        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            startActivity(intent)
            true
        } catch (_: ActivityNotFoundException) {
            false
        } catch (_: SecurityException) {
            false
        }
    }

    companion object {
        const val EXTRA_SOURCE_ID = "extra_source_id"
        const val EXTRA_COOKIE = "extra_cookie"

        fun intent(context: Context, source: MusicSource): Intent =
            Intent(context, WebLoginActivity::class.java).apply {
                putExtra(EXTRA_SOURCE_ID, source.id)
            }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun WebLoginScreen(
    spec: WebLoginSpec,
    onBindMainWebView: (WebView?) -> Unit,
    onBindPopupWebView: (WebView?) -> Unit,
    onBindResumeCheck: ((() -> Unit)?) -> Unit,
    onLaunchExternalAuth: (String) -> Boolean,
    onSuccess: (String) -> Unit,
    onCancel: () -> Unit,
) {
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    var useDesktopUa by remember { mutableStateOf(spec.preferDesktopUa) }
    var currentUrl by remember { mutableStateOf(spec.loginUrl) }
    var loadProgress by remember { mutableIntStateOf(0) }
    var canGoBack by remember { mutableStateOf(false) }
    var canGoForward by remember { mutableStateOf(false) }
    var capturedSuccess by remember { mutableStateOf(false) }
    var pendingManualConfirm by remember { mutableStateOf<CapturedCookieResult?>(null) }

    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var popupWebViewRef by remember { mutableStateOf<WebView?>(null) }

    fun showTip(msg: String) {
        scope.launch {
            snackbarHostState.currentSnackbarData?.dismiss()
            snackbarHostState.showSnackbar(msg)
        }
    }

    fun collectCurrentCookies(): CapturedCookieResult {
        val cm = CookieManager.getInstance()
        cm.flush()
        val urls = buildList {
            addAll(spec.cookieUrls)
            if (currentUrl.startsWith("http", ignoreCase = true)) add(currentUrl)
            popupWebViewRef?.url?.takeIf { it.startsWith("http", ignoreCase = true) }?.let { add(it) }
        }.distinct()
        val rawHeaders = urls.map { u -> runCatching { cm.getCookie(u) }.getOrNull() }
        return WebLoginCatalog.evaluateCookies(spec.source, rawHeaders)
    }

    fun tryAutoCapture() {
        if (capturedSuccess) return
        val result = collectCurrentCookies()
        if (result.isAuthenticated && result.cookieHeader.isNotBlank()) {
            capturedSuccess = true
            scope.launch {
                delay(350L)
                onSuccess(result.cookieHeader)
            }
        }
    }

    fun clearSessionAndLoad(targetUrl: String, desktop: Boolean = useDesktopUa) {
        capturedSuccess = false
        popupWebViewRef?.let { popup ->
            onBindPopupWebView(null)
            popupWebViewRef = null
            runCatching { popup.destroy() }
        }
        val cm = CookieManager.getInstance()
        cm.removeAllCookies {
            cm.flush()
            runCatching { WebStorage.getInstance().deleteAllData() }
            webViewRef?.post {
                webViewRef?.settings?.userAgentString =
                    if (desktop) WebLoginCatalog.DESKTOP_CHROME_UA else WebLoginCatalog.MOBILE_CHROME_UA
                currentUrl = targetUrl
                webViewRef?.loadUrl(targetUrl)
            }
        }
    }

    fun handleManualExtract() {
        val result = collectCurrentCookies()
        if (result.cookieHeader.isBlank()) {
            showTip("暂未检测到任何网页凭证，请先完成登录")
            return
        }
        if (result.isAuthenticated) {
            capturedSuccess = true
            onSuccess(result.cookieHeader)
        } else {
            pendingManualConfirm = result
        }
    }

    DisposableEffect(Unit) {
        onBindResumeCheck { tryAutoCapture() }
        onDispose {
            onBindResumeCheck(null)
            onBindPopupWebView(null)
            onBindMainWebView(null)
        }
    }

    // Periodic lightweight check catches SPA AJAX/fetch logins that do not trigger full page reloads
    LaunchedEffect(Unit) {
        while (!capturedSuccess) {
            delay(1200L)
            tryAutoCapture()
        }
    }

    BackHandler {
        when {
            popupWebViewRef != null -> {
                val popup = popupWebViewRef
                if (popup?.canGoBack() == true) {
                    popup.goBack()
                } else {
                    popupWebViewRef = null
                    onBindPopupWebView(null)
                    runCatching { popup?.destroy() }
                }
            }
            webViewRef?.canGoBack() == true -> webViewRef?.goBack()
            else -> onCancel()
        }
    }

    pendingManualConfirm?.let { candidate ->
        AlertDialog(
            onDismissRequest = { pendingManualConfirm = null },
            title = { Text("确认提取当前凭证？") },
            text = {
                Text(
                    "暂未检测到 ${spec.source.displayName} 的标准登录标识（${spec.authKeyDescription}）。" +
                        "如果你确认页面已登录成功，可以点「仍然保存」；否则建议继续在网页完成登录。",
                    style = MaterialTheme.typography.bodyMedium,
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingManualConfirm = null
                        capturedSuccess = true
                        onSuccess(candidate.cookieHeader)
                    },
                ) { Text("仍然保存") }
            },
            dismissButton = {
                TextButton(onClick = { pendingManualConfirm = null }) { Text("继续登录") }
            },
        )
    }

    val currentHost = remember(currentUrl) {
        runCatching { Uri.parse(currentUrl).host.orEmpty() }.getOrDefault("")
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            Column {
                TopAppBar(
                    navigationIcon = {
                        IconButton(onClick = onCancel) {
                            Icon(Icons.Default.Close, contentDescription = "关闭")
                        }
                    },
                    title = {
                        Column {
                            Text(
                                text = "${spec.source.displayName} 网页登录",
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                            if (currentHost.isNotBlank()) {
                                Text(
                                    text = currentHost + if (useDesktopUa) " · 电脑版" else " · 手机版",
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    },
                    actions = {
                        IconButton(
                            onClick = {
                                val nextDesktop = !useDesktopUa
                                useDesktopUa = nextDesktop
                                webViewRef?.let { wv ->
                                    wv.settings.userAgentString =
                                        if (nextDesktop) WebLoginCatalog.DESKTOP_CHROME_UA else WebLoginCatalog.MOBILE_CHROME_UA
                                    wv.reload()
                                }
                                showTip(if (nextDesktop) "已切换为电脑版网页" else "已切换为手机版网页")
                            },
                        ) {
                            Icon(
                                imageVector = if (useDesktopUa) Icons.Default.PhoneAndroid else Icons.Default.DesktopWindows,
                                contentDescription = "切换手机版或电脑版",
                            )
                        }
                        IconButton(onClick = { webViewRef?.reload() }) {
                            Icon(Icons.Default.Refresh, contentDescription = "刷新")
                        }
                        IconButton(
                            onClick = {
                                clearSessionAndLoad(spec.loginUrl, useDesktopUa)
                                showTip("已清除当前登录页缓存并重新加载")
                            },
                        ) {
                            Icon(Icons.Default.DeleteSweep, contentDescription = "清除缓存并重试")
                        }
                    },
                )
                if (loadProgress in 1..99) {
                    LinearProgressIndicator(
                        progress = { loadProgress / 100f },
                        modifier = Modifier.fillMaxWidth().height(2.dp),
                    )
                }
                // Slim status / hint banner
                Surface(
                    color = if (capturedSuccess) {
                        Color(0xFF16A34A).copy(alpha = 0.14f)
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerHigh
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = if (capturedSuccess) "✓ 已检测到登录成功，正在自动保存..." else spec.loginHint,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (capturedSuccess) Color(0xFF15803D) else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (!capturedSuccess && spec.alternateUrl.isNotBlank() && spec.alternateLabel.isNotBlank()) {
                            TextButton(
                                onClick = {
                                    val loadAlt = currentUrl != spec.alternateUrl
                                    val target = if (loadAlt) spec.alternateUrl else spec.loginUrl
                                    val nextDesktop = if (loadAlt) {
                                        spec.alternateDesktopUa ?: useDesktopUa
                                    } else {
                                        spec.preferDesktopUa
                                    }
                                    useDesktopUa = nextDesktop
                                    webViewRef?.let { wv ->
                                        wv.settings.userAgentString =
                                            if (nextDesktop) WebLoginCatalog.DESKTOP_CHROME_UA else WebLoginCatalog.MOBILE_CHROME_UA
                                        currentUrl = target
                                        wv.loadUrl(target)
                                    }
                                },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                            ) {
                                Text(spec.alternateLabel, fontSize = 11.sp, maxLines = 1)
                            }
                        }
                    }
                }
            }
        },
        bottomBar = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surface)
                    .navigationBarsPadding()
                    .imePadding(),
            ) {
                HorizontalDivider(thickness = 0.5.dp)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(
                        onClick = { webViewRef?.goBack() },
                        enabled = canGoBack,
                    ) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "后退")
                    }
                    IconButton(
                        onClick = { webViewRef?.goForward() },
                        enabled = canGoForward,
                    ) {
                        Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = "前进")
                    }
                    Spacer(Modifier.weight(1f))
                    FilledTonalButton(
                        onClick = { handleManualExtract() },
                        enabled = !capturedSuccess,
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                    ) {
                        Icon(Icons.Default.Check, null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("完成提取", fontSize = 13.sp)
                    }
                }
            }
        },
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    createConfiguredWebView(
                        context = ctx,
                        desktopUa = useDesktopUa,
                        onProgress = { loadProgress = it },
                        onUrlChanged = { url, back, forward ->
                            currentUrl = url
                            canGoBack = back
                            canGoForward = forward
                            tryAutoCapture()
                        },
                        onCookiesMightHaveChanged = { tryAutoCapture() },
                        onExternalAuth = { url ->
                            val launched = onLaunchExternalAuth(url)
                            if (!launched) {
                                showTip("未检测到对应授权客户端，请使用账号密码或短信验证码登录")
                            }
                        },
                        onHijackBlocked = { showTip("请在当前网页内登录，无需打开外部下载页") },
                        onCreatePopup = { transport ->
                            val popup = createPopupWebView(
                                context = ctx,
                                desktopUa = useDesktopUa,
                                onCookiesMightHaveChanged = { tryAutoCapture() },
                                onExternalAuth = { url ->
                                    val launched = onLaunchExternalAuth(url)
                                    if (!launched) {
                                        showTip("未检测到对应授权客户端，请使用账号密码或短信验证码登录")
                                    }
                                },
                                onCloseSelf = {
                                    val closing = popupWebViewRef
                                    popupWebViewRef = null
                                    onBindPopupWebView(null)
                                    runCatching { closing?.destroy() }
                                    tryAutoCapture()
                                },
                            )
                            popupWebViewRef = popup
                            onBindPopupWebView(popup)
                            transport.webView = popup
                        },
                    ).also { wv ->
                        webViewRef = wv
                        onBindMainWebView(wv)
                        // Start from a clean WebView session so stale cookies never trigger false auto-login
                        val cm = CookieManager.getInstance()
                        cm.setAcceptCookie(true)
                        cm.setAcceptThirdPartyCookies(wv, true)
                        cm.removeAllCookies {
                            cm.flush()
                            runCatching { WebStorage.getInstance().deleteAllData() }
                            wv.post { wv.loadUrl(spec.loginUrl) }
                        }
                    }
                },
            )

            // Stacked OAuth popup WebView (preserves window.opener for QQ / WeChat / Kuwo popups)
            popupWebViewRef?.let { popup ->
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.surface,
                ) {
                    Column(Modifier.fillMaxSize()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                                .padding(horizontal = 12.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "第三方授权窗口",
                                style = MaterialTheme.typography.labelMedium,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(
                                onClick = {
                                    popupWebViewRef = null
                                    onBindPopupWebView(null)
                                    runCatching { popup.destroy() }
                                    tryAutoCapture()
                                },
                            ) {
                                Text("关闭窗口", fontSize = 12.sp)
                            }
                        }
                        AndroidView(
                            modifier = Modifier.weight(1f).fillMaxWidth(),
                            factory = { popup },
                        )
                    }
                }
            }
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
private fun configureCommonSettings(webView: WebView, desktopUa: Boolean) {
    webView.settings.apply {
        javaScriptEnabled = true
        domStorageEnabled = true
        databaseEnabled = true
        useWideViewPort = true
        loadWithOverviewMode = true
        builtInZoomControls = true
        displayZoomControls = false
        javaScriptCanOpenWindowsAutomatically = true
        setSupportMultipleWindows(true)
        mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
        cacheMode = WebSettings.LOAD_DEFAULT
        userAgentString = if (desktopUa) WebLoginCatalog.DESKTOP_CHROME_UA else WebLoginCatalog.MOBILE_CHROME_UA
    }
    CookieManager.getInstance().apply {
        setAcceptCookie(true)
        setAcceptThirdPartyCookies(webView, true)
    }
}

private fun createConfiguredWebView(
    context: Context,
    desktopUa: Boolean,
    onProgress: (Int) -> Unit,
    onUrlChanged: (url: String, canGoBack: Boolean, canGoForward: Boolean) -> Unit,
    onCookiesMightHaveChanged: () -> Unit,
    onExternalAuth: (String) -> Unit,
    onHijackBlocked: () -> Unit,
    onCreatePopup: (WebView.WebViewTransport) -> Unit,
): WebView {
    return WebView(context).apply {
        configureCommonSettings(this, desktopUa)
        setDownloadListener(
            DownloadListener { url, _, _, _, _ ->
                if (!url.isNullOrBlank()) {
                    onHijackBlocked()
                }
            },
        )
        webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                onProgress(newProgress)
            }

            override fun onCreateWindow(
                view: WebView?,
                isDialog: Boolean,
                isUserGesture: Boolean,
                resultMsg: Message?,
            ): Boolean {
                val transport = resultMsg?.obj as? WebView.WebViewTransport ?: return false
                onCreatePopup(transport)
                resultMsg.sendToTarget()
                return true
            }
        }
        webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                val url = request?.url?.toString().orEmpty()
                return when (WebLoginCatalog.classifyUrl(url)) {
                    WebNavigationAction.LOAD_IN_WEBVIEW -> false
                    WebNavigationAction.LAUNCH_EXTERNAL_AUTH -> {
                        onExternalAuth(url)
                        true
                    }
                    WebNavigationAction.BLOCK_HIJACK -> {
                        if (WebLoginCatalog.isAppDownloadHijackUrl(url)) {
                            onHijackBlocked()
                        }
                        true
                    }
                }
            }

            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                if (!url.isNullOrBlank()) {
                    onUrlChanged(url, view?.canGoBack() == true, view?.canGoForward() == true)
                }
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                if (!url.isNullOrBlank()) {
                    onUrlChanged(url, view?.canGoBack() == true, view?.canGoForward() == true)
                }
                CookieManager.getInstance().flush()
                onCookiesMightHaveChanged()
            }

            override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) {
                if (!url.isNullOrBlank()) {
                    onUrlChanged(url, view?.canGoBack() == true, view?.canGoForward() == true)
                }
                onCookiesMightHaveChanged()
            }

            override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? {
                return null
            }
        }
    }
}

private fun createPopupWebView(
    context: Context,
    desktopUa: Boolean,
    onCookiesMightHaveChanged: () -> Unit,
    onExternalAuth: (String) -> Unit,
    onCloseSelf: () -> Unit,
): WebView {
    return WebView(context).apply {
        configureCommonSettings(this, desktopUa)
        webChromeClient = object : WebChromeClient() {
            override fun onCloseWindow(window: WebView?) {
                onCloseSelf()
            }
        }
        webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                val url = request?.url?.toString().orEmpty()
                return when (WebLoginCatalog.classifyUrl(url)) {
                    WebNavigationAction.LOAD_IN_WEBVIEW -> false
                    WebNavigationAction.LAUNCH_EXTERNAL_AUTH -> {
                        onExternalAuth(url)
                        true
                    }
                    WebNavigationAction.BLOCK_HIJACK -> true
                }
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                CookieManager.getInstance().flush()
                onCookiesMightHaveChanged()
            }
        }
    }
}
