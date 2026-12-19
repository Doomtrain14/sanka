package com.sanka.app.ui.onboarding

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.sanka.app.ui.SankaUiState
import com.sanka.app.ui.components.SankaCard
import com.sanka.app.ui.components.SankaPrimaryButton
import com.sanka.app.ui.components.SankaSecondaryButton
import com.sanka.app.ui.theme.SANKA_ACCENT_PRESETS
import com.sanka.app.ui.theme.SankaColors
import com.sanka.app.ui.theme.ThemeMode
import kotlinx.coroutines.launch

private data class AndroidPermissionSnapshot(
    val fineLocation: Boolean,
    val backgroundLocation: Boolean,
    val activityRecognition: Boolean,
    val notifications: Boolean,
    val batteryUnrestricted: Boolean
)

private fun readPermissionSnapshot(context: Context): AndroidPermissionSnapshot {
    val fine = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
    val coarse = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
    val bg = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_BACKGROUND_LOCATION) == PackageManager.PERMISSION_GRANTED
    } else fine || coarse
    val activity = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACTIVITY_RECOGNITION) == PackageManager.PERMISSION_GRANTED
    } else true
    val notif = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
    } else true
    val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
    val battery = pm?.isIgnoringBatteryOptimizations(context.packageName) == true
    return AndroidPermissionSnapshot(
        fineLocation = fine || coarse,
        backgroundLocation = bg,
        activityRecognition = activity,
        notifications = notif,
        batteryUnrestricted = battery
    )
}

