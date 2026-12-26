package com.vibecode.vibetube.livechat

import android.os.Handler
import android.os.Looper
import android.os.Process
import android.webkit.CookieManager
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

enum class ChatRole { NORMAL, MEMBER, MODERATOR, OWNER }

sealed class ChatSegment {
    data class Text(val text: String) : ChatSegment()
    data class Emoji(val fallback: String, val imageUrl: String) : ChatSegment()
}

data class LiveChatMessage(
    val id: String,
    val author: String,
    val authorPhotoUrl: String = "",
    val segments: List<ChatSegment>,
    val role: ChatRole = ChatRole.NORMAL,
    val isVerified: Boolean = false,
    val badgeIconUrls: List<String> = emptyList(),
    val amountText: String = "",
    val isMembership: Boolean = false
)

/**
 * Zero-WebView Native YouTube Live Chat client powered directly by YouTube InnerTube JSON API.
 * - Opens in ~100-300ms (zero 3MB desktop Polymer JS, ~100MB RAM saved vs embedded WebView)
 * - Extracts avatars (authorPhoto), member/mod/verified badges, custom YouTube emojis & viewer count
 * - Uses existing CookieManager login cookies + SAPISIDHASH so signed-in users can send messages
 */
class LiveChatClient(
    private val listener: Listener
) {
    interface Listener {
        fun onStatusChanged(loading: Boolean, statusText: String?)
        fun onModeReady(isLiveMode: Boolean, canToggleMode: Boolean, canSend: Boolean, viewerCountText: String)
        fun onMessagesReceived(newMessages: List<LiveChatMessage>, isInitialBatch: Boolean)
        fun onSendResult(success: Boolean, errorMessage: String?)
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val executor = Executors.newSingleThreadExecutor { r ->
        Thread({
            try { Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND) } catch (_: Exception) {}
            r.run()
        }, "vibe-chat-poll").apply { isDaemon = true }
    }
    private val sendExecutor = Executors.newSingleThreadExecutor { r ->
        Thread({
            try { Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND) } catch (_: Exception) {}
            r.run()
        }, "vibe-chat-send").apply { isDaemon = true }
    }

    private val sessionGen = AtomicInteger(0)
    private val isRunning = AtomicBoolean(false)

    @Volatile private var currentVideoId: String = ""
    @Volatile private var activeContinuation: String? = null
    @Volatile private var topChatReloadCont: String? = null
    @Volatile private var liveChatReloadCont: String? = null
    @Volatile private var sendParams: String? = null
    @Volatile private var isLiveMode: Boolean = true
    @Volatile private var currentViewerCount: String = ""
    @Volatile private var consecutiveErrors: Int = 0
    @Volatile private var missingContCount: Int = 0

    // Prefetched initial continuation for the currently open livestream -> makes tapping "Mở chat" instant!
    @Volatile private var prefetchedVideoId: String = ""
    @Volatile private var prefetchedCont: String? = null
    @Volatile private var prefetchedViewers: String = ""

    private val seenIds = LinkedHashSet<String>()

    fun prefetch(videoId: String) {
        if (videoId.isBlank() || videoId == prefetchedVideoId) return
        executor.execute {
            try {
                val (cont, viewers) = fetchInitialInfo(videoId)
                if (!cont.isNullOrBlank()) {
                    prefetchedVideoId = videoId
                    prefetchedCont = cont
                    prefetchedViewers = viewers
                }
            } catch (_: Exception) {}
        }
    }

    fun start(videoId: String) {
        if (videoId.isBlank()) return
        val gen = sessionGen.incrementAndGet()
        isRunning.set(true)
        currentVideoId = videoId
        activeContinuation = null
        topChatReloadCont = null
        liveChatReloadCont = null
        sendParams = null
        isLiveMode = true
        currentViewerCount = ""
        consecutiveErrors = 0
        missingContCount = 0
        synchronized(seenIds) { seenIds.clear() }

        postStatus(loading = true, statusText = "Đang kết nối trò chuyện trực tiếp...")

        executor.execute {
            if (gen != sessionGen.get() || !isRunning.get()) return@execute
            try {
                val (cont0, viewers) = if (prefetchedVideoId == videoId && !prefetchedCont.isNullOrBlank()) {
                    prefetchedCont to prefetchedViewers
                } else {
                    fetchInitialInfo(videoId).also { (c, v) ->
                        if (!c.isNullOrBlank()) {
                            prefetchedVideoId = videoId
                            prefetchedCont = c
                            prefetchedViewers = v
                        }
                    }
                }
                currentViewerCount = viewers

                if (gen != sessionGen.get() || !isRunning.get()) return@execute
                if (cont0.isNullOrBlank()) {
                    postStatus(loading = false, statusText = "Trò chuyện trực tiếp đã tắt hoặc không khả dụng cho buổi phát này.")
                    return@execute
                }

                val firstResp = postInnerTube("/youtubei/v1/live_chat/get_live_chat?prettyPrint=false", JSONObject().apply {
                    put("context", buildContext())
                    put("continuation", cont0)
                })
                if (gen != sessionGen.get() || !isRunning.get()) return@execute
                if (firstResp == null) {
                    postStatus(loading = false, statusText = "Không thể tải trò chuyện trực tiếp. Vui lòng thử lại.")
                    return@execute
                }

                val firstParsed = parseLiveChatResponse(firstResp)
                if (!firstParsed.topReloadCont.isNullOrBlank()) topChatReloadCont = firstParsed.topReloadCont
                if (!firstParsed.liveReloadCont.isNullOrBlank()) liveChatReloadCont = firstParsed.liveReloadCont
                if (!firstParsed.sendParams.isNullOrBlank()) sendParams = firstParsed.sendParams

                // Prefer "Live chat" (all real-time messages) right from the start!
                val effective = if (!liveChatReloadCont.isNullOrBlank() && liveChatReloadCont != cont0) {
                    val liveResp = postInnerTube("/youtubei/v1/live_chat/get_live_chat?prettyPrint=false", JSONObject().apply {
                        put("context", buildContext())
                        put("continuation", liveChatReloadCont)
                    })
                    if (gen != sessionGen.get() || !isRunning.get()) return@execute
                    if (liveResp != null) {
                        val parsed = parseLiveChatResponse(liveResp)
                        if (!parsed.sendParams.isNullOrBlank()) sendParams = parsed.sendParams
                        isLiveMode = true
                        parsed
                    } else {
                        isLiveMode = false
                        firstParsed
                    }
                } else {
                    firstParsed
                }

                activeContinuation = effective.nextContinuation
                val recent = effective.messages.takeLast(INITIAL_RECENT_COUNT)
                rememberIds(effective.messages)

                val canToggle = !topChatReloadCont.isNullOrBlank() && !liveChatReloadCont.isNullOrBlank()
                val canSend = !sendParams.isNullOrBlank() && hasAuthCookie()
                val vc = currentViewerCount
                mainHandler.post {
                    if (gen != sessionGen.get() || !isRunning.get()) return@post
                    listener.onModeReady(isLiveMode, canToggle, canSend, vc)
                    listener.onStatusChanged(
                        loading = false,
                        statusText = if (recent.isEmpty()) "Chưa có tin nhắn mới. Tin nhắn trực tiếp sẽ hiện tại đây." else null
                    )
                    if (recent.isNotEmpty()) {
                        listener.onMessagesReceived(recent, isInitialBatch = true)
                    }
                }

                scheduleNextPoll(gen, delayMs = POLL_INTERVAL_MS)
            } catch (_: Exception) {
                if (gen == sessionGen.get() && isRunning.get()) {
                    postStatus(loading = false, statusText = "Mất kết nối trò chuyện trực tiếp.")
                }
            }
        }
    }

    fun toggleChatMode() {
        val targetLive = !isLiveMode
        val targetCont = if (targetLive) liveChatReloadCont else topChatReloadCont
        if (targetCont.isNullOrBlank() || !isRunning.get()) return

        val gen = sessionGen.incrementAndGet()
        isLiveMode = targetLive
        synchronized(seenIds) { seenIds.clear() }
        postStatus(loading = true, statusText = if (targetLive) "Đang chuyển sang Trò chuyện trực tiếp..." else "Đang chuyển sang Tin nhắn hàng đầu...")

        executor.execute {
            if (gen != sessionGen.get() || !isRunning.get()) return@execute
            try {
                val resp = postInnerTube("/youtubei/v1/live_chat/get_live_chat?prettyPrint=false", JSONObject().apply {
                    put("context", buildContext())
                    put("continuation", targetCont)
                })
                if (gen != sessionGen.get() || !isRunning.get() || resp == null) return@execute
                val parsed = parseLiveChatResponse(resp)
                if (!parsed.sendParams.isNullOrBlank()) sendParams = parsed.sendParams
                activeContinuation = parsed.nextContinuation
                val recent = parsed.messages.takeLast(INITIAL_RECENT_COUNT)
                rememberIds(parsed.messages)

                val canToggle = !topChatReloadCont.isNullOrBlank() && !liveChatReloadCont.isNullOrBlank()
                val canSend = !sendParams.isNullOrBlank() && hasAuthCookie()
                val vc = currentViewerCount
                mainHandler.post {
                    if (gen != sessionGen.get() || !isRunning.get()) return@post
                    listener.onModeReady(isLiveMode, canToggle, canSend, vc)
                    listener.onStatusChanged(loading = false, statusText = if (recent.isEmpty()) "Đang chờ tin nhắn mới..." else null)
                    listener.onMessagesReceived(recent, isInitialBatch = true)
                }
                scheduleNextPoll(gen, POLL_INTERVAL_MS)
            } catch (_: Exception) {
                if (gen == sessionGen.get() && isRunning.get()) {
                    postStatus(loading = false, statusText = "Không thể đổi chế độ chat.")
                }
            }
        }
    }

    fun sendMessage(text: String) {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return
        val params = sendParams
        if (!hasAuthCookie()) {
            mainHandler.post { listener.onSendResult(false, "Vui lòng đăng nhập tài khoản YouTube để gửi bình luận") }
            return
        }
        if (params.isNullOrBlank()) {
            mainHandler.post { listener.onSendResult(false, "Buổi phát này hiện không hỗ trợ gửi chat (chế độ hội viên hoặc tắt chat)") }
            return
        }

        val gen = sessionGen.get()
        sendExecutor.execute {
            try {
                val body = JSONObject().apply {
                    put("context", buildContext())
                    put("params", params)
                    put("clientMessageId", "vibetube-${UUID.randomUUID()}")
                    put("richMessage", JSONObject().apply {
                        put("textSegments", JSONArray().put(JSONObject().put("text", trimmed)))
                    })
                }
                val resp = postInnerTube("/youtubei/v1/live_chat/send_message?prettyPrint=false", body)
                if (resp == null) {
                    mainHandler.post { listener.onSendResult(false, "Không gửi được tin nhắn, thử lại sau") }
                    return@execute
                }
                val echoed = parseActions(resp.optJSONArray("actions"))
                val fresh = filterNewMessages(echoed)
                mainHandler.post {
                    listener.onSendResult(true, null)
                    if (gen == sessionGen.get() && isRunning.get() && fresh.isNotEmpty()) {
                        listener.onStatusChanged(loading = false, statusText = null)
                        listener.onMessagesReceived(fresh, isInitialBatch = false)
                    }
                }
            } catch (_: Exception) {
                mainHandler.post { listener.onSendResult(false, "Lỗi mạng khi gửi tin nhắn") }
            }
        }
    }

    fun stop() {
        isRunning.set(false)
        sessionGen.incrementAndGet()
        mainHandler.removeCallbacksAndMessages(null)
    }

    fun destroy() {
        stop()
        executor.shutdownNow()
        sendExecutor.shutdownNow()
    }

    private fun scheduleNextPoll(gen: Int, delayMs: Long) {
        if (gen != sessionGen.get() || !isRunning.get()) return
        mainHandler.postDelayed({
            if (gen != sessionGen.get() || !isRunning.get()) return@postDelayed
            executor.execute { pollOnce(gen) }
        }, delayMs)
    }

    private fun pollOnce(gen: Int) {
        if (gen != sessionGen.get() || !isRunning.get()) return
        val cont = activeContinuation
        if (cont.isNullOrBlank()) return
        try {
            val resp = postInnerTube("/youtubei/v1/live_chat/get_live_chat?prettyPrint=false", JSONObject().apply {
                put("context", buildContext())
                put("continuation", cont)
            })
            if (gen != sessionGen.get() || !isRunning.get()) return
            if (resp != null) {
                consecutiveErrors = 0
                val parsed = parseLiveChatResponse(resp)
                if (!parsed.nextContinuation.isNullOrBlank()) {
                    activeContinuation = parsed.nextContinuation
                    missingContCount = 0
                } else {
                    missingContCount++
                }
                if (!parsed.sendParams.isNullOrBlank()) {
                    sendParams = parsed.sendParams
                }
                val fresh = filterNewMessages(parsed.messages)
                if (fresh.isNotEmpty()) {
                    mainHandler.post {
                        if (gen != sessionGen.get() || !isRunning.get()) return@post
                        listener.onStatusChanged(loading = false, statusText = null)
                        listener.onMessagesReceived(fresh, isInitialBatch = false)
                    }
                }
                // Stop polling cleanly if stream ended (no next continuation across 2 polls)
                if (missingContCount >= 2 && fresh.isEmpty()) {
                    postStatus(loading = false, statusText = "Buổi trò chuyện trực tiếp đã kết thúc.")
                    return
                }
                // Keep poll cadence snappy (1.35s–2s) so drip-feed queue flows continuously with zero 5s freezes!
                val nextDelay = if (fresh.isNotEmpty()) 1350L else parsed.timeoutMs.coerceIn(1400L, 2000L)
                scheduleNextPoll(gen, nextDelay)
            } else {
                consecutiveErrors = (consecutiveErrors + 1).coerceAtMost(5)
                val backoffMs = (2200L * consecutiveErrors).coerceAtMost(10000L)
                scheduleNextPoll(gen, backoffMs)
            }
        } catch (_: Exception) {
            consecutiveErrors = (consecutiveErrors + 1).coerceAtMost(5)
            val backoffMs = (2400L * consecutiveErrors).coerceAtMost(10000L)
            scheduleNextPoll(gen, backoffMs)
        }
    }

    private fun rememberIds(list: List<LiveChatMessage>) {
        synchronized(seenIds) {
            for (m in list) seenIds.add(m.id)
            trimSeenSet()
        }
    }

    private fun filterNewMessages(list: List<LiveChatMessage>): List<LiveChatMessage> {
        if (list.isEmpty()) return emptyList()
        val out = ArrayList<LiveChatMessage>(list.size)
        synchronized(seenIds) {
            for (m in list) {
                if (seenIds.add(m.id)) out.add(m)
            }
            trimSeenSet()
        }
        return out
    }

    private fun trimSeenSet() {
        val it = seenIds.iterator()
        while (seenIds.size > 500 && it.hasNext()) {
            it.next().let { _ -> it.remove() }
        }
    }

    private fun postStatus(loading: Boolean, statusText: String?) {
        mainHandler.post { listener.onStatusChanged(loading, statusText) }
    }

    private fun fetchInitialInfo(videoId: String): Pair<String?, String> {
        val resp = postInnerTube("/youtubei/v1/next?prettyPrint=false", JSONObject().apply {
            put("context", buildContext())
            put("videoId", videoId)
        }) ?: return (null to "")

        val twoCol = resp.optJSONObject("contents")?.optJSONObject("twoColumnWatchNextResults")
        val lcr = twoCol?.optJSONObject("conversationBar")?.optJSONObject("liveChatRenderer")
        var token: String? = null
        val conts = lcr?.optJSONArray("continuations")
        if (conts != null) {
            for (i in 0 until conts.length()) {
                val c = conts.optJSONObject(i) ?: continue
                val t = c.optJSONObject("reloadContinuationData")?.optString("continuation")
                if (!t.isNullOrBlank()) {
                    token = t
                    break
                }
            }
        }

        // Extract compact live viewer count (e.g. "14 N" / "9.2K") for official YouTube-style header subtitle
        var viewers = ""
        try {
            val results = twoCol?.optJSONObject("results")?.optJSONObject("results")?.optJSONArray("contents")
            if (results != null) {
                for (i in 0 until results.length()) {
                    val primary = results.optJSONObject(i)?.optJSONObject("videoPrimaryInfoRenderer") ?: continue
                    val vcObj = primary.optJSONObject("viewCount")?.optJSONObject("videoViewCountRenderer")
                    val raw = extractPlainText(vcObj?.optJSONObject("shortViewCount"))
                        .ifBlank { extractPlainText(vcObj?.optJSONObject("viewCount")) }
                    if (raw.isNotBlank()) {
                        viewers = raw
                            .replace("người đang xem", "", ignoreCase = true)
                            .replace("đang xem", "", ignoreCase = true)
                            .replace("watching now", "", ignoreCase = true)
                            .replace("watching", "", ignoreCase = true)
                            .trim()
                        break
                    }
                }
            }
        } catch (_: Exception) {}

        return token to viewers
    }

    private data class ParsedChatResponse(
        val messages: List<LiveChatMessage>,
        val nextContinuation: String?,
        val timeoutMs: Long,
        val topReloadCont: String?,
        val liveReloadCont: String?,
        val sendParams: String?
    )

    private fun parseLiveChatResponse(root: JSONObject): ParsedChatResponse {
        val lcc = root.optJSONObject("continuationContents")?.optJSONObject("liveChatContinuation")
            ?: return ParsedChatResponse(emptyList(), null, POLL_INTERVAL_MS, null, null, null)

        val messages = parseActions(lcc.optJSONArray("actions"))

        var nextCont: String? = null
        var timeoutMs = POLL_INTERVAL_MS
        val conts = lcc.optJSONArray("continuations")
        if (conts != null) {
            for (i in 0 until conts.length()) {
                val c = conts.optJSONObject(i) ?: continue
                val data = c.optJSONObject("invalidationContinuationData")
                    ?: c.optJSONObject("timedContinuationData")
                if (data != null) {
                    val token = data.optString("continuation", "")
                    if (token.isNotBlank()) {
                        nextCont = token
                        timeoutMs = data.optLong("timeoutMs", POLL_INTERVAL_MS)
                        break
                    }
                }
            }
        }

        var topCont: String? = null
        var liveCont: String? = null
        val subItems = lcc.optJSONObject("header")
            ?.optJSONObject("liveChatHeaderRenderer")
            ?.optJSONObject("viewSelector")
            ?.optJSONObject("sortFilterSubMenuRenderer")
            ?.optJSONArray("subMenuItems")
        if (subItems != null) {
            if (subItems.length() >= 1) {
                topCont = subItems.optJSONObject(0)
                    ?.optJSONObject("continuation")
                    ?.optJSONObject("reloadContinuationData")
                    ?.optString("continuation")
                    ?.takeIf { it.isNotBlank() }
            }
            if (subItems.length() >= 2) {
                liveCont = subItems.optJSONObject(1)
                    ?.optJSONObject("continuation")
                    ?.optJSONObject("reloadContinuationData")
                    ?.optString("continuation")
                    ?.takeIf { it.isNotBlank() }
            }
        }

        val sendBtn = lcc.optJSONObject("actionPanel")
            ?.optJSONObject("liveChatMessageInputRenderer")
            ?.optJSONObject("sendButton")
            ?.optJSONObject("buttonRenderer")
        val params = sendBtn?.optJSONObject("serviceEndpoint")
            ?.optJSONObject("sendLiveChatMessageEndpoint")
            ?.optString("params")
            ?.takeIf { it.isNotBlank() }

        return ParsedChatResponse(messages, nextCont, timeoutMs, topCont, liveCont, params)
    }

    private fun pickThumbUrl(photoObj: JSONObject?, preferSecond: Boolean = true): String {
        val arr = photoObj?.optJSONArray("thumbnails") ?: return ""
        if (arr.length() == 0) return ""
        val idx = if (preferSecond && arr.length() >= 2) 1 else 0
        return arr.optJSONObject(idx)?.optString("url", "")
            ?.takeIf { it.isNotBlank() }
            ?: arr.optJSONObject(0)?.optString("url", "").orEmpty()
    }

    private fun parseActions(actions: JSONArray?): List<LiveChatMessage> {
        if (actions == null || actions.length() == 0) return emptyList()
        val list = ArrayList<LiveChatMessage>()
        for (i in 0 until actions.length()) {
            val action = actions.optJSONObject(i) ?: continue
            val item = action.optJSONObject("addChatItemAction")?.optJSONObject("item") ?: continue

            item.optJSONObject("liveChatTextMessageRenderer")?.let { r ->
                val id = r.optString("id", "").ifBlank { "txt_${i}_${System.nanoTime()}" }
                val author = r.optJSONObject("authorName")?.optString("simpleText", "") ?: ""
                val photoUrl = pickThumbUrl(r.optJSONObject("authorPhoto"), preferSecond = true)
                val segs = extractSegments(r.optJSONObject("message"))
                if (author.isNotBlank() && segs.isNotEmpty()) {
                    val badgeInfo = extractBadges(r.optJSONArray("authorBadges"))
                    list.add(
                        LiveChatMessage(
                            id = id,
                            author = author,
                            authorPhotoUrl = photoUrl,
                            segments = segs,
                            role = badgeInfo.role,
                            isVerified = badgeInfo.isVerified,
                            badgeIconUrls = badgeInfo.iconUrls
                        )
                    )
                }
            }

            item.optJSONObject("liveChatPaidMessageRenderer")?.let { r ->
                val id = r.optString("id", "").ifBlank { "paid_${i}_${System.nanoTime()}" }
                val author = r.optJSONObject("authorName")?.optString("simpleText", "") ?: ""
                val photoUrl = pickThumbUrl(r.optJSONObject("authorPhoto"), preferSecond = true)
                val amount = r.optJSONObject("purchaseAmountText")?.optString("simpleText", "") ?: ""
                val segs = extractSegments(r.optJSONObject("message")).ifEmpty {
                    listOf(ChatSegment.Text("đã gửi Super Chat"))
                }
                if (author.isNotBlank()) {
                    list.add(
                        LiveChatMessage(
                            id = id,
                            author = author,
                            authorPhotoUrl = photoUrl,
                            segments = segs,
                            role = ChatRole.OWNER,
                            amountText = amount
                        )
                    )
                }
            }

            item.optJSONObject("liveChatMembershipItemRenderer")?.let { r ->
                val id = r.optString("id", "").ifBlank { "mem_${i}_${System.nanoTime()}" }
                val author = r.optJSONObject("authorName")?.optString("simpleText", "") ?: ""
                val photoUrl = pickThumbUrl(r.optJSONObject("authorPhoto"), preferSecond = true)
                val segs = extractSegments(r.optJSONObject("headerSubtext")).ifEmpty {
                    listOf(ChatSegment.Text("đã trở thành hội viên!"))
                }
                val badgeInfo = extractBadges(r.optJSONArray("authorBadges"))
                if (author.isNotBlank()) {
                    list.add(
                        LiveChatMessage(
                            id = id,
                            author = author,
                            authorPhotoUrl = photoUrl,
                            segments = segs,
                            role = ChatRole.MEMBER,
                            badgeIconUrls = badgeInfo.iconUrls,
                            isMembership = true
                        )
                    )
                }
            }
        }
        return list
    }

    private data class BadgeInfo(
        val role: ChatRole,
        val isVerified: Boolean,
        val iconUrls: List<String>
    )

    private fun extractBadges(badges: JSONArray?): BadgeInfo {
        if (badges == null || badges.length() == 0) return BadgeInfo(ChatRole.NORMAL, false, emptyList())
        var role = ChatRole.NORMAL
        var verified = false
        val icons = ArrayList<String>()
        for (i in 0 until badges.length()) {
            val b = badges.optJSONObject(i)?.optJSONObject("liveChatAuthorBadgeRenderer") ?: continue
            val iconType = b.optJSONObject("icon")?.optString("iconType", "") ?: ""
            when (iconType) {
                "OWNER" -> role = ChatRole.OWNER
                "MODERATOR" -> if (role != ChatRole.OWNER) role = ChatRole.MODERATOR
                "VERIFIED" -> verified = true
            }
            val thumbUrl = pickThumbUrl(b.optJSONObject("customThumbnail"), preferSecond = false)
            if (thumbUrl.isNotBlank()) {
                icons.add(thumbUrl)
                if (role == ChatRole.NORMAL) role = ChatRole.MEMBER
            }
        }
        return BadgeInfo(role, verified, icons)
    }

    private fun extractPlainText(obj: JSONObject?): String {
        if (obj == null) return ""
        val simple = obj.optString("simpleText", "")
        if (simple.isNotBlank()) return simple
        val runs = obj.optJSONArray("runs") ?: return ""
        val sb = StringBuilder()
        for (i in 0 until runs.length()) {
            sb.append(runs.optJSONObject(i)?.optString("text", "").orEmpty())
        }
        return sb.toString().trim()
    }

    private fun extractSegments(obj: JSONObject?): List<ChatSegment> {
        if (obj == null) return emptyList()
        val simple = obj.optString("simpleText", "")
        if (simple.isNotBlank()) return listOf(ChatSegment.Text(simple))
        val runs = obj.optJSONArray("runs") ?: return emptyList()
        val out = ArrayList<ChatSegment>()
        for (i in 0 until runs.length()) {
            val run = runs.optJSONObject(i) ?: continue
            val txt = run.optString("text", "")
            if (txt.isNotEmpty()) {
                out.add(ChatSegment.Text(txt))
                continue
            }
            val emoji = run.optJSONObject("emoji") ?: continue
            val isCustom = emoji.optBoolean("isCustomEmoji", false)
            val emojiId = emoji.optString("emojiId", "")
            val shortcut = emoji.optJSONArray("shortcuts")?.optString(0, "").orEmpty()
            val imgUrl = pickThumbUrl(emoji.optJSONObject("image"), preferSecond = false)

            // Standard Unicode emoji (e.g. "😂", "🔥") renders natively;
            // YouTube Live emojis (":face-blue-smiling:") & Channel stickers render inline via PNG!
            val isNativeUnicode = !isCustom &&
                emojiId.isNotBlank() &&
                !emojiId.startsWith("UC") &&
                !emojiId.startsWith(":") &&
                !emojiId.contains("/") &&
                emojiId.length <= 8 &&
                !emojiId.all { it.code < 128 }

            if (isNativeUnicode) {
                out.add(ChatSegment.Text(emojiId))
            } else if (imgUrl.isNotBlank()) {
                out.add(ChatSegment.Emoji(fallback = shortcut.ifBlank { " " }, imageUrl = imgUrl))
            } else if (shortcut.isNotBlank()) {
                out.add(ChatSegment.Text(shortcut))
            }
        }
        return out
    }

    private fun buildContext(): JSONObject {
        return JSONObject().put(
            "client",
            JSONObject().apply {
                put("clientName", "WEB")
                put("clientVersion", CLIENT_VERSION)
                put("hl", "vi")
                put("gl", "VN")
            }
        )
    }

    private fun getYoutubeCookie(): String? {
        return try {
            CookieManager.getInstance().getCookie("https://www.youtube.com")
                ?: CookieManager.getInstance().getCookie("https://m.youtube.com")
        } catch (_: Exception) {
            null
        }
    }

    private fun extractSapisid(cookie: String?): String? {
        if (cookie.isNullOrBlank()) return null
        val parts = cookie.split(';')
        var fallback: String? = null
        for (raw in parts) {
            val kv = raw.trim().split('=', limit = 2)
            if (kv.size != 2) continue
            when (kv[0].trim()) {
                "SAPISID" -> return kv[1].trim()
                "__Secure-3PAPISID" -> fallback = kv[1].trim()
            }
        }
        return fallback
    }

    private fun hasAuthCookie(): Boolean = !extractSapisid(getYoutubeCookie()).isNullOrBlank()

    private fun buildSapisidHash(sapisid: String): String {
        val ts = System.currentTimeMillis() / 1000L
        val input = "$ts $sapisid $ORIGIN"
        val digest = MessageDigest.getInstance("SHA-1").digest(input.toByteArray(Charsets.UTF_8))
        val hex = StringBuilder(digest.size * 2)
        for (b in digest) {
            hex.append(String.format("%02x", b))
        }
        return "SAPISIDHASH ${ts}_$hex"
    }

    private fun postInnerTube(path: String, body: JSONObject): JSONObject? {
        var conn: HttpURLConnection? = null
        return try {
            val url = URL("https://www.youtube.com$path")
            conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 8000
                readTimeout = 10000
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                setRequestProperty("User-Agent", DESKTOP_API_UA)
                setRequestProperty("Origin", ORIGIN)
                setRequestProperty("X-Origin", ORIGIN)
                setRequestProperty("Referer", "$ORIGIN/")
                setRequestProperty("X-YouTube-Client-Name", "1")
                setRequestProperty("X-YouTube-Client-Version", CLIENT_VERSION)
                val cookie = getYoutubeCookie()
                if (!cookie.isNullOrBlank()) {
                    setRequestProperty("Cookie", cookie)
                    extractSapisid(cookie)?.let { sapisid ->
                        setRequestProperty("Authorization", buildSapisidHash(sapisid))
                    }
                }
            }
            val bytes = body.toString().toByteArray(Charsets.UTF_8)
            conn.outputStream.use { it.write(bytes) }

            val code = conn.responseCode
            if (code !in 200..299) {
                try { conn.errorStream?.close() } catch (_: Exception) {}
                return null
            }
            val text = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            JSONObject(text)
        } catch (_: Exception) {
            null
        } finally {
            conn?.disconnect()
        }
    }

    companion object {
        private const val ORIGIN = "https://www.youtube.com"
        private const val CLIENT_VERSION = "2.20241220.01.00"
        private const val DESKTOP_API_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
        private const val INITIAL_RECENT_COUNT = 12
        private const val POLL_INTERVAL_MS = 1400L
    }
}
