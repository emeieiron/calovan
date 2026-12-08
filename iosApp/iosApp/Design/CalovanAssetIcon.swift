import CryptoKit
import Foundation
import SharedLogic
import SwiftDraw
import SwiftUI
import UIKit

actor VerifiedAssetImageLoader {
  static let shared = VerifiedAssetImageLoader()
  private static let maxAssetIconBytes = 1024 * 1024

  private let cache = NSCache<NSString, UIImage>()
  private let session: URLSession
  private var inFlight: [String: Task<UIImage?, Never>] = [:]

  private init() {
    let config = URLSessionConfiguration.default
    config.timeoutIntervalForRequest = 10
    config.requestCachePolicy = .returnCacheDataElseLoad
    self.session = URLSession(
      configuration: config, delegate: RedirectBlockingDelegate(), delegateQueue: nil)
  }

  func loadImage(urlString: String, expectedSha256: String?, targetSizePt: CGFloat) async
    -> UIImage?
  {
    guard let url = validatedHttpsURL(urlString) else { return nil }
    let cleanHash = expectedSha256?.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
    let key = "\(url.absoluteString)|\(cleanHash ?? "")|\(Int(targetSizePt))"
    if let cached = cache.object(forKey: key as NSString) {
      return cached
    }
    if let existing = inFlight[key] {
      return await existing.value
    }

    let task = Task<UIImage?, Never> {
      await fetchAndDecode(url: url, expectedSha256: cleanHash, targetSizePt: targetSizePt)
    }
    inFlight[key] = task
    let decoded = await task.value
    inFlight[key] = nil
    if let decoded {
      cache.setObject(decoded, forKey: key as NSString)
    }
    return decoded
  }

  private func fetchAndDecode(
    url: URL,
    expectedSha256: String?,
    targetSizePt: CGFloat
  ) async -> UIImage? {
    do {
      var request = URLRequest(url: url)
      request.httpMethod = "GET"
      let (data, response) = try await session.data(for: request)
      guard let http = response as? HTTPURLResponse, (200...299).contains(http.statusCode) else {
        return nil
      }
      if let finalUrl = http.url, finalUrl.scheme?.lowercased() != "https" {
        return nil
      }
      guard !data.isEmpty, data.count <= Self.maxAssetIconBytes else {
        return nil
      }
      if let expectedSha256, !expectedSha256.isEmpty {
        let digest = SHA256.hash(data: data).map { String(format: "%02x", $0) }.joined()
        guard digest == expectedSha256 else { return nil }
      }
      return decodeImage(data: data, targetSizePt: targetSizePt)
    } catch {
      return nil
    }
  }

  private func decodeImage(data: Data, targetSizePt: CGFloat) -> UIImage? {
    if let svg = SVG(data: data) {
      // Scaled evenly to fit the icon, so a logo that isn't square keeps its proportions.
      let fit = targetSizePt / max(svg.size.width, svg.size.height, 1)
      let size = CGSize(width: svg.size.width * fit, height: svg.size.height * fit)
      return roundingSquareTile(svg.rasterize(size: size, scale: UIScreen.main.scale))
    }
    return UIImage(data: data).map(roundingSquareTile)
  }

  /// Logos are drawn whole. Only an image that fills its corners, a square tile, is rounded to the
  /// circle, so a shaped logo never loses its edges.
  private func roundingSquareTile(_ image: UIImage) -> UIImage {
    guard let cg = image.cgImage, cg.width > 0, cg.height > 0 else { return image }
    let w = cg.width
    let h = cg.height
    var pixels = [UInt8](repeating: 0, count: w * h * 4)
    let drawn = pixels.withUnsafeMutableBytes { buffer -> Bool in
      guard
        let ctx = CGContext(
          data: buffer.baseAddress, width: w, height: h, bitsPerComponent: 8, bytesPerRow: w * 4,
          space: CGColorSpaceCreateDeviceRGB(),
          bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue)
      else { return false }
      ctx.draw(cg, in: CGRect(x: 0, y: 0, width: w, height: h))
      return true
    }
    guard drawn else { return image }
    let corners = [(0, 0), (w - 1, 0), (0, h - 1), (w - 1, h - 1)]
    guard corners.allSatisfy({ pixels[($0.1 * w + $0.0) * 4 + 3] >= 230 }) else { return image }

    let side = min(image.size.width, image.size.height)
    let format = UIGraphicsImageRendererFormat.preferred()
    format.scale = image.scale
    format.opaque = false
    return UIGraphicsImageRenderer(size: CGSize(width: side, height: side), format: format).image {
      _ in
      UIBezierPath(ovalIn: CGRect(x: 0, y: 0, width: side, height: side)).addClip()
      image.draw(
        at: CGPoint(x: (side - image.size.width) / 2, y: (side - image.size.height) / 2))
    }
  }

  private func validatedHttpsURL(_ raw: String) -> URL? {
    guard
      let components = URLComponents(string: raw.trimmingCharacters(in: .whitespacesAndNewlines)),
      components.scheme?.lowercased() == "https",
      let host = components.host, !host.isEmpty,
      components.user == nil,
      components.password == nil,
      let url = components.url
    else {
      return nil
    }
    return url
  }
}

private final class RedirectBlockingDelegate: NSObject, URLSessionTaskDelegate, Sendable {
  func urlSession(
    _ session: URLSession,
    task: URLSessionTask,
    willPerformHTTPRedirection response: HTTPURLResponse,
    newRequest request: URLRequest,
    completionHandler: @escaping (URLRequest?) -> Void
  ) {
    // Mirror VerifyingAssetNetworkClient(followRedirects = false).
    completionHandler(nil)
  }
}

struct CalovanAssetIconView: View {
  let symbol: String
  var iconUrl: String? = nil
  var iconSha256: String? = nil
  var size: CGFloat = 32

  @State private var loadedImage: UIImage?

  var body: some View {
    Group {
      if let image = loadedImage {
        Image(uiImage: image)
          .resizable()
          .scaledToFit()
      } else {
        monogramFallback
      }
    }
    .frame(width: size, height: size)
    .task(id: "\(symbol)|\(iconUrl ?? "")|\(iconSha256 ?? "")") {
      guard let url = iconUrl?.trimmingCharacters(in: .whitespacesAndNewlines), !url.isEmpty else {
        loadedImage = nil
        return
      }
      loadedImage = await VerifiedAssetImageLoader.shared.loadImage(
        urlString: url,
        expectedSha256: iconSha256,
        targetSizePt: size
      )
    }
  }

  private var monogramFallback: some View {
    ZStack {
      Circle()
        .fill(CalovanColors.elevated)
        .overlay(Circle().stroke(CalovanColors.borderSubtle, lineWidth: 1))
      Text(AssetIdentityKt.assetMonogram(symbol: symbol))
        .font(CalovanTypography.interFont(size: max(9, size * 0.36), weight: .semibold))
        .foregroundStyle(CalovanColors.textSecondary)
        .lineLimit(1)
    }
  }
}
