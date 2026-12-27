/*
 * SPDX-License-Identifier: AGPL-3.0-only
 * Copyright (C) 2026 YuaNav Contributors
 */
package com.yuanav.navigation.web

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.http.SslError
import android.os.Build
import android.util.AttributeSet
import android.webkit.GeolocationPermissions
import android.webkit.RenderProcessGoneDetail
import android.webkit.SslErrorHandler
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.core.content.ContextCompat

data class WebHostStatusEvent(
    val isLoading: Boolean,
    val currentHost: String?,
    val externalJumpAttempted: Boolean = false,
    val errorSummary: String? = null,
    val renderProcessCrashed: Boolean = false
)

/**
 * Isolated Google Maps WebView container (P0-B, ADR-008).
 *
 * - Strictly confined to this module; rest of YuaNav remains 100% native Android UI.
 * - Enforces [GoogleMapsWebSecurityPolicy] (official HTTPS origins only, TLS fail-closed,
 *   no file/content access, no mixed content, no JS bridge, scoped geolocation consent).
 * - Exposes explicit honest status callbacks whenever Google Maps Web attempts to jump out to
 *   the native Google Maps app (e.g., `intent://` or `google.navigation:`), fails TLS/network,
 *   or crashes its render process — NEVER silently falls back to simulated navigation.
 */
class GoogleMapsWebHostView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : FrameLayout(context, attrs) {

    private var webView: WebView? = null
    private var defaultUserAgent: String = ""
    private var userGrantedGeoConsent: Boolean = false
    private var currentTextZoom: Int = 100
    private var layoutPreference: WebLayoutPreference = WebLayoutPreference.MOBILE_DEFAULT

    var onStatusChanged: ((WebHostStatusEvent) -> Unit)? = null
    var onExternalAppJumpRequested: ((rawSchemeUrl: String) -> Unit)? = null
    var onRequestGeolocationConsent: ((origin: String, grant: (Boolean) -> Unit) -> Unit)? = null

    fun ensureInitialized(): Boolean {
        if (webView != null) return true
        return try {
            val wv = WebView(context)
            configureHardenedSettings(wv)
            wv.webViewClient = createSecureWebViewClient()
            wv.webChromeClient = createSecureWebChromeClient()
            addView(wv, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
            webView = wv
            true
        } catch (e: Throwable) {
            onStatusChanged?.invoke(
                WebHostStatusEvent(
                    isLoading = false,
                    currentHost = null,
                    errorSummary = "Android WebView unavailable: ${e.message}"
                )
            )
            false
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun configureHardenedSettings(wv: WebView) {
        val s = wv.settings
        defaultUserAgent = s.userAgentString
        s.javaScriptEnabled = true // Required for official Google Maps web map rendering
        s.domStorageEnabled = true
        s.setGeolocationEnabled(true)
        s.allowFileAccess = false
        s.allowContentAccess = false
        s.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        s.setSupportMultipleWindows(false)
        s.javaScriptCanOpenWindowsAutomatically = false
        s.builtInZoomControls = true
        s.displayZoomControls = false
        s.useWideViewPort = true
        s.loadWithOverviewMode = true
        s.textZoom = currentTextZoom
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            s.safeBrowsingEnabled = true
        }
        // Explicitly ZERO addJavascriptInterface() calls — no native bridge exposed!
    }

    fun setHtmlTextZoomPercent(percent: Int) {
        val clamped = GoogleMapsWebSecurityPolicy.clampWebTextZoom(percent)
        currentTextZoom = clamped
        webView?.settings?.textZoom = clamped
    }

    fun getHtmlTextZoomPercent(): Int = currentTextZoom

    /**
     * Explicit user-controlled layout preference (Mobile Web vs Desktop Wide layout).
     * Never used to bypass authentication or access private endpoints.
     */
    fun setLayoutPreference(pref: WebLayoutPreference, reloadIfLoaded: Boolean = true) {
        layoutPreference = pref
        val wv = webView ?: return
        wv.settings.userAgentString = when (pref) {
            WebLayoutPreference.MOBILE_DEFAULT -> defaultUserAgent
            WebLayoutPreference.DESKTOP_WIDE ->
                defaultUserAgent.replace("Mobile", "").replace("Android", "X11; Linux x86_64")
        }
        if (reloadIfLoaded && !wv.url.isNullOrBlank()) {
            wv.reload()
        }
    }

    fun loadVerifiedUrl(url: String): Boolean {
        if (GoogleMapsWebSecurityPolicy.evaluateTopLevelNavigation(url) != WebNavigationDecision.ALLOW_IN_WEBVIEW) {
            onStatusChanged?.invoke(
                WebHostStatusEvent(
                    isLoading = false,
                    currentHost = null,
                    errorSummary = "Blocked non-official or non-HTTPS URL"
                )
            )
            return false
        }
        if (!ensureInitialized()) return false
        webView?.loadUrl(url)
        return true
    }

    fun canGoBack(): Boolean = webView?.canGoBack() == true

    fun goBack() {
        webView?.goBack()
    }

    fun reload() {
        webView?.reload()
    }

    fun onHostResume() {
        webView?.onResume()
    }

    fun onHostPause() {
        webView?.onPause()
    }

    fun destroyHost() {
        val wv = webView ?: return
        webView = null
        removeView(wv)
        try {
            wv.stopLoading()
            wv.webChromeClient = null
            wv.loadUrl("about:blank")
            wv.destroy()
        } catch (_: Exception) {
        }
    }

    private fun createSecureWebViewClient() = object : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
            val targetUrl = request?.url?.toString() ?: return true
            return when (GoogleMapsWebSecurityPolicy.evaluateTopLevelNavigation(targetUrl)) {
                WebNavigationDecision.ALLOW_IN_WEBVIEW -> false
                WebNavigationDecision.EXTERNAL_APP_JUMP_ATTEMPT -> {
                    onStatusChanged?.invoke(
                        WebHostStatusEvent(
                            isLoading = false,
                            currentHost = view?.url,
                            externalJumpAttempted = true
                        )
                    )
                    onExternalAppJumpRequested?.invoke(targetUrl)
                    true
                }
                WebNavigationDecision.BLOCK_UNTRUSTED -> {
                    val blockedHost = try {
                        android.net.Uri.parse(targetUrl).host ?: "unknown"
                    } catch (_: Exception) {
                        "unknown"
                    }
                    android.util.Log.w("YuaNavWebHost", "Blocked top-level navigation to host=$blockedHost scheme=${targetUrl.substringBefore(':')}")
                    onStatusChanged?.invoke(
                        WebHostStatusEvent(
                            isLoading = false,
                            currentHost = view?.url,
                            errorSummary = "Blocked untrusted navigation ($blockedHost)"
                        )
                    )
                    true
                }
            }
        }

        override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
            onStatusChanged?.invoke(
                WebHostStatusEvent(
                    isLoading = true,
                    currentHost = url?.let { android.net.Uri.parse(it).host }
                )
            )
        }

