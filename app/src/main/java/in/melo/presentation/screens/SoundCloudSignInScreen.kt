/*
 * Copyright (C) 2026 Melo Project
 *
 * Licensed under the GNU General Public License, version 3 or later.
 * You may obtain a copy of the License at
 *
 *      https://www.gnu.org/licenses/gpl-3.0.html
 */
package `in`.melo.presentation.screens

import android.annotation.SuppressLint
import android.net.Uri
import android.os.Build
import android.view.View
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import `in`.melo.MeloModel
import `in`.melo.R
import `in`.melo.data.soundcloud.SoundCloudAccount
import `in`.melo.data.soundcloud.SoundCloudClient
import `in`.melo.presentation.components.MeloButton
import `in`.melo.presentation.components.MeloButtonSize
import `in`.melo.presentation.components.MeloSpinner
import `in`.melo.presentation.components.MeloTextField
import `in`.melo.presentation.components.MeloTopBar
import `in`.melo.presentation.components.MiniPlayerHeight
import `in`.melo.presentation.icons.MeloIcons
import `in`.melo.ui.theme.MeloLayout
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.net.URLDecoder

private const val SOUNDCLOUD_SIGNIN_URL = "https://m.soundcloud.com/signin"
private const val SOUNDCLOUD_HOME_URL = "https://soundcloud.com/discover"
private val SOUNDCLOUD_COOKIE_ORIGINS = listOf(
    "https://soundcloud.com",
    "https://soundcloud.com/",
    "https://m.soundcloud.com",
    "https://m.soundcloud.com/",
    "https://secure.soundcloud.com",
    "https://api-v2.soundcloud.com",
)
private val TOKEN_COOKIE_NAMES = setOf("oauth_token", "sc_oauth_token", "access_token")
private val REFRESH_TOKEN_COOKIE_NAMES = setOf("oauth_refresh_token", "refresh_token", "sc_refresh_token")

private fun cleanTokenCandidate(raw: String?): String? {
    if (raw.isNullOrBlank()) return null
    val decoded = runCatching { URLDecoder.decode(raw.trim().trim('"'), "UTF-8") }.getOrDefault(raw.trim().trim('"'))
    return SoundCloudAccount.normalizeOAuthToken(decoded)
}

private fun extractCookieToken(cookieHeader: String?): String? {
    if (cookieHeader.isNullOrBlank()) return null
    for (part in cookieHeader.split(';')) {
        val idx = part.indexOf('=')
        if (idx <= 0) continue
        val name = part.substring(0, idx).trim().lowercase()
        if (name in TOKEN_COOKIE_NAMES) {
            val value = part.substring(idx + 1).trim()
            cleanTokenCandidate(value)?.let { return it }
        }
    }
    return null
}

private fun soundCloudOAuthCookie(): String? {
    val cm = CookieManager.getInstance()
    for (origin in SOUNDCLOUD_COOKIE_ORIGINS) {
        extractCookieToken(cm.getCookie(origin))?.let { return it }
    }
    return null
}

private fun soundCloudRefreshCookie(): String? {
    val cm = CookieManager.getInstance()
    for (origin in SOUNDCLOUD_COOKIE_ORIGINS) {
        val header = cm.getCookie(origin) ?: continue
        for (part in header.split(';')) {
            val idx = part.indexOf('=')
            if (idx <= 0) continue
            val name = part.substring(0, idx).trim().lowercase()
            if (name in REFRESH_TOKEN_COOKIE_NAMES) {
                val raw = part.substring(idx + 1).trim().trim('"')
                val decoded = runCatching { URLDecoder.decode(raw, "UTF-8") }.getOrDefault(raw)
                if (decoded.length >= 12 && decoded != "null") return decoded
            }
        }
    }
    return null
}

private fun listSoundCloudCookieNames(): String {
    val cm = CookieManager.getInstance()
    val names = linkedSetOf<String>()
    for (origin in SOUNDCLOUD_COOKIE_ORIGINS) {
        cm.getCookie(origin)?.split(';')?.forEach { part ->
            val name = part.substringBefore('=', "").trim()
            if (name.isNotEmpty()) names.add(name)
        }
    }
    return names.joinToString(", ")
}

private fun isPostLoginSoundCloudUrl(url: String?): Boolean {
    if (url.isNullOrBlank()) return false
    val uri = runCatching { Uri.parse(url) }.getOrNull() ?: return false
    val host = uri.host?.lowercase().orEmpty()
    if (host != "soundcloud.com" && host != "www.soundcloud.com" && host != "m.soundcloud.com") return false
    val path = uri.path?.lowercase().orEmpty()
    if (path.contains("signin") || path.contains("login") || path.contains("signup") || path.contains("authorize")) return false
    return true
}

