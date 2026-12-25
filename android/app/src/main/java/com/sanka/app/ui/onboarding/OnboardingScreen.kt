package com.sanka.app.ui.onboarding

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.provider.Settings
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Login
import androidx.compose.material.icons.rounded.AccountCircle
import androidx.compose.material.icons.rounded.AdminPanelSettings
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.PersonAdd
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.res.imageResource
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import android.util.Log
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.NoCredentialException
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.sanka.app.BuildConfig
import com.sanka.app.ui.SankaUiState
import com.sanka.app.R
import com.sanka.app.ui.components.drawSankaMark
import com.sanka.app.ui.components.SankaCard
import com.sanka.app.ui.components.SankaLoaderStyle
import com.sanka.app.ui.components.SankaPrimaryButton
import com.sanka.app.ui.components.SankaSecondaryButton
import com.sanka.app.ui.components.SankaStagedLoader
import com.sanka.app.ui.theme.SankaColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.net.URI
import kotlin.math.cos
import kotlin.math.sin

@Composable
fun OnboardingScreen(
    state: SankaUiState,
    onCheckServer: (String) -> Unit,
    onBootstrapAdmin: (String, String, String) -> Unit,
    onLogin: (String, String) -> Unit,
    onRegisterOpen: (String, String, String) -> Unit,
    onRegisterInvite: (String, String, String, String) -> Unit,
    onOAuthSignIn: (provider: String, idToken: String, displayName: String?, inviteToken: String?) -> Unit = { _, _, _, _ -> },
    onOAuthError: (String) -> Unit = {}
) {
    val defaultCloudUrl = BuildConfig.SANKA_CLOUD_URL.trimEnd('/')
    val activeServerUrl = state.serverUrl.ifBlank { defaultCloudUrl }
    fun isCloudUrl(url: String): Boolean {
        val clean = url.trim().trimEnd('/')
        return clean.isBlank() || clean.equals(defaultCloudUrl, ignoreCase = true)
    }
    var serverInput by rememberSaveable(state.serverUrl) {
        mutableStateOf(if (isCloudUrl(state.serverUrl)) "" else state.serverUrl)
    }
    var showAdvanced by rememberSaveable { mutableStateOf(false) }
    var showCustomServer by rememberSaveable { mutableStateOf(false) }
    var useSecondaryAuthTab by rememberSaveable(state.pendingInviteToken) {
        mutableStateOf(state.pendingInviteToken.isNotBlank())
    }
    val customServerHost = remember(activeServerUrl, defaultCloudUrl) {
        val clean = activeServerUrl.trim().trimEnd('/')
        if (clean.isEmpty() || clean.equals(defaultCloudUrl, ignoreCase = true)) {
            null
        } else {
            runCatching {
                val withScheme = if (clean.startsWith("http://") || clean.startsWith("https://")) clean else "https://$clean"
                URI(withScheme).host ?: clean
            }.getOrDefault(clean)
        }
    }

    var inviteToken by rememberSaveable(state.pendingInviteToken) { mutableStateOf(state.pendingInviteToken) }
    var username by rememberSaveable { mutableStateOf("") }
    var displayName by rememberSaveable { mutableStateOf("") }
    var password by rememberSaveable { mutableStateOf("") }

    val isOpenRegistration = state.registrationMode == "open"
    val canSignUpWithUsername = isOpenRegistration && state.passwordSignupEnabled
    val darkTheme = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val animSeconds = rememberOnboardingClockSeconds()
    var rootOrigin by remember { mutableStateOf(Offset.Zero) }
    var iconCenter by remember { mutableStateOf<Offset?>(null) }

    LaunchedEffect(activeServerUrl, state.serverChecked) {
        if (!state.serverChecked && !state.isLoading && activeServerUrl.isNotBlank()) {
            onCheckServer(activeServerUrl)
        }
    }

    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .onGloballyPositioned { rootOrigin = it.positionInRoot() }
        ) {
            OnboardingRadarBackdrop(
                seconds = animSeconds,
                darkTheme = darkTheme,
                focalCenter = iconCenter,
                modifier = Modifier.fillMaxSize()
            )

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .systemBarsPadding()
                    .imePadding()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 28.dp),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    modifier = Modifier.widthIn(max = 460.dp).fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    OnboardingHeroHeader(
                        seconds = animSeconds,
                        darkTheme = darkTheme,
                        customServerHost = customServerHost,
                        onIconPositioned = { pos, sz ->
                            iconCenter = Offset(
                                x = pos.x - rootOrigin.x + sz.width * 0.5f,
                                y = pos.y - rootOrigin.y + sz.height * 0.5f
                            )
                        }
                    )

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
                                val supportsGoogleOAuth = state.oauthProviders.contains("google") && state.googleClientId.isNotBlank()
                                val context = LocalContext.current
                                val scope = rememberCoroutineScope()
                                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                    if (supportsGoogleOAuth) {
                                        Surface(
                                            onClick = {
                                                if (state.isLoading) return@Surface
                                                scope.launch {
                                                    val activityContext: Context = context.findActivity() ?: context
                                                    val credentialManager = CredentialManager.create(activityContext)
                                                    val result = runCatching {
                                                        // Explicit "Continue with Google" button flow (bypasses One-Tap cooldowns
                                                        // and shows the full Google account picker even for first-time users).
                                                        val signInOption = GetSignInWithGoogleOption.Builder(state.googleClientId)
                                                            .build()
                                                        val req = GetCredentialRequest.Builder()
                                                            .addCredentialOption(signInOption)
                                                            .build()
                                                        credentialManager.getCredential(activityContext, req)
                                                    }.recoverCatching { firstErr ->
                                                        if (firstErr is GetCredentialCancellationException) throw firstErr
                                                        val fallbackOption = GetGoogleIdOption.Builder()
                                                            .setFilterByAuthorizedAccounts(false)
                                                            .setServerClientId(state.googleClientId)
                                                            .setAutoSelectEnabled(false)
                                                            .build()
                                                        val fallbackReq = GetCredentialRequest.Builder()
                                                            .addCredentialOption(fallbackOption)
                                                            .build()
                                                        credentialManager.getCredential(activityContext, fallbackReq)
                                                    }
                                                    result.onSuccess { resp ->
                                                        val cred = resp.credential
                                                        if (cred is CustomCredential && cred.type == GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
                                                            val g = GoogleIdTokenCredential.createFrom(cred.data)
                                                            onOAuthSignIn(
                                                                "google",
                                                                g.idToken,
                                                                g.displayName,
                                                                if (useSecondaryAuthTab && !isOpenRegistration) inviteToken else null
                                                            )
                                                        } else {
                                                            onOAuthError("Unexpected credential returned by Google Sign-In.")
                                                        }
                                                    }.onFailure { err ->
                                                        Log.e("SankaGoogle", "Google Sign-In failed: ${err.javaClass.name}: ${err.message}", err)
                                                        val detail = err.message.orEmpty()
                                                        val msg = when {
                                                            detail.contains("16") || detail.contains("28444") ||
                                                                detail.contains("reauth", ignoreCase = true) ||
                                                                detail.contains("UNREGISTERED", ignoreCase = true) ->
                                                                "Google rejected this app (Android OAuth client not registered). The server admin must add an Android OAuth client for com.sanka.app with this APK's SHA-1 in the same Google Cloud project as the web client ID."
                                                            err is NoCredentialException ->
                                                                "Google Sign-In unavailable on this device (ensure a Google account is signed in and the Android OAuth SHA-1 matches this APK)."
                                                            // Google reports post-selection auth failures (e.g. unregistered
                                                            // package/SHA-1) as a cancellation, so never fail silently here.
                                                            err is GetCredentialCancellationException ->
                                                                "Google Sign-In did not complete. If you selected an account, this app may not be registered with Google (Android OAuth client / SHA-1)."
                                                            else -> err.localizedMessage ?: "Google Sign-In failed."
                                                        }
                                                        onOAuthError(msg)
                                                    }
                                                }
                                            },
                                            shape = RoundedCornerShape(14.dp),
                                            color = if (darkTheme) MaterialTheme.colorScheme.surfaceVariant else Color.White,
                                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                            modifier = Modifier.fillMaxWidth().height(48.dp)
                                        ) {
                                            Row(
                                                modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
                                                horizontalArrangement = Arrangement.Center,
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                GoogleGMark(modifier = Modifier.size(20.dp))
                                                Spacer(Modifier.width(10.dp))
                                                Text(
                                                    "Continue with Google",
                                                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                                    color = MaterialTheme.colorScheme.onSurface
                                                )
                                            }
                                        }
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                                        ) {
                                            HorizontalDivider(modifier = Modifier.weight(1f))
                                            Text(
                                                "or with username",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                            HorizontalDivider(modifier = Modifier.weight(1f))
                                        }
                                    }

                                    val showSecondaryTab = canSignUpWithUsername || !isOpenRegistration
                                    val effectiveSecondary = useSecondaryAuthTab && showSecondaryTab
                                    if (showSecondaryTab) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                                        ) {
                                            if (!effectiveSecondary) {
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
                                    }

                                    if (effectiveSecondary && !isOpenRegistration) {
                                        com.sanka.app.ui.components.SankaCodeField(
                                            value = inviteToken,
                                            onValueChange = { inviteToken = it },
                                            label = "Invite Code or Link",
                                            placeholder = "SNK-XXXX-XXXX or paste link",
                                            allowLinks = true,
                                            modifier = Modifier.fillMaxWidth()
                                        )
                                    }
                                    if (effectiveSecondary) {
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
                                        label = { Text(if (effectiveSecondary) "Password (min 8 chars)" else "Password") },
                                        visualTransformation = PasswordVisualTransformation(),
                                        singleLine = true,
                                        shape = RoundedCornerShape(14.dp),
                                        modifier = Modifier.fillMaxWidth()
                                    )

                                    if (effectiveSecondary && canSignUpWithUsername) {
                                        SankaPrimaryButton(
                                            text = "Create Account",
                                            icon = Icons.Rounded.PersonAdd,
                                            loading = state.isLoading,
                                            onClick = { onRegisterOpen(username, displayName, password) },
                                            modifier = Modifier.fillMaxWidth()
                                        )
                                    } else if (effectiveSecondary) {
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
                            SankaStagedLoader(
                                label = "Connecting to Sanka…",
                                stillTryingLabel = "Still trying…",
                                timeoutReason = "Couldn't reach Sanka right now. Check your connection and try again.",
                                style = SankaLoaderStyle.CENTERED,
                                onRetry = { onCheckServer(serverInput.ifBlank { defaultCloudUrl }) }
                            )
                        } else {
                            SankaPrimaryButton(
                                text = "Retry Connection",
                                icon = Icons.Rounded.CloudDone,
                                onClick = { onCheckServer(serverInput.ifBlank { defaultCloudUrl }) },
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }
                }

                if (!state.errorMessage.isNullOrBlank()) {
                    Text(
                        text = state.errorMessage,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodyMedium,
                        textAlign = TextAlign.Center
                    )
                }

                // Advanced → Self-hosted (hidden from consumer sign-in by default)
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    TextButton(onClick = {
                        showAdvanced = !showAdvanced
                        if (!showAdvanced) showCustomServer = false
                    }) {
                        Text("Advanced", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.width(4.dp))
                        Icon(
                            if (showAdvanced) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(16.dp)
                        )
                    }

                    AnimatedVisibility(visible = showAdvanced) {
                        SankaCard {
                            Surface(
                                onClick = {
                                    showCustomServer = !showCustomServer
                                    if (showCustomServer && isCloudUrl(serverInput)) {
                                        serverInput = ""
                                    }
                                },
                                color = Color.Transparent,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Icon(
                                        Icons.Rounded.Dns,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Text(
                                        "Self-hosted",
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Text(
                                        customServerHost ?: "Sanka Cloud",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Icon(
                                        if (showCustomServer) Icons.Rounded.ExpandLess else Icons.Rounded.ChevronRight,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }

                            AnimatedVisibility(visible = showCustomServer) {
                                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                    HorizontalDivider(modifier = Modifier.padding(top = 8.dp))
                                    OutlinedTextField(
                                        value = serverInput,
                                        onValueChange = { serverInput = it },
                                        label = { Text("Server URL") },
                                        placeholder = { Text("https://sanka.yourdomain.com") },
                                        singleLine = true,
                                        shape = RoundedCornerShape(14.dp),
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        SankaSecondaryButton(
                                            text = "Sanka Cloud",
                                            onClick = {
                                                showCustomServer = false
                                                showAdvanced = false
                                                serverInput = ""
                                                useSecondaryAuthTab = false
                                                onCheckServer(defaultCloudUrl)
                                            },
                                            modifier = Modifier.weight(1f)
                                        )
                                        SankaPrimaryButton(
                                            text = "Connect",
                                            icon = Icons.Rounded.CloudDone,
                                            loading = state.isLoading && !state.serverChecked,
                                            onClick = { onCheckServer(serverInput) },
                                            modifier = Modifier.weight(1f)
                                        )
                                    }
                                    if (state.serverChecked && customServerHost != null) {
                                        Text(
                                            text = if (state.serverInitialized) {
                                                "Connected to $customServerHost"
                                            } else {
                                                "Fresh server • First account becomes Admin"
                                            },
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.primary
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                }
            }
        }
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

/** Official 4-color Google "G" vector logo rendered natively via Compose Canvas. */
@Composable
private fun GoogleGMark(modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val s = size.minDimension
        val strokeW = s * 0.21f
        val inset = strokeW / 2f
        val arcSize = Size(s - strokeW, s - strokeW)
        val topLeft = Offset((size.width - s) / 2f + inset, (size.height - s) / 2f + inset)
        val stroke = Stroke(width = strokeW)

        // Red (top), Yellow (left), Green (bottom), Blue (right + crossbar)
        drawArc(Color(0xFFEA4335), startAngle = -145f, sweepAngle = 103f, useCenter = false, topLeft = topLeft, size = arcSize, style = stroke)
        drawArc(Color(0xFFFBBC05), startAngle = 138f, sweepAngle = 80f, useCenter = false, topLeft = topLeft, size = arcSize, style = stroke)
        drawArc(Color(0xFF34A853), startAngle = 36f, sweepAngle = 106f, useCenter = false, topLeft = topLeft, size = arcSize, style = stroke)
        drawArc(Color(0xFF4285F4), startAngle = -6f, sweepAngle = 48f, useCenter = false, topLeft = topLeft, size = arcSize, style = stroke)

        val cx = size.width / 2f
        val cy = size.height / 2f
        drawRect(
            color = Color(0xFF4285F4),
            topLeft = Offset(cx - s * 0.01f, cy - strokeW * 0.48f),
            size = Size(s * 0.50f, strokeW * 0.96f)
        )
    }
}

/** Gentle 30 fps clock that runs only while the onboarding screen is visible and resumed. */
@Composable
private fun rememberOnboardingClockSeconds(): Float {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var seconds by remember { mutableFloatStateOf(0f) }
    val animationsOn = remember {
        Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) > 0f
    }
    if (animationsOn) {
        LaunchedEffect(lifecycleOwner) {
            lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                val startNs = System.nanoTime()
                while (isActive) {
                    seconds = ((System.nanoTime() - startNs) / 1_000_000_000.0).toFloat()
                    delay(33L)
                }
            }
        }
    }
    return seconds
}

/** Ambient radar rings, sonar waves, and orbiting friend beacons behind Login and Server Selection. */
@Composable
private fun OnboardingRadarBackdrop(
    seconds: Float,
    darkTheme: Boolean,
    focalCenter: Offset? = null,
    modifier: Modifier = Modifier
) {
    val blue = SankaColors.DefaultAccent
    val coral = SankaColors.PhotoPinRed
    val amber = Color(0xFFF59E0B)
    val green = SankaColors.ActivityWalking

    Canvas(modifier = modifier) {
        val cx = focalCenter?.x ?: (size.width * 0.5f)
        val cy = focalCenter?.y ?: (size.height * 0.28f)
        val center = Offset(cx, cy)

        val glowRadius = 290.dp.toPx()
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(
                    blue.copy(alpha = if (darkTheme) 0.15f else 0.10f),
                    coral.copy(alpha = if (darkTheme) 0.08f else 0.05f),
                    Color.Transparent
                ),
                center = center,
                radius = glowRadius
            ),
            radius = glowRadius,
            center = center
        )

        val axisAlpha = if (darkTheme) 0.06f else 0.05f
        val axisLen = 270.dp.toPx()
        drawLine(blue.copy(alpha = axisAlpha), Offset(cx - axisLen, cy), Offset(cx + axisLen, cy), strokeWidth = 1.dp.toPx())
        drawLine(blue.copy(alpha = axisAlpha), Offset(cx, (cy - axisLen).coerceAtLeast(0f)), Offset(cx, cy + axisLen), strokeWidth = 1.dp.toPx())

        val r1 = 82.dp.toPx()
        val r2 = 148.dp.toPx()
        val r3 = 222.dp.toPx()
        val ringAlpha = if (darkTheme) 0.18f else 0.13f
        val dashed = PathEffect.dashPathEffect(floatArrayOf(8.dp.toPx(), 8.dp.toPx()), 0f)
        drawCircle(blue.copy(alpha = ringAlpha), radius = r1, center = center, style = Stroke(width = 1.2.dp.toPx()))
        drawCircle(coral.copy(alpha = ringAlpha * 0.85f), radius = r2, center = center, style = Stroke(width = 1.1.dp.toPx(), pathEffect = dashed))
        drawCircle(blue.copy(alpha = ringAlpha * 0.65f), radius = r3, center = center, style = Stroke(width = 1.0.dp.toPx()))

        val period = 4.8f
        for (waveIdx in 0..1) {
            val phase = ((seconds / period) + waveIdx * 0.5f) % 1f
            val waveR = 46.dp.toPx() + (r3 - 34.dp.toPx()) * phase
            val waveAlpha = (1f - phase) * (1f - phase) * (if (darkTheme) 0.28f else 0.22f)
            val tint = if (waveIdx == 0) blue else coral
            drawCircle(
                color = tint.copy(alpha = waveAlpha),
                radius = waveR,
                center = center,
                style = Stroke(width = (1.8f - 0.9f * phase).dp.toPx())
            )
        }

        data class OrbitBeacon(val radius: Float, val angleRad: Double, val dotDp: Float, val color: Color)
        val beacons = listOf(
            OrbitBeacon(r1, seconds * 0.38 - 0.55, 4.5f, blue),
            OrbitBeacon(r2, -seconds * 0.24 + 2.35, 4.0f, amber),
            OrbitBeacon(r3, seconds * 0.16 + 0.85, 4.2f, green)
        )
        for (b in beacons) {
            val bx = cx + (b.radius * cos(b.angleRad)).toFloat()
            val by = cy + (b.radius * sin(b.angleRad)).toFloat()
            // Softly dim beacons when passing through the bottom sector behind the title/form
            val south = sin(b.angleRad).toFloat().coerceAtLeast(0f)
            val vis = (1f - 0.72f * south * south).coerceIn(0.25f, 1f)
            val pos = Offset(bx, by)
            val rPx = b.dotDp.dp.toPx()
            drawCircle(b.color.copy(alpha = (if (darkTheme) 0.26f else 0.20f) * vis), radius = rPx * 2.4f, center = pos)
            drawCircle(Color.White.copy(alpha = 0.92f * vis), radius = rPx + 1.4.dp.toPx(), center = pos)
            drawCircle(b.color.copy(alpha = vis), radius = rPx, center = pos)
        }
    }
}

@Composable
private fun OnboardingHeroHeader(
    seconds: Float,
    darkTheme: Boolean,
    customServerHost: String?,
    onIconPositioned: (Offset, androidx.compose.ui.unit.IntSize) -> Unit
) {
    val pin = ImageBitmap.imageResource(R.drawable.sanka_logo)
    val cardColor = if (darkTheme) Color(0xFF21252B) else Color.White
    val borderColor = if (darkTheme) Color.White.copy(alpha = 0.14f) else Color(0xFF0F131A).copy(alpha = 0.10f)

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.padding(bottom = 4.dp)
    ) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = cardColor,
            border = BorderStroke(1.dp, borderColor),
            shadowElevation = if (darkTheme) 0.dp else 6.dp,
            modifier = Modifier
                .size(88.dp)
                .onGloballyPositioned { onIconPositioned(it.positionInRoot(), it.size) }
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val unit = size.minDimension / 108f
                val floatY = sin(seconds * 1.8f) * 1.2f
                val breathe = 1f + 0.04f * sin(seconds * 2.4f)
                val c = Offset(54f, 54f)

                withTransform({
                    scale(unit, unit, pivot = Offset.Zero)
                    // Trim adaptive-icon outer margin so the S-Pin fills the squircle like iOS AppIcon
                    scale(1.24f, 1.24f, pivot = c)
                }) {
                    drawCircle(
                        color = SankaColors.DefaultAccent.copy(alpha = if (darkTheme) 0.34f else 0.26f),
                        radius = 24f * breathe,
                        center = c,
                        style = Stroke(width = 1.3f)
                    )
                    drawCircle(
                        color = SankaColors.PhotoPinRed.copy(alpha = if (darkTheme) 0.28f else 0.20f),
                        radius = 17f,
                        center = c,
                        style = Stroke(width = 1.1f)
                    )

                    val a1 = -0.25f + seconds * 0.45f
                    val a2 = 2.70f - seconds * 0.32f
                    drawCircle(
                        color = SankaColors.DefaultAccent,
                        radius = 2.0f,
                        center = Offset(54f + 24f * cos(a1), 54f + 24f * sin(a1))
                    )
                    drawCircle(
                        color = Color(0xFF34A853),
                        radius = 1.6f,
                        center = Offset(54f + 24f * cos(a2), 54f + 24f * sin(a2))
                    )

                    withTransform({
                        translate(0f, floatY)
                    }) {
                        drawSankaMark(pin)
                    }
                }
            }
        }

        Spacer(Modifier.height(2.dp))
        Text(
            text = "Sanka",
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center
        )
        Text(
            text = "\"Saan ka?\" — Private friend location sharing",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
        if (!customServerHost.isNullOrBlank()) {
            Text(
                text = "Connected to $customServerHost",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
                textAlign = TextAlign.Center
            )
        }
    }
}
