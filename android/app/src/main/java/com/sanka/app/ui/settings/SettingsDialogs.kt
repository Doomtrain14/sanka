package com.sanka.app.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.sanka.app.data.model.BubbleDto
import com.sanka.app.ui.SankaUiState
import com.sanka.app.ui.SankaViewModel
import com.sanka.app.ui.components.SankaPrimaryButton
import com.sanka.app.ui.components.SankaSecondaryButton

@Composable
internal fun SettingsConfirmationDialogs(
    state: SankaUiState,
    vm: SankaViewModel,
    confirmDeletePersonalBubble: BubbleDto?,
    onDismissDeletePersonalBubble: () -> Unit,
    confirmRemoveAvatar: Boolean,
    onDismissRemoveAvatar: () -> Unit,
    confirmSignOut: Boolean,
    onDismissSignOut: () -> Unit,
    confirmClearOlder: Boolean,
    onDismissClearOlder: () -> Unit,
    confirmWipeAll: Boolean,
    onDismissWipeAll: () -> Unit,
    showChangeUsername: Boolean,
    newUsername: String,
    onNewUsernameChange: (String) -> Unit,
    onDismissChangeUsername: () -> Unit,
    confirmDeleteAccount: Boolean,
    deletePassword: String,
    onDeletePasswordChange: (String) -> Unit,
    onDismissDeleteAccount: () -> Unit
) {
    confirmDeletePersonalBubble?.let { doomed ->
        AlertDialog(
            onDismissRequest = onDismissDeletePersonalBubble,
            title = { Text("Delete ${doomed.name}?") },
            text = { Text("Its arrival and departure alerts stop. This can't be undone.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        onDismissDeletePersonalBubble()
                        vm.deleteBubble(doomed.id)
                    }
                ) { Text("Delete", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = onDismissDeletePersonalBubble) { Text("Cancel") }
            }
        )
    }

    if (confirmRemoveAvatar) {
        AlertDialog(
            onDismissRequest = onDismissRemoveAvatar,
            title = { Text("Remove Profile Photo?") },
            text = { Text("Your map pin will switch back to your initials until you add a new photo.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        onDismissRemoveAvatar()
                        vm.removeAvatar()
                    }
                ) { Text("Remove Photo", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = onDismissRemoveAvatar) { Text("Cancel") }
            }
        )
    }

    if (confirmSignOut) {
        AlertDialog(
            onDismissRequest = onDismissSignOut,
            title = { Text("Sign Out?") },
            text = { Text("Live location sharing will pause on this device until you sign back in.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        onDismissSignOut()
                        vm.logout()
                    }
                ) { Text("Sign Out", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = onDismissSignOut) { Text("Cancel") }
            }
        )
    }

    if (confirmClearOlder) {
        AlertDialog(
            onDismissRequest = onDismissClearOlder,
            title = { Text("Clear History Older Than 7 Days?") },
            text = { Text("This permanently deletes your recorded paths older than 7 days from the server.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        onDismissClearOlder()
                        vm.clearHistory(hoursAgo = 7 * 24)
                    }
                ) { Text("Clear >7d", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = onDismissClearOlder) { Text("Cancel") }
            }
        )
    }

    if (showChangeUsername) {
        AlertDialog(
            onDismissRequest = onDismissChangeUsername,
            title = { Text("Change Username (One-Time)") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("You can only change your @username once. Use 3–32 letters, numbers, _, ., or -.")
                    OutlinedTextField(
                        value = newUsername,
                        onValueChange = onNewUsernameChange,
                        label = { Text("New Username") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                SankaPrimaryButton(
                    text = "Change Username",
                    onClick = {
                        val candidate = newUsername
                        onDismissChangeUsername()
                        vm.changeUsernameOnce(candidate)
                    }
                )
            },
            dismissButton = {
                SankaSecondaryButton(text = "Cancel", onClick = onDismissChangeUsername)
            }
        )
    }

    if (confirmDeleteAccount) {
        val hasPassword = state.currentUser?.hasPassword ?: true
        AlertDialog(
            onDismissRequest = onDismissDeleteAccount,
            title = { Text("Permanently Delete Account?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        if (hasPassword) {
                            "Enter your password to permanently erase your account, profile photo, location history, place alerts, and chats."
                        } else {
                            "Type DELETE to permanently erase your account, profile photo, location history, place alerts, and chats."
                        }
                    )
                    OutlinedTextField(
                        value = deletePassword,
                        onValueChange = onDeletePasswordChange,
                        label = { Text(if (hasPassword) "Confirm Password" else "Type DELETE") },
                        visualTransformation = if (hasPassword) PasswordVisualTransformation() else VisualTransformation.None,
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                SankaPrimaryButton(
                    text = "Delete Forever",
                    onClick = {
                        val input = deletePassword
                        onDeletePasswordChange("")
                        onDismissDeleteAccount()
                        if (hasPassword) {
                            vm.deleteAccount(password = input)
                        } else {
                            vm.deleteAccount(password = "", confirm = input)
                        }
                    }
                )
            },
            dismissButton = {
                SankaSecondaryButton(text = "Cancel", onClick = onDismissDeleteAccount)
            }
        )
    }

    if (confirmWipeAll) {
        AlertDialog(
            onDismissRequest = onDismissWipeAll,
            title = { Text("Delete All Location History?") },
            text = { Text("This permanently deletes all of your recorded walking and driving paths from the server.") },
            confirmButton = {
                SankaPrimaryButton(
                    text = "Delete All",
                    onClick = {
                        vm.clearHistory(null)
                        onDismissWipeAll()
                    }
                )
            },
            dismissButton = {
                SankaSecondaryButton(text = "Cancel", onClick = onDismissWipeAll)
            }
        )
    }
}
