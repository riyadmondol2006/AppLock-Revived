package dev.riyadm.applock.services.recents

import android.accessibilityservice.AccessibilityService
import android.annotation.SuppressLint
import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.drawable.Drawable
import android.os.Build
import android.util.Log
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Toast
import androidx.core.content.ContextCompat
import dev.riyadm.applock.R

/**
 * The opaque covers drawn over the previews of locked apps on the Recents screen. Touches pass
 * through, so cards can still be scrolled, opened (which asks for authentication) and dismissed.
 * A second, invisible window blocks the launcher's "Screenshot" and "Select" buttons while they
 * act on a covered preview. Main thread only.
 */
internal class RecentsCover(private val service: AccessibilityService) {

    private val windowManager = service.getSystemService(WindowManager::class.java)
    private var coverView: CoverView? = null
    private var blockerView: View? = null
    private var blockerBounds: CardRect? = null

    /** Puts the (empty, invisible) window in place, so that the first cover doesn't wait for it. */
    fun prepare() {
        // The launcher announces Recents more than once; don't wipe covers that are already up.
        if (coverView == null) show(emptyList(), null)
    }

    fun show(covers: List<CardRect>, blockedButtons: CardRect?) {
        val view = coverView ?: CoverView(service).also { created ->
            if (!add(created, coverParams())) return
            coverView = created
        }
        view.setCovers(covers)
        updateBlocker(blockedButtons)
    }

    fun hide() {
        coverView?.let(::remove)
        coverView = null
        updateBlocker(null)
    }

    private fun updateBlocker(bounds: CardRect?) {
        if (bounds == blockerBounds) return
        blockerView?.let(::remove)
        blockerView = null
        blockerBounds = null
        if (bounds == null || bounds.isEmpty) return
        val view = ButtonBlocker(service)
        if (add(view, blockerParams(bounds))) {
            blockerView = view
            blockerBounds = bounds
        }
    }

    private fun add(view: View, params: WindowManager.LayoutParams): Boolean = try {
        windowManager.addView(view, params)
        true
    } catch (e: Exception) {
        Log.w(TAG, "Couldn't cover the Recents previews", e)
        false
    }

    private fun remove(view: View) {
        try {
            windowManager.removeViewImmediate(view)
        } catch (_: Exception) {
        }
    }

    private fun coverParams() = WindowManager.LayoutParams(
        WindowManager.LayoutParams.MATCH_PARENT,
        WindowManager.LayoutParams.MATCH_PARENT,
        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or BASE_FLAGS,
        PixelFormat.TRANSLUCENT
    ).apply {
        title = "AppLockRecentsCover"
        coverWholeScreen()
    }

    private fun blockerParams(bounds: CardRect) = WindowManager.LayoutParams(
        bounds.width,
        bounds.height,
        bounds.left,
        bounds.top,
        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or BASE_FLAGS,
        PixelFormat.TRANSLUCENT
    ).apply {
        title = "AppLockRecentsBlocker"
        gravity = Gravity.TOP or Gravity.LEFT
        coverWholeScreen()
    }

    private fun WindowManager.LayoutParams.coverWholeScreen() {
        windowAnimations = 0
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            fitInsetsTypes = 0
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
    }

    private class CoverView(context: Context) : View(context) {
        private val density = resources.displayMetrics.density
        private val night = resources.configuration.uiMode and
                Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = if (night) DARK_FILL else LIGHT_FILL }
        private val icon: Drawable? = ContextCompat.getDrawable(context, R.drawable.baseline_shield_24)
            ?.mutate()?.apply { setTint(if (night) DARK_ICON else LIGHT_ICON) }
        private val origin = IntArray(2)
        private var covers: List<CardRect> = emptyList()

        init {
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        }

        fun setCovers(new: List<CardRect>) {
            if (new == covers) return
            covers = new
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            // Node bounds are in screen coordinates; the window can start below them.
            getLocationOnScreen(origin)
            canvas.translate(-origin[0].toFloat(), -origin[1].toFloat())
            val radius = CORNER_DP * density
            val size = (ICON_DP * density).toInt()
            for (cover in covers) {
                canvas.drawRoundRect(
                    cover.left.toFloat(), cover.top.toFloat(), cover.right.toFloat(), cover.bottom.toFloat(),
                    radius, radius, fill
                )
                if (cover.width < size * 2 || cover.height < size * 2) continue
                icon?.run {
                    val x = (cover.left + cover.right - size) / 2
                    val y = (cover.top + cover.bottom - size) / 2
                    setBounds(x, y, x + size, y + size)
                    draw(canvas)
                }
            }
        }
    }

    @SuppressLint("ViewConstructor")
    private class ButtonBlocker(context: Context) : View(context) {
        init {
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(event: MotionEvent): Boolean {
            if (event.actionMasked == MotionEvent.ACTION_UP) {
                Toast.makeText(context, R.string.recents_buttons_blocked, Toast.LENGTH_SHORT).show()
            }
            return true
        }
    }

    private companion object {
        const val TAG = "RecentsCover"
        const val BASE_FLAGS = WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED

        /** Smaller than any launcher's card corners, so no edge of the preview shows around it. */
        const val CORNER_DP = 8f
        const val ICON_DP = 48f
        const val DARK_FILL = 0xFF1D1B20.toInt()
        const val DARK_ICON = 0xFF938F99.toInt()
        const val LIGHT_FILL = 0xFFE7E0EC.toInt()
        const val LIGHT_ICON = 0xFF79747E.toInt()
    }
}
