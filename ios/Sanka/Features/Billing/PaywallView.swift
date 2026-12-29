import StoreKit
import SwiftUI

struct PaywallView: View {
    @ObservedObject var vm: SankaViewModel
    @ObservedObject var storeKit: StoreKitManager
    @Environment(\.dismiss) private var dismiss
    @Environment(\.colorScheme) private var colorScheme

    @State private var yearly = true
    @State private var selectedPlan: PlanKind = .pro

    enum PlanKind: String, CaseIterable, Identifiable {
        case pro = "Sanka Pro"
        case plus = "Sanka Plus"
        var id: String { rawValue }
    }

    private var selectedProductID: SankaProductID {
        switch (selectedPlan, yearly) {
        case (.plus, false): return .plusMonthly
        case (.plus, true): return .plusYearly
        case (.pro, false): return .proMonthly
        case (.pro, true): return .proYearly
        }
    }

    private var selectedProduct: Product? {
        storeKit.product(for: selectedProductID)
    }

    private var circleMaxMembers: Int {
        vm.entitlements?.circleMaxMembers ?? 10
    }

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 16) {
                    heroHeader

                    if let prompt = vm.paywallFeaturePrompt, !prompt.isEmpty {
                        HStack(spacing: 10) {
                            Image(systemName: "lock.open.fill")
                                .font(.subheadline.weight(.bold))
                                .foregroundStyle(SankaColors.brandPrimary)
                            Text(prompt)
                                .font(.sanka(.footnote, weight: .semibold))
                                .foregroundStyle(SankaColors.ink)
                                .fixedSize(horizontal: false, vertical: true)
                            Spacer(minLength: 0)
                        }
                        .padding(12)
                        .background(SankaColors.brandPrimary.opacity(0.10), in: RoundedRectangle(cornerRadius: 12, style: .continuous))
                        .overlay(
                            RoundedRectangle(cornerRadius: 12, style: .continuous)
                                .stroke(SankaColors.brandPrimary.opacity(0.24), lineWidth: 1)
                        )
                    }

                    if let ent = vm.entitlements, ent.hasPlusOrHigher {
                        activeSubscriptionCard(ent)
                    }

                    billingPeriodToggle

                    VStack(spacing: 12) {
                        planCard(
                            kind: .pro,
                            symbol: "person.3.fill",
                            badge: "Family · Up to \(circleMaxMembers)",
                            subtitle: "Covers 1 circle up to \(circleMaxMembers) members (iOS & Android), 90-day history, unlimited Place Alerts, Driving Reports & High-Speed alerts.",
                            product: storeKit.product(for: yearly ? .proYearly : .proMonthly),
                            fallbackPrice: yearly ? "$64.99" : "$7.99",
                            fallbackMonthlyEquivalent: "$5.42 / mo"
                        )
                        planCard(
                            kind: .plus,
                            symbol: "person.fill",
                            badge: "Individual · 1 User",
                            subtitle: "30-day history, unlimited groups, 5 Place Alerts, 30-day friend Route Replay, Battery & Inactivity alerts, and all 8 App Icons.",
                            product: storeKit.product(for: yearly ? .plusYearly : .plusMonthly),
                            fallbackPrice: yearly ? "$34.99" : "$3.99",
                            fallbackMonthlyEquivalent: "$2.92 / mo"
                        )
                        freeTierCard
                    }

                    includedBenefitsCard

                    purchaseActionSection

                    if let err = storeKit.lastError {
                        HStack(spacing: 8) {
                            Image(systemName: "exclamationmark.triangle.fill")
                                .foregroundStyle(Color(hex: "#EA4335"))
                            Text(err)
                                .font(.footnote)
                                .foregroundStyle(Color(hex: "#EA4335"))
                                .fixedSize(horizontal: false, vertical: true)
                        }
                        .padding(12)
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .background(Color(hex: "#EA4335").opacity(0.10), in: RoundedRectangle(cornerRadius: 10, style: .continuous))
                    }

                    legalFooter
                }
                .padding(16)
            }
            .background { SankaScreenBackground() }
            .navigationTitle("Upgrade Sanka")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("Close") { dismiss() }
                }
            }
            .onAppear {
                selectedPlan = vm.paywallPreferredPlan == .plus ? .plus : .pro
            }
            .onDisappear {
                vm.paywallFeaturePrompt = nil
            }
            .task {
                if storeKit.products.isEmpty {
                    await storeKit.loadProducts()
                }
            }
        }
    }

    // MARK: - Sections

    private var heroHeader: some View {
        HStack(spacing: 12) {
            Image(systemName: "sparkles")
                .font(.subheadline.weight(.bold))
                .foregroundStyle(.white)
                .frame(width: 34, height: 34)
                .background(.white.opacity(0.22), in: RoundedRectangle(cornerRadius: 10, style: .continuous))
            VStack(alignment: .leading, spacing: 2) {
                Text("Sanka Plans — Always Ad-Free")
                    .font(.sanka(.subheadline, weight: .bold))
                    .foregroundStyle(.white)
                Text("7-day free trial on Plus (1 user) & Pro (up to \(circleMaxMembers) members).")
                    .font(.caption)
                    .foregroundStyle(.white.opacity(0.90))
                    .lineLimit(2)
            }
            Spacer(minLength: 0)
        }
        .padding(.horizontal, 14)
        .padding(.vertical, 11)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background { SankaRadarHeroBackdrop(centerYFraction: 0.45) }
        .clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))
        .overlay(
            RoundedRectangle(cornerRadius: 14, style: .continuous)
                .stroke(.white.opacity(0.22), lineWidth: 1)
        )
        .shadow(color: SankaColors.brandPrimary.opacity(0.22), radius: 8, y: 3)
    }

    private var freeTierCard: some View {
        let isCurrentFree = !(vm.entitlements?.hasPlusOrHigher ?? false)
        return VStack(alignment: .leading, spacing: 8) {
            HStack(alignment: .center, spacing: 10) {
                Image(systemName: "checkmark.shield.fill")
                    .font(.subheadline.weight(.bold))
                    .foregroundStyle(SankaColors.activityWalking)
                    .frame(width: 34, height: 34)
                    .background(SankaColors.activityWalking.opacity(0.14), in: RoundedRectangle(cornerRadius: 10, style: .continuous))

                VStack(alignment: .leading, spacing: 2) {
                    HStack(spacing: 6) {
                        Text("Free")
                            .font(.sanka(.headline, weight: .bold))
                            .foregroundStyle(SankaColors.ink)
                        if isCurrentFree {
                            Text("Current Plan")
                                .font(.sanka(.caption2, weight: .bold))
                                .padding(.horizontal, 8)
                                .padding(.vertical, 3)
                                .background(SankaColors.activityWalking.opacity(0.15), in: Capsule())
                                .foregroundStyle(SankaColors.activityWalking)
                        }
                    }
                    Text("Core ad-free live location sharing")
                        .font(.caption)
                        .foregroundStyle(.secondary)
                }

                Spacer(minLength: 4)

                VStack(alignment: .trailing, spacing: 0) {
                    Text("$0")
                        .font(.sanka(.title3, weight: .bold))
                        .foregroundStyle(SankaColors.ink)
                    Text("forever")
                        .font(.caption2)
                        .foregroundStyle(.secondary)
                }
            }

            Divider().opacity(0.45)

            VStack(alignment: .leading, spacing: 4) {
                freeBullet("1 private group • 1 Place Alert")
                freeBullet("2-day own history • 24-hour friend history")
                freeBullet("Own 2-day Route Replay (friend replay requires Plus)")
                freeBullet("Basic Emergency SOS • Coral & Green App Icons • No ads")
            }
        }
        .padding(13)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(SankaColors.bgSurface, in: RoundedRectangle(cornerRadius: 14, style: .continuous))
        .overlay(
            RoundedRectangle(cornerRadius: 14, style: .continuous)
                .stroke(isCurrentFree ? SankaColors.activityWalking.opacity(0.45) : SankaColors.borderSubtle, lineWidth: 1)
        )
    }

    private func freeBullet(_ text: String) -> some View {
        HStack(alignment: .top, spacing: 6) {
            Image(systemName: "checkmark")
                .font(.caption2.weight(.bold))
                .foregroundStyle(SankaColors.activityWalking)
                .padding(.top, 2)
            Text(text)
                .font(.caption)
                .foregroundStyle(.secondary)
                .fixedSize(horizontal: false, vertical: true)
        }
    }

    private func activeSubscriptionCard(_ ent: EntitlementsDto) -> some View {
        SankaCard(accent: SankaColors.activityWalking) {
            HStack(spacing: 12) {
                Image(systemName: "checkmark.seal.fill")
                    .font(.title2)
                    .foregroundStyle(SankaColors.activityWalking)
                    .frame(width: 40, height: 40)
                    .background(SankaColors.activityWalking.opacity(0.14), in: RoundedRectangle(cornerRadius: 11, style: .continuous))
                VStack(alignment: .leading, spacing: 2) {
                    Text(tierTitle(ent.tier))
                        .font(.sanka(.headline, weight: .bold))
                        .foregroundStyle(SankaColors.ink)
                    let placesLabel = ent.maxBubbles == 0 ? "Unlimited Place Alerts" : "\(ent.maxBubbles) Place Alerts"
                    Text("\(ent.historyDays)-day history • Unlimited groups • \(placesLabel)")
                        .font(.caption)
                        .foregroundStyle(.secondary)
                }
                Spacer(minLength: 0)
            }

            if ent.tier == "pro_circle" {
                Divider()
                Text("Choose your covered group (up to \(ent.circleMaxMembers) members)")
                    .font(.sanka(.caption, weight: .semibold))
                    .foregroundStyle(SankaColors.muted)
                if vm.groups.isEmpty {
                    Text("Create or join a private group to share your Sanka Pro benefits with everyone in it.")
                        .font(.caption)
                        .foregroundStyle(.secondary)
                } else {
                    VStack(spacing: 6) {
                        ForEach(vm.groups) { group in
                            let isBoosted = ent.circleGroupId == group.id
                            let grpColor = Color(hex: group.accentColor)
                            Button {
                                SankaHaptics.tap()
                                Task { await vm.selectCircleGroup(group.id) }
                            } label: {
                                HStack(spacing: 10) {
                                    Image(systemName: SankaIconCatalog.groupSymbol(group.icon))
                                        .font(.caption.weight(.bold))
                                        .foregroundStyle(grpColor)
                                        .frame(width: 30, height: 30)
                                        .background(grpColor.opacity(0.14), in: Circle())
                                    Text(group.name)
                                        .font(.sanka(.subheadline, weight: .semibold))
                                        .foregroundStyle(SankaColors.ink)
                                    Text("(\(group.memberCount)/\(ent.circleMaxMembers))")
                                        .font(.caption)
                                        .foregroundStyle(.secondary)
                                    Spacer()
                                    Image(systemName: isBoosted ? "checkmark.circle.fill" : "circle")
                                        .foregroundStyle(isBoosted ? SankaColors.brandPrimary : SankaColors.muted)
                                }
                                .padding(.horizontal, 10)
                                .padding(.vertical, 8)
                                .background(
                                    isBoosted ? SankaColors.brandPrimary.opacity(0.10) : SankaColors.bgElevated.opacity(0.6),
                                    in: RoundedRectangle(cornerRadius: 10, style: .continuous)
                                )
                            }
                            .buttonStyle(.plain)
                        }
                    }
                }
            }

            Button {
                Task { await openManageSubscriptions() }
            } label: {
                Label("Manage Subscription", systemImage: "creditcard")
            }
            .buttonStyle(SankaSecondaryButtonStyle())
        }
    }

    private var billingPeriodToggle: some View {
        HStack(spacing: 4) {
            periodButton(title: "Yearly", active: yearly) {
                SankaHaptics.tick()
                withAnimation(.spring(response: 0.28, dampingFraction: 0.85)) { yearly = true }
            }
            periodButton(title: "Monthly", active: !yearly) {
                SankaHaptics.tick()
                withAnimation(.spring(response: 0.28, dampingFraction: 0.85)) { yearly = false }
            }
        }
        .padding(4)
        .background(SankaColors.brandPrimary.opacity(0.08), in: RoundedRectangle(cornerRadius: 12, style: .continuous))
        .overlay(
            RoundedRectangle(cornerRadius: 12, style: .continuous)
                .stroke(SankaColors.brandPrimary.opacity(0.18), lineWidth: 1)
        )
    }

    private func periodButton(title: String, active: Bool, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Text(title)
                .font(.sanka(.subheadline, weight: .semibold))
                .foregroundStyle(active ? .white : SankaColors.ink)
                .frame(maxWidth: .infinity)
                .frame(minHeight: 38)
                .background {
                    if active {
                        RoundedRectangle(cornerRadius: 9, style: .continuous)
                            .fill(
                                LinearGradient(
                                    colors: [SankaColors.brandPrimary, SankaColors.brandPrimary.opacity(0.86)],
                                    startPoint: .topLeading,
                                    endPoint: .bottomTrailing
                                )
                            )
                            .shadow(color: SankaColors.brandPrimary.opacity(0.28), radius: 5, y: 2)
                    }
                }
                .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
    }

    private func planCard(
        kind: PlanKind,
        symbol: String,
        badge: String,
        subtitle: String,
        product: Product?,
        fallbackPrice: String,
        fallbackMonthlyEquivalent: String
    ) -> some View {
        let isSelected = selectedPlan == kind
        let isDark = colorScheme == .dark
        let mainPrice = product?.displayPrice ?? fallbackPrice
        let periodSuffix = yearly ? "/ year" : "/ month"
        let monthlyBreakdown: String? = {
            guard yearly else { return nil }
            if let product {
                let perMonth = product.price / Decimal(12)
                return "\(perMonth.formatted(product.priceFormatStyle)) / mo"
            }
            return fallbackMonthlyEquivalent
        }()

        return Button {
            SankaHaptics.tick()
            withAnimation(.spring(response: 0.28, dampingFraction: 0.85)) {
                selectedPlan = kind
            }
        } label: {
            VStack(alignment: .leading, spacing: 10) {
                HStack(alignment: .top, spacing: 10) {
                    Image(systemName: symbol)
                        .font(.subheadline.weight(.bold))
                        .foregroundStyle(isSelected ? .white : SankaColors.brandPrimary)
                        .frame(width: 36, height: 36)
                        .background(
                            isSelected ? SankaColors.brandPrimary : SankaColors.brandPrimary.opacity(0.13),
                            in: RoundedRectangle(cornerRadius: 10, style: .continuous)
                        )

                    VStack(alignment: .leading, spacing: 4) {
                        HStack(spacing: 6) {
                            Text(kind.rawValue)
                                .font(.sanka(.headline, weight: .bold))
                                .foregroundStyle(SankaColors.ink)
                            Text(badge)
                                .font(.sanka(.caption2, weight: .bold))
                                .padding(.horizontal, 8)
                                .padding(.vertical, 3)
                                .background(
                                    (kind == .pro ? SankaColors.brandPrimary : SankaColors.muted).opacity(0.15),
                                    in: Capsule()
                                )
                                .foregroundStyle(kind == .pro ? SankaColors.brandPrimary : SankaColors.muted)
                        }
                        Text(subtitle)
                            .font(.caption)
                            .foregroundStyle(.secondary)
                            .multilineTextAlignment(.leading)
                            .fixedSize(horizontal: false, vertical: true)
                    }

                    Spacer(minLength: 4)

                    Image(systemName: isSelected ? "checkmark.circle.fill" : "circle")
                        .font(.title3)
                        .foregroundStyle(isSelected ? SankaColors.brandPrimary : SankaColors.borderStrong)
                }

                Divider().opacity(0.5)

                HStack(alignment: .firstTextBaseline) {
                    Text(mainPrice)
                        .font(.sanka(.title3, weight: .bold))
                        .foregroundStyle(SankaColors.ink)
                    Text(periodSuffix)
                        .font(.caption)
                        .foregroundStyle(.secondary)
                    Spacer()
                    if let monthlyBreakdown {
                        Text("Just \(monthlyBreakdown)")
                            .font(.sanka(.caption, weight: .semibold))
                            .foregroundStyle(SankaColors.activityWalking)
                            .padding(.horizontal, 8)
                            .padding(.vertical, 3)
                            .background(SankaColors.activityWalking.opacity(0.12), in: Capsule())
                    }
                }
            }
            .padding(14)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background {
                ZStack {
                    RoundedRectangle(cornerRadius: 14, style: .continuous)
                        .fill(SankaColors.bgSurface)
                    if isSelected {
                        RoundedRectangle(cornerRadius: 14, style: .continuous)
                            .fill(SankaColors.brandPrimary.opacity(isDark ? 0.14 : 0.06))
                    }
                }
            }
            .overlay(
                RoundedRectangle(cornerRadius: 14, style: .continuous)
                    .stroke(isSelected ? SankaColors.brandPrimary : SankaColors.borderSubtle, lineWidth: isSelected ? 2 : 1)
            )
            .shadow(color: isSelected ? SankaColors.brandPrimary.opacity(0.16) : .clear, radius: 8, y: 3)
        }
        .buttonStyle(.plain)
    }

    private var includedBenefitsCard: some View {
        let isProSel = selectedPlan == .pro
        return SankaCard(accent: SankaColors.brandPrimary) {
            SankaSectionHeader(
                title: isProSel ? "Everything in Sanka Pro (Family)" : "Everything in Sanka Plus (Individual)",
                symbol: isProSel ? "crown.fill" : "star.fill",
                tint: SankaColors.brandPrimary
            )
            featureRow(
                "clock.arrow.circlepath",
                tint: SankaColors.brandPrimary,
                title: isProSel ? "90-day location history" : "30-day location history",
                detail: "For both you and your friends (vs. 2 days own / 24h friends on Free)."
            )
            featureRow(
                "person.3.fill",
                tint: SankaColors.activityWalking,
                title: "Unlimited private groups",
                detail: "Create separate groups for family, close friends, and trips (vs. 1 on Free)."
            )
            featureRow(
                "dot.radiowaves.left.and.right",
                tint: SankaColors.activityDriving,
                title: isProSel ? "Unlimited Place Alerts" : "Up to 5 Place Alerts",
                detail: "Instant arrival & departure alerts for Home, Work, School, and more (vs. 1 on Free)."
            )
            featureRow(
                "play.circle.fill",
                tint: Color(hex: "#EC4899"),
                title: "30-day Route Replay (you & friends)",
                detail: "Replay your own and friends' journeys over the last 30 days (Free includes own 2-day replay only)."
            )
            featureRow(
                "battery.25percent",
                tint: SankaColors.batteryMedium,
                title: "Low-Battery, Inactivity & Priority SOS alerts",
                detail: "Get notified when a loved one's battery runs low, their phone goes silent, or they send Priority SOS."
            )
            featureRow(
                "car.fill",
                tint: isProSel ? Color(hex: "#EA580C") : SankaColors.muted,
                title: isProSel ? "Driving Reports & High-Speed alerts" : "Driving Reports & High-Speed alerts (Sanka Pro)",
                detail: "Driving safety score, top speed, harsh braking/acceleration stats, and instant speeding alerts."
            )
            featureRow(
                "app.badge.checkmark.fill",
                tint: Color(hex: "#8B5CF6"),
                title: isProSel ? "Covers up to \(circleMaxMembers) members + all 8 App Icons" : "All 8 custom App Icon colors",
                detail: isProSel
                    ? "One Sanka Pro plan unlocks full benefits for up to \(circleMaxMembers) people in your circle — including Android."
                    : "Personalize your Home Screen with every Sanka icon color (Coral & Green are free)."
            )
        }
    }

    @ViewBuilder
    private var purchaseActionSection: some View {
        if let product = selectedProduct {
            let periodWord = yearly ? "year" : "month"
            let trialLabel = storeKit.freeTrialLabel(for: product)
            Button {
                SankaHaptics.medium()
                Task {
                    let ok = await storeKit.purchase(product, userUUIDString: vm.currentUser?.id)
                    if ok {
                        await vm.loadEntitlements()
                        vm.bannerMessage = "Welcome to \(selectedPlan.rawValue)!"
                        dismiss()
                    }
                }
            } label: {
                Text(storeKit.isPurchasing
                     ? "Completing purchase…"
                     : (trialLabel != nil
                        ? "Start \(trialLabel!) — then \(product.displayPrice) / \(periodWord)"
                        : "Continue with \(selectedPlan.rawValue) — \(product.displayPrice) / \(periodWord)"))
            }
            .buttonStyle(SankaPrimaryButtonStyle())
            .disabled(storeKit.isPurchasing)
            if storeKit.isPurchasing {
                SankaStagedLoader(
                    label: "Contacting App Store…",
                    stillTryingLabel: "Still waiting for App Store…",
                    timeoutReason: "App Store is taking longer than expected. If you weren't charged, try again.",
                    style: .inline
                )
            }
        } else if storeKit.isLoadingProducts {
            SankaStagedLoader(
                label: "Loading App Store plans…",
                stillTryingLabel: "Still trying…",
                timeoutReason: "Couldn't reach the App Store right now.",
                style: .centered,
                onRetry: { Task { await storeKit.loadProducts() } }
            )
        } else {
            VStack(spacing: 10) {
                Text("App Store plans aren't available yet on this build. Once products are approved in App Store Connect, pricing and checkout appear here automatically.")
                    .font(.footnote)
                    .foregroundStyle(.secondary)
                    .multilineTextAlignment(.center)
                Button("Retry Loading Plans") {
                    SankaHaptics.tap()
                    Task { await storeKit.loadProducts() }
                }
                .buttonStyle(SankaSecondaryButtonStyle(tint: SankaColors.brandPrimary))
            }
            .frame(maxWidth: .infinity)
        }
    }

    private var legalFooter: some View {
        VStack(spacing: 10) {
            HStack(spacing: 16) {
                Button("Restore Purchases") {
                    SankaHaptics.tap()
                    Task {
                        let ok = await storeKit.restorePurchases()
                        if ok {
                            await vm.loadEntitlements()
                            vm.bannerMessage = "Purchases restored"
                        }
                    }
                }
                .font(.footnote.weight(.semibold))
                .foregroundStyle(SankaColors.brandPrimary)

                Spacer()

                if let url = URL(string: vm.privacyURL) {
                    Link("Privacy Policy", destination: url).font(.footnote)
                }
                if let url = URL(string: vm.termsURL) {
                    Link("Terms of Use", destination: url).font(.footnote)
                }
            }

            Text("Payment is charged to your Apple Account at confirmation of purchase. Subscriptions automatically renew unless canceled at least 24 hours before the end of the current period. Manage or cancel anytime in iOS Settings > Apple Account > Subscriptions.")
                .font(.caption2)
                .foregroundStyle(.secondary)
                .fixedSize(horizontal: false, vertical: true)
        }
        .padding(.top, 2)
    }

    private func featureRow(_ symbol: String, tint: Color, title: String, detail: String) -> some View {
        HStack(alignment: .top, spacing: 10) {
            Image(systemName: symbol)
                .font(.footnote.weight(.semibold))
                .foregroundStyle(tint)
                .frame(width: 28, height: 28)
                .background(tint.opacity(0.13), in: RoundedRectangle(cornerRadius: 8, style: .continuous))
            VStack(alignment: .leading, spacing: 2) {
                Text(title)
                    .font(.sanka(.subheadline, weight: .semibold))
                    .foregroundStyle(SankaColors.ink)
                Text(detail)
                    .font(.caption)
                    .foregroundStyle(.secondary)
                    .fixedSize(horizontal: false, vertical: true)
            }
            Spacer(minLength: 0)
        }
    }

    private func tierTitle(_ tier: String) -> String {
        switch tier {
        case "pro_circle": return "Sanka Pro (Family) Active"
        case "circle_member": return "Sanka Pro via Family Circle"
        case "pro_individual": return "Sanka Plus Active"
        default: return "Sanka Free"
        }
    }

    private func openManageSubscriptions() async {
        guard let scene = UIApplication.shared.connectedScenes.first as? UIWindowScene else { return }
        try? await AppStore.showManageSubscriptions(in: scene)
    }
}
