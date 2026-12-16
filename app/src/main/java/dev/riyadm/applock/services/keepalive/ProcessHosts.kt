package dev.riyadm.applock.services.keepalive

import android.os.Handler
import android.os.Looper
import java.util.concurrent.CopyOnWriteArraySet

/**
 * What keeps this process alive right now besides a foreground service of its own. While there is
 * at least one, the lock services don't need to be foreground services (see [KeepAlivePolicy]).
 */
internal object ProcessHosts {
    enum class Host {
        /** The system has the accessibility service bound. */
        ACCESSIBILITY,

        /** The system has the notification listener bound. */
        NOTIFICATION_LISTENER,

        /** The root helper holds [KeepAliveProvider]; ends with the helper. */
        ROOT,

        /** [KeepAliveProvider] is held through Shizuku; lasts as long as the process. */
        SHIZUKU,
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val listeners = CopyOnWriteArraySet<() -> Unit>()
    private val notifyListeners = Runnable { listeners.forEach { it() } }

    @Volatile
    var active: Set<Host> = emptySet()
        private set

    /** Counts the changes, to tell a host that came back from one that never left. */
    @Volatile
    var generation = 0
        private set

    /** Safe to call from any thread. */
    @Synchronized
    fun set(host: Host, isActive: Boolean) {
        val updated = if (isActive) active + host else active - host
        if (updated == active) return
        active = updated
        generation++
        notifyChanged()
    }

    /** Something else that matters to the lock services changed, like the device admin. */
    fun notifyChanged() {
        mainHandler.removeCallbacks(notifyListeners)
        mainHandler.post(notifyListeners)
    }

    /** [listener] runs on the main thread. */
    fun addListener(listener: () -> Unit) {
        listeners.add(listener)
    }

    fun removeListener(listener: () -> Unit) {
        listeners.remove(listener)
    }
}
