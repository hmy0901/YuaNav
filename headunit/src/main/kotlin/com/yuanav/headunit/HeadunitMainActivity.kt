/*
 * SPDX-License-Identifier: AGPL-3.0-only
 * Copyright (C) 2026 YuaNav Contributors
 */
package com.yuanav.headunit

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Rect
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import android.speech.tts.TextToSpeech
import android.text.StaticLayout
import android.text.TextPaint
import android.util.AttributeSet
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.AppCompatTextView
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.constraintlayout.widget.ConstraintSet
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.lifecycle.lifecycleScope
import com.google.android.material.button.MaterialButton
import com.yuanav.backend.BackendRouteOutcome
import com.yuanav.backend.GoogleMapsIntentHandoffProvider
import com.yuanav.backend.HeadunitEnvironmentPolicy
import com.yuanav.backend.OpenHeadunitNavContract
import com.yuanav.backend.SimulatedTaipeiBackendProvider
import com.yuanav.backend.SimulationDrivePlayer
import com.yuanav.linkresolver.GoogleMapsLinkResolver
import com.yuanav.linkresolver.LinkResolutionResult
import com.yuanav.linkresolver.ResolvedDestination
import com.yuanav.navigation.DataMode
import com.yuanav.navigation.DayNightMode
import com.yuanav.navigation.FusedGuidanceState
import com.yuanav.navigation.GeoPoint
import com.yuanav.navigation.GuidanceSourceKind
import com.yuanav.navigation.LocationFix
import com.yuanav.navigation.ManeuverDistanceBasis
import com.yuanav.navigation.ManeuverType
import com.yuanav.navigation.NavigationCoordinator
import com.yuanav.navigation.NavigationPreferences
import com.yuanav.navigation.NavigationSessionEngine
import com.yuanav.navigation.NavigationSnapshot
import com.yuanav.navigation.NetworkStatus
import com.yuanav.navigation.SecondTurnDistanceBasis
import com.yuanav.navigation.UpcomingManeuver
import com.yuanav.navigation.web.GoogleMapsWebHostView
import com.yuanav.navigation.web.GoogleMapsWebSecurityPolicy
import com.yuanav.navigation.web.LocalMapsEmbeddingProbe
import com.yuanav.navigation.web.WebLayoutPreference
import com.yuanav.renderer.YuaNavMapView
import com.yuanav.transport.ble.AndroidKeystorePeerStore
import com.yuanav.transport.ble.BleCapabilityInspector
import com.yuanav.transport.ble.BleLinkUiState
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

/** Native navigation and standby workspace. Experimental previews retain their own stage. */
class HeadunitMainActivity : AppCompatActivity(), TextToSpeech.OnInitListener {

    companion object {
        const val ACTION_OPEN_WEB_PREVIEW = "com.yuanav.headunit.OPEN_WEB_PREVIEW"
        const val ACTION_OPEN_COMPANION = "com.yuanav.headunit.OPEN_COMPANION"
        const val ACTION_OPEN_AA_BRIDGE = "com.yuanav.headunit.OPEN_AA_BRIDGE"
        const val ACTION_OPEN_SIMULATION = "com.yuanav.headunit.OPEN_SIMULATION"
        const val ACTION_RUN_EMBEDDING_PROBE = "com.yuanav.headunit.RUN_EMBEDDING_PROBE"
        const val ACTION_RESUME_PENDING_LAUNCH = "com.yuanav.headunit.RESUME_PENDING_LAUNCH"
        const val EXTRA_WEB_URL = "extra_web_url"
        const val EXTRA_WEB_ZOOM = "extra_web_zoom"
        const val EXTRA_WEB_DESKTOP = "extra_web_desktop"
        const val EXTRA_RETURN_GENERATION = "extra_return_generation"
        const val EXTRA_RETURN_EVENT_ID = "extra_return_event_id"
        const val EXTRA_RETURN_MANUAL_USER = "extra_return_manual_user"
        const val EXTRA_LAUNCH_GENERATION = "extra_launch_generation"
        private const val CHANNEL_LINKS = "yuanav_incoming_links"
        private const val NOTIF_RETURN_ID = 1003
        private const val NOTIF_LAUNCH_ACTION_ID = 1005
        private const val TAG = "YuaNavHeadunit"
    }

    private lateinit var rootContainer: View
    private lateinit var tvTransportBadge: TextView
    private lateinit var btnCycleFont: MaterialButton
    private lateinit var btnSplitRatio: MaterialButton

    private lateinit var arrivalReturnBanner: View
    private lateinit var tvArrivalBannerText: TextView

    private lateinit var migrationNoticeBanner: View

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
    private lateinit var tvEnvGmsMaps: TextView
    private lateinit var tvEnvAaStatus: TextView

    private lateinit var activeWorkspaceContainer: ConstraintLayout
    private lateinit var panelDivider: View
    private lateinit var mapContainer: View
    private lateinit var guidanceScroll: HeadunitGuidanceScroll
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
    private lateinit var tvStageSplitRatioInfo: TextView
    private lateinit var btnStageAaSelfMode: MaterialButton
    private lateinit var btnStageAaSettings: MaterialButton
    private lateinit var btnToggleOverlay: MaterialButton

    private lateinit var tvSimulationBanner: TextView
    private lateinit var tvTelemetrySourceBadge: TextView
    private lateinit var tvStatusBanner: TextView
    private lateinit var cardTelemetryWaiting: View
    private lateinit var btnWaitingGrantNotif: MaterialButton
    private lateinit var cardNextTurn: View
    private lateinit var cardTripSummary: View
    private lateinit var ivNextTurnArrow: ManeuverArrowView
    private lateinit var tvNextTurnDistance: TextView
    private lateinit var tvNextTurnRoad: TextView
    private lateinit var tvRemainingTime: TextView
    private lateinit var tvRemainingDistance: TextView
    private lateinit var tvEta: TextView
    private lateinit var tvCurrentRoadValue: TextView
    private lateinit var ivFollowingTurnArrow: ManeuverArrowView
    private lateinit var tvFollowingDistanceBasis: TextView
    private lateinit var tvFollowingTurnRoad: TextView
    private lateinit var ivThirdTurnArrow: ManeuverArrowView
    private lateinit var tvThirdDistanceBasis: TextView
    private lateinit var tvThirdTurnRoad: TextView
    private lateinit var panelQuickActionsRow: View
    private lateinit var btnPanelSplitMaps: MaterialButton
    private lateinit var btnPanelOverlay: MaterialButton
    private lateinit var btnSimPauseResume: MaterialButton

