/*
 * SPDX-License-Identifier: AGPL-3.0-only
 * Copyright (C) 2026 YuaNav Contributors
 */
package com.yuanav.headunit

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.content.res.Configuration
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
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.constraintlayout.widget.ConstraintSet
import androidx.constraintlayout.widget.Guideline
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import com.google.android.material.button.MaterialButton
import com.yuanav.backend.BackendRouteOutcome
import com.yuanav.backend.GoogleMapsIntentHandoffProvider
import com.yuanav.backend.GoogleMapsNotificationParser
import com.yuanav.backend.HeadunitEnvironmentPolicy
import com.yuanav.backend.OpenHeadunitNavContract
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
import com.yuanav.navigation.NavigationCoordinator
import com.yuanav.navigation.NavigationPreferences
import com.yuanav.navigation.NavigationSessionEngine
import com.yuanav.navigation.NavigationSnapshot
import com.yuanav.navigation.NetworkStatus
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
 * YuaNav Headunit Cockpit Experience (v0.1.0-alpha.5, ADR-012).
 *
 * Preserves alpha.4's praised low-glare cockpit aesthetic while delivering:
 * - Responsive layouts across 800×480 to 1920×1080, Tab S9, and S25 Ultra phone portrait/landscape
 *   with DisplayCutout + SystemBars WindowInsets and zero clipping up to 200% native font scale.
 * - Centralized [NavigationCoordinator]: default navigation mode (`AA_SELF_MODE` / `GOOGLE_MAPS_NATIVE`
 *   / `ASK_EACH_TIME`), automatic launch on BLE destination reception (idempotent deduplication),
 *   and verified arrival auto-return to standby (BAL-compliant on Android 10-17).
 * - Route C/D Open Headunit adjacent split-screen co-pilot (`no_ui=true` + `FLAG_ACTIVITY_LAUNCH_ADJACENT`)
 *   and fixed Foreground + WindowContext large-font overlay backup.
 */
class HeadunitMainActivity : AppCompatActivity(), TextToSpeech.OnInitListener {

    companion object {
        const val ACTION_OPEN_WEB_PREVIEW = "com.yuanav.headunit.OPEN_WEB_PREVIEW"
        const val ACTION_OPEN_COMPANION = "com.yuanav.headunit.OPEN_COMPANION"
        const val ACTION_OPEN_AA_BRIDGE = "com.yuanav.headunit.OPEN_AA_BRIDGE"
        const val ACTION_OPEN_SIMULATION = "com.yuanav.headunit.OPEN_SIMULATION"
        const val ACTION_RUN_EMBEDDING_PROBE = "com.yuanav.headunit.RUN_EMBEDDING_PROBE"
        const val EXTRA_WEB_URL = "extra_web_url"
        const val EXTRA_WEB_ZOOM = "extra_web_zoom"
        const val EXTRA_WEB_DESKTOP = "extra_web_desktop"
        private const val TAG = "YuaNavHeadunit"
    }

    private lateinit var rootContainer: View
    private lateinit var topAutomotiveBarContainer: LinearLayout
    private lateinit var topBarPrimaryGroup: LinearLayout
    private lateinit var topBarControlsGroup: LinearLayout
    private lateinit var tvModePill: TextView
    private lateinit var tvTransportBadge: TextView
    private lateinit var btnCycleFont: MaterialButton
    private lateinit var btnSplitRatio: MaterialButton

    private lateinit var arrivalReturnBanner: View
    private lateinit var tvArrivalBannerText: TextView

    private lateinit var idleDashboardContainer: View
    private lateinit var idleColumnsContainer: LinearLayout
    private lateinit var idleLeftCard: View
    private lateinit var idleLeftCardInner: View
    private lateinit var idleRightColumn: View
    private lateinit var tvIdleHeroTitle: TextView
    private lateinit var tvIdleHeroDesc: TextView
    private lateinit var tvIdleDestinationChip: TextView
    private lateinit var btnIdlePrimaryLaunch: MaterialButton
    private lateinit var tvIdlePairedSummary: TextView
    private lateinit var tvIdleTransportDetail: TextView
    private lateinit var tvIdleIdentityShort: TextView
    private lateinit var tvEnvGmsMaps: TextView
    private lateinit var tvEnvAaStatus: TextView
    private lateinit var tvEnvReceiverStatus: TextView

    private lateinit var activeWorkspaceContainer: ConstraintLayout
    private lateinit var guidelineSplit: Guideline
    private lateinit var guidelineSplitH: Guideline
    private lateinit var panelDivider: View
    private lateinit var mapContainer: View
    private lateinit var guidanceScroll: View
    private lateinit var mapView: YuaNavMapView
    private lateinit var simMapControls: View
    private lateinit var webPreviewContainer: View
    private lateinit var webExternalJumpBar: View
    private lateinit var webMapHost: GoogleMapsWebHostView
    private lateinit var btnWebLayoutToggle: MaterialButton
    private lateinit var companionHostContainer: View
    private lateinit var tvStageRouteBadge: TextView
    private lateinit var tvStageDestination: TextView
    private lateinit var tvStageSessionStatus: TextView
    private lateinit var btnToggleOverlay: MaterialButton

    private lateinit var tvSimulationBanner: TextView
    private lateinit var tvTelemetrySourceBadge: TextView
    private lateinit var tvStatusBanner: TextView
    private lateinit var cardTelemetryWaiting: View
    private lateinit var cardNextTurn: View
    private lateinit var cardTripSummary: View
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

    private val coordinator: NavigationCoordinator get() = HeadunitSessionStateHolder.coordinator
    private val linkResolver = GoogleMapsLinkResolver()
    private val simProvider = SimulatedTaipeiBackendProvider()
    private val sessionEngine = NavigationSessionEngine()

    private var aaTelemetryReceiver: BroadcastReceiver? = null
    private var simPlayer: SimulationDrivePlayer? = null
    private var simLoopJob: Job? = null
    private var healthTickJob: Job? = null
    private var returnCountdownJob: Job? = null
    private var pendingResolvedDestinationByGen = LinkedHashMap<Long, ResolvedDestination>()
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
        applyWindowInsetsSupport()
        setupControls()
        setupWebHostCallbacks()
        registerNetworkMonitor()
        registerAaTelemetryBridge()
        requestEssentialPermissions()

