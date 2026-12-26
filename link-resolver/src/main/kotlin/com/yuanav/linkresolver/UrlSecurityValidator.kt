/*
 * SPDX-License-Identifier: AGPL-3.0-only
 * Copyright (C) 2026 YuaNav Contributors
 */
package com.yuanav.linkresolver

import java.net.URI
import java.util.Locale

/**
 * Security validation for incoming URLs and every redirect hop.
 * Enforces HTTPS-only, strict Google Maps domain allowlist, URL length caps, and SSRF protection.
 */
object UrlSecurityValidator {
    const val MAX_RAW_INPUT_LENGTH = 8_192
    const val MAX_URL_LENGTH = 4_096
    const val MAX_REDIRECT_HOPS = 5

    private val GOOGLE_REGIONAL_HOST_REGEX =
        Regex("^(?:www\\.|maps\\.)?google\\.(?:com|com\\.[a-z]{2}|co\\.[a-z]{2}|[a-z]{2,3})$")
    private val IPV4_REGEX = Regex("^\\d{1,3}(?:\\.\\d{1,3}){3}$")

    sealed class ValidationOutcome {
        data class Allowed(val normalizedUri: URI) : ValidationOutcome()
        data class ConsentGate(val uri: URI) : ValidationOutcome()
        data class Rejected(val reason: String) : ValidationOutcome()
    }

    fun validateUrl(rawUrl: String): ValidationOutcome {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) return ValidationOutcome.Rejected("Empty URL")
        if (trimmed.length > MAX_URL_LENGTH) {
            return ValidationOutcome.Rejected("URL exceeds max length (${trimmed.length} > $MAX_URL_LENGTH)")
        }
        if (trimmed.any { it.code < 0x20 || it.code == 0x7F }) {
            return ValidationOutcome.Rejected("URL contains control characters")
        }

        val sanitizedForUri = trimmed.replace("|", "%7C")
        val uri = try {
            URI(sanitizedForUri)
        } catch (e: Exception) {
            return ValidationOutcome.Rejected("Malformed URI: ${e.message}")
        }

        val scheme = uri.scheme?.lowercase(Locale.ROOT)
        if (scheme != "https") {
            return ValidationOutcome.Rejected("Only HTTPS URLs are permitted (got: $scheme)")
        }
        if (uri.rawUserInfo != null) {
            return ValidationOutcome.Rejected("Userinfo in URL authority is forbidden")
        }
        if (uri.port != -1 && uri.port != 443) {
            return ValidationOutcome.Rejected("Non-standard HTTPS port is forbidden: ${uri.port}")
        }

        val host = uri.host?.lowercase(Locale.ROOT)?.trimEnd('.')
            ?: return ValidationOutcome.Rejected("Missing host in URL")

        if (isPrivateOrIpLiteral(host)) {
            return ValidationOutcome.Rejected("IP literals and private/local hosts are blocked: $host")
        }

        if (host == "consent.google.com") {
            return ValidationOutcome.ConsentGate(uri)
        }

        val path = uri.rawPath ?: ""
        val allowed = when {
            host == "maps.app.goo.gl" -> true
            host == "goo.gl" -> path.startsWith("/maps")
            host == "g.co" -> path.startsWith("/kgs/") || path.startsWith("/maps")
            GOOGLE_REGIONAL_HOST_REGEX.matches(host) -> {
                host.startsWith("maps.") || path.startsWith("/maps") || path.isEmpty() || path == "/"
            }
            else -> false
        }

        return if (allowed) {
            ValidationOutcome.Allowed(uri)
        } else {
            ValidationOutcome.Rejected("Domain or path outside Google Maps allowlist: $host$path")
        }
    }

    private fun isPrivateOrIpLiteral(host: String): Boolean {
        if (host == "localhost" || host.endsWith(".local") || host.endsWith(".internal")) return true
        if (host.contains(":") || host.startsWith("[")) return true // IPv6 literal
        if (IPV4_REGEX.matches(host)) return true
        return false
    }
}
