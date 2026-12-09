package dev.riyadm.applock.core.trusted

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.Immutable
import androidx.core.content.edit
import org.json.JSONArray
import org.json.JSONObject

/**
 * A paired Bluetooth device the user trusts, such as a car or a watch. [address] is the
 * device's identity address in upper case; [name] is what it was called when it was added and
 * [deviceClass] its BluetoothClass device class (or [CLASS_UNKNOWN]), only used for display.
 */
@Immutable
data class TrustedBluetoothDevice(
    val address: String,
    val name: String,
    val deviceClass: Int,
    val addedAt: Long,
) {
    companion object {
        const val CLASS_UNKNOWN = -1
    }
}

/**
 * Trusted Bluetooth settings, kept in the shared "app_lock_settings" file. None of these keys
 * are in the backup allow-list, so a restored backup can never enable trust on its own, the
 * same as trusted Wi-Fi.
 */
class TrustedBluetoothSettings(context: Context) {
    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun isEnabled(): Boolean = prefs.getBoolean(KEY_ENABLED, false)

    fun setEnabled(enabled: Boolean) = prefs.edit(commit = true) { putBoolean(KEY_ENABLED, enabled) }

    fun getDevices(): List<TrustedBluetoothDevice> {
        val raw = prefs.getString(KEY_DEVICES, null) ?: return emptyList()
        return try {
            val array = JSONArray(raw)
            (0 until array.length()).mapNotNull { index ->
                val item = array.optJSONObject(index) ?: return@mapNotNull null
                val address = BluetoothTrust.normalizeAddress(item.optString(FIELD_ADDRESS))
                    ?: return@mapNotNull null
                TrustedBluetoothDevice(
                    address = address,
                    name = item.optString(FIELD_NAME).ifBlank { address },
                    deviceClass = item.optInt(FIELD_CLASS, TrustedBluetoothDevice.CLASS_UNKNOWN),
                    addedAt = item.optLong(FIELD_ADDED, 0L)
                )
            }.distinctBy { it.address }
        } catch (_: Exception) {
            // Corrupt data trusts nothing.
            emptyList()
        }
    }

    fun addDevice(device: TrustedBluetoothDevice) {
        val address = BluetoothTrust.normalizeAddress(device.address) ?: return
        save(getDevices().filterNot { it.address == address } + device.copy(address = address))
    }

    fun removeDevice(address: String) {
        val normalized = BluetoothTrust.normalizeAddress(address) ?: return
        save(getDevices().filterNot { it.address == normalized })
    }

    private fun save(devices: List<TrustedBluetoothDevice>) {
        val array = JSONArray()
        devices.forEach {
            array.put(
                JSONObject()
                    .put(FIELD_ADDRESS, it.address)
                    .put(FIELD_NAME, it.name)
                    .put(FIELD_CLASS, it.deviceClass)
                    .put(FIELD_ADDED, it.addedAt)
            )
        }
        prefs.edit(commit = true) { putString(KEY_DEVICES, array.toString()) }
    }

    companion object {
        private const val PREFS_NAME = "app_lock_settings"
        const val KEY_ENABLED = "trusted_bluetooth_enabled"
        const val KEY_DEVICES = "trusted_bluetooth_devices"

        /** Changes to these keys make the monitor look at the connections again. */
        val WATCHED_KEYS = setOf(KEY_ENABLED, KEY_DEVICES)

        private const val FIELD_ADDRESS = "address"
        private const val FIELD_NAME = "name"
        private const val FIELD_CLASS = "class"
        private const val FIELD_ADDED = "added"
    }
}
