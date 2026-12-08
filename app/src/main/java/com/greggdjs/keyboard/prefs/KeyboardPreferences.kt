package com.greggdjs.keyboard.prefs

import android.content.Context
import android.content.SharedPreferences

/**
 * Gboard-style handwriting preferences for Gregg DJS Keyboard.
 */
class KeyboardPreferences(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    /** Auto-commit dwell delay in ms after lifting stylus/finger (0 = manual commit only). */
    var autoCommitDelayMs: Int
        get() = prefs.getInt(KEY_AUTO_COMMIT_DELAY, 850)
        set(value) = prefs.edit().putInt(KEY_AUTO_COMMIT_DELAY, value.coerceIn(0, 2500)).apply()

    /** Proportional stroke unit multiplier (0.70f = compact writing, 1.0f = standard, 1.35f = large). */
    var strokeScaleMultiplier: Float
        get() = prefs.getFloat(KEY_STROKE_SCALE, 1.0f)
        set(value) = prefs.edit().putFloat(KEY_STROKE_SCALE, value.coerceIn(0.65f, 1.50f)).apply()

    /** Ink stroke thickness in dp. */
    var inkStrokeWidthDp: Float
        get() = prefs.getFloat(KEY_INK_WIDTH_DP, 3.6f)
        set(value) = prefs.edit().putFloat(KEY_INK_WIDTH_DP, value.coerceIn(1.8f, 7.0f)).apply()

    /** Automatically insert trailing space after committing a word or phrase. */
    var autoSpaceAfterCommit: Boolean
        get() = prefs.getBoolean(KEY_AUTO_SPACE, true)
        set(value) = prefs.edit().putBoolean(KEY_AUTO_SPACE, value).apply()

    /** Automatically capitalize first word of sentences. */
    var autoCapitalize: Boolean
        get() = prefs.getBoolean(KEY_AUTO_CAP, true)
        set(value) = prefs.edit().putBoolean(KEY_AUTO_CAP, value).apply()

    /** Double-spacebar tap inserts period + space (". "). */
    var doubleSpacePeriod: Boolean
        get() = prefs.getBoolean(KEY_DOUBLE_SPACE_PERIOD, true)
        set(value) = prefs.edit().putBoolean(KEY_DOUBLE_SPACE_PERIOD, value).apply()

    /** Show live GST stroke breakdown & source badge (Dict vs Analytical) in top bar. */
    var showStrokeBreakdown: Boolean
        get() = prefs.getBoolean(KEY_SHOW_BREAKDOWN, true)
        set(value) = prefs.edit().putBoolean(KEY_SHOW_BREAKDOWN, value).apply()

    /** Haptic feedback on key presses and word commits. */
    var hapticFeedback: Boolean
        get() = prefs.getBoolean(KEY_HAPTIC, true)
        set(value) = prefs.edit().putBoolean(KEY_HAPTIC, value).apply()

    companion object {
        private const val PREFS_NAME = "gregg_djs_keyboard_prefs"
        private const val KEY_AUTO_COMMIT_DELAY = "auto_commit_delay_ms"
        private const val KEY_STROKE_SCALE = "stroke_scale_multiplier"
        private const val KEY_INK_WIDTH_DP = "ink_stroke_width_dp"
        private const val KEY_AUTO_SPACE = "auto_space_after_commit"
        private const val KEY_AUTO_CAP = "auto_capitalize"
        private const val KEY_DOUBLE_SPACE_PERIOD = "double_space_period"
        private const val KEY_SHOW_BREAKDOWN = "show_stroke_breakdown"
        private const val KEY_HAPTIC = "haptic_feedback"
    }
}
