import Foundation
import UIKit

final class AvatarImageCache {
    static let shared = AvatarImageCache()
    private let cache = NSCache<NSString, UIImage>()

    private init() {
        cache.countLimit = 80
    }

    static func resolveFullURL(serverURL: String, avatarURL: String?) -> URL? {
        guard let raw = avatarURL?.trimmingCharacters(in: .whitespacesAndNewlines), !raw.isEmpty else {
            return nil
        }
        if raw.hasPrefix("http://") || raw.hasPrefix("https://") {
            return URL(string: raw)
        }
        let base = serverURL.trimmingCharacters(in: .whitespacesAndNewlines).trimmingCharacters(in: CharacterSet(charactersIn: "/"))
        guard !base.isEmpty else { return nil }
        let full = raw.hasPrefix("/") ? "\(base)\(raw)" : "\(base)/\(raw)"
        return URL(string: full)
    }

    func cachedImage(for url: URL?) -> UIImage? {
        guard let url else { return nil }
        return cache.object(forKey: url.absoluteString as NSString)
    }

    func loadImage(from url: URL?) async -> UIImage? {
        guard let url else { return nil }
        let key = url.absoluteString as NSString
        if let hit = cache.object(forKey: key) {
            return hit
        }
        do {
            let (data, resp) = try await URLSession.shared.data(from: url)
            guard let http = resp as? HTTPURLResponse, (200...299).contains(http.statusCode),
                  let image = UIImage(data: data) else {
                return nil
            }
            cache.setObject(image, forKey: key)
            return image
        } catch {
            return nil
        }
    }

    /// Center-crops any picked UIImage to a square, scales to `targetSize`, and encodes as crisp JPEG bytes.
    static func encodeSquareAvatarJPEG(from rawData: Data, targetSize: CGFloat = 384) -> Data? {
        guard let image = UIImage(data: rawData) else { return nil }
        let side = min(image.size.width, image.size.height)
        guard side > 0 else { return nil }

        let rendererFormat = UIGraphicsImageRendererFormat()
        rendererFormat.scale = 1.0
        rendererFormat.opaque = true
        let renderer = UIGraphicsImageRenderer(size: CGSize(width: targetSize, height: targetSize), format: rendererFormat)
        let cropped = renderer.image { _ in
            let scale = targetSize / side
            let drawW = image.size.width * scale
            let drawH = image.size.height * scale
            let drawX = (targetSize - drawW) / 2.0
            let drawY = (targetSize - drawH) / 2.0
            image.draw(in: CGRect(x: drawX, y: drawY, width: drawW, height: drawH))
        }
        return cropped.jpegData(compressionQuality: 0.86)
    }
}