    private lateinit var appearanceStore: YuaNavAppearanceStore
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
    private var pendingResolvedDestinationByShareId = LinkedHashMap<String, ResolvedDestination>()
    private var lastBleState: BleLinkUiState? = null
    private var bleDisconnected = false
    private var panelMessageCode = "WAITING"
    private var isActivityStarted = false
    private var isActivityResumed = false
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
        // One-time safe upgrade migration: alpha.5 AA default -> alpha.6 Maps-first default (preserves pairings & all settings)
        appearanceStore.runAlpha6UpgradeMigrationIfNeeded()
        appearanceStore.applyThemeAndLocale(applyLocaleNow = false)
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_headunit_main)

        peerStore = AndroidKeystorePeerStore(this)
        tts = TextToSpeech(this, this)

        bindViews()
        rootContainer.addOnLayoutChangeListener { _, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom ->
            if (right - left != oldRight - oldLeft || bottom - top != oldBottom - oldTop) {
                applyResponsiveGeometry()
            }
        }
        applyWindowInsetsSupport()
        setupControls()
        setupWebHostCallbacks()
        registerNetworkMonitor()
        registerAaTelemetryBridge()
        HeadunitSessionStateHolder.isAaReceiverOwnedByMainActivity = true
        requestEssentialPermissions()

        refreshMigrationBanner()
        refreshEnvironmentReadiness()
        applyAppearanceAndLayout()
        restoreDisplayMode()
        handleIncomingIntent(intent)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        applyAppearanceAndLayout()
        if (HeadunitSessionStateHolder.displayMode == HeadunitDisplayMode.COMPANION_SPLIT_OR_ASSIST ||
            HeadunitSessionStateHolder.displayMode == HeadunitDisplayMode.ANDROID_AUTO_SELF_MODE
        ) {
            renderActiveRealTelemetry()
        }
    }

    override fun onMultiWindowModeChanged(isInMultiWindowMode: Boolean, newConfig: Configuration) {
        super.onMultiWindowModeChanged(isInMultiWindowMode, newConfig)
        applyAppearanceAndLayout()
        refreshStageHeader()
        if (HeadunitSessionStateHolder.displayMode == HeadunitDisplayMode.COMPANION_SPLIT_OR_ASSIST ||
            HeadunitSessionStateHolder.displayMode == HeadunitDisplayMode.ANDROID_AUTO_SELF_MODE
        ) {
            renderActiveRealTelemetry()
        }
    }

    override fun onStart() {
        super.onStart()
        isActivityStarted = true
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
        isActivityResumed = true
        refreshMigrationBanner()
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
        HeadunitLinkReceiverService.onTransportStatusListener = { uiState, _ ->
            runOnUiThread { updateTransportBadge(uiState) }
        }
        HeadunitSessionStateHolder.setFusedGuidanceListener(this) { _ ->
            runOnUiThread {
                if (HeadunitSessionStateHolder.displayMode == HeadunitDisplayMode.COMPANION_SPLIT_OR_ASSIST ||
                    HeadunitSessionStateHolder.displayMode == HeadunitDisplayMode.ANDROID_AUTO_SELF_MODE
                ) {
                    renderActiveRealTelemetry()
                }
            }
        }
        GoogleMapsNotificationCompanionService.setListeners(
            owner = this,
            onGuidance = { token, parsed, isReplayedOnReconnect ->
                runOnUiThread {
                    if (parsed != null && !isReplayedOnReconnect) {
                        val acts = coordinator.onNativeMapsGuidanceUpdate(
                            generation = token.coordinatorGeneration,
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
            },
            onRemoved = { removedGeneration, _ ->
                runOnUiThread {
                    val acts = coordinator.onNativeMapsNotificationRemoved(
                        generation = removedGeneration,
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
        )
        updateTransportBadge(HeadunitLinkReceiverService.currentLifecycleState)
        refreshIdleInfo()
        refreshStageHeader()
        refreshOverlayButtonLabel()
        restorePendingReturnCountdownIfNeeded()
        if (HeadunitSessionStateHolder.displayMode == HeadunitDisplayMode.COMPANION_SPLIT_OR_ASSIST ||
            HeadunitSessionStateHolder.displayMode == HeadunitDisplayMode.ANDROID_AUTO_SELF_MODE
        ) {
            renderActiveRealTelemetry()
        }
        // Only query external Open Headunit state when experimental AA mode is active or explicitly configured
        if (appearanceStore.defaultNavigationModeName == NavigationCoordinator.DefaultNavMode.AA_SELF_MODE.name &&
            HeadunitSessionStateHolder.lastEnvSnapshot?.openHeadunitInstalled == true
        ) {
            OpenHeadunitBridge.querySessionState(this)
        }
    }

    override fun onPause() {
        isActivityResumed = false
        HeadunitLinkReceiverService.isForegroundUiVisible = isUiCurrentlyVisible()
        webMapHost.onHostPause()
        super.onPause()
    }

    override fun onStop() {
        isActivityStarted = false
        HeadunitLinkReceiverService.isForegroundUiVisible = false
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
        // Ownership-checked cleanup prevents an old destroyed Activity from wiping a recreated Activity's listeners
        HeadunitSessionStateHolder.clearFusedGuidanceListener(this)
        GoogleMapsNotificationCompanionService.clearListeners(this)
        HeadunitSessionStateHolder.isAaReceiverOwnedByMainActivity = false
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

    private fun isUiCurrentlyVisible(): Boolean =
        isActivityStarted && (isActivityResumed || isInMultiWindowMode)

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
        tvTransportBadge = findViewById(R.id.tvTransportBadge)
        btnCycleFont = findViewById(R.id.btnCycleFont)
        btnSplitRatio = findViewById(R.id.btnSplitRatio)

        arrivalReturnBanner = findViewById(R.id.arrivalReturnBanner)
        tvArrivalBannerText = findViewById(R.id.tvArrivalBannerText)
        migrationNoticeBanner = findViewById(R.id.migrationNoticeBanner)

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
        tvEnvGmsMaps = findViewById(R.id.tvEnvGmsMaps)
        tvEnvAaStatus = findViewById(R.id.tvEnvAaStatus)

        activeWorkspaceContainer = findViewById(R.id.activeWorkspaceContainer)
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
        tvStageSplitRatioInfo = findViewById(R.id.tvStageSplitRatioInfo)
        btnStageAaSelfMode = findViewById(R.id.btnStageAaSelfMode)
        btnStageAaSettings = findViewById(R.id.btnStageAaSettings)
        btnToggleOverlay = findViewById(R.id.btnToggleOverlay)

        tvSimulationBanner = findViewById(R.id.tvSimulationBanner)
        tvTelemetrySourceBadge = findViewById(R.id.tvTelemetrySourceBadge)
        tvStatusBanner = findViewById(R.id.tvStatusBanner)
        cardTelemetryWaiting = findViewById(R.id.cardTelemetryWaiting)
        btnWaitingGrantNotif = findViewById(R.id.btnWaitingGrantNotif)
        cardNextTurn = findViewById(R.id.cardNextTurn)
        cardTripSummary = findViewById(R.id.cardTripSummary)
        ivNextTurnArrow = findViewById(R.id.ivNextTurnArrow)
        tvNextTurnDistance = findViewById(R.id.tvNextTurnDistance)
        tvNextTurnRoad = findViewById(R.id.tvNextTurnRoad)
        tvRemainingTime = findViewById(R.id.tvRemainingTime)
        tvRemainingDistance = findViewById(R.id.tvRemainingDistance)
        tvEta = findViewById(R.id.tvEta)
        tvCurrentRoadValue = findViewById(R.id.tvCurrentRoadValue)
        ivFollowingTurnArrow = findViewById(R.id.ivFollowingTurnArrow)
        tvFollowingDistanceBasis = findViewById(R.id.tvFollowingDistanceBasis)
        tvFollowingTurnRoad = findViewById(R.id.tvFollowingTurnRoad)
        ivThirdTurnArrow = findViewById(R.id.ivThirdTurnArrow)
        tvThirdDistanceBasis = findViewById(R.id.tvThirdDistanceBasis)
        tvThirdTurnRoad = findViewById(R.id.tvThirdTurnRoad)
        panelQuickActionsRow = findViewById(R.id.panelQuickActionsRow)
        btnPanelSplitMaps = findViewById(R.id.btnPanelSplitMaps)
        btnPanelOverlay = findViewById(R.id.btnPanelOverlay)
        btnSimPauseResume = findViewById(R.id.btnSimPauseResume)
    }

    private fun applyWindowInsetsSupport() {
        ViewCompat.setOnApplyWindowInsetsListener(rootContainer) { view, insets ->
            val safe = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            if (view.paddingLeft != safe.left || view.paddingTop != safe.top ||
                view.paddingRight != safe.right || view.paddingBottom != safe.bottom
            ) {
                view.setPadding(safe.left, safe.top, safe.right, safe.bottom)
                applyResponsiveGeometry()
            }
            insets
        }
    }

    private fun setupControls() {
        findViewById<View>(R.id.btnGuidanceOptions).setOnClickListener {
            companionHostContainer.isVisible = !companionHostContainer.isVisible
            if (companionHostContainer.isVisible) guidanceScroll.post {
                if (companionHostContainer.isVisible) {
                    guidanceScroll.smoothScrollTo(0, guidanceScroll.getChildAt(0).height)
                }
            } else {
                guidanceScroll.scrollTo(0, 0)
            }
        }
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
            if (HeadunitSessionStateHolder.displayMode == HeadunitDisplayMode.COMPANION_SPLIT_OR_ASSIST ||
                HeadunitSessionStateHolder.displayMode == HeadunitDisplayMode.ANDROID_AUTO_SELF_MODE
            ) {
                renderActiveRealTelemetry()
            }
        }

        btnSplitRatio.setOnClickListener {
            val options = HeadunitLayoutOption.entries
            val nextIdx = (options.indexOf(appearanceStore.headunitLayout) + 1) % options.size
            appearanceStore.headunitLayout = options[nextIdx]
            applyAppearanceAndLayout()
        }

        findViewById<MaterialButton>(R.id.btnArrivalCancelReturn).setOnClickListener {
            val acts = coordinator.onCancelReturnCountdown()
            if (acts.isEmpty()) cancelArrivalCountdownUi() else executeCoordinatorActions(acts)
        }
        findViewById<MaterialButton>(R.id.btnArrivalReturnNow).setOnClickListener {
            coordinator.onCancelReturnCountdown()
            cancelArrivalCountdownUi()
            endActiveModeAndReturnIdle()
        }

        findViewById<MaterialButton>(R.id.btnMigrationDismiss).setOnClickListener {
            appearanceStore.alpha6MigratedFromAaBannerPending = false
            migrationNoticeBanner.visibility = View.GONE
        }
        findViewById<MaterialButton>(R.id.btnMigrationSwitchAa).setOnClickListener {
            appearanceStore.defaultNavigationModeName = NavigationCoordinator.DefaultNavMode.AA_SELF_MODE.name
            appearanceStore.alpha6MigratedFromAaBannerPending = false
            migrationNoticeBanner.visibility = View.GONE
            refreshEnvironmentReadiness()
            Toast.makeText(this, R.string.nav_mode_aa, Toast.LENGTH_SHORT).show()
        }

        // Maps-First primary standby launch button (NEVER starts AA unless user explicitly opted into AA mode)
        btnIdlePrimaryLaunch.setOnClickListener {
            val defaultMode = NavigationCoordinator.DefaultNavMode.fromName(appearanceStore.defaultNavigationModeName)
            val snap = HeadunitSessionStateHolder.lastEnvSnapshot
            when {
                defaultMode == NavigationCoordinator.DefaultNavMode.AA_SELF_MODE &&
                    HeadunitSessionStateHolder.lastEnvEvaluation?.aaExperimentalAvailable == true -> {
                    val acts = coordinator.onManualStartMode(
                        NavigationCoordinator.DefaultNavMode.AA_SELF_MODE,
                        HeadunitSessionStateHolder.activeDestination?.toCoordinatorContext(),
                        buildCoordinatorPolicy(),
                        buildCapabilities()
                    )
                    executeCoordinatorActions(acts)
                }
                snap?.mapsInstalled == true -> {
                    val acts = coordinator.onManualStartMode(
                        NavigationCoordinator.DefaultNavMode.GOOGLE_MAPS_NATIVE,
                        HeadunitSessionStateHolder.activeDestination?.toCoordinatorContext(),
                        buildCoordinatorPolicy(),
                        buildCapabilities()
                    )
                    executeCoordinatorActions(acts)
                }
                else -> showEnvironmentSetupGuideDialog()
            }
        }
        findViewById<MaterialButton>(R.id.btnIdleOpenCompanion).setOnClickListener {
            enterCompanionMode()
        }
        findViewById<MaterialButton>(R.id.btnIdleNativeMaps).setOnClickListener {
            startOrFocusNativeMapsViaCoordinator(preferAdjacentSplit = false)
        }
        findViewById<MaterialButton>(R.id.btnEnvSetupGuide).setOnClickListener {
            showEnvironmentSetupGuideDialog()
        }
        findViewById<MaterialButton>(R.id.btnSimToggle).setOnClickListener {
            enterSimulationMode()
        }

        btnStageAaSelfMode.setOnClickListener { triggerAaSelfModeLaunch() }
        btnStageAaSettings.setOnClickListener {
            if (!OpenHeadunitBridge.openAndroidAutoSettings(this)) {
                showEnvironmentSetupGuideDialog()
            }
        }
        findViewById<MaterialButton>(R.id.btnLaunchSplitMaps).setOnClickListener {
            startOrFocusNativeMapsViaCoordinator(preferAdjacentSplit = true)
        }
        btnToggleOverlay.setOnClickListener { toggleLargeFontOverlay() }
        findViewById<MaterialButton>(R.id.btnEnableNotifAccess).setOnClickListener {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        }
        btnWaitingGrantNotif.setOnClickListener {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        }
        findViewById<MaterialButton>(R.id.btnMapReadabilityGuide).setOnClickListener {
            showMapReadabilityGuideDialog()
        }
        findViewById<MaterialButton>(R.id.btnLaunchMapsHandoff).setOnClickListener {
            startOrFocusNativeMapsViaCoordinator(preferAdjacentSplit = false)
        }
        btnPanelSplitMaps.setOnClickListener {
            startOrFocusNativeMapsViaCoordinator(preferAdjacentSplit = true)
        }
        btnPanelOverlay.setOnClickListener { toggleLargeFontOverlay() }

        btnWebLayoutToggle.setOnClickListener {
            val nextDesktop = !appearanceStore.webDesktopLayoutEnabled
            appearanceStore.webDesktopLayoutEnabled = nextDesktop
            applyWebLayoutPreference(reload = true)
        }
        findViewById<MaterialButton>(R.id.btnWebReload).setOnClickListener { webMapHost.reload() }
        findViewById<MaterialButton>(R.id.btnWebOpenNativeMaps).setOnClickListener {
            launchNativeGoogleMaps(preferAdjacentSplit = false)
        }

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

    private fun refreshMigrationBanner() {
        migrationNoticeBanner.visibility = if (
            appearanceStore.alpha6MigratedFromAaBannerPending &&
            HeadunitSessionStateHolder.displayMode == HeadunitDisplayMode.IDLE_STANDBY
        ) {
            View.VISIBLE
        } else {
            View.GONE
        }
    }

    private fun buildCoordinatorPolicy(): NavigationCoordinator.Policy = NavigationCoordinator.Policy(
        defaultMode = NavigationCoordinator.DefaultNavMode.fromName(appearanceStore.defaultNavigationModeName),
        autoStartOnBleReceive = appearanceStore.autoStartOnBleReceive,
        confirmReplaceWhileNavigating = appearanceStore.confirmReplaceWhileNavigating,
        nativeMapsPresentation = NavigationCoordinator.NativeMapsPresentation.fromName(appearanceStore.nativeMapsPresentationName),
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
            notificationAccessGranted = GoogleMapsNotificationCompanionService.isNotificationAccessGranted(this),
            yuaNavInForeground = isUiCurrentlyVisible(),
            multiWindowSupported = snap?.multiWindowSupported ?: true,
            isInMultiWindowMode = isInMultiWindowMode
        )
    }

    private fun startOrFocusNativeMapsViaCoordinator(preferAdjacentSplit: Boolean) {
        val snap = coordinator.snapshot()
        val alreadyActiveMaps = snap.activeProvider == NavigationCoordinator.ActiveProvider.GOOGLE_MAPS_NATIVE &&
            snap.state in setOf(
                NavigationCoordinator.State.LAUNCHING,
                NavigationCoordinator.State.NAVIGATING,
                NavigationCoordinator.State.REROUTING,
                NavigationCoordinator.State.INTERRUPTED
            )
        if (alreadyActiveMaps) {
            enterCompanionMode()
            launchNativeGoogleMaps(preferAdjacentSplit = preferAdjacentSplit)
            return
        }
        val presentation = if (preferAdjacentSplit) {
            NavigationCoordinator.NativeMapsPresentation.SPLIT_SCREEN_ADJACENT
        } else {
            NavigationCoordinator.NativeMapsPresentation.FULLSCREEN_WITH_OVERLAY
        }
        val acts = coordinator.onManualStartMode(
            mode = NavigationCoordinator.DefaultNavMode.GOOGLE_MAPS_NATIVE,
            destination = HeadunitSessionStateHolder.activeDestination?.toCoordinatorContext(),
            policy = buildCoordinatorPolicy().copy(nativeMapsPresentation = presentation),
            caps = buildCapabilities()
        )
        executeCoordinatorActions(acts)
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
                    val dest = HeadunitSessionStateHolder.getPendingLaunchDestination(action.generation)
                        ?: HeadunitSessionStateHolder.activeDestination
                        ?: ResolvedDestination(action.destination.label, null, null, null, action.destination.query, null)
                    showDestinationConfirmationDialog(dest, isReplacement = false)
                }
                is NavigationCoordinator.Action.PromptReplaceConfirmation -> {
                    val incoming = action.shareId?.let { pendingResolvedDestinationByShareId[it] }
                        ?: HeadunitSessionStateHolder.getPendingLaunchDestination(action.generation)
                        ?: ResolvedDestination(action.incoming.label, null, null, null, action.incoming.query, null)
                    showReplaceDestinationDialog(incoming, action.generation, action.shareId)
                }
                is NavigationCoordinator.Action.LaunchNativeMaps -> {
                    val resolved = HeadunitSessionStateHolder.getPendingLaunchDestination(action.generation)
                        ?: HeadunitSessionStateHolder.activeDestination
                        ?: ResolvedDestination(action.destination.label, null, null, null, action.destination.query, null)
                    HeadunitSessionStateHolder.activeDestination = resolved
                    cancelPostedReturnNotification()
                    HeadunitSessionStateHolder.startNewSession(
                        generation = action.generation,
                        provider = NavigationCoordinator.ActiveProvider.GOOGLE_MAPS_NATIVE
                    )
                    // P1-5: Re-verify foreground visibility right before startActivity() to respect Android 10-17 BAL
                    if (!isUiCurrentlyVisible()) {
                        HeadunitSessionStateHolder.putPendingLaunchDestination(action.generation, resolved)
                        val failActs = coordinator.onLaunchFailed(
                            action.generation,
                            "Android background launch restricted",
                            balBlocked = true
                        )
                        executeCoordinatorActions(failActs)
                        continue
                    }
                    HeadunitSessionStateHolder.removePendingLaunchDestination(action.generation)
                    enterCompanionMode()
                    val outcome = launchNativeGoogleMaps(preferAdjacentSplit = action.preferAdjacentSplit)
                    when (outcome) {
                        MapsLaunchOutcome.MAPS_NOT_INSTALLED -> {
                            val failActs = coordinator.onLaunchFailed(
                                action.generation,
                                getString(R.string.msg_maps_not_installed),
                                balBlocked = false
                            )
                            executeCoordinatorActions(failActs)
                        }
                        MapsLaunchOutcome.FAILED_BAL_OR_SECURITY -> {
                            HeadunitSessionStateHolder.putPendingLaunchDestination(action.generation, resolved)
                            val failActs = coordinator.onLaunchFailed(
                                action.generation,
                                "Android background launch restricted",
                                balBlocked = true
                            )
                            executeCoordinatorActions(failActs)
                        }
                        MapsLaunchOutcome.LAUNCHED_FULLSCREEN_FALLBACK -> {
                            if (Settings.canDrawOverlays(this)) {
                                startOverlayForegroundService(LargeFontNavigationOverlayService.ACTION_SHOW)
                                HeadunitSessionStateHolder.overlayActive = true
                                refreshOverlayButtonLabel()
                            }
                            Toast.makeText(
                                this,
                                getString(R.string.msg_auto_started_maps, action.destination.label),
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                        MapsLaunchOutcome.LAUNCHED_ADJACENT_IN_SPLIT,
                        MapsLaunchOutcome.LAUNCHED_ADJACENT_REQUESTED_FROM_FULLSCREEN -> {
                            Toast.makeText(
                                this,
                                getString(R.string.msg_auto_started_maps, action.destination.label),
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    }
                }
                is NavigationCoordinator.Action.LaunchAaSelfMode -> {
                    val resolved = HeadunitSessionStateHolder.getPendingLaunchDestination(action.generation)
                        ?: HeadunitSessionStateHolder.activeDestination
                        ?: ResolvedDestination(action.destination.label, null, null, null, action.destination.query, null)
                    HeadunitSessionStateHolder.activeDestination = resolved
                    cancelPostedReturnNotification()
                    HeadunitSessionStateHolder.startNewSession(
                        generation = action.generation,
                        provider = NavigationCoordinator.ActiveProvider.AA_SELF_MODE_EXTERNAL_OHU
                    )
                    if (!isUiCurrentlyVisible()) {
                        HeadunitSessionStateHolder.putPendingLaunchDestination(action.generation, resolved)
                        val failActs = coordinator.onLaunchFailed(
                            action.generation,
                            "Android background launch restricted",
                            balBlocked = true
                        )
                        executeCoordinatorActions(failActs)
                        continue
                    }
                    HeadunitSessionStateHolder.removePendingLaunchDestination(action.generation)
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
                is NavigationCoordinator.Action.PostLaunchActionNotification -> {
                    postVerifiedLaunchActionNotification(
                        generation = action.generation,
                        destinationLabel = action.destination.label,
                        reason = action.reason
                    )
                }
                is NavigationCoordinator.Action.ScheduleReturnHome -> {
                    startArrivalCountdownUi(
                        generation = action.generation,
                        delayMs = action.delayMs,
                        returnEventId = action.returnEventId,
                        deadlineMonotonicMs = action.deadlineMonotonicMs
                    )
                }
                NavigationCoordinator.Action.CancelScheduledReturnHome -> {
                    cancelArrivalCountdownUi()
                    cancelPostedReturnNotification()
                }
                is NavigationCoordinator.Action.ReturnHomeDirectly -> {
                    cancelArrivalCountdownUi()
                    cancelPostedReturnNotification()
                    endActiveModeAndReturnIdle()
                }
                is NavigationCoordinator.Action.PostReturnHomeNotification -> {
                    cancelArrivalCountdownUi()
                    postVerifiedReturnHomeNotification(
                        generation = action.generation,
                        returnEventId = action.returnEventId,
                        reason = action.reason
                    )
                    endActiveModeAndReturnIdle()
                }
                is NavigationCoordinator.Action.SurfaceError -> {
                    Toast.makeText(this, action.reason, Toast.LENGTH_LONG).show()
                    if (action.aaNeedsSetup) {
                        showEnvironmentSetupGuideDialog()
                    }
                }
                NavigationCoordinator.Action.ClearSessionTelemetry -> {
                    HeadunitSessionStateHolder.clearSessionTelemetry()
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
            // Strictly respect linkResolver's viewport-only safety: NEVER turn viewportHint into fake pinCoordinate!
            val destination = when (res) {
                is LinkResolutionResult.Resolved -> res.destination
                is LinkResolutionResult.NeedsConfirmation -> res.destination ?: fallbackDest
                is LinkResolutionResult.RejectedSecurity, is LinkResolutionResult.Failed -> fallbackDest
            }
            pendingResolvedDestinationByShareId[share.messageId] = destination
            if (pendingResolvedDestinationByShareId.size > 16) {
                val oldestKey = pendingResolvedDestinationByShareId.keys.firstOrNull()
                if (oldestKey != null) pendingResolvedDestinationByShareId.remove(oldestKey)
            }
            HeadunitSessionStateHolder.putPendingLaunchDestination(generation, destination)
            val actions = coordinator.onDestinationResolved(
                resolveGeneration = generation,
                destination = destination.toCoordinatorContext(),
                policy = buildCoordinatorPolicy(),
                caps = buildCapabilities(),
                shareId = share.messageId
            )
            executeCoordinatorActions(actions)
        }
    }

    private fun startArrivalCountdownUi(
        generation: Long,
        delayMs: Long,
        returnEventId: Long,
        deadlineMonotonicMs: Long
    ) {
        returnCountdownJob?.cancel()
        val effectiveDeadline = if (deadlineMonotonicMs > 0L) {
            deadlineMonotonicMs
        } else {
            SystemClock.elapsedRealtime() + delayMs.coerceAtLeast(1_000L)
        }
        HeadunitSessionStateHolder.activeReturnCountdownGeneration = generation
        HeadunitSessionStateHolder.activeReturnCountdownEventId = returnEventId
        HeadunitSessionStateHolder.activeReturnCountdownDeadlineMs = effectiveDeadline

        arrivalReturnBanner.visibility = View.VISIBLE
        val progress = findViewById<ProgressBar>(R.id.arrivalReturnProgress)
        progress.max = delayMs.coerceAtLeast(1L).toInt()
        returnCountdownJob = lifecycleScope.launch {
            while (isActive) {
                val remainingMs = effectiveDeadline - SystemClock.elapsedRealtime()
                if (remainingMs <= 0L) break
                val sec = ((remainingMs + 999L) / 1000L).toInt().coerceAtLeast(1)
                progress.progress = remainingMs.coerceAtMost(progress.max.toLong()).toInt()
                tvArrivalBannerText.text = getString(R.string.arrival_banner_fmt, sec)
                delay(minOf(remainingMs, 1_000L))
            }
            tvArrivalBannerText.text = getString(R.string.arrival_banner_now)
            val acts = coordinator.onReturnHomeTimerFired(
                generation = generation,
                caps = buildCapabilities(),
                returnEventId = returnEventId
            )
            executeCoordinatorActions(acts)
        }
    }

    private fun restorePendingReturnCountdownIfNeeded() {
        val snap = coordinator.snapshot()
        val deadline = snap.returnDeadlineMonotonicMs
            ?: HeadunitSessionStateHolder.activeReturnCountdownDeadlineMs
        val eventId = snap.pendingReturnEventId
            ?: HeadunitSessionStateHolder.activeReturnCountdownEventId
            ?: 0L
        if (!snap.returnCountdownActive || deadline == null) {
            arrivalReturnBanner.visibility = View.GONE
            return
        }
        val remainingMs = deadline - SystemClock.elapsedRealtime()
        if (remainingMs <= 0L) {
            val acts = coordinator.onReturnHomeTimerFired(
                generation = snap.sessionGeneration,
                caps = buildCapabilities(),
                returnEventId = eventId.takeIf { it > 0L }
            )
            executeCoordinatorActions(acts)
        } else if (returnCountdownJob?.isActive != true) {
            startArrivalCountdownUi(
                generation = snap.sessionGeneration,
                delayMs = remainingMs,
                returnEventId = eventId,
                deadlineMonotonicMs = deadline
            )
        }
    }

    private fun cancelArrivalCountdownUi() {
        returnCountdownJob?.cancel()
        returnCountdownJob = null
        HeadunitSessionStateHolder.activeReturnCountdownGeneration = null
        HeadunitSessionStateHolder.activeReturnCountdownEventId = null
        HeadunitSessionStateHolder.activeReturnCountdownDeadlineMs = null
        arrivalReturnBanner.visibility = View.GONE
    }

    private fun canPostNotifications(): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            return false
        }
        return NotificationManagerCompat.from(this).areNotificationsEnabled()
    }

    private fun cancelPostedReturnNotification() {
        runCatching {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.cancel(NOTIF_RETURN_ID)
        }
    }

    /**
     * Posts a BAL-compliant, generation- and eventId-bound return notification WITHOUT permissive
     * sender-side ActivityOptions BAL flags (Android 14–17 compliant; system click launches Activity).
     */
    private fun postVerifiedReturnHomeNotification(
        generation: Long,
        returnEventId: Long,
        reason: NavigationCoordinator.ReturnReason
    ) {
        if (!canPostNotifications()) {
            Log.w(TAG, "Return notification skipped: notifications disabled or POST_NOTIFICATIONS denied")
            return
        }
        val lctx = appearanceStore.localizedContext(this)
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(
            NotificationChannel(
                CHANNEL_LINKS,
                lctx.getString(R.string.notif_channel_links),
                NotificationManager.IMPORTANCE_HIGH
            )
        )
        val returnIntent = Intent(this, HeadunitMainActivity::class.java).apply {
            action = HeadunitLinkReceiverService.ACTION_RETURN_HOME
            putExtra(EXTRA_RETURN_GENERATION, generation)
            putExtra(EXTRA_RETURN_EVENT_ID, returnEventId)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        val pendingIntent = PendingIntent.getActivity(
            this,
            2003,
            returnIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val title = if (reason == NavigationCoordinator.ReturnReason.ARRIVED) {
            lctx.getString(R.string.notif_arrived_title)
        } else {
            lctx.getString(R.string.notif_return_title)
        }
        val notif = NotificationCompat.Builder(this, CHANNEL_LINKS)
            .setSmallIcon(R.drawable.ic_yuanav_launcher)
            .setContentTitle(title)
            .setContentText(lctx.getString(R.string.notif_return_body))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)
            .build()
        nm.notify(NOTIF_RETURN_ID, notif)
    }

    /**
     * Posts a BAL-compliant actionable launch notification bound to [generation] so tapping it
     * resumes the exact pending destination launch instead of merely opening an idle screen.
     */
    private fun postVerifiedLaunchActionNotification(
        generation: Long,
        destinationLabel: String,
        reason: String
    ) {
        if (!canPostNotifications()) {
            Log.w(TAG, "Launch action notification skipped: notifications disabled or POST_NOTIFICATIONS denied")
            return
        }
        val lctx = appearanceStore.localizedContext(this)
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(
            NotificationChannel(
                CHANNEL_LINKS,
                lctx.getString(R.string.notif_channel_links),
                NotificationManager.IMPORTANCE_HIGH
            )
        )
        val resumeIntent = Intent(this, HeadunitMainActivity::class.java).apply {
            action = ACTION_RESUME_PENDING_LAUNCH
            putExtra(EXTRA_LAUNCH_GENERATION, generation)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        val pendingIntent = PendingIntent.getActivity(
            this,
            2005,
            resumeIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notif = NotificationCompat.Builder(this, CHANNEL_LINKS)
            .setSmallIcon(R.drawable.ic_yuanav_launcher)
            .setContentTitle(lctx.getString(R.string.notif_launch_action_title_fmt, destinationLabel))
            .setContentText(reason)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)
            .build()
        nm.notify(NOTIF_LAUNCH_ACTION_ID, notif)
    }

    private fun registerAaTelemetryBridge() {
        // Passive receiver only; strictly gated to active experimental AA mode so Maps mode is never polluted!
        aaTelemetryReceiver = OpenHeadunitBridge.registerTelemetryReceiver(
            context = this,
            onTelemetry = { telemetry ->
                val aaModeActive = HeadunitSessionStateHolder.displayMode == HeadunitDisplayMode.ANDROID_AUTO_SELF_MODE ||
                    appearanceStore.defaultNavigationModeName == NavigationCoordinator.DefaultNavMode.AA_SELF_MODE.name
                if (!aaModeActive) return@registerTelemetryReceiver

                val token = HeadunitSessionStateHolder.captureSessionToken()
                if (!token.accepting) return@registerTelemetryReceiver

                val active = telemetry?.takeIf { !it.isStopSignal }
                HeadunitSessionStateHolder.latestAaTelemetry = active
                if (telemetry != null) {
                    val obs = OpenHeadunitNavContract.toGuidanceObservation(
                        telemetry = telemetry,
                        sessionId = token.sessionId,
                        observedMonotonicMs = SystemClock.elapsedRealtime()
                    )
                    HeadunitSessionStateHolder.ingestGuidanceObservation(obs, capturedToken = token)
                }
                runOnUiThread {
                    if (telemetry != null) {
                        val acts = coordinator.onAaNavigationTelemetry(
                            generation = token.coordinatorGeneration,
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
                    if (HeadunitSessionStateHolder.displayMode == HeadunitDisplayMode.ANDROID_AUTO_SELF_MODE) {
                        renderActiveRealTelemetry()
                    }
                }
            },
            onSessionState = { payload ->
                val aaModeActive = HeadunitSessionStateHolder.displayMode == HeadunitDisplayMode.ANDROID_AUTO_SELF_MODE ||
                    appearanceStore.defaultNavigationModeName == NavigationCoordinator.DefaultNavMode.AA_SELF_MODE.name
                if (!aaModeActive) return@registerTelemetryReceiver

                val token = HeadunitSessionStateHolder.captureSessionToken()
                HeadunitSessionStateHolder.aaBridgeSessionState = payload.state
                runOnUiThread {
                    val acts = coordinator.onAaSessionState(
                        generation = token.coordinatorGeneration,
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

        // Maps-First environment summary (NO AA/OHU requirements shown as blockers on primary dashboard!)
        tvEnvGmsMaps.text = if (snap.mapsInstalled) {
            getString(R.string.env_gms_ok_fmt, snap.mapsVersion ?: "OK")
        } else {
            getString(R.string.env_gms_missing)
        }
        tvEnvAaStatus.text = getString(notificationAccessLabel())

        val defaultMode = NavigationCoordinator.DefaultNavMode.fromName(appearanceStore.defaultNavigationModeName)
        btnIdlePrimaryLaunch.text = when {
            defaultMode == NavigationCoordinator.DefaultNavMode.AA_SELF_MODE && eval.aaExperimentalAvailable ->
                getString(R.string.btn_idle_aa_self_mode)
            eval.recommendedRoute == HeadunitEnvironmentPolicy.RecommendedNavRoute.ROUTE_F1_SPLIT_SCREEN_MAPS ->
                getString(R.string.btn_idle_maps_split_primary)
            eval.recommendedRoute == HeadunitEnvironmentPolicy.RecommendedNavRoute.NATIVE_MAPS_HANDOFF ->
                getString(R.string.btn_idle_native_maps)
            else -> getString(R.string.btn_env_setup_guide)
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
        val split = WindowMetricsAndSplitHelper.measure(this, rootContainer)
        val msg = buildString {
            appendLine("=== Primary Mode: Native Google Maps Split-Screen ===")
            appendLine("Android API: ${snap.androidSdkInt} (${snap.abiList.joinToString()})")
            appendLine("Google Maps: ${if (snap.mapsInstalled) "OK (${snap.mapsVersion})" else "Missing"}")
            appendLine("GMS: ${if (snap.gmsInstalled) "OK (${snap.gmsVersion})" else "Missing"}")
            appendLine("Multi-Window Support: ${snap.multiWindowSupported} (Active now: ${split.isInMultiWindowMode}, Window=${split.windowWidthDp}×${split.windowHeightDp}dp)")
            appendLine(getString(notificationAccessLabel()))
            appendLine("Backup Overlay (SYSTEM_ALERT_WINDOW): ${snap.overlayPermissionGranted}")
            appendLine()
            appendLine("=== Optional Experimental Mode (AA / OHU) ===")
            appendLine("Android Auto: ${if (snap.androidAutoInstalled) "Installed (${snap.androidAutoVersion})" else "Not installed (Not required for Maps mode)"}")
            appendLine("Open Headunit: ${if (snap.openHeadunitInstalled) "Installed (${snap.openHeadunitVersion})" else "Not installed (Not required for Maps mode)"}")
            if (eval.diagnosticNotes.isNotEmpty()) {
                appendLine()
                eval.diagnosticNotes.forEach { appendLine("• $it") }
            }
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.btn_env_setup_guide)
            .setMessage(msg)
            .setPositiveButton(android.R.string.ok, null)
            .setNeutralButton(R.string.btn_enable_notif_access) { _, _ ->
                startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
            }
            .show()
    }

    private fun showMapReadabilityGuideDialog() {
        AlertDialog.Builder(this)
            .setTitle(R.string.map_readability_title)
            .setMessage(R.string.map_readability_body)
            .setPositiveButton(android.R.string.ok, null)
            .setNeutralButton(R.string.btn_open_display_settings) { _, _ ->
                runCatching { startActivity(Intent(Settings.ACTION_DISPLAY_SETTINGS)) }
            }
            .show()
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

    private fun isRealGuidanceMode(): Boolean = when (HeadunitSessionStateHolder.displayMode) {
        HeadunitDisplayMode.COMPANION_SPLIT_OR_ASSIST, HeadunitDisplayMode.ANDROID_AUTO_SELF_MODE -> true
        else -> false
    }

    private fun applyResponsiveGeometry() {
        val split = WindowMetricsAndSplitHelper.measure(this, rootContainer)
        HeadunitSessionStateHolder.lastSplitReport = split
        val width = (rootContainer.width - rootContainer.paddingLeft - rootContainer.paddingRight)
            .takeIf { it > 0 } ?: dpToPx(split.windowWidthDp)
        val height = (rootContainer.height - rootContainer.paddingTop - rootContainer.paddingBottom)
            .takeIf { it > 0 } ?: dpToPx(split.windowHeightDp)
        val isWide = width >= height && width >= dpToPx(600)
        val isRealGuidance = isRealGuidanceMode()
        val mode = HeadunitSessionStateHolder.displayMode
        val hasLegacyStage = mode == HeadunitDisplayMode.SIMULATION_DEV_ONLY ||
            mode == HeadunitDisplayMode.WEB_PREVIEW_EXPERIMENTAL
        val layoutOpt = appearanceStore.headunitLayout
        val hidePanel = hasLegacyStage && layoutOpt == HeadunitLayoutOption.FULLSCREEN_MAP

        btnSplitRatio.isVisible = hasLegacyStage && !split.isInMultiWindowMode && isWide
        findViewById<View>(R.id.btnGuidanceOptions).isVisible = isRealGuidance
        findViewById<View>(R.id.btnDayNight).isVisible = width >= dpToPx(390)
        findViewById<View>(R.id.tvTopBrand).isVisible = width >= dpToPx(390)
        refreshMigrationBanner()
        idleColumnsContainer.orientation = if (isWide) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
        val outerPad = dpToPx(if (isWide) 24 else 12)
        idleColumnsContainer.setPadding(outerPad, outerPad, outerPad, outerPad)
        idleLeftCardInner.setPadding(0, 0, 0, 0)
        idleLeftCard.layoutParams = LinearLayout.LayoutParams(
            if (isWide) 0 else LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT, if (isWide) 3f else 0f
        ).apply {
            marginEnd = if (isWide) dpToPx(24) else 0
            bottomMargin = if (isWide) 0 else dpToPx(12)
        }
        idleRightColumn.layoutParams = LinearLayout.LayoutParams(
            if (isWide) 0 else LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT, if (isWide) 2f else 0f
        )

        panelQuickActionsRow.isVisible = isRealGuidance
        btnPanelSplitMaps.isVisible = mode == HeadunitDisplayMode.COMPANION_SPLIT_OR_ASSIST
        val cs = ConstraintSet()
        cs.clone(activeWorkspaceContainer)
        if (!hasLegacyStage) {
            cs.clear(R.id.guidanceScroll)
            cs.connect(R.id.guidanceScroll, ConstraintSet.TOP, ConstraintSet.PARENT_ID, ConstraintSet.TOP)
            cs.connect(R.id.guidanceScroll, ConstraintSet.BOTTOM, ConstraintSet.PARENT_ID, ConstraintSet.BOTTOM)
            cs.connect(R.id.guidanceScroll, ConstraintSet.START, ConstraintSet.PARENT_ID, ConstraintSet.START)
            cs.connect(R.id.guidanceScroll, ConstraintSet.END, ConstraintSet.PARENT_ID, ConstraintSet.END)
            cs.constrainWidth(R.id.guidanceScroll, ConstraintSet.MATCH_CONSTRAINT)
            cs.constrainHeight(R.id.guidanceScroll, ConstraintSet.MATCH_CONSTRAINT)
        } else if (!isWide) {
            // The existing map preview uses its own split setting.
            cs.setVisibility(R.id.mapContainer, View.VISIBLE)
            cs.setVisibility(R.id.guidanceScroll, if (hidePanel) View.GONE else View.VISIBLE)
            cs.setVisibility(R.id.panelDivider, if (hidePanel) View.GONE else View.VISIBLE)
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
            cs.setVisibility(R.id.mapContainer, View.VISIBLE)
            cs.setVisibility(R.id.guidanceScroll, if (hidePanel) View.GONE else View.VISIBLE)
            cs.setVisibility(R.id.panelDivider, if (hidePanel) View.GONE else View.VISIBLE)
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
        mapContainer.isVisible = hasLegacyStage
        panelDivider.isVisible = hasLegacyStage && !hidePanel
        guidanceScroll.isVisible = !hidePanel
        guidanceScroll.useWideMaster = isRealGuidance
        guidanceScroll.panelScale = appearanceStore.headunitPanelFontScale.multiplier
        guidanceScroll.requestLayout()

        tvStageSplitRatioInfo.text = if (split.isInMultiWindowMode) {
            val position = when (split.panePosition) {
                SplitPanePosition.RIGHT -> "R"
                SplitPanePosition.LEFT -> "L"
                SplitPanePosition.TOP -> "T"
                SplitPanePosition.BOTTOM -> "B"
                else -> "MW"
            }
            getString(R.string.split_status_active_fmt, split.estimatedAdjacentPercent, split.yuaNavWidthPercent, position)
        } else {
            getString(R.string.split_status_fullscreen_note)
        }
    }

    private fun applyAppearanceAndLayout() {
        applyResponsiveGeometry()
        val uiScale = appearanceStore.uiFontScale.multiplier
        btnCycleFont.text = "${appearanceStore.headunitPanelFontScale.percent}%"
        btnSplitRatio.text = appearanceStore.headunitLayout.label

        tvIdleHeroTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 29f * uiScale)
        tvIdleHeroDesc.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f * uiScale)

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
        refreshMigrationBanner()
        applyResponsiveGeometry()
        refreshIdleInfo()
    }

    private fun enterCompanionMode() {
        HeadunitSessionStateHolder.displayMode = HeadunitDisplayMode.COMPANION_SPLIT_OR_ASSIST
        HeadunitSessionStateHolder.ensureManualObservationSession(NavigationCoordinator.ActiveProvider.GOOGLE_MAPS_NATIVE)
        stopSimulationLoop()
        idleDashboardContainer.visibility = View.GONE
        activeWorkspaceContainer.visibility = View.VISIBLE
        mapView.visibility = View.GONE
        simMapControls.visibility = View.GONE
        webPreviewContainer.visibility = View.GONE
        companionHostContainer.visibility = View.GONE
        tvSimulationBanner.visibility = View.GONE
        btnSimPauseResume.visibility = View.GONE
        // Maps-First: hide AA buttons on primary Maps stage!
        btnStageAaSelfMode.visibility = View.GONE
        btnStageAaSettings.visibility = View.GONE
        tvStageRouteBadge.text = getString(R.string.stage_maps_primary_badge)
        applyAppearanceAndLayout()
        refreshStageHeader()
        renderActiveRealTelemetry()
        refreshOverlayButtonLabel()
    }

    private fun enterAaSelfModeBridge() {
        HeadunitSessionStateHolder.displayMode = HeadunitDisplayMode.ANDROID_AUTO_SELF_MODE
        HeadunitSessionStateHolder.ensureManualObservationSession(NavigationCoordinator.ActiveProvider.AA_SELF_MODE_EXTERNAL_OHU)
        stopSimulationLoop()
        idleDashboardContainer.visibility = View.GONE
        activeWorkspaceContainer.visibility = View.VISIBLE
        mapView.visibility = View.GONE
        simMapControls.visibility = View.GONE
        webPreviewContainer.visibility = View.GONE
        companionHostContainer.visibility = View.GONE
        tvSimulationBanner.visibility = View.GONE
        btnSimPauseResume.visibility = View.GONE
        btnStageAaSelfMode.visibility = View.VISIBLE
        btnStageAaSettings.visibility = View.VISIBLE
        tvStageRouteBadge.text = getString(R.string.stage_route_d_badge)
        applyAppearanceAndLayout()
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
        applyAppearanceAndLayout()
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
        cardTripSummary.visibility = View.GONE
        renderPrimary(null, null, null, R.string.guidance_turn_unavailable)
        guidanceScroll.showOptionalDetails(false, false, false, false, false, false)
        btnSimPauseResume.visibility = View.VISIBLE
        btnSimPauseResume.text = getString(R.string.btn_sim_pause)
        applyAppearanceAndLayout()

        if (simPlayer == null) {
            lifecycleScope.launch {
                val demoDest = ResolvedDestination(
                    label = "測試甲路",
                    pinCoordinate = null,
                    viewportHint = null,
                    placeId = null,
                    query = "測試甲路",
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

    /**
     * Safely clears navigation session, maneuvers, overlay, and timers while keeping BLE v2,
     * pairings, settings, and phone calls/music completely untouched. NEVER force-stops Google Maps!
     */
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
                val fusedNow = HeadunitSessionStateHolder.evaluateFreshGuidance()
                // P1-4: Interrupt navigation ONLY when ALL trusted sources have expired — NEVER on partial expiry!
                if (fusedNow.allTrustedExpired) {
                    val acts = coordinator.onTelemetryStaleTimeout(coordinator.snapshot().sessionGeneration)
                    executeCoordinatorActions(acts)
                }
                if ((fusedNow.staleCleared || fusedNow.allTrustedExpired) &&
                    (HeadunitSessionStateHolder.displayMode == HeadunitDisplayMode.ANDROID_AUTO_SELF_MODE ||
                        HeadunitSessionStateHolder.displayMode == HeadunitDisplayMode.COMPANION_SPLIT_OR_ASSIST)
                ) {
                    renderActiveRealTelemetry()
                }
            }
        }
    }

    private fun renderActiveRealTelemetry() {
        if (HeadunitSessionStateHolder.displayMode == HeadunitDisplayMode.IDLE_STANDBY) return
        renderFusedGuidance(HeadunitSessionStateHolder.evaluateFreshGuidance())
    }

    internal fun renderFusedGuidance(fused: FusedGuidanceState) {
        val snap = coordinator.snapshot()
        val token = HeadunitSessionStateHolder.captureSessionToken()
        val confirmedArrival = snap.state == NavigationCoordinator.State.ARRIVED &&
            snap.sessionGeneration == token.coordinatorGeneration
        val display = fused.toGuidanceDisplay(etaFormatter, confirmedArrival)
        panelMessageCode = display.messageCode
        val isMaps = HeadunitSessionStateHolder.displayMode == HeadunitDisplayMode.COMPANION_SPLIT_OR_ASSIST
        val grantNotificationAccess = isMaps &&
            !GoogleMapsNotificationCompanionService.isNotificationAccessGranted(this)
        tvSimulationBanner.isVisible = false
        cardTelemetryWaiting.isVisible = display.waiting
        btnWaitingGrantNotif.isVisible = grantNotificationAccess
        cardNextTurn.isVisible = !display.waiting
        val arrivalDestination = if (display.maneuver == ManeuverType.ARRIVE) {
            HeadunitSessionStateHolder.activeDestination?.label?.takeIf { it.isNotBlank() }
        } else null
        renderPrimary(
            display.maneuver,
            display.distanceMeters?.let(::formatMeters),
            display.road ?: arrivalDestination,
            display.message,
            display.first?.roundaboutExitNumber
        )
        bindTripSummary(display.eta, display.remainingSeconds, display.remainingMeters)

        val turnLimit = appearanceStore.followTurnDisplayLimit.maxManeuvers
        val second = fused.secondManeuver?.takeIf { display.first != null && turnLimit >= 2 && it.isDisplayable() }
        val third = fused.thirdManeuver?.takeIf {
            second != null && turnLimit >= 3 && it.isDisplayable() &&
                it.source != GuidanceSourceKind.GOOGLE_MAPS_NOTIFICATION
        }
        if (second != null) {
            bindFollowingTurn(second, ivFollowingTurnArrow, tvFollowingTurnRoad, tvFollowingDistanceBasis,
                R.id.tvFollowingDirection, R.string.label_second_turn)
        }
        if (third != null) {
            bindFollowingTurn(third, ivThirdTurnArrow, tvThirdTurnRoad, tvThirdDistanceBasis,
                R.id.tvThirdDirection, R.string.label_third_turn)
        }

        val currentRoad = fused.currentRoad?.value?.takeIf { display.first != null && it.isNotBlank() }
        tvCurrentRoadValue.text = currentRoad
        val sourceLabel = when (fused.primarySource) {
            GuidanceSourceKind.GOOGLE_MAPS_NOTIFICATION -> R.string.telemetry_source_notif
            GuidanceSourceKind.ANDROID_AUTO_CHANNEL_10 -> R.string.telemetry_source_aa
            else -> null
        }
        tvTelemetrySourceBadge.text = sourceLabel?.let(::getString)
        guidanceScroll.showOptionalDetails(
            source = sourceLabel != null && display.first != null,
            currentRoad = currentRoad != null,
            second = second != null,
            third = third != null,
            secondSegment = second?.hasSegmentDistance() == true,
            thirdSegment = third?.hasSegmentDistance() == true
        )

        val split = HeadunitSessionStateHolder.lastSplitReport
        val status = when {
            HeadunitSessionStateHolder.displayMode == HeadunitDisplayMode.WEB_PREVIEW_EXPERIMENTAL ->
                getString(R.string.web_preview_banner)
            display.message == null && !fused.conflictNote.isNullOrBlank() ->
                getString(R.string.status_warning_symbol, fused.conflictNote)
            isMaps && split?.isInMultiWindowMode == true && split.panePosition == SplitPanePosition.LEFT &&
                display.waiting -> getString(R.string.msg_maps_split_side_hint)
            else -> null
        }
        tvStatusBanner.text = status
        tvStatusBanner.isVisible = status != null
        if (NotificationDiagnosticsStore.isEnabled() && isMaps) {
            guidanceScroll.post { recordPanelDisplay() }
        }
    }

    private fun renderPrimary(
        maneuver: ManeuverType?,
        distance: String?,
        road: String?,
        message: Int?,
        exitNumber: Int? = null
    ) {
        val direction = findViewById<View>(R.id.guidanceDirectionColumn)
        direction.isVisible = maneuver != null
        ivNextTurnArrow.maneuver = maneuver ?: ManeuverType.UNKNOWN
        ivNextTurnArrow.isVisible = maneuver != null
        findViewById<TextView>(R.id.tvNextTurnDirection).text = maneuver?.displayDirection(this, exitNumber)
        tvNextTurnDistance.text = distance
        tvNextTurnDistance.isVisible = distance != null
        tvNextTurnRoad.text = road
        tvNextTurnRoad.isVisible = road != null
        val messageView = findViewById<TextView>(R.id.tvPrimaryMessage)
        messageView.text = when (message) {
            R.string.state_rerouting_short -> getString(R.string.status_warning_symbol, getString(message))
            else -> message?.let(::getString)
        }
        messageView.isVisible = message != null
        messageView.setTextColor(getColor(
            if (message == R.string.state_rerouting_short) R.color.hu_warning else R.color.hu_secondary
        ))
    }

    private fun bindTripSummary(eta: String?, seconds: Int?, meters: Int?) {
        fun bindMetric(cellId: Int, value: TextView, text: String?) {
            value.text = text
            findViewById<View>(cellId).isVisible = text != null
        }
        bindMetric(R.id.tripEta, tvEta, eta)
        bindMetric(R.id.tripTime, tvRemainingTime, seconds?.let {
            "${(it / 60).coerceAtLeast(1)} ${getString(R.string.unit_min)}"
        })
        bindMetric(R.id.tripDistance, tvRemainingDistance, meters?.let(::formatMeters))
        findViewById<View>(R.id.tripRemaining).isVisible = seconds != null || meters != null
        cardTripSummary.isVisible = eta != null || seconds != null || meters != null
    }

    private fun bindFollowingTurn(
        step: UpcomingManeuver,
        arrow: ManeuverArrowView,
        roadView: TextView,
        distanceView: TextView,
        directionId: Int,
        stepLabel: Int
    ) {
        arrow.maneuver = step.maneuver
        arrow.isVisible = step.maneuver != ManeuverType.UNKNOWN
        val direction = step.maneuver.displayDirection(this, step.roundaboutExitNumber)
        findViewById<TextView>(directionId).text = if (direction == null) getString(stepLabel)
            else getString(R.string.guidance_step_with_direction, getString(stepLabel), direction)
        roadView.text = step.roadName?.takeIf { it.isNotBlank() }
            ?: step.instructionText?.takeIf { it.isNotBlank() }
        roadView.isVisible = !roadView.text.isNullOrBlank()
        distanceView.text = step.distanceMeters?.let {
            val distance = formatMeters(it)
            when (step.distanceBasis) {
                ManeuverDistanceBasis.FROM_PREVIOUS_TURN -> "$distance *"
                ManeuverDistanceBasis.FROM_CURRENT_POSITION -> "${getString(R.string.basis_from_vehicle)} $distance"
                ManeuverDistanceBasis.UNKNOWN -> null
            }
        }
        distanceView.isVisible = !distanceView.text.isNullOrBlank()
    }

    private fun renderSnapshot(snap: NavigationSnapshot) {
        lastSimSnapshot = snap
        tvSimulationBanner.isVisible = true
        mapView.updateState(snap, mapPrefs)
        val next = snap.nextTurn
        renderPrimary(
            next?.maneuver?.takeUnless { it == ManeuverType.UNKNOWN },
            next?.distanceMeters?.let(::formatMeters),
            next?.roadName?.takeIf { it.isNotBlank() } ?: next?.instructionText?.takeIf { it.isNotBlank() },
            if (next == null) R.string.guidance_turn_unavailable else null
        )
        bindTripSummary(snap.etaEpochMs?.let { etaFormatter.format(Date(it)) },
            snap.remainingDurationSeconds, snap.remainingDistanceMeters)

        val follow = snap.followingTurn?.takeUnless { appearanceStore.followTurnDisplayLimit.maxManeuvers == 1 }
        if (follow != null) {
            bindFollowingTurn(
                UpcomingManeuver(
                    sequenceIndex = 1,
                    maneuver = follow.maneuver,
                    roadName = follow.roadName,
                    distanceMeters = follow.distanceMeters,
                    distanceBasis = when (follow.distanceBasis) {
                        SecondTurnDistanceBasis.FROM_NEXT_TURN -> ManeuverDistanceBasis.FROM_PREVIOUS_TURN
                        SecondTurnDistanceBasis.FROM_CURRENT_POSITION -> ManeuverDistanceBasis.FROM_CURRENT_POSITION
                        SecondTurnDistanceBasis.UNKNOWN -> ManeuverDistanceBasis.UNKNOWN
                    },
                    source = GuidanceSourceKind.SIMULATION_DEV_ONLY,
                    observedMonotonicMs = SystemClock.elapsedRealtime()
                ),
                ivFollowingTurnArrow, tvFollowingTurnRoad, tvFollowingDistanceBasis,
                R.id.tvFollowingDirection, R.string.label_second_turn
            )
        }
        tvCurrentRoadValue.text = snap.currentRoadName
        guidanceScroll.showOptionalDetails(
            source = false,
            currentRoad = !snap.currentRoadName.isNullOrBlank(),
            second = follow != null,
            third = false,
            secondSegment = follow?.distanceMeters != null &&
                follow.distanceBasis == SecondTurnDistanceBasis.FROM_NEXT_TURN,
            thirdSegment = false
        )
    }

    private fun recordPanelDisplay() {
        if (!NotificationDiagnosticsStore.isEnabled() || !isActivityResumed) return
        val isMaps = HeadunitSessionStateHolder.displayMode == HeadunitDisplayMode.COMPANION_SPLIT_OR_ASSIST
        if (!isMaps) return
        val etaVisible = tvEta.isShown && tvEta.getGlobalVisibleRect(Rect())
        val arrowVisible = ivNextTurnArrow.maneuver != ManeuverType.ARRIVE &&
            ivNextTurnArrow.isShown && ivNextTurnArrow.getGlobalVisibleRect(Rect())
        NotificationDiagnosticsStore.recordDisplayState(etaVisible, arrowVisible, panelMessageCode)
    }

    private fun notificationAccessLabel(): Int = when {
        !GoogleMapsNotificationCompanionService.isNotificationAccessGranted(this) -> R.string.env_notif_access_missing
        GoogleMapsNotificationCompanionService.isConnected -> R.string.env_notif_access_ok
        else -> R.string.env_notif_access_paused
    }

    private fun refreshStageHeader() {
        val dest = HeadunitSessionStateHolder.activeDestination
        tvStageDestination.text = if (dest != null) {
            getString(R.string.stage_dest_fmt, dest.label ?: dest.query ?: "Google Maps")
        } else {
            getString(R.string.stage_dest_none)
        }
        val coordState = coordinator.snapshot().state.name
        val statusSummary = if (HeadunitSessionStateHolder.displayMode == HeadunitDisplayMode.ANDROID_AUTO_SELF_MODE) {
            val eval = HeadunitSessionStateHolder.lastEnvEvaluation
            buildString {
                append("${HeadunitSessionStateHolder.aaBridgeSessionState} · $coordState")
                if (eval?.requiresManualHeadunitServerAfterReboot == true) {
                    append(" · 127.0.0.1:5277")
                }
            }
        } else {
            getString(notificationAccessLabel())
        }
        tvStageSessionStatus.text = statusSummary
    }

    private fun updateTransportBadge(uiState: BleLinkUiState) {
        val connectedStates = setOf(BleLinkUiState.CONNECTED, BleLinkUiState.SENDING, BleLinkUiState.DELIVERED)
        if (uiState in connectedStates) bleDisconnected = false
        if (lastBleState in connectedStates && uiState !in connectedStates) bleDisconnected = true
        lastBleState = uiState
        val label = when (uiState) {
            BleLinkUiState.RADIO_OFF -> R.string.pill_bt_off
            BleLinkUiState.RECOVERING -> R.string.pill_bt_recovering
            BleLinkUiState.PERMISSION_REQUIRED -> R.string.pill_perm_needed
            BleLinkUiState.CONNECTED, BleLinkUiState.SENDING, BleLinkUiState.DELIVERED -> R.string.pill_ble_connected
            BleLinkUiState.ERROR -> R.string.status_ble_disconnected
            else -> if (bleDisconnected) R.string.status_ble_disconnected else R.string.pill_ble_ready
        }
        val connected = label == R.string.pill_ble_connected
        val warning = !connected && label != R.string.pill_ble_ready
        val symbol = when {
            connected -> R.string.status_connected_symbol
            warning -> R.string.status_warning_symbol
            else -> R.string.status_waiting_symbol
        }
        tvTransportBadge.text = getString(symbol, getString(label))
        tvTransportBadge.setTextColor(getColor(if (warning) R.color.hu_warning else R.color.hu_accent))
        tvIdleTransportDetail.text = tvTransportBadge.text
        tvIdleTransportDetail.setTextColor(getColor(if (warning) R.color.hu_warning else R.color.hu_accent))
        refreshLanStatus()
    }

    private fun refreshLanStatus() {
        findViewById<TextView>(R.id.tvIdleLanStatus).setText(
            if (HeadunitSessionStateHolder.lanFallbackActive) R.string.idle_lan_active else R.string.lan_stopped
        )
    }

    private fun refreshIdleInfo() {
        val pairedCount = peerStore.loadAllPeers().size
        tvIdlePairedSummary.text = getString(R.string.idle_paired_count_fmt, pairedCount)
        refreshLanStatus()
        val modeLabel = when (NavigationCoordinator.DefaultNavMode.fromName(appearanceStore.defaultNavigationModeName)) {
            NavigationCoordinator.DefaultNavMode.GOOGLE_MAPS_NATIVE -> R.string.nav_mode_maps
            NavigationCoordinator.DefaultNavMode.AA_SELF_MODE -> R.string.nav_mode_aa
            NavigationCoordinator.DefaultNavMode.ASK_EACH_TIME -> R.string.nav_mode_ask
        }
        findViewById<TextView>(R.id.tvIdleDefaultMode).text = getString(R.string.idle_default_mode, getString(modeLabel))
        val dest = HeadunitSessionStateHolder.activeDestination
        if (dest != null) {
            tvIdleDestinationChip.visibility = View.VISIBLE
            tvIdleDestinationChip.text = getString(R.string.idle_last_dest_fmt, dest.label ?: dest.query ?: "Google Maps")
        } else {
            tvIdleDestinationChip.visibility = View.GONE
        }
    }

    private fun refreshOverlayButtonLabel() {
        val labelRes = if (HeadunitSessionStateHolder.overlayActive) R.string.btn_toggle_overlay_off else R.string.btn_toggle_overlay_on
        btnToggleOverlay.text = getString(labelRes)
        btnPanelOverlay.text = getString(if (HeadunitSessionStateHolder.overlayActive) R.string.btn_toggle_overlay_off else R.string.btn_panel_overlay)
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

    private fun launchNativeGoogleMaps(preferAdjacentSplit: Boolean): MapsLaunchOutcome {
        val outcome = WindowMetricsAndSplitHelper.launchGoogleMaps(
            context = this,
            destination = HeadunitSessionStateHolder.activeDestination,
            preferAdjacentSplit = preferAdjacentSplit,
            isCurrentlyInMultiWindow = isInMultiWindowMode
        )
        HeadunitSessionStateHolder.lastMapsLaunchOutcome = outcome
        when (outcome) {
            MapsLaunchOutcome.LAUNCHED_ADJACENT_REQUESTED_FROM_FULLSCREEN -> {
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S_V2) {
                    Toast.makeText(this, R.string.msg_split_hint, Toast.LENGTH_LONG).show()
                }
            }
            MapsLaunchOutcome.LAUNCHED_FULLSCREEN_FALLBACK -> {
                Toast.makeText(this, R.string.msg_split_degraded_fullscreen, Toast.LENGTH_SHORT).show()
            }
            MapsLaunchOutcome.MAPS_NOT_INSTALLED -> {
                Toast.makeText(this, R.string.msg_maps_not_installed, Toast.LENGTH_LONG).show()
                showEnvironmentSetupGuideDialog()
            }
            MapsLaunchOutcome.FAILED_BAL_OR_SECURITY -> {
                Toast.makeText(this, R.string.msg_maps_not_installed, Toast.LENGTH_SHORT).show()
            }
            MapsLaunchOutcome.LAUNCHED_ADJACENT_IN_SPLIT -> {
                // Clean adjacent split update; no intrusive toast needed
            }
        }
        return outcome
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
                val isManualOverlayReturn = intent.getBooleanExtra(EXTRA_RETURN_MANUAL_USER, false)
                val gen = intent.getLongExtra(EXTRA_RETURN_GENERATION, -1L)
                val eventId = intent.getLongExtra(EXTRA_RETURN_EVENT_ID, -1L)
                if (isManualOverlayReturn) {
                    val acts = coordinator.onUserCancelNavigation(buildCoordinatorPolicy(), buildCapabilities())
                    if (acts.isEmpty()) endActiveModeAndReturnIdle() else executeCoordinatorActions(acts)
                } else if (coordinator.onReturnHomeActionTapped(gen, eventId)) {
                    endActiveModeAndReturnIdle()
                } else {
                    // P0-4: Stale or unauthorized ACTION_RETURN_HOME merely surfaces current UI without wiping session B!
                    Log.i(TAG, "Ignored stale/unverified ACTION_RETURN_HOME (gen=$gen, eventId=$eventId)")
                    restoreDisplayMode()
                }
            }
            ACTION_RESUME_PENDING_LAUNCH -> {
                val launchGen = intent.getLongExtra(EXTRA_LAUNCH_GENERATION, -1L)
                val dest = HeadunitSessionStateHolder.removePendingLaunchDestination(launchGen)
                    ?: HeadunitSessionStateHolder.activeDestination
                if (dest != null) {
                    val policy = buildCoordinatorPolicy()
                    val mode = if (policy.defaultMode == NavigationCoordinator.DefaultNavMode.ASK_EACH_TIME) {
                        NavigationCoordinator.DefaultNavMode.GOOGLE_MAPS_NATIVE
                    } else {
                        policy.defaultMode
                    }
                    val acts = coordinator.onManualStartMode(
                        mode = mode,
                        destination = dest.toCoordinatorContext(),
                        policy = policy,
                        caps = buildCapabilities()
                    )
                    executeCoordinatorActions(acts)
                } else {
                    enterCompanionMode()
                }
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
        Log.i(
            TAG,
            "EMBEDDING_PROBE_REPORT: sdk=${report.androidSdkInt}, mapsInstalled=${report.googleMapsInstalled}, " +
                "mapsVersion=${report.googleMapsVersion}, a1Supported=${report.a1ActivityEmbeddingCrossAppSupported}, " +
                "a2VdCreated=${report.a2VirtualDisplayCreated}, a2OwnAllowed=${report.a2OwnActivityAllowedOnVirtualDisplay}, " +
                "a2ExternalAllowed=${report.a2ExternalThirdPartyAllowedOnVirtualDisplay}, a2Detail=${report.a2ExternalProbeDetail}"
        )
    }

    private fun showReplaceDestinationDialog(
        incoming: ResolvedDestination,
        resolveGeneration: Long,
        shareId: String?
    ) {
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
                    caps = buildCapabilities(),
                    expectedGeneration = resolveGeneration,
                    expectedShareId = shareId
                )
                executeCoordinatorActions(acts)
            }
            .setNegativeButton(R.string.btn_dest_keep_current) { _, _ ->
                coordinator.onReplaceConfirmationDecision(
                    accepted = false,
                    policy = buildCoordinatorPolicy(),
                    caps = buildCapabilities(),
                    expectedGeneration = resolveGeneration,
                    expectedShareId = shareId
                )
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
        val canUseAaExperimental = HeadunitSessionStateHolder.lastEnvEvaluation?.aaExperimentalAvailable == true

        val builder = AlertDialog.Builder(this)
            .setTitle(titleRes)
            .setMessage(getString(R.string.dest_dialog_body_fmt, dest.label ?: "Google Maps", coordText))
            // Maps-First primary option!
            .setPositiveButton(R.string.btn_dest_split_companion) { _, _ ->
                HeadunitSessionStateHolder.activeDestination = dest
                val acts = coordinator.onManualStartMode(
                    NavigationCoordinator.DefaultNavMode.GOOGLE_MAPS_NATIVE,
                    dest.toCoordinatorContext(),
                    buildCoordinatorPolicy().copy(nativeMapsPresentation = NavigationCoordinator.NativeMapsPresentation.SPLIT_SCREEN_ADJACENT),
                    buildCapabilities()
                )
                executeCoordinatorActions(acts)
            }
            .setNeutralButton(R.string.btn_dest_native_maps) { _, _ ->
                HeadunitSessionStateHolder.activeDestination = dest
                val acts = coordinator.onManualStartMode(
                    NavigationCoordinator.DefaultNavMode.GOOGLE_MAPS_NATIVE,
                    dest.toCoordinatorContext(),
                    buildCoordinatorPolicy().copy(nativeMapsPresentation = NavigationCoordinator.NativeMapsPresentation.FULLSCREEN_WITH_OVERLAY),
                    buildCapabilities()
                )
                executeCoordinatorActions(acts)
            }

        if (canUseAaExperimental && !isReplacement) {
            builder.setNegativeButton(R.string.btn_dest_aa_self_mode) { _, _ ->
                HeadunitSessionStateHolder.activeDestination = dest
                val acts = coordinator.onManualStartMode(
                    NavigationCoordinator.DefaultNavMode.AA_SELF_MODE,
                    dest.toCoordinatorContext(),
                    buildCoordinatorPolicy(),
                    buildCapabilities()
                )
                executeCoordinatorActions(acts)
            }
        } else {
            builder.setNegativeButton(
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

/** Project the same fused state into the panel and the floating window. */
internal data class GuidanceDisplay(
    val first: UpcomingManeuver?,
    val maneuver: ManeuverType?,
    val distanceMeters: Int?,
    val road: String?,
    val eta: String?,
    val remainingSeconds: Int?,
    val remainingMeters: Int?,
    val message: Int?,
    val messageCode: String,
    val waiting: Boolean
)

internal fun FusedGuidanceState?.toGuidanceDisplay(
    etaFormatter: SimpleDateFormat,
    confirmedArrival: Boolean
): GuidanceDisplay {
    val eta = this?.etaText?.value?.takeIf { it.isNotBlank() }
        ?: this?.etaEpochMs?.value?.let { etaFormatter.format(Date(it)) }
    val seconds = this?.remainingDurationSeconds?.value
    val meters = this?.remainingDistanceMeters?.value
    val hasSummary = eta != null || seconds != null || meters != null
    val rerouting = this?.isRerouting == true
    val textOnly = this?.firstStepIsTextOnly == true
    val firstUnavailable = this?.firstTurnUnavailable == true
    val first = this?.firstManeuver?.takeIf {
        !rerouting && !confirmedArrival && !firstUnavailable &&
            (it.maneuver != ManeuverType.UNKNOWN || textOnly && it.isDisplayable())
    }
    val unavailable = !confirmedArrival && first == null && (hasSummary || firstUnavailable)
    val waiting = !confirmedArrival && !rerouting && !unavailable && first == null
    val message = when {
        rerouting -> R.string.state_rerouting_short
        unavailable -> R.string.guidance_turn_unavailable
        else -> null
    }
    val messageCode = when {
        rerouting -> "REROUTING"
        unavailable -> "TURN_UNAVAILABLE"
        !this?.conflictNote.isNullOrBlank() -> "CONFLICT"
        waiting -> "WAITING"
        else -> "NONE"
    }
    return GuidanceDisplay(
        first = first,
        maneuver = if (confirmedArrival && !rerouting) ManeuverType.ARRIVE
            else first?.maneuver?.takeUnless { textOnly || it == ManeuverType.UNKNOWN },
        distanceMeters = first?.distanceMeters?.takeIf {
            first.distanceBasis == ManeuverDistanceBasis.FROM_CURRENT_POSITION ||
                !textOnly && first.distanceBasis == ManeuverDistanceBasis.UNKNOWN
        },
        road = if (confirmedArrival && !rerouting) this?.destinationName?.value?.takeIf { it.isNotBlank() }
            else first?.displayRoad(preferInstruction = textOnly),
        eta = eta.takeUnless { confirmedArrival },
        remainingSeconds = seconds.takeUnless { confirmedArrival },
        remainingMeters = meters.takeUnless { confirmedArrival },
        message = message,
        messageCode = messageCode,
        waiting = waiting
    )
}

internal fun UpcomingManeuver.displayRoad(preferInstruction: Boolean = false): String? {
    val road = roadName?.takeIf { it.isNotBlank() }
    val instruction = instructionText?.takeIf { it.isNotBlank() }
    return if (preferInstruction) instruction ?: road else road ?: instruction
}

internal fun UpcomingManeuver.isDisplayable(): Boolean = maneuver != ManeuverType.UNKNOWN || displayRoad() != null

private fun UpcomingManeuver.hasSegmentDistance(): Boolean =
    distanceMeters != null && distanceBasis == ManeuverDistanceBasis.FROM_PREVIOUS_TURN

/** Fits a complete distance or wraps a road name before using the configured ellipsis. */
class HeadunitFittingTextView(context: Context, attrs: AttributeSet?) : AppCompatTextView(context, attrs) {
    private var preferredSizePx = textSize
    private val measurePaint = TextPaint()

    fun setPreferredSizeSp(size: Float) =
        setPreferredSizePx(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, size, resources.displayMetrics))

    fun setPreferredSizePx(size: Float) {
        if (preferredSizePx == size) return
        preferredSizePx = size
        requestLayout()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val available = MeasureSpec.getSize(widthMeasureSpec) - compoundPaddingLeft - compoundPaddingRight
        val size = when {
            MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.UNSPECIFIED || available <= 0 ||
                text.isNullOrEmpty() -> preferredSizePx
            maxLines == 1 -> {
                val fullWidth = paint.measureText(text.toString()) * preferredSizePx / textSize
                if (fullWidth > available) preferredSizePx * available / (fullWidth + 1f) else preferredSizePx
            }
            maxLines == 2 -> fitTwoLines(available)
            else -> preferredSizePx
        }
        if (textSize != size) setTextSize(TypedValue.COMPLEX_UNIT_PX, size)
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }

    private fun fitTwoLines(width: Int): Float {
        val value = text
        measurePaint.set(paint)
        fun fits(size: Float): Boolean {
            measurePaint.textSize = size
            val layout = StaticLayout.Builder.obtain(value, 0, value.length, measurePaint, width)
                .setBreakStrategy(breakStrategy)
                .setHyphenationFrequency(hyphenationFrequency)
                .build()
            return layout.lineCount <= 2
        }

        if (fits(preferredSizePx)) return preferredSizePx
        var low = minOf(preferredSizePx, 22f * resources.displayMetrics.density)
        var high = preferredSizePx
        while (high - low > 1f) {
            val middle = (high + low) / 2f
            if (fits(middle)) low = middle else high = middle
        }
        return low
    }
}

/** Layout and height budget measured inside the inset-adjusted native workspace. */
class HeadunitGuidanceScroll(context: Context, attrs: AttributeSet?) : ScrollView(context, attrs) {
    var useWideMaster = false
    var panelScale = 1f

    private lateinit var body: LinearLayout
    private lateinit var primary: LinearLayout
    private lateinit var support: LinearLayout
    private lateinit var divider: View
    private lateinit var spacer: View
    private lateinit var direction: View
    private lateinit var arrow: View
    private lateinit var tripMetrics: LinearLayout
    private lateinit var tripRemaining: View
    private lateinit var tripEta: View
    private lateinit var legend: View

    private val optionalIds = intArrayOf(
        R.id.tvTelemetrySourceBadge, R.id.cardCurrentRoad, R.id.cardThirdTurn, R.id.cardFollowingTurn
    )
    private var requested = BooleanArray(optionalIds.size)
    private var secondSegment = false
    private var thirdSegment = false

    override fun onFinishInflate() {
        super.onFinishInflate()
        body = findViewById(R.id.guidanceBody)
        primary = findViewById(R.id.guidancePrimary)
        support = findViewById(R.id.guidanceSupport)
        divider = findViewById(R.id.guidanceDivider)
        spacer = findViewById(R.id.guidanceSpacer)
        direction = findViewById(R.id.guidanceDirectionColumn)
        arrow = findViewById(R.id.ivNextTurnArrow)
        tripMetrics = findViewById(R.id.tripMetrics)
        tripRemaining = findViewById(R.id.tripRemaining)
        tripEta = findViewById(R.id.tripEta)
        legend = findViewById(R.id.tvSegmentDistanceLegend)
    }

    fun showOptionalDetails(
        source: Boolean,
        currentRoad: Boolean,
        second: Boolean,
        third: Boolean,
        secondSegment: Boolean,
        thirdSegment: Boolean
    ) {
        val updated = booleanArrayOf(source, currentRoad, third, second)
        if (updated.contentEquals(requested) &&
            secondSegment == this.secondSegment && thirdSegment == this.thirdSegment
        ) return
        requested = updated
        this.secondSegment = secondSegment
        this.thirdSegment = thirdSegment
        applyOptionalVisibility()
        requestLayout()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val density = resources.displayMetrics.density
        val viewportWidth = MeasureSpec.getSize(widthMeasureSpec)
        val viewportHeight = MeasureSpec.getSize(heightMeasureSpec)
        val wide = useWideMaster && viewportWidth >= viewportHeight && viewportWidth >= 600 * density
        val primaryWidth = (viewportWidth / density * if (wide) 0.6f else 1f).toInt()
        val supportWidth = (viewportWidth / density * if (wide) 0.4f else 1f).toInt()
        val height = (viewportHeight / density).toInt()
        val effectiveScale = panelScale * resources.configuration.fontScale
        val compact = height < 520
        val veryCompact = height < 460
        val primaryPadding = ((primaryWidth - 280) / 14 + 12).coerceIn(8, 34)
        val arrowSize = (primaryWidth * (if (wide) 0.30f else 0.25f)).toInt()
            .coerceIn(if (compact) 48 else 56, if (compact) 112 else 260)
            .coerceAtMost((height * (if (compact) 0.26f else 0.22f)).toInt().coerceAtLeast(48))

        body.orientation = if (wide) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
        body.resize(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, 1f)
        spacer.isVisible = !wide
        val match = LayoutParams.MATCH_PARENT
        val wrap = LayoutParams.WRAP_CONTENT
        primary.resize(if (wide) 0 else match, if (wide) match else wrap, if (wide) 3f else 0f)
        support.resize(if (wide) 0 else match, if (wide) match else wrap, if (wide) 2f else 0f)
        divider.isVisible = wide
        divider.resize(dp(1), match)
        primary.setPadding(dp(primaryPadding), dp(if (compact) 4 else 6), dp(primaryPadding), dp(if (compact) 4 else 6))
        support.setPadding(dp(if (wide) 14 else 12), dp(if (compact) 2 else 4), dp(if (wide) 14 else 12), dp(if (compact) 2 else 4))
        direction.resize(dp(arrowSize + 8), wrap)
        arrow.resize(match, dp(arrowSize))
        val tripTextWidth = (supportWidth - if (wide) 44 else 40) / effectiveScale
        val tripSingleRowMinimum = if (wide) 260 else 300
        val twoTripRows = tripTextWidth < tripSingleRowMinimum && tripRemaining.isVisible && tripEta.isVisible
        tripMetrics.orientation = if (twoTripRows) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
        tripRemaining.resize(if (twoTripRows) match else 0, wrap, if (twoTripRows) 0f else 2f)
        tripEta.resize(if (twoTripRows) match else 0, wrap, if (twoTripRows) 0f else 1f)

        val distanceCap = (height * if (compact) 0.12f else 0.15f).coerceAtLeast(28f)
        val roadCap = (height * if (compact) 0.07f else 0.09f).coerceAtLeast(18f)
        val distanceBase = ((primaryWidth - 320) * 0.14f + 46).coerceIn(30f, 136f)
        val roadBase = ((primaryWidth - 320) * 0.051f + 22).coerceIn(16f, 52f)
        resizeText(R.id.tvNextTurnDistance, distanceBase, distanceCap)
        resizeText(R.id.tvNextTurnRoad, roadBase, roadCap)
        resizeText(R.id.tvNextTurnDirection, if (compact) 14f else 16f, if (veryCompact) 22f else if (compact) 24f else 38f)
        resizeText(R.id.tvPrimaryMessage, if (compact) 16f else 20f, if (veryCompact) 24f else if (compact) 26f else 44f)
        resizeText(R.id.tvWaitingTitle, if (compact) 20f else 24f, if (veryCompact) 30f else if (compact) 32f else 54f)
        resizeText(R.id.tvEta, if (supportWidth > 450) 28f else if (compact) 20f else 22f, if (compact) 28f else 56f)
        resizeText(R.id.tvRemainingTime, if (compact) 16f else 18f, if (compact) 22f else 36f)
        resizeText(R.id.tvRemainingDistance, if (compact) 16f else 18f, if (compact) 22f else 36f)

        val showOptions = findViewById<View>(R.id.companionHostContainer).isVisible
        primary.gravity = if (wide && !showOptions) Gravity.CENTER_VERTICAL else Gravity.TOP
        applyOptionalVisibility()
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)

        if (measuredHeight > 0) {
            // Each pass frees a lower-priority row while preserving the first step and trip values.
            for (id in optionalIds) {
                if (getChildAt(0).measuredHeight <= measuredHeight) break
                val optional = findViewById<View>(id)
                if (optional.isVisible) {
                    optional.isVisible = false
                    updateLegend()
                    super.onMeasure(widthMeasureSpec, heightMeasureSpec)
                }
            }
            // Final compact squeeze pass for ultra-tight viewports (e.g. 320x480 @ 200% font scale)
            // so the primary arrow, ETA, and >=48dp end-navigation button never clip vertically.
            if (getChildAt(0).measuredHeight > measuredHeight) {
                primary.gravity = Gravity.TOP
                val tightArrow = dp(44)
                arrow.resize(match, tightArrow)
                direction.resize(dp(52), wrap)
                primary.setPadding(dp(8), dp(2), dp(8), dp(2))
                support.setPadding(dp(8), dp(2), dp(8), dp(2))
                resizeText(R.id.tvNextTurnDistance, 26f, 28f)
                resizeText(R.id.tvNextTurnRoad, 15f, 17f)
                resizeText(R.id.tvNextTurnDirection, 12f, 14f)
                resizeText(R.id.tvEta, 18f, 22f)
                super.onMeasure(widthMeasureSpec, heightMeasureSpec)
            }
        }
    }

    private fun applyOptionalVisibility() {
        val effectiveScale = panelScale * resources.configuration.fontScale
        val largeText = effectiveScale >= 1.45f
        for ((index, id) in optionalIds.withIndex()) {
            val hasRoomAtScale = when (id) {
                R.id.tvTelemetrySourceBadge, R.id.cardCurrentRoad -> !largeText
                R.id.cardThirdTurn -> effectiveScale < 1.9f
                else -> true
            }
            findViewById<View>(id).isVisible = requested[index] && hasRoomAtScale
        }
        updateLegend()
    }

    private fun updateLegend() {
        legend.isVisible = secondSegment && findViewById<View>(R.id.cardFollowingTurn).isVisible ||
            thirdSegment && findViewById<View>(R.id.cardThirdTurn).isVisible
    }

    private fun resizeText(id: Int, baseSp: Float, capDp: Float) {
        val text = findViewById<TextView>(id)
        val metrics = resources.displayMetrics
        val px = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, baseSp * panelScale, metrics)
            .coerceAtMost(capDp * metrics.density)
        if (text is HeadunitFittingTextView) text.setPreferredSizePx(px)
        else if (text.textSize != px) text.setTextSize(TypedValue.COMPLEX_UNIT_PX, px)
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density + 0.5f).toInt()

    private fun View.resize(width: Int, height: Int, weight: Float = 0f) {
        val params = layoutParams as LinearLayout.LayoutParams
        if (params.width == width && params.height == height && params.weight == weight) return
        params.width = width
        params.height = height
        params.weight = weight
        layoutParams = params
    }
}
