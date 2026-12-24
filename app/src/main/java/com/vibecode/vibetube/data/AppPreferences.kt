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
    }
}
