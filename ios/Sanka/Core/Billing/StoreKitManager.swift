import Foundation
import StoreKit

enum SankaProductID: String, CaseIterable {
    case proMonthly = "sanka.pro.monthly"
    case proYearly = "sanka.pro.yearly"
    case circleMonthly = "sanka.circle.monthly"
    case circleYearly = "sanka.circle.yearly"

    var isCirclePass: Bool {
        self == .circleMonthly || self == .circleYearly
    }

    var isYearly: Bool {
        self == .proYearly || self == .circleYearly
    }
}

@MainActor
final class StoreKitManager: ObservableObject {
    @Published var products: [Product] = []
    @Published var isLoadingProducts = false
    @Published var isPurchasing = false
    @Published var lastError: String?

    var onVerifiedJWS: ((String) async throws -> Void)?
    private var updatesTask: Task<Void, Never>?

    init() {
        updatesTask = Task.detached(priority: .background) { [weak self] in
            for await verification in Transaction.updates {
                guard let self else { break }
                if case .verified(let transaction) = verification {
                    try? await self.deliverVerified(jws: verification.jwsRepresentation, transaction: transaction)
                }
            }
        }
    }

    deinit {
        updatesTask?.cancel()
    }

    func loadProducts() async {
        isLoadingProducts = true
        lastError = nil
        do {
            let ids = Set(SankaProductID.allCases.map(\.rawValue))
            let fetched = try await Product.products(for: ids)
            products = fetched.sorted { $0.price < $1.price }
        } catch {
            lastError = "Unable to load App Store plans right now."
        }
        isLoadingProducts = false
    }

    func product(for id: SankaProductID) -> Product? {
        products.first { $0.id == id.rawValue }
    }

    func purchase(_ product: Product, userUUIDString: String?) async -> Bool {
        isPurchasing = true
        lastError = nil
        defer { isPurchasing = false }

        var options: Set<Product.PurchaseOption> = []
        if let raw = userUUIDString, let token = UUID(uuidString: raw) {
            options.insert(.appAccountToken(token))
        }

        do {
            let result = try await product.purchase(options: options)
            switch result {
            case .success(let verification):
                switch verification {
                case .verified(let transaction):
                    try await deliverVerified(jws: verification.jwsRepresentation, transaction: transaction)
                    return true
                case .unverified:
                    lastError = "Could not verify purchase with the App Store."
                    return false
                }
            case .userCancelled:
                return false
            case .pending:
                lastError = "Purchase is pending approval."
                return false
            @unknown default:
                return false
            }
        } catch {
            lastError = error.localizedDescription
            return false
        }
    }

    func restorePurchases() async -> Bool {
        isPurchasing = true
        lastError = nil
        defer { isPurchasing = false }
        do {
            try await AppStore.sync()
            var synced = false
            for await verification in Transaction.currentEntitlements {
                if case .verified(let transaction) = verification {
                    try await deliverVerified(jws: verification.jwsRepresentation, transaction: transaction)
                    synced = true
                }
            }
            if !synced {
                lastError = "No active Sanka subscriptions were found for this Apple Account."
            }
            return synced
        } catch {
            lastError = error.localizedDescription
            return false
        }
    }

    private func deliverVerified(jws: String, transaction: Transaction) async throws {
        if let handler = onVerifiedJWS {
            try await handler(jws)
        }
        await transaction.finish()
    }
}
