import ImageIO
import SwiftUI
import UIKit

/// Event artwork comes at any size, from 225 px logos to 7,000 px photos. Each image is fetched
/// once, kept on disk across launches, and decoded only to the pixels the screen shows.
actor PredictionImageLoader {
  static let shared = PredictionImageLoader()
  private static let maxBytes = 12 * 1024 * 1024

  /// NSCache is thread-safe, so a view can read it synchronously while building its first frame.
  nonisolated(unsafe) private let memory = NSCache<NSString, UIImage>()
  private let session: URLSession
  private var inFlight: [String: Task<UIImage?, Never>] = [:]

  private init() {
    let config = URLSessionConfiguration.default
    config.timeoutIntervalForRequest = 15
    config.requestCachePolicy = .returnCacheDataElseLoad
    config.urlCache = URLCache(
      memoryCapacity: 0, diskCapacity: 200 * 1024 * 1024, diskPath: "prediction-images")
    session = URLSession(configuration: config)
    memory.totalCostLimit = 48 * 1024 * 1024
  }

  func image(for urlString: String, maxPixel: Int) async -> UIImage? {
    guard let url = Self.httpsURL(urlString) else { return nil }
    let key = "\(url.absoluteString)|\(maxPixel)" as NSString
    if let hit = memory.object(forKey: key) { return hit }
    if let running = inFlight[key as String] { return await running.value }

    let session = session
    let task = Task.detached(priority: .userInitiated) {
      await Self.fetch(url: url, maxPixel: maxPixel, session: session)
    }
    inFlight[key as String] = task
    let image = await task.value
    inFlight[key as String] = nil
    if let image, let cg = image.cgImage {
      memory.setObject(image, forKey: key, cost: cg.bytesPerRow * cg.height)
    }
    return image
  }

  /// An image already decoded at this size, without waiting.
  nonisolated func cachedImage(for urlString: String, maxPixel: Int) -> UIImage? {
    guard let url = Self.httpsURL(urlString) else { return nil }
    return memory.object(forKey: "\(url.absoluteString)|\(maxPixel)" as NSString)
  }

  /// Warms the next few events so they're decoded before they scroll in.
  func prefetch(_ urlStrings: [String], maxPixel: Int) {
    for url in urlStrings {
      Task { _ = await image(for: url, maxPixel: maxPixel) }
    }
  }

  private static func fetch(url: URL, maxPixel: Int, session: URLSession) async -> UIImage? {
    guard let (data, response) = try? await session.data(from: url),
      let http = response as? HTTPURLResponse, (200...299).contains(http.statusCode),
      http.url?.scheme?.lowercased() == "https",
      !data.isEmpty, data.count <= maxBytes,
      let source = CGImageSourceCreateWithData(data as CFData, nil)
    else { return nil }
    let options: [CFString: Any] = [
      kCGImageSourceCreateThumbnailFromImageAlways: true,
      kCGImageSourceCreateThumbnailWithTransform: true,
      kCGImageSourceShouldCacheImmediately: true,
      kCGImageSourceThumbnailMaxPixelSize: maxPixel,
    ]
    guard let cg = CGImageSourceCreateThumbnailAtIndex(source, 0, options as CFDictionary) else {
      return nil
    }
    return UIImage(cgImage: cg)
  }

  private static func httpsURL(_ raw: String) -> URL? {
    guard
      let components = URLComponents(string: raw.trimmingCharacters(in: .whitespacesAndNewlines)),
      components.scheme?.lowercased() == "https",
      components.host?.isEmpty == false,
      components.user == nil, components.password == nil
    else { return nil }
    return components.url
  }
}

/// A remote picture, decoded for the size it's drawn at. Shows [placeholder] until it arrives.
struct PredictionImage<Placeholder: View>: View {
  let url: String?
  let maxPixel: Int
  var contentMode: ContentMode = .fill
  /// Rounds the picture itself, so a fitted image is framed at its own shape.
  var cornerRadius: CGFloat = 0
  @ViewBuilder let placeholder: () -> Placeholder

  @State private var image: UIImage?

  var body: some View {
    ZStack {
      if let image {
        Image(uiImage: image)
          .resizable()
          .aspectRatio(contentMode: contentMode)
          .clipShape(RoundedRectangle(cornerRadius: cornerRadius, style: .continuous))
          .transition(.opacity)
      } else {
        placeholder()
      }
    }
    .task(id: "\(url ?? "")|\(maxPixel)") {
      guard let url, !url.isEmpty else {
        image = nil
        return
      }
      let loaded = await PredictionImageLoader.shared.image(for: url, maxPixel: maxPixel)
      guard !Task.isCancelled else { return }
      withAnimation(CalovanMotion.enter(0.2)) { image = loaded }
    }
  }
}
