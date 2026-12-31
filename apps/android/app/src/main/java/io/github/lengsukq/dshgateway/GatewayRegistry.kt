package io.github.lengsukq.dshgateway

import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

data class GatewayDevice(val id: String, val name: String, val base: String)

/** The selected device stays selected underneath an uncommitted login. */
internal data class GatewayRegistry(
    val devices: List<GatewayDevice> = emptyList(),
    val selected: String? = null,
    val pending: GatewayDevice? = null,
) {
    val active: GatewayDevice? get() = pending ?: devices.find { it.id == selected }

    fun lookup(id: String?): GatewayDevice? = when (id) {
        null -> active
        pending?.id -> pending
        else -> devices.find { it.id == id }
    }

    fun begin(base: String): GatewayRegistry = copy(
        pending = GatewayDevice(UUID.randomUUID().toString(), base.substringAfter("://"), base),
    )

    fun finish(): GatewayRegistry {
        val added = pending ?: return this
        devices.find { it.base == added.base }?.let { return GatewayRegistry(devices, it.id) }
        return GatewayRegistry(devices + added, added.id)
    }

    fun select(id: String): GatewayRegistry? =
        if (devices.any { it.id == id }) GatewayRegistry(devices, id) else null

    fun remove(id: String): GatewayRegistry {
        val remaining = devices.filterNot { it.id == id }
        return GatewayRegistry(
            remaining,
            if (selected == id) remaining.firstOrNull()?.id else selected,
            pending?.takeUnless { it.id == id },
        )
    }

    fun replace(device: GatewayDevice): GatewayRegistry = if (pending?.id == device.id) {
        copy(pending = device)
    } else {
        copy(devices = devices.map { if (it.id == device.id) device else it })
    }

    fun encode(): String = JSONObject().apply {
        put("devices", JSONArray(devices.map { it.toJson() }))
        put("selected", selected)
        put("pending", pending?.toJson())
    }.toString()

    private fun GatewayDevice.toJson() = JSONObject().put("id", id).put("name", name).put("base", base)

    companion object {
        fun decode(raw: String): GatewayRegistry {
            val root = JSONObject(raw)
            val rows = root.getJSONArray("devices")
            return GatewayRegistry(
                List(rows.length()) { rows.getJSONObject(it).toDevice() },
                root.optString("selected").ifBlank { null },
                root.optJSONObject("pending")?.toDevice(),
            )
        }

        private fun JSONObject.toDevice() = GatewayDevice(getString("id"), getString("name"), getString("base"))
    }
}

/** An unknown gateway ID never proves that two legacy origins belong together. */
internal fun legacyBases(base: String, ids: Map<String, String>): Set<String> {
    val id = ids[base]?.takeIf { it.isNotBlank() } ?: return setOf(base)
    return ids.filterValues { it == id }.keys
}
