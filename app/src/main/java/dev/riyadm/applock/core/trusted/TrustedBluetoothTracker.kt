package dev.riyadm.applock.core.trusted

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothA2dp
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothHeadset
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.compose.runtime.Immutable
import androidx.core.content.ContextCompat
import java.lang.reflect.Method

enum class BluetoothProblem {
    /** Android 12+: "Nearby devices" access is missing. */
    PERMISSION,
    BLUETOOTH_OFF,
    /** No Bluetooth, or the phone won't say whether a connection is encrypted. */
    UNSUPPORTED
}

@Immutable
data class BluetoothStatus(
    val enabled: Boolean = false,
    val problem: BluetoothProblem? = null,
    /** Saved devices connected over an encrypted link right now. */
    val connectedAddresses: Set<String> = emptySet(),
    /** The saved device that relaxes locking, if one is connected. */
    val matchedDevice: TrustedBluetoothDevice? = null,
    /** True while locking is actually relaxed (feature on, lock service running, match). */
    val relaxed: Boolean = false,
) {
    val relaxedDeviceName: String? get() = if (relaxed) matchedDevice?.name else null
}

/** A paired device as the Bluetooth stack reports it. [encrypted] is null when it couldn't be checked. */
data class BluetoothLink(val address: String, val bonded: Boolean, val encrypted: Boolean?)

/**
 * Pure Bluetooth trust rules, kept apart from the tracker so they can be tested.
 *
 * A saved device only counts while it is still paired and connected over an encrypted link.
 * Encryption needs the pairing key, so a device that merely copies the address of a trusted one
 * isn't enough. Anyone who also has that key (taken from a car's head unit, say) still is, which
 * is why Bluetooth trust is weaker than matching a Wi-Fi router.
 */
internal object BluetoothTrust {
    private val ADDRESS = Regex("[0-9A-F]{2}(:[0-9A-F]{2}){5}")
    private val PLACEHOLDERS = setOf("00:00:00:00:00:00", "02:00:00:00:00:00")

    fun normalizeAddress(raw: String?): String? =
        raw?.trim()?.uppercase()?.takeIf { ADDRESS.matches(it) && it !in PLACEHOLDERS }

    fun securelyConnected(links: List<BluetoothLink>): Set<String> =
        links.filter { it.bonded && it.encrypted == true }.mapNotNullTo(LinkedHashSet()) { normalizeAddress(it.address) }

    fun match(saved: List<TrustedBluetoothDevice>, links: List<BluetoothLink>): TrustedBluetoothDevice? {
        val connected = securelyConnected(links)
        return saved.firstOrNull { normalizeAddress(it.address) in connected }
    }

    /** A link whose encryption couldn't be read makes the whole reading untrustworthy. */
    fun problemOf(links: List<BluetoothLink>): BluetoothProblem? =
        if (links.any { it.bonded && it.encrypted == null }) BluetoothProblem.UNSUPPORTED else null

    fun relaxes(
        enabled: Boolean,
        serviceRunning: Boolean,
        problem: BluetoothProblem?,
        matched: TrustedBluetoothDevice?,
    ): Boolean = enabled && serviceRunning && problem == null && matched != null
}

/** Thin wrappers around the Bluetooth stack. Everything that fails reports "not connected". */
internal object BluetoothLinks {
    private const val TAG = "BluetoothLinks"

    /**
     * BluetoothDevice.isEncrypted() is hidden (system API) but only needs BLUETOOTH_CONNECT;
     * the app's hidden API exemption makes it reachable. Missing means trust can't be checked.
     */
    private val isEncryptedMethod: Method? by lazy {
        try {
            BluetoothDevice::class.java.getMethod("isEncrypted")
        } catch (e: Exception) {
            Log.w(TAG, "Bluetooth encryption state isn't available", e)
            null
        }
    }

    fun hasPermission(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) ==
            PackageManager.PERMISSION_GRANTED

    fun adapter(context: Context): BluetoothAdapter? = try {
        context.getSystemService(BluetoothManager::class.java)?.adapter
    } catch (_: Exception) {
        null
    }

    @SuppressLint("MissingPermission")
    fun bonded(adapter: BluetoothAdapter): List<BluetoothDevice> = try {
        adapter.bondedDevices?.toList().orEmpty()
    } catch (e: SecurityException) {
        Log.w(TAG, "No permission to list paired devices", e)
        emptyList()
    }

    @SuppressLint("MissingPermission")
    fun isBonded(device: BluetoothDevice): Boolean = try {
        device.bondState == BluetoothDevice.BOND_BONDED
    } catch (_: SecurityException) {
        false
    }

    fun isEncrypted(device: BluetoothDevice): Boolean? = try {
        isEncryptedMethod?.invoke(device) as? Boolean
    } catch (e: Exception) {
        Log.w(TAG, "Couldn't read the encryption state", e)
        null
    }

