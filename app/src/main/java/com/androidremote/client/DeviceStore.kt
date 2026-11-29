package com.androidremote.client

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** [unlock] is "P:<cells>" for a pattern or "N:<digits>" for a PIN, or empty. Stays on this phone. */
data class SavedDevice(
    val name: String, val host: String, val port: Int, val password: String, val unlock: String = "",
) {
    val key: String get() = "$host:$port"
}

/** Devices the user has connected to, kept in app-private storage. */
class DeviceStore(context: Context) {
    private val prefs = context.getSharedPreferences("devices", Context.MODE_PRIVATE)

    fun all(): List<SavedDevice> {
        val arr = JSONArray(prefs.getString("list", "[]"))
        return (0 until arr.length()).map {
            val o = arr.getJSONObject(it)
            SavedDevice(o.getString("name"), o.getString("host"), o.getInt("port"), o.optString("password"), o.optString("unlock"))
        }
    }

    fun find(host: String, port: Int) = all().firstOrNull { it.host == host && it.port == port }

    fun save(device: SavedDevice, replacing: SavedDevice? = null) {
        val list = all().filter { it.key != device.key && it.key != replacing?.key } + device
        write(list)
    }

    fun remove(device: SavedDevice) = write(all().filter { it.key != device.key })

    private fun write(list: List<SavedDevice>) {
        val arr = JSONArray()
        list.sortedBy { it.name.lowercase() }.forEach {
            arr.put(JSONObject().put("name", it.name).put("host", it.host).put("port", it.port).put("password", it.password).put("unlock", it.unlock))
        }
        prefs.edit().putString("list", arr.toString()).apply()
    }
}
