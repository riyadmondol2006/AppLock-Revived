package dev.riyadm.applock.core.schedule

import android.content.Context
import android.content.pm.PackageManager
import android.provider.Settings
import androidx.core.content.edit
import dev.riyadm.applock.core.pause.PauseClock
import dev.riyadm.applock.core.pause.ProtectionPause
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.math.abs

/**
 * The time profile schedules run on. It is the phone's time, minus what was changed by hand:
 * otherwise anyone holding the unlocked phone could set the clock to the hours of a profile that
 * locks fewer apps.
 *
 * A change made by the phone itself (automatic time or time zone is on, and was at the last look)
 * counts at once. One made by hand counts from the moment the owner unlocks App Lock
 * ([ScheduleProfileSwitcher.trustClock]); until then schedules go on as if it hadn't happened. Free
 * of Android state so the rules can be unit-tested.
 *
 * @param baseMs wall clock minus elapsed clock at the last look; it only changes when the wall
 *   clock is set
 * @param bootCount the boot [baseMs] belongs to; the elapsed clock restarts with every boot
 * @param offsetMs how far the wall clock was moved by hand
 * @param zoneId the time zone schedules use
 * @param seenZoneId the phone's time zone at the last look
 * @param seenAutoTime whether automatic time was on at the last look
 * @param seenAutoZone whether automatic time zone was on at the last look
 */
internal data class ScheduleClock(
    val baseMs: Long,
    val bootCount: Int,
    val offsetMs: Long,
    val zoneId: String,
    val seenZoneId: String,
    val seenAutoTime: Boolean,
    val seenAutoZone: Boolean,
) {
    /** What is left to trust after looking at the phone's clock again. */
    fun look(now: PauseClock, phoneZoneId: String, autoTime: Boolean, autoZone: Boolean): ScheduleClock {
        val base = now.wallMs - now.elapsedMs
        // Nobody can set the clock while the phone is off, so after a boot the offset still holds.
        val jump = if (bootCount == now.bootCount) base - baseMs else 0L
        // The settings count only if they were on at the last look too. Otherwise a change made by
        // hand would pass for one of the phone's when they are switched on right after it.
        val timeByPhone = autoTime && seenAutoTime
        val zoneByPhone = autoZone && seenAutoZone
        val offset = when {
            // Only a real correction counts as one. Turning automatic time on without a network
            // changes nothing, and must not make a time that was set by hand look right.
            timeByPhone && abs(jump) > MIN_CORRECTION_MS -> 0L
            else -> offsetMs + jump
        }
        val zone = if (phoneZoneId != seenZoneId && zoneByPhone) phoneZoneId else zoneId
        return ScheduleClock(base, now.bootCount, offset, zone, phoneZoneId, autoTime, autoZone)
    }

    /** The phone's time [wallMs] as schedules see it. */
    fun toScheduleMs(wallMs: Long): Long = wallMs - offsetMs

    /** When the phone's clock will show the schedule time [scheduleMs], for an alarm. */
    fun toWallMs(scheduleMs: Long): Long = scheduleMs + offsetMs

    fun at(scheduleMs: Long): ZonedDateTime = ZonedDateTime.ofInstant(Instant.ofEpochMilli(scheduleMs), zone())

    private fun zone(): ZoneId = runCatching { ZoneId.of(zoneId) }.getOrElse { ZoneId.systemDefault() }

    /** Whether [other] says the same, apart from the time it takes to read two clocks. */
    fun isSameAs(other: ScheduleClock?): Boolean = other != null &&
            abs(baseMs - other.baseMs) < NOISE_MS &&
            copy(baseMs = 0L, offsetMs = 0L) == other.copy(baseMs = 0L, offsetMs = 0L)

    companion object {
        private const val MIN_CORRECTION_MS = 2_000L
        private const val NOISE_MS = 500L

        /** Takes the phone's clock as it is. */
        fun trusting(now: PauseClock, phoneZoneId: String, autoTime: Boolean, autoZone: Boolean): ScheduleClock =
            ScheduleClock(
                baseMs = now.wallMs - now.elapsedMs,
                bootCount = now.bootCount,
                offsetMs = 0L,
                zoneId = phoneZoneId,
                seenZoneId = phoneZoneId,
                seenAutoTime = autoTime,
                seenAutoZone = autoZone
            )
    }
}

