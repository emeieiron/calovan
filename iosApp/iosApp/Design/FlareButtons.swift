import SwiftUI

enum FlareButtonStyleKind {
  case primary
  case buy
  case sell
  case secondary
  case destructive
  case outline
}

struct FlareButton: View {
  let text: String
  let action: () -> Void
  var style: FlareButtonStyleKind = .primary
  var enabled: Bool = true
  var working: Bool = false

  private var interactive: Bool { enabled && !working }

  var body: some View {
    Button(action: action) {
      Text(text)
        .font(FlareTypography.labelLarge)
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
        .flareShimmer(active: working)
    }
    .buttonStyle(.flarePress)
    .disabled(!interactive)
  }

  private var isSolidStyle: Bool {
    style == .primary || style == .destructive
  }

  private var backgroundColor: Color {
    switch style {
    case .primary:
      (interactive || working) ? FlareColors.positive : FlareColors.surface
    case .destructive:
      (interactive || working) ? FlareColors.negative : FlareColors.surface
    case .buy, .sell, .secondary, .outline:
      Color.clear
    }
  }

  private var foregroundColor: Color {
    switch style {
    case .primary, .destructive:
      (interactive || working) ? Color.black : FlareColors.textDisabled
    case .buy:
      (interactive || working) ? FlareColors.positive : FlareColors.textDisabled
    case .sell:
      (interactive || working) ? FlareColors.negative : FlareColors.textDisabled
    case .secondary, .outline:
      (interactive || working) ? FlareColors.textPrimary : FlareColors.textDisabled
    }
  }

  private var borderColor: Color {
    enabled ? FlareColors.borderDefault : FlareColors.borderSubtle
  }
}

/// Presses shrink slightly and dim so a tap confirms itself immediately, then spring back.
/// Rows shrink less, since a full-width row moves a long way at the same scale.
struct FlarePressStyle: ButtonStyle {
  var pressedScale: CGFloat = 0.97

  func makeBody(configuration: Configuration) -> some View {
    FlarePressBody(configuration: configuration, pressedScale: pressedScale)
  }
}

private struct FlarePressBody: View {
  let configuration: ButtonStyleConfiguration
  let pressedScale: CGFloat
  @Environment(\.accessibilityReduceMotion) private var reduceMotion

  var body: some View {
    configuration.label
      .scaleEffect(configuration.isPressed && !reduceMotion ? pressedScale : 1)
      .opacity(configuration.isPressed ? 0.82 : 1)
      .animation(
        configuration.isPressed ? .easeOut(duration: 0.1) : FlareMotion.settle,
        value: configuration.isPressed
      )
  }
}

extension ButtonStyle where Self == FlarePressStyle {
  static var flarePress: FlarePressStyle { FlarePressStyle() }
  static var flareRowPress: FlarePressStyle { FlarePressStyle(pressedScale: 0.985) }
}
