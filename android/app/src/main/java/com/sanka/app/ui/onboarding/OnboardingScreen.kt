package com.sanka.app.ui.onboarding

import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Login
import androidx.compose.material.icons.rounded.AdminPanelSettings
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.PersonAdd
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.sanka.app.BuildConfig
import com.sanka.app.R
import com.sanka.app.ui.SankaUiState
import com.sanka.app.ui.components.SankaCard
import com.sanka.app.ui.components.SankaPrimaryButton
import com.sanka.app.ui.components.SankaSecondaryButton

@Composable
fun OnboardingScreen(
    state: SankaUiState,
    onCheckServer: (String) -> Unit,
    onBootstrapAdmin: (String, String, String) -> Unit,
    onLogin: (String, String) -> Unit,
    onRegisterOpen: (String, String, String) -> Unit,
    onRegisterInvite: (String, String, String, String) -> Unit
) {
    val defaultCloudUrl = BuildConfig.SANKA_CLOUD_URL.trimEnd('/')
    val initialServer = state.serverUrl.ifBlank { defaultCloudUrl }
    var serverInput by remember(state.serverUrl) { mutableStateOf(initialServer) }
    var showCustomServer by remember(state.serverUrl, state.pendingInviteToken) {
        mutableStateOf(
            state.pendingInviteToken.isNotBlank() ||
                (state.serverUrl.isNotBlank() && state.serverUrl.trimEnd('/') != defaultCloudUrl)
        )
    }
    var useSecondaryAuthTab by remember(state.pendingInviteToken) {
        mutableStateOf(state.pendingInviteToken.isNotBlank())
    }

    var inviteToken by remember(state.pendingInviteToken) { mutableStateOf(state.pendingInviteToken) }
    var username by remember { mutableStateOf("") }
    var displayName by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }

    val isOpenRegistration = state.registrationMode == "open"

    LaunchedEffect(Unit) {
        if (!state.serverChecked && initialServer.isNotBlank()) {
            onCheckServer(initialServer)
        }
    }

    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .imePadding()
                .padding(20.dp)
                .verticalScroll(rememberScrollState()),
            contentAlignment = Alignment.Center
        ) {
            Column(
                modifier = Modifier.widthIn(max = 460.dp).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Image(
                        painter = painterResource(id = R.drawable.sanka_logo),
                        contentDescription = "Sanka Icon",
                        modifier = Modifier.size(64.dp)
                    )
                    Column {
                        Text("Sanka", style = MaterialTheme.typography.headlineMedium)
                        Text(
                            "\"Saan ka?\" — Private friend location sharing",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                if (showCustomServer) {
                    SankaCard {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("Self-Hosted Server", style = MaterialTheme.typography.titleMedium)
                            TextButton(onClick = {
                                showCustomServer = false
                                serverInput = defaultCloudUrl
                                onCheckServer(defaultCloudUrl)
                            }) {
                                Text("Use Sanka Cloud")
                            }
                        }
                        Spacer(Modifier.height(6.dp))
                        OutlinedTextField(
                            value = serverInput,
                            onValueChange = { serverInput = it },
                            label = { Text("VPS Server URL") },
                            placeholder = { Text("https://sanka.yourdomain.com") },
                            singleLine = true,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth()
                        )
                        Spacer(Modifier.height(12.dp))
                        SankaPrimaryButton(
                            text = if (state.serverChecked) "Reconnect Server" else "Connect to Server",
                            icon = Icons.Rounded.CloudDone,
                            loading = state.isLoading && !state.serverChecked,
                            onClick = { onCheckServer(serverInput) },
                            modifier = Modifier.fillMaxWidth()
                        )
                        if (state.serverChecked) {
                            Spacer(Modifier.height(8.dp))
                            Text(
                                text = if (state.serverInitialized) {
                                    "Connected • Server v${state.serverVersion}"
                                } else {
                                    "Fresh server detected • First account becomes Admin"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                }

                if (state.serverChecked) {
                    SankaCard {
                        val needsAdminBootstrap = !state.serverInitialized && !isOpenRegistration
                        AnimatedContent(targetState = needsAdminBootstrap, label = "onboardingMode") { bootstrap ->
                            if (bootstrap) {
                                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                    Text("Create Admin Account", style = MaterialTheme.typography.titleMedium)
                                    Text(
                                        "As the first user, you will be the server Admin. You can generate invite links for friends, while locations remain private unless shared in a group.",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    OutlinedTextField(
                                        value = username,
                                        onValueChange = { username = it },
                                        label = { Text("Admin Username") },
                                        singleLine = true,
                                        shape = RoundedCornerShape(14.dp),
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                    OutlinedTextField(
                                        value = displayName,
                                        onValueChange = { displayName = it },
                                        label = { Text("Display Name") },
                                        singleLine = true,
                                        shape = RoundedCornerShape(14.dp),
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                    OutlinedTextField(
                                        value = password,
                                        onValueChange = { password = it },
                                        label = { Text("Password (min 8 chars)") },
                                        visualTransformation = PasswordVisualTransformation(),
                                        singleLine = true,
                                        shape = RoundedCornerShape(14.dp),
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                    SankaPrimaryButton(
                                        text = "Create Admin Account",
                                        icon = Icons.Rounded.AdminPanelSettings,
                                        loading = state.isLoading,
                                        onClick = { onBootstrapAdmin(username, displayName, password) },
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                }
                            } else {
                                val secondaryLabel = if (isOpenRegistration) "Create Account" else "Use Invite"
                                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        if (!useSecondaryAuthTab) {
                                            SankaPrimaryButton(
                                                text = "Sign In",
                                                onClick = { useSecondaryAuthTab = false },
                                                modifier = Modifier.weight(1f)
                                            )
                                            SankaSecondaryButton(
                                                text = secondaryLabel,
                                                onClick = { useSecondaryAuthTab = true },
                                                modifier = Modifier.weight(1f)
                                            )
                                        } else {
                                            SankaSecondaryButton(
                                                text = "Sign In",
                                                onClick = { useSecondaryAuthTab = false },
                                                modifier = Modifier.weight(1f)
                                            )
                                            SankaPrimaryButton(
                                                text = secondaryLabel,
                                                onClick = { useSecondaryAuthTab = true },
                                                modifier = Modifier.weight(1f)
                                            )
                                        }
                                    }

                                    if (useSecondaryAuthTab && !isOpenRegistration) {
                                        com.sanka.app.ui.components.SankaCodeField(
                                            value = inviteToken,
                                            onValueChange = { inviteToken = it },
                                            label = "Invite Code or Link",
                                            placeholder = "SNK-XXXX-XXXX or paste link",
                                            allowLinks = true,
                                            modifier = Modifier.fillMaxWidth()
                                        )
                                    }
                                    if (useSecondaryAuthTab) {
                                        OutlinedTextField(
                                            value = displayName,
                                            onValueChange = { displayName = it },
                                            label = { Text("Display Name") },
                                            singleLine = true,
                                            shape = RoundedCornerShape(14.dp),
                                            modifier = Modifier.fillMaxWidth()
                                        )
                                    }

                                    OutlinedTextField(
                                        value = username,
                                        onValueChange = { username = it },
                                        label = { Text("Username") },
                                        singleLine = true,
                                        shape = RoundedCornerShape(14.dp),
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                    OutlinedTextField(
                                        value = password,
                                        onValueChange = { password = it },
                                        label = { Text(if (useSecondaryAuthTab) "Password (min 8 chars)" else "Password") },
                                        visualTransformation = PasswordVisualTransformation(),
                                        singleLine = true,
                                        shape = RoundedCornerShape(14.dp),
                                        modifier = Modifier.fillMaxWidth()
                                    )

                                    if (useSecondaryAuthTab && isOpenRegistration) {
                                        SankaPrimaryButton(
                                            text = "Create Account",
                                            icon = Icons.Rounded.PersonAdd,
                                            loading = state.isLoading,
                                            onClick = { onRegisterOpen(username, displayName, password) },
                                            modifier = Modifier.fillMaxWidth()
                                        )
                                    } else if (useSecondaryAuthTab) {
                                        SankaPrimaryButton(
                                            text = "Create Account",
                                            icon = Icons.Rounded.Key,
                                            loading = state.isLoading,
                                            onClick = { onRegisterInvite(inviteToken, username, displayName, password) },
                                            modifier = Modifier.fillMaxWidth()
                                        )
                                    } else {
                                        SankaPrimaryButton(
                                            text = "Sign In",
                                            icon = Icons.AutoMirrored.Rounded.Login,
                                            loading = state.isLoading,
                                            onClick = { onLogin(username, password) },
                                            modifier = Modifier.fillMaxWidth()
                                        )
                                    }
                                }
                            }
                        }
                    }
                } else if (!showCustomServer) {
                    SankaCard {
                        if (state.isLoading) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                                horizontalArrangement = Arrangement.Center,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                                Spacer(Modifier.width(10.dp))
                                Text("Connecting to Sanka Cloud...", style = MaterialTheme.typography.bodyMedium)
                            }
                        } else {
                            SankaPrimaryButton(
                                text = "Retry Connection",
                                icon = Icons.Rounded.CloudDone,
                                onClick = { onCheckServer(serverInput) },
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }
                }

                if (!state.errorMessage.isNullOrBlank()) {
                    Text(
                        text = state.errorMessage,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodyMedium
                    )
                }

                if (!showCustomServer) {
                    TextButton(onClick = { showCustomServer = true }) {
                        Icon(Icons.Rounded.Dns, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Self-hosting? Connect to a custom server")
                    }
                }
            }
        }
    }
}
