/*
 * SPDX-License-Identifier: AGPL-3.0-only
 * Copyright (C) 2026 YuaNav Contributors
 */
package com.yuanav.backend

import com.yuanav.linkresolver.ResolvedDestination
import com.yuanav.navigation.DataMode
import com.yuanav.navigation.FollowingTurnGuidance
import com.yuanav.navigation.GeoPoint
import com.yuanav.navigation.GpsStatus
import com.yuanav.navigation.ManeuverType
import com.yuanav.navigation.NavigationSnapshot
import com.yuanav.navigation.NetworkStatus
import com.yuanav.navigation.RoutingState
import com.yuanav.navigation.SecondTurnDistanceBasis
import com.yuanav.navigation.TopologyQuality
import com.yuanav.navigation.TurnGuidance

/**
 * R1-A Compile-Verified Contract Prototype for Google Navigation SDK for Android (v7.x).
 *
 * Mirrors official `NavInfo` & `StepInfo` fields documented at:
 * https://developers.google.com/maps/documentation/navigation/android-sdk/turn-by-turn (verified 2026-12-27)
 *
 * DISABLED BY DEFAULT & BLOCKED WITHOUT USER DECISION:
 * 1. Official Navigation SDK policy restricts usage to Commercial applications only.
 * 2. Requires Google Cloud Billing account + credit card + API Key.
 * 3. Proprietary AAR binary conflicts with AGPL-3.0-only without a Section 7 linking exception.
 * 4. Map canvas customization is limited to Cloud-based global category styling (NOT per-segment 1-hop filtering).
 */
data class OfficialNavSdkStepModel(
    val maneuverCode: Int,
    val roadName: String?,
    val fullInstruction: String?,
    val distanceFromPrevStepMeters: Int?
)

data class OfficialNavSdkNavInfoModel(
    val navStateCode: Int, // 1 = ENROUTE, 2 = REROUTING, 3 = STOPPED
    val currentStep: OfficialNavSdkStepModel?,
    val remainingSteps: List<OfficialNavSdkStepModel>,
    val distanceToCurrentStepMeters: Int?,
    val distanceToFinalDestinationMeters: Int?,
    val timeToFinalDestinationSeconds: Int?,
    val currentRoadName: String? = null
)

object GoogleNavigationSdkMapper {
    const val NAV_STATE_ENROUTE = 1
    const val NAV_STATE_REROUTING = 2
    const val NAV_STATE_STOPPED = 3

    // Official Navigation SDK Maneuver integer subset aligned with StepInfo.getManeuver()
    const val MANEUVER_STRAIGHT = 1
    const val MANEUVER_TURN_SLIGHT_LEFT = 2
    const val MANEUVER_TURN_SLIGHT_RIGHT = 3
    const val MANEUVER_TURN_LEFT = 4
    const val MANEUVER_TURN_RIGHT = 5
    const val MANEUVER_TURN_SHARP_LEFT = 6
    const val MANEUVER_TURN_SHARP_RIGHT = 7
    const val MANEUVER_U_TURN_LEFT = 8
    const val MANEUVER_U_TURN_RIGHT = 9
    const val MANEUVER_ON_RAMP_LEFT = 10
    const val MANEUVER_ON_RAMP_RIGHT = 11
    const val MANEUVER_OFF_RAMP_LEFT = 12
    const val MANEUVER_OFF_RAMP_RIGHT = 13
    const val MANEUVER_MERGE = 14
    const val MANEUVER_ROUNDABOUT = 15
    const val MANEUVER_DESTINATION = 16

    fun mapManeuver(code: Int): ManeuverType = when (code) {
        MANEUVER_STRAIGHT -> ManeuverType.STRAIGHT
        MANEUVER_TURN_SLIGHT_LEFT -> ManeuverType.SLIGHT_LEFT
        MANEUVER_TURN_SLIGHT_RIGHT -> ManeuverType.SLIGHT_RIGHT
        MANEUVER_TURN_LEFT -> ManeuverType.LEFT
        MANEUVER_TURN_RIGHT -> ManeuverType.RIGHT
        MANEUVER_TURN_SHARP_LEFT -> ManeuverType.SHARP_LEFT
        MANEUVER_TURN_SHARP_RIGHT -> ManeuverType.SHARP_RIGHT
        MANEUVER_U_TURN_LEFT -> ManeuverType.U_TURN_LEFT
        MANEUVER_U_TURN_RIGHT -> ManeuverType.U_TURN_RIGHT
        MANEUVER_ON_RAMP_LEFT, MANEUVER_OFF_RAMP_LEFT -> ManeuverType.RAMP_LEFT
        MANEUVER_ON_RAMP_RIGHT, MANEUVER_OFF_RAMP_RIGHT -> ManeuverType.RAMP_RIGHT
        MANEUVER_MERGE -> ManeuverType.MERGE
        MANEUVER_ROUNDABOUT -> ManeuverType.ROUNDABOUT
        MANEUVER_DESTINATION -> ManeuverType.ARRIVE
        else -> ManeuverType.UNKNOWN
    }

