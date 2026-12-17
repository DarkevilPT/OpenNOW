package com.opencloudgaming.opennow.xboxweb

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat

/**
 * play.xbox.com as an app.
 *
 * The site owns the catalog, the sign-in, the cloud session and the in-game touch controls, so the
 * app is a faithful host rather than a reimplementation: JavaScript, persistent cookies, WebRTC,
 * media playback without a gesture, HTML5 fullscreen, popups in the same view, and back mapped to
 * history. The only native chrome is a progress bar, an offline retry card, and a small menu.
 */
class MainActivity : ComponentActivity() {

    private var webView: WebView? = null
    private var customView: View? = null
    private var customViewCallback: WebChromeClient.CustomViewCallback? = null

    private val progress = mutableStateOf(0)
    private val pageTitle = mutableStateOf("Xbox Cloud Gaming")
    private val loadError = mutableStateOf<String?>(null)
    private val loading = mutableStateOf(true)

    private val startUrl = "https://play.xbox.com/"

    private val prefs by lazy { getSharedPreferences("opennow.xboxweb", Context.MODE_PRIVATE) }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, true)
        onBackPressedDispatcher.addCallback(
            this,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    val view = webView
                    when {
                        customView != null -> exitFullscreen()
                        view != null && view.canGoBack() -> view.goBack()
                        else -> {
                            isEnabled = false
                            onBackPressedDispatcher.onBackPressed()
                        }
                    }
                }
            },
        )
        setContent {
            XboxWebTheme {
                HostScreen(
                    progress = progress.value,
                    loading = loading.value,
                    loadError = loadError.value,
                    onWebView = { view -> webView = view },
                    onRetry = { reload() },
                    buildWebView = { context -> createWebView(context) },
                    onMenuAction = { action -> handleMenu(action) },
                    desktopSite = prefs.getBoolean("desktopSite", false),
                    onDesktopSiteChange = { enabled ->
                        prefs.edit().putBoolean("desktopSite", enabled).apply()
                        webView?.let { view ->
                            view.settings.userAgentString = if (enabled) DESKTOP else mobileUserAgent()
                        }
                        reload()
                    },
                )
            }
        }
    }

    private fun mobileUserAgent(): String =
        "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) " +
            "Chrome/140.0.0.0 Mobile Safari/537.36"

    private fun createWebView(context: Context): WebView {
        lateinit var view: WebView
        view = WebView(context).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
            setBackgroundColor(android.graphics.Color.BLACK)
            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                databaseEnabled = true
                mediaPlaybackRequiresUserGesture = false
                loadWithOverviewMode = true
                useWideViewPort = true
                setSupportZoom(false)
                builtInZoomControls = false
                allowFileAccess = false
                allowContentAccess = false
                cacheMode = WebSettings.LOAD_DEFAULT
                // The player hides itself when it recognises an embedded WebView.
                userAgentString = if (this@MainActivity.prefs.getBoolean("desktopSite", false)) {
                    DESKTOP
                } else {
                    mobileUserAgent()
                }
                javaScriptCanOpenWindowsAutomatically = false
                setSupportMultipleWindows(false)
            }
            CookieManager.getInstance().setAcceptCookie(true)
            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
            isVerticalScrollBarEnabled = true

            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(
                    view: WebView?,
                    request: android.webkit.WebResourceRequest?,
                ): Boolean {
                    val url = request?.url ?: return false
                    return openExternallyIfForeign(url)
                }

                @Deprecated("Kept for API 24-25")
                override fun shouldOverrideUrlLoading(view: WebView?, url: String?): Boolean {
                    val uri = url?.let(Uri::parse) ?: return false
                    return openExternallyIfForeign(uri)
                }

                override fun onPageStarted(view: WebView?, url: String?, favicon: android.graphics.Bitmap?) {
                    loading.value = true
                    loadError.value = null
                }

                override fun onPageFinished(view: WebView?, url: String?) {
                    loading.value = false
                    view?.title?.takeIf { it.isNotBlank() }?.let { pageTitle.value = it }
                }

                override fun onReceivedError(
                    view: WebView?,
                    request: android.webkit.WebResourceRequest?,
                    error: android.webkit.WebResourceError?,
                ) {
                    if (request?.isForMainFrame == true) {
                        loading.value = false
                        loadError.value = "Could not reach play.xbox.com. Check the connection and retry."
                    }
                }
            }

            webChromeClient = object : WebChromeClient() {
                override fun onProgressChanged(webView: WebView?, newProgress: Int) {
                    this@MainActivity.progress.value = newProgress
                }


                override fun onShowCustomView(requested: View?, callback: CustomViewCallback?) {
                    if (requested == null) return
                    customView = requested
                    customViewCallback = callback
                    (window.decorView as? ViewGroup)?.addView(
                        requested,
                        ViewGroup.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT,
                        ),
                    )
                    enterFullscreen()
                }

                override fun onHideCustomView() {
                    exitFullscreen()
                }
            }

            webView = this
            loadUrl(startUrl)
        }
        return view
    }

    private fun openExternallyIfForeign(uri: Uri): Boolean {
        val host = uri.host.orEmpty().lowercase()
        val internalHost = internalHosts.any { host == it || host.endsWith(".$it") }
        if (internalHost || uri.scheme == "about") return false
        if (uri.scheme == "http" || uri.scheme == "https" || uri.scheme == "mailto") {
            runCatching { startActivity(Intent(Intent.ACTION_VIEW, uri)) }
            return true
        }
        return true
    }

    private fun enterFullscreen() {
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    }

    private fun exitFullscreen() {
        val view = customView ?: return
        (window.decorView as? ViewGroup)?.removeView(view)
        customView = null
        customViewCallback?.onCustomViewHidden()
        customViewCallback = null
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowInsetsControllerCompat(window, window.decorView).show(WindowInsetsCompat.Type.systemBars())
    }

    private fun reload() {
        loadError.value = null
        webView?.reload()
    }

    private fun handleMenu(action: MenuAction) {
        when (action) {
            MenuAction.Reload -> reload()
            MenuAction.Home -> webView?.loadUrl(startUrl)
            MenuAction.OpenInBrowser -> {
                runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(startUrl))) }
            }

            MenuAction.SignOut -> {
                CookieManager.getInstance().removeAllCookies(null)
                CookieManager.getInstance().flush()
                WebStorage.getInstance().deleteAllData()
                webView?.clearCache(true)
                webView?.clearFormData()
                webView?.clearHistory()
                reload()
            }

            MenuAction.Exit -> finish()
        }
    }

    override fun onDestroy() {
        webView?.let { view ->
            view.loadUrl("about:blank")
            view.destroy()
        }
        webView = null
        super.onDestroy()
    }

    private companion object {
        /** Hosts that must stay inside the app: Xbox, its auth, and the storefront. */
        val internalHosts = listOf(
            "xbox.com",
            "xboxlive.com",
            "microsoft.com",
            "live.com",
            "microsoftonline.com",
            "msftauth.net",
            "xboxservices.com",
            "gamepass.com",
            "microsoftstore.com",
            "windows.com",
            "office.com",
        )

        const val DESKTOP =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) " +
                "Chrome/140.0.0.0 Safari/537.36"
    }
}