    @SuppressLint("MissingPermission")
    fun displayName(device: BluetoothDevice): String? = try {
        val alias = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) device.alias else null
        (alias ?: device.name)?.takeIf { it.isNotBlank() }
    } catch (_: SecurityException) {
        null
    }

    @SuppressLint("MissingPermission")
    fun deviceClass(device: BluetoothDevice): Int = try {
        device.bluetoothClass?.deviceClass ?: TrustedBluetoothDevice.CLASS_UNKNOWN
    } catch (_: SecurityException) {
        TrustedBluetoothDevice.CLASS_UNKNOWN
    }

    /** For the device picker: every paired device, with whether it is connected securely now. */
    fun pairedDevices(context: Context): List<PairedDevice> {
        if (!hasPermission(context)) return emptyList()
        val adapter = adapter(context) ?: return emptyList()
        return bonded(adapter).mapNotNull { device ->
            val address = BluetoothTrust.normalizeAddress(device.address) ?: return@mapNotNull null
            PairedDevice(
                address = address,
                name = displayName(device) ?: address,
                deviceClass = deviceClass(device),
                connected = adapter.isEnabled && isEncrypted(device) == true
            )
        }.sortedWith(compareByDescending<PairedDevice> { it.connected }.thenBy { it.name.lowercase() })
    }

    /** One saved device's link, re-checked when a lock decision re-verifies trust. */
    fun stillConnected(context: Context, address: String?): Boolean {
        val normalized = BluetoothTrust.normalizeAddress(address) ?: return false
        if (!hasPermission(context)) return false
        val adapter = adapter(context) ?: return false
        return try {
            if (!adapter.isEnabled) return false
            val device = adapter.getRemoteDevice(normalized)
            isBonded(device) && isEncrypted(device) == true
        } catch (_: Exception) {
            false
        }
    }
}

@Immutable
data class PairedDevice(val address: String, val name: String, val deviceClass: Int, val connected: Boolean)

/**
 * Follows Bluetooth connections for [TrustedNetworkMonitor] while it listens. Broadcasts only
 * say that something changed; each reading asks the stack for the current state of the saved
 * devices, so a missed or reordered broadcast can't leave a stale "connected". Main thread.
 */
internal class TrustedBluetoothTracker(private val onChange: () -> Unit) {

    data class Reading(
        val problem: BluetoothProblem? = null,
        val connected: Set<String> = emptySet(),
        val matched: TrustedBluetoothDevice? = null,
    )

    private val handler = Handler(Looper.getMainLooper())
    private var receiver: BroadcastReceiver? = null
    private val recheck = Runnable { onChange() }

    /** Starts listening once "Nearby devices" access is granted; call again after it is. */
    fun start(context: Context) {
        if (receiver != null || !BluetoothLinks.hasPermission(context)) return
        val newReceiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) = onEvent()
        }
        val filter = IntentFilter().apply {
            addAction(BluetoothDevice.ACTION_ACL_CONNECTED)
            addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED)
            addAction(BluetoothDevice.ACTION_BOND_STATE_CHANGED)
            addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
            addAction(BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED)
            addAction(BluetoothHeadset.ACTION_CONNECTION_STATE_CHANGED)
        }
        try {
            // These are protected broadcasts sent by the Bluetooth process (not the system UID),
            // so the receiver has to be exported to get them. No other app can send them.
            ContextCompat.registerReceiver(context, newReceiver, filter, ContextCompat.RECEIVER_EXPORTED)
            receiver = newReceiver
        } catch (e: Exception) {
            Log.e(TAG, "Failed to watch Bluetooth connections", e)
        }
    }

    fun stop(context: Context) {
        handler.removeCallbacks(recheck)
        val current = receiver ?: return
        receiver = null
        try {
            context.unregisterReceiver(current)
        } catch (_: IllegalArgumentException) {
        }
    }

    private fun onEvent() {
        onChange()
        // Encryption is set up a moment after the link comes up, and the stack settles a moment
        // after a disconnect, so look again shortly.
        handler.removeCallbacks(recheck)
        RECHECK_DELAYS_MS.forEach { handler.postDelayed(recheck, it) }
    }

    fun read(context: Context, saved: List<TrustedBluetoothDevice>): Reading {
        if (!BluetoothLinks.hasPermission(context)) return Reading(BluetoothProblem.PERMISSION)
        val adapter = BluetoothLinks.adapter(context) ?: return Reading(BluetoothProblem.UNSUPPORTED)
        if (!adapter.isEnabled) return Reading(BluetoothProblem.BLUETOOTH_OFF)
        if (saved.isEmpty()) return Reading()
        val wanted = saved.mapTo(HashSet()) { it.address }
        val links = BluetoothLinks.bonded(adapter)
            .filter { BluetoothTrust.normalizeAddress(it.address) in wanted }
            .map { device ->
                val bonded = BluetoothLinks.isBonded(device)
                BluetoothLink(device.address, bonded, if (bonded) BluetoothLinks.isEncrypted(device) else false)
            }
        val problem = BluetoothTrust.problemOf(links)
        return Reading(
            problem = problem,
            connected = BluetoothTrust.securelyConnected(links),
            matched = if (problem == null) BluetoothTrust.match(saved, links) else null
        )
    }

    private companion object {
        const val TAG = "TrustedBluetooth"
        val RECHECK_DELAYS_MS = longArrayOf(1_500L, 4_000L, 10_000L)
    }
}
