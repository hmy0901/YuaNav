/*
 * SPDX-License-Identifier: AGPL-3.0-only
 * Copyright (C) 2026 YuaNav Contributors
 */
package com.yuanav.headunit

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.speech.tts.TextToSpeech
import android.util.Log
import android.util.TypedValue
import android.view.View
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.constraintlayout.widget.Guideline
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.google.android.material.button.MaterialButton
import com.yuanav.backend.BackendRouteOutcome
import com.yuanav.backend.GoogleMapsIntentHandoffProvider
import com.yuanav.backend.GoogleMapsNotificationParser
import com.yuanav.backend.SimulatedTaipeiBackendProvider
import com.yuanav.backend.SimulationDrivePlayer
import com.yuanav.linkresolver.GoogleMapsLinkResolver
import com.yuanav.linkresolver.LinkResolutionResult
import com.yuanav.linkresolver.ResolvedDestination
import com.yuanav.navigation.DataMode
import com.yuanav.navigation.DayNightMode
import com.yuanav.navigation.GeoPoint
import com.yuanav.navigation.LocationFix
import com.yuanav.navigation.ManeuverType
import com.yuanav.navigation.NavigationPreferences
import com.yuanav.navigation.NavigationSessionEngine
import com.yuanav.navigation.NavigationSnapshot
import com.yuanav.navigation.NetworkStatus
import com.yuanav.navigation.RoutingState
import com.yuanav.navigation.SecondTurnDistanceBasis
import com.yuanav.navigation.web.GoogleMapsWebHostView
import com.yuanav.navigation.web.GoogleMapsWebSecurityPolicy
import com.yuanav.navigation.web.LocalMapsEmbeddingProbe
import com.yuanav.navigation.web.WebLayoutPreference
import com.yuanav.renderer.YuaNavMapView
import com.yuanav.transport.ble.AndroidKeystorePeerStore
import com.yuanav.transport.ble.BleCapabilityInspector
import com.yuanav.transport.ble.BleLinkUiState
import com.yuanav.transport.ble.LocalDeviceIdentityStore
import com.yuanav.ui.AppLanguageOption
import com.yuanav.ui.AppThemeOption
import com.yuanav.ui.HeadunitLayoutOption
import com.yuanav.ui.UiFontScaleOption
import com.yuanav.ui.YuaNavAppearanceStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * YuaNav Headunit main experience (v0.1.0-alpha.3).
 *
 * Modes (strictly separated & honestly labeled):
 * - IDLE_STANDBY (Default): Clean automotive standby dashboard — ZERO fake map on startup.
 * - COMPANION_SPLIT_OR_ASSIST: A3 Split-Screen (`FLAG_ACTIVITY_LAUNCH_ADJACENT`) + A4 Optional
 *   Large-Font Overlay (`SYSTEM_ALERT_WINDOW`) + Notification Companion (45s staleness expiry).
 * - WEB_PREVIEW_EXPERIMENTAL: Isolated `GoogleMapsWebHostView` with explicit non-turn-by-turn
 *   disclosure, HTML textZoom (100/125/150%), Desktop/Mobile toggle, and external-jump detection.
 * - SIMULATION_DEV_ONLY: Strictly user opt-in synthetic Taipei PoC with permanent red banner.
 */
class HeadunitMainActivity : AppCompatActivity(), TextToSpeech.OnInitListener {

    companion object {
        const val ACTION_OPEN_WEB_PREVIEW = "com.yuanav.headunit.OPEN_WEB_PREVIEW"
        const val ACTION_OPEN_COMPANION = "com.yuanav.headunit.OPEN_COMPANION"
        const val ACTION_OPEN_SIMULATION = "com.yuanav.headunit.OPEN_SIMULATION"
        const val ACTION_RUN_EMBEDDING_PROBE = "com.yuanav.headunit.RUN_EMBEDDING_PROBE"
        const val EXTRA_WEB_URL = "extra_web_url"
        const val EXTRA_WEB_ZOOM = "extra_web_zoom"
        const val EXTRA_WEB_DESKTOP = "extra_web_desktop"
        private const val TAG = "YuaNavHeadunit"
    }

    private lateinit var tvModePill: TextView
    private lateinit var tvTransportBadge: TextView
    private lateinit var btnCycleFont: MaterialButton
    private lateinit var btnSplitRatio: MaterialButton

    private lateinit var idleDashboardContainer: View
    private lateinit var tvIdleHeroTitle: TextView
    private lateinit var tvIdleHeroDesc: TextView
    private lateinit var tvIdlePairedSummary: TextView
    private lateinit var tvIdleTransportDetail: TextView
    private lateinit var tvIdleIdentityShort: TextView

    private lateinit var activeWorkspaceContainer: View
    private lateinit var guidelineSplit: Guideline
    private lateinit var panelDivider: View
    private lateinit var guidanceScroll: View
    private lateinit var mapView: YuaNavMapView
    private lateinit var simMapControls: View
    private lateinit var webPreviewContainer: View
    private lateinit var webExternalJumpBar: View
    private lateinit var webMapHost: GoogleMapsWebHostView
    private lateinit var btnWebLayoutToggle: MaterialButton
    private lateinit var companionHostContainer: View
    private lateinit var btnToggleOverlay: MaterialButton

    private lateinit var tvSimulationBanner: TextView
    private lateinit var tvStatusBanner: TextView
    private lateinit var ivNextTurnArrow: ManeuverArrowView
    private lateinit var tvNextTurnDistance: TextView
    private lateinit var tvNextTurnRoad: TextView
    private lateinit var tvRemainingTime: TextView
    private lateinit var tvRemainingDistance: TextView
    private lateinit var tvEta: TextView
    private lateinit var cardCurrentRoad: View
    private lateinit var tvCurrentRoadValue: TextView
    private lateinit var cardFollowingTurn: View
    private lateinit var ivFollowingTurnArrow: ManeuverArrowView
    private lateinit var tvFollowingDistanceBasis: TextView
    private lateinit var tvFollowingTurnRoad: TextView
    private lateinit var btnSimPauseResume: MaterialButton

