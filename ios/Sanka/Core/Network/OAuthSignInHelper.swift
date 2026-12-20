import AuthenticationServices
import CryptoKit
import Foundation
import Security
import UIKit

enum OAuthHelperError: LocalizedError {
    case notConfigured(String)
    case cancelled
    case invalidCallback
    case tokenExchangeFailed(String)

    var errorDescription: String? {
        switch self {
        case .notConfigured(let msg): return msg
        case .cancelled: return "Sign-in was cancelled."
        case .invalidCallback: return "Sign-in did not return a valid authorization code."
        case .tokenExchangeFailed(let msg): return msg
        }
    }
}

enum OAuthCrypto {
    static func randomURLSafeString(byteCount: Int = 32) -> String {
        var bytes = [UInt8](repeating: 0, count: byteCount)
        _ = SecRandomCopyBytes(kSecRandomDefault, byteCount, &bytes)
        return Data(bytes).base64EncodedString()
            .replacingOccurrences(of: "+", with: "-")
            .replacingOccurrences(of: "/", with: "_")
            .replacingOccurrences(of: "=", with: "")
    }

    static func sha256Hex(_ input: String) -> String {
        let digest = SHA256.hash(data: Data(input.utf8))
        return digest.map { String(format: "%02x", $0) }.joined()
    }

    static func sha256Base64URL(_ input: String) -> String {
        let digest = SHA256.hash(data: Data(input.utf8))
        return Data(digest).base64EncodedString()
            .replacingOccurrences(of: "+", with: "-")
            .replacingOccurrences(of: "/", with: "_")
            .replacingOccurrences(of: "=", with: "")
    }
}

/// Runs Google's OAuth 2.0 Authorization Code + PKCE flow via ASWebAuthenticationSession
/// (RFC 8252 / RFC 7636) with zero third-party SDK dependencies.
@MainActor
final class GoogleOAuthSession: NSObject, ASWebAuthenticationPresentationContextProviding {
    private var session: ASWebAuthenticationSession?

    static var configuredIOSClientID: String {
        let raw = Bundle.main.object(forInfoDictionaryKey: "GoogleIOSClientID") as? String ?? ""
        return raw.trimmingCharacters(in: .whitespacesAndNewlines)
    }

    static func reversedClientID(from clientID: String) -> String? {
        let parts = clientID.split(separator: ".").map(String.init)
        guard parts.count >= 2 else { return nil }
        return parts.reversed().joined(separator: ".")
    }

    func signIn(clientID: String) async throws -> String {
        let trimmedID = clientID.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmedID.isEmpty, let scheme = Self.reversedClientID(from: trimmedID) else {
            throw OAuthHelperError.notConfigured("Google Sign-In is not configured in this iOS build.")
        }

        let redirectURI = "\(scheme):/oauth2redirect/google"
        let codeVerifier = OAuthCrypto.randomURLSafeString(byteCount: 48)
        let codeChallenge = OAuthCrypto.sha256Base64URL(codeVerifier)
        let state = OAuthCrypto.randomURLSafeString(byteCount: 24)

        var comps = URLComponents(string: "https://accounts.google.com/o/oauth2/v2/auth")!
        comps.queryItems = [
            URLQueryItem(name: "client_id", value: trimmedID),
            URLQueryItem(name: "redirect_uri", value: redirectURI),
            URLQueryItem(name: "response_type", value: "code"),
            URLQueryItem(name: "scope", value: "openid email profile"),
            URLQueryItem(name: "code_challenge", value: codeChallenge),
            URLQueryItem(name: "code_challenge_method", value: "S256"),
            URLQueryItem(name: "state", value: state)
        ]
        guard let authURL = comps.url else {
            throw OAuthHelperError.invalidCallback
        }

        let callbackURL: URL = try await withCheckedThrowingContinuation { continuation in
            let webSession = ASWebAuthenticationSession(
                url: authURL,
                callbackURLScheme: scheme
            ) { [weak self] url, error in
                self?.session = nil
                if let err = error as? ASWebAuthenticationSessionError, err.code == .canceledLogin {
                    continuation.resume(throwing: OAuthHelperError.cancelled)
                    return
                }
                if let error {
                    continuation.resume(throwing: error)
                    return
                }
                guard let url else {
                    continuation.resume(throwing: OAuthHelperError.invalidCallback)
                    return
                }
                continuation.resume(returning: url)
            }
            webSession.presentationContextProvider = self
            webSession.prefersEphemeralWebBrowserSession = false
            self.session = webSession
            webSession.start()
        }

        guard let callbackComps = URLComponents(url: callbackURL, resolvingAgainstBaseURL: false) else {
            throw OAuthHelperError.invalidCallback
        }
        let items = callbackComps.queryItems ?? []
        let returnedState = items.first(where: { $0.name == "state" })?.value
        guard returnedState == state,
              let code = items.first(where: { $0.name == "code" })?.value,
              !code.isEmpty else {
            throw OAuthHelperError.invalidCallback
        }

        var tokenReq = URLRequest(url: URL(string: "https://oauth2.googleapis.com/token")!)
        tokenReq.httpMethod = "POST"
        tokenReq.setValue("application/x-www-form-urlencoded", forHTTPHeaderField: "Content-Type")
        var bodyComps = URLComponents()
        bodyComps.queryItems = [
            URLQueryItem(name: "client_id", value: trimmedID),
            URLQueryItem(name: "code", value: code),
            URLQueryItem(name: "code_verifier", value: codeVerifier),
            URLQueryItem(name: "redirect_uri", value: redirectURI),
            URLQueryItem(name: "grant_type", value: "authorization_code")
        ]
        tokenReq.httpBody = bodyComps.percentEncodedQuery?.data(using: .utf8)

        let (data, response) = try await URLSession.shared.data(for: tokenReq)
        guard let http = response as? HTTPURLResponse, (200..<300).contains(http.statusCode) else {
            throw OAuthHelperError.tokenExchangeFailed("Google token exchange failed.")
        }
        struct TokenResp: Decodable { let id_token: String? }
        guard let decoded = try? JSONDecoder().decode(TokenResp.self, from: data),
              let idToken = decoded.id_token, !idToken.isEmpty else {
            throw OAuthHelperError.tokenExchangeFailed("Google did not return an identity token.")
        }
        return idToken
    }

    func presentationAnchor(for session: ASWebAuthenticationSession) -> ASPresentationAnchor {
        UIApplication.shared.connectedScenes
            .compactMap { $0 as? UIWindowScene }
            .flatMap { $0.windows }
            .first(where: { $0.isKeyWindow }) ?? ASPresentationAnchor()
    }
}
