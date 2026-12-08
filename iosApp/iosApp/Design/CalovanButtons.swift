import SwiftUI

enum CalovanButtonStyleKind {
  case primary
  case buy
  case sell
  case secondary
  case destructive
  case outline
}

struct CalovanButton: View {
  let text: String
  let action: () -> Void
  var style: CalovanButtonStyleKind = .primary
  var enabled: Bool = true
  var working: Bool = false

  private var interactive: Bool { enabled && !working }

  var body: some View {
    Button(action: action) {
      Text(text)
        .font(CalovanTypography.labelLarge)
        .foregroundStyle(foregroundColor)
        .frame(maxWidth: .infinity)
        .frame(minHeight: 52)
        .padding(.horizontal, 20)
        .background(backgroundColor)
        .clipShape(Capsule())
        .overlay {
          if !isSolidStyle {
            Capsule().stroke(borderColor, lineWidth: 1)
          }
        }
        .calovanShimmer(active: working)
    }
    .buttonStyle(.calovanPress)
    .disabled(!interactive)
  }

  private var isSolidStyle: Bool {
    style == .primary || style == .destructive
  }

  private var backgroundColor: Color {
    switch style {
    case .primary:
      (interactive || working) ? CalovanColors.positive : CalovanColors.surface
    case .destructive:
      (interactive || working) ? CalovanColors.negative : CalovanColors.surface
    case .buy, .sell, .secondary, .outline:
      Color.clear
    }
  }

  private var foregroundColor: Color {
    switch style {
    case .primary, .destructive:
      (interactive || working) ? Color.black : CalovanColors.textDisabled
    case .buy:
      (interactive || working) ? CalovanColors.positive : CalovanColors.textDisabled
    case .sell:
      (interactive || working) ? CalovanColors.negative : CalovanColors.textDisabled
    case .secondary, .outline:
      (interactive || working) ? CalovanColors.textPrimary : CalovanColors.textDisabled
    }
  }

  private var borderColor: Color {
    enabled ? CalovanColors.borderDefault : CalovanColors.borderSubtle
  }
}

/// Presses shrink slightly and dim so a tap confirms itself immediately, then spring back.
/// Rows shrink less, since a full-width row moves a long way at the same scale.
struct CalovanPressStyle: ButtonStyle {
  var pressedScale: CGFloat = 0.97

  func makeBody(configuration: Configuration) -> some View {
    CalovanPressBody(configuration: configuration, pressedScale: pressedScale)
  }
}

private struct CalovanPressBody: View {
  let configuration: ButtonStyleConfiguration
  let pressedScale: CGFloat
  @Environment(\.accessibilityReduceMotion) private var reduceMotion

  var body: some View {
    configuration.label
      .scaleEffect(configuration.isPressed && !reduceMotion ? pressedScale : 1)
      .opacity(configuration.isPressed ? 0.82 : 1)
      .animation(
        configuration.isPressed ? .easeOut(duration: 0.1) : CalovanMotion.settle,
        value: configuration.isPressed
      )
  }
}

extension ButtonStyle where Self == CalovanPressStyle {
  static var calovanPress: CalovanPressStyle { CalovanPressStyle() }
  static var calovanRowPress: CalovanPressStyle { CalovanPressStyle(pressedScale: 0.985) }
}
