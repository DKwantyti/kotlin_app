package com.university.messenger.ui.channels

import android.content.Intent
import com.university.messenger.ui.fitWindowContent
import com.university.messenger.ui.dialogContent
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.university.messenger.databinding.DialogProfileBinding
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.Toast
import com.university.messenger.domain.api.MailPreferences
import kotlinx.coroutines.CancellationException
import com.university.messenger.domain.policy.RegistrationRules
import androidx.activity.viewModels
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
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
import com.university.messenger.databinding.ActivityChannelsBinding
import com.university.messenger.databinding.ItemChannelBinding
import com.university.messenger.domain.api.ChannelResponse
import com.university.messenger.domain.api.UserResponse
import com.university.messenger.ui.chat.ChatActivity
import com.university.messenger.ui.logout
import com.university.messenger.ui.AvatarImages
import com.university.messenger.ui.prepareAvatar
import com.university.messenger.ui.showServerSettings
import kotlinx.coroutines.launch
import androidx.core.view.isVisible
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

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

class ChannelListActivity : AppCompatActivity() {
    private val viewModel: ChannelListViewModel by viewModels { ChannelListViewModelFactory() }
    private val avatars by lazy { AvatarImages(lifecycleScope) }
    private val adapter by lazy {
        ChannelAdapter(avatars, viewModel::groupAvatar) { channel -> openChat(channel) }
    }
    private var profileAvatarRevision = 0
    private val pickProfileAvatar = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) lifecycleScope.launch {
            val image = try {
                prepareAvatar(contentResolver, uri)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                Toast.makeText(this@ChannelListActivity, R.string.avatar_error, Toast.LENGTH_SHORT).show()
                return@launch
            }
            updateProfileAvatar(image)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val binding = ActivityChannelsBinding.inflate(layoutInflater)
        setContentView(binding.root)
        fitWindowContent(binding.root)
        binding.retryButton.setOnClickListener { viewModel.refresh() }
        binding.channelList.layoutManager = LinearLayoutManager(this)
        binding.channelList.adapter = adapter
        binding.newGroupButton.setOnClickListener { askForGroup() }
        binding.teachersButton.setOnClickListener { pickTeacher() }
        binding.profileButton.setOnClickListener { viewModel.loadProfile(::showProfile) }
        binding.serverSettingsButton.setOnClickListener { showServerSettings { logout() } }
        binding.logoutButton.setOnClickListener { logout() }
        viewModel.state.observe(this) { state ->
            adapter.submit(state.channels)
            binding.loading.visibility = if (state.loading) View.VISIBLE else View.GONE
            binding.retryButton.visibility = if (state.error != null) View.VISIBLE else View.GONE
            binding.emptyText.visibility = if (state.channels.isEmpty() && !state.loading && state.error == null) View.VISIBLE else View.GONE
            binding.errorText.visibility = if (state.error == null) View.GONE else View.VISIBLE
            binding.errorText.text = state.error
            state.opened?.let { channel ->
                viewModel.consumeOpened()
                openChat(channel)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        viewModel.refresh()
    }

    private fun openChat(channel: ChannelResponse) {
        startActivity(
            Intent(this, ChatActivity::class.java)
                .putExtra(ChatActivity.EXTRA_CHANNEL_ID, channel.id)
                .putExtra(ChatActivity.EXTRA_TITLE, channel.title)
                .putExtra(ChatActivity.EXTRA_MANAGE_MEMBERS, channel.canManageMembers),
        )
    }

    private fun showProfile(profile: UserResponse) {
        if (isFinishing || isDestroyed) return
        val profileBinding = DialogProfileBinding.inflate(layoutInflater)
        val input = profileBinding.profileName
        input.setText(profile.displayName)
        val role = getString(if (profile.role == "TEACHER") R.string.profile_teacher else R.string.profile_student)
        profileBinding.profileDetails.text = listOfNotNull(role, profile.email, profile.department).joinToString("\n")
        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(R.string.profile)
            .setView(profileBinding.root)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.save, null)
            .show()
        avatars.show(profileBinding.profileAvatar, "profile/${profile.id}/$profileAvatarRevision") { viewModel.profileAvatar() }
        dialog.setOnDismissListener { avatars.clear(profileBinding.profileAvatar) }
        profileBinding.changeAvatarButton.setOnClickListener {
            dialog.dismiss()
            pickProfileAvatar.launch("image/*")
        }
        profileBinding.removeAvatarButton.setOnClickListener {
            dialog.dismiss()
            updateProfileAvatar(null)
        }
        profileBinding.mailButton.setOnClickListener {
            dialog.dismiss()
            viewModel.loadMailPreferences(::showMailPreferences)
        }
        val save = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
        save.setOnClickListener {
            val name = input.text.toString()
            if (!RegistrationRules.isValidDisplayName(name)) {
                input.error = getString(R.string.profile_invalid_name)
                return@setOnClickListener
            }
            save.isEnabled = false
            viewModel.updateProfile(name, dialog::dismiss) { error ->
                input.error = error ?: getString(R.string.profile_save_error)
                save.isEnabled = true
            }
        }
    }

    private fun updateProfileAvatar(image: ByteArray?) {
        viewModel.changeProfileAvatar(image) {
            profileAvatarRevision++
            viewModel.loadProfile(::showProfile)
        }
    }

    private fun showMailPreferences(preferences: MailPreferences) {
        if (isFinishing || isDestroyed) return
        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(R.string.profile_mail)
            .setNegativeButton(R.string.cancel, null)
        when {
            !preferences.available -> dialog.setMessage(R.string.mail_unavailable)
            !preferences.verified -> dialog
                .setMessage(R.string.mail_unverified)
                .setPositiveButton(R.string.mail_resend) { _, _ ->
                    viewModel.resendVerification {
                        Toast.makeText(this, R.string.mail_resend_result, Toast.LENGTH_LONG).show()
                    }
                }
            else -> dialog
                .setMessage(if (preferences.notifications) R.string.mail_enabled else R.string.mail_disabled)
                .setPositiveButton(if (preferences.notifications) R.string.mail_disable else R.string.mail_enable) { _, _ ->
                    viewModel.updateMailPreferences(!preferences.notifications) {
                        Toast.makeText(this, R.string.mail_saved, Toast.LENGTH_SHORT).show()
                    }
                }
        }
        dialog.show()
    }

    private fun askForGroup() {
        val input = EditText(this)
        input.hint = getString(R.string.group_name)
        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(R.string.new_group)
            .setView(dialogContent(input))
            .setPositiveButton(R.string.create, null)
            .setNegativeButton(R.string.cancel, null)
            .show()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val name = input.text.toString().trim()
            if (name.length < 2) input.error = getString(R.string.group_name_error)
            else { viewModel.createGroup(name); dialog.dismiss() }
        }
    }

    private fun pickTeacher() {
        viewModel.loadTeachers { teachers ->
            if (teachers.isEmpty()) {
                MaterialAlertDialogBuilder(this).setTitle(R.string.teachers).setMessage(R.string.no_teachers).setPositiveButton(R.string.cancel, null).show()
                return@loadTeachers
            }
            val names = teachers.map { it.displayName }.toTypedArray()
            MaterialAlertDialogBuilder(this)
                .setTitle(R.string.teachers)
                .setItems(names) { _, index -> viewModel.openDirect(teachers[index].id) }
                .show()
        }
    }
}

private class ChannelAdapter(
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
