import StoreKit
import SwiftUI

struct PaywallView: View {
    @ObservedObject var vm: SankaViewModel
    @ObservedObject var storeKit: StoreKitManager
    @Environment(\.dismiss) private var dismiss
    @Environment(\.colorScheme) private var colorScheme

    @State private var yearly = true
    @State private var selectedPlan: PlanKind = .circle

    enum PlanKind: String, CaseIterable, Identifiable {
        case circle = "Family Plan"
        case individual = "Pro Individual"
        var id: String { rawValue }
    }

    private var selectedProductID: SankaProductID {
        switch (selectedPlan, yearly) {
        case (.individual, false): return .proMonthly
        case (.individual, true): return .proYearly
        case (.circle, false): return .circleMonthly
        case (.circle, true): return .circleYearly
        }
    }

    private var selectedProduct: Product? {
        storeKit.product(for: selectedProductID)
    }

    private var circleMaxMembers: Int {
        vm.entitlements?.circleMaxMembers ?? 6
    }

    private var freeHistoryDays: Int {
        let h = vm.entitlements?.historyDays ?? 3
        return vm.entitlements?.isPro == true ? 3 : h
    }

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 16) {
                    heroHeader

                    if let ent = vm.entitlements, ent.isPro {
                        activeSubscriptionCard(ent)
                    }

                    billingPeriodToggle

                    VStack(spacing: 12) {
                        planCard(
                            kind: .circle,
                            symbol: "person.3.fill",
                            badge: "Most Popular · Up to \(circleMaxMembers)",
                            subtitle: "One subscription covers your entire family or group — including members on Android.",
                            product: storeKit.product(for: yearly ? .circleYearly : .circleMonthly),
                            fallbackPrice: yearly ? "$39.99" : "$4.99",
                            fallbackMonthlyEquivalent: "$3.33 / mo"
                        )
                        planCard(
                            kind: .individual,
                            symbol: "person.fill",
                            badge: "Just for You",
                            subtitle: "Full 30-day trip history, unlimited circles & place alerts for your personal account.",
                            product: storeKit.product(for: yearly ? .proYearly : .proMonthly),
                            fallbackPrice: yearly ? "$24.99" : "$2.99",
                            fallbackMonthlyEquivalent: "$2.08 / mo"
                        )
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
            .navigationTitle("Sanka Pro")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("Close") { dismiss() }
                }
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
        VStack(alignment: .leading, spacing: 10) {
            HStack(spacing: 6) {
                Image(systemName: "sparkles")
                    .font(.caption.weight(.bold))
                Text("SANKA PRO")
                    .font(.sanka(.caption2, weight: .bold))
                    .tracking(0.8)
            }
            .foregroundStyle(.white)
            .padding(.horizontal, 10)
            .padding(.vertical, 5)
            .background(.white.opacity(0.20), in: Capsule())

            Text("Stay effortlessly close to the people who matter")
                .font(.sanka(.title2, weight: .bold))
                .foregroundStyle(.white)
                .fixedSize(horizontal: false, vertical: true)

            Text("Unlock 30 days of journeys, unlimited private circles and place alerts, and cover your whole family under one plan.")
                .font(.sanka(.subheadline))
                .foregroundStyle(.white.opacity(0.90))
                .fixedSize(horizontal: false, vertical: true)
        }
        .padding(18)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background { SankaRadarHeroBackdrop(centerYFraction: 0.34) }
        .clipShape(RoundedRectangle(cornerRadius: 16, style: .continuous))
        .overlay(
            RoundedRectangle(cornerRadius: 16, style: .continuous)
                .stroke(.white.opacity(0.22), lineWidth: 1)
        )
        .shadow(color: SankaColors.brandPrimary.opacity(0.28), radius: 12, y: 4)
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
                    Text("\(ent.historyDays)-day history • Unlimited circles & place alerts")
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
                    Text("Create or join a private group to share your Family Plan benefits with everyone in it.")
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
            periodButton(title: "Yearly", badge: "Save 33%", active: yearly) {
                SankaHaptics.tick()
                withAnimation(.spring(response: 0.28, dampingFraction: 0.85)) { yearly = true }
            }
            periodButton(title: "Monthly", badge: nil, active: !yearly) {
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

    private func periodButton(title: String, badge: String?, active: Bool, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            HStack(spacing: 6) {
                Text(title)
                    .font(.sanka(.subheadline, weight: .semibold))
                if let badge {
                    Text(badge)
                        .font(.sanka(.caption2, weight: .bold))
                        .foregroundStyle(active ? SankaColors.brandPrimary : .white)
                        .padding(.horizontal, 7)
                        .padding(.vertical, 2)
                        .background(active ? .white : SankaColors.activityWalking, in: Capsule())
                }
            }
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
                                    (kind == .circle ? SankaColors.brandPrimary : SankaColors.muted).opacity(0.15),
                                    in: Capsule()
                                )
                                .foregroundStyle(kind == .circle ? SankaColors.brandPrimary : SankaColors.muted)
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
        SankaCard(accent: SankaColors.brandPrimary) {
            SankaSectionHeader(title: "Everything unlocked with Pro", symbol: "star.fill", tint: SankaColors.brandPrimary)
            featureRow(
                "clock.arrow.circlepath",
                tint: SankaColors.brandPrimary,
                title: "30-day route & stop history",
                detail: "Look back a full month of walks, drives, and stops (vs. \(freeHistoryDays) days on Free)."
            )
            featureRow(
                "person.3.fill",
                tint: SankaColors.activityWalking,
                title: "Unlimited private circles",
                detail: "Create separate groups for family, close friends, and trips (vs. 2 on Free)."
            )
            featureRow(
                "dot.radiowaves.left.and.right",
                tint: SankaColors.activityDriving,
                title: "Unlimited place alerts (Bubbles)",
                detail: "Instant arrival & departure alerts for Home, Work, School, and more (vs. 2 on Free)."
            )
            featureRow(
                "play.circle.fill",
                tint: Color(hex: "#EC4899"),
                title: "Time-lapse replays & hangout insights",
                detail: "Watch smooth route replays and see how often you cross paths with your circle."
            )
            featureRow(
                "heart.circle.fill",
                tint: SankaColors.activityRunning,
                title: "One Family Plan covers everyone",
                detail: "Up to \(circleMaxMembers) people in your group get full Pro — even friends on Android."
            )
        }
    }

    @ViewBuilder
    private var purchaseActionSection: some View {
        if let product = selectedProduct {
            let periodWord = yearly ? "year" : "month"
            Button {
                SankaHaptics.medium()
                Task {
                    let ok = await storeKit.purchase(product, userUUIDString: vm.currentUser?.id)
                    if ok {
                        await vm.loadEntitlements()
                        vm.bannerMessage = "Welcome to Sanka Pro!"
                        dismiss()
                    }
                }
            } label: {
                if storeKit.isPurchasing {
                    ProgressView().tint(.white)
                } else {
                    Text("Continue with \(selectedPlan.rawValue) — \(product.displayPrice) / \(periodWord)")
                }
            }
            .buttonStyle(SankaPrimaryButtonStyle())
            .disabled(storeKit.isPurchasing)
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
        case "pro_circle": return "Family Plan (Circle Pass) Active"
        case "circle_member": return "Pro via Family Plan"
        case "pro_individual": return "Sanka Pro Active"
        default: return "Sanka Free"
        }
    }

    private func openManageSubscriptions() async {
        guard let scene = UIApplication.shared.connectedScenes.first as? UIWindowScene else { return }
        try? await AppStore.showManageSubscriptions(in: scene)
    }
}
