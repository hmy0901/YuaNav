/*
 * SPDX-License-Identifier: AGPL-3.0-only
 * Copyright (C) 2026 YuaNav Contributors
 */
package com.yuanav.backend

import com.yuanav.linkresolver.ResolvedDestination
import com.yuanav.navigation.ActiveRoute
import com.yuanav.navigation.DataMode
import com.yuanav.navigation.GeoPoint

data class BackendCapabilities(
    val providerId: String,
    val displayNameZhTw: String,
    val displayNameEn: String,
    val dataMode: DataMode,
    val isSimulated: Boolean,
    val requiresApiKey: Boolean,
    val requiresBillingAccount: Boolean,
    val requiresOriginalGoogleMaps: Boolean,
    val providesRawVectorTopology: Boolean,
    val providesRealTimeTraffic: Boolean,
    val providesTurnByTurnSteps: Boolean,
    val licenseNotice: String
)

sealed class BackendRouteOutcome {
    data class Ready(
        val route: ActiveRoute,
        val attributionText: String,
        val warningBanner: String? = null
    ) : BackendRouteOutcome()

    data class HandoffRequired(
        val intentUri: String,
        val targetPackage: String?,
        val explanation: String
    ) : BackendRouteOutcome()

    data class BlockedByLicensingOrConfig(
        val reason: String
    ) : BackendRouteOutcome()

    data class Error(
        val message: String,
        val cause: Throwable? = null
    ) : BackendRouteOutcome()
}

interface NavigationBackendProvider {
    val capabilities: BackendCapabilities

    suspend fun requestRoute(
        origin: GeoPoint?,
        destination: ResolvedDestination
    ): BackendRouteOutcome
}
