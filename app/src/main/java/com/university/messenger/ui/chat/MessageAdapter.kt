package com.university.messenger.ui.chat

import android.content.Context
import android.content.res.ColorStateList
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.chip.Chip
import com.university.messenger.R
import com.university.messenger.data.SessionStore
import com.university.messenger.databinding.ItemMessageBinding
import com.university.messenger.domain.api.ChannelMemberResponse
import com.university.messenger.domain.api.MessageResponse
import com.university.messenger.domain.api.messageReactionEmoji
import com.university.messenger.ui.AvatarImages
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

internal fun Context.replyPreview(message: MessageResponse): String {
    val excerpt = message.body.ifBlank { message.attachments.firstOrNull()?.fileName.orEmpty() }
    return getString(R.string.chat_reply_preview, message.authorName, excerpt.take(160))
}

internal data class MessageRow(val message: MessageResponse, val reply: MessageResponse?, val avatarVersion: String?)

internal class MessageAdapter(
    private val onDownload: (MessageResponse) -> Unit,
    private val onActions: (MessageResponse) -> Unit,
    private val onQuote: (String) -> Unit,
    private val onReact: (MessageResponse, String) -> Unit,
    private val avatars: AvatarImages,
    private val memberAvatar: suspend (String) -> ByteArray?,
) : ListAdapter<MessageRow, MessageAdapter.Holder>(object : DiffUtil.ItemCallback<MessageRow>() {
    override fun areItemsTheSame(old: MessageRow, new: MessageRow) = old.message.id == new.message.id
    override fun areContentsTheSame(old: MessageRow, new: MessageRow) = old == new
}) {
    private val clock = DateTimeFormatter.ofPattern("HH:mm").withZone(ZoneId.systemDefault())

    fun submit(data: List<MessageResponse>, members: List<ChannelMemberResponse>, onCommitted: () -> Unit) {
        val byId = data.associateBy { it.id }
        val avatarVersions = members.associate { it.id to it.avatarVersion }
        submitList(data.map { message ->
            val version = if (message.authorId in avatarVersions) avatarVersions[message.authorId] else message.authorAvatarVersion
            MessageRow(message, byId[message.replyToId], version)
        }) { onCommitted() }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val binding = ItemMessageBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return Holder(binding)
    }

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val (message, reply, avatarVersion) = getItem(position)
        val binding = holder.binding
        val context = binding.root.context
        val own = message.authorId == SessionStore.userId
        val bubble = binding.bubble
        val gutter = (48 * context.resources.displayMetrics.density).toInt()
        val maxTextWidth = ((context.resources.configuration.screenWidthDp - 96).coerceAtLeast(120) * context.resources.displayMetrics.density).toInt()
        listOf(binding.body, binding.files, binding.quote).forEach { it.maxWidth = maxTextWidth }
        binding.author.maxWidth = maxTextWidth - (30 * context.resources.displayMetrics.density).toInt()
        bubble.layoutParams = (bubble.layoutParams as FrameLayout.LayoutParams).apply {
            gravity = if (own) Gravity.END else Gravity.START
            marginStart = if (own) gutter else 0
            marginEnd = if (own) 0 else gutter
        }
        bubble.setBackgroundResource(if (own) R.drawable.chat_outgoing else R.drawable.chat_incoming)
        val actions = View.OnLongClickListener {
            onActions(message)
            true
        }
        bubble.setOnClickListener { onActions(message) }
        bubble.setOnLongClickListener(actions)
        binding.body.setOnLongClickListener(actions)
        binding.files.setOnLongClickListener(actions)
        binding.quote.setOnLongClickListener(actions)
        binding.author.text = message.authorName
        avatars.show(binding.authorAvatar, avatarVersion) { memberAvatar(message.authorId) }
        binding.body.isVisible = message.body.isNotBlank()
        binding.body.text = message.body
        binding.quote.isVisible = message.replyToId != null
        binding.quote.text = reply?.let { context.replyPreview(it) } ?: context.getString(R.string.chat_reply_unavailable)
        binding.quote.setOnClickListener { message.replyToId?.let(onQuote) }
        binding.files.isVisible = message.attachments.isNotEmpty()
        binding.files.text = message.attachments.joinToString("\n") { "📎 ${it.fileName}" }
        binding.files.setOnClickListener { onDownload(message) }
        val time = runCatching { clock.format(Instant.parse(message.createdAt)) }
            .getOrDefault(message.createdAt.take(16).replace('T', ' '))
        binding.meta.text = if (message.createdAt == message.updatedAt) time else context.getString(R.string.chat_edited, time)

        val counts = message.reactions.values.groupingBy { it }.eachCount()
        binding.reactions.removeAllViews()
        binding.reactions.isVisible = counts.isNotEmpty()
        for ((emoji, count) in counts.entries.sortedBy { messageReactionEmoji.indexOf(it.key) }) {
            val selected = message.reactions[SessionStore.userId] == emoji
            binding.reactions.addView(Chip(context).apply {
                text = context.getString(R.string.reaction_count, emoji, count)
                isSelected = selected
                setTextColor(ContextCompat.getColor(context, R.color.text))
                chipBackgroundColor = ColorStateList.valueOf(ContextCompat.getColor(context, if (selected) R.color.outgoing else R.color.accent_soft))
                setOnClickListener { onReact(message, emoji) }
            })
        }
    }

    override fun onViewRecycled(holder: Holder) {
        avatars.clear(holder.binding.authorAvatar)
        super.onViewRecycled(holder)
    }

    class Holder(val binding: ItemMessageBinding) : RecyclerView.ViewHolder(binding.root)
}
