/*
 * SPDX-License-Identifier: AGPL-3.0-only
 * Copyright (C) 2026 YuaNav Contributors
 */
package com.yuanav.headunit

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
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
import android.view.View
import android.widget.EditText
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
import com.yuanav.backend.GoogleNavigationSdkPrototypeProvider
import com.yuanav.backend.GoogleRoutesApiAdapter
import com.yuanav.backend.SimulatedTaipeiBackendProvider
import com.yuanav.backend.SimulationDrivePlayer
import com.yuanav.linkresolver.GoogleMapsLinkResolver
import com.yuanav.linkresolver.LinkResolutionResult
import com.yuanav.linkresolver.ResolvedDestination
import com.yuanav.navigation.DataMode
import com.yuanav.navigation.DayNightMode
import com.yuanav.navigation.GeoPoint
import com.yuanav.navigation.GpsStatus
import com.yuanav.navigation.InfoDensity
import com.yuanav.navigation.LocationFix
import com.yuanav.navigation.ManeuverType
import com.yuanav.navigation.NavigationPreferences
import com.yuanav.navigation.NavigationSessionEngine
import com.yuanav.navigation.NavigationSnapshot
import com.yuanav.navigation.NetworkStatus
import com.yuanav.navigation.RoutingState
import com.yuanav.navigation.SecondTurnDistanceBasis
import com.yuanav.navigation.TextScaleLevel
import com.yuanav.renderer.YuaNavMapView
import com.yuanav.transport.ble.AndroidKeystorePeerStore
import com.yuanav.transport.ble.BleCapabilityInspector
import com.yuanav.transport.ble.LocalDeviceIdentityStore
import com.yuanav.transport.lan.LanFallbackInfo
import com.yuanav.updater.AppVariantTarget
import com.yuanav.updater.AvailableUpdate
import com.yuanav.updater.GitHubPrivateUpdater
import com.yuanav.updater.KeystorePatStore
import com.yuanav.updater.UpdateChannel
import com.yuanav.updater.UpdateCheckResult
import com.yuanav.updater.UpdateDownloadResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.net.Inet4Address
import java.net.NetworkInterface
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class HeadunitMainActivity : AppCompatActivity(), TextToSpeech.OnInitListener {

    private lateinit var guidelineSplit: Guideline
    private lateinit var mapView: YuaNavMapView
    private lateinit var guidanceScroll: View
    private lateinit var tvSimulationBanner: TextView
    private lateinit var tvStatusBanner: TextView
    private lateinit var tvGpsBadge: TextView
    private lateinit var tvNetBadge: TextView
    private lateinit var tvTransportBadge: TextView
    private lateinit var tvCurrentRoadValue: TextView
    private lateinit var ivNextTurnArrow: ManeuverArrowView
    private lateinit var tvNextTurnDistance: TextView
    private lateinit var tvNextTurnRoad: TextView
    private lateinit var cardFollowingTurn: View
    private lateinit var ivFollowingTurnArrow: ManeuverArrowView
    private lateinit var tvFollowingDistanceBasis: TextView
    private lateinit var tvFollowingTurnRoad: TextView
    private lateinit var tvRemainingTime: TextView
    private lateinit var tvRemainingDistance: TextView
    private lateinit var tvEta: TextView
    private lateinit var btnSimToggle: MaterialButton
    private lateinit var btnSplitRatio: MaterialButton
    private lateinit var btnVoiceToggle: MaterialButton

    private val linkResolver = GoogleMapsLinkResolver()
    private val simProvider = SimulatedTaipeiBackendProvider()
    private val googleHandoffProvider = GoogleMapsIntentHandoffProvider()
    private val googleNavSdkPrototype = GoogleNavigationSdkPrototypeProvider()
    private val googleRoutesSkeleton = GoogleRoutesApiAdapter()
    private val sessionEngine = NavigationSessionEngine()
    private val updater = GitHubPrivateUpdater()

    private lateinit var identityStore: LocalDeviceIdentityStore
    private lateinit var peerStore: AndroidKeystorePeerStore
    private lateinit var patStore: KeystorePatStore

    private var prefs = NavigationPreferences()
    private var simPlayer: SimulationDrivePlayer? = null
    private var simLoopJob: Job? = null
    private var healthTickJob: Job? = null
    private var isSimRunning = false
    private var userExplicitlySelectedSimulation = false
    private var userPausedSimulation = false
    private var lastAppliedTextScale: Float = -1f
    private var latestCompanionGuidance: GoogleMapsNotificationParser.ParsedNotificationGuidance? = null
    private var lastRenderedSnapshot: NavigationSnapshot? = null
    private var lanFallbackActive = false
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var locationManager: LocationManager? = null

    private val etaFormatter = SimpleDateFormat("HH:mm", Locale.getDefault())
    private val splitPresets = listOf(65, 75, 55)
    private var splitPresetIdx = 0

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        startHeadunitTransportService()
        attachRealGpsIfPermitted()
    }

    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            runOnUiThread {
                val snap = sessionEngine.setNetworkStatus(NetworkStatus.ONLINE)
                if (latestCompanionGuidance == null) renderSnapshot(snap)
            }
        }

        override fun onLost(network: Network) {
            runOnUiThread {
                val snap = sessionEngine.setNetworkStatus(NetworkStatus.OFFLINE)
                if (latestCompanionGuidance == null) renderSnapshot(snap)
            }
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
            val snap = sessionEngine.onLocationUpdate(fix)
            if (latestCompanionGuidance == null) renderSnapshot(snap)
        }

        override fun onProviderDisabled(provider: String) {
            if (!isSimRunning && latestCompanionGuidance == null) renderSnapshot(sessionEngine.tickHealthCheck())
        }

        override fun onProviderEnabled(provider: String) {
            if (!isSimRunning && latestCompanionGuidance == null) renderSnapshot(sessionEngine.tickHealthCheck())
        }

        @Deprecated("Deprecated in API 29")
        override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_headunit_main)

        identityStore = LocalDeviceIdentityStore(this, "YN-HU")
        identityStore.getOrCreateIdentityId()
        peerStore = AndroidKeystorePeerStore(this)
        patStore = KeystorePatStore(this)
        tts = TextToSpeech(this, this)

        bindViews()
        setupControls()
        setupEngineCallbacks()
        registerNetworkMonitor()
        requestEssentialPermissions()

        // P0-D Honesty Rule: Start in clean IDLE state — NEVER auto-enter Simulation unless user explicitly chooses!
        renderSnapshot(buildIdleSnapshot())
        handleIncomingIntent(intent)
    }

    override fun onStart() {
        super.onStart()
        if (userExplicitlySelectedSimulation && !userPausedSimulation && simPlayer != null && !isSimRunning) {
            resumeSimulation()
        }
        startHealthAndStalenessWatcher()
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
        handleIncomingIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        HeadunitLinkReceiverService.isForegroundUiVisible = true
        HeadunitLinkReceiverService.onLinkEventListener = { rawText, rawUrl, _ ->
            runOnUiThread { resolveAndPromptIncomingLink(rawText, rawUrl) }
        }
        HeadunitLinkReceiverService.onPairingRequestListener = { peerId, peerName, sas, decide ->
            runOnUiThread { showPairingConfirmDialog(peerId, peerName, sas, decide) }
        }
        HeadunitLinkReceiverService.onTransportStatusListener = { status ->
            runOnUiThread { updateTransportBadge(status) }
        }
        GoogleMapsNotificationCompanionService.onCompanionGuidance = { parsed ->
            runOnUiThread {
                latestCompanionGuidance = parsed
                if (!userExplicitlySelectedSimulation) {
                    if (parsed != null) {
                        renderSnapshot(GoogleMapsNotificationParser.toSnapshot(parsed))
                    } else {
                        renderSnapshot(GoogleMapsNotificationParser.expiredSnapshot("原版 Google Maps 導航通知已結束"))
                    }
                }
            }
        }
        updateTransportBadge(HeadunitLinkReceiverService.currentTransportStatus)
    }

    override fun onPause() {
        HeadunitLinkReceiverService.isForegroundUiVisible = false
        super.onPause()
    }

    override fun onDestroy() {
        simLoopJob?.cancel()
        healthTickJob?.cancel()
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
            val preferred = if (Locale.getDefault().language == "en") Locale.US else Locale.TAIWAN
            val res = tts?.setLanguage(preferred) ?: TextToSpeech.LANG_NOT_SUPPORTED
            ttsReady = res != TextToSpeech.LANG_MISSING_DATA && res != TextToSpeech.LANG_NOT_SUPPORTED
        }
    }

    private fun buildIdleSnapshot(): NavigationSnapshot {
        val pairedCount = peerStore.loadAllPeers().size
        val base = sessionEngine.buildSnapshot()
        return base.copy(
            providerDisplayName = "待命中（Wire v2 永久配對就緒）",
            isSimulated = false,
            attributionText = "YuaNav 車機待命（已永久配對 $pairedCount 部手機；內建真實 Google 導航受授權阻塞）",
            statusBanner = "待命中：從手機 Google Maps 分享地點即可自動靜默傳送；或點擊下方「啟動模擬」預覽拓撲過濾 PoC"
        )
    }

    private fun startHealthAndStalenessWatcher() {
        healthTickJob?.cancel()
        healthTickJob = lifecycleScope.launch {
            while (isActive) {
                delay(5_000L)
                val comp = latestCompanionGuidance
                if (comp != null && !userExplicitlySelectedSimulation) {
                    if (GoogleMapsNotificationParser.isStale(comp)) {
                        renderSnapshot(
                            GoogleMapsNotificationParser.expiredSnapshot(
                                "Google Maps 輔助模式：通知已超過 45 秒未更新，已清除過期指令（不推測）"
                            )
                        )
                    }
                } else if (!userExplicitlySelectedSimulation && lastRenderedSnapshot?.routingState == RoutingState.ACTIVE) {
                    renderSnapshot(sessionEngine.tickHealthCheck())
                }
            }
        }
    }

    private fun bindViews() {
        guidelineSplit = findViewById(R.id.guidelineSplit)
        mapView = findViewById(R.id.mapView)
        guidanceScroll = findViewById(R.id.guidanceScroll)
        tvSimulationBanner = findViewById(R.id.tvSimulationBanner)
        tvStatusBanner = findViewById(R.id.tvStatusBanner)
        tvGpsBadge = findViewById(R.id.tvGpsBadge)
        tvNetBadge = findViewById(R.id.tvNetBadge)
        tvTransportBadge = findViewById(R.id.tvTransportBadge)
        tvCurrentRoadValue = findViewById(R.id.tvCurrentRoadValue)
        ivNextTurnArrow = findViewById(R.id.ivNextTurnArrow)
        tvNextTurnDistance = findViewById(R.id.tvNextTurnDistance)
        tvNextTurnRoad = findViewById(R.id.tvNextTurnRoad)
        cardFollowingTurn = findViewById(R.id.cardFollowingTurn)
        ivFollowingTurnArrow = findViewById(R.id.ivFollowingTurnArrow)
        tvFollowingDistanceBasis = findViewById(R.id.tvFollowingDistanceBasis)
        tvFollowingTurnRoad = findViewById(R.id.tvFollowingTurnRoad)
        tvRemainingTime = findViewById(R.id.tvRemainingTime)
        tvRemainingDistance = findViewById(R.id.tvRemainingDistance)
        tvEta = findViewById(R.id.tvEta)
        btnSimToggle = findViewById(R.id.btnSimToggle)
        btnSplitRatio = findViewById(R.id.btnSplitRatio)
        btnVoiceToggle = findViewById(R.id.btnVoiceToggle)
    }

    private fun setupControls() {
        findViewById<MaterialButton>(R.id.btnZoomIn).setOnClickListener {
            prefs = prefs.copy(zoomLevel = (prefs.zoomLevel + 0.5f).coerceAtMost(19.0f), speedAdaptiveZoom = false)
            rerenderLastSnapshot()
        }
        findViewById<MaterialButton>(R.id.btnZoomOut).setOnClickListener {
            prefs = prefs.copy(zoomLevel = (prefs.zoomLevel - 0.5f).coerceAtLeast(13.0f), speedAdaptiveZoom = false)
            rerenderLastSnapshot()
        }
        findViewById<MaterialButton>(R.id.btnRecenter).setOnClickListener {
            mapView.recenter()
        }
        btnSimToggle.setOnClickListener {
            if (!userExplicitlySelectedSimulation) {
                userExplicitlySelectedSimulation = true
                userPausedSimulation = false
                startSimulatedPoC(destinationLabel = null)
            } else if (isSimRunning) {
                userPausedSimulation = true
                pauseSimulation()
            } else {
                userPausedSimulation = false
                resumeSimulation()
            }
        }
        btnSplitRatio.setOnClickListener {
            splitPresetIdx = (splitPresetIdx + 1) % splitPresets.size
            val pct = splitPresets[splitPresetIdx]
            prefs = prefs.copy(mapSplitPercent = pct)
            applySplitPercent(pct)
        }
        findViewById<MaterialButton>(R.id.btnDayNight).setOnClickListener {
            val next = when (prefs.dayNightMode) {
                DayNightMode.NIGHT -> DayNightMode.DAY
                DayNightMode.DAY -> DayNightMode.AUTO
                DayNightMode.AUTO -> DayNightMode.NIGHT
            }
            prefs = prefs.copy(dayNightMode = next)
            applyPanelTheme(next)
            rerenderLastSnapshot()
        }
        btnVoiceToggle.setOnClickListener {
            prefs = prefs.copy(voiceGuidanceEnabled = !prefs.voiceGuidanceEnabled)
            btnVoiceToggle.setText(if (prefs.voiceGuidanceEnabled) R.string.btn_voice_on else R.string.btn_voice_off)
        }
        findViewById<MaterialButton>(R.id.btnTestLink).setOnClickListener {
            showTestLinkDialog()
        }
        findViewById<MaterialButton>(R.id.btnSettings).setOnClickListener {
            showSettingsDialog()
        }
    }

    private fun setupEngineCallbacks() {
        sessionEngine.onTtsAnnouncement = { event ->
            if (prefs.voiceGuidanceEnabled && ttsReady) {
                val text = if (Locale.getDefault().language == "en") event.messageEn else event.messageZhTw
                tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, event.eventKey)
            }
        }
        sessionEngine.onOffRouteDetected = { _ ->
            if (isSimRunning) {
                lifecycleScope.launch {
                    delay(2_500L)
                    simPlayer?.triggerSimulatedOffRoute(false)
                }
            }
        }
    }

    fun startSimulatedPoC(destinationLabel: String?) {
        userExplicitlySelectedSimulation = true
        userPausedSimulation = false
        lifecycleScope.launch {
            val dest = ResolvedDestination(
                label = destinationLabel ?: "台北 101",
                pinCoordinate = null,
                viewportHint = null,
                placeId = null,
                query = destinationLabel,
                origin = null
            )
            val outcome = simProvider.requestRoute(null, dest)
            if (outcome is BackendRouteOutcome.Ready) {
                val snap = sessionEngine.startSession(
                    route = outcome.route,
                    dataMode = DataMode.SIMULATION,
                    providerDisplayName = simProvider.capabilities.displayNameZhTw,
                    attributionText = outcome.attributionText,
                    isSimulated = true
                )
                simPlayer = SimulationDrivePlayer(outcome.route, speedMps = 14.5)
                renderSnapshot(snap)
                resumeSimulation()
            }
        }
    }

    private fun resumeSimulation() {
        val player = simPlayer ?: return
        isSimRunning = true
        btnSimToggle.setText(R.string.btn_sim_pause)
        simLoopJob?.cancel()
        simLoopJob = lifecycleScope.launch(Dispatchers.Default) {
            delay(350L)
            val stepMs = 55L
            while (isActive && isSimRunning) {
                val t0 = System.nanoTime()
                val fix = player.advance(stepMs / 1000.0)
                val snap = sessionEngine.onLocationUpdate(fix)
                withContext(Dispatchers.Main) {
                    if (isSimRunning) renderSnapshot(snap)
                }
                val elapsedMs = (System.nanoTime() - t0) / 1_000_000L
                delay((stepMs - elapsedMs).coerceAtLeast(16L))
            }
        }
    }

    private fun pauseSimulation() {
        isSimRunning = false
        simLoopJob?.cancel()
        btnSimToggle.setText(R.string.btn_sim_start)
    }

    private fun rerenderLastSnapshot() {
        renderSnapshot(lastRenderedSnapshot ?: buildIdleSnapshot())
    }

    private fun renderSnapshot(snap: NavigationSnapshot) {
        lastRenderedSnapshot = snap
        mapView.updateState(snap, prefs)

        // Permanent Simulation disclosure ONLY when simulated; Companion mode gets distinct amber disclosure
        if (snap.isSimulated) {
            tvSimulationBanner.setText(R.string.simulation_banner)
            tvSimulationBanner.setBackgroundColor(Color.parseColor("#B91C1C"))
            tvSimulationBanner.visibility = View.VISIBLE
        } else if (snap.dataMode == DataMode.GOOGLE_MAPS_NOTIFICATION_COMPANION) {
            tvSimulationBanner.setText(R.string.companion_banner)
            tvSimulationBanner.setBackgroundColor(Color.parseColor("#B45309"))
            tvSimulationBanner.visibility = View.VISIBLE
        } else {
            tvSimulationBanner.visibility = View.GONE
        }

        val bannerText = snap.statusBanner
        if (!bannerText.isNullOrBlank()) {
            setTextIfChanged(tvStatusBanner, bannerText)
            if (tvStatusBanner.visibility != View.VISIBLE) tvStatusBanner.visibility = View.VISIBLE
        } else {
            if (tvStatusBanner.visibility != View.GONE) tvStatusBanner.visibility = View.GONE
        }

        when (snap.gpsStatus) {
            is GpsStatus.Locked -> {
                tvGpsBadge.setText(R.string.gps_locked)
                tvGpsBadge.setTextColor(Color.parseColor("#4ADE80"))
            }
            is GpsStatus.Weak -> {
                tvGpsBadge.setText(R.string.gps_weak)
                tvGpsBadge.setTextColor(Color.parseColor("#FACC15"))
            }
            is GpsStatus.Lost -> {
                tvGpsBadge.setText(R.string.gps_lost)
                tvGpsBadge.setTextColor(Color.parseColor("#F87171"))
            }
            is GpsStatus.Simulated -> {
                tvGpsBadge.setText(R.string.gps_simulated)
                tvGpsBadge.setTextColor(Color.parseColor("#38BDF8"))
            }
        }

        if (snap.networkStatus == NetworkStatus.ONLINE) {
            tvNetBadge.setText(R.string.net_online)
            tvNetBadge.setTextColor(Color.parseColor("#4ADE80"))
        } else {
            tvNetBadge.setText(R.string.net_offline)
            tvNetBadge.setTextColor(Color.parseColor("#F87171"))
        }

        val scale = prefs.textScale.multiplier
        if (scale != lastAppliedTextScale) {
            lastAppliedTextScale = scale
            tvCurrentRoadValue.textSize = 19f * scale
            tvNextTurnDistance.textSize = 27f * scale
            tvNextTurnRoad.textSize = 17f * scale
            tvFollowingTurnRoad.textSize = 15f * scale
            tvRemainingTime.textSize = 17f * scale
            tvRemainingDistance.textSize = 17f * scale
            tvEta.textSize = 17f * scale
        }

        val unknown = getString(R.string.value_unknown)
        setTextIfChanged(tvCurrentRoadValue, snap.currentRoadName ?: unknown)

        val next = snap.nextTurn
        if (next != null) {
            if (ivNextTurnArrow.maneuver != next.maneuver) ivNextTurnArrow.maneuver = next.maneuver
            setTextIfChanged(tvNextTurnDistance, next.distanceMeters?.let { formatDistance(it) } ?: unknown)
            setTextIfChanged(tvNextTurnRoad, next.roadName ?: unknown)
        } else {
            if (ivNextTurnArrow.maneuver != ManeuverType.UNKNOWN) ivNextTurnArrow.maneuver = ManeuverType.UNKNOWN
            setTextIfChanged(tvNextTurnDistance, unknown)
            setTextIfChanged(tvNextTurnRoad, unknown)
        }

        val follow = snap.followingTurn
        if (follow != null) {
            if (cardFollowingTurn.visibility != View.VISIBLE) cardFollowingTurn.visibility = View.VISIBLE
            if (ivFollowingTurnArrow.maneuver != follow.maneuver) ivFollowingTurnArrow.maneuver = follow.maneuver
            setTextIfChanged(tvFollowingTurnRoad, follow.roadName ?: unknown)
            val basisText = when (follow.distanceBasis) {
                SecondTurnDistanceBasis.FROM_NEXT_TURN ->
                    follow.distanceMeters?.let { getString(R.string.basis_from_next_turn, formatDistance(it)) } ?: unknown
                SecondTurnDistanceBasis.FROM_CURRENT_POSITION ->
                    follow.distanceMeters?.let { getString(R.string.basis_from_current, formatDistance(it)) } ?: unknown
                SecondTurnDistanceBasis.UNKNOWN -> unknown
            }
            setTextIfChanged(tvFollowingDistanceBasis, basisText)
        } else {
            if (cardFollowingTurn.visibility != View.GONE) cardFollowingTurn.visibility = View.GONE
        }

        setTextIfChanged(tvRemainingTime, snap.remainingDurationSeconds?.let { formatDuration(it) } ?: unknown)
        setTextIfChanged(tvRemainingDistance, snap.remainingDistanceMeters?.let { formatDistance(it) } ?: unknown)
        setTextIfChanged(tvEta, snap.etaEpochMs?.let { etaFormatter.format(Date(it)) } ?: unknown)
    }

    private fun setTextIfChanged(tv: TextView, value: String) {
        if (tv.text?.toString() != value) tv.text = value
    }

    private fun applySplitPercent(percent: Int) {
        val lp = guidelineSplit.layoutParams as ConstraintLayout.LayoutParams
        lp.guidePercent = percent / 100f
        guidelineSplit.layoutParams = lp
        btnSplitRatio.text = "$percent/${100 - percent}"
    }

    private fun applyPanelTheme(mode: DayNightMode) {
        val isDay = mode == DayNightMode.DAY || (mode == DayNightMode.AUTO &&
            java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY) in 6..17)
        guidanceScroll.setBackgroundColor(Color.parseColor(if (isDay) "#E2E8F0" else "#111B29"))
        tvCurrentRoadValue.setTextColor(Color.parseColor(if (isDay) "#0F172A" else "#F8FAFC"))
    }

    private fun handleIncomingIntent(intent: Intent?) {
        if (intent?.action == HeadunitLinkReceiverService.ACTION_INCOMING_SHARE_LINK) {
            val rawText = intent.getStringExtra(HeadunitLinkReceiverService.EXTRA_RAW_TEXT) ?: return
            val rawUrl = intent.getStringExtra(HeadunitLinkReceiverService.EXTRA_RAW_URL)
            resolveAndPromptIncomingLink(rawText, rawUrl)
        }
    }

    private fun resolveAndPromptIncomingLink(rawText: String, rawUrl: String?) {
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                linkResolver.resolve(rawText, rawUrl)
            }
            showResolutionConfirmationDialog(result)
        }
    }

    private fun showResolutionConfirmationDialog(result: LinkResolutionResult) {
        val isCurrentlyNavigating = lastRenderedSnapshot?.routingState == RoutingState.ACTIVE
        val replacePrefix = if (isCurrentlyNavigating) "【目前已有進行中的導航，確認是否替換目的地？】\n\n" else ""

        when (result) {
            is LinkResolutionResult.Resolved -> {
                val d = result.destination
                val pinStr = d.pinCoordinate?.let { String.format("%.6f, %.6f", it.lat, it.lng) } ?: "無精準座標（依地點名稱）"
                val msg = buildString {
                    append(replacePrefix)
                    appendLine("目的地：${d.label ?: d.query ?: "未知"}")
                    appendLine("精準座標：$pinStr")
                    appendLine("解析信心：${result.confidence}")
                    if (d.isRouteShare) appendLine("路線模式：${d.travelMode}（途經點 ${d.waypoints.size} 個）")
                    appendLine("重導次數：${result.redirectCount}")
                    appendLine()
                    append("說明：受 Google Navigation SDK 商業授權與帳單限制，免費即時導航請使用「原版 Google Maps 導航（官方備案）」；模擬預覽僅使用本機模擬資料。")
                }
                AlertDialog.Builder(this)
                    .setTitle(R.string.incoming_link_title)
                    .setMessage(msg)
                    .setPositiveButton(R.string.incoming_link_open_google_maps) { _, _ ->
                        val uri = GoogleMapsIntentHandoffProvider.buildNavigationUri(d)
                        val launched = GoogleMapsIntentHandoffProvider.launchInGoogleMaps(this, uri)
                        if (!launched) {
                            Toast.makeText(this, "無法啟動原版 Google Maps（請確認已安裝）", Toast.LENGTH_LONG).show()
                        }
                    }
                    .setNeutralButton(R.string.incoming_link_preview_sim) { _, _ ->
                        startSimulatedPoC(d.label ?: d.query)
                    }
                    .setNegativeButton(R.string.action_cancel, null)
                    .show()
            }
            is LinkResolutionResult.NeedsConfirmation -> {
                AlertDialog.Builder(this)
                    .setTitle("連結無法可靠解析（不猜測座標）")
                    .setMessage("$replacePrefix${result.reason}\n\n原始連結：\n${result.originalUrl}")
                    .setPositiveButton(R.string.incoming_link_open_google_maps) { _, _ ->
                        GoogleMapsIntentHandoffProvider.launchInGoogleMaps(this, result.fallbackOpenInGoogleMapsUrl)
                    }
                    .setNegativeButton(R.string.action_cancel, null)
                    .show()
            }
            is LinkResolutionResult.RejectedSecurity -> {
                AlertDialog.Builder(this)
                    .setTitle("已基於安全規則阻擋連結")
                    .setMessage("原因：${result.reason}\n\n網址：${result.blockedUrl}")
                    .setPositiveButton(android.R.string.ok, null)
                    .show()
            }
            is LinkResolutionResult.Failed -> {
                Toast.makeText(this, "連結解析失敗：${result.reason}", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun showPairingConfirmDialog(
        peerIdentityId: String,
        peerName: String,
        sasCode: String,
        decide: (Boolean) -> Unit
    ) {
        var decided = false
        val dialog = AlertDialog.Builder(this)
            .setTitle(R.string.pairing_confirm_title)
            .setMessage(
                "首次永久配對手機：$peerName\n識別碼：${peerIdentityId.take(16)}...\n\n" +
                    "請核對手機畫面顯示相同的 6 位數安全碼：\n\n        $sasCode\n\n" +
                    "授權後長期金鑰將以 Android Keystore 加密保存，後續分享免再確認六位數。"
            )
            .setPositiveButton(R.string.action_confirm) { _, _ ->
                if (!decided) {
                    decided = true
                    decide(true)
                }
            }
            .setNegativeButton(R.string.action_cancel) { _, _ ->
                if (!decided) {
                    decided = true
                    decide(false)
                }
            }
            .setOnCancelListener {
                if (!decided) {
                    decided = true
                    decide(false)
                }
            }
            .create()
        dialog.show()
    }

    private fun showTestLinkDialog() {
        val samples = arrayOf(
            "台北 101 精準座標 (!3d!4d vs @center)",
            "通用路線連結 (?api=1&destination=...)",
            "僅含視角中心 (@lat,lng,z — 應要求確認)",
            "惡意 SSRF 網址 (https://127.0.0.1/... — 應阻擋)"
        )
        val urls = arrayOf(
            "台北 101\nhttps://www.google.com/maps/place/%E5%8F%B0%E5%8C%97101/@25.0400,121.5500,14z/data=!8m2!3d25.033964!4d121.564472",
            "https://www.google.com/maps/dir/?api=1&origin=Taipei+Station&destination=25.033964,121.564472&travelmode=driving",
            "https://www.google.com/maps/@25.033964,121.564472,16z",
            "https://127.0.0.1/maps/place/forbidden"
        )
        AlertDialog.Builder(this)
            .setTitle("車機本機連結解析驗證")
            .setItems(samples) { _, which ->
                resolveAndPromptIncomingLink(urls[which], null)
            }
            .show()
    }

    private fun showSettingsDialog() {
        val bleReport = BleCapabilityInspector.inspect(this)
        val localIp = findLocalIpv4Address() ?: "無法取得區域 IP"
        val pairedPeers = peerStore.loadAllPeers()
        val stats = mapView.metricsTracker.snapshot()

        val items = arrayOf(
            "字體大小：${prefs.textScale.name}（點擊切換）",
            "地圖資訊密度：${prefs.infoDensity.name}（點擊切換）",
            "車速自適應縮放：${if (prefs.speedAdaptiveZoom) "開啟" else "關閉"}",
            "FPS 與過濾效能疊加顯示：${if (mapView.showDebugTelemetry) "開啟" else "關閉"}",
            if (userExplicitlySelectedSimulation) "結束模擬導航並返回待命" else "啟動模擬導航 PoC（本機模擬資料）",
            "開啟系統「通知存取權」（啟用 Google Maps 輔助模式）",
            if (lanFallbackActive) "停用 LAN 備援模式" else "啟用 LAN 備援模式（非 BLE；$localIp:${LanFallbackInfo.DEFAULT_PORT}）",
            "管理已永久配對手機（共 ${pairedPeers.size} 部）",
            "檢查 Private GitHub 版本更新 (v0.1.0-alpha.2)",
            "檢視 BLE v2 診斷與 Google 整合授權邊界"
        )

        AlertDialog.Builder(this)
            .setTitle(R.string.settings_title)
            .setItems(items) { _, which ->
                when (which) {
                    0 -> {
                        prefs = prefs.copy(
                            textScale = when (prefs.textScale) {
                                TextScaleLevel.NORMAL -> TextScaleLevel.LARGE
                                TextScaleLevel.LARGE -> TextScaleLevel.EXTRA_LARGE
                                TextScaleLevel.EXTRA_LARGE -> TextScaleLevel.NORMAL
                            }
                        )
                        rerenderLastSnapshot()
                    }
                    1 -> {
                        prefs = prefs.copy(
                            infoDensity = when (prefs.infoDensity) {
                                InfoDensity.MINIMAL -> InfoDensity.BALANCED
                                InfoDensity.BALANCED -> InfoDensity.DETAILED
                                InfoDensity.DETAILED -> InfoDensity.MINIMAL
                            }
                        )
                        rerenderLastSnapshot()
                    }
                    2 -> {
                        prefs = prefs.copy(speedAdaptiveZoom = !prefs.speedAdaptiveZoom)
                        rerenderLastSnapshot()
                    }
                    3 -> {
                        mapView.showDebugTelemetry = !mapView.showDebugTelemetry
                        mapView.invalidate()
                    }
                    4 -> {
                        if (userExplicitlySelectedSimulation) {
                            userExplicitlySelectedSimulation = false
                            pauseSimulation()
                            sessionEngine.clearSession()
                            renderSnapshot(buildIdleSnapshot())
                        } else {
                            startSimulatedPoC(null)
                        }
                    }
                    5 -> {
                        try {
                            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                        } catch (_: Exception) {
                            Toast.makeText(this, "請手動於系統設定開啟「通知存取權」", Toast.LENGTH_LONG).show()
                        }
                    }
                    6 -> toggleLanFallback()
                    7 -> showManagePairedPhonesDialog()
                    8 -> showUpdaterDialogSafe()
                    9 -> showDiagnosticsDialog(bleReport.diagnosticSummary, localIp, stats.fps, stats.avgDrawMs)
                }
            }
            .setNegativeButton(android.R.string.ok, null)
            .show()
    }

    private fun showManagePairedPhonesDialog() {
        val peers = peerStore.loadAllPeers()
        if (peers.isEmpty()) {
            Toast.makeText(this, "尚未配對任何手機", Toast.LENGTH_SHORT).show()
            return
        }
        val labels = peers.map { "${it.displayName} [${it.transportType}] (點擊解除配對)" }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("已永久配對手機清單")
            .setItems(labels) { _, idx ->
                val target = peers[idx]
                peerStore.revokePeer(target.peerIdentityId)
                Toast.makeText(this, "已解除「${target.displayName}」配對並刪除金鑰", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton(android.R.string.ok, null)
            .show()
    }

    private fun showUpdaterDialogSafe() {
        // Safety rule: never prompt updates/installations during active navigation!
        if (lastRenderedSnapshot?.routingState == RoutingState.ACTIVE) {
            Toast.makeText(this, "導航進行中，基於行車安全已延後版本更新操作", Toast.LENGTH_LONG).show()
            return
        }
        val channelLabel = if (patStore.channel == UpdateChannel.BETA) "Beta（含 alpha/beta/rc）" else "Stable（僅正式版）"
        val items = arrayOf(
            "立即檢查 Private GitHub 更新",
            "切換頻道（目前：$channelLabel）",
            "設定唯讀 GitHub PAT（Keystore 加密）",
            "清除已存 GitHub PAT",
            "手動開啟 Private Releases 頁面"
        )
        AlertDialog.Builder(this)
            .setTitle("YuaNav 車機更新 (目前 v0.1.0-alpha.2)")
            .setItems(items) { _, which ->
                when (which) {
                    0 -> runHeadunitUpdateCheck()
                    1 -> {
                        patStore.channel = if (patStore.channel == UpdateChannel.BETA) UpdateChannel.STABLE else UpdateChannel.BETA
                        Toast.makeText(this, "已切換更新頻道至 ${patStore.channel.name}", Toast.LENGTH_SHORT).show()
                    }
                    2 -> {
                        val input = EditText(this).apply { hint = "github_pat_...（僅需 Contents:Read）" }
                        AlertDialog.Builder(this)
                            .setTitle("設定唯讀 GitHub PAT")
                            .setView(input)
                            .setPositiveButton("加密保存") { _, _ ->
                                patStore.saveToken(input.text.toString())
                                Toast.makeText(this, "已以 Keystore 加密保存 PAT", Toast.LENGTH_SHORT).show()
                            }
                            .setNegativeButton(android.R.string.cancel, null)
                            .show()
                    }
                    3 -> {
                        patStore.clearToken()
                        Toast.makeText(this, "已清除本機 PAT", Toast.LENGTH_SHORT).show()
                    }
                    4 -> startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(GitHubPrivateUpdater.MANUAL_RELEASES_URL)))
                }
            }
            .setNegativeButton(android.R.string.ok, null)
            .show()
    }

    private fun runHeadunitUpdateCheck() {
        lifecycleScope.launch {
            when (
                val res = updater.checkForUpdates(
                    bearerToken = patStore.loadToken(),
                    currentVersionName = "0.1.0-alpha.2",
                    channel = patStore.channel,
                    target = AppVariantTarget.HEADUNIT
                )
            ) {
                is UpdateCheckResult.UpdateAvailable -> promptHeadunitInstall(res.update)
                is UpdateCheckResult.UpToDate -> Toast.makeText(this@HeadunitMainActivity, "已是最新版 (${res.currentVersion})", Toast.LENGTH_SHORT).show()
                is UpdateCheckResult.AuthRequired -> Toast.makeText(this@HeadunitMainActivity, res.reason, Toast.LENGTH_LONG).show()
                is UpdateCheckResult.RateLimited -> Toast.makeText(this@HeadunitMainActivity, res.reason, Toast.LENGTH_LONG).show()
                is UpdateCheckResult.Error -> Toast.makeText(this@HeadunitMainActivity, res.reason, Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun promptHeadunitInstall(update: AvailableUpdate) {
        val tagNote = if (update.isPreview) "【測試版預覽】\n" else ""
        AlertDialog.Builder(this)
            .setTitle("發現車機更新 ${update.tagName}")
            .setMessage("$tagNote${update.title}\n檔案：${update.apkAsset.name}\n下載後將驗證 SHA-256、套件名稱與簽章憑證相容性。")
            .setPositiveButton("下載並驗證") { _, _ ->
                val token = patStore.loadToken() ?: return@setPositiveButton
                lifecycleScope.launch {
                    when (
                        val dl = updater.downloadAndVerifyUpdate(
                            context = this@HeadunitMainActivity,
                            bearerToken = token,
                            update = update,
                            target = AppVariantTarget.HEADUNIT,
                            onProgress = { _, _ -> }
                        )
                    ) {
                        is UpdateDownloadResult.ReadyToInstall -> {
                            startActivity(
                                GitHubPrivateUpdater.buildOfficialInstallIntent(
                                    this@HeadunitMainActivity,
                                    "$packageName.fileprovider",
                                    File(dl.apkPath)
                                )
                            )
                        }
                        is UpdateDownloadResult.Cancelled -> Toast.makeText(this@HeadunitMainActivity, dl.reason, Toast.LENGTH_SHORT).show()
                        is UpdateDownloadResult.Failed -> {
                            AlertDialog.Builder(this@HeadunitMainActivity)
                                .setTitle("更新驗證未通過")
                                .setMessage(dl.reason)
                                .setPositiveButton(android.R.string.ok, null)
                                .show()
                        }
                    }
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun toggleLanFallback() {
        if (!lanFallbackActive) {
            if (LanFallbackInfo.requiresLocalNetworkRuntimePermission() &&
                ContextCompat.checkSelfPermission(this, LanFallbackInfo.ANDROID_17_LOCAL_NETWORK_PERMISSION) != PackageManager.PERMISSION_GRANTED
            ) {
                permissionLauncher.launch(arrayOf(LanFallbackInfo.ANDROID_17_LOCAL_NETWORK_PERMISSION))
            }
            val i = Intent(this, HeadunitLinkReceiverService::class.java).apply {
                action = HeadunitLinkReceiverService.ACTION_START_LAN_FALLBACK
            }
            try {
                startService(i)
            } catch (_: Exception) {
                ContextCompat.startForegroundService(this, i)
            }
            lanFallbackActive = true
            Toast.makeText(this, R.string.lan_fallback_warning, Toast.LENGTH_LONG).show()
        } else {
            val i = Intent(this, HeadunitLinkReceiverService::class.java).apply {
                action = HeadunitLinkReceiverService.ACTION_STOP_LAN_FALLBACK
            }
            startService(i)
            lanFallbackActive = false
        }
    }

    private fun showDiagnosticsDialog(bleSummary: String, localIp: String, fps: Float, avgMs: Float) {
        val peers = peerStore.loadAllPeers()
        val msg = buildString {
            appendLine("【車機應用層永久身分 (Wire v2)】")
            appendLine("ID: ${identityStore.getOrCreateIdentityId().take(20)}... | Hint: ${identityStore.getIdentityHintHex()}")
            appendLine()
            appendLine("【BLE 硬體與音訊隔離診斷】")
            appendLine(bleSummary)
            appendLine("音訊 Profile（HFP/A2DP/AVRCP）：未接管（零干擾）")
            appendLine()
            appendLine("【LAN 備援位址】")
            appendLine("$localIp:${LanFallbackInfo.DEFAULT_PORT} (${if (lanFallbackActive) "已啟用 — 非 BLE 原始需求" else "未啟用"})")
            appendLine()
            appendLine("【實測渲染效能】")
            appendLine(String.format("FPS: %.1f | 平均繪製: %.2f ms", fps, avgMs))
            appendLine()
            appendLine("【已永久配對手機 (${peers.size})】")
            if (peers.isEmpty()) appendLine("（尚未配對任何手機）")
            peers.forEach { p -> appendLine("- ${p.displayName} [${p.transportType}]") }
            appendLine()
            appendLine("【Google 整合能力與授權誠實邊界】")
            appendLine("1. ${googleNavSdkPrototype.capabilities.displayNameZhTw}\n   ${googleNavSdkPrototype.capabilities.licenseNotice}")
            appendLine("2. ${googleHandoffProvider.capabilities.displayNameZhTw}\n   ${googleHandoffProvider.capabilities.licenseNotice}")
            appendLine("3. ${googleRoutesSkeleton.capabilities.displayNameZhTw}\n   ${googleRoutesSkeleton.capabilities.licenseNotice}")
            appendLine("4. ${simProvider.capabilities.displayNameZhTw}\n   ${simProvider.capabilities.licenseNotice}")
        }
        AlertDialog.Builder(this)
            .setTitle("系統診斷與授權能力邊界")
            .setMessage(msg)
            .setPositiveButton(android.R.string.ok, null)
            .show()
    }

    private fun updateTransportBadge(status: String) {
        tvTransportBadge.text = when {
            lanFallbackActive -> "LAN 備援 (非BLE)"
            status.contains("靜默驗證") -> "BLE v2 已認證"
            status.contains("廣播中") -> "BLE v2 待命"
            else -> "BLE v2"
        }
    }

    private fun requestEssentialPermissions() {
        val needed = mutableListOf(Manifest.permission.ACCESS_FINE_LOCATION)
        needed.addAll(BleCapabilityInspector.requiredPermissionsForPeripheral())
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            needed.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        val missing = needed.distinct().filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isEmpty()) {
            startHeadunitTransportService()
            attachRealGpsIfPermitted()
        } else {
            permissionLauncher.launch(missing.toTypedArray())
        }
    }

    private fun startHeadunitTransportService() {
        val intent = Intent(this, HeadunitLinkReceiverService::class.java).apply {
            action = HeadunitLinkReceiverService.ACTION_START_BLE
        }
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
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            return
        }
        locationManager = getSystemService(Context.LOCATION_SERVICE) as? LocationManager
        try {
            if (locationManager?.isProviderEnabled(LocationManager.GPS_PROVIDER) == true) {
                locationManager?.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 2f, realGpsListener)
            }
        } catch (_: Exception) {
        }
    }

    private fun registerNetworkMonitor() {
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        val active = cm.activeNetwork
        val caps = active?.let { cm.getNetworkCapabilities(it) }
        val online = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
        sessionEngine.setNetworkStatus(if (online) NetworkStatus.ONLINE else NetworkStatus.OFFLINE)
        try {
            cm.registerDefaultNetworkCallback(networkCallback)
        } catch (_: Exception) {
        }
    }

    private fun formatDistance(meters: Int): String =
        if (meters >= 1000) String.format(Locale.getDefault(), "%.1f 公里", meters / 1000.0)
        else "$meters 公尺"

    private fun formatDuration(seconds: Int): String {
        val mins = (seconds / 60).coerceAtLeast(1)
        return if (mins >= 60) "${mins / 60} 小時 ${mins % 60} 分" else "$mins 分鐘"
    }

    private fun findLocalIpv4Address(): String? {
        return try {
            NetworkInterface.getNetworkInterfaces().toList()
                .flatMap { it.inetAddresses.toList() }
                .firstOrNull { !it.isLoopbackAddress && it is Inet4Address }
                ?.hostAddress
        } catch (_: Exception) {
            null
        }
    }
}