@Composable
fun SetupWizardScreen(
    state: SankaUiState,
    initialStep: Int = 0,
    onSelectTheme: (ThemeMode) -> Unit,
    onSelectAccent: (String) -> Unit,
    onFinish: () -> Unit
) {
    var step by rememberSaveable(initialStep) { mutableIntStateOf(initialStep.coerceIn(0, 2)) }
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var perms by remember { mutableStateOf(readPermissionSnapshot(context)) }
    val tourPagerState = rememberPagerState(initialPage = 0, pageCount = { 4 })
    val coroutineScope = rememberCoroutineScope()

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                perms = readPermissionSnapshot(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val fgLocationLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        perms = readPermissionSnapshot(context)
    }

    val singlePermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {
        perms = readPermissionSnapshot(context)
    }

    val stepLabels = listOf("Theme", "Permissions", "Quick Tour")

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 14.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // Top bar: step indicator pills + Skip
            Row(
                modifier = Modifier
                    .widthIn(max = 520.dp)
                    .fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    stepLabels.forEachIndexed { idx, label ->
                        val active = idx == step
                        val done = idx < step
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = when {
                                active -> MaterialTheme.colorScheme.primary
                                done -> MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
                                else -> MaterialTheme.colorScheme.surfaceVariant
                            },
                            modifier = Modifier.clickable { step = idx }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                if (done) {
                                    Icon(
                                        Icons.Rounded.Check,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(13.dp)
                                    )
                                }
                                Text(
                                    text = "${idx + 1}. $label",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = when {
                                        active -> Color.White
                                        done -> MaterialTheme.colorScheme.primary
                                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                                    }
                                )
                            }
                        }
                    }
                }
                TextButton(onClick = onFinish) {
                    Text("Skip", style = MaterialTheme.typography.labelLarge)
                }
            }

            Spacer(Modifier.height(10.dp))

            // Main step body
            Box(
                modifier = Modifier
                    .weight(1f)
                    .widthIn(max = 520.dp)
                    .fillMaxWidth()
            ) {
                AnimatedContent(
                    targetState = step,
                    transitionSpec = {
                        val dir = if (targetState >= initialState) 1 else -1
                        (slideInHorizontally(tween(260, easing = FastOutSlowInEasing)) { it / 5 * dir } + fadeIn(tween(220))) togetherWith
                            (slideOutHorizontally(tween(200, easing = FastOutSlowInEasing)) { -it / 5 * dir } + fadeOut(tween(150)))
                    },
                    label = "wizardStep"
                ) { currentStep ->
                    when (currentStep) {
                        0 -> WizardThemeStep(
                            selectedMode = state.themeMode,
                            selectedAccentHex = state.accentColorHex,
                            onSelectTheme = onSelectTheme,
                            onSelectAccent = onSelectAccent
                        )
                        1 -> WizardPermissionsStep(
                            perms = perms,
                            onRequestForegroundLocation = {
                                fgLocationLauncher.launch(
                                    arrayOf(
                                        Manifest.permission.ACCESS_FINE_LOCATION,
                                        Manifest.permission.ACCESS_COARSE_LOCATION
                                    )
                                )
                            },
                            onRequestBackgroundLocation = {
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                                    singlePermLauncher.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
                                }
                            },
                            onRequestActivity = {
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                                    singlePermLauncher.launch(Manifest.permission.ACTIVITY_RECOGNITION)
                                }
                            },
                            onRequestNotifications = {
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                    singlePermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                }
                            },
                            onRequestBattery = { openBatteryUnrestrictedSettings(context) }
                        )
                        else -> WizardTourStep(pagerState = tourPagerState)
                    }
                }
            }

            Spacer(Modifier.height(12.dp))

            // Bottom navigation buttons
            Row(
                modifier = Modifier
                    .widthIn(max = 520.dp)
                    .fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (step > 0) {
                    SankaSecondaryButton(
                        text = "Back",
                        icon = Icons.AutoMirrored.Rounded.ArrowBack,
                        onClick = {
                            if (step == 2 && tourPagerState.currentPage > 0) {
                                coroutineScope.launch { tourPagerState.animateScrollToPage(tourPagerState.currentPage - 1) }
                            } else {
                                step = (step - 1).coerceAtLeast(0)
                            }
                        },
                        modifier = Modifier.weight(0.42f)
                    )
                }

                val isFinalTourPage = step == 2 && tourPagerState.currentPage == 3
                SankaPrimaryButton(
                    text = when {
                        step == 0 -> "Continue to Permissions"
                        step == 1 -> "Continue to Quick Tour"
                        isFinalTourPage -> "Start Exploring Sanka"
                        else -> "Next Feature"
                    },
                    icon = if (isFinalTourPage) Icons.Rounded.Check else Icons.AutoMirrored.Rounded.ArrowForward,
                    onClick = {
                        when {
                            step < 2 -> step += 1
                            tourPagerState.currentPage < 3 -> coroutineScope.launch {
                                tourPagerState.animateScrollToPage(tourPagerState.currentPage + 1)
                            }
                            else -> onFinish()
                        }
                    },
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

@Composable
private fun WizardThemeStep(
    selectedMode: ThemeMode,
    selectedAccentHex: String,
    onSelectTheme: (ThemeMode) -> Unit,
    onSelectAccent: (String) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
                modifier = Modifier.size(56.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        Icons.Rounded.Palette,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(28.dp)
                    )
                }
            }
            Spacer(Modifier.height(12.dp))
            Text(
                "Choose your look",
                style = MaterialTheme.typography.headlineMedium,
                textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(4.dp))
            Text(
                "Sanka starts in crisp Light theme. Pick Light, Dark, or match your phone anytime.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
        }

        // 3 Theme Preview Cards
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            ThemePreviewCard(
                label = "Light",
                subtitle = "Default",
                selected = selectedMode == ThemeMode.LIGHT,
                canvasColor = SankaColors.CanvasLight,
                cardColor = SankaColors.SurfaceLight,
                inkColor = SankaColors.TextPrimaryLight,
                accentColor = MaterialTheme.colorScheme.primary,
                splitDark = false,
                onClick = { onSelectTheme(ThemeMode.LIGHT) },
                modifier = Modifier.weight(1f)
            )
            ThemePreviewCard(
                label = "Dark",
                subtitle = "Night map",
                selected = selectedMode == ThemeMode.DARK,
                canvasColor = SankaColors.CanvasDark,
                cardColor = SankaColors.SurfaceDark,
                inkColor = SankaColors.TextPrimaryDark,
                accentColor = MaterialTheme.colorScheme.primary,
                splitDark = false,
                onClick = { onSelectTheme(ThemeMode.DARK) },
                modifier = Modifier.weight(1f)
            )
            ThemePreviewCard(
                label = "System",
                subtitle = "Auto",
                selected = selectedMode == ThemeMode.SYSTEM,
                canvasColor = SankaColors.CanvasLight,
                cardColor = SankaColors.SurfaceLight,
                inkColor = SankaColors.TextPrimaryLight,
                accentColor = MaterialTheme.colorScheme.primary,
                splitDark = true,
                onClick = { onSelectTheme(ThemeMode.SYSTEM) },
                modifier = Modifier.weight(1f)
            )
        }

        // Accent Color Card
        SankaCard {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Accent Color", style = MaterialTheme.typography.titleMedium)
                val currentName = SANKA_ACCENT_PRESETS.firstOrNull { it.hex.equals(selectedAccentHex, true) }?.name ?: "Custom"
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
                ) {
                    Text(
                        currentName,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                    )
                }
            }
            Spacer(Modifier.height(12.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                SANKA_ACCENT_PRESETS.forEach { preset ->
                    val selected = selectedAccentHex.equals(preset.hex, ignoreCase = true)
                    Box(
                        modifier = Modifier
                            .size(30.dp)
                            .clip(CircleShape)
                            .background(SankaColors.parseHex(preset.hex))
                            .border(
                                width = if (selected) 2.5.dp else 0.dp,
                                color = MaterialTheme.colorScheme.onSurface,
                                shape = CircleShape
                            )
                            .clickable { onSelectAccent(preset.hex) },
                        contentAlignment = Alignment.Center
                    ) {
                        if (selected) {
                            Icon(
                                Icons.Rounded.Check,
                                contentDescription = preset.name,
                                tint = Color.White,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ThemePreviewCard(
    label: String,
    subtitle: String,
    selected: Boolean,
    canvasColor: Color,
    cardColor: Color,
    inkColor: Color,
    accentColor: Color,
    splitDark: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val borderColor = if (selected) accentColor else MaterialTheme.colorScheme.outline
    Surface(
        modifier = modifier.clickable(onClick = onClick),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(if (selected) 2.dp else 1.dp, borderColor)
    ) {
        Column(
            modifier = Modifier.padding(10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            // Mini mock preview box
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(74.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(canvasColor)
            ) {
                if (splitDark) {
                    Box(
                        modifier = Modifier
                            .fillMaxHeight()
                            .fillMaxWidth(0.5f)
                            .align(Alignment.CenterEnd)
                            .background(SankaColors.CanvasDark)
                    )
                }
                // Mini top pill + floating card
                Box(
                    modifier = Modifier
                        .padding(8.dp)
                        .size(width = 34.dp, height = 10.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(accentColor)
                )
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(8.dp)
                        .fillMaxWidth()
                        .height(26.dp)
                        .clip(RoundedCornerShape(7.dp))
                        .background(cardColor.copy(alpha = 0.94f))
                        .border(0.5.dp, inkColor.copy(alpha = 0.12f), RoundedCornerShape(7.dp))
                ) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.CenterStart)
                            .padding(start = 6.dp)
                            .size(12.dp)
                            .clip(CircleShape)
                            .background(SankaColors.PhotoPinRed)
                    )
                    Box(
                        modifier = Modifier
                            .align(Alignment.CenterStart)
                            .padding(start = 24.dp, end = 8.dp)
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(RoundedCornerShape(999.dp))
                            .background(inkColor.copy(alpha = 0.25f))
                    )
                }
            }

            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(label, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                Text(
                    subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (selected) accentColor else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun WizardPermissionsStep(
    perms: AndroidPermissionSnapshot,
    onRequestForegroundLocation: () -> Unit,
    onRequestBackgroundLocation: () -> Unit,
    onRequestActivity: () -> Unit,
    onRequestNotifications: () -> Unit,
    onRequestBattery: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
                modifier = Modifier.size(56.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        Icons.Rounded.VerifiedUser,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(28.dp)
                    )
                }
            }
            Spacer(Modifier.height(10.dp))
            Text(
                "Enable Permissions",
                style = MaterialTheme.typography.headlineMedium,
                textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(4.dp))
            Text(
                "Grant what you want to share — you stay in control with per-group toggles and Ghost Mode.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
        }

        // 1. Location (2-step Foreground -> Background "Allow all the time")
        val locationFullyGranted = perms.fineLocation && perms.backgroundLocation
        PermissionItemCard(
            icon = Icons.Rounded.MyLocation,
            iconTint = SankaColors.PhotoPinRed,
            title = if (perms.fineLocation && !perms.backgroundLocation) "Allow Background Location" else "Precise & Background Location",
            description = when {
                locationFullyGranted -> "Allowed all the time — live paths and Bubble alerts work even when closed."
                perms.fineLocation -> "Tap below and choose \"Allow all the time\" so trips & Bubbles keep updating when closed."
                else -> "Shows your live PhotoPin to private groups and records walking & driving trips."
            },
            granted = locationFullyGranted,
            actionLabel = if (!perms.fineLocation) "Allow Location" else "Allow Always",
            onAction = if (!perms.fineLocation) onRequestForegroundLocation else onRequestBackgroundLocation
        )

        // 2. Physical Activity (Android 10+)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            PermissionItemCard(
                icon = Icons.Rounded.DirectionsWalk,
                iconTint = SankaColors.ActivityWalking,
                title = "Physical Activity",
                description = "Distinguishes walking, running, and driving accurately while saving battery when still.",
                granted = perms.activityRecognition,
                actionLabel = "Allow Activity",
                onAction = onRequestActivity
            )
        }

        // 3. Notifications (Android 13+)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            PermissionItemCard(
                icon = Icons.Rounded.NotificationsActive,
                iconTint = SankaColors.ActivityDriving,
                title = "Notifications",
                description = "Delivers instant Bubble arrival/departure alerts, private chat messages, and invites.",
                granted = perms.notifications,
                actionLabel = "Allow Alerts",
                onAction = onRequestNotifications
            )
        }

        // 4. Battery optimization
        PermissionItemCard(
            icon = Icons.Rounded.BatteryChargingFull,
            iconTint = SankaColors.ActivityRunning,
            title = "Unrestricted Background Battery",
            description = "Prevents Android Doze from pausing live trip updates while keeping idle drain low.",
            granted = perms.batteryUnrestricted,
            actionLabel = "Allow",
            onAction = onRequestBattery
        )
    }
}

@Composable
private fun PermissionItemCard(
    icon: ImageVector,
    iconTint: Color,
    title: String,
    description: String,
    granted: Boolean,
    actionLabel: String,
    onAction: () -> Unit
) {
    SankaCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = (if (granted) SankaColors.ActivityWalking else iconTint).copy(alpha = 0.14f),
                modifier = Modifier.size(44.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = if (granted) Icons.Rounded.CheckCircle else icon,
                        contentDescription = null,
                        tint = if (granted) SankaColors.ActivityWalking else iconTint,
                        modifier = Modifier.size(23.dp)
                    )
                }
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(2.dp))
                Text(
                    description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (granted) {
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = SankaColors.ActivityWalking.copy(alpha = 0.14f)
                ) {
                    Text(
                        "Allowed",
                        style = MaterialTheme.typography.labelMedium,
                        color = SankaColors.ActivityWalking,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                    )
                }
            } else {
                FilledTonalButton(
                    onClick = onAction,
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                ) {
                    Text(actionLabel, style = MaterialTheme.typography.labelMedium)
                }
            }
        }
    }
}

