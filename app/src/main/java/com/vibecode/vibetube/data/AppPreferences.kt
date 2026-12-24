package com.vibecode.vibetube.data

import android.content.Context
import android.content.SharedPreferences

class AppPreferences(context: Context) {
    private val prefs: SharedPreferences =
        context.getSharedPreferences("vibetube_prefs", Context.MODE_PRIVATE)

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

    var blockedAdsCount: Long
        get() = prefs.getLong(KEY_BLOCKED_COUNT, 0L)
        private set(value) = prefs.edit().putLong(KEY_BLOCKED_COUNT, value).apply()

    fun incrementBlockedAds(delta: Long = 1L): Long {
        val next = blockedAdsCount + delta
        blockedAdsCount = next
        return next
    }

    companion object {
        private const val KEY_AD_BLOCK = "ad_block_enabled"
        private const val KEY_T606_SMOOTH = "t606_smooth_mode"
        private const val KEY_BG_PLAY = "background_play_enabled"
        private const val KEY_AUTO_PIP = "auto_pip_enabled"
        private const val KEY_SPONSOR_BLOCK = "sponsor_block_enabled"
        private const val KEY_HIDE_SHORTS = "hide_shorts_enabled"
        private const val KEY_BLOCKED_COUNT = "blocked_ads_count"
    }
}
