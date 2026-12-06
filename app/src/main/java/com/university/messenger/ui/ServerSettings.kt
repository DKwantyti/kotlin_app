package com.university.messenger.ui

import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.lifecycleScope
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.university.messenger.BuildConfig
import com.university.messenger.R
import com.university.messenger.data.MessengerGraph
import com.university.messenger.data.SessionStore
import com.university.messenger.data.normalizeServerUrl
import com.university.messenger.databinding.DialogServerSettingsBinding
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

internal fun AppCompatActivity.showServerSettings(onChanged: () -> Unit = {}) {
    val binding = DialogServerSettingsBinding.inflate(layoutInflater)
    binding.address.setText(SessionStore.baseUrl)
    val dialog = MaterialAlertDialogBuilder(this)
        .setTitle(R.string.server_settings)
        .setView(dialogContent(binding.root))
        .setNegativeButton(R.string.cancel, null)
        .setPositiveButton(R.string.save, null)
        .show()
    val save = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
    var pendingCheck: Job? = null
    dialog.setOnDismissListener { pendingCheck?.cancel() }

    fun validatedAddress(): String? {
        val result = normalizeServerUrl(binding.address.text.toString(), BuildConfig.DEBUG)
        if (result == null) binding.addressField.error = getString(
            if (BuildConfig.DEBUG) R.string.server_invalid_url else R.string.server_invalid_https_url,
        )
        return result
    }

    binding.address.doAfterTextChanged {
        binding.addressField.error = null
        binding.addressField.helperText = null
    }
    binding.resetDefault.isEnabled = SessionStore.defaultBaseUrl.isNotEmpty()
    binding.resetDefault.setOnClickListener { binding.address.setText(SessionStore.defaultBaseUrl) }
    binding.testConnection.setOnClickListener {
        val address = validatedAddress() ?: return@setOnClickListener
        binding.addressField.error = null
        binding.addressField.helperText = getString(R.string.server_checking)
        save.isEnabled = false
        binding.testConnection.isEnabled = false
        binding.resetDefault.isEnabled = false
        binding.address.isEnabled = false
        pendingCheck = lifecycleScope.launch {
            val reachable = try {
                MessengerGraph.repository.checkServer(address)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                false
            }
            save.isEnabled = true
            binding.testConnection.isEnabled = true
            binding.resetDefault.isEnabled = SessionStore.defaultBaseUrl.isNotEmpty()
            binding.address.isEnabled = true
            binding.addressField.helperText = if (reachable) getString(R.string.server_reachable) else null
            if (!reachable) binding.addressField.error = getString(R.string.server_unreachable)
        }
    }
    save.setOnClickListener {
        val address = validatedAddress() ?: return@setOnClickListener
        val changed = SessionStore.changeServer(address)
        dialog.dismiss()
        if (changed) onChanged()
    }
}