private const val JS_READ_TOKEN = """(function(){
  try {
    var m = document.cookie.match(/(?:^|;\s*)(?:oauth_token|sc_oauth_token|access_token)=([^;]+)/i);
    if (m && m[1]) return m[1];
    for (var i = 0; i < localStorage.length; i++) {
      var k = localStorage.key(i) || '';
      if (/oauth|token/i.test(k)) {
        var v = localStorage.getItem(k) || '';
        var tm = v.match(/2-\d+-\d+-[A-Za-z0-9_-]{8,}/);
        if (tm) return tm[0];
      }
    }
  } catch (e) {}
  return '';
})()"""

@SuppressLint("SetJavaScriptEnabled")
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SoundCloudSignInScreen(model: MeloModel, navController: NavHostController) {
    val scope = rememberCoroutineScope()
    val failedText = stringResource(R.string.soundcloud_signin_failed)
    val hasSong by model.ui.derivedHasSong.collectAsStateWithLifecycle()
    var selectedTab by remember { mutableIntStateOf(0) }
    var checking by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var manualToken by remember { mutableStateOf("") }
    var webView by remember { mutableStateOf<WebView?>(null) }
    var landedAfterLogin by remember { mutableStateOf(false) }
    var hoppedToDesktop by remember { mutableStateOf(false) }
    val triedTokens = remember { mutableSetOf<String>() }

    fun submitToken(rawToken: String, isAuto: Boolean) {
        val clean = cleanTokenCandidate(rawToken) ?: return
        val refreshTok = soundCloudRefreshCookie()
        scope.launch(Dispatchers.Main.immediate) {
            if (checking) return@launch
            if (isAuto && !triedTokens.add(clean)) return@launch
            checking = true
            error = null
            try {
                model.connectSoundCloud(clean, refreshTok)
                navController.popBackStack()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                error = failure.message?.takeIf(String::isNotBlank) ?: failedText
                checking = false
            }
        }
    }

    fun probeWebViewForToken(view: WebView?, manualConfirm: Boolean = false) {
        CookieManager.getInstance().flush()
        soundCloudOAuthCookie()?.let { tok ->
            submitToken(tok, isAuto = !manualConfirm)
            return
        }
        view?.evaluateJavascript(JS_READ_TOKEN) { raw ->
            val unquoted = raw?.trim()?.trim('"')?.takeIf { it.isNotBlank() && it != "null" }
            val tok = cleanTokenCandidate(unquoted)
            if (tok != null) {
                submitToken(tok, isAuto = !manualConfirm)
            } else if (manualConfirm) {
                val names = listSoundCloudCookieNames()
                error = "$failedText (cookies: ${names.ifEmpty { "none" }})"
            }
        }
    }

    LaunchedEffect(selectedTab) {
        if (selectedTab != 0) return@LaunchedEffect
        while (true) {
            delay(800)
            if (checking || error != null) continue
            val tok = soundCloudOAuthCookie()
            if (tok != null && tok !in triedTokens) {
                submitToken(tok, isAuto = true)
            } else if (landedAfterLogin) {
                probeWebViewForToken(webView, manualConfirm = false)
            }
        }
    }

    BackHandler(enabled = selectedTab == 0 && webView?.canGoBack() == true) {
        webView?.goBack()
    }

    Scaffold(
        topBar = {
            MeloTopBar(
                containerColor = MaterialTheme.colorScheme.background,
                title = { Text(stringResource(R.string.soundcloud_signin_title)) },
                navigationIcon = {
                    IconButton(onClick = { navController.popBackStack() }) {
                        Icon(MeloIcons.ArrowBack, null)
                    }
                },
                actions = {
                    TextButton(onClick = { selectedTab = if (selectedTab == 0) 1 else 0; error = null }) {
                        Text(
                            stringResource(
                                if (selectedTab == 0) R.string.soundcloud_signin_token_tab
                                else R.string.soundcloud_signin_web_tab,
                            ),
                        )
                    }
                },
            )
        },
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(bottom = if (hasSong) MiniPlayerHeight else 0.dp),
        ) {
            if (selectedTab == 0) {
                val bgColor = MaterialTheme.colorScheme.background.toArgb()
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { ctx ->
                        val cm = CookieManager.getInstance()
                        cm.setAcceptCookie(true)
                        WebView(ctx).apply {
                            visibility = View.INVISIBLE
                            setBackgroundColor(bgColor)
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                                importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_YES
                            }
                            settings.javaScriptEnabled = true
                            settings.domStorageEnabled = true
                            settings.mediaPlaybackRequiresUserGesture = true
                            cm.setAcceptThirdPartyCookies(this, true)
                            webChromeClient = WebChromeClient()
                            webViewClient = object : WebViewClient() {
                                override fun onPageCommitVisible(view: WebView, url: String?) {
                                    if (view.visibility == View.INVISIBLE) view.visibility = View.VISIBLE
                                }

                                override fun shouldInterceptRequest(
                                    view: WebView?,
                                    request: WebResourceRequest?,
                                ): WebResourceResponse? {
                                    val host = request?.url?.host?.lowercase().orEmpty()
                                    if (host.endsWith("soundcloud.com")) {
                                        val cid = request?.url?.getQueryParameter("client_id")
                                        if (!cid.isNullOrBlank()) {
                                            val referer = request.requestHeaders?.entries
                                                ?.firstOrNull { it.key.equals("Referer", ignoreCase = true) }
                                                ?.value.orEmpty()
                                            SoundCloudClient.rememberPreferredClientId(
                                                clientId = cid,
                                                isMobile = referer.contains("m.soundcloud.com", ignoreCase = true),
                                            )
                                        }
                                        val auth = request?.requestHeaders?.entries
                                            ?.firstOrNull { it.key.equals("Authorization", ignoreCase = true) }
                                            ?.value
                                        if (!auth.isNullOrBlank() &&
                                            (auth.contains("OAuth", ignoreCase = true) || auth.contains("Bearer", ignoreCase = true))
                                        ) {
                                            cleanTokenCandidate(auth)?.let { submitToken(it, isAuto = true) }
                                        }
                                    }
                                    return super.shouldInterceptRequest(view, request)
                                }

                                override fun onPageFinished(view: WebView?, url: String?) {
                                    super.onPageFinished(view, url)
                                    if (view != null && view.visibility == View.INVISIBLE) view.visibility = View.VISIBLE
                                    if (isPostLoginSoundCloudUrl(url)) {
                                        landedAfterLogin = true
                                        probeWebViewForToken(view, manualConfirm = false)
                                        // If mobile page landed without exposing oauth_token yet, hop once to desktop discover to trigger api-v2.
                                        if (!hoppedToDesktop && soundCloudOAuthCookie() == null && url?.contains("m.soundcloud.com") == true) {
                                            hoppedToDesktop = true
                                            view?.postDelayed({
                                                if (!checking && soundCloudOAuthCookie() == null) {
                                                    view.loadUrl(SOUNDCLOUD_HOME_URL)
                                                }
                                            }, 1200)
                                        }
                                    } else {
                                        soundCloudOAuthCookie()?.let { submitToken(it, isAuto = true) }
                                    }
                                }
                            }
                            webView = this
                            cm.removeAllCookies {
                                cm.flush()
                                post { loadUrl(SOUNDCLOUD_SIGNIN_URL) }
                            }
                        }
                    },
                    onRelease = {
                        it.stopLoading()
                        it.destroy()
                        if (webView === it) webView = null
                    },
                )

                if (landedAfterLogin && !checking && error == null) {
                    MeloButton(
                        text = stringResource(R.string.google_signin_use_account),
                        onClick = { probeWebViewForToken(webView, manualConfirm = true) },
                        size = MeloButtonSize.Large,
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .padding(horizontal = MeloLayout.PageGutter, vertical = MeloLayout.Space4),
                    )
                }
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(MeloLayout.PageGutter),
                    verticalArrangement = Arrangement.Top,
                ) {
                    Spacer(Modifier.height(MeloLayout.Space3))
                    MeloTextField(
                        value = manualToken,
                        onValueChange = { manualToken = it },
                        label = { Text(stringResource(R.string.soundcloud_signin_token_hint)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(MeloLayout.Space4))
                    MeloButton(
                        text = stringResource(R.string.soundcloud_signin_token_connect),
                        onClick = { submitToken(manualToken, isAuto = false) },
                        enabled = !checking && manualToken.isNotBlank(),
                        size = MeloButtonSize.Large,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }

            if (checking) {
                Surface(
                    color = MaterialTheme.colorScheme.surface,
                    modifier = Modifier.fillMaxSize(),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        MeloSpinner()
                    }
                }
            }

            error?.let { msg ->
                Surface(
                    color = MaterialTheme.colorScheme.errorContainer,
                    shape = MeloLayout.PanelShape,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .padding(MeloLayout.PageGutter),
                ) {
                    Column(Modifier.padding(MeloLayout.Space3)) {
                        Text(
                            text = msg,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        TextButton(onClick = {
                            error = null
                            triedTokens.clear()
                            hoppedToDesktop = false
                            if (selectedTab == 0) webView?.loadUrl(SOUNDCLOUD_SIGNIN_URL)
                        }) {
                            Text(stringResource(R.string.melo_retry))
                        }
                    }
                }
            }
        }
    }
}
