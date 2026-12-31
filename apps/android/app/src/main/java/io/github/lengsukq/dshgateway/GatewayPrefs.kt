package io.github.lengsukq.dshgateway

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.util.Log
import androidx.core.content.edit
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

    const val WORKBENCH_CACHE = "gateway_workbench_cache"
    private const val REGISTRY = "device_registry"
    private const val ADDRESSES = "gateway_addresses"
    private var state: GatewayRegistry? = null

    fun workbenchCacheKey(id: String) = "device:$id"

    private fun Context.store(name: String) = applicationContext.getSharedPreferences(name, Context.MODE_PRIVATE)

    private fun save(context: Context, next: GatewayRegistry) {
        context.store(PREFS_NAME).edit { putString(REGISTRY, next.encode()) }
        state = next
    }

    @Synchronized
    private fun registry(context: Context): GatewayRegistry {
        state?.let { return it }
        val raw = context.store(PREFS_NAME).getString(REGISTRY, null)
        val loaded = raw?.let { GatewayRegistry.decode(it) } ?: migrate(context)
        // An abandoned WebView cannot complete login after process death.
        loaded.pending?.let { erase(context, it.id) }
        val ready = loaded.copy(pending = null)
        if (ready != loaded) save(context, ready) else state = ready
        return ready
    }

    private fun migrate(context: Context): GatewayRegistry {
        val old = context.store(PREFS_NAME)
        val base = old.getString(KEY_SERVER, null)?.let(GatewayUrl::normalizeBase)
        if (base == null) {
            context.store(WORKBENCH_CACHE).edit { clear() }
            context.store(ADDRESSES).edit { clear() }
            return GatewayRegistry().also { save(context, it) }
        }
        val next = GatewayRegistry().begin(base).finish()
        val id = checkNotNull(next.selected)
        val ids = old.all.filterKeys { it.startsWith(PREFIX_GATEWAY_ID) }
            .mapKeys { it.key.removePrefix(PREFIX_GATEWAY_ID) }.mapValues { it.value.toString() }
        val origins = legacyBases(base, ids)
        val keys = mutableSetOf(KEY_NOTIFICATIONS, KEY_LAST_SEQ, KEY_STATUS, KEY_COOKIE_SEALED, KEY_NOTIFICATION_INVITATION)
        for (origin in origins) {
            keys.add("$PREFIX_LOGIN$origin")
            keys.add("$PREFIX_GATEWAY_ID$origin")
        }
        ids[base]?.let { keys.add("$PREFIX_GATEWAY_CRED$it") }
        // Copy sealed values unchanged; unknown legacy logins remain quarantined in the old store.
        context.store("$PREFS_NAME:$id").edit {
            old.all.filterKeys { it in keys && it != KEY_COOKIE_SEALED }.forEach { (key, value) ->
                when (value) {
                    is String -> putString(key, value)
                    is Boolean -> putBoolean(key, value)
                    is Long -> putLong(key, value)
                }
            }
            old.getString(KEY_COOKIE_SEALED, null)?.let { putString("$PREFIX_LOGIN$base", it) }
        }
        val routes = context.store(ADDRESSES)
        context.store("$ADDRESSES:$id").edit {
            putBoolean("automatic", routes.getBoolean("automatic", false))
            for (origin in origins) {
                putString("verified:$origin", routes.getString("verified:$origin", null))
                putString(origin, routes.getString(origin, null))
            }
        }
        val cache = context.store(WORKBENCH_CACHE)
        val workbench = cache.getString(base, null)
        cache.edit {
            clear()
            putString(workbenchCacheKey(id), workbench)
        }
        old.edit {
            keys.forEach { remove(it) }
            remove(KEY_SERVER)
            putString(REGISTRY, next.encode())
        }
        routes.edit { clear() }
        return next
    }

    private fun prefs(context: Context, deviceId: String? = null): SharedPreferences? =
        registry(context).lookup(deviceId)?.let { context.store("$PREFS_NAME:${it.id}") }

    internal fun addresses(context: Context): SharedPreferences = context.store("$ADDRESSES:${activeId(context)}")

    fun devices(context: Context): List<GatewayDevice> = registry(context).devices
    fun activeId(context: Context): String? = registry(context).active?.id
    fun isAdding(context: Context): Boolean = registry(context).pending != null

    fun bases(context: Context, id: String): Set<String> {
        val base = serverBaseUrl(context, id) ?: return emptySet()
        val keys = prefs(context, id)?.all?.keys.orEmpty()
        val routeStore = context.store("$ADDRESSES:$id")
        return buildSet {
            add(base)
            for (key in keys) {
                if (key.startsWith(PREFIX_LOGIN)) add(key.removePrefix(PREFIX_LOGIN))
                if (key.startsWith(PREFIX_GATEWAY_ID)) add(key.removePrefix(PREFIX_GATEWAY_ID))
            }
            for (key in routeStore.all.keys) {
                when {
                    key.startsWith("verified:") -> add(key.removePrefix("verified:"))
                    key.startsWith("http://") || key.startsWith("https://") -> add(key)
                }
            }
            routeStore.getString(LATEST_ROUTES_KEY, null)?.let { routes ->
                runCatching { parseAddresses(routes).keys }.getOrNull()?.let { addAll(it) }
            }
        }
    }

    @Synchronized
    fun select(context: Context, id: String): Boolean {
        val current = registry(context)
        val next = current.select(id) ?: return false
        current.pending?.let { erase(context, it.id) }
        save(context, next)
        return true
    }

    @Synchronized
    fun rename(context: Context, id: String, name: String) {
        val current = registry(context)
        val device = current.lookup(id) ?: return
        val label = name.trim().take(40).ifBlank { device.base.substringAfter("://") }
        save(context, current.replace(device.copy(name = label)))
    }

    private fun erase(context: Context, id: String) {
        context.store("$PREFS_NAME:$id").edit { clear() }
        context.store("$ADDRESSES:$id").edit { clear() }
        context.store(WORKBENCH_CACHE).edit { remove(workbenchCacheKey(id)) }
        context.store("workbench_layout").edit { remove("filter:$id") }
    }

    @Synchronized
    fun remove(context: Context, id: String) {
        val current = registry(context)
        if (current.lookup(id) == null) return
        erase(context, id)
        save(context, current.remove(id))
    }

    @Synchronized
    fun beginAdd(context: Context, base: String) {
        val normalized = requireNotNull(GatewayUrl.normalizeBase(base))
        cancelAdd(context)
        save(context, registry(context).begin(normalized))
    }

    @Synchronized
    fun cancelAdd(context: Context) {
        registry(context).pending?.let { remove(context, it.id) }
    }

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

    fun serverBaseUrl(context: Context, deviceId: String? = null): String? = registry(context).lookup(deviceId)?.base

    @Synchronized
    fun setServerBaseUrl(context: Context, value: String?) {
        val current = registry(context)
        val active = current.active
        if (value == null) {
            if (current.pending != null) cancelAdd(context) else save(context, current.copy(selected = null))
            return
        }
        if (active == null) return beginAdd(context, value)
        val base = GatewayUrl.normalizeBase(value) ?: return
        if (active.base == base) return
        save(context, current.replace(active.copy(base = base)))
    }

    fun notificationsEnabled(context: Context, deviceId: String? = null): Boolean =
        prefs(context, deviceId)?.getBoolean(KEY_NOTIFICATIONS, false) == true

    @Synchronized
    fun setNotificationsEnabled(context: Context, enabled: Boolean, deviceId: String? = null) {
        prefs(context, deviceId)?.edit { putBoolean(KEY_NOTIFICATIONS, enabled) }
    }

    fun hasSeenNotificationInvitation(context: Context): Boolean =
        prefs(context)?.getBoolean(KEY_NOTIFICATION_INVITATION, false) == true

    fun markNotificationInvitationSeen(context: Context) {
        prefs(context)?.edit { putBoolean(KEY_NOTIFICATION_INVITATION, true) }
    }

    fun lastSeq(context: Context, deviceId: String? = null): Long =
        prefs(context, deviceId)?.getLong(KEY_LAST_SEQ, -1L) ?: -1L

    @Synchronized
    fun setLastSeq(context: Context, seq: Long, deviceId: String? = null) {
        prefs(context, deviceId)?.edit { putLong(KEY_LAST_SEQ, seq) }
    }

    fun notificationStatus(context: Context, deviceId: String? = null): String =
        prefs(context, deviceId)?.getString(KEY_STATUS, null) ?: "idle"

    @Synchronized
    fun setNotificationStatus(context: Context, status: String, deviceId: String? = null) {
        prefs(context, deviceId)?.edit { putString(KEY_STATUS, status) }
    }

    fun gatewayId(context: Context, base: String): String? =
        prefs(context)?.getString("$PREFIX_GATEWAY_ID$base", null)?.takeIf { it.isNotBlank() }

    fun setGatewayId(context: Context, base: String, id: String?) {
        if (id.isNullOrBlank()) return
        val store = prefs(context) ?: return
        val editor = store.edit().putString("$PREFIX_GATEWAY_ID$base", id)
        // A cached alias may still have a revoked credential from a previous login.
        if (base == serverBaseUrl(context)) {
            store.getString("$PREFIX_LOGIN$base", null)?.let { editor.putString("$PREFIX_GATEWAY_CRED$id", it) }
        }
        editor.apply()
    }

    fun savedLogin(context: Context, base: String): String? {
        return prefs(context)?.getString("$PREFIX_LOGIN$base", null)?.let(::unseal)?.takeIf { it.isNotBlank() }
    }

    fun credentialForGateway(context: Context, gatewayId: String?): String? {
        if (gatewayId.isNullOrBlank()) return null
        return prefs(context)?.getString("$PREFIX_GATEWAY_CRED$gatewayId", null)
            ?.let(::unseal)
            ?.takeIf { it.isNotBlank() }
    }

    fun promoteLogin(context: Context, base: String, cookieHeader: String): Boolean {
        if (cookieHeader.isBlank()) return false
        val sealed = seal(cookieHeader) ?: return false
        val store = prefs(context) ?: return false
        val gwId = gatewayId(context, base)
        store.edit().apply {
            putString("$PREFIX_LOGIN$base", sealed)
            if (gwId != null) putString("$PREFIX_GATEWAY_CRED$gwId", sealed)
        }.apply()
        return true
    }

    fun clearLogins(context: Context) {
        val store = prefs(context) ?: return
        val editor = store.edit()
        store.all.keys
            .filter {
                it.startsWith(PREFIX_LOGIN) ||
                    it.startsWith(PREFIX_GATEWAY_ID) ||
                    it.startsWith(PREFIX_GATEWAY_CRED)
            }
            .forEach { editor.remove(it) }
        editor.apply()
    }

    fun cookieHeader(context: Context, deviceId: String? = null): String? {
        val device = registry(context).lookup(deviceId) ?: return null
        val sealed = prefs(context, device.id)?.getString("$PREFIX_LOGIN${device.base}", null) ?: return null
        return unseal(sealed)?.takeIf { it.isNotBlank() }
    }

    /** Returns false when the Android Keystore could not encrypt the value. */
    @Synchronized
    fun saveCookie(context: Context, cookieHeader: String?): Boolean {
        val current = registry(context)
        val sealed = if (cookieHeader.isNullOrBlank()) null else seal(cookieHeader) ?: return false
        val next = if (sealed == null) current else current.finish()
        val device = next.active ?: return false
        val store = prefs(context, device.id) ?: return false
        val gwId = store.getString("$PREFIX_GATEWAY_ID${device.base}", null)
        store.edit {
            putString("$PREFIX_LOGIN${device.base}", sealed)
            if (gwId != null) putString("$PREFIX_GATEWAY_CRED$gwId", sealed)
        }
        if (next != current) {
            current.pending?.takeIf { it.id != device.id }?.let { erase(context, it.id) }
            save(context, next)
        }
        return true
    }

    fun updateCookieIfChanged(context: Context, cookieHeader: String): Boolean {
        val current = cookieHeader(context) ?: ""
        if (current == cookieHeader) return false
        return saveCookie(context, cookieHeader.ifBlank { null })
    }
}