    private lateinit var appearanceStore: YuaNavAppearanceStore
    private lateinit var identityStore: LocalDeviceIdentityStore
    private lateinit var peerStore: AndroidKeystorePeerStore

    private val linkResolver = GoogleMapsLinkResolver()
    private val simProvider = SimulatedTaipeiBackendProvider()
    private val googleHandoffProvider = GoogleMapsIntentHandoffProvider()
    private val sessionEngine = NavigationSessionEngine()

    private var simPlayer: SimulationDrivePlayer? = null
    private var simLoopJob: Job? = null
    private var healthTickJob: Job? = null
    private var isSimRunning = false
    private var mapPrefs = NavigationPreferences()
    private var lastSimSnapshot: NavigationSnapshot? = null
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var locationManager: LocationManager? = null
    private val etaFormatter = SimpleDateFormat("HH:mm", Locale.getDefault())

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        startHeadunitTransportService(HeadunitLinkReceiverService.ACTION_RETRY_BLE)
        attachRealGpsIfPermitted()
    }

    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            runOnUiThread { sessionEngine.setNetworkStatus(NetworkStatus.ONLINE) }
        }

        override fun onLost(network: Network) {
            runOnUiThread { sessionEngine.setNetworkStatus(NetworkStatus.OFFLINE) }
        }
    }

    private val realGpsListener = object : LocationListener {
        override fun onLocationChanged(location: Location) {
            if (isSimRunning) return
            val fix = LocationFix(
                position = GeoPoint(location.latitude, location.longitude),
                speedMps = if (location.hasSpeed()) location.speed.toDouble() else null,
                bearingDegrees = if (location.hasBearing()) location.bearing.toDouble() else null,
                accuracyMeters = if (location.hasAccuracy()) location.accuracy else 20f,
                timestampEpochMs = location.time,
                isSimulated = false
            )
            sessionEngine.onLocationUpdate(fix)
        }

        override fun onProviderDisabled(provider: String) {}
        override fun onProviderEnabled(provider: String) {}

        @Deprecated("Deprecated in API 29")
        override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        appearanceStore = YuaNavAppearanceStore(this)
        appearanceStore.applyThemeAndLocale(applyLocaleNow = false)
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_headunit_main)

        identityStore = LocalDeviceIdentityStore(this, "YN-HU")
        identityStore.getOrCreateIdentityId()
        peerStore = AndroidKeystorePeerStore(this)
        tts = TextToSpeech(this, this)

        bindViews()
        setupControls()
        setupWebHostCallbacks()
        registerNetworkMonitor()
        requestEssentialPermissions()

        applyAppearanceAndLayout()
        restoreDisplayMode()
        handleIncomingIntent(intent)
    }

    override fun onStart() {
        super.onStart()
        if (HeadunitSessionStateHolder.displayMode == HeadunitDisplayMode.SIMULATION_DEV_ONLY &&
            !HeadunitSessionStateHolder.userPausedSimulation &&
            !isSimRunning
        ) {
            startSimulationLoop()
        }
        startHealthAndStalenessWatcher()
    }

    override fun onResume() {
        super.onResume()
        applyAppearanceAndLayout()
        webMapHost.onHostResume()
        HeadunitLinkReceiverService.isForegroundUiVisible = true
        HeadunitLinkReceiverService.onLinkEventListener = { rawText, rawUrl, _ ->
            runOnUiThread { resolveAndPromptIncomingLink(rawText, rawUrl) }
        }
        HeadunitLinkReceiverService.onPairingRequestListener = { peerId, peerName, sas, decide ->
            runOnUiThread { showPairingConfirmDialog(peerId, peerName, sas, decide) }
        }
        HeadunitLinkReceiverService.onTransportStatusListener = { uiState, status ->
            runOnUiThread { updateTransportBadge(uiState, status) }
        }
        GoogleMapsNotificationCompanionService.onCompanionGuidance = { parsed ->
            HeadunitSessionStateHolder.latestCompanionGuidance = parsed
            LargeFontNavigationOverlayService.pushGuidanceUpdate(parsed)
            runOnUiThread {
                if (HeadunitSessionStateHolder.displayMode == HeadunitDisplayMode.COMPANION_SPLIT_OR_ASSIST) {
                    renderCompanionGuidance(parsed)
                }
            }
        }
        updateTransportBadge(
            HeadunitLinkReceiverService.currentLifecycleState,
            HeadunitLinkReceiverService.currentTransportStatus
        )
        refreshIdleInfo()
        refreshOverlayButtonLabel()
    }

    override fun onPause() {
        HeadunitLinkReceiverService.isForegroundUiVisible = false
        webMapHost.onHostPause()
        super.onPause()
    }

    override fun onStop() {
        simLoopJob?.cancel()
        simLoopJob = null
        isSimRunning = false
        healthTickJob?.cancel()
        healthTickJob = null
        super.onStop()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    override fun onDestroy() {
        simLoopJob?.cancel()
        healthTickJob?.cancel()
        webMapHost.destroyHost()
        try {
            val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            cm.unregisterNetworkCallback(networkCallback)
        } catch (_: Exception) {
        }
        try {
            locationManager?.removeUpdates(realGpsListener)
        } catch (_: Exception) {
        }
        tts?.shutdown()
        super.onDestroy()
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            val tag = appearanceStore.effectiveLanguageTag()
            val locale = when {
                tag == "en" -> Locale.US
                tag == "zh-CN" -> Locale.SIMPLIFIED_CHINESE
                tag == "zh-TW" -> Locale.TAIWAN
                Locale.getDefault().language == "en" -> Locale.US
                else -> Locale.TAIWAN
            }
            val res = tts?.setLanguage(locale) ?: TextToSpeech.LANG_NOT_SUPPORTED
            ttsReady = res != TextToSpeech.LANG_MISSING_DATA && res != TextToSpeech.LANG_NOT_SUPPORTED
        }
    }

    private fun bindViews() {
        tvModePill = findViewById(R.id.tvModePill)
        tvTransportBadge = findViewById(R.id.tvTransportBadge)
        btnCycleFont = findViewById(R.id.btnCycleFont)
        btnSplitRatio = findViewById(R.id.btnSplitRatio)

        idleDashboardContainer = findViewById(R.id.idleDashboardContainer)
        tvIdleHeroTitle = findViewById(R.id.tvIdleHeroTitle)
        tvIdleHeroDesc = findViewById(R.id.tvIdleHeroDesc)
        tvIdlePairedSummary = findViewById(R.id.tvIdlePairedSummary)
        tvIdleTransportDetail = findViewById(R.id.tvIdleTransportDetail)
        tvIdleIdentityShort = findViewById(R.id.tvIdleIdentityShort)

        activeWorkspaceContainer = findViewById(R.id.activeWorkspaceContainer)
        guidelineSplit = findViewById(R.id.guidelineSplit)
        panelDivider = findViewById(R.id.panelDivider)
        guidanceScroll = findViewById(R.id.guidanceScroll)
        mapView = findViewById(R.id.mapView)
        simMapControls = findViewById(R.id.simMapControls)
        webPreviewContainer = findViewById(R.id.webPreviewContainer)
        webExternalJumpBar = findViewById(R.id.webExternalJumpBar)
        webMapHost = findViewById(R.id.webMapHost)
        btnWebLayoutToggle = findViewById(R.id.btnWebLayoutToggle)
        companionHostContainer = findViewById(R.id.companionHostContainer)
        btnToggleOverlay = findViewById(R.id.btnToggleOverlay)

        tvSimulationBanner = findViewById(R.id.tvSimulationBanner)
        tvStatusBanner = findViewById(R.id.tvStatusBanner)
        ivNextTurnArrow = findViewById(R.id.ivNextTurnArrow)
        tvNextTurnDistance = findViewById(R.id.tvNextTurnDistance)
        tvNextTurnRoad = findViewById(R.id.tvNextTurnRoad)
        tvRemainingTime = findViewById(R.id.tvRemainingTime)
        tvRemainingDistance = findViewById(R.id.tvRemainingDistance)
        tvEta = findViewById(R.id.tvEta)
        cardCurrentRoad = findViewById(R.id.cardCurrentRoad)
        tvCurrentRoadValue = findViewById(R.id.tvCurrentRoadValue)
        cardFollowingTurn = findViewById(R.id.cardFollowingTurn)
        ivFollowingTurnArrow = findViewById(R.id.ivFollowingTurnArrow)
        tvFollowingDistanceBasis = findViewById(R.id.tvFollowingDistanceBasis)
        tvFollowingTurnRoad = findViewById(R.id.tvFollowingTurnRoad)
        btnSimPauseResume = findViewById(R.id.btnSimPauseResume)
    }

    private fun setupControls() {
        findViewById<MaterialButton>(R.id.btnSettings).setOnClickListener {
            startActivity(Intent(this, HeadunitSettingsActivity::class.java))
        }
        findViewById<MaterialButton>(R.id.btnQuickSettings).setOnClickListener {
            startActivity(Intent(this, HeadunitSettingsActivity::class.java))
        }
        findViewById<MaterialButton>(R.id.btnQuickLanguage).setOnClickListener { showQuickLanguagePicker() }

        findViewById<MaterialButton>(R.id.btnDayNight).setOnClickListener {
            val next = when (appearanceStore.theme) {
                AppThemeOption.DARK -> AppThemeOption.LIGHT
                else -> AppThemeOption.DARK
            }
            appearanceStore.setAndApplyTheme(next)
        }

        btnCycleFont.setOnClickListener {
            val next = when (appearanceStore.headunitPanelFontScale) {
                UiFontScaleOption.STANDARD -> UiFontScaleOption.LARGE
                UiFontScaleOption.LARGE -> UiFontScaleOption.EXTRA_LARGE
                UiFontScaleOption.EXTRA_LARGE -> UiFontScaleOption.STANDARD
            }
            appearanceStore.headunitPanelFontScale = next
            appearanceStore.webViewTextZoomPercent = next.percent
            applyAppearanceAndLayout()
        }

        btnSplitRatio.setOnClickListener {
            val options = HeadunitLayoutOption.entries
            val nextIdx = (options.indexOf(appearanceStore.headunitLayout) + 1) % options.size
            appearanceStore.headunitLayout = options[nextIdx]
            applyAppearanceAndLayout()
        }

        findViewById<MaterialButton>(R.id.btnIdleOpenCompanion).setOnClickListener {
            enterCompanionMode()
        }
        findViewById<MaterialButton>(R.id.btnIdleOpenWebPreview).setOnClickListener {
            openWebPreview(url = null)
        }
        findViewById<MaterialButton>(R.id.btnSimToggle).setOnClickListener {
            enterSimulationMode()
        }

        // Companion controls (A3 Split-Screen / A4 Overlay / Notification Access / Intent Fallback)
        findViewById<MaterialButton>(R.id.btnLaunchSplitMaps).setOnClickListener { launchSplitScreenMaps() }
        btnToggleOverlay.setOnClickListener { toggleLargeFontOverlay() }
        findViewById<MaterialButton>(R.id.btnEnableNotifAccess).setOnClickListener {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        }
        findViewById<MaterialButton>(R.id.btnLaunchMapsHandoff).setOnClickListener { launchNativeGoogleMaps() }

        // WebView controls
        btnWebLayoutToggle.setOnClickListener {
            val nextDesktop = !appearanceStore.webDesktopLayoutEnabled
            appearanceStore.webDesktopLayoutEnabled = nextDesktop
            applyWebLayoutPreference(reload = true)
        }
        findViewById<MaterialButton>(R.id.btnWebReload).setOnClickListener { webMapHost.reload() }
        findViewById<MaterialButton>(R.id.btnWebOpenNativeMaps).setOnClickListener { launchNativeGoogleMaps() }

        // Simulation controls
        findViewById<MaterialButton>(R.id.btnZoomIn).setOnClickListener {
            mapPrefs = mapPrefs.copy(zoomLevel = (mapPrefs.zoomLevel + 0.5f).coerceAtMost(19.0f))
            lastSimSnapshot?.let { mapView.updateState(it, mapPrefs) }
        }
        findViewById<MaterialButton>(R.id.btnZoomOut).setOnClickListener {
            mapPrefs = mapPrefs.copy(zoomLevel = (mapPrefs.zoomLevel - 0.5f).coerceAtLeast(13.0f))
            lastSimSnapshot?.let { mapView.updateState(it, mapPrefs) }
        }
        findViewById<MaterialButton>(R.id.btnRecenter).setOnClickListener { mapView.recenter() }
        btnSimPauseResume.setOnClickListener {
            if (isSimRunning) {
                HeadunitSessionStateHolder.userPausedSimulation = true
                simLoopJob?.cancel()
                isSimRunning = false
                btnSimPauseResume.text = getString(R.string.btn_sim_resume)
            } else {
                HeadunitSessionStateHolder.userPausedSimulation = false
                startSimulationLoop()
                btnSimPauseResume.text = getString(R.string.btn_sim_pause)
            }
        }
        findViewById<MaterialButton>(R.id.btnEndNavigation).setOnClickListener {
            endActiveModeAndReturnIdle()
        }
    }

    private fun setupWebHostCallbacks() {
        webMapHost.onStatusChanged = { ev ->
            runOnUiThread {
                if (ev.externalJumpAttempted) {
                    webExternalJumpBar.visibility = View.VISIBLE
                }
                if (!ev.errorSummary.isNullOrBlank()) {
                    tvStatusBanner.visibility = View.VISIBLE
                    tvStatusBanner.text = ev.errorSummary
                }
            }
        }
        webMapHost.onExternalAppJumpRequested = { rawUrl ->
            Log.i(TAG, "WebView detected external app jump scheme: ${rawUrl.substringBefore(':')}")
            runOnUiThread { webExternalJumpBar.visibility = View.VISIBLE }
        }
        webMapHost.onRequestGeolocationConsent = { origin, grant ->
            runOnUiThread {
                AlertDialog.Builder(this)
                    .setTitle(R.string.web_geo_consent_title)
                    .setMessage(getString(R.string.web_geo_consent_body, origin))
                    .setPositiveButton(android.R.string.ok) { _, _ -> grant(true) }
                    .setNegativeButton(android.R.string.cancel) { _, _ -> grant(false) }
                    .show()
            }
        }
    }

    private fun applyAppearanceAndLayout() {
        val uiScale = appearanceStore.uiFontScale.multiplier
        val panelScale = appearanceStore.headunitPanelFontScale.multiplier

        btnCycleFont.text = "${appearanceStore.headunitPanelFontScale.percent}%"
        btnSplitRatio.text = appearanceStore.headunitLayout.label

        // Apply layout ratio cleanly (65/35, 60/40, 70/30, or Fullscreen 100%)
        val lp = guidelineSplit.layoutParams as ConstraintLayout.LayoutParams
        val layoutOpt = appearanceStore.headunitLayout
        lp.guidePercent = layoutOpt.mapWeightPercent
        guidelineSplit.layoutParams = lp
        val hidePanel = layoutOpt == HeadunitLayoutOption.FULLSCREEN_MAP
        guidanceScroll.visibility = if (hidePanel) View.GONE else View.VISIBLE
        panelDivider.visibility = if (hidePanel) View.GONE else View.VISIBLE

        // Apply YuaNav general UI font scale on Idle screen
        tvIdleHeroTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 24f * uiScale)
        tvIdleHeroDesc.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f * uiScale)

        // Apply dedicated large-font scale (100% / 125% / 150%) to Guidance Panel
        tvNextTurnDistance.setTextSize(TypedValue.COMPLEX_UNIT_SP, 26f * panelScale)
        tvNextTurnRoad.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f * panelScale)
        tvCurrentRoadValue.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f * panelScale)
        tvFollowingTurnRoad.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f * panelScale)
        val metricScale = panelScale.coerceAtMost(1.30f)
        tvRemainingTime.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f * metricScale)
        tvRemainingDistance.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f * metricScale)
        tvEta.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f * metricScale)

        // Apply separate WebView HTML textZoom (honestly noted as HTML UI only)
        webMapHost.setHtmlTextZoomPercent(appearanceStore.webViewTextZoomPercent)
        applyWebLayoutPreference(reload = false)

        // Match native Canvas map day/night palette with current UI night mode
        val isNight = (resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
            android.content.res.Configuration.UI_MODE_NIGHT_YES
        mapPrefs = mapPrefs.copy(dayNightMode = if (isNight) DayNightMode.NIGHT else DayNightMode.DAY)
        lastSimSnapshot?.let { mapView.updateState(it, mapPrefs) }
    }

    private fun applyWebLayoutPreference(reload: Boolean) {
        val desktop = appearanceStore.webDesktopLayoutEnabled
        btnWebLayoutToggle.text = getString(
            if (desktop) R.string.btn_web_desktop_toggle_mobile else R.string.btn_web_desktop_toggle_desktop
        )
        webMapHost.setLayoutPreference(
            if (desktop) WebLayoutPreference.DESKTOP_WIDE else WebLayoutPreference.MOBILE_DEFAULT,
            reloadIfLoaded = reload
        )
    }

    private fun restoreDisplayMode() {
        when (HeadunitSessionStateHolder.displayMode) {
            HeadunitDisplayMode.IDLE_STANDBY -> showIdleMode()
            HeadunitDisplayMode.COMPANION_SPLIT_OR_ASSIST -> enterCompanionMode()
            HeadunitDisplayMode.WEB_PREVIEW_EXPERIMENTAL ->
                openWebPreview(HeadunitSessionStateHolder.activeWebPreviewUrl)
            HeadunitDisplayMode.SIMULATION_DEV_ONLY -> enterSimulationMode()
        }
    }

    private fun showIdleMode() {
        HeadunitSessionStateHolder.displayMode = HeadunitDisplayMode.IDLE_STANDBY
        stopSimulationLoop()
        idleDashboardContainer.visibility = View.VISIBLE
        activeWorkspaceContainer.visibility = View.GONE
        tvSimulationBanner.visibility = View.GONE
        updateModePill(getString(R.string.mode_idle), com.yuanav.ui.R.color.yn_status_neutral_bg, com.yuanav.ui.R.color.yn_status_neutral_fg)
        refreshIdleInfo()
    }

    private fun enterCompanionMode() {
        HeadunitSessionStateHolder.displayMode = HeadunitDisplayMode.COMPANION_SPLIT_OR_ASSIST
        stopSimulationLoop()
        idleDashboardContainer.visibility = View.GONE
        activeWorkspaceContainer.visibility = View.VISIBLE
        mapView.visibility = View.GONE
        simMapControls.visibility = View.GONE
        webPreviewContainer.visibility = View.GONE
        companionHostContainer.visibility = View.VISIBLE
        tvSimulationBanner.visibility = View.GONE
        btnSimPauseResume.visibility = View.GONE
        updateModePill(getString(R.string.mode_companion_short), com.yuanav.ui.R.color.yn_primary_container, com.yuanav.ui.R.color.yn_on_primary_container)
        renderCompanionGuidance(HeadunitSessionStateHolder.latestCompanionGuidance)
        refreshOverlayButtonLabel()
    }

    private fun openWebPreview(url: String?, zoomOverride: Int? = null, desktopOverride: Boolean? = null) {
        HeadunitSessionStateHolder.displayMode = HeadunitDisplayMode.WEB_PREVIEW_EXPERIMENTAL
        stopSimulationLoop()
        idleDashboardContainer.visibility = View.GONE
        activeWorkspaceContainer.visibility = View.VISIBLE
        mapView.visibility = View.GONE
        simMapControls.visibility = View.GONE
        companionHostContainer.visibility = View.GONE
        webPreviewContainer.visibility = View.VISIBLE
        webExternalJumpBar.visibility = View.GONE
        tvSimulationBanner.visibility = View.GONE
        btnSimPauseResume.visibility = View.GONE

        if (zoomOverride != null) {
            appearanceStore.webViewTextZoomPercent = zoomOverride
            webMapHost.setHtmlTextZoomPercent(zoomOverride)
        }
        if (desktopOverride != null) {
            appearanceStore.webDesktopLayoutEnabled = desktopOverride
            applyWebLayoutPreference(reload = false)
        }

        val targetUrl = url ?: HeadunitSessionStateHolder.activeDestination?.let { dest ->
            val pin = dest.pinCoordinate
            val q = if (pin != null) {
                "${pin.lat},${pin.lng}"
            } else {
                dest.query ?: dest.label ?: "Taipei 101"
            }
            GoogleMapsWebSecurityPolicy.buildDirectionsUrl(
                destinationQuery = q,
                appLanguageTag = appearanceStore.effectiveLanguageTag()
            ).url
        } ?: GoogleMapsWebSecurityPolicy.buildDefaultOverviewUrl(appearanceStore.effectiveLanguageTag()).url

        HeadunitSessionStateHolder.activeWebPreviewUrl = targetUrl
        updateModePill(getString(R.string.mode_web_preview), com.yuanav.ui.R.color.yn_status_warn_bg, com.yuanav.ui.R.color.yn_status_warn_fg)
        tvStatusBanner.visibility = View.VISIBLE
        tvStatusBanner.text = getString(R.string.web_preview_banner)

        // Show honest "Unknown" in guidance panel unless notification companion has live data
        renderCompanionGuidance(HeadunitSessionStateHolder.latestCompanionGuidance)
        webMapHost.loadVerifiedUrl(targetUrl)
    }

    private fun enterSimulationMode() {
        HeadunitSessionStateHolder.displayMode = HeadunitDisplayMode.SIMULATION_DEV_ONLY
        HeadunitSessionStateHolder.userPausedSimulation = false
        idleDashboardContainer.visibility = View.GONE
        activeWorkspaceContainer.visibility = View.VISIBLE
        webPreviewContainer.visibility = View.GONE
        companionHostContainer.visibility = View.GONE
        mapView.visibility = View.VISIBLE
        simMapControls.visibility = View.VISIBLE
        tvSimulationBanner.visibility = View.VISIBLE
        tvStatusBanner.visibility = View.GONE
        btnSimPauseResume.visibility = View.VISIBLE
        btnSimPauseResume.text = getString(R.string.btn_sim_pause)
        updateModePill(getString(R.string.mode_simulation), com.yuanav.ui.R.color.yn_status_err_bg, com.yuanav.ui.R.color.yn_status_err_fg)

        if (simPlayer == null) {
            lifecycleScope.launch {
                val demoDest = ResolvedDestination(
                    label = "台北 101（模擬測試）",
                    pinCoordinate = null,
                    viewportHint = null,
                    placeId = null,
                    query = "Taipei 101",
                    origin = null
                )
                val outcome = simProvider.requestRoute(null, demoDest)
                if (outcome is BackendRouteOutcome.Ready) {
                    val player = SimulationDrivePlayer(outcome.route)
                    simPlayer = player
                    sessionEngine.startSession(
                        route = outcome.route,
                        dataMode = DataMode.SIMULATION,
                        providerDisplayName = simProvider.capabilities.displayNameZhTw,
                        attributionText = outcome.attributionText,
                        isSimulated = true
                    )
                    renderSnapshot(sessionEngine.onLocationUpdate(player.sampleAtDistance(0.0, System.currentTimeMillis())))
                    startSimulationLoop()
                }
            }
        } else {
            startSimulationLoop()
        }
    }

    private fun startSimulationLoop() {
        simLoopJob?.cancel()
        val player = simPlayer ?: return
        isSimRunning = true
        simLoopJob = lifecycleScope.launch {
            while (isActive && isSimRunning) {
                val snap = withContext(Dispatchers.Default) {
                    val nextFix = player.advance(0.22)
                    sessionEngine.onLocationUpdate(nextFix)
                }
                renderSnapshot(snap)
                delay(220L)
            }
        }
    }

    private fun stopSimulationLoop() {
        simLoopJob?.cancel()
        simLoopJob = null
        isSimRunning = false
    }

    private fun endActiveModeAndReturnIdle() {
        stopSimulationLoop()
        simPlayer = null
        HeadunitSessionStateHolder.resetToIdle()
        stopService(Intent(this, LargeFontNavigationOverlayService::class.java).apply {
            action = LargeFontNavigationOverlayService.ACTION_HIDE
        })
        showIdleMode()
    }

    private fun startHealthAndStalenessWatcher() {
        healthTickJob?.cancel()
        healthTickJob = lifecycleScope.launch {
            while (isActive) {
                delay(5_000L)
                val comp = HeadunitSessionStateHolder.latestCompanionGuidance
                if (comp != null && GoogleMapsNotificationParser.isStale(comp)) {
                    HeadunitSessionStateHolder.latestCompanionGuidance = null
                    LargeFontNavigationOverlayService.pushGuidanceUpdate(null)
                    if (HeadunitSessionStateHolder.displayMode == HeadunitDisplayMode.COMPANION_SPLIT_OR_ASSIST) {
                        renderCompanionGuidance(null)
                    }
                }
            }
        }
    }

    private fun renderCompanionGuidance(parsed: GoogleMapsNotificationParser.ParsedNotificationGuidance?) {
        val fresh = parsed != null && !GoogleMapsNotificationParser.isStale(parsed)
        if (fresh) {
            val snap = GoogleMapsNotificationParser.toSnapshot(parsed)
            renderSnapshot(snap)
        } else {
            ivNextTurnArrow.maneuver = ManeuverType.UNKNOWN
            tvNextTurnDistance.text = getString(R.string.value_unknown)
            tvNextTurnRoad.text = getString(R.string.companion_waiting_short)
            tvRemainingTime.text = getString(R.string.value_unknown)
            tvRemainingDistance.text = getString(R.string.value_unknown)
            tvEta.text = getString(R.string.value_unknown)
            cardCurrentRoad.visibility = View.GONE
            cardFollowingTurn.visibility = View.GONE
            if (HeadunitSessionStateHolder.displayMode == HeadunitDisplayMode.COMPANION_SPLIT_OR_ASSIST) {
                tvStatusBanner.visibility = View.VISIBLE
                tvStatusBanner.text = getString(R.string.companion_waiting_meta)
            }
        }
    }

    private fun renderSnapshot(snap: NavigationSnapshot) {
        if (HeadunitSessionStateHolder.displayMode == HeadunitDisplayMode.SIMULATION_DEV_ONLY) {
            lastSimSnapshot = snap
            tvSimulationBanner.visibility = View.VISIBLE
            mapView.updateState(snap, mapPrefs)
        } else {
            tvSimulationBanner.visibility = View.GONE
        }

        val next = snap.nextTurn
        ivNextTurnArrow.maneuver = next?.maneuver ?: ManeuverType.UNKNOWN
        tvNextTurnDistance.text = next?.distanceMeters?.let { formatMeters(it) } ?: getString(R.string.value_unknown)
        tvNextTurnRoad.text = next?.roadName ?: getString(R.string.value_unknown)

        tvRemainingTime.text = snap.remainingDurationSeconds?.let { sec: Int -> "${(sec / 60).coerceAtLeast(1)} ${getString(R.string.unit_min)}" }
            ?: getString(R.string.value_unknown)
        tvRemainingDistance.text = snap.remainingDistanceMeters?.let { m: Int -> formatMeters(m) } ?: getString(R.string.value_unknown)
        tvEta.text = snap.etaEpochMs?.let { etaFormatter.format(Date(it)) } ?: getString(R.string.value_unknown)

        // P2 fields: show cleanly ONLY when reliable provider supplies them; hide if unavailable
        val curRoad = snap.currentRoadName
        if (!curRoad.isNullOrBlank()) {
            cardCurrentRoad.visibility = View.VISIBLE
            tvCurrentRoadValue.text = curRoad
        } else {
            cardCurrentRoad.visibility = View.GONE
        }

        val follow = snap.followingTurn
        if (follow != null && !follow.roadName.isNullOrBlank()) {
            cardFollowingTurn.visibility = View.VISIBLE
            ivFollowingTurnArrow.maneuver = follow.maneuver
            val basis = when (follow.distanceBasis) {
                SecondTurnDistanceBasis.FROM_NEXT_TURN -> getString(R.string.basis_from_next_turn)
                SecondTurnDistanceBasis.FROM_CURRENT_POSITION -> getString(R.string.basis_from_vehicle)
                SecondTurnDistanceBasis.UNKNOWN -> ""
            }
            val dist = follow.distanceMeters?.let { formatMeters(it) } ?: getString(R.string.value_unknown)
            tvFollowingDistanceBasis.text = "$basis $dist".trim()
            tvFollowingTurnRoad.text = follow.roadName
        } else {
            cardFollowingTurn.visibility = View.GONE
        }
    }

    private fun updateModePill(text: String, bgColorRes: Int, fgColorRes: Int) {
        tvModePill.text = text
        tvModePill.backgroundTintList = ColorStateList.valueOf(ContextCompat.getColor(this, bgColorRes))
        tvModePill.setTextColor(ContextCompat.getColor(this, fgColorRes))
    }

    private fun updateTransportBadge(uiState: BleLinkUiState, detail: String) {
        val (label, bg, fg) = when (uiState) {
            BleLinkUiState.RADIO_OFF ->
                Triple(getString(R.string.pill_bt_off), com.yuanav.ui.R.color.yn_status_err_bg, com.yuanav.ui.R.color.yn_status_err_fg)
            BleLinkUiState.RECOVERING ->
                Triple(getString(R.string.pill_bt_recovering), com.yuanav.ui.R.color.yn_status_warn_bg, com.yuanav.ui.R.color.yn_status_warn_fg)
            BleLinkUiState.PERMISSION_REQUIRED ->
                Triple(getString(R.string.pill_perm_needed), com.yuanav.ui.R.color.yn_status_warn_bg, com.yuanav.ui.R.color.yn_status_warn_fg)
            BleLinkUiState.CONNECTED ->
                Triple(getString(R.string.pill_ble_connected), com.yuanav.ui.R.color.yn_status_ok_bg, com.yuanav.ui.R.color.yn_status_ok_fg)
            BleLinkUiState.ERROR ->
                Triple(getString(R.string.pill_ble_error), com.yuanav.ui.R.color.yn_status_err_bg, com.yuanav.ui.R.color.yn_status_err_fg)
            else ->
                Triple(getString(R.string.pill_ble_ready), com.yuanav.ui.R.color.yn_status_ok_bg, com.yuanav.ui.R.color.yn_status_ok_fg)
        }
        tvTransportBadge.text = label
        tvTransportBadge.backgroundTintList = ColorStateList.valueOf(ContextCompat.getColor(this, bg))
        tvTransportBadge.setTextColor(ContextCompat.getColor(this, fg))
        tvIdleTransportDetail.text = when (uiState) {
            BleLinkUiState.RADIO_OFF -> getString(R.string.pill_bt_off)
            BleLinkUiState.RECOVERING -> getString(R.string.pill_bt_recovering)
            BleLinkUiState.PERMISSION_REQUIRED -> getString(R.string.pill_perm_needed)
            BleLinkUiState.CONNECTED -> getString(R.string.pill_ble_connected)
            BleLinkUiState.ERROR -> getString(R.string.pill_ble_error)
            else -> getString(R.string.notif_service_running)
        }
    }

    private fun refreshIdleInfo() {
        val pairedCount = peerStore.loadAllPeers().size
        tvIdlePairedSummary.text = getString(R.string.idle_paired_count_fmt, pairedCount)
        tvIdleIdentityShort.text = getString(R.string.idle_identity_fmt, identityStore.getOrCreateIdentityId().take(12))
    }

    private fun refreshOverlayButtonLabel() {
        btnToggleOverlay.text = getString(
            if (HeadunitSessionStateHolder.overlayActive) R.string.btn_toggle_overlay_off
            else R.string.btn_toggle_overlay_on
        )
    }

    private fun toggleLargeFontOverlay() {
        if (HeadunitSessionStateHolder.overlayActive) {
            startService(Intent(this, LargeFontNavigationOverlayService::class.java).apply {
                action = LargeFontNavigationOverlayService.ACTION_HIDE
            })
            HeadunitSessionStateHolder.overlayActive = false
            refreshOverlayButtonLabel()
            return
        }
        if (!Settings.canDrawOverlays(this)) {
            AlertDialog.Builder(this)
                .setTitle(R.string.btn_toggle_overlay_on)
                .setMessage(R.string.msg_overlay_perm_needed)
                .setPositiveButton(android.R.string.ok) { _, _ ->
                    startActivity(LocalMapsEmbeddingProbe.buildOverlayPermissionIntent(packageName))
                }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
            return
        }
        startService(Intent(this, LargeFontNavigationOverlayService::class.java).apply {
            action = LargeFontNavigationOverlayService.ACTION_SHOW
        })
        HeadunitSessionStateHolder.overlayActive = true
        refreshOverlayButtonLabel()
    }

    private fun launchSplitScreenMaps() {
        val dest = HeadunitSessionStateHolder.activeDestination
        val uri = if (dest != null) {
            Uri.parse(GoogleMapsIntentHandoffProvider.buildNavigationUri(dest))
        } else {
            Uri.parse("https://www.google.com/maps/")
        }
        val intent = LocalMapsEmbeddingProbe.buildSplitScreenGoogleMapsIntent(uri)
        try {
            startActivity(intent)
            Toast.makeText(this, R.string.msg_split_hint, Toast.LENGTH_LONG).show()
        } catch (_: Exception) {
            Toast.makeText(this, R.string.msg_maps_not_installed, Toast.LENGTH_LONG).show()
            openWebPreview(null)
        }
    }

    private fun launchNativeGoogleMaps() {
        val dest = HeadunitSessionStateHolder.activeDestination
        val uri = if (dest != null) {
            Uri.parse(GoogleMapsIntentHandoffProvider.buildNavigationUri(dest))
        } else {
            Uri.parse("https://www.google.com/maps/")
        }
        val intent = Intent(Intent.ACTION_VIEW, uri).apply {
            setPackage(GoogleMapsIntentHandoffProvider.GOOGLE_MAPS_PACKAGE)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        try {
            startActivity(intent)
        } catch (_: Exception) {
            Toast.makeText(this, R.string.msg_maps_not_installed, Toast.LENGTH_LONG).show()
            openWebPreview(null)
        }
    }

    private fun handleIncomingIntent(intent: Intent?) {
        when (intent?.action) {
            HeadunitLinkReceiverService.ACTION_INCOMING_SHARE_LINK -> {
                val rawText = intent.getStringExtra(HeadunitLinkReceiverService.EXTRA_RAW_TEXT) ?: return
                val rawUrl = intent.getStringExtra(HeadunitLinkReceiverService.EXTRA_RAW_URL)
                resolveAndPromptIncomingLink(rawText, rawUrl)
            }
            ACTION_OPEN_WEB_PREVIEW -> {
                val url = intent.getStringExtra(EXTRA_WEB_URL)
                val zoom = if (intent.hasExtra(EXTRA_WEB_ZOOM)) intent.getIntExtra(EXTRA_WEB_ZOOM, 125) else null
                val desktop = if (intent.hasExtra(EXTRA_WEB_DESKTOP)) intent.getBooleanExtra(EXTRA_WEB_DESKTOP, false) else null
                openWebPreview(url, zoom, desktop)
            }
            ACTION_OPEN_COMPANION -> enterCompanionMode()
            ACTION_OPEN_SIMULATION -> enterSimulationMode()
            ACTION_RUN_EMBEDDING_PROBE -> runAndLogEmbeddingProbe()
        }
    }

    private fun runAndLogEmbeddingProbe() {
        val report = LocalMapsEmbeddingProbe.runNonPrivilegedProbe(this, HeadunitSettingsActivity::class.java)
        Log.i(TAG, "EMBEDDING_PROBE_REPORT: sdk=${report.androidSdkInt}, mapsInstalled=${report.googleMapsInstalled}, " +
            "mapsVersion=${report.googleMapsVersion}, a1Supported=${report.a1ActivityEmbeddingCrossAppSupported}, " +
            "a2VdCreated=${report.a2VirtualDisplayCreated}, a2OwnAllowed=${report.a2OwnActivityAllowedOnVirtualDisplay}, " +
            "a2ExternalAllowed=${report.a2ExternalThirdPartyAllowedOnVirtualDisplay}, a2Detail=${report.a2ExternalProbeDetail}")
    }

    private fun resolveAndPromptIncomingLink(rawText: String, rawUrl: String?) {
        lifecycleScope.launch {
            val res = withContext(Dispatchers.IO) {
                linkResolver.resolve(rawText, rawUrl)
            }
            val fallbackDest = ResolvedDestination(
                label = rawText.lines().firstOrNull()?.take(60) ?: "Google Maps",
                pinCoordinate = null,
                viewportHint = null,
                placeId = null,
                query = rawText.lines().firstOrNull()?.take(120),
                origin = null
            )
            val destination = when (res) {
                is LinkResolutionResult.Resolved -> res.destination
                is LinkResolutionResult.NeedsConfirmation -> res.destination ?: fallbackDest
                is LinkResolutionResult.RejectedSecurity, is LinkResolutionResult.Failed -> fallbackDest
            }
            showDestinationConfirmationDialog(destination)
        }
    }

    private fun showDestinationConfirmationDialog(dest: ResolvedDestination) {
        val isNavigating = HeadunitSessionStateHolder.displayMode != HeadunitDisplayMode.IDLE_STANDBY
        val titleRes = if (isNavigating) R.string.dest_dialog_replace_title else R.string.dest_dialog_title
        val pin = dest.pinCoordinate
        val coordText = if (pin != null) {
            String.format(Locale.US, "%.5f, %.5f", pin.lat, pin.lng)
        } else {
            getString(R.string.value_unknown)
        }
        AlertDialog.Builder(this)
            .setTitle(titleRes)
            .setMessage(getString(R.string.dest_dialog_body_fmt, dest.label ?: "Google Maps", coordText))
            .setPositiveButton(R.string.btn_dest_native_maps) { _, _ ->
                HeadunitSessionStateHolder.activeDestination = dest
                enterCompanionMode()
                launchNativeGoogleMaps()
            }
            .setNeutralButton(R.string.btn_dest_split_companion) { _, _ ->
                HeadunitSessionStateHolder.activeDestination = dest
                enterCompanionMode()
                launchSplitScreenMaps()
            }
            .setNegativeButton(
                if (isNavigating) R.string.btn_dest_keep_current else R.string.btn_dest_web_preview
            ) { _, _ ->
                if (!isNavigating) {
                    HeadunitSessionStateHolder.activeDestination = dest
                    openWebPreview(null)
                }
            }
            .show()
    }

    private fun showPairingConfirmDialog(
        peerId: String,
        peerName: String,
        sas: String,
        decide: (Boolean) -> Unit
    ) {
        AlertDialog.Builder(this)
            .setTitle(R.string.pair_req_title)
            .setMessage(getString(R.string.pair_req_body_fmt, peerName, sas))
            .setCancelable(false)
            .setPositiveButton(R.string.btn_pair_approve) { _, _ ->
                decide(true)
                refreshIdleInfo()
            }
            .setNegativeButton(R.string.btn_pair_reject) { _, _ -> decide(false) }
            .show()
    }

    private fun showQuickLanguagePicker() {
        val options = arrayOf(
            getString(R.string.lang_system),
            getString(R.string.lang_zh_tw),
            getString(R.string.lang_zh_cn),
            getString(R.string.lang_en)
        )
        val values = listOf(
            AppLanguageOption.FOLLOW_SYSTEM,
            AppLanguageOption.ZH_TW,
            AppLanguageOption.ZH_CN,
            AppLanguageOption.ENGLISH
        )
        val checked = values.indexOf(appearanceStore.language).coerceAtLeast(0)
        AlertDialog.Builder(this)
            .setTitle(R.string.pref_language)
            .setSingleChoiceItems(options, checked) { dialog, which ->
                appearanceStore.setAndApplyLanguage(values[which])
                startHeadunitTransportService(HeadunitLinkReceiverService.ACTION_REFRESH_LOCALE)
                dialog.dismiss()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun requestEssentialPermissions() {
        val needed = mutableListOf<String>()
        needed.addAll(BleCapabilityInspector.requiredPermissionsForPeripheral())
        needed.add(Manifest.permission.ACCESS_FINE_LOCATION)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            needed.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        val missing = needed.distinct().filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        startHeadunitTransportService(HeadunitLinkReceiverService.ACTION_START_BLE)
        if (missing.isNotEmpty()) {
            permissionLauncher.launch(missing.toTypedArray())
        } else {
            attachRealGpsIfPermitted()
        }
    }

    private fun startHeadunitTransportService(action: String) {
        val intent = Intent(this, HeadunitLinkReceiverService::class.java).apply { this.action = action }
        try {
            startService(intent)
        } catch (_: Exception) {
            try {
                ContextCompat.startForegroundService(this, intent)
            } catch (_: Exception) {
            }
        }
    }

    private fun attachRealGpsIfPermitted() {
        val hasFine = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
        if (!hasFine) return
        val lm = getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return
        locationManager = lm
        try {
            if (lm.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
                lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1_000L, 2f, realGpsListener)
            }
        } catch (_: Exception) {
        }
    }

    private fun registerNetworkMonitor() {
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        val caps = cm.getNetworkCapabilities(cm.activeNetwork)
        val online = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
        sessionEngine.setNetworkStatus(if (online) NetworkStatus.ONLINE else NetworkStatus.OFFLINE)
        try {
            cm.registerDefaultNetworkCallback(networkCallback)
        } catch (_: Exception) {
        }
    }

    private fun formatMeters(m: Int): String = when {
        m >= 1000 -> String.format(Locale.US, "%.1f %s", m / 1000.0, getString(R.string.unit_km))
        else -> "$m ${getString(R.string.unit_m)}"
    }
}
