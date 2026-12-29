package com.sanka.app.data.billing

import android.app.Activity
import android.content.Context
import com.android.billingclient.api.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class SankaPlayProductId(val sku: String, val isFamilyPro: Boolean, val isYearly: Boolean) {
    PLUS_MONTHLY("sanka.plus.monthly", false, false),
    PLUS_YEARLY("sanka.plus.yearly", false, true),
    PRO_MONTHLY("sanka.circle.monthly", true, false),
    PRO_YEARLY("sanka.circle.yearly", true, true)
}

data class PlayPlanProduct(
    val id: SankaPlayProductId,
    val details: ProductDetails,
    val offerToken: String,
    val formattedPrice: String,
    val freeTrialLabel: String?
)

data class PlayBillingUiState(
    val products: Map<SankaPlayProductId, PlayPlanProduct> = emptyMap(),
    val isLoading: Boolean = false,
    val isPurchasing: Boolean = false,
    val lastError: String? = null
)

class PlayBillingManager(
    context: Context,
    private val onVerifiedPurchase: suspend (productId: String, purchaseToken: String) -> Unit
) : PurchasesUpdatedListener {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val _state = MutableStateFlow(PlayBillingUiState())
    val state: StateFlow<PlayBillingUiState> = _state.asStateFlow()

    private val client: BillingClient = BillingClient.newBuilder(context.applicationContext)
        .setListener(this)
        .enablePendingPurchases(
            PendingPurchasesParams.newBuilder()
                .enableOneTimeProducts()
                .enablePrepaidPlans()
                .build()
        )
        .build()

    fun loadProducts() {
        _state.update { it.copy(isLoading = true, lastError = null) }
        ensureConnected { connected ->
            if (!connected) {
                _state.update { it.copy(isLoading = false, lastError = "Google Play Billing is unavailable on this device.") }
                return@ensureConnected
            }
            val queryList = SankaPlayProductId.entries.map { id ->
                QueryProductDetailsParams.Product.newBuilder()
                    .setProductId(id.sku)
                    .setProductType(BillingClient.ProductType.SUBS)
                    .build()
            }
            val params = QueryProductDetailsParams.newBuilder()
                .setProductList(queryList)
                .build()

            client.queryProductDetailsAsync(params) { result, detailsList ->
                if (result.responseCode != BillingClient.BillingResponseCode.OK) {
                    _state.update { it.copy(isLoading = false, lastError = "Unable to load Google Play plans right now.") }
                    return@queryProductDetailsAsync
                }
                val mapped = LinkedHashMap<SankaPlayProductId, PlayPlanProduct>()
                for (details in detailsList) {
                    val enumId = SankaPlayProductId.entries.firstOrNull { it.sku == details.productId } ?: continue
                    val offers = details.subscriptionOfferDetails.orEmpty()
                    val bestOffer = offers.firstOrNull { offer ->
                        offer.pricingPhases.pricingPhaseList.any { it.priceAmountMicros == 0L }
                    } ?: offers.firstOrNull() ?: continue

                    val phases = bestOffer.pricingPhases.pricingPhaseList
                    val paidPhase = phases.lastOrNull { it.priceAmountMicros > 0L } ?: phases.lastOrNull() ?: continue
                    val trialPhase = phases.firstOrNull { it.priceAmountMicros == 0L }
                    mapped[enumId] = PlayPlanProduct(
                        id = enumId,
                        details = details,
                        offerToken = bestOffer.offerToken,
                        formattedPrice = paidPhase.formattedPrice,
                        freeTrialLabel = trialPhase?.billingPeriod?.let(::formatIsoPeriodTrial)
                    )
                }
                _state.update { it.copy(products = mapped, isLoading = false, lastError = null) }
            }
        }
    }

    fun launchPurchase(activity: Activity, productId: SankaPlayProductId, obfuscatedAccountId: String?) {
        val plan = _state.value.products[productId]
        if (plan == null) {
            _state.update { it.copy(lastError = "Google Play plans aren't available yet on this build.") }
            return
        }
        _state.update { it.copy(isPurchasing = true, lastError = null) }
        val productParams = BillingFlowParams.ProductDetailsParams.newBuilder()
            .setProductDetails(plan.details)
            .setOfferToken(plan.offerToken)
            .build()
        val builder = BillingFlowParams.newBuilder()
            .setProductDetailsParamsList(listOf(productParams))
        if (!obfuscatedAccountId.isNullOrBlank()) {
            builder.setObfuscatedAccountId(obfuscatedAccountId)
        }
        val res = client.launchBillingFlow(activity, builder.build())
        if (res.responseCode != BillingClient.BillingResponseCode.OK) {
            _state.update { it.copy(isPurchasing = false, lastError = res.debugMessage.ifBlank { "Unable to start Google Play checkout." }) }
        }
    }

    fun restorePurchases() {
        _state.update { it.copy(isPurchasing = true, lastError = null) }
        ensureConnected { connected ->
            if (!connected) {
                _state.update { it.copy(isPurchasing = false, lastError = "Google Play is unavailable right now.") }
                return@ensureConnected
            }
            val params = QueryPurchasesParams.newBuilder()
                .setProductType(BillingClient.ProductType.SUBS)
                .build()
            client.queryPurchasesAsync(params) { result, purchases ->
                if (result.responseCode != BillingClient.BillingResponseCode.OK) {
                    _state.update { it.copy(isPurchasing = false, lastError = "Could not query Google Play subscriptions.") }
                    return@queryPurchasesAsync
                }
                val active = purchases.filter { it.purchaseState == Purchase.PurchaseState.PURCHASED }
                if (active.isEmpty()) {
                    _state.update { it.copy(isPurchasing = false, lastError = "No active Sanka subscriptions were found for this Google account.") }
                    return@queryPurchasesAsync
                }
                scope.launch {
                    var failed: String? = null
                    for (p in active) {
                        val err = verifyAndAcknowledge(p)
                        if (err != null) failed = err
                    }
                    _state.update { it.copy(isPurchasing = false, lastError = failed) }
                }
            }
        }
    }

    override fun onPurchasesUpdated(result: BillingResult, purchases: MutableList<Purchase>?) {
        when (result.responseCode) {
            BillingClient.BillingResponseCode.OK -> {
                val list = purchases.orEmpty().filter { it.purchaseState == Purchase.PurchaseState.PURCHASED }
                if (list.isEmpty()) {
                    _state.update { it.copy(isPurchasing = false) }
                    return
                }
                scope.launch {
                    var failed: String? = null
                    for (p in list) {
                        val err = verifyAndAcknowledge(p)
                        if (err != null) failed = err
                    }
                    _state.update { it.copy(isPurchasing = false, lastError = failed) }
                }
            }
            BillingClient.BillingResponseCode.USER_CANCELED -> {
                _state.update { it.copy(isPurchasing = false) }
            }
            else -> {
                _state.update {
                    it.copy(
                        isPurchasing = false,
                        lastError = result.debugMessage.ifBlank { "Google Play purchase could not be completed." }
                    )
                }
            }
        }
    }

    private suspend fun verifyAndAcknowledge(purchase: Purchase): String? {
        val productId = purchase.products.firstOrNull().orEmpty()
        return runCatching {
            onVerifiedPurchase(productId, purchase.purchaseToken)
            if (!purchase.isAcknowledged) {
                val ack = AcknowledgePurchaseParams.newBuilder()
                    .setPurchaseToken(purchase.purchaseToken)
                    .build()
                client.acknowledgePurchase(ack) { }
            }
            null
        }.getOrElse { err ->
            err.message ?: "Failed to verify purchase with Sanka."
        }
    }

    private fun ensureConnected(onReady: (Boolean) -> Unit) {
        if (client.isReady) {
            onReady(true)
            return
        }
        client.startConnection(object : BillingClientStateListener {
            override fun onBillingSetupFinished(result: BillingResult) {
                onReady(result.responseCode == BillingClient.BillingResponseCode.OK)
            }

            override fun onBillingServiceDisconnected() {
                // Reconnects lazily on next load/purchase call.
            }
        })
    }

    fun endConnection() {
        runCatching { client.endConnection() }
    }

    private fun formatIsoPeriodTrial(iso: String): String {
        val clean = iso.trim().uppercase()
        if (clean.startsWith("P") && clean.length >= 3) {
            val num = clean.substring(1, clean.length - 1).toIntOrNull()
            val unit = clean.last()
            if (num != null && num > 0) {
                return when (unit) {
                    'D' -> "$num-day free trial"
                    'W' -> "${num * 7}-day free trial"
                    'M' -> "$num-month free trial"
                    'Y' -> "$num-year free trial"
                    else -> "Free trial"
                }
            }
        }
        return "Free trial"
    }
}
