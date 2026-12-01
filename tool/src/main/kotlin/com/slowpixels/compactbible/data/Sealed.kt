package com.slowpixels.compactbible.data

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Small secrets (keys, tokens, passwords) sealed with an AES key that never leaves the phone's keystore, so a copy of
 * the app's files is no use on its own (as the Kompakt's CompactBible has done since 1.0.9).
 *
 * - A value saved before this reads as it is ([open] passes it through) and is sealed when it's next saved, or by
 *   [migrate] at start-up, which keeps the plain copy unless the sealed one reads back the same.
 * - A sealed value that can't be opened (the phone's keystore was reset) reads as empty: signed out, never a crash.
 * - Where there's no keystore (the unit tests on the Mac), values stay as they are.
 */
object Sealed {
    private const val ALIAS = "bible-secrets"
    private const val MARK = "s1:"

    private val key: SecretKey? by lazy {
        runCatching {
            val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            (ks.getKey(ALIAS, null) as? SecretKey) ?: KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
                init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256).build())
                generateKey()
            }
        }.getOrNull()
    }

    fun isSealed(stored: String?) = stored != null && stored.startsWith(MARK)

    /** [plain] sealed for saving; empty stays empty, and with no keystore it's kept as it is. */
    fun seal(plain: String): String {
        if (plain.isEmpty()) return plain
        val k = key ?: return plain
        return runCatching {
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.ENCRYPT_MODE, k)
            val sealed = c.doFinal(plain.toByteArray(Charsets.UTF_8))
            MARK + Base64.encodeToString(c.iv, Base64.NO_WRAP) + ":" + Base64.encodeToString(sealed, Base64.NO_WRAP)
        }.getOrDefault(plain)
    }

    /** What was saved, opened: a plain value as it is, a sealed one decrypted, one that can't be opened as "". */
    fun open(stored: String?): String {
        if (stored == null) return ""
        if (!isSealed(stored)) return stored
        val k = key ?: return ""
        return runCatching {
            val parts = stored.removePrefix(MARK).split(':')
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.DECRYPT_MODE, k, GCMParameterSpec(128, Base64.decode(parts[0], Base64.NO_WRAP)))
            String(c.doFinal(Base64.decode(parts[1], Base64.NO_WRAP)), Charsets.UTF_8)
        }.getOrDefault("")
    }

    /** A plain value saved before, sealed: returns the sealed form only if it reads back the same, else null (keep it). */
    fun migrate(stored: String?): String? {
        if (stored.isNullOrEmpty() || isSealed(stored)) return null
        val sealed = seal(stored)
        return if (isSealed(sealed) && open(sealed) == stored) sealed else null
    }
}
