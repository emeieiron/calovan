import SharedLogic
import SwiftUI

enum CalovanNoticeTone {
  case progress
  case info
  case alert
}

struct ActionNoticeView: View {
  let message: String
  var tone: CalovanNoticeTone = .info

  var body: some View {
    HStack(spacing: 10) {
      if tone == .progress {
        ProgressView()
          .controlSize(.small)
          .tint(CalovanColors.textSecondary)
      }
      Text(message)
        .font(CalovanTypography.bodySmall)
        .foregroundStyle(tone == .alert ? CalovanColors.negative : CalovanColors.textSecondary)
        .fixedSize(horizontal: false, vertical: true)
      Spacer(minLength: 0)
    }
    .padding(.horizontal, 14)
    .padding(.vertical, 12)
    .background(CalovanColors.elevated)
    .clipShape(RoundedRectangle(cornerRadius: CalovanRadius.md, style: .continuous))
  }
}

struct BackBar<Action: View>: View {
  let title: String
  let onBack: () -> Void
  @ViewBuilder var action: () -> Action

  init(title: String, onBack: @escaping () -> Void, @ViewBuilder action: @escaping () -> Action) {
    self.title = title
    self.onBack = onBack
    self.action = action
  }

  var body: some View {
    HStack(spacing: CalovanSpacing.sm) {
      Button(action: onBack) {
        Image(systemName: "chevron.left")
          .font(.system(size: 18, weight: .medium))
          .foregroundStyle(CalovanColors.textPrimary)
          .frame(width: 40, height: 40)
      }
      .buttonStyle(.calovanPress)
      .accessibilityLabel("Back")

      Text(title)
        .font(CalovanTypography.titleLarge)
        .foregroundStyle(CalovanColors.textPrimary)
        .lineLimit(1)

      Spacer()
      action()
    }
    .padding(.horizontal, CalovanSpacing.md)
    .padding(.vertical, CalovanSpacing.sm)
  }
}

extension BackBar where Action == EmptyView {
  init(title: String, onBack: @escaping () -> Void) {
    self.init(title: title, onBack: onBack) { EmptyView() }
  }
}

struct DetailRow: View {
  let label: String
  let value: String
  var valueColor: Color = CalovanColors.textPrimary
  var loading: Bool = false

  var body: some View {
    HStack(spacing: CalovanSpacing.lg) {
      Text(label)
        .font(CalovanTypography.bodyMedium)
        .foregroundStyle(CalovanColors.textSecondary)
      Spacer(minLength: 8)
      if loading {
        CalovanSkeletonBox(width: 84, height: 16)
      } else {
        Text(value)
          .font(CalovanTypography.bodyMedium)
          .monospacedDigit()
          .foregroundStyle(valueColor)
          .multilineTextAlignment(.trailing)
      }
    }
    .padding(.vertical, CalovanSpacing.lg)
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
      HStack(spacing: CalovanSpacing.md) {
        VStack(alignment: .leading, spacing: 2) {
          Text(title)
            .font(CalovanTypography.titleSmall)
            .foregroundStyle(enabled ? CalovanColors.textPrimary : CalovanColors.textDisabled)
          if let subtitle {
            Text(subtitle)
              .font(CalovanTypography.bodySmall)
              .foregroundStyle(CalovanColors.textSecondary)
          }
        }
        Spacer(minLength: 8)
        if let trailingText {
          Text(trailingText)
            .font(CalovanTypography.labelMedium)
            .foregroundStyle(CalovanColors.textSecondary)
        }
        if showChevron {
          Image(systemName: "chevron.right")
            .font(.system(size: 13, weight: .semibold))
            .foregroundStyle(CalovanColors.textTertiary)
        }
      }
      .padding(.vertical, CalovanSpacing.lg)
      .contentShape(Rectangle())
    }
    .buttonStyle(.calovanRowPress)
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
          .font(CalovanTypography.titleSmall)
          .foregroundStyle(enabled ? CalovanColors.textPrimary : CalovanColors.textDisabled)
        if let subtitle {
          Text(subtitle)
            .font(CalovanTypography.bodySmall)
            .foregroundStyle(CalovanColors.textSecondary)
        }
      }
    }
    .tint(CalovanColors.positive)
    .disabled(!enabled)
    .padding(.vertical, CalovanSpacing.md)
  }
}

struct EmptyStateView: View {
  let title: String
  let message: String
  var actionLabel: String? = nil
  var onAction: (() -> Void)? = nil

  var body: some View {
    VStack(spacing: CalovanSpacing.md) {
      Spacer()
      Text(title)
        .font(CalovanTypography.titleLarge)
        .foregroundStyle(CalovanColors.textPrimary)
        .multilineTextAlignment(.center)
      Text(message)
        .font(CalovanTypography.bodyMedium)
        .foregroundStyle(CalovanColors.textSecondary)
        .multilineTextAlignment(.center)
      if let actionLabel, let onAction {
        CalovanButton(text: actionLabel, action: onAction)
          .frame(maxWidth: 240)
          .padding(.top, CalovanSpacing.sm)
      }
      Spacer()
    }
    .frame(maxWidth: .infinity)
    .padding(.horizontal, CalovanSpacing.xxl)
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
          CalovanAssetIconView(
            symbol: asset.symbol,
            iconUrl: asset.iconUrl,
            iconSha256: asset.iconSha256,
            size: 40
          )
          VStack(alignment: .leading, spacing: 2) {
            HStack(spacing: 6) {
              Text(asset.symbol)
                .font(CalovanTypography.labelLarge)
                .foregroundStyle(CalovanColors.textPrimary)
              if let badgeText {
                InstrumentBadge(text: badgeText)
              }
            }
            Text(showsKind ? asset.detailLabel() : asset.name)
              .font(CalovanTypography.labelSmall)
              .foregroundStyle(CalovanColors.textSecondary)
              .lineLimit(1)
          }
          Spacer(minLength: 8)
          VStack(alignment: .trailing, spacing: 2) {
            Text(price)
              .font(CalovanTypography.labelLarge)
              .monospacedDigit()
              .foregroundStyle(CalovanColors.textPrimary)
            DeltaLabel(text: delta, positive: positive)
          }
        }
        .contentShape(Rectangle())
      }
      .buttonStyle(.calovanRowPress)
      .simultaneousGesture(
        LongPressGesture(minimumDuration: 0.35).onEnded { _ in
          guard let onLongPress else { return }
          longPressed = true
          CalovanHaptics.impact(.medium)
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
          .foregroundStyle(favorite ? CalovanColors.positive : CalovanColors.textTertiary)
          .frame(width: 36, height: 44)
          // The whole target, not just the glyph's painted pixels, so a near miss can't open the market.
          .contentShape(Rectangle())
          .contentTransition(.symbolEffect(.replace))
      }
      .buttonStyle(.calovanPress)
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
        CalovanButton(
          text: need.actionLabel,
          action: { onFinishSetup(need) },
          style: .outline
        )
      }
    }
  }
}

struct CalovanSkeletonBox: View {
  var width: CGFloat? = nil
  var height: CGFloat = 16
  var cornerRadius: CGFloat = CalovanRadius.xs

  var body: some View {
    RoundedRectangle(cornerRadius: cornerRadius, style: .continuous)
      .fill(CalovanColors.elevated)
      .frame(width: width, height: height)
      .calovanShimmer(active: true)
  }
}

private struct CalovanShimmerModifier: ViewModifier {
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
  func calovanShimmer(active: Bool) -> some View {
    modifier(CalovanShimmerModifier(active: active))
  }
}
