/*
 * SPDX-License-Identifier: AGPL-3.0-only
 * Copyright (C) 2026 YuaNav Contributors
 */
package com.yuanav.navigation

/**
 * Pluggable real-time navigation guidance source classification (v0.1.0-alpha.6).
 *
 * Strictly distinguishes verified public native sources from experimental/research-only sources
 * and NEVER fabricates missing maneuvers, road names, or distances.
 */
enum class GuidanceSourceKind {
    /** Primary native Maps source: user-authorized NotificationListenerService (com.google.android.apps.maps only). */
    GOOGLE_MAPS_NOTIFICATION,

    /** Optional user-consented passive read-only AccessibilityService scoped to Google Maps navigation UI. */
    GOOGLE_MAPS_ACCESSIBILITY,

    /** Optional experimental Android Auto Channel 10 telemetry via external Open Headunit bridge. */
    ANDROID_AUTO_CHANNEL_10,

    /** Experimental offline OCR research source (default OFF; NEVER overrides trusted native sources). */
    LOCAL_OCR_EXPERIMENTAL,

    /** Research-only descriptor for commercial Google Navigation SDK / Routes API (disabled without commercial license). */
    OFFICIAL_GOOGLE_NAV_SDK_UNAVAILABLE,

    /** Dev-only synthetic simulation (strictly isolated with permanent red disclosure banner). */
    SIMULATION_DEV_ONLY
}

enum class DataSourceState {
    DISABLED,
    PERMISSION_REQUIRED,
    DISCONNECTED,
    LISTENING_IDLE,
    ACTIVE_LIVE,
    REVOKED,
    BLOCKED_BY_POLICY
}

enum class GuidanceTrustState {
    VERIFIED_LIVE,
    PARTIAL_LIVE,
    DEGRADED_LOW_CONFIDENCE,
    STALE,
    CONFLICTED,
    UNAVAILABLE
}

/**
 * Explicit semantic reference point for every maneuver distance.
 * NEVER present [FROM_PREVIOUS_TURN] as distance from the vehicle, and NEVER sum distances without proof.
 */
enum class ManeuverDistanceBasis {
    FROM_CURRENT_POSITION,
    FROM_PREVIOUS_TURN,
    UNKNOWN
}

data class DataSourceCapabilities(
    val sourceKind: GuidanceSourceKind,
    val displayNameZhTw: String,
    val displayNameEn: String,
    val providesNextTurn: Boolean,
    val providesFollowingTurns: Boolean,
    val followingTurnsCondition: String,
    val providesCurrentRoad: Boolean,
    val providesEta: Boolean,
    val providesRemainingMetrics: Boolean,
    val providesRouteRevision: Boolean,
    val requiresUserConsent: Boolean,
    val requiresPerSessionConsent: Boolean,
    val isPassiveReadOnly: Boolean,
    val defaultTtlMs: Long,
    val enabledByDefault: Boolean,
    val licenseOrPolicyNote: String
)

/**
 * Pluggable navigation guidance data source contract.
 */
interface NavigationDataSource {
    val capabilities: DataSourceCapabilities
    val state: DataSourceState
    fun start(listener: (GuidanceObservation) -> Unit)
    fun stop()
}

data class UpcomingManeuver(
    val sequenceIndex: Int,
    val maneuver: ManeuverType,
    val roadName: String?,
    val instructionText: String? = null,
    val distanceMeters: Int? = null,
    val distanceBasis: ManeuverDistanceBasis = ManeuverDistanceBasis.UNKNOWN,
    val stepId: String? = null,
    val roundaboutExitNumber: Int? = null,
    val source: GuidanceSourceKind,
    val observedMonotonicMs: Long,
    val trustState: GuidanceTrustState = GuidanceTrustState.VERIFIED_LIVE
)

data class TimedField<T>(
    val value: T,
    val source: GuidanceSourceKind,
    val observedMonotonicMs: Long,
    val ttlMs: Long
) {
    fun isFresh(nowMonotonicMs: Long): Boolean =
        nowMonotonicMs >= observedMonotonicMs && (nowMonotonicMs - observedMonotonicMs) <= ttlMs
}

/**
 * Single raw observation emitted by a [NavigationDataSource].
 * Uses monotonic timestamps (`elapsedRealtime`) so wall-clock adjustments cannot corrupt freshness.
 */
