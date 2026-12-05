package com.soundcircle.net

/**
 * Credentials for the host's own hotspot, carried in the standard Wi-Fi QR
 * format (`WIFI:T:WPA;S:name;P:secret;;`). Because the format is standard,
 * a listener can scan it with SoundCircle, or with the phone's camera app to
 * join the network and then open SoundCircle.
 */
data class HotspotCredentials(
    val ssid: String,
    val password: String?,
    val security: Security = if (password == null) Security.OPEN else Security.WPA,
) {
    enum class Security(val qr: String) { OPEN("nopass"), WPA("WPA"), SAE("SAE") }

    fun toQr(): String = buildString {
        append("WIFI:T:").append(security.qr)
        append(";S:").append(escape(ssid))
        if (password != null && security != Security.OPEN) append(";P:").append(escape(password))
        append(";;")
    }

    companion object {
        private const val SPECIAL = "\\;,:\""

        private fun escape(s: String) = buildString {
            for (c in s) {
                if (c in SPECIAL) append('\\')
                append(c)
            }
        }

        /** Parses a `WIFI:` QR payload; returns null for anything else. */
        fun parse(text: String): HotspotCredentials? {
            if (!text.startsWith("WIFI:", ignoreCase = true)) return null
            val fields = HashMap<String, String>()
            val body = text.substring(5)
            var i = 0
            while (i < body.length) {
                val colon = body.indexOf(':', i)
                if (colon < 0) break
                val key = body.substring(i, colon).uppercase()
                val value = StringBuilder()
                var j = colon + 1
                while (j < body.length && body[j] != ';') {
                    if (body[j] == '\\' && j + 1 < body.length) j++
                    value.append(body[j])
                    j++
                }
                if (key.isNotEmpty()) fields[key] = value.toString()
                i = j + 1
                if (i < body.length && body[i] == ';') break // ";;" terminator
            }
            val ssid = fields["S"]?.takeIf { it.isNotEmpty() } ?: return null
            val type = fields["T"]?.uppercase().orEmpty()
            val password = fields["P"]?.takeIf { it.isNotEmpty() }
            val security = when {
                type == "NOPASS" || password == null -> Security.OPEN
                type == "SAE" -> Security.SAE
                else -> Security.WPA
            }
            return HotspotCredentials(ssid, if (security == Security.OPEN) null else password, security)
        }
    }
}