        refreshEnvironmentReadiness()
        applyAppearanceAndLayout()
        restoreDisplayMode()
        handleIncomingIntent(intent)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        applyAppearanceAndLayout()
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
        refreshEnvironmentReadiness()
        applyAppearanceAndLayout()
        webMapHost.onHostResume()
        HeadunitLinkReceiverService.isForegroundUiVisible = true
        HeadunitLinkReceiverService.onLinkEventListener = { msgId, rawText, rawUrl, peerId ->
            runOnUiThread { handleIncomingBleShare(msgId, rawText, rawUrl, peerId) }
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
                if (parsed != null) {
                    val gen = coordinator.snapshot().sessionGeneration
                    val acts = coordinator.onNativeMapsNotificationUpdate(
                        generation = gen,
                        isExplicitArrivalText = parsed.isExplicitFinalArrival,
                        isRerouting = parsed.isRerouting,
                        policy = buildCoordinatorPolicy(),
                        caps = buildCapabilities()
                    )
                    executeCoordinatorActions(acts)
                }
                if (HeadunitSessionStateHolder.displayMode == HeadunitDisplayMode.COMPANION_SPLIT_OR_ASSIST ||
                    HeadunitSessionStateHolder.displayMode == HeadunitDisplayMode.ANDROID_AUTO_SELF_MODE
                ) {
                    renderActiveRealTelemetry()
                }
            }
        }
        GoogleMapsNotificationCompanionService.onNavNotificationRemoved = {
            runOnUiThread {
                val gen = coordinator.snapshot().sessionGeneration
                val acts = coordinator.onNativeMapsNotificationRemoved(
                    generation = gen,
                    policy = buildCoordinatorPolicy(),
                    caps = buildCapabilities()
                )
                executeCoordinatorActions(acts)
                if (HeadunitSessionStateHolder.displayMode == HeadunitDisplayMode.COMPANION_SPLIT_OR_ASSIST ||
                    HeadunitSessionStateHolder.displayMode == HeadunitDisplayMode.ANDROID_AUTO_SELF_MODE
                ) {
                    renderActiveRealTelemetry()
                }
            }
        }
        updateTransportBadge(
            HeadunitLinkReceiverService.currentLifecycleState,
            HeadunitLinkReceiverService.currentTransportStatus
        )
        refreshIdleInfo()
        refreshStageHeader()
        refreshOverlayButtonLabel()
        if (HeadunitSessionStateHolder.lastEnvSnapshot?.openHeadunitInstalled == true) {
            OpenHeadunitBridge.querySessionState(this)
        }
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
        returnCountdownJob?.cancel()
        aaTelemetryReceiver?.let { runCatching { unregisterReceiver(it) } }
        aaTelemetryReceiver = null
        webMapHost.destroyHost()
        runCatching {
            val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            cm.unregisterNetworkCallback(networkCallback)
        }
        runCatching { locationManager?.removeUpdates(realGpsListener) }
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
        rootContainer = findViewById(R.id.rootContainer)
        topAutomotiveBarContainer = findViewById(R.id.topAutomotiveBarContainer)
        topBarPrimaryGroup = findViewById(R.id.topBarPrimaryGroup)
        topBarControlsGroup = findViewById(R.id.topBarControlsGroup)
        tvModePill = findViewById(R.id.tvModePill)
        tvTransportBadge = findViewById(R.id.tvTransportBadge)
        btnCycleFont = findViewById(R.id.btnCycleFont)
        btnSplitRatio = findViewById(R.id.btnSplitRatio)

        arrivalReturnBanner = findViewById(R.id.arrivalReturnBanner)
        tvArrivalBannerText = findViewById(R.id.tvArrivalBannerText)

        idleDashboardContainer = findViewById(R.id.idleDashboardContainer)
        idleColumnsContainer = findViewById(R.id.idleColumnsContainer)
        idleLeftCard = findViewById(R.id.idleLeftCard)
        idleLeftCardInner = findViewById(R.id.idleLeftCardInner)
        idleRightColumn = findViewById(R.id.idleRightColumn)
        tvIdleHeroTitle = findViewById(R.id.tvIdleHeroTitle)
        tvIdleHeroDesc = findViewById(R.id.tvIdleHeroDesc)
        tvIdleDestinationChip = findViewById(R.id.tvIdleDestinationChip)
        btnIdlePrimaryLaunch = findViewById(R.id.btnIdlePrimaryLaunch)
        tvIdlePairedSummary = findViewById(R.id.tvIdlePairedSummary)
        tvIdleTransportDetail = findViewById(R.id.tvIdleTransportDetail)
        tvIdleIdentityShort = findViewById(R.id.tvIdleIdentityShort)
        tvEnvGmsMaps = findViewById(R.id.tvEnvGmsMaps)
        tvEnvAaStatus = findViewById(R.id.tvEnvAaStatus)
        tvEnvReceiverStatus = findViewById(R.id.tvEnvReceiverStatus)

        activeWorkspaceContainer = findViewById(R.id.activeWorkspaceContainer)
        guidelineSplit = findViewById(R.id.guidelineSplit)
        guidelineSplitH = findViewById(R.id.guidelineSplitH)
        panelDivider = findViewById(R.id.panelDivider)
        mapContainer = findViewById(R.id.mapContainer)
        guidanceScroll = findViewById(R.id.guidanceScroll)
        mapView = findViewById(R.id.mapView)
        simMapControls = findViewById(R.id.simMapControls)
        webPreviewContainer = findViewById(R.id.webPreviewContainer)
        webExternalJumpBar = findViewById(R.id.webExternalJumpBar)
        webMapHost = findViewById(R.id.webMapHost)
        btnWebLayoutToggle = findViewById(R.id.btnWebLayoutToggle)
        companionHostContainer = findViewById(R.id.companionHostContainer)
        tvStageRouteBadge = findViewById(R.id.tvStageRouteBadge)
        tvStageDestination = findViewById(R.id.tvStageDestination)
        tvStageSessionStatus = findViewById(R.id.tvStageSessionStatus)
        btnToggleOverlay = findViewById(R.id.btnToggleOverlay)

        tvSimulationBanner = findViewById(R.id.tvSimulationBanner)
        tvTelemetrySourceBadge = findViewById(R.id.tvTelemetrySourceBadge)
        tvStatusBanner = findViewById(R.id.tvStatusBanner)
        cardTelemetryWaiting = findViewById(R.id.cardTelemetryWaiting)
        cardNextTurn = findViewById(R.id.cardNextTurn)
        cardTripSummary = findViewById(R.id.cardTripSummary)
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

    private fun applyWindowInsetsSupport() {
        ViewCompat.setOnApplyWindowInsetsListener(rootContainer) { view, insets ->
            val safe = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            view.setPadding(safe.left, safe.top, safe.right, safe.bottom)
            insets
        }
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
                UiFontScaleOption.EXTRA_LARGE -> UiFontScaleOption.SUPER_LARGE
                UiFontScaleOption.SUPER_LARGE -> UiFontScaleOption.STANDARD
            }
            appearanceStore.headunitPanelFontScale = next
            appearanceStore.webViewTextZoomPercent = next.percent.coerceAtMost(150)
            applyAppearanceAndLayout()
        }

        btnSplitRatio.setOnClickListener {
            val options = HeadunitLayoutOption.entries
            val nextIdx = (options.indexOf(appearanceStore.headunitLayout) + 1) % options.size
            appearanceStore.headunitLayout = options[nextIdx]
            applyAppearanceAndLayout()
        }

        findViewById<MaterialButton>(R.id.btnArrivalCancelReturn).setOnClickListener {
            cancelArrivalCountdownUi()
        }
        findViewById<MaterialButton>(R.id.btnArrivalReturnNow).setOnClickListener {
            cancelArrivalCountdownUi()
            endActiveModeAndReturnIdle()
        }

        btnIdlePrimaryLaunch.setOnClickListener {
            val defaultMode = NavigationCoordinator.DefaultNavMode.fromName(appearanceStore.defaultNavigationModeName)
            val eval = HeadunitSessionStateHolder.lastEnvEvaluation
            when {
                defaultMode == NavigationCoordinator.DefaultNavMode.AA_SELF_MODE &&
                    eval?.recommendedRoute == HeadunitEnvironmentPolicy.RecommendedNavRoute.ROUTE_D_LOCAL_AA_SELF_MODE -> {
                    val acts = coordinator.onManualStartMode(
                        NavigationCoordinator.DefaultNavMode.AA_SELF_MODE,
                        HeadunitSessionStateHolder.activeDestination?.toCoordinatorContext(),
                        buildCoordinatorPolicy(),
                        buildCapabilities()
                    )
                    executeCoordinatorActions(acts)
                }
                defaultMode == NavigationCoordinator.DefaultNavMode.GOOGLE_MAPS_NATIVE &&
                    HeadunitSessionStateHolder.lastEnvSnapshot?.mapsInstalled == true -> {
                    val acts = coordinator.onManualStartMode(
                        NavigationCoordinator.DefaultNavMode.GOOGLE_MAPS_NATIVE,
                        HeadunitSessionStateHolder.activeDestination?.toCoordinatorContext(),
                        buildCoordinatorPolicy(),
                        buildCapabilities()
                    )
                    executeCoordinatorActions(acts)
                }
                eval?.recommendedRoute == HeadunitEnvironmentPolicy.RecommendedNavRoute.ROUTE_D_LOCAL_AA_SELF_MODE -> {
                    enterAaSelfModeBridge()
                    triggerAaSelfModeLaunch()
                }
                eval?.recommendedRoute == HeadunitEnvironmentPolicy.RecommendedNavRoute.ROUTE_F1_SPLIT_SCREEN_MAPS -> {
                    enterCompanionMode()
                    launchSplitScreenMaps()
                }
                eval?.recommendedRoute == HeadunitEnvironmentPolicy.RecommendedNavRoute.NATIVE_MAPS_HANDOFF -> {
                    enterCompanionMode()
                    launchNativeGoogleMaps()
                }
                else -> showEnvironmentSetupGuideDialog()
            }
        }
        findViewById<MaterialButton>(R.id.btnIdleOpenCompanion).setOnClickListener {
            if (HeadunitSessionStateHolder.lastEnvEvaluation?.recommendedRoute ==
                HeadunitEnvironmentPolicy.RecommendedNavRoute.ROUTE_D_LOCAL_AA_SELF_MODE
            ) {
                enterAaSelfModeBridge()
            } else {
                enterCompanionMode()
            }
        }
        findViewById<MaterialButton>(R.id.btnIdleNativeMaps).setOnClickListener {
            launchNativeGoogleMaps()
        }
        findViewById<MaterialButton>(R.id.btnEnvSetupGuide).setOnClickListener {
            showEnvironmentSetupGuideDialog()
        }
        findViewById<MaterialButton>(R.id.btnSimToggle).setOnClickListener {
            enterSimulationMode()
        }

        findViewById<MaterialButton>(R.id.btnStageAaSelfMode).setOnClickListener { triggerAaSelfModeLaunch() }
        findViewById<MaterialButton>(R.id.btnStageAaSettings).setOnClickListener {
            if (!OpenHeadunitBridge.openAndroidAutoSettings(this)) {
                showEnvironmentSetupGuideDialog()
            }
        }
        findViewById<MaterialButton>(R.id.btnLaunchSplitMaps).setOnClickListener { launchSplitScreenMaps() }
        btnToggleOverlay.setOnClickListener { toggleLargeFontOverlay() }
        findViewById<MaterialButton>(R.id.btnEnableNotifAccess).setOnClickListener {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        }
        findViewById<MaterialButton>(R.id.btnLaunchMapsHandoff).setOnClickListener { launchNativeGoogleMaps() }

        btnWebLayoutToggle.setOnClickListener {
            val nextDesktop = !appearanceStore.webDesktopLayoutEnabled
            appearanceStore.webDesktopLayoutEnabled = nextDesktop
            applyWebLayoutPreference(reload = true)
        }
        findViewById<MaterialButton>(R.id.btnWebReload).setOnClickListener { webMapHost.reload() }
        findViewById<MaterialButton>(R.id.btnWebOpenNativeMaps).setOnClickListener { launchNativeGoogleMaps() }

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
            val acts = coordinator.onUserCancelNavigation(buildCoordinatorPolicy(), buildCapabilities())
            if (acts.isEmpty()) {
                endActiveModeAndReturnIdle()
            } else {
                executeCoordinatorActions(acts)
            }
        }
    }

    private fun buildCoordinatorPolicy(): NavigationCoordinator.Policy = NavigationCoordinator.Policy(
        defaultMode = NavigationCoordinator.DefaultNavMode.fromName(appearanceStore.defaultNavigationModeName),
        autoStartOnBleReceive = appearanceStore.autoStartOnBleReceive,
        confirmReplaceWhileNavigating = appearanceStore.confirmReplaceWhileNavigating,
        fallbackToNativeMapsOnAaFailure = appearanceStore.fallbackToNativeMapsOnAaFailure,
        aaPresentation = NavigationCoordinator.AaLaunchPresentation.fromName(appearanceStore.aaLaunchPresentationName),
        autoReturnHomeOnArrival = appearanceStore.autoReturnHomeOnArrival,
        arrivalReturnDelaySeconds = appearanceStore.arrivalReturnDelaySeconds,
        autoReturnHomeOnManualCancel = appearanceStore.autoReturnHomeOnManualCancel
    )

    private fun buildCapabilities(): NavigationCoordinator.EnvironmentCapabilities {
        val snap = HeadunitSessionStateHolder.lastEnvSnapshot
        val aaReady = snap != null && snap.gmsInstalled && snap.mapsInstalled &&
            snap.androidAutoInstalled && snap.openHeadunitInstalled
        return NavigationCoordinator.EnvironmentCapabilities(
            aaSelfModeReady = aaReady,
            nativeGoogleMapsReady = snap?.mapsInstalled == true,
            notificationAccessGranted = GoogleMapsNotificationCompanionService.isConnected,
            yuaNavInForeground = HeadunitLinkReceiverService.isForegroundUiVisible
        )
    }

    private fun ResolvedDestination.toCoordinatorContext(): NavigationCoordinator.DestinationContext =
        NavigationCoordinator.DestinationContext(
            label = label ?: query ?: "Google Maps",
            query = query,
            lat = pinCoordinate?.lat,
            lng = pinCoordinate?.lng,
            hasIntermediateWaypoints = waypoints.isNotEmpty()
        )

    private fun handleIncomingBleShare(
        messageId: String,
        rawText: String,
        rawUrl: String?,
        peerId: String
    ) {
        val actions = coordinator.onIncomingBleShare(
            NavigationCoordinator.IncomingShare(
                messageId = messageId,
                rawText = rawText,
                rawUrl = rawUrl,
                peerIdentityId = peerId
            )
        )
        executeCoordinatorActions(actions)
    }

    private fun executeCoordinatorActions(actions: List<NavigationCoordinator.Action>) {
        for (action in actions) {
            when (action) {
                is NavigationCoordinator.Action.StartResolve -> {
                    resolveIncomingShareAsync(action.generation, action.share)
                }
                is NavigationCoordinator.Action.PromptModeChooser -> {
                    val dest = pendingResolvedDestinationByGen[action.generation]
                        ?: HeadunitSessionStateHolder.activeDestination
                        ?: ResolvedDestination(action.destination.label, null, null, null, action.destination.query, null)
                    showDestinationConfirmationDialog(dest, isReplacement = false)
                }
                is NavigationCoordinator.Action.PromptReplaceConfirmation -> {
                    val incoming = pendingResolvedDestinationByGen[action.generation]
                        ?: ResolvedDestination(action.incoming.label, null, null, null, action.incoming.query, null)
                    showReplaceDestinationDialog(incoming)
                }
                is NavigationCoordinator.Action.LaunchAaSelfMode -> {
                    val resolved = pendingResolvedDestinationByGen.remove(action.generation)
                        ?: HeadunitSessionStateHolder.activeDestination
                        ?: ResolvedDestination(action.destination.label, null, null, null, action.destination.query, null)
                    HeadunitSessionStateHolder.activeDestination = resolved
                    enterAaSelfModeBridge()
                    val preferSplit = action.presentation == NavigationCoordinator.AaLaunchPresentation.SPLIT_SCREEN_ADJACENT
                    triggerAaSelfModeLaunch(preferAdjacentSplit = preferSplit)
                    if (!preferSplit && Settings.canDrawOverlays(this)) {
                        startOverlayForegroundService(LargeFontNavigationOverlayService.ACTION_SHOW)
                        HeadunitSessionStateHolder.overlayActive = true
                        refreshOverlayButtonLabel()
                    }
                    Toast.makeText(
                        this,
                        getString(R.string.msg_auto_started_aa, action.destination.label),
                        Toast.LENGTH_SHORT
                    ).show()
                }
                is NavigationCoordinator.Action.LaunchNativeMaps -> {
                    val resolved = pendingResolvedDestinationByGen.remove(action.generation)
                        ?: HeadunitSessionStateHolder.activeDestination
                        ?: ResolvedDestination(action.destination.label, null, null, null, action.destination.query, null)
                    HeadunitSessionStateHolder.activeDestination = resolved
                    enterCompanionMode()
                    launchNativeGoogleMaps()
                    Toast.makeText(
                        this,
                        getString(R.string.msg_auto_started_maps, action.destination.label),
                        Toast.LENGTH_SHORT
                    ).show()
                }
                is NavigationCoordinator.Action.ScheduleReturnHome -> {
                    startArrivalCountdownUi(action.generation, action.delayMs)
                }
                NavigationCoordinator.Action.CancelScheduledReturnHome -> {
                    cancelArrivalCountdownUi()
                }
                is NavigationCoordinator.Action.ReturnHomeDirectly -> {
                    cancelArrivalCountdownUi()
                    endActiveModeAndReturnIdle()
                }
                is NavigationCoordinator.Action.PostReturnHomeNotification -> {
                    cancelArrivalCountdownUi()
                    HeadunitLinkReceiverService.postReturnToYuaNavNotification(this, action.reason)
                    endActiveModeAndReturnIdle()
                }
                is NavigationCoordinator.Action.SurfaceError -> {
                    Toast.makeText(this, action.reason, Toast.LENGTH_LONG).show()
                    if (action.aaNeedsSetup) {
                        showEnvironmentSetupGuideDialog()
                    }
                }
                NavigationCoordinator.Action.ClearSessionTelemetry -> {
                    HeadunitSessionStateHolder.latestAaTelemetry = null
                    HeadunitSessionStateHolder.latestCompanionGuidance = null
                    LargeFontNavigationOverlayService.pushAaTelemetryUpdate(null)
                    LargeFontNavigationOverlayService.pushGuidanceUpdate(null)
                    renderActiveRealTelemetry()
                }
            }
        }
        refreshStageHeader()
        refreshIdleInfo()
    }

    private fun resolveIncomingShareAsync(generation: Long, share: NavigationCoordinator.IncomingShare) {
        lifecycleScope.launch {
            val res = withContext(Dispatchers.IO) {
                linkResolver.resolve(share.rawText, share.rawUrl)
            }
            val fallbackDest = ResolvedDestination(
                label = share.rawText.lines().firstOrNull()?.take(60) ?: "Google Maps",
                pinCoordinate = null,
                viewportHint = null,
                placeId = null,
                query = share.rawText.lines().firstOrNull()?.take(120),
                origin = null
            )
            val destination = when (res) {
                is LinkResolutionResult.Resolved -> res.destination
                is LinkResolutionResult.NeedsConfirmation -> res.destination ?: fallbackDest
                is LinkResolutionResult.RejectedSecurity, is LinkResolutionResult.Failed -> fallbackDest
            }
            pendingResolvedDestinationByGen[generation] = destination
            if (pendingResolvedDestinationByGen.size > 16) {
                val oldestKey = pendingResolvedDestinationByGen.keys.firstOrNull()
                if (oldestKey != null) pendingResolvedDestinationByGen.remove(oldestKey)
            }
            val actions = coordinator.onDestinationResolved(
                resolveGeneration = generation,
                destination = destination.toCoordinatorContext(),
                policy = buildCoordinatorPolicy(),
                caps = buildCapabilities()
            )
            executeCoordinatorActions(actions)
        }
    }

    private fun startArrivalCountdownUi(generation: Long, delayMs: Long) {
        returnCountdownJob?.cancel()
        arrivalReturnBanner.visibility = View.VISIBLE
        val totalSec = ((delayMs + 999L) / 1000L).toInt().coerceAtLeast(1)
        returnCountdownJob = lifecycleScope.launch {
            for (sec in totalSec downTo 1) {
                tvArrivalBannerText.text = getString(R.string.arrival_banner_fmt, sec)
                delay(1_000L)
            }
            tvArrivalBannerText.text = getString(R.string.arrival_banner_now)
            val acts = coordinator.onReturnHomeTimerFired(generation, buildCapabilities())
            executeCoordinatorActions(acts)
        }
    }

    private fun cancelArrivalCountdownUi() {
        returnCountdownJob?.cancel()
        returnCountdownJob = null
        arrivalReturnBanner.visibility = View.GONE
    }

    private fun registerAaTelemetryBridge() {
        aaTelemetryReceiver = OpenHeadunitBridge.registerTelemetryReceiver(
            context = this,
            onTelemetry = { telemetry ->
                val active = telemetry?.takeIf { !it.isStopSignal }
                HeadunitSessionStateHolder.latestAaTelemetry = active
                LargeFontNavigationOverlayService.pushAaTelemetryUpdate(active)
                runOnUiThread {
                    if (telemetry != null) {
                        val gen = coordinator.snapshot().sessionGeneration
                        val acts = coordinator.onAaNavigationTelemetry(
                            generation = gen,
                            maneuver = telemetry.maneuver,
                            distanceMeters = telemetry.distanceMeters,
                            remainingDistanceMeters = telemetry.remainingDistanceMeters,
                            isStopSignal = telemetry.isStopSignal,
                            isExplicitArrivedText = telemetry.isExplicitArrivedText,
                            isRerouting = telemetry.isReroutingText,
                            policy = buildCoordinatorPolicy(),
                            caps = buildCapabilities()
                        )
                        executeCoordinatorActions(acts)
                    }
                    if (HeadunitSessionStateHolder.displayMode == HeadunitDisplayMode.ANDROID_AUTO_SELF_MODE ||
                        HeadunitSessionStateHolder.displayMode == HeadunitDisplayMode.COMPANION_SPLIT_OR_ASSIST
                    ) {
                        renderActiveRealTelemetry()
                    }
                }
            },
            onSessionState = { payload ->
                HeadunitSessionStateHolder.aaBridgeSessionState = payload.state
                runOnUiThread {
                    val gen = coordinator.snapshot().sessionGeneration
                    val acts = coordinator.onAaSessionState(
                        generation = gen,
                        sessionState = payload.state,
                        reason = payload.reason,
                        policy = buildCoordinatorPolicy(),
                        caps = buildCapabilities()
                    )
                    executeCoordinatorActions(acts)
                    refreshStageHeader()
                }
            }
        )
    }

    private fun refreshEnvironmentReadiness() {
        val (snap, eval) = HeadunitEnvironmentInspector.inspect(this)
        HeadunitSessionStateHolder.lastEnvSnapshot = snap
        HeadunitSessionStateHolder.lastEnvEvaluation = eval

        tvEnvGmsMaps.text = if (snap.gmsInstalled && snap.mapsInstalled) {
            getString(R.string.env_gms_ok_fmt, snap.mapsVersion ?: "OK")
        } else {
            getString(R.string.env_gms_missing)
        }
        tvEnvAaStatus.text = when {
            !snap.androidAutoInstalled -> getString(R.string.env_aa_missing)
            eval.requiresManualHeadunitServerAfterReboot ->
                getString(R.string.env_aa_server_fmt, snap.androidAutoVersion ?: "OK")
            else -> getString(R.string.env_aa_ok_fmt, snap.androidAutoVersion ?: "OK")
        }
        tvEnvReceiverStatus.text = if (snap.openHeadunitInstalled) {
            getString(R.string.env_ohu_ok_fmt, snap.openHeadunitVersion ?: "OK")
        } else {
            getString(R.string.env_ohu_missing)
        }

        btnIdlePrimaryLaunch.text = when (eval.recommendedRoute) {
            HeadunitEnvironmentPolicy.RecommendedNavRoute.ROUTE_D_LOCAL_AA_SELF_MODE ->
                getString(R.string.btn_idle_aa_self_mode)
            HeadunitEnvironmentPolicy.RecommendedNavRoute.ROUTE_F1_SPLIT_SCREEN_MAPS ->
                getString(R.string.btn_idle_split_maps)
            HeadunitEnvironmentPolicy.RecommendedNavRoute.NATIVE_MAPS_HANDOFF ->
                getString(R.string.btn_idle_native_maps)
            HeadunitEnvironmentPolicy.RecommendedNavRoute.SETUP_GUIDANCE_ONLY ->
                getString(R.string.btn_env_setup_guide)
        }
    }

    private fun triggerAaSelfModeLaunch(
        preferAdjacentSplit: Boolean =
            NavigationCoordinator.AaLaunchPresentation.fromName(appearanceStore.aaLaunchPresentationName) ==
                NavigationCoordinator.AaLaunchPresentation.SPLIT_SCREEN_ADJACENT
    ) {
        val snap = HeadunitSessionStateHolder.lastEnvSnapshot
        val eval = HeadunitSessionStateHolder.lastEnvEvaluation
        if (snap == null || eval == null ||
            !snap.gmsInstalled || !snap.mapsInstalled || !snap.androidAutoInstalled || !snap.openHeadunitInstalled
        ) {
            showEnvironmentSetupGuideDialog()
            return
        }
        val outcome = OpenHeadunitBridge.launchLocalDestinationInAaSelfMode(
            context = this,
            destination = HeadunitSessionStateHolder.activeDestination,
            aaLaunchPath = eval.aaLaunchPath,
            preferAdjacentSplit = preferAdjacentSplit
        )
        if (outcome == OpenHeadunitBridge.LaunchOutcome.TRIGGERED_AUTOMATION_BROADCAST ||
            outcome == OpenHeadunitBridge.LaunchOutcome.TRIGGERED_SPLIT_ADJACENT ||
            outcome == OpenHeadunitBridge.LaunchOutcome.TRIGGERED_DEEP_LINK
        ) {
            val msgRes = if (eval.requiresManualHeadunitServerAfterReboot) {
                R.string.msg_aa_server_reminder
            } else {
                R.string.msg_aa_bridge_triggered
            }
            Toast.makeText(this, msgRes, Toast.LENGTH_LONG).show()
        } else {
            showEnvironmentSetupGuideDialog()
        }
    }

    private fun showEnvironmentSetupGuideDialog() {
        val (snap, eval) = HeadunitEnvironmentInspector.inspect(this)
        HeadunitSessionStateHolder.lastEnvSnapshot = snap
        HeadunitSessionStateHolder.lastEnvEvaluation = eval
        val msg = buildString {
            appendLine("Android API: ${snap.androidSdkInt} (${snap.abiList.joinToString()})")
            appendLine("GMS: ${if (snap.gmsInstalled) "OK (${snap.gmsVersion})" else "Missing"}")
            appendLine("Google Maps: ${if (snap.mapsInstalled) "OK (${snap.mapsVersion})" else "Missing"}")
            appendLine("Android Auto: ${if (snap.androidAutoInstalled) "OK (${snap.androidAutoVersion})" else "Missing"}")
            appendLine("Open Headunit (OHU): ${if (snap.openHeadunitInstalled) "OK (${snap.openHeadunitVersion})" else "Not installed (external Route C/D)"}")
            appendLine("AA Self-Mode Path: ${eval.aaLaunchPath}")
            appendLine("HW Video Decode (H.264/HEVC): ${eval.hardwareVideoDecodeReady} (H264=${snap.hardwareH264Decoders.size}, HEVC=${snap.hardwareHevcDecoders.size})")
            appendLine("WebView: ${snap.webViewPackage ?: "N/A"} ${snap.webViewVersion ?: "N/A"} (${eval.webViewCompatibility})")
            if (eval.diagnosticNotes.isNotEmpty()) {
                appendLine()
                eval.diagnosticNotes.forEach { appendLine("• $it") }
            }
            appendLine()
            appendLine("External Open Headunit Setup (Optional, zero proprietary APK or key bundled):")
            appendLine("1. Install Google Maps & Android Auto from Google Play.")
            appendLine("2. Install Open Headunit (AGPL-3.0) from GitHub Releases.")
            appendLine("3. In Open Headunit -> Settings -> Navigation -> Share navigation with apps -> enable YuaNav.")
            appendLine("4. To adjust AA DPI/Resolution/Audio from YuaNav Settings, enable 'Allow external configuration' in Open Headunit.")
            if (eval.requiresManualHeadunitServerAfterReboot) {
                appendLine("5. On Android 10 (AA 16.4+) / AA 17.4+, enable Developer Settings -> Start Headunit Server (127.0.0.1:5277) in Android Auto.")
            }
        }
        val builder = AlertDialog.Builder(this)
            .setTitle(R.string.aa_setup_guide_title)
            .setMessage(msg)
            .setPositiveButton(android.R.string.ok, null)
        if (!snap.openHeadunitInstalled) {
            builder.setNeutralButton("Open Headunit GitHub") { _, _ ->
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(OpenHeadunitBridge.OPEN_HEADUNIT_GITHUB_URL)))
            }
        } else if (snap.androidAutoInstalled) {
            builder.setNeutralButton(R.string.btn_stage_aa_settings) { _, _ ->
                OpenHeadunitBridge.openAndroidAutoSettings(this)
            }
        }
        builder.show()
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
                    .setNegativeButton(android.R.string.cancel, null)
                    .show()
            }
        }
    }

    private fun dpToPx(dp: Int): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, dp.toFloat(), resources.displayMetrics).toInt()

    /**
     * Responsive geometry adapter covering 800×480 to 1920×1080, Tab S9, and S25 Ultra portrait/landscape.
     * Preserves alpha.4's wide landscape cockpit while preventing ANY clipping on phones or short displays.
     */
    private fun applyResponsiveGeometry() {
        val widthDp = resources.configuration.screenWidthDp.coerceAtLeast(320)
        val heightDp = resources.configuration.screenHeightDp.coerceAtLeast(320)
        val isCompactWidth = widthDp < 640
        val isShortHeight = heightDp < 460
        val layoutOpt = appearanceStore.headunitLayout
        val hidePanel = layoutOpt == HeadunitLayoutOption.FULLSCREEN_MAP

        // 1. Top bar: 1 row on wide screens, 2 clean rows on narrow portrait phones
        if (isCompactWidth) {
            topAutomotiveBarContainer.orientation = LinearLayout.VERTICAL
            topBarPrimaryGroup.layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            topBarControlsGroup.layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        } else {
            topAutomotiveBarContainer.orientation = LinearLayout.HORIZONTAL
            topBarPrimaryGroup.layoutParams = LinearLayout.LayoutParams(
                0,
                LinearLayout.LayoutParams.WRAP_CONTENT,
                1f
            )
            topBarControlsGroup.layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }

        // 2. Idle Standby Dashboard: 2 columns on wide screens, vertical stack on narrow phones
        val outerPad = dpToPx(if (isShortHeight || isCompactWidth) 10 else 16)
        idleColumnsContainer.setPadding(outerPad, outerPad, outerPad, outerPad)
        val cardPad = dpToPx(if (isShortHeight || isCompactWidth) 14 else 20)
        idleLeftCardInner.setPadding(cardPad, cardPad, cardPad, cardPad)

        if (isCompactWidth) {
            idleColumnsContainer.orientation = LinearLayout.VERTICAL
            idleLeftCard.layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dpToPx(12) }
            idleRightColumn.layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        } else {
            idleColumnsContainer.orientation = LinearLayout.HORIZONTAL
            idleLeftCard.layoutParams = LinearLayout.LayoutParams(
                0,
                LinearLayout.LayoutParams.WRAP_CONTENT,
                6.2f
            ).apply { marginEnd = dpToPx(12) }
            idleRightColumn.layoutParams = LinearLayout.LayoutParams(
                0,
                LinearLayout.LayoutParams.WRAP_CONTENT,
                3.8f
            )
        }

        // 3. Active Workspace: Horizontal split on wide screens, Vertical stack on narrow portrait phones
        val cs = ConstraintSet()
        cs.clone(activeWorkspaceContainer)
        if (isCompactWidth) {
            val mapPercent = if (hidePanel) 1.0f else 0.42f
            cs.setGuidelinePercent(R.id.guidelineSplitH, mapPercent)
            cs.clear(R.id.mapContainer)
            cs.connect(R.id.mapContainer, ConstraintSet.TOP, ConstraintSet.PARENT_ID, ConstraintSet.TOP)
            cs.connect(R.id.mapContainer, ConstraintSet.START, ConstraintSet.PARENT_ID, ConstraintSet.START)
            cs.connect(R.id.mapContainer, ConstraintSet.END, ConstraintSet.PARENT_ID, ConstraintSet.END)
            cs.connect(R.id.mapContainer, ConstraintSet.BOTTOM, R.id.guidelineSplitH, ConstraintSet.TOP)
            cs.constrainWidth(R.id.mapContainer, ConstraintSet.MATCH_CONSTRAINT)
            cs.constrainHeight(R.id.mapContainer, ConstraintSet.MATCH_CONSTRAINT)

            cs.clear(R.id.panelDivider)
            cs.connect(R.id.panelDivider, ConstraintSet.TOP, R.id.guidelineSplitH, ConstraintSet.TOP)
            cs.connect(R.id.panelDivider, ConstraintSet.START, ConstraintSet.PARENT_ID, ConstraintSet.START)
            cs.connect(R.id.panelDivider, ConstraintSet.END, ConstraintSet.PARENT_ID, ConstraintSet.END)
            cs.constrainWidth(R.id.panelDivider, ConstraintSet.MATCH_CONSTRAINT)
            cs.constrainHeight(R.id.panelDivider, dpToPx(1))

            cs.clear(R.id.guidanceScroll)
            cs.connect(R.id.guidanceScroll, ConstraintSet.TOP, R.id.panelDivider, ConstraintSet.BOTTOM)
            cs.connect(R.id.guidanceScroll, ConstraintSet.START, ConstraintSet.PARENT_ID, ConstraintSet.START)
            cs.connect(R.id.guidanceScroll, ConstraintSet.END, ConstraintSet.PARENT_ID, ConstraintSet.END)
            cs.connect(R.id.guidanceScroll, ConstraintSet.BOTTOM, ConstraintSet.PARENT_ID, ConstraintSet.BOTTOM)
            cs.constrainWidth(R.id.guidanceScroll, ConstraintSet.MATCH_CONSTRAINT)
            cs.constrainHeight(R.id.guidanceScroll, ConstraintSet.MATCH_CONSTRAINT)
        } else {
            cs.setGuidelinePercent(R.id.guidelineSplit, layoutOpt.mapWeightPercent)
            cs.clear(R.id.mapContainer)
            cs.connect(R.id.mapContainer, ConstraintSet.TOP, ConstraintSet.PARENT_ID, ConstraintSet.TOP)
            cs.connect(R.id.mapContainer, ConstraintSet.BOTTOM, ConstraintSet.PARENT_ID, ConstraintSet.BOTTOM)
            cs.connect(R.id.mapContainer, ConstraintSet.START, ConstraintSet.PARENT_ID, ConstraintSet.START)
            cs.connect(R.id.mapContainer, ConstraintSet.END, R.id.guidelineSplit, ConstraintSet.START)
            cs.constrainWidth(R.id.mapContainer, ConstraintSet.MATCH_CONSTRAINT)
            cs.constrainHeight(R.id.mapContainer, ConstraintSet.MATCH_CONSTRAINT)

            cs.clear(R.id.panelDivider)
            cs.connect(R.id.panelDivider, ConstraintSet.TOP, ConstraintSet.PARENT_ID, ConstraintSet.TOP)
            cs.connect(R.id.panelDivider, ConstraintSet.BOTTOM, ConstraintSet.PARENT_ID, ConstraintSet.BOTTOM)
            cs.connect(R.id.panelDivider, ConstraintSet.START, R.id.guidelineSplit, ConstraintSet.START)
            cs.constrainWidth(R.id.panelDivider, dpToPx(1))
            cs.constrainHeight(R.id.panelDivider, ConstraintSet.MATCH_CONSTRAINT)

            cs.clear(R.id.guidanceScroll)
            cs.connect(R.id.guidanceScroll, ConstraintSet.TOP, ConstraintSet.PARENT_ID, ConstraintSet.TOP)
            cs.connect(R.id.guidanceScroll, ConstraintSet.BOTTOM, ConstraintSet.PARENT_ID, ConstraintSet.BOTTOM)
            cs.connect(R.id.guidanceScroll, ConstraintSet.START, R.id.panelDivider, ConstraintSet.END)
            cs.connect(R.id.guidanceScroll, ConstraintSet.END, ConstraintSet.PARENT_ID, ConstraintSet.END)
            cs.constrainWidth(R.id.guidanceScroll, ConstraintSet.MATCH_CONSTRAINT)
            cs.constrainHeight(R.id.guidanceScroll, ConstraintSet.MATCH_CONSTRAINT)
        }
        cs.applyTo(activeWorkspaceContainer)

        guidanceScroll.visibility = if (hidePanel) View.GONE else View.VISIBLE
        panelDivider.visibility = if (hidePanel) View.GONE else View.VISIBLE

        val arrowDp = if (isShortHeight) 48 else 60
        ivNextTurnArrow.layoutParams = ivNextTurnArrow.layoutParams.apply {
            width = dpToPx(arrowDp)
            height = dpToPx(arrowDp)
        }
    }

    private fun applyAppearanceAndLayout() {
        applyResponsiveGeometry()

        val uiScale = appearanceStore.uiFontScale.multiplier.coerceAtMost(1.5f)
        val panelScale = appearanceStore.headunitPanelFontScale.multiplier

        btnCycleFont.text = "${appearanceStore.headunitPanelFontScale.percent}%"
        btnSplitRatio.text = appearanceStore.headunitLayout.label

        tvIdleHeroTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 24f * uiScale)
        tvIdleHeroDesc.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f * uiScale)

        // Independent native panel scaling: 100% / 125% / 150% / 200% (never shrink to fake fit!)
        tvNextTurnDistance.setTextSize(TypedValue.COMPLEX_UNIT_SP, 24f * panelScale)
        tvNextTurnRoad.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f * panelScale)
        tvCurrentRoadValue.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f * panelScale)
        tvFollowingTurnRoad.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f * panelScale.coerceAtMost(1.6f))
        val metricScale = panelScale.coerceAtMost(1.40f)
        tvRemainingTime.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f * metricScale)
        tvRemainingDistance.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f * metricScale)
        tvEta.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f * metricScale)

        webMapHost.setHtmlTextZoomPercent(appearanceStore.webViewTextZoomPercent)
        applyWebLayoutPreference(reload = false)

        val isNight = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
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
            HeadunitDisplayMode.ANDROID_AUTO_SELF_MODE -> enterAaSelfModeBridge()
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

    private fun enterAaSelfModeBridge() {
        HeadunitSessionStateHolder.displayMode = HeadunitDisplayMode.ANDROID_AUTO_SELF_MODE
        stopSimulationLoop()
        idleDashboardContainer.visibility = View.GONE
        activeWorkspaceContainer.visibility = View.VISIBLE
        mapView.visibility = View.GONE
        simMapControls.visibility = View.GONE
        webPreviewContainer.visibility = View.GONE
        companionHostContainer.visibility = View.VISIBLE
        tvSimulationBanner.visibility = View.GONE
        btnSimPauseResume.visibility = View.GONE
        tvStageRouteBadge.text = getString(R.string.stage_route_d_badge)
        updateModePill(getString(R.string.mode_aa_bridge_short), com.yuanav.ui.R.color.yn_primary_container, com.yuanav.ui.R.color.yn_on_primary_container)
        refreshStageHeader()
        renderActiveRealTelemetry()
        refreshOverlayButtonLabel()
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
        tvStageRouteBadge.text = getString(R.string.stage_route_f1_badge)
        updateModePill(getString(R.string.mode_companion_short), com.yuanav.ui.R.color.yn_primary_container, com.yuanav.ui.R.color.yn_on_primary_container)
        refreshStageHeader()
        renderActiveRealTelemetry()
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
            val q = if (pin != null) "${pin.lat},${pin.lng}" else dest.query ?: dest.label ?: "Taipei 101"
            GoogleMapsWebSecurityPolicy.buildDirectionsUrl(
                destinationQuery = q,
                appLanguageTag = appearanceStore.effectiveLanguageTag()
            ).url
        } ?: GoogleMapsWebSecurityPolicy.buildDefaultOverviewUrl(appearanceStore.effectiveLanguageTag()).url

        HeadunitSessionStateHolder.activeWebPreviewUrl = targetUrl
        updateModePill(getString(R.string.mode_web_preview), com.yuanav.ui.R.color.yn_status_warn_bg, com.yuanav.ui.R.color.yn_status_warn_fg)
        tvStatusBanner.visibility = View.VISIBLE
        tvStatusBanner.text = getString(R.string.web_preview_banner)

        renderActiveRealTelemetry()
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
        tvTelemetrySourceBadge.visibility = View.VISIBLE
        tvTelemetrySourceBadge.text = getString(R.string.telemetry_source_sim)
        tvStatusBanner.visibility = View.GONE
        cardTelemetryWaiting.visibility = View.GONE
        cardNextTurn.visibility = View.VISIBLE
        cardTripSummary.visibility = View.VISIBLE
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
        cancelArrivalCountdownUi()
        stopSimulationLoop()
        simPlayer = null
        if (HeadunitSessionStateHolder.displayMode == HeadunitDisplayMode.ANDROID_AUTO_SELF_MODE &&
            HeadunitSessionStateHolder.lastEnvSnapshot?.openHeadunitInstalled == true
        ) {
            OpenHeadunitBridge.stopSelfMode(this)
        }
        HeadunitSessionStateHolder.resetToIdle()
        stopService(Intent(this, LargeFontNavigationOverlayService::class.java).apply {
            action = LargeFontNavigationOverlayService.ACTION_HIDE
        })
        HeadunitSessionStateHolder.overlayActive = false
        showIdleMode()
    }

    private fun startHealthAndStalenessWatcher() {
        healthTickJob?.cancel()
        healthTickJob = lifecycleScope.launch {
            while (isActive) {
                delay(5_000L)
                var changed = false
                val aa = HeadunitSessionStateHolder.latestAaTelemetry
                if (aa != null && OpenHeadunitNavContract.isStale(aa)) {
                    HeadunitSessionStateHolder.latestAaTelemetry = null
                    LargeFontNavigationOverlayService.pushAaTelemetryUpdate(null)
                    val acts = coordinator.onTelemetryStaleTimeout(coordinator.snapshot().sessionGeneration)
                    executeCoordinatorActions(acts)
                    changed = true
                }
                val comp = HeadunitSessionStateHolder.latestCompanionGuidance
                if (comp != null && GoogleMapsNotificationParser.isStale(comp)) {
                    HeadunitSessionStateHolder.latestCompanionGuidance = null
                    LargeFontNavigationOverlayService.pushGuidanceUpdate(null)
                    val acts = coordinator.onTelemetryStaleTimeout(coordinator.snapshot().sessionGeneration)
                    executeCoordinatorActions(acts)
                    changed = true
                }
                if (changed && (HeadunitSessionStateHolder.displayMode == HeadunitDisplayMode.ANDROID_AUTO_SELF_MODE ||
                        HeadunitSessionStateHolder.displayMode == HeadunitDisplayMode.COMPANION_SPLIT_OR_ASSIST)
                ) {
                    renderActiveRealTelemetry()
                }
            }
        }
    }

    private fun renderActiveRealTelemetry() {
        val aa = HeadunitSessionStateHolder.latestAaTelemetry
        val aaSnap = aa?.let { OpenHeadunitNavContract.toSnapshot(it) }
        if (aaSnap != null) {
            cardTelemetryWaiting.visibility = View.GONE
            cardNextTurn.visibility = View.VISIBLE
            cardTripSummary.visibility = View.VISIBLE
            tvTelemetrySourceBadge.visibility = View.VISIBLE
            tvTelemetrySourceBadge.text = getString(R.string.telemetry_source_aa)
            tvStatusBanner.visibility = View.GONE
            renderSnapshot(aaSnap, explicitEtaOverride = aa.estimatedArrivalText)
            return
        }

        val notif = HeadunitSessionStateHolder.latestCompanionGuidance
        if (notif != null && !GoogleMapsNotificationParser.isStale(notif)) {
            cardTelemetryWaiting.visibility = View.GONE
            cardNextTurn.visibility = View.VISIBLE
            cardTripSummary.visibility = View.VISIBLE
            tvTelemetrySourceBadge.visibility = View.VISIBLE
            tvTelemetrySourceBadge.text = getString(R.string.telemetry_source_notif)
            tvStatusBanner.visibility = View.GONE
            renderSnapshot(GoogleMapsNotificationParser.toSnapshot(notif))
            return
        }

        cardTelemetryWaiting.visibility = View.VISIBLE
        cardNextTurn.visibility = View.GONE
        cardTripSummary.visibility = View.GONE
        cardCurrentRoad.visibility = View.GONE
        cardFollowingTurn.visibility = View.GONE
        tvTelemetrySourceBadge.visibility = View.GONE
        if (HeadunitSessionStateHolder.displayMode != HeadunitDisplayMode.WEB_PREVIEW_EXPERIMENTAL) {
            tvStatusBanner.visibility = View.GONE
        }
    }

    private fun renderSnapshot(snap: NavigationSnapshot, explicitEtaOverride: String? = null) {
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
        val roadDisplay = buildString {
            next?.roadName?.takeIf { it.isNotBlank() }?.let { append(it) }
            if (isEmpty()) next?.instructionText?.takeIf { it.isNotBlank() }?.let { append(it) }
        }.ifBlank { getString(R.string.value_unknown) }
        tvNextTurnRoad.text = roadDisplay

        tvRemainingTime.text = snap.remainingDurationSeconds?.let { sec: Int ->
            "${(sec / 60).coerceAtLeast(1)} ${getString(R.string.unit_min)}"
        } ?: getString(R.string.value_unknown)
        tvRemainingDistance.text = snap.remainingDistanceMeters?.let { m: Int -> formatMeters(m) }
            ?: getString(R.string.value_unknown)
        tvEta.text = explicitEtaOverride?.takeIf { it.isNotBlank() }
            ?: snap.etaEpochMs?.let { etaFormatter.format(Date(it)) }
            ?: getString(R.string.value_unknown)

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

    private fun refreshStageHeader() {
        val dest = HeadunitSessionStateHolder.activeDestination
        tvStageDestination.text = if (dest != null) {
            getString(R.string.stage_dest_fmt, dest.label ?: dest.query ?: "Google Maps")
        } else {
            getString(R.string.stage_dest_none)
        }
        val eval = HeadunitSessionStateHolder.lastEnvEvaluation
        val coordState = coordinator.snapshot().state.name
        val stateNote = buildString {
            append("${HeadunitSessionStateHolder.aaBridgeSessionState} · $coordState")
            if (eval?.requiresManualHeadunitServerAfterReboot == true) {
                append(" · 127.0.0.1:5277")
            }
        }
        tvStageSessionStatus.text = getString(R.string.stage_aa_state_fmt, stateNote)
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
        val dest = HeadunitSessionStateHolder.activeDestination
        if (dest != null) {
            tvIdleDestinationChip.visibility = View.VISIBLE
            tvIdleDestinationChip.text = getString(R.string.idle_last_dest_fmt, dest.label ?: dest.query ?: "Google Maps")
        } else {
            tvIdleDestinationChip.visibility = View.GONE
        }
    }

    private fun refreshOverlayButtonLabel() {
        btnToggleOverlay.text = getString(
            if (HeadunitSessionStateHolder.overlayActive) R.string.btn_toggle_overlay_off
            else R.string.btn_toggle_overlay_on
        )
    }

    private fun startOverlayForegroundService(action: String) {
        val intent = Intent(this, LargeFontNavigationOverlayService::class.java).apply { this.action = action }
        try {
            if (action == LargeFontNavigationOverlayService.ACTION_HIDE) {
                startService(intent)
            } else {
                ContextCompat.startForegroundService(this, intent)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Overlay service start failed: ${e.message}", e)
            HeadunitSessionStateHolder.lastOverlayError = e.message
            Toast.makeText(this, getString(R.string.msg_overlay_failed_fmt, e.message ?: "Error"), Toast.LENGTH_LONG).show()
        }
    }

    private fun toggleLargeFontOverlay() {
        if (HeadunitSessionStateHolder.overlayActive) {
            startOverlayForegroundService(LargeFontNavigationOverlayService.ACTION_HIDE)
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
        startOverlayForegroundService(LargeFontNavigationOverlayService.ACTION_SHOW)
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
            showEnvironmentSetupGuideDialog()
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
            showEnvironmentSetupGuideDialog()
        }
    }

    private fun handleIncomingIntent(intent: Intent?) {
        when (intent?.action) {
            HeadunitLinkReceiverService.ACTION_INCOMING_SHARE_LINK -> {
                val rawText = intent.getStringExtra(HeadunitLinkReceiverService.EXTRA_RAW_TEXT) ?: return
                val rawUrl = intent.getStringExtra(HeadunitLinkReceiverService.EXTRA_RAW_URL)
                val peerId = intent.getStringExtra(HeadunitLinkReceiverService.EXTRA_PEER_ID) ?: "intent"
                val msgId = intent.getStringExtra(HeadunitLinkReceiverService.EXTRA_MESSAGE_ID)
                    ?: "intent:${System.currentTimeMillis()}:${rawText.hashCode()}"
                handleIncomingBleShare(msgId, rawText, rawUrl, peerId)
            }
            HeadunitLinkReceiverService.ACTION_RETURN_HOME -> {
                endActiveModeAndReturnIdle()
            }
            ACTION_OPEN_WEB_PREVIEW -> {
                val url = intent.getStringExtra(EXTRA_WEB_URL)
                val zoom = if (intent.hasExtra(EXTRA_WEB_ZOOM)) intent.getIntExtra(EXTRA_WEB_ZOOM, 125) else null
                val desktop = if (intent.hasExtra(EXTRA_WEB_DESKTOP)) intent.getBooleanExtra(EXTRA_WEB_DESKTOP, false) else null
                openWebPreview(url, zoom, desktop)
            }
            ACTION_OPEN_AA_BRIDGE -> enterAaSelfModeBridge()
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

    private fun showReplaceDestinationDialog(incoming: ResolvedDestination) {
        val pin = incoming.pinCoordinate
        val coordText = if (pin != null) {
            String.format(Locale.US, "%.5f, %.5f", pin.lat, pin.lng)
        } else {
            getString(R.string.value_unknown)
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.dest_dialog_replace_title)
            .setMessage(getString(R.string.dest_dialog_body_fmt, incoming.label ?: "Google Maps", coordText))
            .setPositiveButton(android.R.string.ok) { _, _ ->
                HeadunitSessionStateHolder.activeDestination = incoming
                val acts = coordinator.onReplaceConfirmationDecision(
                    accepted = true,
                    policy = buildCoordinatorPolicy(),
                    caps = buildCapabilities()
                )
                executeCoordinatorActions(acts)
            }
            .setNegativeButton(R.string.btn_dest_keep_current) { _, _ ->
                coordinator.onReplaceConfirmationDecision(false, buildCoordinatorPolicy(), buildCapabilities())
            }
            .show()
    }

    private fun showDestinationConfirmationDialog(dest: ResolvedDestination, isReplacement: Boolean) {
        val titleRes = if (isReplacement) R.string.dest_dialog_replace_title else R.string.dest_dialog_title
        val pin = dest.pinCoordinate
        val coordText = if (pin != null) {
            String.format(Locale.US, "%.5f, %.5f", pin.lat, pin.lng)
        } else {
            getString(R.string.value_unknown)
        }
        val canUseRouteD = HeadunitSessionStateHolder.lastEnvEvaluation?.recommendedRoute ==
            HeadunitEnvironmentPolicy.RecommendedNavRoute.ROUTE_D_LOCAL_AA_SELF_MODE

        val builder = AlertDialog.Builder(this)
            .setTitle(titleRes)
            .setMessage(getString(R.string.dest_dialog_body_fmt, dest.label ?: "Google Maps", coordText))

        if (canUseRouteD) {
            builder
                .setPositiveButton(R.string.btn_dest_aa_self_mode) { _, _ ->
                    HeadunitSessionStateHolder.activeDestination = dest
                    val acts = coordinator.onManualStartMode(
                        NavigationCoordinator.DefaultNavMode.AA_SELF_MODE,
                        dest.toCoordinatorContext(),
                        buildCoordinatorPolicy(),
                        buildCapabilities()
                    )
                    executeCoordinatorActions(acts)
                }
                .setNeutralButton(R.string.btn_dest_split_companion) { _, _ ->
                    HeadunitSessionStateHolder.activeDestination = dest
                    enterCompanionMode()
                    launchSplitScreenMaps()
                }
                .setNegativeButton(
                    if (isReplacement) R.string.btn_dest_keep_current else R.string.btn_dest_native_maps
                ) { _, _ ->
                    if (!isReplacement) {
                        HeadunitSessionStateHolder.activeDestination = dest
                        val acts = coordinator.onManualStartMode(
                            NavigationCoordinator.DefaultNavMode.GOOGLE_MAPS_NATIVE,
                            dest.toCoordinatorContext(),
                            buildCoordinatorPolicy(),
                            buildCapabilities()
                        )
                        executeCoordinatorActions(acts)
                    }
                }
        } else {
            builder
                .setPositiveButton(R.string.btn_dest_split_companion) { _, _ ->
                    HeadunitSessionStateHolder.activeDestination = dest
                    enterCompanionMode()
                    launchSplitScreenMaps()
                }
                .setNeutralButton(R.string.btn_dest_native_maps) { _, _ ->
                    HeadunitSessionStateHolder.activeDestination = dest
                    val acts = coordinator.onManualStartMode(
                        NavigationCoordinator.DefaultNavMode.GOOGLE_MAPS_NATIVE,
                        dest.toCoordinatorContext(),
                        buildCoordinatorPolicy(),
                        buildCapabilities()
                    )
                    executeCoordinatorActions(acts)
                }
                .setNegativeButton(
                    if (isReplacement) R.string.btn_dest_keep_current else android.R.string.cancel,
                    null
                )
        }
        builder.show()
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
            runCatching { ContextCompat.startForegroundService(this, intent) }
        }
    }

    private fun attachRealGpsIfPermitted() {
        val hasFine = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
        if (!hasFine) return
        val lm = getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return
        locationManager = lm
        runCatching {
            if (lm.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
                lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1_000L, 2f, realGpsListener)
            }
        }
    }

    private fun registerNetworkMonitor() {
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        val caps = cm.getNetworkCapabilities(cm.activeNetwork)
        val online = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
        sessionEngine.setNetworkStatus(if (online) NetworkStatus.ONLINE else NetworkStatus.OFFLINE)
        runCatching { cm.registerDefaultNetworkCallback(networkCallback) }
    }

    private fun formatMeters(m: Int): String = when {
        m >= 1000 -> String.format(Locale.US, "%.1f %s", m / 1000.0, getString(R.string.unit_km))
        else -> "$m ${getString(R.string.unit_m)}"
    }
}