internal enum class MenuAction { Reload, Home, OpenInBrowser, SignOut, Exit }

private val XboxGreen = Color(0xFF107C10)
private val XboxBright = Color(0xFF9BF00B)
private val Background = Color(0xFF090B0D)
private val Panel = Color(0xFF11161A)
private val TextPrimary = Color(0xFFEEF3F5)
private val TextMuted = Color(0xFF98A4AA)

@Composable
private fun XboxWebTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = XboxGreen,
            onPrimary = Color.White,
            secondary = XboxBright,
            onSecondary = Color(0xFF06180A),
            background = Background,
            onBackground = TextPrimary,
            surface = Panel,
            onSurface = TextPrimary,
            surfaceVariant = Color(0xFF171D22),
            onSurfaceVariant = TextMuted,
        ),
        content = content,
    )
}

@Composable
private fun HostScreen(
    progress: Int,
    loading: Boolean,
    loadError: String?,
    onWebView: (WebView) -> Unit,
    onRetry: () -> Unit,
    buildWebView: (Context) -> WebView,
    onMenuAction: (MenuAction) -> Unit,
    desktopSite: Boolean,
    onDesktopSiteChange: (Boolean) -> Unit,
) {
    var menuOpen by remember { mutableStateOf(false) }

    Box(
        Modifier
            .fillMaxSize()
            .background(Background),
    ) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { context -> buildWebView(context).also(onWebView) },
        )

        if (loading && progress < 100) {
            LinearProgressIndicator(
                progress = { progress / 100f },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(3.dp)
                    .align(Alignment.TopCenter),
                color = XboxBright,
                trackColor = Color.Transparent,
            )
        }

        if (loadError != null) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = Panel,
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(24.dp),
            ) {
                Column(Modifier.padding(24.dp)) {
                    Text(
                        text = "Xbox Cloud Gaming",
                        color = TextPrimary,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Black,
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(loadError, color = TextMuted, fontSize = 13.sp)
                    Spacer(Modifier.height(16.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Button(
                            onClick = onRetry,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = XboxGreen,
                                contentColor = Color.White,
                            ),
                        ) { Text("Retry") }
                        TextButton(onClick = { menuOpen = true }) { Text("Menu") }
                    }
                }
            }
        }

        Box(
            Modifier
                .align(Alignment.TopEnd)
                .padding(top = 10.dp, end = 10.dp)
                .size(34.dp)
                .background(Brush.radialGradient(listOf(Color(0x99000000), Color(0x55000000))), CircleShape)
                .clickable { menuOpen = true },
            contentAlignment = Alignment.Center,
        ) {
            Text("⋮", color = Color.White.copy(alpha = 0.9f), fontSize = 18.sp)
        }

        if (menuOpen) {
            MenuSheet(
                desktopSite = desktopSite,
                onDesktopSiteChange = onDesktopSiteChange,
                onAction = { action ->
                    menuOpen = false
                    onMenuAction(action)
                },
                onDismiss = { menuOpen = false },
            )
        }
    }
}