@SuppressLint("BatteryLife")
private fun openBatteryUnrestrictedSettings(context: Context) {
    val reqIntent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
        data = Uri.parse("package:${context.packageName}")
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    runCatching { context.startActivity(reqIntent) }.onFailure {
        val fallback = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(fallback) }
    }
}

private data class TourSlide(
    val badge: String,
    val title: String,
    val description: String,
    val accent: Color,
    val highlights: List<String>
)

@Composable
private fun WizardTourStep(pagerState: androidx.compose.foundation.pager.PagerState) {
    val slides = remember {
        listOf(
            TourSlide(
                badge = "Live Group Map",
                title = "See your circle in real time",
                description = "PhotoPins show who is walking, running, or driving with live speed. Pins merge with a recoil bounce when friends are together, and edge arrows point to anyone off-screen.",
                accent = SankaColors.DefaultAccent,
                highlights = listOf("Merging PhotoPins", "Live Speed Badges", "Off-Screen Arrows")
            ),
            TourSlide(
                badge = "Journeys & Replay",
                title = "Replay trips like a time-lapse",
                description = "Every walk, run, and drive groups automatically into labeled trips (like Home → Mall) with top speed. Tap any journey to highlight its route and watch the PhotoPin replay.",
                accent = SankaColors.ActivityDriving,
                highlights = listOf("Walk / Run / Drive Paths", "Place & Mall Names", "Time-Lapse Player")
            ),
            TourSlide(
                badge = "Member Insights",
                title = "Stats, ETA & Hangouts",
                description = "Tap any friend to see battery, 5G/Wi-Fi, phone model, and live travel time (tap for Google Maps or Waze), plus Today & 30-day totals, Hangouts, and Near Misses.",
                accent = SankaColors.ActivityWalking,
                highlights = listOf("Live ETA & Directions", "Hangouts & Near Misses", "Private Chat FAB")
            ),
            TourSlide(
                badge = "Bubbles & Privacy",
                title = "Smart Alerts, Zero-Trust Control",
                description = "Draw personal or group-shared Bubbles on the map for instant arrival and departure notifications. Toggle sharing per group or pause globally anytime with Ghost Mode.",
                accent = SankaColors.PhotoPinRed,
                highlights = listOf("Custom Bubble Radar", "Per-Group Sharing", "One-Tap Ghost Mode")
            )
        )
    }

    Column(
        modifier = Modifier.fillMaxSize(),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        HorizontalPager(
            state = pagerState,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
        ) { page ->
            val slide = slides[page]
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                TourIllustrationCard(page = page, accent = slide.accent)

                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = slide.accent.copy(alpha = 0.14f)
                ) {
                    Text(
                        slide.badge,
                        style = MaterialTheme.typography.labelMedium,
                        color = slide.accent,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp)
                    )
                }

                Text(
                    slide.title,
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center
                )

                Text(
                    slide.description,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(horizontal = 6.dp)
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)
                ) {
                    slide.highlights.forEach { chip ->
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant
                        ) {
                            Text(
                                chip,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 6.dp)
                            )
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(10.dp))

        // Page indicator dots
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            repeat(slides.size) { idx ->
                val active = pagerState.currentPage == idx
                Box(
                    modifier = Modifier
                        .height(8.dp)
                        .width(if (active) 24.dp else 8.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(
                            if (active) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.outline
                        )
                )
            }
        }
    }
}

