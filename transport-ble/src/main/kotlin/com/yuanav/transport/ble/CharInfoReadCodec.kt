/*
 * SPDX-License-Identifier: AGPL-3.0-only
 * Copyright (C) 2026 YuaNav Contributors
 */
package com.yuanav.transport.ble

import com.yuanav.protocol.DisplayNameRules
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets

data class CharInfoReadHint(
    val identityId: String,
    val displayName: String,
    val nameRevision: Long?,
    val capabilitiesMask: Int?,
    val updatedAtEpochMs: Long?,
    val isUnverifiedHint: Boolean = true
)

object CharInfoReadCodec {
    const val MAX_BYTES = 512
    private const val PREFIX = "YuaNav|v2|"

    fun encode(identityId: String, profile: LocalDisplayProfile, capabilitiesMask: Int = 0): ByteArray {
        val name = DisplayNameRules.percentEncodeField(
            DisplayNameRules.normalizeAndValidate(profile.displayName)
        )
        val caps = "%08x".format(capabilitiesMask)
        return "$PREFIX$identityId|$name|x=1;rev=${profile.nameRevision};caps=$caps;upd=${profile.updatedAtEpochMs};fmt=2;end"
            .toByteArray(StandardCharsets.UTF_8)
    }

    fun decode(bytes: ByteArray): CharInfoReadHint? {
        if (bytes.isEmpty() || bytes.size > MAX_BYTES) return null
        return try {
            val text = StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes)).toString()
            if (!text.startsWith(PREFIX)) return null
            val prefixEnd = text.indexOf('|', text.indexOf('|', text.indexOf('|') + 1) + 1)
            if (prefixEnd < 0) return null
            val head = text.substring(0, prefixEnd).split('|')
            if (head.size != 3 || head[0] != "YuaNav" || head[1] != "v2" || head[2].isBlank()) return null
            val field = text.substring(prefixEnd + 1)
            val extensionSeparator = field.lastIndexOf('|')
            val extension = field.substringAfterLast('|', "")
            val extensionMatch = EXTENSION_PATTERN.matchEntire(extension)
            val hasCompleteExtension = extensionSeparator >= 0 && extensionMatch != null
            val nameField = if (hasCompleteExtension) field.substring(0, extensionSeparator) else field
            val name = if (hasCompleteExtension) {
                DisplayNameRules.percentDecodeField(nameField)
            } else {
                DisplayNameRules.normalizeAndValidate(nameField)
            }
            val values = if (hasCompleteExtension) {
                mapOf(
                    "rev" to extensionMatch!!.groupValues[1],
                    "caps" to extensionMatch.groupValues[2],
                    "upd" to extensionMatch.groupValues[3]
                )
            } else emptyMap()
            CharInfoReadHint(
                identityId = head[2],
                displayName = name,
                nameRevision = values["rev"]?.toLongOrNull()?.takeIf { it >= 0L },
                capabilitiesMask = values["caps"]?.takeIf { it.length == 8 && it.all { c -> c.digitToIntOrNull(16) != null } }
                    ?.toLongOrNull(16)?.toInt(),
                updatedAtEpochMs = values["upd"]?.toLongOrNull()?.takeIf { it >= 0L }
            )
        } catch (_: Exception) {
            null
        }
    }

    private val EXTENSION_PATTERN =
        Regex("x=1;rev=([0-9]+);caps=([0-9a-fA-F]{8});upd=([0-9]+);fmt=2;end")
}
