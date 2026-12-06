package com.university.messenger.ui.chat

import android.content.ClipData
import android.content.ClipboardManager
import android.content.res.ColorStateList
import android.net.Uri
import android.view.Gravity
import android.view.inputmethod.InputMethodManager
import android.widget.FrameLayout
import android.widget.EditText
import android.widget.LinearLayout
import com.university.messenger.domain.api.GroupMailResult
import android.text.InputFilter
import com.university.messenger.domain.model.DeletionMode
import androidx.appcompat.app.AlertDialog
import androidx.core.view.isVisible
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import com.google.android.material.chip.Chip
import com.university.messenger.data.SessionStore
import com.university.messenger.domain.api.messageReactionEmoji
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import com.university.messenger.ui.fitWindowContent
import com.university.messenger.ui.dialogContent
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import androidx.core.content.ContextCompat
import android.os.Bundle
import android.provider.OpenableColumns
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.university.messenger.R
import com.university.messenger.data.MessengerGraph
import com.university.messenger.data.MessengerRepository
import com.university.messenger.databinding.ActivityChatBinding
import com.university.messenger.databinding.ItemMessageBinding
import com.university.messenger.domain.api.MessageResponse
import com.university.messenger.domain.api.ChannelDetailsResponse
import com.university.messenger.domain.api.ChannelMemberResponse
import com.university.messenger.domain.api.LiveEvent
import com.university.messenger.domain.policy.FileUploadPolicy
import com.university.messenger.domain.policy.UploadDecision
import com.university.messenger.ui.AvatarImages
import com.university.messenger.ui.prepareAvatar
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.io.File
import java.io.InputStream

data class ChatState(
    val loading: Boolean = false,
    val messages: List<MessageResponse> = emptyList(),
    val error: String? = null,
)

