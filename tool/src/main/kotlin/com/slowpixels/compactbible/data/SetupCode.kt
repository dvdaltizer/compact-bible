package com.slowpixels.compactbible.data

import java.net.URLDecoder

/**
 * The QR code slowpixels.com/biblesetup makes in the reader's own browser:
 * `slowpixels-keys:v1?esv=<code>&apibible=<code>`, either code left out when its box was empty. The page and the
 * phone are the only two places the codes go.
 */
data class SetupCode(val esv: String, val api: String) {
    fun has(service: Service) = code(service).isNotEmpty()
    fun code(service: Service) = if (service == Service.ESV) esv else api

    companion object {
        const val PAGE = "slowpixels.com/biblesetup"
        private const val PREFIX = "slowpixels-keys:v1?"

        /** The codes in [text], or null if it isn't a setup code holding either. */
        fun read(text: String): SetupCode? {
            val t = text.trim()
            if (!t.startsWith(PREFIX, ignoreCase = true)) return null
            val parts = t.substring(PREFIX.length).split('&').mapNotNull { p ->
                val i = p.indexOf('=')
                if (i <= 0) null else p.substring(0, i).lowercase() to
                    runCatching { URLDecoder.decode(p.substring(i + 1), "UTF-8") }.getOrDefault("").filterNot { it.isWhitespace() }
            }.toMap()
            val code = SetupCode(parts["esv"].orEmpty(), parts["apibible"].orEmpty())
            return if (code.esv.isEmpty() && code.api.isEmpty()) null else code
        }
    }
}
