import SharedLogic
import SwiftUI

enum FlareNoticeTone {
  case progress
  case info
  case alert
}

struct ActionNoticeView: View {
  let message: String
  var tone: FlareNoticeTone = .info

  var body: some View {
    HStack(spacing: 10) {
      if tone == .progress {
        ProgressView()
          .controlSize(.small)
          .tint(FlareColors.textSecondary)
      }
      Text(message)
        .font(FlareTypography.bodySmall)
        .foregroundStyle(tone == .alert ? FlareColors.negative : FlareColors.textSecondary)
        .fixedSize(horizontal: false, vertical: true)
      Spacer(minLength: 0)
    }
    .padding(.horizontal, 14)
    .padding(.vertical, 12)
    .background(FlareColors.elevated)
    .clipShape(RoundedRectangle(cornerRadius: FlareRadius.md, style: .continuous))
  }
}

struct BackBar: View {
  let title: String
  let onBack: () -> Void

  var body: some View {
    HStack(spacing: FlareSpacing.sm) {
      Button(action: onBack) {
        Image(systemName: "chevron.left")
          .font(.system(size: 18, weight: .medium))
          .foregroundStyle(FlareColors.textPrimary)
          .frame(width: 40, height: 40)
      }
      .buttonStyle(.flarePress)
      .accessibilityLabel("Back")

      Text(title)
        .font(FlareTypography.titleLarge)
        .foregroundStyle(FlareColors.textPrimary)
        .lineLimit(1)

      Spacer()
    }
    .padding(.horizontal, FlareSpacing.md)
    .padding(.vertical, FlareSpacing.sm)
  }
}

struct FlareTopBar: View {
  let title: String
  var subtitle: String? = nil

  var body: some View {
    VStack(alignment: .leading, spacing: 2) {
      Text(title)
        .font(FlareTypography.headlineMedium)
        .foregroundStyle(FlareColors.textPrimary)
      if let subtitle {
        Text(subtitle)
          .font(FlareTypography.bodySmall)
          .foregroundStyle(FlareColors.textSecondary)
      }
    }
    .frame(maxWidth: .infinity, alignment: .leading)
    .padding(.horizontal, FlareSpacing.xxl)
    .padding(.top, FlareSpacing.lg)
    .padding(.bottom, FlareSpacing.md)
  }
}

struct DetailRow: View {
  let label: String
  let value: String
  var valueColor: Color = FlareColors.textPrimary
  var loading: Bool = false

  var body: some View {
    HStack(spacing: FlareSpacing.lg) {
      Text(label)
        .font(FlareTypography.bodyMedium)
        .foregroundStyle(FlareColors.textSecondary)
      Spacer(minLength: 8)
      if loading {
        FlareSkeletonBox(width: 84, height: 16)
      } else {
        Text(value)
          .font(FlareTypography.bodyMedium)
          .monospacedDigit()
          .foregroundStyle(valueColor)
          .multilineTextAlignment(.trailing)
      }
    }
    .padding(.vertical, FlareSpacing.lg)
  }
}

struct ActionRow: View {
  let title: String
  var subtitle: String? = nil
  var trailingText: String? = nil
  var showChevron: Bool = true
  var enabled: Bool = true
  let action: () -> Void

  var body: some View {
    Button(action: action) {
      HStack(spacing: FlareSpacing.md) {
        VStack(alignment: .leading, spacing: 2) {
          Text(title)
            .font(FlareTypography.titleSmall)
            .foregroundStyle(enabled ? FlareColors.textPrimary : FlareColors.textDisabled)
          if let subtitle {
            Text(subtitle)
              .font(FlareTypography.bodySmall)
              .foregroundStyle(FlareColors.textSecondary)
          }
        }
        Spacer(minLength: 8)
        if let trailingText {
          Text(trailingText)
            .font(FlareTypography.labelMedium)
            .foregroundStyle(FlareColors.textSecondary)
        }
        if showChevron {
          Image(systemName: "chevron.right")
            .font(.system(size: 13, weight: .semibold))
            .foregroundStyle(FlareColors.textTertiary)
        }
      }
      .padding(.vertical, FlareSpacing.lg)
      .contentShape(Rectangle())
    }
    .buttonStyle(.flareRowPress)
    .disabled(!enabled)
  }
}

