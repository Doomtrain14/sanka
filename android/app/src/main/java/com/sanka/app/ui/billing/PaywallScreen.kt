package com.sanka.app.ui.billing

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.sanka.app.BuildConfig
import com.sanka.app.data.billing.PlayPlanProduct
import com.sanka.app.data.billing.SankaPlayProductId
import com.sanka.app.data.model.EntitlementsDto
import com.sanka.app.ui.SankaUiState
import com.sanka.app.ui.SankaViewModel
import com.sanka.app.ui.components.*
import com.sanka.app.ui.theme.SankaColors

private fun Context.findActivity(): Activity? {
    var ctx: Context? = this
    while (ctx is ContextWrapper) {
        if (ctx is Activity) return ctx
        ctx = ctx.baseContext
    }
    return null
}

@Composable
fun PaywallScreen(
    state: SankaUiState,
    vm: SankaViewModel,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current
    val billingState by vm.playBilling.state.collectAsState()
    var yearly by remember { mutableStateOf(true) }
    var selectedTier by remember(state.paywallPreferredPlan) { mutableStateOf(state.paywallPreferredPlan) }

    LaunchedEffect(Unit) {
        if (billingState.products.isEmpty()) {
            vm.playBilling.loadProducts()
        }
    }

    val circleMaxMembers = state.entitlements?.circleMaxMembers ?: 10
    val selectedProductId = when {
        selectedTier == SankaPaidTier.PRO && yearly -> SankaPlayProductId.PRO_YEARLY
        selectedTier == SankaPaidTier.PRO && !yearly -> SankaPlayProductId.PRO_MONTHLY
        yearly -> SankaPlayProductId.PLUS_YEARLY
        else -> SankaPlayProductId.PLUS_MONTHLY
    }
    val selectedPlan = billingState.products[selectedProductId]
    val primary = MaterialTheme.colorScheme.primary
    val baseLegalUrl = state.serverUrl.ifBlank { BuildConfig.SANKA_CLOUD_URL }.trimEnd('/')

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        // Top bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                "Upgrade Sanka",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(start = 6.dp)
            )
            TextButton(onClick = onDismiss) {
                Text("Close", fontWeight = FontWeight.SemiBold)
            }
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Compact Hero Banner
            item {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(
                            Brush.linearGradient(
                                listOf(primary, primary.copy(alpha = 0.78f), Color(0xFF4F46E5))
                            )
                        )
                        .padding(horizontal = 14.dp, vertical = 11.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(Color.White.copy(alpha = 0.22f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Rounded.AutoAwesome, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
                        }
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                "Sanka Plans — Always Ad-Free",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = Color.White
                            )
                            Text(
                                "7-day free trial on Plus (1 user) & Pro (up to $circleMaxMembers members).",
                                style = MaterialTheme.typography.labelSmall,
                                color = Color.White.copy(alpha = 0.92f)
                            )
                        }
                    }
                }
            }

            // Contextual unlock prompt when opened from a paid button
            val prompt = state.paywallFeaturePrompt
            if (!prompt.isNullOrBlank()) {
                item {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = primary.copy(alpha = 0.10f),
                        border = BorderStroke(1.dp, primary.copy(alpha = 0.25f))
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(Icons.Rounded.LockOpen, contentDescription = null, tint = primary, modifier = Modifier.size(20.dp))
                            Text(prompt, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }

            // Active subscription card
            val ent = state.entitlements
            if (ent != null && ent.hasPlusOrHigher && ent.tier != "free") {
                item {
                    ActivePlanCard(
                        ent = ent,
                        state = state,
                        onSelectCircleGroup = { vm.selectCircleGroup(it) },
                        onManage = {
                            runCatching {
                                uriHandler.openUri("https://play.google.com/store/account/subscriptions?package=${context.packageName}")
                            }
                        }
                    )
                }
            }

            // Yearly / Monthly toggle
            item {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = primary.copy(alpha = 0.08f),
                    border = BorderStroke(1.dp, primary.copy(alpha = 0.18f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(modifier = Modifier.fillMaxWidth().padding(4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        listOf(true to "Yearly", false to "Monthly").forEach { (isYr, title) ->
                            val active = yearly == isYr
                            Surface(
                                onClick = { yearly = isYr },
                                shape = RoundedCornerShape(9.dp),
                                color = if (active) primary else Color.Transparent,
                                modifier = Modifier.weight(1f)
                            ) {
                                Box(modifier = Modifier.padding(vertical = 10.dp), contentAlignment = Alignment.Center) {
                                    Text(
                                        title,
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.SemiBold,
                                        color = if (active) Color.White else MaterialTheme.colorScheme.onSurface
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Plan Cards: Sanka Pro (Family) & Sanka Plus (Individual)
            item {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    PlanOptionCard(
                        title = "Sanka Pro",
                        badge = "Family · Up to $circleMaxMembers",
                        subtitle = "Covers 1 circle up to $circleMaxMembers members (iOS & Android), 90-day history, unlimited Place Alerts, Driving Reports & High-Speed alerts.",
                        icon = Icons.Rounded.Groups,
                        selected = selectedTier == SankaPaidTier.PRO,
                        yearly = yearly,
                        product = billingState.products[if (yearly) SankaPlayProductId.PRO_YEARLY else SankaPlayProductId.PRO_MONTHLY],
                        fallbackPrice = if (yearly) "$64.99" else "$7.99",
                        fallbackMonthlyEquiv = "$5.42 / mo",
                        onClick = { selectedTier = SankaPaidTier.PRO }
                    )
                    PlanOptionCard(
                        title = "Sanka Plus",
                        badge = "Individual · 1 User",
                        subtitle = "30-day history, unlimited groups, 5 Place Alerts, 30-day friend Route Replay, Battery & Inactivity alerts, and all 8 App Icons.",
                        icon = Icons.Rounded.Person,
                        selected = selectedTier == SankaPaidTier.PLUS,
                        yearly = yearly,
                        product = billingState.products[if (yearly) SankaPlayProductId.PLUS_YEARLY else SankaPlayProductId.PLUS_MONTHLY],
                        fallbackPrice = if (yearly) "$34.99" else "$3.99",
                        fallbackMonthlyEquiv = "$2.92 / mo",
                        onClick = { selectedTier = SankaPaidTier.PLUS }
                    )
                    FreePlanCard(isCurrentFree = !(state.entitlements?.hasPlusOrHigher ?: false))
                }
            }

            // Benefits Breakdown
            item {
                val isProSel = selectedTier == SankaPaidTier.PRO
                SankaCard(accent = primary) {
                    SankaSectionHeader(
                        title = if (isProSel) "Everything in Sanka Pro (Family)" else "Everything in Sanka Plus (Individual)",
                        icon = if (isProSel) Icons.Rounded.WorkspacePremium else Icons.Rounded.Star
                    )
                    Spacer(Modifier.height(10.dp))
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        BenefitRow(Icons.Rounded.History, primary,
                            if (isProSel) "90-day location history" else "30-day location history",
                            "For both you and your friends (vs. 2 days own / 24h friends on Free).")
                        BenefitRow(Icons.Rounded.Groups, SankaColors.ActivityWalking,
                            "Unlimited private groups",
                            "Create separate circles for family, friends, and trips (vs. 1 on Free).")
                        BenefitRow(Icons.Rounded.Radar, SankaColors.ActivityDriving,
                            if (isProSel) "Unlimited Place Alerts" else "Up to 5 Place Alerts",
                            "Instant arrival & departure alerts for Home, Work, and School (vs. 1 on Free).")
                        BenefitRow(Icons.Rounded.PlayCircle, Color(0xFFEC4899),
                            "30-day Route Replay (you & friends)",
                            "Replay your own and friends' journeys over the last 30 days (Free includes own 2-day replay only).")
                        BenefitRow(Icons.Rounded.BatteryAlert, SankaColors.BatteryMedium,
                            "Low-Battery, Inactivity & Priority SOS alerts",
                            "Get notified when a loved one's battery runs low, their phone goes silent, or they send Priority SOS.")
                        BenefitRow(Icons.Rounded.DirectionsCar, if (isProSel) Color(0xFFEA580C) else MaterialTheme.colorScheme.onSurfaceVariant,
                            if (isProSel) "Driving Reports & High-Speed alerts" else "Driving Reports & High-Speed alerts (Sanka Pro)",
                            "Driving safety score, top speed, harsh braking/acceleration stats, and instant speeding alerts.")
                        BenefitRow(Icons.Rounded.Palette, Color(0xFF8B5CF6),
                            if (isProSel) "Covers up to $circleMaxMembers members + all 8 App Icons" else "All 8 custom App Icon colors",
                            if (isProSel) "One Sanka Pro plan unlocks full benefits for up to $circleMaxMembers people — iOS & Android."
                            else "Personalize your home screen with every Sanka icon color (Coral & Green are free).")
                    }
                }
            }

            // Purchase Action
            item {
                when {
                    selectedPlan != null -> {
                        val periodWord = if (yearly) "year" else "month"
                        val trial = selectedPlan.freeTrialLabel
                        val cta = when {
                            billingState.isPurchasing -> "Completing purchase…"
                            trial != null -> "Start $trial — then ${selectedPlan.formattedPrice} / $periodWord"
                            else -> "Continue with ${selectedTier.displayName} — ${selectedPlan.formattedPrice} / $periodWord"
                        }
                        SankaPrimaryButton(
                            text = cta,
                            enabled = !billingState.isPurchasing,
                            onClick = {
                                val act = context.findActivity()
                                if (act != null) {
                                    vm.playBilling.launchPurchase(act, selectedProductId, state.currentUser?.id)
                                }
                            },
                            modifier = Modifier.fillMaxWidth()
                        )
                        if (billingState.isPurchasing) {
                            Spacer(Modifier.height(8.dp))
                            SankaStagedLoader(
                                label = "Contacting Google Play…",
                                stillTryingLabel = "Still waiting for Google Play…",
                                timeoutReason = "Google Play took longer than expected. If you weren't charged, try again.",
                                style = SankaLoaderStyle.INLINE
                            )
                        }
                    }
                    billingState.isLoading -> {
                        SankaStagedLoader(
                            label = "Loading Google Play plans…",
                            stillTryingLabel = "Still trying…",
                            timeoutReason = "Couldn't reach Google Play right now.",
                            style = SankaLoaderStyle.CENTERED,
                            onRetry = { vm.playBilling.loadProducts() }
                        )
                    }
                    else -> {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text(
                                "Google Play plans aren't active yet on this build. Once subscription products are published in Play Console, checkout appears here automatically.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center
                            )
                            SankaSecondaryButton(
                                text = "Retry Loading Plans",
                                onClick = { vm.playBilling.loadProducts() },
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }
                }
            }

            // Error callout
            billingState.lastError?.let { err ->
                item {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.error.copy(alpha = 0.10f)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(Icons.Rounded.Warning, contentDescription = null, tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(18.dp))
                            Text(err, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            }

            // Restore + Legal footer
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(bottom = 16.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        TextButton(onClick = { vm.playBilling.restorePurchases() }) {
                            Text("Restore Purchases", fontWeight = FontWeight.SemiBold)
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Text(
                                "Privacy Policy",
                                style = MaterialTheme.typography.labelMedium,
                                color = primary,
                                modifier = Modifier.clickable { runCatching { uriHandler.openUri("$baseLegalUrl/privacy") } }
                            )
                            Text(
                                "Terms",
                                style = MaterialTheme.typography.labelMedium,
                                color = primary,
                                modifier = Modifier.clickable { runCatching { uriHandler.openUri("$baseLegalUrl/terms") } }
                            )
                        }
                    }
                    Text(
                        "Subscriptions are billed via Google Play and auto-renew unless canceled in Google Play Store > Payments & subscriptions before the end of the current period.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
private fun FreePlanCard(isCurrentFree: Boolean) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(
            1.dp,
            if (isCurrentFree) SankaColors.ActivityWalking.copy(alpha = 0.48f) else MaterialTheme.colorScheme.outline
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(13.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(SankaColors.ActivityWalking.copy(alpha = 0.14f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Rounded.VerifiedUser, contentDescription = null, tint = SankaColors.ActivityWalking, modifier = Modifier.size(18.dp))
                }
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Free", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        if (isCurrentFree) {
                            Surface(shape = CircleShape, color = SankaColors.ActivityWalking.copy(alpha = 0.15f)) {
                                Text(
                                    "Current Plan",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = SankaColors.ActivityWalking,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                                )
                            }
                        }
                    }
                    Text(
                        "Core ad-free live location sharing",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text("$0", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text("forever", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                listOf(
                    "1 private group • 1 Place Alert",
                    "2-day own history • 24-hour friend history",
                    "Own 2-day Route Replay (friend replay requires Plus)",
                    "Basic Emergency SOS • Coral & Green App Icons • No ads"
                ).forEach { line ->
                    Row(
                        verticalAlignment = Alignment.Top,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            Icons.Rounded.Check,
                            contentDescription = null,
                            tint = SankaColors.ActivityWalking,
                            modifier = Modifier.size(14.dp).padding(top = 2.dp)
                        )
                        Text(line, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

@Composable
private fun ActivePlanCard(
    ent: EntitlementsDto,
    state: SankaUiState,
    onSelectCircleGroup: (String) -> Unit,
    onManage: () -> Unit
) {
    val primary = MaterialTheme.colorScheme.primary
    SankaCard(accent = SankaColors.ActivityWalking) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(11.dp))
                    .background(SankaColors.ActivityWalking.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Rounded.Verified, contentDescription = null, tint = SankaColors.ActivityWalking)
            }
            Column(modifier = Modifier.weight(1f)) {
                Text("${ent.resolvedDisplayName} Active", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                val places = if (ent.maxBubbles == 0) "Unlimited Place Alerts" else "${ent.maxBubbles} Place Alerts"
                Text(
                    "${ent.historyDays}-day history • Unlimited groups • $places",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        if (ent.tier == "pro_circle") {
            Spacer(Modifier.height(10.dp))
            HorizontalDivider()
            Spacer(Modifier.height(8.dp))
            Text(
                "Choose your covered circle (up to ${ent.circleMaxMembers} members)",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(6.dp))
            if (state.groups.isEmpty()) {
                Text(
                    "Create or join a private group to share your Sanka Pro benefits with everyone in it.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    state.groups.forEach { grp ->
                        val boosted = ent.circleGroupId == grp.id
                        Surface(
                            onClick = { onSelectCircleGroup(grp.id) },
                            shape = RoundedCornerShape(10.dp),
                            color = if (boosted) primary.copy(alpha = 0.10f) else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Text(grp.name, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                                Text("(${grp.memberCount}/${ent.circleMaxMembers})", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Icon(
                                    if (boosted) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked,
                                    contentDescription = null,
                                    tint = if (boosted) primary else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        SankaSecondaryButton(
            text = "Manage Subscription",
            icon = Icons.Rounded.CreditCard,
            onClick = onManage,
            modifier = Modifier.fillMaxWidth()
        )
    }
}

@Composable
private fun PlanOptionCard(
    title: String,
    badge: String,
    subtitle: String,
    icon: ImageVector,
    selected: Boolean,
    yearly: Boolean,
    product: PlayPlanProduct?,
    fallbackPrice: String,
    fallbackMonthlyEquiv: String,
    onClick: () -> Unit
) {
    val primary = MaterialTheme.colorScheme.primary
    val price = product?.formattedPrice ?: fallbackPrice
    val suffix = if (yearly) "/ year" else "/ month"

    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(14.dp),
        color = if (selected) primary.copy(alpha = 0.08f) else MaterialTheme.colorScheme.surface,
        border = BorderStroke(if (selected) 2.dp else 1.dp, if (selected) primary else MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (selected) primary else primary.copy(alpha = 0.13f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(icon, contentDescription = null, tint = if (selected) Color.White else primary, modifier = Modifier.size(20.dp))
                }
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Surface(shape = CircleShape, color = primary.copy(alpha = 0.14f)) {
                            Text(
                                badge,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = primary,
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                            )
                        }
                    }
                    Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Icon(
                    if (selected) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked,
                    contentDescription = null,
                    tint = if (selected) primary else MaterialTheme.colorScheme.outline
                )
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(price, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text(suffix, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (yearly) {
                    Surface(shape = CircleShape, color = SankaColors.ActivityWalking.copy(alpha = 0.12f)) {
                        Text(
                            "Just $fallbackMonthlyEquiv",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = SankaColors.ActivityWalking,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun BenefitRow(icon: ImageVector, tint: Color, title: String, detail: String) {
    Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(
            modifier = Modifier
                .size(28.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(tint.copy(alpha = 0.13f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(16.dp))
        }
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
