import CoreGraphics
import SwiftUI

/// Pre-baked 128×128 tileable monochrome Triangular-PDF (TPDF) high-frequency dither texture
/// cached once in memory (~16 KB).
///
/// Uses uncorrelated 2D integer hashing (zero diagonal screen-door pattern) encoded in linear gray
/// (`CGColorSpace.linearGray`) so byte `128` decodes to exact `0.500` in `.extendedLinear` space.
/// Composited directly onto the target `GraphicsContext` with `.overlay` blend mode:
/// - Pure `#000000` OLED black stays exact `(0, 0, 0)` (`2 * 0 * S == 0`)
/// - Dark-to-mid glows receive sub-LSB zero-mean dither, eliminating 8-bit false contouring
/// - Bright specular highlights stay unclipped and noise-free
enum CalovanDitherTexture {
  static let tileDimension: Int = 128

  static let cgImage: CGImage? = makeTile()

  private static func makeTile() -> CGImage? {
    let size = tileDimension
    var pixels = [UInt8](repeating: 128, count: size * size)

    @inline(__always)
    func hashUnit(_ x: UInt32, _ y: UInt32, _ seed: UInt32) -> Double {
      var h = x &* 374761393 &+ y &* 668265263 &+ seed &* 1442695041
      h = (h ^ (h >> 13)) &* 1274126177
      h = h ^ (h >> 16)
      return Double(h) / Double(UInt32.max)
    }

    for y in 0..<size {
      for x in 0..<size {
        let ux = UInt32(x)
        let uy = UInt32(y)
        // Triangular-PDF in [-1, +1] centered at exact 128 (linear 0.500).
        let tpdf = hashUnit(ux, uy, 1) - hashUnit(ux, uy, 2)
        let encoded = max(0, min(255, Int((128.0 + tpdf * 127.0).rounded())))
        pixels[y * size + x] = UInt8(encoded)
      }
    }

    let colorSpace =
      CGColorSpace(name: CGColorSpace.linearGray) ?? CGColorSpaceCreateDeviceGray()
    let data = Data(pixels)
    guard let provider = CGDataProvider(data: data as CFData) else { return nil }
    return CGImage(
      width: size,
      height: size,
      bitsPerComponent: 8,
      bitsPerPixel: 8,
      bytesPerRow: size,
      space: colorSpace,
      bitmapInfo: CGBitmapInfo(rawValue: CGImageAlphaInfo.none.rawValue),
      provider: provider,
      decode: nil,
      shouldInterpolate: false,
      intent: .defaultIntent
    )
  }

  /// Tiles the 1×1 physical-pixel TPDF noise directly onto `ctx` with `.overlay` blend mode.
  static func applyOverlayDither(
    in ctx: inout GraphicsContext,
    size: CGSize,
    displayScale: CGFloat,
    opacity: Double = 0.045
  ) {
    guard let cgImage else { return }
    let scale = max(1.0, displayScale)
    let resolved = Image(decorative: cgImage, scale: scale)

    // Apply blendMode & opacity directly on a copy of `ctx` (NOT inside drawLayer) so `.overlay`
    // blends against the opaque black+glow canvas underneath — preserving exact #000000 black!
    var ditherCtx = ctx
    ditherCtx.blendMode = .overlay
    ditherCtx.opacity = opacity
    ditherCtx.fill(
      Path(CGRect(origin: .zero, size: size)),
      with: .tiledImage(resolved, origin: .zero)
    )
  }
}
