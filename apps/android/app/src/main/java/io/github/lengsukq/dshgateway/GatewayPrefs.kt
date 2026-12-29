package io.github.lengsukq.dshgateway

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.util.Log
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Persistent connection settings and the Android Keystore-encrypted gateway cookie header. */
object GatewayPrefs {
    private const val TAG = "DshGatewayPrefs"
    private const val PREFS_NAME = "dsh_gateway_prefs"
    private const val KEY_SERVER = "server_base_url"
    private const val KEY_NOTIFICATIONS = "notifications_enabled"
    private const val KEY_NOTIFICATION_INVITATION = "notification_invitation_seen"
    private const val KEY_LAST_SEQ = "notifications_last_seq"
    private const val KEY_STATUS = "notification_status"
    private const val KEY_COOKIE_SEALED = "gateway_cookie_header_sealed"
    private const val PREFIX_LOGIN = "login:"
    private const val PREFIX_GATEWAY_ID = "gwid:"
    private const val PREFIX_GATEWAY_CRED = "gwcred:"
    private const val KEY_ALIAS = "dsh_gateway_cookie_key"
    private const val KEYSTORE = "AndroidKeyStore"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"

    private fun prefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private fun secretKey(): SecretKey {
        val store = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        (store.getEntry(KEY_ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .build(),
        )
        return generator.generateKey()
    }

    private fun seal(value: String): String? {
        return try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, secretKey())
            val body = cipher.doFinal(value.toByteArray(Charsets.UTF_8))
            Base64.encodeToString(cipher.iv, Base64.NO_WRAP) + "." + Base64.encodeToString(body, Base64.NO_WRAP)
        } catch (error: Exception) {
            Log.e(TAG, "Could not encrypt the gateway cookie", error)
            null
        }
    }

    private fun unseal(value: String): String? {
        return try {
            val pieces = value.split('.', limit = 2)
            if (pieces.size != 2) return null
            val iv = Base64.decode(pieces[0], Base64.NO_WRAP)
            val body = Base64.decode(pieces[1], Base64.NO_WRAP)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, secretKey(), GCMParameterSpec(128, iv))
            String(cipher.doFinal(body), Charsets.UTF_8)
        } catch (error: Exception) {
            Log.w(TAG, "Could not decrypt the stored gateway cookie", error)
            null
        }
    }

    fun serverBaseUrl(context: Context): String? =
        prefs(context).getString(KEY_SERVER, null)?.takeIf { it.isNotBlank() }

    fun setServerBaseUrl(context: Context, value: String?) {
        val old = serverBaseUrl(context)
        if (old == value) return
        val store = prefs(context)
        store.edit().apply {
            if (old != null) {
                val current = store.getString(KEY_COOKIE_SEALED, null)
                if (!current.isNullOrBlank()) putString("$PREFIX_LOGIN$old", current)
            }
            val next = if (value != null) store.getString("$PREFIX_LOGIN$value", null) else null
            if (!next.isNullOrBlank()) putString(KEY_COOKIE_SEALED, next)
            else remove(KEY_COOKIE_SEALED)
            if (value == null) remove(KEY_SERVER) else putString(KEY_SERVER, value)
        }.apply()
    }

    fun notificationsEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_NOTIFICATIONS, false)

    fun setNotificationsEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_NOTIFICATIONS, enabled).apply()
    }

    fun hasSeenNotificationInvitation(context: Context): Boolean =
        prefs(context).getBoolean(KEY_NOTIFICATION_INVITATION, false)

    fun markNotificationInvitationSeen(context: Context) {
        prefs(context).edit().putBoolean(KEY_NOTIFICATION_INVITATION, true).apply()
    }

    fun lastSeq(context: Context): Long =
        prefs(context).getLong(KEY_LAST_SEQ, -1L)

    fun setLastSeq(context: Context, seq: Long) {
        prefs(context).edit().putLong(KEY_LAST_SEQ, seq).apply()
    }

    fun notificationStatus(context: Context): String =
        prefs(context).getString(KEY_STATUS, "idle") ?: "idle"

    fun setNotificationStatus(context: Context, status: String) {
        prefs(context).edit().putString(KEY_STATUS, status).apply()
    }

    fun gatewayId(context: Context, base: String): String? =
        prefs(context).getString("$PREFIX_GATEWAY_ID$base", null)?.takeIf { it.isNotBlank() }

    fun setGatewayId(context: Context, base: String, id: String?) {
        if (id.isNullOrBlank()) return
        val store = prefs(context)
        val editor = store.edit().putString("$PREFIX_GATEWAY_ID$base", id)
        val existingLogin = store.getString("$PREFIX_LOGIN$base", null)
            ?: if (base == serverBaseUrl(context)) store.getString(KEY_COOKIE_SEALED, null) else null
        if (!existingLogin.isNullOrBlank()) {
            editor.putString("$PREFIX_GATEWAY_CRED$id", existingLogin)
        }
        editor.apply()
    }

    fun savedLogin(context: Context, base: String): String? {
        if (base == serverBaseUrl(context)) return cookieHeader(context)
        return prefs(context).getString("$PREFIX_LOGIN$base", null)?.let(::unseal)?.takeIf { it.isNotBlank() }
    }

    fun credentialForGateway(context: Context, gatewayId: String?): String? {
        if (gatewayId.isNullOrBlank()) return null
        return prefs(context).getString("$PREFIX_GATEWAY_CRED$gatewayId", null)
            ?.let(::unseal)
            ?.takeIf { it.isNotBlank() }
    }

    fun promoteLogin(context: Context, base: String, cookieHeader: String): Boolean {
        if (cookieHeader.isBlank()) return false
        val sealed = seal(cookieHeader) ?: return false
        val store = prefs(context)
        val gwId = gatewayId(context, base)
        store.edit().apply {
            putString("$PREFIX_LOGIN$base", sealed)
            if (base == serverBaseUrl(context)) putString(KEY_COOKIE_SEALED, sealed)
            if (gwId != null) putString("$PREFIX_GATEWAY_CRED$gwId", sealed)
        }.apply()
        return true
    }

    fun clearLogins(context: Context) {
        val store = prefs(context)
        val editor = store.edit().remove(KEY_COOKIE_SEALED)
        store.all.keys
            .filter {
                it.startsWith(PREFIX_LOGIN) ||
                    it.startsWith(PREFIX_GATEWAY_ID) ||
                    it.startsWith(PREFIX_GATEWAY_CRED)
            }
            .forEach { editor.remove(it) }
        editor.apply()
    }

    fun cookieHeader(context: Context): String? {
        val sealed = prefs(context).getString(KEY_COOKIE_SEALED, null)?.takeIf { it.isNotBlank() } ?: return null
        return unseal(sealed)?.takeIf { it.isNotBlank() }
    }

    /** Returns false when the Android Keystore could not encrypt the value. */
    fun saveCookie(context: Context, cookieHeader: String?): Boolean {
        val store = prefs(context)
        val editor = store.edit()
        val origin = serverBaseUrl(context)
        val gwId = origin?.let { gatewayId(context, it) }
        if (cookieHeader.isNullOrBlank()) {
            if (origin != null) editor.remove("$PREFIX_LOGIN$origin")
            if (gwId != null) editor.remove("$PREFIX_GATEWAY_CRED$gwId")
            editor.remove(KEY_COOKIE_SEALED)
        } else {
            val sealed = seal(cookieHeader) ?: return false
            editor.putString(KEY_COOKIE_SEALED, sealed)
            if (origin != null) editor.putString("$PREFIX_LOGIN$origin", sealed)
            if (gwId != null) editor.putString("$PREFIX_GATEWAY_CRED$gwId", sealed)
        }
        editor.apply()
        return true
    }

    fun updateCookieIfChanged(context: Context, cookieHeader: String): Boolean {
        val current = cookieHeader(context) ?: ""
        if (current == cookieHeader) return false
        return saveCookie(context, cookieHeader.ifBlank { null })
    }
}
