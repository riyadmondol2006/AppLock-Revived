package dev.riyadm.applock.core.schedule

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import org.json.JSONArray
import org.json.JSONObject
import java.time.DayOfWeek
import java.util.UUID

/**
 * Profile schedule settings, kept in the shared "app_lock_settings" file. None of these keys are
 * in the backup allow-list, so a restored backup can never switch profiles on its own, the same
 * as network profiles.
 */
class ScheduleSettings(context: Context) {
    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun isEnabled(): Boolean = prefs.getBoolean(KEY_ENABLED, false)

    fun setEnabled(enabled: Boolean) = prefs.edit(commit = true) {
        putBoolean(KEY_ENABLED, enabled)
        // Start fresh so a window already running is applied when this is turned on.
        remove(KEY_LAST)
    }

    /** The profile outside every schedule, or null to leave the active profile alone. */
    fun getDefaultProfileId(): String? = prefs.getString(KEY_DEFAULT, null)?.takeIf { it.isNotEmpty() }

    fun setDefaultProfileId(id: String?) = prefs.edit(commit = true) {
        if (id.isNullOrEmpty()) remove(KEY_DEFAULT) else putString(KEY_DEFAULT, id)
        remove(KEY_LAST)
    }

    fun getRules(): List<ScheduleRule> = decodeRules(prefs.getString(KEY_RULES, null))

    /** Adds the rule, or replaces the rule with the same id in place. */
    fun setRule(rule: ScheduleRule) {
        val rules = getRules()
        save(if (rules.any { it.id == rule.id }) rules.map { if (it.id == rule.id) rule else it } else rules + rule)
    }

    fun removeRule(id: String) {
        save(getRules().filterNot { it.id == id })
    }

    /** The window (or "outside") a profile was last applied for, so a manual switch isn't undone. */
    fun getLastKey(): String? = prefs.getString(KEY_LAST, null)

    fun setLastKey(key: String?) = prefs.edit(commit = true) {
        if (key == null) remove(KEY_LAST) else putString(KEY_LAST, key)
    }

    private fun save(rules: List<ScheduleRule>) {
        prefs.edit(commit = true) {
            putString(KEY_RULES, encodeRules(rules))
            remove(KEY_LAST)
        }
    }

    companion object {
        private const val PREFS_NAME = "app_lock_settings"
        const val KEY_ENABLED = "profile_schedule_enabled"
        const val KEY_RULES = "profile_schedule_rules"
        const val KEY_DEFAULT = "profile_schedule_default"
        private const val KEY_LAST = "profile_schedule_last"

        private const val FIELD_ID = "id"
        private const val FIELD_DAYS = "days"
        private const val FIELD_START = "start"
        private const val FIELD_END = "end"
        private const val FIELD_PROFILE = "profile"

        fun newRuleId(): String = "s_" + UUID.randomUUID().toString().take(8)

        internal fun encodeRules(rules: List<ScheduleRule>): String {
            val array = JSONArray()
            rules.forEach { rule ->
                array.put(
                    JSONObject()
                        .put(FIELD_ID, rule.id)
                        .put(FIELD_DAYS, JSONArray(rule.days.sorted().map { it.value }))
                        .put(FIELD_START, rule.startMinute)
                        .put(FIELD_END, rule.endMinute)
                        .put(FIELD_PROFILE, rule.profileId)
                )
            }
            return array.toString()
        }

        /** Corrupt or out-of-range entries are dropped, so bad data never schedules anything odd. */
        internal fun decodeRules(raw: String?): List<ScheduleRule> {
            if (raw.isNullOrBlank()) return emptyList()
            return try {
                val array = JSONArray(raw)
                (0 until array.length()).mapNotNull { index ->
                    val item = array.optJSONObject(index) ?: return@mapNotNull null
                    val id = item.optString(FIELD_ID).takeIf { it.isNotBlank() } ?: return@mapNotNull null
                    val profile = item.optString(FIELD_PROFILE).takeIf { it.isNotBlank() } ?: return@mapNotNull null
                    val start = item.optInt(FIELD_START, -1).takeIf { it in 0 until ScheduleRule.MINUTES_PER_DAY }
                        ?: return@mapNotNull null
                    val end = item.optInt(FIELD_END, -1).takeIf { it in 0 until ScheduleRule.MINUTES_PER_DAY }
                        ?: return@mapNotNull null
                    val dayArray = item.optJSONArray(FIELD_DAYS) ?: return@mapNotNull null
                    val days = (0 until dayArray.length())
                        .mapNotNull { dayArray.optInt(it, 0).takeIf { value -> value in 1..7 }?.let(DayOfWeek::of) }
                        .toSet()
                    ScheduleRule(id, days, start, end, profile)
                }.distinctBy { it.id }
            } catch (_: Exception) {
                emptyList()
            }
        }
    }
}