data class GuidanceObservation(
    val sessionId: String,
    val routeRevision: String? = null,
    val source: GuidanceSourceKind,
    val observedMonotonicMs: Long,
    val ttlMs: Long,
    val trustState: GuidanceTrustState,
    val maneuvers: List<UpcomingManeuver> = emptyList(),
    val currentRoad: String? = null,
    val destinationName: String? = null,
    val etaText: String? = null,
    val etaEpochMs: Long? = null,
    val remainingDistanceMeters: Int? = null,
    val remainingDurationSeconds: Int? = null,
    val isRerouting: Boolean = false,
    val isExplicitArrival: Boolean = false,
    val isStopOrCleared: Boolean = false,
    val rawSemanticSummary: String? = null,
    /** Optional engine routeEpoch bound at capture time; observations older than active routeEpoch are rejected. */
    val routeEpoch: Long? = null,
    /** True when re-read from activeNotifications on listener reconnect (must NEVER trigger arrival). */
    val isReplayedOnReconnect: Boolean = false
)

/**
 * Authoritative fused state consumed by YuaNav's right-side adaptive 1-3 maneuver panel and backup overlay.
 */
data class FusedGuidanceState(
    val sessionId: String,
    val routeRevision: String?,
    val primarySource: GuidanceSourceKind?,
    val contributingSources: Set<GuidanceSourceKind>,
    val trustState: GuidanceTrustState,
    val isRerouting: Boolean,
    val isExplicitArrival: Boolean,
    /** Ordered 0..3 verified upcoming maneuvers (2nd & 3rd ONLY populated when provably valid for current route). */
    val maneuvers: List<UpcomingManeuver>,
    val currentRoad: TimedField<String>?,
    val destinationName: TimedField<String>?,
    val etaText: TimedField<String>?,
    val etaEpochMs: TimedField<Long>?,
    val remainingDistanceMeters: TimedField<Int>?,
    val remainingDurationSeconds: TimedField<Int>?,
    val conflictNote: String? = null,
    val staleCleared: Boolean = false,
    /** Monotonic local route epoch incremented on reroute, revision change, or primary step divergence. */
    val routeEpoch: Long = 0L,
    /** True ONLY when ALL trusted sources for the active session have expired (distinguished from partial source expiry). */
    val allTrustedExpired: Boolean = false
) {
    val firstManeuver: UpcomingManeuver? get() = maneuvers.getOrNull(0)
    val secondManeuver: UpcomingManeuver? get() = maneuvers.getOrNull(1)
    val thirdManeuver: UpcomingManeuver? get() = maneuvers.getOrNull(2)
}

/**
 * Static capability matrix documenting every evaluated legal navigation guidance data source.
 */
object GuidanceCapabilityMatrix {
    const val NOTIFICATION_TTL_MS = 35_000L
    const val ACCESSIBILITY_TTL_MS = 20_000L
    const val AA_CHANNEL10_TTL_MS = 30_000L
    const val OCR_EXPERIMENTAL_TTL_MS = 5_000L

    val googleMapsNotification = DataSourceCapabilities(
        sourceKind = GuidanceSourceKind.GOOGLE_MAPS_NOTIFICATION,
        displayNameZhTw = "Google Maps 導航通知（優先來源）",
        displayNameEn = "Google Maps Notification (Primary)",
        providesNextTurn = true,
        providesFollowingTurns = true,
        followingTurnsCondition = "僅在 Google Maps 通知明示「接著／Then」子句時可取得第 2 路口；通常僅提供第 1 路口。",
        providesCurrentRoad = false,
        providesEta = true,
        providesRemainingMetrics = true,
        providesRouteRevision = false,
        requiresUserConsent = true,
        requiresPerSessionConsent = false,
        isPassiveReadOnly = true,
        defaultTtlMs = NOTIFICATION_TTL_MS,
        enabledByDefault = true,
        licenseOrPolicyNote = "官方 NotificationListenerService，僅過濾 com.google.android.apps.maps 導航通知，零其他 App 讀取。"
    )

