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
            val fields = text.split('|', limit = 5)
            if (fields.size < 4 || fields[2].isBlank()) return null
            val name = DisplayNameRules.percentDecodeField(fields[3])
            val extension = fields.getOrNull(4)
            val values = extension?.takeIf { it.endsWith(";end") }
                ?.removeSuffix(";end")
                ?.split(';')
                ?.drop(1)
                ?.mapNotNull { item ->
                    val i = item.indexOf('=')
                    if (i <= 0) null else item.substring(0, i) to item.substring(i + 1)
                }
                ?.toMap().orEmpty()
            CharInfoReadHint(
                identityId = fields[2],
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
}
