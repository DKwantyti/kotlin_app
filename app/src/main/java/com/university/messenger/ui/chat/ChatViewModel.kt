package com.university.messenger.ui.chat

import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.university.messenger.data.MessengerGraph
import com.university.messenger.data.MessengerRepository
import com.university.messenger.data.SessionStore
import com.university.messenger.domain.api.ChannelDetailsResponse
import com.university.messenger.domain.api.GroupMailResult
import com.university.messenger.domain.api.LiveEvent
import com.university.messenger.domain.api.MessageResponse
import com.university.messenger.domain.model.DeletionMode
import com.university.messenger.domain.policy.FileUploadPolicy
import com.university.messenger.domain.policy.UploadDecision
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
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