    val googleMapsAccessibility = DataSourceCapabilities(
        sourceKind = GuidanceSourceKind.GOOGLE_MAPS_ACCESSIBILITY,
        displayNameZhTw = "Google Maps 無障礙被動讀取（選用）",
        displayNameEn = "Google Maps Passive Accessibility (Optional)",
        providesNextTurn = true,
        providesFollowingTurns = true,
        followingTurnsCondition = "可被動讀取 Maps 畫面的「接著／Then」第 2 轉彎提示，或使用者停車手動展開步驟表時讀取第 2–3 路口；絕不自動點擊或捲動。",
        providesCurrentRoad = true,
        providesEta = true,
        providesRemainingMetrics = true,
        providesRouteRevision = false,
        requiresUserConsent = true,
        requiresPerSessionConsent = false,
        isPassiveReadOnly = true,
        defaultTtlMs = ACCESSIBILITY_TTL_MS,
        enabledByDefault = false,
        licenseOrPolicyNote = "isAccessibilityTool=false、canPerformGestures=false、僅限 com.google.android.apps.maps，須明確告知與使用者同意。"
    )

    val aaChannel10 = DataSourceCapabilities(
        sourceKind = GuidanceSourceKind.ANDROID_AUTO_CHANNEL_10,
        displayNameZhTw = "AA Channel 10 結構化事件（選用實驗）",
        displayNameEn = "AA Channel 10 Telemetry (Experimental)",
        providesNextTurn = true,
        providesFollowingTurns = false,
        followingTurnsCondition = "Open Headunit 現行廣播契約僅輸出第 1 路口，不偽造後續路口。",
        providesCurrentRoad = true,
        providesEta = true,
        providesRemainingMetrics = true,
        providesRouteRevision = false,
        requiresUserConsent = true,
        requiresPerSessionConsent = false,
        isPassiveReadOnly = true,
        defaultTtlMs = AA_CHANNEL10_TTL_MS,
        enabledByDefault = false,
        licenseOrPolicyNote = "僅在手動啟用 AA 實驗模式時透過外部 Open Headunit 公開廣播接收；原版 Maps 路徑絕不啟用。"
    )

    val localOcrExperimental = DataSourceCapabilities(
        sourceKind = GuidanceSourceKind.LOCAL_OCR_EXPERIMENTAL,
        displayNameZhTw = "本機離線 OCR（實驗研究、預設關閉）",
        displayNameEn = "Local Offline OCR (Experimental, Default OFF)",
        providesNextTurn = false,
        providesFollowingTurns = false,
        followingTurnsCondition = "Android 14–17 MediaProjection 須每次手動授權且不覆蓋原生來源；不可作無操作主流程。",
        providesCurrentRoad = false,
        providesEta = false,
        providesRemainingMetrics = false,
        providesRouteRevision = false,
        requiresUserConsent = true,
        requiresPerSessionConsent = true,
        isPassiveReadOnly = true,
        defaultTtlMs = OCR_EXPERIMENTAL_TTL_MS,
        enabledByDefault = false,
        licenseOrPolicyNote = "不靜默錄屏、不繞過 FLAG_SECURE、不上傳截圖；低信心／衝突一律隱藏且不覆蓋可信來源。"
    )

    val officialNavSdkUnavailable = DataSourceCapabilities(
        sourceKind = GuidanceSourceKind.OFFICIAL_GOOGLE_NAV_SDK_UNAVAILABLE,
        displayNameZhTw = "Google Navigation SDK / Routes API（商業授權未啟用）",
        displayNameEn = "Google Navigation SDK / Routes API (Disabled)",
        providesNextTurn = true,
        providesFollowingTurns = true,
        followingTurnsCondition = "官方唯一保證完整路線步驟序列與 revision 之介面，但屬付費商業授權，本開源版未啟用。",
        providesCurrentRoad = true,
        providesEta = true,
        providesRemainingMetrics = true,
        providesRouteRevision = true,
        requiresUserConsent = false,
        requiresPerSessionConsent = false,
        isPassiveReadOnly = true,
        defaultTtlMs = 15_000L,
        enabledByDefault = false,
        licenseOrPolicyNote = "未申請／未內建付費 API Key，僅列研究比較。"
    )

    fun allCapabilities(): List<DataSourceCapabilities> = listOf(
        googleMapsNotification,
        googleMapsAccessibility,
        aaChannel10,
        localOcrExperimental,
        officialNavSdkUnavailable
    )
}

