import CoreImage.CIFilterBuiltins
import SwiftUI
import UIKit

struct CalovanQrCodeView: View {
  let content: String
  var size: CGFloat = 200

  private static let context = CIContext()

  var body: some View {
    Group {
      if let image = qrImage {
        Image(uiImage: image)
          .interpolation(.none)
          .resizable()
          .scaledToFit()
      } else {
        Rectangle()
          .fill(Color.white)
      }
    }
    .frame(width: size, height: size)
    .padding(CalovanSpacing.md)
    .background(Color.white)
    .clipShape(RoundedRectangle(cornerRadius: CalovanRadius.lg, style: .continuous))
  }

  private var qrImage: UIImage? {
    guard let data = content.data(using: .utf8) else { return nil }
    let filter = CIFilter.qrCodeGenerator()
    filter.message = data
    filter.correctionLevel = "M"
    guard let outputImage = filter.outputImage else { return nil }
    let scale = max(1, Int((size * 3 / outputImage.extent.width).rounded()))
    let scaled = outputImage.transformed(
      by: CGAffineTransform(scaleX: CGFloat(scale), y: CGFloat(scale))
    )
    guard let cgImage = Self.context.createCGImage(scaled, from: scaled.extent) else {
      return nil
    }
    return UIImage(cgImage: cgImage)
  }
}
