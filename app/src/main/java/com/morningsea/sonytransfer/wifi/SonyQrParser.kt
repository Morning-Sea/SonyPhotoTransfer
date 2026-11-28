package com.morningsea.sonytransfer.wifi

/**
 * Parsed camera Wi-Fi credentials extracted from either Sony's proprietary QR payload
 * or a standard Wi-Fi QR payload.
 */
data class ParsedCameraQr(
    val ssid: String,
    val password: String,
    val modelName: String? = null,
    val macAddress: String? = null
)

/**
 * Pure-Kotlin QR payload parser supporting:
 * 1. Sony proprietary camera QR codes:
 *    - Compact ZV-E10 / Alpha form: `W01:S:10E1;P:e2hDfgho;C:ZV-E10;M:7AF5057DABDB;`
 *      -> reconstructed full Wi-Fi Direct SSID: `DIRECT-10E1:ZV-E10`
 *    - Full SSID form: `W01:S:DIRECT-ab12:DSC-RX100M7;P:e2hDfgho;C:DSC-RX100M7;M:D44DA4A65459;`
 * 2. Standard Wi-Fi QR codes:
 *    `WIFI:T:WPA;S:DIRECT-ab12:ZV-E10;P:e2hDfgho;H:false;;`
 */
object SonyQrParser {

    fun parse(rawContent: String?): ParsedCameraQr? {
        val text = rawContent?.trim().orEmpty()
        if (text.isEmpty()) return null

        return when {
            text.startsWith("W01:", ignoreCase = true) -> parseSonyW01(text.substring(4))
            text.startsWith("WIFI:", ignoreCase = true) -> parseStandardWifi(text.substring(5))
            else -> null
        }
    }

    private fun parseSonyW01(body: String): ParsedCameraQr? {
        val fields = splitEscapedFields(body)
        val rawSsid = fields["S"]?.trim().orEmpty()
        val password = fields["P"]?.trim().orEmpty()
        if (rawSsid.isEmpty()) return null

        val rawModel = fields["C"]?.trim()?.takeIf { it.isNotEmpty() }
            ?: extractModelFromSsid(rawSsid)
        val fullSsid = normalizeSonyDirectSsid(rawSsid, rawModel)
        val mac = fields["M"]?.trim()?.takeIf { it.isNotEmpty() }?.let { formatMac(it) }

        return ParsedCameraQr(
            ssid = fullSsid,
            password = password,
            modelName = rawModel,
            macAddress = mac
        )
    }

    private fun parseStandardWifi(body: String): ParsedCameraQr? {
        val fields = splitEscapedFields(body)
        val ssid = fields["S"]?.trim().orEmpty()
        val password = fields["P"]?.trim().orEmpty()
        if (ssid.isEmpty()) return null

        val model = extractModelFromSsid(ssid)
        return ParsedCameraQr(
            ssid = ssid,
            password = password,
            modelName = model,
            macAddress = null
        )
    }

    /**
     * Reconstructs Sony's full Wi-Fi Direct SSID (`DIRECT-<suffix>:<model>`) when the QR `S:`
     * field only carries the 4-character identifier suffix (e.g. `10E1` + `ZV-E10` -> `DIRECT-10E1:ZV-E10`).
     */
    fun normalizeSonyDirectSsid(rawSsid: String, modelName: String?): String {
        val trimmed = rawSsid.trim()
        if (trimmed.startsWith("DIRECT-", ignoreCase = true)) {
            return trimmed
        }
        val model = modelName?.trim().orEmpty()
        return if (model.isNotEmpty()) {
            "DIRECT-$trimmed:$model"
        } else {
            "DIRECT-$trimmed"
        }
    }

    /**
     * Splits semicolon-delimited `KEY:VALUE` pairs while honoring backslash escapes (`\;`, `\:`, `\\`).
     */
    private fun splitEscapedFields(input: String): Map<String, String> {
        val result = mutableMapOf<String, String>()
        val token = StringBuilder()
        var escaped = false

        fun flushToken() {
            if (token.isEmpty()) return
            val entry = token.toString()
            token.clear()
            val colonIdx = entry.indexOf(':')
            if (colonIdx > 0) {
                val key = entry.substring(0, colonIdx).trim().uppercase()
                val value = unescapeWifiField(entry.substring(colonIdx + 1))
                result[key] = value
            }
        }

        for (ch in input) {
            if (escaped) {
                token.append('\\').append(ch)
                escaped = false
            } else if (ch == '\\') {
                escaped = true
            } else if (ch == ';') {
                flushToken()
            } else {
                token.append(ch)
            }
        }
        flushToken()
        return result
    }

    private fun unescapeWifiField(value: String): String {
        val out = StringBuilder(value.length)
        var i = 0
        while (i < value.length) {
            if (value[i] == '\\' && i + 1 < value.length) {
                out.append(value[i + 1])
                i += 2
            } else {
                out.append(value[i])
                i++
            }
        }
        return out.toString()
    }

    /** Extracts camera model name from Sony SSIDs like `DIRECT-10E1:ZV-E10` */
    fun extractModelFromSsid(ssid: String): String? {
        val idx = ssid.indexOf(':')
        if (idx in 1 until ssid.length - 1) {
            return ssid.substring(idx + 1).trim().takeIf { it.isNotEmpty() }
        }
        return null
    }

    private fun formatMac(raw: String): String {
        val clean = raw.replace(":", "").replace("-", "").uppercase()
        if (clean.length != 12) return raw
        return clean.chunked(2).joinToString(":")
    }
}
