package com.university.messenger.ui.chat

import android.view.Gravity
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.setPadding
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.university.messenger.R
import com.university.messenger.domain.api.ChannelDetailsResponse
import com.university.messenger.domain.api.ChannelMemberResponse
import com.university.messenger.ui.AvatarImages
import com.university.messenger.ui.dialogContent

internal fun AppCompatActivity.showChannelDetails(
    details: ChannelDetailsResponse,
    avatars: AvatarImages,
    memberAvatar: suspend (String) -> ByteArray?,
    onEdit: () -> Unit,
    onAdd: () -> Unit,
    onChangeAvatar: () -> Unit,
    onRemoveAvatar: () -> Unit,
    onRemoveMember: (ChannelMemberResponse) -> Unit,
) {
    val density = resources.displayMetrics.density
    val iconSize = (32 * density).toInt()
    val spacing = (12 * density).toInt()
    val content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    val channel = details.channel
    channel.description?.let { description ->
        content.addView(TextView(this).apply {
            text = description
            setPadding(0, 0, 0, spacing)
        })
    }
    content.addView(TextView(this).apply {
        text = resources.getQuantityString(R.plurals.chat_member_count, details.members.size, details.members.size)
        setPadding(0, 0, 0, spacing)
    })
    val dialog = MaterialAlertDialogBuilder(this)
        .setTitle(channel.title)
        .setView(dialogContent(content))
        .setPositiveButton(android.R.string.ok, null)
    if (channel.canManageMembers) {
        dialog.setNeutralButton(R.string.group_manage) { _, _ ->
            val actions = buildList {
                add(R.string.group_edit to onEdit)
                add(R.string.chat_add_member to onAdd)
                add(R.string.avatar_change to onChangeAvatar)
                if (channel.avatarVersion != null) add(R.string.avatar_remove to onRemoveAvatar)
            }
            MaterialAlertDialogBuilder(this)
                .setTitle(R.string.group_manage)
                .setItems(actions.map { getString(it.first) }.toTypedArray()) { _, position -> actions[position].second() }
                .setNegativeButton(R.string.cancel, null)
                .show()
        }
    }
    val shown = dialog.show()
    val icons = mutableListOf<ImageView>()
    for (member in details.members) {
        val row = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = (48 * density).toInt()
        }
        val icon = ImageView(this).apply {
            importantForAccessibility = ImageView.IMPORTANT_FOR_ACCESSIBILITY_NO
            scaleType = ImageView.ScaleType.CENTER_CROP
        }
        icons += icon
        row.addView(icon, LinearLayout.LayoutParams(iconSize, iconSize).apply { marginEnd = spacing })
        avatars.show(icon, member.avatarVersion) { memberAvatar(member.id) }
        row.addView(TextView(this).apply {
            text = if (member.owner) getString(R.string.chat_owner, member.displayName) else member.displayName
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        if (channel.canManageMembers && !member.owner) {
            row.addView(MaterialButton(this, null, com.google.android.material.R.attr.borderlessButtonStyle).apply {
                text = getString(R.string.group_remove)
                contentDescription = getString(R.string.group_remove_member, member.displayName)
                setPadding(spacing)
                setOnClickListener {
                    shown.dismiss()
                    onRemoveMember(member)
                }
            })
        }
        content.addView(row)
    }
    shown.setOnDismissListener { icons.forEach { avatars.clear(it) } }
}
