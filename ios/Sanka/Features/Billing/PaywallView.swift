import StoreKit
import SwiftUI

struct PaywallView: View {
    @ObservedObject var vm: SankaViewModel
    @ObservedObject var storeKit: StoreKitManager
    @Environment(\.dismiss) private var dismiss

    @State private var yearly = true
    @State private var selectedPlan: PlanKind = .circle

    enum PlanKind: String, CaseIterable, Identifiable {
        case individual = "Pro Individual"
        case circle = "Family plan (Circle Pass)"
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

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 16) {
                    VStack(alignment: .leading, spacing: 6) {
                        Label("Sanka Cloud Pro", systemImage: "sparkles")
                            .font(.title2.bold())
                            .foregroundStyle(SankaColors.brandPrimary)
                        Text("Unlock 30-day path history, unlimited private groups, unlimited place alerts (Bubbles), and full journey replays.")
                            .font(.subheadline)
                            .foregroundStyle(.secondary)
                    }

                    if let ent = vm.entitlements, ent.isPro {
                        SankaCard {
                            HStack(spacing: 10) {
                                Image(systemName: "checkmark.seal.fill")
                                    .font(.title2)
                                    .foregroundStyle(SankaColors.brandPrimary)
                                VStack(alignment: .leading, spacing: 2) {
                                    Text(tierTitle(ent.tier)).font(.headline)
                                    Text("\(ent.historyDays)-day history • Unlimited groups & place alerts")
                                        .font(.caption)
                                        .foregroundStyle(.secondary)
                                }
                                Spacer()
                            }

                            if ent.tier == "pro_circle" {
                                Divider()
                                Text("Covered Family / Group (up to \(ent.circleMaxMembers) members)")
                                    .font(.caption.weight(.semibold))
                                    .foregroundStyle(.secondary)
                                if vm.groups.isEmpty {
                                    Text("Create or join a group to share your Family plan (Circle Pass) benefits.")
                                        .font(.caption)
                                        .foregroundStyle(.secondary)
                                } else {
                                    ForEach(vm.groups) { group in
                                        let isBoosted = ent.circleGroupId == group.id
                                        Button {
                                            Task { await vm.selectCircleGroup(group.id) }
                                        } label: {
                                            HStack {
                                                Text(group.name).font(.subheadline.weight(.medium))
                                                Text("(\(group.memberCount)/\(ent.circleMaxMembers))")
                                                    .font(.caption)
                                                    .foregroundStyle(.secondary)
                                                Spacer()
                                                Image(systemName: isBoosted ? "checkmark.circle.fill" : "circle")
                                                    .foregroundStyle(isBoosted ? SankaColors.brandPrimary : .secondary)
                                            }
                                            .padding(.vertical, 4)
                                        }
                                        .buttonStyle(.plain)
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

                    Picker("Billing Period", selection: $yearly) {
                        Text("Yearly (Best Value)").tag(true)
                        Text("Monthly").tag(false)
                    }
                    .pickerStyle(.segmented)

                    VStack(spacing: 10) {
                        planCard(
                            kind: .circle,
                            badge: "Best for Friends & Family",
                            subtitle: "1 payer unlocks Pro for an entire group (up to \(vm.entitlements?.circleMaxMembers ?? 6) members).",
                            product: storeKit.product(for: yearly ? .circleYearly : .circleMonthly),
                            fallbackPrice: yearly ? "$39.99 / year" : "$4.99 / month"
                        )
                        planCard(
                            kind: .individual,
                            badge: "Just for You",
                            subtitle: "30-day history, unlimited groups & place alerts (Bubbles) for your own account.",
                            product: storeKit.product(for: yearly ? .proYearly : .proMonthly),
                            fallbackPrice: yearly ? "$24.99 / year" : "$2.99 / month"
                        )
                    }

                    SankaCard {
                        Text("Included in Pro").font(.headline)
                        featureRow("clock.arrow.circlepath", "30-day activity & route history (vs. 3 days Free)")
                        featureRow("person.3.fill", "Unlimited private groups (vs. 2 Free)")
                        featureRow("dot.radiowaves.left.and.right", "Unlimited place alerts / Bubbles (vs. 2 Free)")
                        featureRow("play.circle.fill", "Full journey time-lapse replay & hangout stats")
                    }

                    if let product = selectedProduct {
                        Button {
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
                                Text("Continue — \(product.displayPrice)")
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
                        Text("Plans are configured in App Store Connect and will load automatically when available.")
                            .font(.footnote)
                            .foregroundStyle(.secondary)
                            .frame(maxWidth: .infinity, alignment: .center)
                    }

                    if let err = storeKit.lastError {
                        Text(err)
                            .font(.footnote)
                            .foregroundStyle(.red)
                    }

                    HStack(spacing: 16) {
                        Button("Restore Purchases") {
                            Task {
                                let ok = await storeKit.restorePurchases()
                                if ok {
                                    await vm.loadEntitlements()
                                    vm.bannerMessage = "Purchases restored"
                                }
                            }
                        }
                        .font(.footnote.weight(.semibold))

                        Spacer()

                        if let url = URL(string: vm.privacyURL) {
                            Link("Privacy", destination: url).font(.footnote)
                        }
                        if let url = URL(string: vm.termsURL) {
                            Link("Terms", destination: url).font(.footnote)
                        }
                    }

                    Text("Payment is charged to your Apple Account at confirmation of purchase. Subscriptions automatically renew unless canceled at least 24 hours before the end of the current period. Manage or cancel anytime in iOS Settings > Apple Account > Subscriptions.")
                        .font(.caption2)
                        .foregroundStyle(.secondary)
                }
                .padding(16)
            }
            .background(SankaColors.bgCanvas.ignoresSafeArea())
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

    private func planCard(kind: PlanKind, badge: String, subtitle: String, product: Product?, fallbackPrice: String) -> some View {
        let isSelected = selectedPlan == kind
        return Button {
            selectedPlan = kind
        } label: {
            SankaCard {
                HStack(alignment: .top) {
                    VStack(alignment: .leading, spacing: 4) {
                        HStack(spacing: 6) {
                            Text(kind.rawValue).font(.headline).foregroundStyle(SankaColors.ink)
                            Text(badge)
                                .font(.caption2.weight(.semibold))
                                .padding(.horizontal, 8)
                                .padding(.vertical, 3)
                                .background(SankaColors.brandPrimary.opacity(0.14), in: Capsule())
                                .foregroundStyle(SankaColors.brandPrimary)
                        }
                        Text(subtitle)
                            .font(.caption)
                            .foregroundStyle(.secondary)
                            .multilineTextAlignment(.leading)
                    }
                    Spacer()
                    Text(product?.displayPrice ?? fallbackPrice)
                        .font(.subheadline.weight(.bold))
                        .foregroundStyle(SankaColors.ink)
                }
            }
            .overlay(
                RoundedRectangle(cornerRadius: 16, style: .continuous)
                    .stroke(isSelected ? SankaColors.brandPrimary : Color.clear, lineWidth: 2)
            )
        }
        .buttonStyle(.plain)
    }

    private func featureRow(_ symbol: String, _ text: String) -> some View {
        HStack(spacing: 10) {
            Image(systemName: symbol)
                .foregroundStyle(SankaColors.brandPrimary)
                .frame(width: 20)
            Text(text).font(.subheadline)
        }
    }

    private func tierTitle(_ tier: String) -> String {
        switch tier {
        case "pro_circle": return "Family plan (Circle Pass) Active"
        case "circle_member": return "Pro via Family plan (Circle Pass)"
        case "pro_individual": return "Sanka Pro Active"
        default: return "Sanka Free"
        }
    }

    private func openManageSubscriptions() async {
        guard let scene = UIApplication.shared.connectedScenes.first as? UIWindowScene else { return }
        try? await AppStore.showManageSubscriptions(in: scene)
    }
}