class ChatViewModel(
    private val repository: MessengerRepository,
    private val channelId: String,
) : ViewModel() {
    enum class LeaveState { IDLE, LEAVING, LEFT }

    private val stateHolder = MutableLiveData(ChatState())
    val state: LiveData<ChatState> = stateHolder
    private val detailsHolder = MutableLiveData<ChannelDetailsResponse>()
    val details: LiveData<ChannelDetailsResponse> = detailsHolder
    private val leaveStateHolder = MutableLiveData(LeaveState.IDLE)
    val leaveState: LiveData<LeaveState> = leaveStateHolder
    private val policy = FileUploadPolicy()
    var replyTarget: MessageResponse? = null
    private var refreshJob: Job? = null
    private var refreshPending = false

    init {
        viewModelScope.launch {
            while (isActive) {
                try {
                    repository.listen(channelId, ::applyLive)
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    // The socket drops when the server is restarted. Try again.
                }
                delay(2_000)
            }
        }
    }

    fun refresh() {
        refreshPending = true
        if (refreshJob?.isActive == true) return
        refreshJob = viewModelScope.launch {
            while (refreshPending) {
                refreshPending = false
                runCatching { repository.messages(channelId) }
                    .onSuccess { history ->
                        if (!refreshPending) stateHolder.value = ChatState(messages = history)
                    }
                    .onFailure { showError(it) }
            }
        }
    }

    fun send(body: String, replyToId: String?, onSent: () -> Unit) {
        val text = body.trim()
        if (text.isEmpty()) return
        viewModelScope.launch {
            runCatching { repository.sendMessage(channelId, text, replyToId) }
                .onSuccess {
                    onSent()
                    refresh()
                }
                .onFailure { showError(it) }
        }
    }

    fun search(query: String, onResults: (List<MessageResponse>) -> Unit, onError: (String?) -> Unit) {
        viewModelScope.launch {
            runCatching { repository.messages(channelId, query) }
                .onSuccess(onResults)
                .onFailure {
                    if (it is CancellationException) throw it
                    onError(it.message)
                }
        }
    }

    fun sendGroupMail(subject: String, body: String, onResult: (GroupMailResult) -> Unit, onError: (String?) -> Unit) {
        viewModelScope.launch {
            runCatching { repository.sendGroupMail(channelId, subject, body) }
                .onSuccess(onResult)
                .onFailure {
                    if (it is CancellationException) throw it
                    onError(it.message)
                }
        }
    }

    fun addMember(email: String, onAdded: () -> Unit, onError: (String?) -> Unit) {
        viewModelScope.launch {
            runCatching { repository.addChannelMember(channelId, email) }
                .onSuccess { refreshDetails(); onAdded() }
                .onFailure {
                    if (it is CancellationException) throw it
                    onError(it.message)
                }
        }
    }

    fun refreshDetails(onLoaded: (ChannelDetailsResponse) -> Unit = {}) {
        viewModelScope.launch {
            runCatching { repository.channelDetails(channelId) }
                .onSuccess { detailsHolder.value = it; onLoaded(it) }
                .onFailure(::showError)
        }
    }

    fun updateGroup(name: String, description: String?, onDone: () -> Unit) =
        changeGroup(onDone) { repository.updateGroup(channelId, name, description) }

    fun setGroupAvatar(image: ByteArray?, onDone: () -> Unit) =
        changeGroup(onDone) { repository.setGroupAvatar(channelId, image) }

    fun removeMember(memberId: String, onDone: () -> Unit) =
        changeGroup(onDone) { repository.removeGroupMember(channelId, memberId) }

    fun leaveGroup() {
        if (leaveStateHolder.value != LeaveState.IDLE) return
        leaveStateHolder.value = LeaveState.LEAVING
        viewModelScope.launch {
            runCatching { repository.leaveGroup(channelId) }
                .onSuccess { leaveStateHolder.value = LeaveState.LEFT }
                .onFailure {
                    showError(it)
                    leaveStateHolder.value = LeaveState.IDLE
                }
        }
    }

    suspend fun groupAvatar() = repository.groupAvatar(channelId)
    suspend fun memberAvatar(memberId: String) = repository.memberAvatar(channelId, memberId)

    private fun changeGroup(onDone: () -> Unit, action: suspend () -> Unit) {
        viewModelScope.launch {
            runCatching { action() }
                .onSuccess { refreshDetails(); onDone() }
                .onFailure(::showError)
        }
    }

    fun edit(message: MessageResponse, body: String) {
        viewModelScope.launch {
            runCatching { repository.editMessage(message.id, body) }
                .onSuccess { refresh() }
                .onFailure { showError(it) }
        }
    }

    fun delete(message: MessageResponse, mode: DeletionMode) {
        viewModelScope.launch {
            runCatching { repository.deleteMessage(message.id, mode) }
                .onSuccess {
                    if (replyTarget?.id == message.id) replyTarget = null
                    refresh()
                }
                .onFailure { showError(it) }
        }
    }

    fun react(message: MessageResponse, emoji: String) {
        val selected = message.reactions[SessionStore.userId]
        viewModelScope.launch {
            runCatching { repository.react(message.id, emoji.takeUnless { it == selected }) }
                .onSuccess { refresh() }
                .onFailure { showError(it) }
        }
    }

    private fun showError(error: Throwable) {
        if (error is CancellationException) throw error
        stateHolder.value = stateHolder.value?.copy(error = error.message)
    }

    fun sendFile(
        name: String,
        size: Long,
        caption: String,
        replyToId: String?,
        onSent: () -> Unit,
        open: () -> InputStream,
    ) {
        when (val decision = policy.evaluate(name, size.takeIf { it > 0L })) {
            is UploadDecision.Rejected -> stateHolder.value = stateHolder.value?.copy(error = decision.reason)
            UploadDecision.Accepted -> viewModelScope.launch {
                runCatching {
                    open().use { source ->
                        repository.upload(channelId, name, size, caption, source, replyToId)
                    }
                }.onSuccess {
                    onSent()
                    refresh()
                }.onFailure { showError(it) }
            }
        }
    }

    fun download(attachmentId: String, fileName: String, cacheDir: File, onSaved: (File) -> Unit) {
        viewModelScope.launch {
            val target = File(cacheDir, fileName.substringAfterLast('/'))
            runCatching { repository.download(attachmentId, target) }
                .onSuccess { onSaved(target) }
                .onFailure { stateHolder.value = stateHolder.value?.copy(error = it.message) }
        }
    }

    private fun applyLive(event: LiveEvent) {
        if (event.type in setOf("ready", "message", "deleted")) refresh()
        if (event.type == "ready" || event.type == "channel") refreshDetails()
        if (event.type == "channel") refresh()
    }
}

class ChatViewModelFactory(private val channelId: String) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        return ChatViewModel(MessengerGraph.repository, channelId) as T
    }
}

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

private fun android.content.Context.replyPreview(message: MessageResponse): String {
    val excerpt = message.body.ifBlank { message.attachments.firstOrNull()?.fileName.orEmpty() }
    return getString(R.string.chat_reply_preview, message.authorName, excerpt.take(160))
}

private data class MessageRow(val message: MessageResponse, val reply: MessageResponse?, val avatarVersion: String?)

private class MessageAdapter(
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