/**
 * Pure adaptive capacity planner for the right-side native guidance panel (Section 5).
 *
 * Guarantees:
 * - 1st upcoming maneuver (arrow + distance + road) is ALWAYS visible without scrolling.
 * - 2nd and 3rd maneuvers are shown dynamically ONLY when both authentic data AND window height permit.
 * - Secondary cards (Current Road, Trip Summary) gracefully collapse in cramped split panes before
 *   the 1st maneuver ever clips or requires scrolling.
 */
object GuidancePanelCapacityPolicy {
    data class PanelBudget(
        val availableWidthDp: Int,
        val availableHeightDp: Int,
        val panelFontMultiplier: Float,
        val systemFontScale: Float = 1.0f,
        val allowMultiManeuvers: Boolean = true,
        val hasRealSecondTurn: Boolean,
        val hasRealThirdTurn: Boolean,
        val hasRealCurrentRoad: Boolean,
        val hasRealTripSummary: Boolean,
        /** Effective maximum number of maneuver cards allowed by user preference (1..3; Auto maps to 3). */
        val maxManeuvers: Int = 3
    )

    data class PanelPlan(
        val showFirstTurn: Boolean,
        val showSecondTurn: Boolean,
        val showThirdTurn: Boolean,
        val showTripSummary: Boolean,
        val showCurrentRoad: Boolean,
        val compactSpacing: Boolean,
        val nextTurnRoadMaxLines: Int,
        val primaryArrowDp: Int,
        val effectivePanelFontScale: Float
    )

    fun compute(budget: PanelBudget): PanelPlan {
        val w = budget.availableWidthDp.coerceAtLeast(200)
        val h = budget.availableHeightDp.coerceAtLeast(220)
        val combinedFont = (budget.panelFontMultiplier * budget.systemFontScale.coerceIn(0.85f, 1.4f))
            .coerceIn(1.0f, 2.2f)

        // Ensure text scale fits narrow split panes (e.g. 280dp-380dp) cleanly without horizontal truncation
        val widthCappedFont = when {
            w < 300 -> budget.panelFontMultiplier.coerceAtMost(1.35f)
            w < 380 -> budget.panelFontMultiplier.coerceAtMost(1.65f)
            else -> budget.panelFontMultiplier
        }
        val compact = h < 480 || w < 380
        val arrowDp = when {
            w < 300 || h < 380 -> 44
            compact -> 52
            else -> 64
        }
        val roadLines = if (h < 380) 2 else 3

        // Estimate vertical heights in dp conservatively based on effective font scale
        val firstTurnHeightDp = (108f + 34f * (combinedFont - 1f)).toInt()
        val tripSummaryHeightDp = (64f + 16f * (combinedFont - 1f)).toInt()
        val secondTurnHeightDp = (74f + 22f * (combinedFont - 1f)).toInt()
        val thirdTurnHeightDp = (70f + 18f * (combinedFont - 1f)).toInt()
        val currentRoadHeightDp = (58f + 16f * (combinedFont - 1f)).toInt()
        val footerReserveDp = if (compact) 52 else 62

        var remainingDp = h - footerReserveDp - firstTurnHeightDp

        var showSummary = false
        if (budget.hasRealTripSummary && remainingDp >= tripSummaryHeightDp) {
            showSummary = true
            remainingDp -= tripSummaryHeightDp
        }

        val effectiveMaxManeuvers = if (!budget.allowMultiManeuvers) {
            1
        } else {
            budget.maxManeuvers.coerceIn(1, 3)
        }

        var showSecond = false
        if (effectiveMaxManeuvers >= 2 && budget.hasRealSecondTurn && remainingDp >= secondTurnHeightDp) {
            showSecond = true
            remainingDp -= secondTurnHeightDp
        }

        var showThird = false
        if (effectiveMaxManeuvers >= 3 && showSecond && budget.hasRealThirdTurn && remainingDp >= thirdTurnHeightDp) {
            showThird = true
            remainingDp -= thirdTurnHeightDp
        }

        var showCurrentRoad = false
        if (budget.hasRealCurrentRoad && remainingDp >= currentRoadHeightDp) {
            showCurrentRoad = true
        }

        return PanelPlan(
            showFirstTurn = true,
            showSecondTurn = showSecond,
            showThirdTurn = showThird,
            showTripSummary = showSummary,
            showCurrentRoad = showCurrentRoad,
            compactSpacing = compact,
            nextTurnRoadMaxLines = roadLines,
            primaryArrowDp = arrowDp,
            effectivePanelFontScale = widthCappedFont
        )
    }
}