        override fun onPageFinished(view: WebView?, url: String?) {
            onStatusChanged?.invoke(
                WebHostStatusEvent(
                    isLoading = false,
                    currentHost = url?.let { android.net.Uri.parse(it).host }
                )
            )
        }

        override fun onReceivedSslError(view: WebView?, handler: SslErrorHandler?, error: SslError?) {
            // Strictly fail-closed on TLS errors
            handler?.cancel()
            onStatusChanged?.invoke(
                WebHostStatusEvent(
                    isLoading = false,
                    currentHost = null,
                    errorSummary = "TLS certificate error (connection blocked)"
                )
            )
        }

        override fun onReceivedError(
            view: WebView?,
            request: WebResourceRequest?,
            error: WebResourceError?
        ) {
            if (request?.isForMainFrame == true) {
                onStatusChanged?.invoke(
                    WebHostStatusEvent(
                        isLoading = false,
                        currentHost = null,
                        errorSummary = error?.description?.toString() ?: "Network error"
                    )
                )
            }
        }

        override fun onReceivedHttpError(
            view: WebView?,
            request: WebResourceRequest?,
            errorResponse: WebResourceResponse?
        ) {
            if (request?.isForMainFrame == true && (errorResponse?.statusCode ?: 200) >= 400) {
                onStatusChanged?.invoke(
                    WebHostStatusEvent(
                        isLoading = false,
                        currentHost = null,
                        errorSummary = "HTTP ${errorResponse?.statusCode}"
                    )
                )
            }
        }

        override fun onRenderProcessGone(view: WebView?, detail: RenderProcessGoneDetail?): Boolean {
            destroyHost()
            onStatusChanged?.invoke(
                WebHostStatusEvent(
                    isLoading = false,
                    currentHost = null,
                    renderProcessCrashed = true,
                    errorSummary = "WebView renderer stopped (isolated safely; native UI unaffected)"
                )
            )
            return true
        }
    }

    private fun createSecureWebChromeClient() = object : WebChromeClient() {
        override fun onGeolocationPermissionsShowPrompt(
            origin: String?,
            callback: GeolocationPermissions.Callback?
        ) {
            if (callback == null) return
            if (!GoogleMapsWebSecurityPolicy.isTrustedGeolocationOrigin(origin)) {
                callback.invoke(origin, false, false)
                return
            }
            val hasFine = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.ACCESS_FINE_LOCATION
            ) == PackageManager.PERMISSION_GRANTED
            val hasCoarse = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.ACCESS_COARSE_LOCATION
            ) == PackageManager.PERMISSION_GRANTED
            if (!hasFine && !hasCoarse) {
                callback.invoke(origin, false, false)
                return
            }
            if (userGrantedGeoConsent) {
                callback.invoke(origin, true, false)
                return
            }
            val handler = onRequestGeolocationConsent
            if (handler != null && origin != null) {
                handler(origin) { allowed ->
                    userGrantedGeoConsent = allowed
                    callback.invoke(origin, allowed, false)
                }
            } else {
                callback.invoke(origin, false, false)
            }
        }
    }
}
