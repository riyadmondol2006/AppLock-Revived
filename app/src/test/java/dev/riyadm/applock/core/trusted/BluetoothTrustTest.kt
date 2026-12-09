package dev.riyadm.applock.core.trusted

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class BluetoothTrustTest {

    private val car = TrustedBluetoothDevice("AA:BB:CC:DD:EE:01", "Car", TrustedBluetoothDevice.CLASS_UNKNOWN, 0L)
    private val watch = TrustedBluetoothDevice("AA:BB:CC:DD:EE:02", "Watch", TrustedBluetoothDevice.CLASS_UNKNOWN, 0L)

    private fun link(address: String, bonded: Boolean = true, encrypted: Boolean? = true) =
        BluetoothLink(address, bonded, encrypted)

    @Test
    fun addressesAreNormalizedAndPlaceholdersRejected() {
        assertThat(BluetoothTrust.normalizeAddress(" aa:bb:cc:dd:ee:0f ")).isEqualTo("AA:BB:CC:DD:EE:0F")
        assertThat(BluetoothTrust.normalizeAddress("02:00:00:00:00:00")).isNull()
        assertThat(BluetoothTrust.normalizeAddress("00:00:00:00:00:00")).isNull()
        assertThat(BluetoothTrust.normalizeAddress("AA:BB:CC:DD:EE")).isNull()
        assertThat(BluetoothTrust.normalizeAddress("AA-BB-CC-DD-EE-FF")).isNull()
        assertThat(BluetoothTrust.normalizeAddress(null)).isNull()
    }

    @Test
    fun aPairedDeviceOnAnEncryptedLinkIsTrusted() {
        val matched = BluetoothTrust.match(listOf(car), listOf(link("aa:bb:cc:dd:ee:01")))
        assertThat(matched).isEqualTo(car)
    }

    @Test
    fun anUnencryptedLinkIsNotEnough() {
        // Someone copying the car's address can connect, but can't encrypt without the pairing key.
        assertThat(BluetoothTrust.match(listOf(car), listOf(link(car.address, encrypted = false)))).isNull()
    }

    @Test
    fun aDeviceThatIsNoLongerPairedIsNotTrusted() {
        assertThat(BluetoothTrust.match(listOf(car), listOf(link(car.address, bonded = false)))).isNull()
    }

    @Test
    fun otherDevicesDontCount() {
        assertThat(BluetoothTrust.match(listOf(car), listOf(link(watch.address)))).isNull()
        assertThat(BluetoothTrust.match(emptyList(), listOf(link(car.address)))).isNull()
        assertThat(BluetoothTrust.match(listOf(car, watch), listOf(link(watch.address)))).isEqualTo(watch)
    }

    @Test
    fun anUnreadableEncryptionStateIsAProblem() {
        val links = listOf(link(car.address, encrypted = null))
        assertThat(BluetoothTrust.problemOf(links)).isEqualTo(BluetoothProblem.UNSUPPORTED)
        assertThat(BluetoothTrust.match(listOf(car), links)).isNull()
        assertThat(BluetoothTrust.problemOf(listOf(link(car.address, bonded = false, encrypted = null)))).isNull()
    }

    @Test
    fun relaxingNeedsTheFeatureALockServiceNoProblemAndAMatch() {
        assertThat(BluetoothTrust.relaxes(enabled = true, serviceRunning = true, problem = null, matched = car)).isTrue()
        assertThat(BluetoothTrust.relaxes(enabled = false, serviceRunning = true, problem = null, matched = car)).isFalse()
        assertThat(BluetoothTrust.relaxes(enabled = true, serviceRunning = false, problem = null, matched = car)).isFalse()
        assertThat(
            BluetoothTrust.relaxes(enabled = true, serviceRunning = true, problem = BluetoothProblem.BLUETOOTH_OFF, matched = car)
        ).isFalse()
        assertThat(BluetoothTrust.relaxes(enabled = true, serviceRunning = true, problem = null, matched = null)).isFalse()
    }

    @Test
    fun devicesAreStoredOncePerAddressAndCorruptDataTrustsNothing() {
        val settings = TrustedBluetoothSettings(RuntimeEnvironment.getApplication())
        assertThat(settings.isEnabled()).isFalse()
        settings.addDevice(car.copy(address = "aa:bb:cc:dd:ee:01"))
        settings.addDevice(car.copy(name = "My car"))
        settings.addDevice(watch)
        assertThat(settings.getDevices().map { it.address }).containsExactly(car.address, watch.address)
        assertThat(settings.getDevices().first { it.address == car.address }.name).isEqualTo("My car")
        settings.removeDevice("aa:bb:cc:dd:ee:02")
        assertThat(settings.getDevices().map { it.address }).containsExactly(car.address)

        RuntimeEnvironment.getApplication()
            .getSharedPreferences("app_lock_settings", 0)
            .edit().putString(TrustedBluetoothSettings.KEY_DEVICES, "{broken").commit()
        assertThat(settings.getDevices()).isEmpty()
    }
}