struct SwitchRow: View {
  let title: String
  var subtitle: String? = nil
  @Binding var isOn: Bool
  var enabled: Bool = true

  var body: some View {
    Toggle(isOn: $isOn) {
      VStack(alignment: .leading, spacing: 2) {
        Text(title)
          .font(FlareTypography.titleSmall)
          .foregroundStyle(enabled ? FlareColors.textPrimary : FlareColors.textDisabled)
        if let subtitle {
          Text(subtitle)
            .font(FlareTypography.bodySmall)
            .foregroundStyle(FlareColors.textSecondary)
        }
      }
    }
    .tint(FlareColors.positive)
    .disabled(!enabled)
    .padding(.vertical, FlareSpacing.md)
  }
}

struct EmptyStateView: View {
  let title: String
  let message: String
  var actionLabel: String? = nil
  var onAction: (() -> Void)? = nil

  var body: some View {
    VStack(spacing: FlareSpacing.md) {
      Spacer()
      Text(title)
        .font(FlareTypography.titleLarge)
        .foregroundStyle(FlareColors.textPrimary)
        .multilineTextAlignment(.center)
      Text(message)
        .font(FlareTypography.bodyMedium)
        .foregroundStyle(FlareColors.textSecondary)
        .multilineTextAlignment(.center)
      if let actionLabel, let onAction {
        FlareButton(text: actionLabel, action: onAction)
          .frame(maxWidth: 240)
          .padding(.top, FlareSpacing.sm)
      }
      Spacer()
    }
    .frame(maxWidth: .infinity)
    .padding(.horizontal, FlareSpacing.xxl)
  }
}

struct AssetHeaderView: View {
  let identity: AssetIdentity
  var badgeText: String? = nil
  var iconSize: CGFloat = 36

  var body: some View {
    HStack(spacing: FlareSpacing.md) {
      FlareAssetIconView(
        symbol: identity.symbol,
        iconUrl: identity.iconUrl,
        iconSha256: identity.iconSha256,
        size: iconSize
      )
      VStack(alignment: .leading, spacing: 2) {
        HStack(spacing: 6) {
          Text(identity.symbol)
            .font(FlareTypography.titleLarge)
            .foregroundStyle(FlareColors.textPrimary)
          if let badgeText {
            InstrumentBadge(text: badgeText)
          }
        }
        if !identity.name.isEmpty {
          Text(identity.name)
            .font(FlareTypography.bodySmall)
            .foregroundStyle(FlareColors.textSecondary)
            .lineLimit(1)
        }
      }
    }
  }
}

struct MarketListRowView: View {
  let asset: AssetIdentity
  let price: String
  let delta: String
  let positive: Bool
  let favorite: Bool
  var badgeText: String? = nil
  /// Off when the list is filtered to one kind, where "· Equity" on every row says nothing.
  var showsKind = true
  let onClick: () -> Void
  let onFavorite: () -> Void
  var onLongPress: (() -> Void)? = nil

  /// A held row still ends in a tap when the finger lifts; this swallows that one.
  @State private var longPressed = false

