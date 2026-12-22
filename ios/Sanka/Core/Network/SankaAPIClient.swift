import Foundation

enum SankaAPIError: LocalizedError {
    case invalidURL
    case serverError(Int, String)
    case upgradeRequired(String)
    case unauthorized

    var errorDescription: String? {
        switch self {
        case .invalidURL: return "Invalid server URL"
        case .serverError(_, let msg): return msg
        case .upgradeRequired(let msg): return msg
        case .unauthorized: return "Session expired. Please sign in again."
        }
    }
}

/// Serializes concurrent 401 refresh attempts into a single network call so rotating
/// refresh tokens never race and revoke each other when multiple requests fire together.
private actor RefreshCoordinator {
    private var inFlight: Task<TokenPairResponse?, Never>?

    func refresh(operation: @escaping @Sendable () async -> TokenPairResponse?) async -> TokenPairResponse? {
        if let existing = inFlight {
            return await existing.value
        }
        let task = Task<TokenPairResponse?, Never> {
            await operation()
        }
        inFlight = task
        let result = await task.value
        inFlight = nil
        return result
    }
}

final class SankaAPIClient: @unchecked Sendable {
    private let store: SessionStore
    private let session: URLSession
    private let connectivitySession: URLSession
    private let decoder = JSONDecoder()
    private let encoder = JSONEncoder()
    private let refreshCoordinator = RefreshCoordinator()
    /// Called when the server definitively rejects the stored refresh token (not on network errors).
    var onSessionExpired: (() -> Void)?

    init(store: SessionStore) {
        self.store = store
        let cfg = URLSessionConfiguration.default
        cfg.timeoutIntervalForRequest = 20
        cfg.requestCachePolicy = .useProtocolCachePolicy
        cfg.urlCache = URLCache(memoryCapacity: 24 * 1024 * 1024, diskCapacity: 64 * 1024 * 1024, diskPath: "sanka_http_cache")
        self.session = URLSession(configuration: cfg)

        // Background location uploads often fire right at the edge of home/office Wi-Fi while the
        // phone hands off to 5G/LTE; waiting briefly for connectivity prevents dropping the upload.
        let bgCfg = URLSessionConfiguration.default
        bgCfg.waitsForConnectivity = true
        bgCfg.timeoutIntervalForRequest = 18
        bgCfg.timeoutIntervalForResource = 22
        bgCfg.allowsCellularAccess = true
        bgCfg.allowsExpensiveNetworkAccess = true
        bgCfg.allowsConstrainedNetworkAccess = true
        self.connectivitySession = URLSession(configuration: bgCfg)
    }

