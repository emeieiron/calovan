import SwiftUI
import UIKit

enum CalovanColors {
  static let canvas = Color(hex: 0x000000)
  static let surface = Color(hex: 0x111111)
  static let elevated = Color(hex: 0x1A1A1A)
  static let borderSubtle = Color(hex: 0x242424)
  static let borderDefault = Color(hex: 0x343434)
  static let borderStrong = Color(hex: 0x4A4A4A)
  static let textPrimary = Color(hex: 0xF5F5F5)
  static let textSecondary = Color(hex: 0xA3A3A3)
  static let textTertiary = Color(hex: 0x8B8D89)
  static let textDisabled = Color(hex: 0x4F4F4F)
  static let positive = Color(hex: 0xC4F564)
  static let positiveMuted = Color(hex: 0x202B14)
  static let negative = Color(hex: 0xFF766B)
  static let negativeMuted = Color(hex: 0x431409)
  static let warning = Color(hex: 0xF5B700)
  static let info = Color(hex: 0x0A84FF)
  static let indicatorCyan = Color(hex: 0x64D9E7)
  static let indicatorOrange = Color(hex: 0xFF8A00)
}

enum CalovanSpacing {
  static let xs: CGFloat = 4
  static let sm: CGFloat = 8
  static let md: CGFloat = 12
  static let lg: CGFloat = 16
  static let xl: CGFloat = 20
  static let xxl: CGFloat = 24
  static let section: CGFloat = 32
  static let touch: CGFloat = 48
}

/// Corner radii, the same scale on Android.
enum CalovanRadius {
  static let xxs: CGFloat = 4
  static let xs: CGFloat = 8
  static let sm: CGFloat = 12
  static let md: CGFloat = 16
  static let lg: CGFloat = 20
  static let xl: CGFloat = 24
}

/// Motion rules: UI stays under 300 ms, nothing eases in, and anything a gesture can interrupt
/// is a spring so it keeps its velocity.
enum CalovanMotion {
  /// Strong ease-out for things appearing or leaving: it starts fast, so the change reads as instant.
  static func enter(_ duration: Double = 0.2) -> Animation {
    .timingCurve(0.23, 1, 0.32, 1, duration: duration)
  }

  /// For things already on screen that move or resize. A spring, so a second tap mid-flight
  /// retargets smoothly instead of restarting.
  static let move = Animation.spring(duration: 0.28, bounce: 0)

  /// Release after a press or a drag.
  static let settle = Animation.spring(duration: 0.24, bounce: 0)
}

enum CalovanTypography {
  static let displayLarge = interFont(size: 56, weight: .medium)
  static let displayMedium = interFont(size: 48, weight: .medium)
  static let displaySmall = interFont(size: 40, weight: .medium)
  static let headlineLarge = interFont(size: 32, weight: .medium)
  static let headlineMedium = interFont(size: 28, weight: .medium)
  static let headlineSmall = interFont(size: 24, weight: .medium)
  static let titleLarge = interFont(size: 22, weight: .medium)
  static let titleMedium = interFont(size: 16, weight: .medium)
  static let titleSmall = interFont(size: 14, weight: .medium)
  static let bodyLarge = interFont(size: 16, weight: .regular)
  static let bodyMedium = interFont(size: 14, weight: .regular)
  static let bodySmall = interFont(size: 12, weight: .regular)
  static let labelLarge = interFont(size: 15, weight: .semibold)
  static let labelMedium = interFont(size: 13, weight: .medium)
  static let labelSmall = interFont(size: 11, weight: .medium)

  static func interFont(size: CGFloat, weight: Font.Weight) -> Font {
    let name: String =
      switch weight {
      case .semibold, .bold: "Inter-SemiBold"
      case .medium: "Inter-Medium"
      default: "Inter-Regular"
      }
    if UIFont(name: name, size: size) != nil {
      return .custom(name, size: size)
    }
    return .system(size: size, weight: weight)
  }
}

extension Color {
  init(hex: UInt32, alpha: Double = 1.0) {
    let r = Double((hex >> 16) & 0xFF) / 255.0
    let g = Double((hex >> 8) & 0xFF) / 255.0
    let b = Double(hex & 0xFF) / 255.0
    self.init(.sRGB, red: r, green: g, blue: b, opacity: alpha)
  }
}