/** Keeps the [ScheduleClock] next to the schedules. Safe to use from any thread. */
internal class ScheduleClockStore(private val context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    /** Looks at the phone's clock, remembers what was found and returns it. */
    fun look(): ScheduleClock = synchronized(lock) {
        val stored = read()
        val current = stored?.look(
            now = ProtectionPause.clock(context),
            phoneZoneId = ZoneId.systemDefault().id,
            autoTime = isTimeAutomatic(),
            autoZone = isZoneAutomatic()
        ) ?: phoneClock()
        // A tiny difference is left for the next look, so small steps can't add up unnoticed.
        if (stored != null && current.isSameAs(stored)) return@synchronized stored
        write(current)
        current
    }

    /** The owner is here: whatever the clock shows is right. */
    fun trust() = synchronized(lock) { write(phoneClock()) }

    /** The time schedules run on, in milliseconds like `System.currentTimeMillis()`. */
    fun nowMs(): Long = look().toScheduleMs(System.currentTimeMillis())

    private fun phoneClock(): ScheduleClock = ScheduleClock.trusting(
        now = ProtectionPause.clock(context),
        phoneZoneId = ZoneId.systemDefault().id,
        autoTime = isTimeAutomatic(),
        autoZone = isZoneAutomatic()
    )

    private fun isTimeAutomatic(): Boolean = isOn(Settings.Global.AUTO_TIME)

    /**
     * Without telephony the setting says nothing: it is on from the factory while the time zone is
     * picked by hand, and the system settings don't even show it.
     */
    private fun isZoneAutomatic(): Boolean = isOn(Settings.Global.AUTO_TIME_ZONE) &&
            context.packageManager.hasSystemFeature(PackageManager.FEATURE_TELEPHONY)

    private fun isOn(setting: String): Boolean = try {
        Settings.Global.getInt(context.contentResolver, setting, 0) != 0
    } catch (_: Exception) {
        false
    }

    private fun read(): ScheduleClock? = try {
        val zone = prefs.getString(KEY_ZONE, null)
        val seenZone = prefs.getString(KEY_SEEN_ZONE, null)
        if (zone == null || seenZone == null || !prefs.contains(KEY_BASE)) {
            null
        } else {
            ScheduleClock(
                baseMs = prefs.getLong(KEY_BASE, 0L),
                bootCount = prefs.getInt(KEY_BOOT, -1),
                offsetMs = prefs.getLong(KEY_OFFSET, 0L),
                zoneId = zone,
                seenZoneId = seenZone,
                seenAutoTime = prefs.getBoolean(KEY_SEEN_AUTO_TIME, false),
                seenAutoZone = prefs.getBoolean(KEY_SEEN_AUTO_ZONE, false)
            )
        }
    } catch (_: ClassCastException) {
        null
    }

    private fun write(clock: ScheduleClock) = prefs.edit(commit = true) {
        putLong(KEY_BASE, clock.baseMs)
        putInt(KEY_BOOT, clock.bootCount)
        putLong(KEY_OFFSET, clock.offsetMs)
        putString(KEY_ZONE, clock.zoneId)
        putString(KEY_SEEN_ZONE, clock.seenZoneId)
        putBoolean(KEY_SEEN_AUTO_TIME, clock.seenAutoTime)
        putBoolean(KEY_SEEN_AUTO_ZONE, clock.seenAutoZone)
    }

    private companion object {
        /** Shared by all instances: a look reads, compares and writes, and must not lose another one. */
        val lock = Any()

        /** Its own file: it is written when the clock changes, and has no place in a backup. */
        const val PREFS_NAME = "profile_schedule_clock"
        const val KEY_BASE = "base"
        const val KEY_BOOT = "boot"
        const val KEY_OFFSET = "offset"
        const val KEY_ZONE = "zone"
        const val KEY_SEEN_ZONE = "seen_zone"
        const val KEY_SEEN_AUTO_TIME = "seen_auto_time"
        const val KEY_SEEN_AUTO_ZONE = "seen_auto_zone"
    }
}
