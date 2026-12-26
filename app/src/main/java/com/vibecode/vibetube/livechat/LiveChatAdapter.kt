package com.vibecode.vibetube.livechat

import android.graphics.Color
import android.graphics.Typeface
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.view.LayoutInflater
import android.view.ViewGroup
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.vibecode.vibetube.R

/**
 * Single-TextView RecyclerView adapter for 90fps live chat scrolling on entry-level chips.
 * Caps kept messages to 150 items to keep RAM usage constant (~1MB) even on 50K-viewer streams.
 */
class LiveChatAdapter : RecyclerView.Adapter<LiveChatAdapter.ChatViewHolder>() {

    private val items = ArrayList<LiveChatMessage>(160)

    class ChatViewHolder(val tvMessage: TextView) : RecyclerView.ViewHolder(tvMessage)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ChatViewHolder {
        val tv = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_live_chat_message, parent, false) as TextView
        return ChatViewHolder(tv)
    }

    override fun getItemCount(): Int = items.size

    override fun onBindViewHolder(holder: ChatViewHolder, position: Int) {
        val msg = items[position]
        val tv = holder.tvMessage

        val ssb = SpannableStringBuilder()

        if (msg.amountText.isNotEmpty()) {
            val amtStart = ssb.length
            ssb.append("★ ${msg.amountText}  ")
            ssb.setSpan(ForegroundColorSpan(COLOR_OWNER), amtStart, ssb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            ssb.setSpan(StyleSpan(Typeface.BOLD), amtStart, ssb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }

        val authorColor = when (msg.role) {
            ChatRole.OWNER -> COLOR_OWNER
            ChatRole.MODERATOR -> COLOR_MOD
            ChatRole.MEMBER -> COLOR_MEMBER
            ChatRole.NORMAL -> COLOR_AUTHOR
        }
        val authorStart = ssb.length
        ssb.append(msg.author)
        ssb.setSpan(ForegroundColorSpan(authorColor), authorStart, ssb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        ssb.setSpan(StyleSpan(Typeface.BOLD), authorStart, ssb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)

        if (msg.badgeLabel.isNotEmpty() && msg.amountText.isEmpty()) {
            val bStart = ssb.length
            ssb.append(" · ${msg.badgeLabel}")
            ssb.setSpan(ForegroundColorSpan(authorColor), bStart, ssb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }

        ssb.append("  ")
        val textStart = ssb.length
        ssb.append(msg.text)
        val textColor = if (msg.isMembership) COLOR_MEMBER else COLOR_TEXT
        ssb.setSpan(ForegroundColorSpan(textColor), textStart, ssb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)

        tv.text = ssb
        tv.setBackgroundColor(
            when {
                msg.amountText.isNotEmpty() -> BG_SUPERCHAT
                msg.isMembership -> BG_MEMBERSHIP
                else -> Color.TRANSPARENT
            }
        )
    }

    fun replaceAll(newItems: List<LiveChatMessage>) {
        items.clear()
        val startIdx = (newItems.size - MAX_ITEMS).coerceAtLeast(0)
        for (i in startIdx until newItems.size) {
            items.add(newItems[i])
        }
        notifyDataSetChanged()
    }

    fun appendMessages(newItems: List<LiveChatMessage>) {
        if (newItems.isEmpty()) return
        val startPos = items.size
        items.addAll(newItems)
        notifyItemRangeInserted(startPos, newItems.size)

        val overflow = items.size - MAX_ITEMS
        if (overflow > 0) {
            items.subList(0, overflow).clear()
            notifyItemRangeRemoved(0, overflow)
        }
    }

    fun clear() {
        val count = items.size
        if (count > 0) {
            items.clear()
            notifyItemRangeRemoved(0, count)
        }
    }

    companion object {
        private const val MAX_ITEMS = 150
        private val COLOR_AUTHOR = Color.parseColor("#A1A1AA")
        private val COLOR_TEXT = Color.parseColor("#F4F4F5")
        private val COLOR_OWNER = Color.parseColor("#FACC15")
        private val COLOR_MOD = Color.parseColor("#60A5FA")
        private val COLOR_MEMBER = Color.parseColor("#4ADE80")
        private val BG_SUPERCHAT = Color.parseColor("#24FACC15")
        private val BG_MEMBERSHIP = Color.parseColor("#1A4ADE80")
    }
}
