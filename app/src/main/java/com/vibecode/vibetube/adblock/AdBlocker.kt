package com.vibecode.vibetube.adblock

import android.net.Uri
import android.webkit.WebResourceResponse
import java.io.ByteArrayInputStream

object AdBlocker {

    // O(1) fast-allow list for high-frequency media/thumbnail/font CDNs (skips all ad loops)
    private val FAST_ALLOW_HOSTS = hashSetOf(
        "i.ytimg.com",
        "i1.ytimg.com",
        "i2.ytimg.com",
        "i3.ytimg.com",
        "i4.ytimg.com",
        "s.ytimg.com",
        "yt3.ggpht.com",
        "yt3.googleusercontent.com",
        "lh3.googleusercontent.com",
        "fonts.gstatic.com",
        "fonts.googleapis.com"
    )

    private val BLOCKED_HOSTS = hashSetOf(
        "doubleclick.net",
        "ad.doubleclick.net",
        "googleads.g.doubleclick.net",
        "pubads.g.doubleclick.net",
        "securepubads.g.doubleclick.net",
        "static.doubleclick.net",
        "m.doubleclick.net",
        "mediavisor.doubleclick.net",
        "googlesyndication.com",
        "pagead2.googlesyndication.com",
        "tpc.googlesyndication.com",
        "googleadservices.com",
        "www.googleadservices.com",
        "adservice.google.com",
        "adservice.google.com.vn",
        "google-analytics.com",
        "www.google-analytics.com",
        "ssl.google-analytics.com",
        "googletagmanager.com",
        "www.googletagmanager.com",
        "s0.2mdn.net",
        "fundingchoicesmessages.google.com",
        "ads.youtube.com"
    )

    private val BLOCKED_HOST_SUFFIXES = arrayOf(
        ".doubleclick.net",
        ".googlesyndication.com",
        ".googleadservices.com",
        ".adservice.google.com",
        ".2mdn.net"
    )

    private val BLOCKED_PATH_FRAGMENTS = arrayOf(
        "/api/stats/ads",
        "/api/stats/atr",
        "/pagead/",
        "/ptracking",
        "/get_midroll_info",
        "/youtubei/v1/ad_break",
        "/pcs/activeview"
    )

    private val BLOCKED_QUERY_FRAGMENTS = arrayOf(
        "adformat=",
        "&ctier=L",
        "ad_type=",
        "adunit="
    )

    fun isAdRequest(uri: Uri?): Boolean {
        if (uri == null) return false
        val host = uri.host?.lowercase() ?: return false

        // Fast path for media thumbnails & avatars (~70% of all page requests)
        if (FAST_ALLOW_HOSTS.contains(host)) return false

        // Fast path for video stream chunks
        if (host.endsWith("googlevideo.com")) {
            val query = uri.query ?: return false
            return query.contains("oad=") || query.contains("ad_type=")
        }

        if (BLOCKED_HOSTS.contains(host)) return true
        for (suffix in BLOCKED_HOST_SUFFIXES) {
            if (host.endsWith(suffix)) return true
        }

        val path = uri.path ?: ""
        for (fragment in BLOCKED_PATH_FRAGMENTS) {
            if (path.contains(fragment)) return true
        }

        val query = uri.query
        if (query != null) {
            for (fragment in BLOCKED_QUERY_FRAGMENTS) {
                if (query.contains(fragment)) return true
            }
        }

        return false
    }

    fun emptyResponse(): WebResourceResponse {
        return WebResourceResponse(
            "text/plain",
            "utf-8",
            204,
            "No Content",
            emptyMap(),
            ByteArrayInputStream(ByteArray(0))
        )
    }
}
