package com.vibecode.vibetube.data

import android.content.Context
import android.content.SharedPreferences
import java.util.concurrent.atomic.AtomicLong

class AppPreferences(context: Context) {
    private val prefs: SharedPreferences =
        context.getSharedPreferences("vibetube_prefs", Context.MODE_PRIVATE)

    // In-memory counter avoids SharedPreferences disk writes on every blocked ad request
    private val blockedAdsAtomic = AtomicLong(prefs.getLong(KEY_BLOCKED_COUNT, 0L))
    private val pendingFlushCount = AtomicLong(0L)

    var adBlockEnabled: Boolean
        get() = prefs.getBoolean(KEY_AD_BLOCK, true)
        set(value) = prefs.edit().putBoolean(KEY_AD_BLOCK, value).apply()

    var t606SmoothMode: Boolean
        get() = prefs.getBoolean(KEY_T606_SMOOTH, true)
        set(value) = prefs.edit().putBoolean(KEY_T606_SMOOTH, value).apply()

    var backgroundPlayEnabled: Boolean
        get() = prefs.getBoolean(KEY_BG_PLAY, true)
        set(value) = prefs.edit().putBoolean(KEY_BG_PLAY, value).apply()

    var autoPipEnabled: Boolean
        get() = prefs.getBoolean(KEY_AUTO_PIP, true)
        set(value) = prefs.edit().putBoolean(KEY_AUTO_PIP, value).apply()

    var sponsorBlockEnabled: Boolean
        get() = prefs.getBoolean(KEY_SPONSOR_BLOCK, true)
        set(value) = prefs.edit().putBoolean(KEY_SPONSOR_BLOCK, value).apply()

    var hideShortsEnabled: Boolean
        get() = prefs.getBoolean(KEY_HIDE_SHORTS, false)
        set(value) = prefs.edit().putBoolean(KEY_HIDE_SHORTS, value).apply()

    // Landscape / Fullscreen Live Chat customization
    var landscapeChatStyle: String
        get() = prefs.getString(KEY_LAND_CHAT_STYLE, STYLE_OVERLAY) ?: STYLE_OVERLAY
        set(value) = prefs.edit().putString(KEY_LAND_CHAT_STYLE, value).apply()

    var landscapeChatWidthPercent: Int
        get() = prefs.getInt(KEY_LAND_CHAT_WIDTH, 30).coerceIn(22, 58)
        set(value) = prefs.edit().putInt(KEY_LAND_CHAT_WIDTH, value.coerceIn(22, 58)).apply()

    var floatingChatHeightPercent: Int
        get() = prefs.getInt(KEY_FLOAT_CHAT_HEIGHT, 64).coerceIn(30, 92)
        set(value) = prefs.edit().putInt(KEY_FLOAT_CHAT_HEIGHT, value.coerceIn(30, 92)).apply()

    var landscapeChatOpacityPercent: Int
        get() = prefs.getInt(KEY_LAND_CHAT_OPACITY, 45).coerceIn(0, 95)
        set(value) = prefs.edit().putInt(KEY_LAND_CHAT_OPACITY, value.coerceIn(0, 95)).apply()

    var landscapeChatDockLeft: Boolean
        get() = prefs.getBoolean(KEY_LAND_CHAT_LEFT, false)
        set(value) = prefs.edit().putBoolean(KEY_LAND_CHAT_LEFT, value).apply()

    var landscapeChatFontSize: Int
        get() = prefs.getInt(KEY_LAND_CHAT_FONT, 1).coerceIn(0, 2)
        set(value) = prefs.edit().putInt(KEY_LAND_CHAT_FONT, value.coerceIn(0, 2)).apply()

    var landscapeChatHideInput: Boolean
        get() = prefs.getBoolean(KEY_LAND_CHAT_HIDE_INPUT, false)
        set(value) = prefs.edit().putBoolean(KEY_LAND_CHAT_HIDE_INPUT, value).apply()

    var floatingChatXPercent: Float
        get() = prefs.getFloat(KEY_FLOAT_CHAT_X, 0.98f).coerceIn(0f, 1f)
        set(value) = prefs.edit().putFloat(KEY_FLOAT_CHAT_X, value.coerceIn(0f, 1f)).apply()

    var floatingChatYPercent: Float
        get() = prefs.getFloat(KEY_FLOAT_CHAT_Y, 0.92f).coerceIn(0f, 1f)
        set(value) = prefs.edit().putFloat(KEY_FLOAT_CHAT_Y, value.coerceIn(0f, 1f)).apply()

    val blockedAdsCount: Long
        get() = blockedAdsAtomic.get()

    fun incrementBlockedAds(delta: Long = 1L): Long {
        if (delta <= 0L) return blockedAdsAtomic.get()
        val next = blockedAdsAtomic.addAndGet(delta)
        if (pendingFlushCount.addAndGet(delta) >= 12L) {
            flushBlockedAds()
        }
        return next
    }

    fun flushBlockedAds() {
        if (pendingFlushCount.getAndSet(0L) > 0L) {
            prefs.edit().putLong(KEY_BLOCKED_COUNT, blockedAdsAtomic.get()).apply()
        }
    }

    companion object {
        private const val KEY_AD_BLOCK = "ad_block_enabled"
        private const val KEY_T606_SMOOTH = "t606_smooth_mode"
        private const val KEY_BG_PLAY = "background_play_enabled"
        private const val KEY_AUTO_PIP = "auto_pip_enabled"
        private const val KEY_SPONSOR_BLOCK = "sponsor_block_enabled"
        private const val KEY_HIDE_SHORTS = "hide_shorts_enabled"
        private const val KEY_BLOCKED_COUNT = "blocked_ads_count"
        private const val KEY_LAND_CHAT_STYLE = "landscape_chat_style"
        private const val KEY_LAND_CHAT_WIDTH = "landscape_chat_width_pct"
        private const val KEY_FLOAT_CHAT_HEIGHT = "floating_chat_height_pct"
        private const val KEY_LAND_CHAT_OPACITY = "landscape_chat_opacity_pct"
        private const val KEY_LAND_CHAT_LEFT = "landscape_chat_dock_left"
        private const val KEY_LAND_CHAT_FONT = "landscape_chat_font_level"
        private const val KEY_LAND_CHAT_HIDE_INPUT = "landscape_chat_hide_input"
        private const val KEY_FLOAT_CHAT_X = "floating_chat_x_pct"
        private const val KEY_FLOAT_CHAT_Y = "floating_chat_y_pct"

        const val STYLE_OVERLAY = "overlay"
        const val STYLE_FLOATING = "floating"
        const val STYLE_SPLIT = "split"
    }
}
