package com.university.messenger.ui.chat

import android.content.ClipData
import android.content.ClipboardManager
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.text.InputFilter
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.isVisible
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.university.messenger.R
import com.university.messenger.data.SessionStore
import com.university.messenger.databinding.ActivityChatBinding
import com.university.messenger.domain.api.ChannelDetailsResponse
import com.university.messenger.domain.api.MessageResponse
import com.university.messenger.domain.api.messageReactionEmoji
import com.university.messenger.domain.model.DeletionMode
import com.university.messenger.ui.AvatarImages
import com.university.messenger.ui.dialogContent
import com.university.messenger.ui.fitWindowContent
import com.university.messenger.ui.prepareAvatar
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

class ChatActivity : AppCompatActivity() {
    private val channelId: String by lazy { intent.getStringExtra(EXTRA_CHANNEL_ID).orEmpty() }
    private val viewModel: ChatViewModel by viewModels { ChatViewModelFactory(channelId) }
    private lateinit var binding: ActivityChatBinding
    private val avatars by lazy { AvatarImages(lifecycleScope) }
    private val adapter by lazy {
        MessageAdapter(::download, ::showActions, ::jumpTo, viewModel::react, avatars, viewModel::memberAvatar)
    }

    private fun download(message: MessageResponse) {
        val file = message.attachments.firstOrNull() ?: return
        viewModel.download(file.id, file.fileName, cacheDir) { saved ->
            Toast.makeText(this, getString(R.string.saved_file) + ": " + saved.name, Toast.LENGTH_SHORT).show()
        }
    }
    private val pickFile = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) sendPickedFile(uri)
    }
    private val pickAvatar = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) lifecycleScope.launch {
            val image = try {
                prepareAvatar(contentResolver, uri)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                Toast.makeText(this@ChatActivity, R.string.avatar_error, Toast.LENGTH_SHORT).show()
                return@launch
            }
            viewModel.setGroupAvatar(image) {}
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityChatBinding.inflate(layoutInflater)
        setContentView(binding.root)
        fitWindowContent(binding.root)
        binding.chatTitle.text = intent.getStringExtra(EXTRA_TITLE).orEmpty()
        binding.chatDetails.setOnClickListener { viewModel.refreshDetails(::showMembers) }
        binding.toolbar.setNavigationIcon(R.drawable.ic_chat_back)
        binding.toolbar.setNavigationContentDescription(R.string.chat_back)
        binding.toolbar.setNavigationOnClickListener { finish() }
        binding.toolbar.menu.add(R.string.chat_search).setOnMenuItemClickListener {
            showSearch()
            true
        }
        val leaveGroupItem = binding.toolbar.menu.add(R.string.chat_leave_group).apply {
            isVisible = false
            setOnMenuItemClickListener {
                confirmLeaveGroup()
                true
            }
        }
        if (intent.getBooleanExtra(EXTRA_MANAGE_MEMBERS, false)) {
            if (SessionStore.role == "TEACHER") {
                binding.toolbar.menu.add(R.string.group_mail).setOnMenuItemClickListener {
                    showGroupMail()
                    true
                }
            }
            binding.toolbar.menu.add(R.string.chat_add_member).setOnMenuItemClickListener {
                showAddMember()
                true
            }
        }
        binding.messageList.layoutManager = LinearLayoutManager(this).apply { stackFromEnd = true }
        binding.cancelReply.setOnClickListener { selectReply(null) }
        selectReply(viewModel.replyTarget)
        binding.messageList.adapter = adapter
        binding.sendButton.setOnClickListener {
            val draft = binding.messageInput.text.toString()
            val target = viewModel.replyTarget
            viewModel.send(draft, target?.id) { clearDraft(draft, target) }
        }
        binding.attachButton.setOnClickListener { pickFile.launch("*/*") }
        val groupFallback = R.drawable.ic_campus_chat
        avatars.clear(binding.chatAvatar, groupFallback)
        viewModel.details.observe(this) { details ->
            leaveGroupItem.isVisible = details.channel.kind == "GROUP" && !details.channel.canManageMembers
            binding.chatTitle.text = details.channel.title
            binding.chatMemberCount.text = resources.getQuantityString(
                R.plurals.chat_member_count, details.members.size, details.members.size,
            )
            if (details.channel.kind == "DIRECT") {
                val peer = details.members.firstOrNull { it.id != SessionStore.userId }
                avatars.show(binding.chatAvatar, peer?.avatarVersion) {
                    peer?.let { viewModel.memberAvatar(it.id) }
                }
            } else {
                avatars.show(binding.chatAvatar, details.channel.avatarVersion, groupFallback) { viewModel.groupAvatar() }
            }
            viewModel.state.value?.let(::renderMessages)
        }
        viewModel.leaveState.observe(this) { state ->
            leaveGroupItem.isEnabled = state == ChatViewModel.LeaveState.IDLE
            if (state == ChatViewModel.LeaveState.LEFT) finish()
        }
        viewModel.state.observe(this) { state ->
            renderMessages(state)
            binding.emptyText.visibility = if (state.messages.isEmpty()) View.VISIBLE else View.GONE
            binding.errorText.visibility = if (state.error == null) View.GONE else View.VISIBLE
            binding.errorText.text = state.error
        }
        viewModel.refresh()
    }

    override fun onResume() {
        super.onResume()
        if (::binding.isInitialized) viewModel.refreshDetails()
    }

    private fun confirmLeaveGroup() {
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.chat_leave_group)
            .setMessage(R.string.chat_leave_group_confirmation)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.chat_leave_group) { _, _ -> viewModel.leaveGroup() }
            .show()
    }

    private fun renderMessages(state: ChatState) {
        val atBottom = !binding.messageList.canScrollVertically(1)
        adapter.submit(state.messages, viewModel.details.value?.members.orEmpty()) {
            if (atBottom && adapter.itemCount > 0) binding.messageList.scrollToPosition(adapter.itemCount - 1)
        }
    }

    private fun showMembers(details: ChannelDetailsResponse) {
        showChannelDetails(
            details, avatars, viewModel::memberAvatar,
            onEdit = { showGroupEditor(details.channel) },
            onAdd = ::showAddMember,
            onChangeAvatar = { pickAvatar.launch("image/*") },
            onRemoveAvatar = { viewModel.setGroupAvatar(null) {} },
            onRemoveMember = { member ->
                MaterialAlertDialogBuilder(this)
                    .setMessage(getString(R.string.group_remove_confirm, member.displayName))
                    .setNegativeButton(R.string.cancel, null)
                    .setPositiveButton(R.string.group_remove) { _, _ ->
                        viewModel.removeMember(member.id) { viewModel.refreshDetails(::showMembers) }
                    }
                    .show()
            },
        )
    }

    private fun showGroupEditor(channel: com.university.messenger.domain.api.ChannelResponse) {
        val form = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val name = EditText(this).apply {
            setSingleLine()
            hint = getString(R.string.group_name)
            filters = arrayOf(InputFilter.LengthFilter(120))
            setText(channel.title)
        }
        val description = EditText(this).apply {
            hint = getString(R.string.group_description)
            filters = arrayOf(InputFilter.LengthFilter(500))
            setText(channel.description.orEmpty())
        }
        form.addView(name)
        form.addView(description)
        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(R.string.group_edit)
            .setView(dialogContent(form))
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.save, null)
            .show()
        val save = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
        save.setOnClickListener {
            val title = name.text.toString().trim()
            if (title.length < 2) {
                name.error = getString(R.string.group_name_error)
                return@setOnClickListener
            }
            dialog.dismiss()
            viewModel.updateGroup(title, description.text.toString()) {}
        }
    }

    private fun sendPickedFile(uri: Uri) {
        val caption = binding.messageInput.text?.toString().orEmpty()
        var name = "plik"
        var size = 0L
        contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (nameIndex >= 0) name = cursor.getString(nameIndex) ?: name
                if (sizeIndex >= 0 && !cursor.isNull(sizeIndex)) size = cursor.getLong(sizeIndex)
            }
        }
        val target = viewModel.replyTarget
        viewModel.sendFile(name, size, caption, target?.id, { clearDraft(caption, target) }) {
            contentResolver.openInputStream(uri) ?: error("Cannot open file")
        }
    }

    private fun clearDraft(text: String, target: MessageResponse?) {
        if (binding.messageInput.text.toString() != text || viewModel.replyTarget != target) return
        binding.messageInput.setText("")
        selectReply(null)
    }

    private fun selectReply(message: MessageResponse?) {
        viewModel.replyTarget = message
        binding.replyBar.isVisible = message != null
        binding.replyDraft.text = message?.let { replyPreview(it) }
    }

    private fun jumpTo(id: String) {
        val position = adapter.currentList.indexOfFirst { it.message.id == id }
        if (position >= 0) binding.messageList.smoothScrollToPosition(position)
        else Toast.makeText(this, R.string.chat_reply_unavailable, Toast.LENGTH_SHORT).show()
    }

    private fun showActions(message: MessageResponse) {
        val actions = mutableListOf(
            getString(R.string.chat_reply) to {
                selectReply(message)
                binding.messageInput.requestFocus()
                getSystemService(InputMethodManager::class.java)
                    .showSoftInput(binding.messageInput, InputMethodManager.SHOW_IMPLICIT)
                Unit
            },
            getString(R.string.chat_react) to {
                val selected = message.reactions[SessionStore.userId]
                val options = messageReactionEmoji.map { if (it == selected) "$it ✓" else it }
                MaterialAlertDialogBuilder(this)
                    .setTitle(R.string.chat_react)
                    .setItems(options.toTypedArray()) { _, index -> viewModel.react(message, messageReactionEmoji[index]) }
                    .show()
                Unit
            },
        )
        if (message.authorId == SessionStore.userId) {
            if (message.body.isNotBlank() && SessionStore.role == "TEACHER" &&
                intent.getBooleanExtra(EXTRA_MANAGE_MEMBERS, false)) {
                actions += getString(R.string.group_mail_from_message) to { showGroupMail(message.body) }
            }
            actions += getString(R.string.chat_edit) to { showEdit(message) }
            actions += getString(R.string.chat_delete) to { showDelete(message) }
        }
        if (message.body.isNotBlank()) {
            actions += getString(R.string.chat_copy) to {
                getSystemService(ClipboardManager::class.java)
                    .setPrimaryClip(ClipData.newPlainText(getString(R.string.message_hint), message.body))
            }
        }
        MaterialAlertDialogBuilder(this)
            .setItems(actions.map { it.first }.toTypedArray()) { _, index -> actions[index].second() }
            .show()
    }

    private fun showSearch() {
        val input = EditText(this).apply {
            hint = getString(R.string.chat_search_hint)
            filters = arrayOf(InputFilter.LengthFilter(120))
            setSingleLine()
        }
        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(R.string.chat_search)
            .setView(dialogContent(input))
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.chat_search, null)
            .show()
        val search = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
        search.setOnClickListener {
            val query = input.text.toString().trim()
            if (query.isBlank()) {
                input.error = getString(R.string.chat_search_hint)
                return@setOnClickListener
            }
            search.isEnabled = false
            viewModel.search(query, { results ->
                if (dialog.isShowing) {
                    dialog.dismiss()
                    showSearchResults(results.asReversed())
                }
            }, { error ->
                input.error = error ?: getString(R.string.chat_search_error)
                search.isEnabled = true
            })
        }
    }

    private fun showSearchResults(results: List<MessageResponse>) {
        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(R.string.chat_search_results)
            .setNegativeButton(R.string.cancel, null)
        if (results.isEmpty()) {
            dialog.setMessage(R.string.chat_search_empty)
        } else {
            dialog.setItems(results.map { replyPreview(it) }.toTypedArray()) { _, index ->
                val message = results[index]
                if (adapter.currentList.any { it.message.id == message.id }) {
                    jumpTo(message.id)
                } else {
                    val details = MaterialAlertDialogBuilder(this)
                        .setTitle(message.authorName)
                        .setMessage(listOf(message.body, message.attachments.joinToString("\n") { it.fileName })
                            .filter { it.isNotBlank() }.joinToString("\n\n"))
                        .setNegativeButton(R.string.cancel, null)
                    if (message.attachments.isNotEmpty()) {
                        details.setPositiveButton(R.string.chat_download) { _, _ -> download(message) }
                    }
                    details.show()
                }
            }
        }
        dialog.show()
    }

    private fun showGroupMail(draft: String = "") {
        val subject = EditText(this).apply {
            hint = getString(R.string.group_mail_subject)
            setSingleLine()
            filters = arrayOf(InputFilter.LengthFilter(120))
            setText(getString(R.string.group_mail_template, binding.chatTitle.text.toString().take(90)))
        }
        val body = EditText(this).apply {
            hint = getString(R.string.group_mail_body)
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
            filters = arrayOf(InputFilter.LengthFilter(4000))
            minLines = 3
            maxLines = 8
            setText(draft)
        }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val inset = (20 * resources.displayMetrics.density).toInt()
            setPadding(inset, 0, inset, 0)
            addView(subject)
            addView(body)
        }
        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(R.string.group_mail)
            .setMessage(R.string.group_mail_help)
            .setView(dialogContent(content))
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.send, null)
            .show()
        val send = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
        send.setOnClickListener {
            val title = subject.text.toString().trim()
            val text = body.text.toString().trim()
            if (title.isBlank() || text.isBlank()) {
                body.error = getString(R.string.group_mail_required)
                return@setOnClickListener
            }
            send.isEnabled = false
            dialog.setCancelable(false)
            dialog.getButton(AlertDialog.BUTTON_NEGATIVE).isEnabled = false
            viewModel.sendGroupMail(title, text, { result ->
                dialog.dismiss()
                Toast.makeText(this, getString(R.string.group_mail_result, result.accepted, result.failed), Toast.LENGTH_LONG).show()
            }, { error ->
                body.error = error ?: getString(R.string.group_mail_error)
                send.isEnabled = true
                dialog.setCancelable(true)
                dialog.getButton(AlertDialog.BUTTON_NEGATIVE).isEnabled = true
            })
        }
    }

    private fun showAddMember() {
        val input = EditText(this).apply {
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
            hint = getString(R.string.email)
            setSingleLine()
        }
        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(R.string.chat_add_member)
            .setView(dialogContent(input))
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.chat_add_member, null)
            .show()
        val add = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
        add.setOnClickListener {
            add.isEnabled = false
            viewModel.addMember(input.text.toString(), {
                dialog.dismiss()
                Toast.makeText(this, R.string.chat_member_added, Toast.LENGTH_SHORT).show()
            }, { error ->
                input.error = error ?: getString(R.string.chat_member_error)
                add.isEnabled = true
            })
        }
    }

    private fun showEdit(message: MessageResponse) {
        val input = EditText(this).apply {
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
            filters = arrayOf(InputFilter.LengthFilter(4000))
            setText(message.body)
            setSelection(length())
        }
        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(R.string.chat_edit)
            .setView(dialogContent(input))
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.save, null)
            .show()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val body = input.text.toString().trim()
            if (body.isBlank() && message.attachments.isEmpty()) {
                input.error = getString(R.string.chat_body_required)
            } else {
                viewModel.edit(message, body)
                dialog.dismiss()
            }
        }
    }

    private fun showDelete(message: MessageResponse) {
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.chat_delete)
            .setMessage(R.string.chat_delete_help)
            .setNegativeButton(R.string.cancel, null)
            .setNeutralButton(R.string.chat_hide) { _, _ ->
                if (viewModel.replyTarget?.id == message.id) selectReply(null)
                viewModel.delete(message, DeletionMode.SOFT)
            }
            .setPositiveButton(R.string.chat_delete_forever) { _, _ ->
                if (viewModel.replyTarget?.id == message.id) selectReply(null)
                viewModel.delete(message, DeletionMode.HARD)
            }
            .show()
    }

    companion object {
        const val EXTRA_CHANNEL_ID = "channel_id"
        const val EXTRA_TITLE = "title"
        const val EXTRA_MANAGE_MEMBERS = "manage_members"
    }
}
