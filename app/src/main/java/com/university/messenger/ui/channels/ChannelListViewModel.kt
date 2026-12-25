package com.university.messenger.ui.channels

import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.university.messenger.data.MessengerGraph
import com.university.messenger.data.MessengerRepository
import com.university.messenger.domain.api.ChannelResponse
import com.university.messenger.domain.api.MailPreferences
import com.university.messenger.domain.api.UserResponse
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

data class ChannelScreenState(
    val loading: Boolean = false,
    val channels: List<ChannelResponse> = emptyList(),
    val error: String? = null,
    val opened: ChannelResponse? = null,
)

class ChannelListViewModel(private val repository: MessengerRepository) : ViewModel() {
    private val stateHolder = MutableLiveData(ChannelScreenState())
    val state: LiveData<ChannelScreenState> = stateHolder

    fun refresh() {
        viewModelScope.launch {
            stateHolder.value = ChannelScreenState(loading = true)
            runCatching { repository.channels() }
                .onSuccess { stateHolder.value = ChannelScreenState(channels = it) }
                .onFailure { stateHolder.value = ChannelScreenState(error = it.message) }
        }
    }

    fun createGroup(name: String) {
        viewModelScope.launch {
            runCatching { repository.createGroup(name) }
                .onSuccess { refresh() }
                .onFailure { stateHolder.value = stateHolder.value?.copy(error = it.message) }
        }
    }

    fun loadProfile(onReady: (UserResponse) -> Unit) {
        viewModelScope.launch {
            runCatching { repository.profile() }
                .onSuccess(onReady)
                .onFailure { stateHolder.value = stateHolder.value?.copy(error = it.message) }
        }
    }

    suspend fun profileAvatar() = repository.profileAvatar()
    suspend fun groupAvatar(id: String) = repository.groupAvatar(id)

    fun changeProfileAvatar(image: ByteArray?, onSaved: () -> Unit) {
        viewModelScope.launch {
            runCatching { repository.setProfileAvatar(image) }
                .onSuccess { onSaved() }
                .onFailure(::showMailError)
        }
    }

    fun loadMailPreferences(onReady: (MailPreferences) -> Unit) {
        viewModelScope.launch {
            runCatching { repository.mailPreferences() }.onSuccess(onReady).onFailure(::showMailError)
        }
    }

    fun resendVerification(onComplete: () -> Unit) {
        viewModelScope.launch {
            runCatching { repository.resendVerification() }
                .onSuccess { onComplete() }
                .onFailure(::showMailError)
        }
    }

    fun updateMailPreferences(enabled: Boolean, onComplete: () -> Unit) {
        viewModelScope.launch {
            runCatching { repository.updateMailPreferences(enabled) }
                .onSuccess { onComplete() }
                .onFailure(::showMailError)
        }
    }

    private fun showMailError(error: Throwable) {
        if (error is CancellationException) throw error
        stateHolder.value = stateHolder.value?.copy(error = error.message)
    }

    fun updateProfile(name: String, onSaved: () -> Unit, onError: (String?) -> Unit) {
        viewModelScope.launch {
            runCatching { repository.updateProfile(name) }
                .onSuccess { onSaved() }
                .onFailure { onError(it.message) }
        }
    }

    fun loadTeachers(onReady: (List<UserResponse>) -> Unit) {
        viewModelScope.launch {
            runCatching { repository.teachers() }
                .onSuccess { onReady(it) }
                .onFailure { stateHolder.value = stateHolder.value?.copy(error = it.message) }
        }
    }

    fun openDirect(userId: String) {
        viewModelScope.launch {
            runCatching { repository.openDirect(userId) }
                .onSuccess { stateHolder.value = stateHolder.value?.copy(opened = it, error = null) }
                .onFailure { stateHolder.value = stateHolder.value?.copy(error = it.message) }
        }
    }

    fun consumeOpened() {
        stateHolder.value = stateHolder.value?.copy(opened = null)
    }
}

class ChannelListViewModelFactory : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        return ChannelListViewModel(MessengerGraph.repository) as T
    }
}