@Composable
private fun TourIllustrationCard(page: Int, accent: Color) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .height(210.dp),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.linearGradient(
                        listOf(
                            accent.copy(alpha = 0.14f),
                            MaterialTheme.colorScheme.surface,
                            SankaColors.PhotoPinRed.copy(alpha = 0.08f)
                        )
                    )
                )
        ) {
            when (page) {
                0 -> {
                    // Mini Live Map + PhotoPins + Cluster visual
                    Canvas(Modifier.fillMaxSize()) {
                        val grid = accent.copy(alpha = 0.12f)
                        for (i in 1..4) {
                            val x = size.width * i / 5f
                            drawLine(grid, Offset(x, 0f), Offset(x, size.height), strokeWidth = 2f)
                        }
                        for (j in 1..3) {
                            val y = size.height * j / 4f
                            drawLine(grid, Offset(0f, y), Offset(size.width, y), strokeWidth = 2f)
                        }
                        drawCircle(accent.copy(alpha = 0.18f), radius = 64.dp.toPx(), center = Offset(size.width * 0.30f, size.height * 0.50f), style = Stroke(2.dp.toPx()))
                    }
                    // Walking pin
                    TourMockPin("YE", SankaColors.PhotoPinRed, SankaColors.ActivityWalking, "4.8 km/h", Modifier.align(Alignment.CenterStart).padding(start = 46.dp))
                    // Together cluster pin
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(2.dp, SankaColors.ActivityWalking),
                        shadowElevation = 4.dp,
                        modifier = Modifier.align(Alignment.CenterEnd).padding(end = 40.dp, top = 28.dp)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Box(Modifier.size(28.dp).clip(CircleShape).background(Color(0xFFF97316)), contentAlignment = Alignment.Center) {
                                Text("MK", style = MaterialTheme.typography.labelSmall, color = Color.White, fontWeight = FontWeight.Bold)
                            }
                            Box(Modifier.size(28.dp).clip(CircleShape).background(SankaColors.DefaultAccent), contentAlignment = Alignment.Center) {
                                Text("JL", style = MaterialTheme.typography.labelSmall, color = Color.White, fontWeight = FontWeight.Bold)
                            }
                            Surface(shape = CircleShape, color = Color(0xFF0F172A)) {
                                Text("+2", style = MaterialTheme.typography.labelSmall, color = Color.White, modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp))
                            }
                        }
                    }
                }
                1 -> {
                    // Mini Journey Path + Time-lapse Replay visual
                    Canvas(Modifier.fillMaxSize()) {
                        val walkPath = Path().apply {
                            moveTo(size.width * 0.14f, size.height * 0.72f)
                            quadraticTo(size.width * 0.28f, size.height * 0.56f, size.width * 0.40f, size.height * 0.52f)
                        }
                        val drivePath = Path().apply {
                            moveTo(size.width * 0.40f, size.height * 0.52f)
                            cubicTo(size.width * 0.55f, size.height * 0.48f, size.width * 0.64f, size.height * 0.26f, size.width * 0.84f, size.height * 0.28f)
                        }
                        drawPath(
                            walkPath,
                            color = SankaColors.ActivityWalking,
                            style = Stroke(width = 6.dp.toPx(), cap = StrokeCap.Round, pathEffect = PathEffect.dashPathEffect(floatArrayOf(14f, 10f)))
                        )
                        drawPath(drivePath, color = SankaColors.ActivityDriving.copy(alpha = 0.22f), style = Stroke(width = 16.dp.toPx(), cap = StrokeCap.Round))
                        drawPath(drivePath, color = SankaColors.ActivityDriving, style = Stroke(width = 6.dp.toPx(), cap = StrokeCap.Round))
                        drawCircle(SankaColors.ActivityWalking, radius = 7.dp.toPx(), center = Offset(size.width * 0.14f, size.height * 0.72f))
                        drawCircle(SankaColors.ActivityStationary, radius = 8.dp.toPx(), center = Offset(size.width * 0.40f, size.height * 0.52f))
                        drawCircle(SankaColors.PhotoPinRed, radius = 7.dp.toPx(), center = Offset(size.width * 0.84f, size.height * 0.28f))
                    }
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.95f),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                        modifier = Modifier.align(Alignment.BottomCenter).padding(14.dp)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(Icons.Rounded.PlayCircleFilled, contentDescription = null, tint = SankaColors.PhotoPinRed, modifier = Modifier.size(26.dp))
                            Column {
                                Text("Home → SM North EDSA", style = MaterialTheme.typography.labelLarge)
                                Text("48 km/h · Replaying time-lapse", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
                2 -> {
                    // Mini 5-Stat Strip + Hangouts visual
                    Column(
                        modifier = Modifier.fillMaxSize().padding(18.dp),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf(
                                Triple("84%", "Battery", SankaColors.ActivityWalking),
                                Triple("5G", "Net", SankaColors.DefaultAccent),
                                Triple("6 min", "1.8 km", SankaColors.ActivityDriving),
                                Triple("Now", "Live", SankaColors.ActivityWalking)
                            ).forEach { (v, k, c) ->
                                Surface(
                                    modifier = Modifier.weight(1f),
                                    shape = RoundedCornerShape(12.dp),
                                    color = c.copy(alpha = 0.12f),
                                    border = BorderStroke(1.dp, c.copy(alpha = 0.28f))
                                ) {
                                    Column(Modifier.padding(vertical = 10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                        Text(v, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = c)
                                        Text(k, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                            }
                        }
                        Spacer(Modifier.height(12.dp))
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Surface(
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(12.dp),
                                color = Color(0xFFEC4899).copy(alpha = 0.12f),
                                border = BorderStroke(1.dp, Color(0xFFEC4899).copy(alpha = 0.26f))
                            ) {
                                Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Icon(Icons.Rounded.Favorite, contentDescription = null, tint = Color(0xFFEC4899), modifier = Modifier.size(18.dp))
                                    Text("14 Hangouts", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                                }
                            }
                            Surface(
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(12.dp),
                                color = SankaColors.ActivityRunning.copy(alpha = 0.12f),
                                border = BorderStroke(1.dp, SankaColors.ActivityRunning.copy(alpha = 0.26f))
                            ) {
                                Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Icon(Icons.Rounded.NearMe, contentDescription = null, tint = SankaColors.ActivityRunning, modifier = Modifier.size(18.dp))
                                    Text("3 Near Misses", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                }
                else -> {
                    // Mini Bubble Radar + Ghost Mode visual
                    Canvas(Modifier.fillMaxSize()) {
                        val c = Offset(size.width * 0.34f, size.height * 0.50f)
                        drawCircle(SankaColors.PhotoPinRed.copy(alpha = 0.14f), radius = 66.dp.toPx(), center = c)
                        drawCircle(
                            SankaColors.PhotoPinRed.copy(alpha = 0.55f),
                            radius = 66.dp.toPx(),
                            center = c,
                            style = Stroke(2.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(12f, 8f)))
                        )
                        drawCircle(SankaColors.DefaultAccent.copy(alpha = 0.22f), radius = 38.dp.toPx(), center = c)
                        drawCircle(SankaColors.PhotoPinRed, radius = 9.dp.toPx(), center = c)
                    }
                    Column(
                        modifier = Modifier.align(Alignment.CenterEnd).padding(end = 18.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.96f),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                        ) {
                            Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Icon(Icons.Rounded.Home, contentDescription = null, tint = SankaColors.PhotoPinRed, modifier = Modifier.size(18.dp))
                                Text("Home · 150 m", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                            }
                        }
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = SankaColors.GhostViolet.copy(alpha = 0.14f),
                            border = BorderStroke(1.dp, SankaColors.GhostViolet.copy(alpha = 0.32f))
                        ) {
                            Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Icon(Icons.Rounded.VisibilityOff, contentDescription = null, tint = SankaColors.GhostViolet, modifier = Modifier.size(18.dp))
                                Text("Ghost Mode Ready", style = MaterialTheme.typography.labelMedium, color = SankaColors.GhostViolet, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TourMockPin(
    initials: String,
    avatarBg: Color,
    ringColor: Color,
    speed: String,
    modifier: Modifier = Modifier
) {
    Column(modifier = modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Box {
            Surface(
                shape = CircleShape,
                color = Color.White,
                border = BorderStroke(2.5.dp, ringColor),
                shadowElevation = 4.dp,
                modifier = Modifier.size(54.dp)
            ) {
                Box(Modifier.padding(3.dp).clip(CircleShape).background(avatarBg), contentAlignment = Alignment.Center) {
                    Text(initials, style = MaterialTheme.typography.titleSmall, color = Color.White, fontWeight = FontWeight.Bold)
                }
            }
            Surface(
                shape = RoundedCornerShape(999.dp),
                color = Color(0xFF0F172A),
                modifier = Modifier.align(Alignment.TopEnd).offset(x = 18.dp, y = (-6).dp)
            ) {
                Text(speed, style = MaterialTheme.typography.labelSmall, color = Color.White, modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp))
            }
        }
    }
}