@Composable
private fun MenuSheet(
    desktopSite: Boolean,
    onDesktopSiteChange: (Boolean) -> Unit,
    onAction: (MenuAction) -> Unit,
    onDismiss: () -> Unit,
) {
    Box(
        Modifier
            .fillMaxSize()
            .background(Color(0xB3000000))
            .clickable(onClick = onDismiss),
        contentAlignment = Alignment.BottomCenter,
    ) {
        Surface(
            shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
            color = Panel,
            modifier = Modifier
                .fillMaxWidth()
                .clickable(enabled = false) {},
        ) {
            Column(Modifier.padding(vertical = 16.dp)) {
                Text(
                    text = "Menu",
                    color = TextPrimary,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                )
                MenuRow("Reload") { onAction(MenuAction.Reload) }
                MenuRow("Back to Xbox home") { onAction(MenuAction.Home) }
                MenuRow("Open in browser") { onAction(MenuAction.OpenInBrowser) }
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("Desktop site", color = TextPrimary, fontSize = 15.sp)
                        Text(
                            text = "Requests the desktop layout; the phone player is the default.",
                            color = TextMuted,
                            fontSize = 11.sp,
                        )
                    }
                    Switch(checked = desktopSite, onCheckedChange = onDesktopSiteChange)
                }
                MenuRow("Clear data and sign out") { onAction(MenuAction.SignOut) }
                MenuRow("Close app") { onAction(MenuAction.Exit) }
                Spacer(Modifier.height(8.dp))
            }
        }
    }
}

@Composable
private fun MenuRow(label: String, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, color = TextPrimary, fontSize = 15.sp)
    }
}
