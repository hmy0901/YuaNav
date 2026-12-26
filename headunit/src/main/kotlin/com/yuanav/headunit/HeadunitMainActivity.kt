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
import android.os.Build
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.view.View
import android.widget.LinearLayout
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
import com.yuanav.navigation.SecondTurnDistanceBasis
import com.yuanav.navigation.TextScaleLevel
import com.yuanav.renderer.YuaNavMapView
import com.yuanav.transport.ble.AndroidKeystorePeerStore
import com.yuanav.transport.ble.BleCapabilityInspector
import com.yuanav.transport.lan.LanFallbackInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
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
    private val googleRoutesSkeleton = GoogleRoutesApiAdapter()
    private val sessionEngine = NavigationSessionEngine()

    private lateinit var peerStore: AndroidKeystorePeerStore
    private var prefs = NavigationPreferences()
    private var simPlayer: SimulationDrivePlayer? = null
    private var simLoopJob: Job? = null
    private var isSimRunning = false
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
                renderSnapshot(snap)
            }
        }

        override fun onLost(network: Network) {
            runOnUiThread {
                val snap = sessionEngine.setNetworkStatus(NetworkStatus.OFFLINE)
                renderSnapshot(snap)
            }
        }
    }

    private val realGpsListener = object : LocationListener {
        override fun onLocationChanged(location: Location) {
            // Only feed live GPS into engine when not actively running isolated Simulation PoC
            if (isSimRunning) return
            val fix = LocationFix(
                position = GeoPoint(location.latitude, location.longitude),
                speedMps = if (location.hasSpeed()) location.speed.toDouble() else null,
                bearingDegrees = if (location.hasBearing()) location.bearing.toDouble() else null,
                accuracyMeters = if (location.hasAccuracy()) location.accuracy else 20f,
                timestampEpochMs = location.time,
                isSimulated = false
            )
            renderSnapshot(sessionEngine.onLocationUpdate(fix))
        }

        override fun onProviderDisabled(provider: String) {
            if (!isSimRunning) renderSnapshot(sessionEngine.tickHealthCheck())
        }

        override fun onProviderEnabled(provider: String) {
            if (!isSimRunning) renderSnapshot(sessionEngine.tickHealthCheck())
        }

        @Deprecated("Deprecated in API 29")
        override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_headunit_main)
        peerStore = AndroidKeystorePeerStore(this)
        tts = TextToSpeech(this, this)

        bindViews()
        setupControls()
        setupEngineCallbacks()
        registerNetworkMonitor()
        requestEssentialPermissions()
        startSimulatedPoC(destinationLabel = null)

        handleIncomingIntent(intent)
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
        HeadunitLinkReceiverService.onPairingRequestListener = { peerId, peerName, sas, approve ->
            runOnUiThread { showPairingConfirmDialog(peerId, peerName, sas, approve) }
        }
        HeadunitLinkReceiverService.onTransportStatusListener = { status ->
            runOnUiThread { updateTransportBadge(status) }
        }
        GoogleMapsNotificationCompanionService.onCompanionSnapshot = { companionSnap ->
            runOnUiThread {
                if (!isSimRunning) renderSnapshot(companionSnap)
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
            renderSnapshot(sessionEngine.buildSnapshot())
        }
        findViewById<MaterialButton>(R.id.btnZoomOut).setOnClickListener {
            prefs = prefs.copy(zoomLevel = (prefs.zoomLevel - 0.5f).coerceAtLeast(13.0f), speedAdaptiveZoom = false)
            renderSnapshot(sessionEngine.buildSnapshot())
        }
        findViewById<MaterialButton>(R.id.btnRecenter).setOnClickListener {
            mapView.recenter()
        }
        btnSimToggle.setOnClickListener {
            if (isSimRunning) {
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
            renderSnapshot(sessionEngine.buildSnapshot())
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
            // In isolated simulation, auto-recover back onto route after brief rerouting demonstration
            if (isSimRunning) {
                lifecycleScope.launch {
                    delay(2_500L)
                    simPlayer?.triggerSimulatedOffRoute(false)
                }
            }
        }
    }

    private fun startSimulatedPoC(destinationLabel: String?) {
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

    private var userPausedSimulation = false
    private var lastAppliedTextScale: Float = -1f

    override fun onStart() {
        super.onStart()
        if (!userPausedSimulation && simPlayer != null && !isSimRunning) {
            resumeSimulation()
        }
    }

    override fun onStop() {
        // Stop UI simulation loop when not visible so background CPU/battery usage drops to ~0%.
        simLoopJob?.cancel()
        simLoopJob = null
        isSimRunning = false
        super.onStop()
    }

    private fun resumeSimulation() {
        val player = simPlayer ?: return
        isSimRunning = true
        btnSimToggle.setText(R.string.btn_sim_pause)
        simLoopJob?.cancel()
        simLoopJob = lifecycleScope.launch(Dispatchers.Default) {
            // Brief settle delay so first Activity frame and service complete cleanly on low-spec Android 10.
            delay(400L)
            // Target ~18-20 FPS cadence (55ms); computes route progress off main thread and never starves UI looper.
            val stepMs = 55L
            while (isActive && isSimRunning) {
                val t0 = System.nanoTime()
                val fix = player.advance(stepMs / 1000.0)
                val snap = sessionEngine.onLocationUpdate(fix)
                withContext(Dispatchers.Main) {
                    if (isSimRunning) {
                        renderSnapshot(snap)
                    }
                }
                val elapsedMs = (System.nanoTime() - t0) / 1_000_000L
                // Always yield at least 16ms so system input & lifecycle messages never experience ANR.
                delay((stepMs - elapsedMs).coerceAtLeast(16L))
            }
        }
    }

    private fun pauseSimulation() {
        isSimRunning = false
        simLoopJob?.cancel()
        btnSimToggle.setText(R.string.btn_sim_start)
    }

    private fun renderSnapshot(snap: NavigationSnapshot) {
        mapView.updateState(snap, prefs)

        // Permanent unmistakable Simulation disclosure whenever isSimulated == true
        tvSimulationBanner.visibility = if (snap.isSimulated) View.VISIBLE else View.GONE

        if (!snap.statusBanner.isNullOrBlank()) {
            tvStatusBanner.text = snap.statusBanner
            tvStatusBanner.visibility = View.VISIBLE
        } else {
            tvStatusBanner.visibility = View.GONE
        }

        // GPS badge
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

        // Network badge
        if (snap.networkStatus == NetworkStatus.ONLINE) {
            tvNetBadge.setText(R.string.net_online)
            tvNetBadge.setTextColor(Color.parseColor("#4ADE80"))
        } else {
            tvNetBadge.setText(R.string.net_offline)
            tvNetBadge.setTextColor(Color.parseColor("#F87171"))
        }

        val scale = prefs.textScale.multiplier
        val scaleChanged = scale != lastAppliedTextScale
        if (scaleChanged) {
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

        // 1. Current Road (unknown if null, never fabricated)
        setTextIfChanged(tvCurrentRoadValue, snap.currentRoadName ?: unknown)

        // 2. Next Turn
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

        // 3. Following Turn with explicit distance basis (hidden cleanly when unavailable)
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

        // 4. Remaining Time, Distance, ETA
        setTextIfChanged(tvRemainingTime, snap.remainingDurationSeconds?.let { formatDuration(it) } ?: unknown)
        setTextIfChanged(tvRemainingDistance, snap.remainingDistanceMeters?.let { formatDistance(it) } ?: unknown)
        setTextIfChanged(tvEta, snap.etaEpochMs?.let { etaFormatter.format(Date(it)) } ?: unknown)
    }

    private fun setTextIfChanged(tv: TextView, value: String) {
        if (tv.text?.toString() != value) {
            tv.text = value
        }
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
        when (result) {
            is LinkResolutionResult.Resolved -> {
                val d = result.destination
                val pinStr = d.pinCoordinate?.let { String.format("%.6f, %.6f", it.lat, it.lng) } ?: "無精準座標（依地點名稱）"
                val msg = buildString {
                    appendLine("目的地：${d.label ?: d.query ?: "未知"}")
                    appendLine("精準座標：$pinStr")
                    appendLine("解析信心：${result.confidence}")
                    if (d.isRouteShare) appendLine("路線模式：${d.travelMode}（途經點 ${d.waypoints.size} 個）")
                    appendLine("重導次數：${result.redirectCount}")
                    appendLine()
                    append("註：因 Google Maps Platform 授權條款限制，完整即時圖資導航請選擇官方 Google Maps 移交；模擬預覽僅使用本機模擬資料。")
                }
                AlertDialog.Builder(this)
                    .setTitle(R.string.incoming_link_title)
                    .setMessage(msg)
                    .setPositiveButton(R.string.incoming_link_open_google_maps) { _, _ ->
                        val uri = GoogleMapsIntentHandoffProvider.buildNavigationUri(d)
                        val launched = GoogleMapsIntentHandoffProvider.launchInGoogleMaps(this, uri)
                        if (!launched) {
                            Toast.makeText(this, "無法啟動原版 Google Maps（未安裝）", Toast.LENGTH_LONG).show()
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
                    .setMessage("${result.reason}\n\n原始連結：\n${result.originalUrl}")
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

    private fun showPairingConfirmDialog(peerId: String, peerName: String, sasCode: String, approve: () -> Unit) {
        AlertDialog.Builder(this)
            .setTitle(R.string.pairing_confirm_title)
            .setMessage("手機裝置：$peerName\n位址：$peerId\n\n請確認手機畫面顯示相同 6 位數驗證碼：\n\n        $sasCode\n\n授權後金鑰將以 Android Keystore 加密保存。")
            .setPositiveButton(R.string.action_confirm) { _, _ -> approve() }
            .setNegativeButton(R.string.action_cancel, null)
            .show()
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
        val pairedCount = peerStore.loadAllPeers().size
        val stats = mapView.metricsTracker.snapshot()

        val items = arrayOf(
            "字體大小：${prefs.textScale.name}（點擊切換）",
            "地圖資訊密度：${prefs.infoDensity.name}（點擊切換）",
            "車速自適應縮放：${if (prefs.speedAdaptiveZoom) "開啟" else "關閉"}",
            "FPS 與過濾效能疊加顯示：${if (mapView.showDebugTelemetry) "開啟" else "關閉"}",
            "模擬偏航重新規劃測試（僅模擬模式）",
            if (lanFallbackActive) "停用 LAN 備援模式" else "啟用 LAN 備援模式（非 BLE 原始需求；$localIp:${LanFallbackInfo.DEFAULT_PORT}）",
            "檢視 BLE 能力、已授權手機 ($pairedCount) 與後端授權矩陣"
        )

        AlertDialog.Builder(this)
            .setTitle(R.string.settings_title)
            .setItems(items) { _, which ->
                when (which) {
                    0 -> {
                        val next = when (prefs.textScale) {
                            TextScaleLevel.NORMAL -> TextScaleLevel.LARGE
                            TextScaleLevel.LARGE -> TextScaleLevel.EXTRA_LARGE
                            TextScaleLevel.EXTRA_LARGE -> TextScaleLevel.NORMAL
                        }
                        prefs = prefs.copy(textScale = next)
                        renderSnapshot(sessionEngine.buildSnapshot())
                    }
                    1 -> {
                        val next = when (prefs.infoDensity) {
                            InfoDensity.MINIMAL -> InfoDensity.BALANCED
                            InfoDensity.BALANCED -> InfoDensity.DETAILED
                            InfoDensity.DETAILED -> InfoDensity.MINIMAL
                        }
                        prefs = prefs.copy(infoDensity = next)
                        renderSnapshot(sessionEngine.buildSnapshot())
                    }
                    2 -> {
                        prefs = prefs.copy(speedAdaptiveZoom = !prefs.speedAdaptiveZoom)
                        renderSnapshot(sessionEngine.buildSnapshot())
                    }
                    3 -> {
                        mapView.showDebugTelemetry = !mapView.showDebugTelemetry
                        mapView.invalidate()
                    }
                    4 -> {
                        simPlayer?.triggerSimulatedOffRoute(true)
                        Toast.makeText(this, "已觸發模擬偏航測試", Toast.LENGTH_SHORT).show()
                    }
                    5 -> toggleLanFallback()
                    6 -> showDiagnosticsDialog(bleReport.diagnosticSummary, localIp, stats.fps, stats.avgDrawMs)
                }
            }
            .setNegativeButton(android.R.string.ok, null)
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
            ContextCompat.startForegroundService(this, i)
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
            appendLine("【已授權配對手機 (${peers.size})】")
            if (peers.isEmpty()) appendLine("（尚未配對任何手機）")
            peers.forEach { p -> appendLine("- ${p.displayName} [${p.transportHint}] SAS:${p.sasCode}") }
            appendLine()
            appendLine("【後端能力與授權邊界】")
            appendLine("1. ${simProvider.capabilities.displayNameZhTw}\n   ${simProvider.capabilities.licenseNotice}")
            appendLine("2. ${googleHandoffProvider.capabilities.displayNameZhTw}\n   ${googleHandoffProvider.capabilities.licenseNotice}")
            appendLine("3. ${googleRoutesSkeleton.capabilities.displayNameZhTw}\n   ${googleRoutesSkeleton.capabilities.licenseNotice}")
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
            status.contains("廣播中") -> "BLE GATT 待命"
            status.contains("連線") -> "BLE 已連線"
            else -> "BLE 檢查中"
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
            // Activity is in foreground; startService avoids Android 10's 5s startForegroundService race
            // on slow low-spec headunits while Service.onStartCommand still promotes to foreground.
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