    /**
     * Maps official Navigation SDK `NavInfo` to YuaNav's strictly non-fabricating `NavigationSnapshot`.
     * Left 65% hosts official `NavigationView` (header/ETA disabled, attribution preserved);
     * Right 35% renders this snapshot.
     */
    fun toSnapshot(
        info: OfficialNavSdkNavInfoModel,
        nowEpochMs: Long = System.currentTimeMillis()
    ): NavigationSnapshot {
        val state = when (info.navStateCode) {
            NAV_STATE_ENROUTE -> RoutingState.ACTIVE
            NAV_STATE_REROUTING -> RoutingState.OFF_ROUTE_REROUTING
            else -> RoutingState.IDLE
        }

        val cur = info.currentStep
        val nextTurn = cur?.let {
            TurnGuidance(
                maneuver = mapManeuver(it.maneuverCode),
                roadName = it.roadName?.takeIf { r -> r.isNotBlank() },
                distanceMeters = info.distanceToCurrentStepMeters,
                instructionText = it.fullInstruction
            )
        }

        // First item in remainingSteps is the "then" (following) turn, measured from next turn!
        val follow = info.remainingSteps.firstOrNull()?.let { f ->
            FollowingTurnGuidance(
                maneuver = mapManeuver(f.maneuverCode),
                roadName = f.roadName?.takeIf { r -> r.isNotBlank() },
                distanceMeters = f.distanceFromPrevStepMeters,
                distanceBasis = if (f.distanceFromPrevStepMeters != null) {
                    SecondTurnDistanceBasis.FROM_NEXT_TURN
                } else {
                    SecondTurnDistanceBasis.UNKNOWN
                }
            )
        }

        val eta = info.timeToFinalDestinationSeconds?.let { nowEpochMs + it * 1000L }

        return NavigationSnapshot(
            dataMode = DataMode.OFFICIAL_GOOGLE_ROUTES_API,
            providerDisplayName = "Google Navigation SDK 原型（需商業授權與帳單）",
            isSimulated = false,
            routingState = state,
            gpsStatus = GpsStatus.Locked(5f),
            networkStatus = NetworkStatus.ONLINE,
            topologyQuality = TopologyQuality.ROUTE_ONLY_NO_ADJACENCY, // Cloud styling only; no 1-hop per-segment topology
            currentRoadName = info.currentRoadName?.takeIf { it.isNotBlank() },
            nextTurn = nextTurn,
            followingTurn = follow,
            remainingDurationSeconds = info.timeToFinalDestinationSeconds,
            remainingDistanceMeters = info.distanceToFinalDestinationMeters,
            etaEpochMs = eta,
            speedMps = null,
            headingDegrees = null,
            vehiclePosition = null,
            currentRouteSegmentIndex = 0,
            activeRoute = null,
            attributionText = "Google Maps Navigation SDK (Prototype Contract — Official Attribution Required)",
            statusBanner = if (state == RoutingState.OFF_ROUTE_REROUTING) "偏航重新規劃中" else null
        )
    }
}

class GoogleNavigationSdkPrototypeProvider(
    private val hasCommercialLicenseAndKey: () -> Boolean = { false }
) : NavigationBackendProvider {
    override val capabilities = BackendCapabilities(
        providerId = "google_nav_sdk_r1_prototype",
        displayNameZhTw = "Google Navigation SDK 契約原型（預設停用／需商業授權與帳單）",
        displayNameEn = "Google Navigation SDK Prototype (Disabled / Commercial & Billing Required)",
        dataMode = DataMode.OFFICIAL_GOOGLE_ROUTES_API,
        isSimulated = false,
        requiresApiKey = true,
        requiresBillingAccount = true,
        requiresOriginalGoogleMaps = false,
        providesRawVectorTopology = false,
        providesRealTimeTraffic = true,
        providesTurnByTurnSteps = true,
        licenseNotice = "依 2026-12-27 官方政策，Navigation SDK 僅限商業應用、須綁定信用卡帳單，且專有 AAR 與 AGPL-3.0-only 須另立 Section 7 連結例外；地圖僅支援全域類別樣式，不支援逐街 1-hop 拓撲過濾。"
    )

    override suspend fun requestRoute(
        origin: GeoPoint?,
        destination: ResolvedDestination
    ): BackendRouteOutcome {
        if (!hasCommercialLicenseAndKey()) {
            return BackendRouteOutcome.BlockedByLicensingOrConfig(
                reason = "Google Navigation SDK 處於阻塞狀態：需商業應用資格、使用者自備已啟用帳單之 API Key 及 AGPL 連結例外。YuaNav 不會自動開通帳單或打包專有二進位檔。"
            )
        }
        return BackendRouteOutcome.BlockedByLicensingOrConfig(
            reason = "本公開建置不含專有 Navigation SDK AAR，請依 docs/research/alpha.2/ 授權決策啟用。"
        )
    }
}