    static func normalizeServerURL(_ raw: String) -> String {
        let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines).trimmingCharacters(in: CharacterSet(charactersIn: "/"))
        if trimmed.isEmpty { return "" }
        if trimmed.hasPrefix("http://") || trimmed.hasPrefix("https://") {
            return trimmed
        }
        return "https://\(trimmed)"
    }

    func request<T: Decodable>(
        _ method: String,
        path: String,
        body: Encodable? = nil,
        baseURLOverride: String? = nil,
        authenticated: Bool = true,
        allowRetry: Bool = true,
        waitForConnectivity: Bool = false
    ) async throws -> T {
        let base = Self.normalizeServerURL(baseURLOverride ?? store.serverURL)
        guard !base.isEmpty, let url = URL(string: base + path) else {
            throw SankaAPIError.invalidURL
        }

        var req = URLRequest(url: url)
        req.httpMethod = method
        req.setValue("application/json", forHTTPHeaderField: "Accept")
        if let body {
            req.setValue("application/json", forHTTPHeaderField: "Content-Type")
            req.httpBody = try encoder.encode(AnyEncodable(body))
        }
        var sentToken: String?
        if authenticated, let token = store.accessToken, !token.isEmpty {
            sentToken = token
            req.setValue("Bearer \(token)", forHTTPHeaderField: "Authorization")
        }

        let urlSession = waitForConnectivity ? connectivitySession : session
        let (data, resp) = try await urlSession.data(for: req)
        guard let http = resp as? HTTPURLResponse else {
            throw SankaAPIError.serverError(0, "Unexpected response")
        }

        if http.statusCode == 401 && authenticated && allowRetry,
           await tryRefresh(base: base, failedAccessToken: sentToken, waitForConnectivity: waitForConnectivity) != nil {
            return try await request(method, path: path, body: body, baseURLOverride: base, authenticated: true, allowRetry: false, waitForConnectivity: waitForConnectivity)
        }

        guard (200...299).contains(http.statusCode) else {
            if http.statusCode == 401 && authenticated {
                throw SankaAPIError.unauthorized
            }
            if let apiErr = try? decoder.decode(APIErrorPayload.self, from: data) {
                if http.statusCode == 402 || apiErr.code == "upgrade_required" {
                    throw SankaAPIError.upgradeRequired(apiErr.error)
                }
                throw SankaAPIError.serverError(http.statusCode, apiErr.error)
            }
            if http.statusCode == 401 {
                throw SankaAPIError.unauthorized
            }
            throw SankaAPIError.serverError(http.statusCode, "Request failed (HTTP \(http.statusCode))")
        }

        return try decoder.decode(T.self, from: data)
    }

    func requestVoid(
        _ method: String,
        path: String,
        body: Encodable? = nil,
        authenticated: Bool = true,
        waitForConnectivity: Bool = false
    ) async throws {
        struct EmptyOk: Decodable {}
        _ = try await request(
            method,
            path: path,
            body: body,
            authenticated: authenticated,
            waitForConnectivity: waitForConnectivity
        ) as EmptyOk
    }

    func uploadRaw<T: Decodable>(
        _ method: String,
        path: String,
        contentType: String,
        data: Data,
        allowRetry: Bool = true
    ) async throws -> T {
        let base = Self.normalizeServerURL(store.serverURL)
        guard !base.isEmpty, let url = URL(string: base + path) else {
            throw SankaAPIError.invalidURL
        }

        var req = URLRequest(url: url)
        req.httpMethod = method
        req.setValue("application/json", forHTTPHeaderField: "Accept")
        req.setValue(contentType, forHTTPHeaderField: "Content-Type")
        req.httpBody = data
        var sentToken: String?
        if let token = store.accessToken, !token.isEmpty {
            sentToken = token
            req.setValue("Bearer \(token)", forHTTPHeaderField: "Authorization")
        }

        let (respData, resp) = try await session.data(for: req)
        guard let http = resp as? HTTPURLResponse else {
            throw SankaAPIError.serverError(0, "Unexpected response")
        }

        if http.statusCode == 401 && allowRetry,
           await tryRefresh(base: base, failedAccessToken: sentToken) != nil {
            return try await uploadRaw(method, path: path, contentType: contentType, data: data, allowRetry: false)
        }

        guard (200...299).contains(http.statusCode) else {
            if http.statusCode == 401 {
                throw SankaAPIError.unauthorized
            }
            if let apiErr = try? decoder.decode(APIErrorPayload.self, from: respData) {
                throw SankaAPIError.serverError(http.statusCode, apiErr.error)
            }
            throw SankaAPIError.serverError(http.statusCode, "Upload failed (HTTP \(http.statusCode))")
        }
        return try decoder.decode(T.self, from: respData)
    }

    func tryRefresh(base: String, failedAccessToken: String? = nil, waitForConnectivity: Bool = false) async -> TokenPairResponse? {
        await refreshCoordinator.refresh { [self] in
            // If another concurrent request already rotated the expired access token while we waited,
            // reuse the newly stored token pair instead of burning another refresh rotation.
            if let currentAccess = store.accessToken, !currentAccess.isEmpty,
               let failedAccessToken, currentAccess != failedAccessToken,
               let currentRefresh = store.refreshToken, !currentRefresh.isEmpty,
               let user = store.loadUser() {
                return TokenPairResponse(accessToken: currentAccess, refreshToken: currentRefresh, expiresAt: "", user: user)
            }
            guard let refresh = store.refreshToken, !refresh.isEmpty else {
                if !store.isKeychainTemporarilyUnavailable && store.accessToken?.isEmpty == false {
                    onSessionExpired?()
                }
                return nil
            }
            guard let url = URL(string: base + "/api/v1/auth/refresh") else { return nil }
            struct RefreshPayload: Encodable {
                let refresh_token: String
                let device_id: String
            }
            var req = URLRequest(url: url)
            req.httpMethod = "POST"
            req.setValue("application/json", forHTTPHeaderField: "Content-Type")
            req.httpBody = try? encoder.encode(RefreshPayload(refresh_token: refresh, device_id: store.deviceID))
            let urlSession = waitForConnectivity ? connectivitySession : session
            guard let (data, resp) = try? await urlSession.data(for: req),
                  let http = resp as? HTTPURLResponse else { return nil }
            if http.statusCode == 401 || http.statusCode == 403 {
                // Re-check in case another overlapping task already replaced the refresh token in the meantime.
                if let latestRefresh = store.refreshToken, !latestRefresh.isEmpty, latestRefresh != refresh,
                   let latestAccess = store.accessToken, !latestAccess.isEmpty,
                   let user = store.loadUser() {
                    return TokenPairResponse(accessToken: latestAccess, refreshToken: latestRefresh, expiresAt: "", user: user)
                }
                onSessionExpired?()
                return nil
            }
            guard (200...299).contains(http.statusCode),
                  let pair = try? decoder.decode(TokenPairResponse.self, from: data) else { return nil }
            store.saveTokens(access: pair.accessToken, refresh: pair.refreshToken)
            store.saveUser(pair.user)
            return pair
        }
    }
}

private struct AnyEncodable: Encodable {
    private let encodeImpl: (Encoder) throws -> Void
    init(_ wrapped: Encodable) {
        self.encodeImpl = wrapped.encode
    }
    func encode(to encoder: Encoder) throws {
        try encodeImpl(encoder)
    }
}
