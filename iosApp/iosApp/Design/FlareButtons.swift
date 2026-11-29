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

struct CompactActionButton: View {
  let text: String
  var fillColor: Color = FlareColors.positive
  var contentColor: Color = .black
  var enabled: Bool = true
  var working: Bool = false
  let action: () -> Void

  var body: some View {
    Button(action: action) {
      Text(text)
        .font(FlareTypography.labelMedium)
        .foregroundStyle((enabled || working) ? contentColor : FlareColors.textDisabled)
        .frame(minHeight: 40)
        .padding(.horizontal, 16)
        .background((enabled || working) ? fillColor : FlareColors.surface)
        .clipShape(Capsule())
        .flareShimmer(active: working)
    }
    .buttonStyle(.flarePress)
    .disabled(!enabled || working)
  }
}

struct QuantitySelector: View {
  let value: String
  var enabled: Bool = true
  let action: () -> Void

  var body: some View {
    Button(action: action) {
      HStack(spacing: FlareSpacing.xs) {
        Text(value)
          .font(FlareTypography.labelLarge)
          .monospacedDigit()
          .foregroundStyle(enabled ? FlareColors.textPrimary : FlareColors.textDisabled)
        Image(systemName: "chevron.down")
          .font(.system(size: 11, weight: .semibold))
          .foregroundStyle(enabled ? FlareColors.textSecondary : FlareColors.textDisabled)
      }
      .frame(minHeight: 48)
      .padding(.horizontal, FlareSpacing.md)
      .background(FlareColors.elevated)
      .clipShape(RoundedRectangle(cornerRadius: FlareRadius.sm, style: .continuous))
      .overlay(
        RoundedRectangle(cornerRadius: FlareRadius.sm, style: .continuous)
          .stroke(FlareColors.borderSubtle, lineWidth: 1)
      )
    }
    .buttonStyle(.flarePress)
    .disabled(!enabled)
  }
}

struct BottomTradeDock: View {
  let quantity: String
  var enabled: Bool = true
  let onBuy: () -> Void
  let onSell: () -> Void
  let onQuantity: () -> Void

  var body: some View {
    HStack(spacing: FlareSpacing.sm) {
      QuantitySelector(value: quantity, enabled: enabled, action: onQuantity)
      FlareButton(text: "Sell", action: onSell, style: .sell, enabled: enabled)
      FlareButton(text: "Buy", action: onBuy, style: .buy, enabled: enabled)
    }
    .padding(.horizontal, FlareSpacing.lg)
    .padding(.vertical, FlareSpacing.md)
    .background(FlareColors.canvas)
    .overlay(alignment: .top) {
      Rectangle()
        .fill(FlareColors.borderSubtle)
        .frame(height: 1)
    }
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
