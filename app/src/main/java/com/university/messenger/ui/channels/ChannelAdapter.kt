package com.university.messenger.ui.channels

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.core.view.isVisible
import androidx.recyclerview.widget.RecyclerView
import com.university.messenger.R
import com.university.messenger.databinding.ItemChannelBinding
import com.university.messenger.domain.api.ChannelResponse
import com.university.messenger.ui.AvatarImages
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

internal class ChannelAdapter(
    private val avatars: AvatarImages,
    private val groupAvatar: suspend (String) -> ByteArray?,
    private val onClick: (ChannelResponse) -> Unit,
) : RecyclerView.Adapter<ChannelAdapter.Holder>() {
    private val items = mutableListOf<ChannelResponse>()
    private val clock = DateTimeFormatter.ofPattern("HH:mm").withZone(ZoneId.systemDefault())

    fun submit(data: List<ChannelResponse>) {
        items.clear()
        items.addAll(data)
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val binding = ItemChannelBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return Holder(binding)
    }

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val item = items[position]
        val binding = holder.binding
        avatars.show(binding.channelAvatar, item.avatarVersion, R.drawable.ic_campus_chat) { groupAvatar(item.id) }
        binding.channelTitle.text = item.title
        binding.channelKind.setText(if (item.kind == "DIRECT") R.string.direct_label else R.string.group_label)
        val latest = item.lastMessage
        if (latest == null) {
            binding.lastMessageAuthor.setText(R.string.channel_no_messages)
        } else {
            binding.lastMessageAuthor.text = latest.authorName
        }
        val time = latest?.let { runCatching { clock.format(Instant.parse(it.createdAt)) }.getOrNull() }
        binding.lastMessageTime.text = time
        binding.lastMessageTime.isVisible = time != null
        binding.root.setOnClickListener { onClick(item) }
    }

    override fun getItemCount(): Int = items.size

    override fun onViewRecycled(holder: Holder) {
        avatars.clear(holder.binding.channelAvatar, R.drawable.ic_campus_chat)
        super.onViewRecycled(holder)
    }

    class Holder(val binding: ItemChannelBinding) : RecyclerView.ViewHolder(binding.root)
}