  var body: some View {
    HStack(spacing: 12) {
      Button {
        if longPressed {
          longPressed = false
        } else {
          onClick()
        }
      } label: {
        HStack(spacing: 12) {
          FlareAssetIconView(
            symbol: asset.symbol,
            iconUrl: asset.iconUrl,
            iconSha256: asset.iconSha256,
            size: 40
          )
          VStack(alignment: .leading, spacing: 2) {
            HStack(spacing: 6) {
              Text(asset.symbol)
                .font(FlareTypography.labelLarge)
                .foregroundStyle(FlareColors.textPrimary)
              if let badgeText {
                InstrumentBadge(text: badgeText)
              }
            }
            Text(showsKind ? asset.detailLabel() : asset.name)
              .font(FlareTypography.labelSmall)
              .foregroundStyle(FlareColors.textSecondary)
              .lineLimit(1)
          }
          Spacer(minLength: 8)
          VStack(alignment: .trailing, spacing: 2) {
            Text(price)
              .font(FlareTypography.labelLarge)
              .monospacedDigit()
              .foregroundStyle(FlareColors.textPrimary)
            DeltaLabel(text: delta, positive: positive)
          }
        }
        .contentShape(Rectangle())
      }
      .buttonStyle(.flareRowPress)
      .simultaneousGesture(
        LongPressGesture(minimumDuration: 0.35).onEnded { _ in
          guard let onLongPress else { return }
          longPressed = true
          FlareHaptics.impact(.medium)
          onLongPress()
          DispatchQueue.main.asyncAfter(deadline: .now() + 0.8) { longPressed = false }
        },
        including: onLongPress == nil ? .subviews : .all
      )
      .accessibilityActions {
        if let onLongPress {
          Button("Quick trade", action: onLongPress)
        }
      }

      Button(action: onFavorite) {
        Image(systemName: favorite ? "star.fill" : "star")
          .font(.system(size: 18))
          .foregroundStyle(favorite ? FlareColors.positive : FlareColors.textTertiary)
          .frame(width: 36, height: 44)
          // The whole target, not just the glyph's painted pixels, so a near miss can't open the market.
          .contentShape(Rectangle())
          .contentTransition(.symbolEffect(.replace))
      }
      .buttonStyle(.flarePress)
      .accessibilityLabel(
        favorite ? "Remove \(asset.symbol) from watchlist" : "Add \(asset.symbol) to watchlist"
      )
    }
    .padding(.vertical, 10)
  }
}

struct UnavailableNoticeView: View {
  let reason: String
  let need: SetupNeed?
  let onFinishSetup: (SetupNeed) -> Void

  var body: some View {
    VStack(alignment: .leading, spacing: 12) {
      ActionNoticeView(message: reason, tone: .info)
      if let need, reason == need.reason {
        FlareButton(
          text: need.actionLabel,
          action: { onFinishSetup(need) },
          style: .outline
        )
      }
    }
  }
}

struct FlareSkeletonBox: View {
  var width: CGFloat? = nil
  var height: CGFloat = 16
  var cornerRadius: CGFloat = FlareRadius.xs

  var body: some View {
    RoundedRectangle(cornerRadius: cornerRadius, style: .continuous)
      .fill(FlareColors.elevated)
      .frame(width: width, height: height)
      .flareShimmer(active: true)
  }
}

private struct FlareShimmerModifier: ViewModifier {
  let active: Bool
  @Environment(\.accessibilityReduceMotion) private var reduceMotion
  @State private var phase: CGFloat = -0.6

  func body(content: Content) -> some View {
    if active && !reduceMotion {
      content
        .overlay {
          GeometryReader { geo in
            LinearGradient(
              stops: [
                .init(color: .clear, location: 0.0),
                .init(color: Color.white.opacity(0.14), location: 0.5),
                .init(color: .clear, location: 1.0),
              ],
              startPoint: .leading,
              endPoint: .trailing
            )
            .frame(width: geo.size.width * 1.4)
            .offset(x: geo.size.width * phase)
          }
          .clipped()
          .allowsHitTesting(false)
        }
        .onAppear {
          withAnimation(.linear(duration: 0.9).repeatForever(autoreverses: false)) {
            phase = 1.1
          }
        }
    } else {
      content
    }
  }
}

extension View {
  func flareShimmer(active: Bool) -> some View {
    modifier(FlareShimmerModifier(active: active))
  }
}
