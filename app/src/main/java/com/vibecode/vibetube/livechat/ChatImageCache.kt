package com.vibecode.vibetube.livechat

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.util.LruCache
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import kotlin.math.abs

/**
 * Lightweight zero-dependency image cache for Live Chat avatars (48px),
 * custom YouTube emojis (48px), and member badges (32px).
 * - Capped at 6 MB RAM via LruCache (holds ~400-600 tiny chat icons effortlessly)
 * - Runs on THREAD_PRIORITY_BACKGROUND so decoding never stutters UI or video
 * - Deduplicates concurrent downloads so spammed emojis download ONLY ONCE!
 */
object ChatImageCache {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val loaderPool = Executors.newFixedThreadPool(3) { r ->
        Thread({
            try { Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND) } catch (_: Exception) {}
            r.run()
        }, "vibe-chat-img").apply { isDaemon = true }
    }
    private val inFlight = ConcurrentHashMap<String, MutableList<(Bitmap?) -> Unit>>()

    private val bitmapCache = object : LruCache<String, Bitmap>(6 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    private val avatarColors = intArrayOf(
        Color.parseColor("#3B82F6"),
        Color.parseColor("#8B5CF6"),
        Color.parseColor("#EC4899"),
        Color.parseColor("#EF4444"),
        Color.parseColor("#F59E0B"),
        Color.parseColor("#10B981"),
        Color.parseColor("#06B6D4"),
        Color.parseColor("#6366F1")
    )

    fun getCached(url: String, circular: Boolean = false): Bitmap? {
        if (url.isBlank()) return null
        return bitmapCache.get(cacheKey(url, circular))
    }

    fun load(url: String, circular: Boolean = false, targetPx: Int = 64, onLoaded: (Bitmap?) -> Unit) {
        if (url.isBlank()) {
            onLoaded(null)
            return
        }
        val key = cacheKey(url, circular)
        bitmapCache.get(key)?.let {
            onLoaded(it)
            return
        }

        val pending = inFlight[key]
        if (pending != null) {
            synchronized(pending) {
                if (inFlight[key] === pending) {
                    pending.add(onLoaded)
                    return
                }
            }
            bitmapCache.get(key)?.let {
                onLoaded(it)
                return
            }
        }

        val callbacks = mutableListOf(onLoaded)
        val prev = inFlight.putIfAbsent(key, callbacks)
        if (prev != null) {
            var attached = false
            synchronized(prev) {
                if (inFlight[key] === prev) {
                    prev.add(onLoaded)
                    attached = true
                }
            }
            if (attached) return
            bitmapCache.get(key)?.let {
                onLoaded(it)
                return
            }
            // Previous download just finished without caching (e.g. error) -> retry cleanly once
            load(url, circular, targetPx, onLoaded)
            return
        }

        loaderPool.execute {
            val bmp = downloadBitmap(url, circular, targetPx)
            if (bmp != null) {
                bitmapCache.put(key, bmp)
            }
            val list = inFlight.remove(key) ?: return@execute
            val snapshot = synchronized(list) { list.toList() }
            mainHandler.post {
                for (cb in snapshot) cb(bmp)
            }
        }
    }

    fun createInitialAvatar(author: String, sizePx: Int): Bitmap {
        val clean = author.trimStart('@').trim()
        val ch = (clean.firstOrNull() ?: '?').uppercaseChar().toString()
        val color = avatarColors[abs(author.hashCode()) % avatarColors.size]
        val key = "init_${ch}_$color"
        bitmapCache.get(key)?.let { return it }

        val bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color }
        canvas.drawCircle(sizePx / 2f, sizePx / 2f, sizePx / 2f, bgPaint)

        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = Color.WHITE
            textSize = sizePx * 0.48f
            typeface = Typeface.DEFAULT_BOLD
            textAlign = Paint.Align.CENTER
        }
        val fm = textPaint.fontMetrics
        val baseline = sizePx / 2f - (fm.ascent + fm.descent) / 2f
        canvas.drawText(ch, sizePx / 2f, baseline, textPaint)

        bitmapCache.put(key, bmp)
        return bmp
    }

    fun toInlineDrawable(resources: android.content.res.Resources, bmp: Bitmap, sizePx: Int): Drawable {
        return BitmapDrawable(resources, bmp).apply {
            setBounds(0, 0, sizePx, sizePx)
        }
    }

    /**
     * Silently preloads a queued message's avatar, badges & emojis into LruCache
     * BEFORE it drips onto screen -> zero layout jumps & zero bind stutter!
     */
    fun preloadMessage(msg: LiveChatMessage) {
        if (msg.authorPhotoUrl.isNotBlank() && getCached(msg.authorPhotoUrl, circular = true) == null) {
            load(msg.authorPhotoUrl, circular = true, targetPx = 64) {}
        }
        for (b in msg.badgeIconUrls) {
            if (b.isNotBlank() && getCached(b, circular = false) == null) {
                load(b, circular = false, targetPx = 40) {}
            }
        }
        for (seg in msg.segments) {
            if (seg is ChatSegment.Emoji && seg.imageUrl.isNotBlank() && getCached(seg.imageUrl, circular = false) == null) {
                load(seg.imageUrl, circular = false, targetPx = 64) {}
            }
        }
    }

    fun clearMemory() {
        bitmapCache.evictAll()
    }

    private fun cacheKey(url: String, circular: Boolean): String = if (circular) "c:$url" else "r:$url"

    private fun downloadBitmap(urlStr: String, circular: Boolean, maxPx: Int): Bitmap? {
        var conn: HttpURLConnection? = null
        return try {
            val safeUrl = if (urlStr.startsWith("//")) "https:$urlStr" else urlStr
            conn = (URL(safeUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = 5000
                readTimeout = 5000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "Mozilla/5.0")
            }
            if (conn.responseCode !in 200..299) {
                try { conn.errorStream?.close() } catch (_: Exception) {}
                return null
            }
            val raw = conn.inputStream.use { BitmapFactory.decodeStream(it) } ?: return null
            val scaled = if (raw.width > maxPx || raw.height > maxPx) {
                val ratio = minOf(maxPx.toFloat() / raw.width, maxPx.toFloat() / raw.height)
                val nw = (raw.width * ratio).toInt().coerceAtLeast(1)
                val nh = (raw.height * ratio).toInt().coerceAtLeast(1)
                Bitmap.createScaledBitmap(raw, nw, nh, true).also {
                    if (it !== raw) raw.recycle()
                }
            } else {
                raw
            }
            if (circular) cropCircular(scaled) else scaled
        } catch (_: Exception) {
            null
        } finally {
            conn?.disconnect()
        }
    }

    private fun cropCircular(src: Bitmap): Bitmap {
        val size = minOf(src.width, src.height)
        val out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val rect = Rect(0, 0, size, size)
        canvas.drawOval(RectF(rect), paint)
        paint.xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_IN)
        val left = (src.width - size) / 2
        val top = (src.height - size) / 2
        canvas.drawBitmap(src, Rect(left, top, left + size, top + size), rect, paint)
        if (out !== src) src.recycle()
        return out
    }
}
