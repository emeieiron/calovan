import SwiftUI

struct FlareChip: View {
  let text: String
  let selected: BooleanLiteralType
  var semanticColor: Color? = nil
  var enabled: Bool = true
  let action: () -> Void

  var body: some View {
    Button(action: action) {
      Text(text)
        .font(FlareTypography.labelMedium)
        .foregroundStyle(foregroundColor)
        .frame(minHeight: 40)
        .padding(.horizontal, 12)
        .background(selected ? FlareColors.elevated : Color.clear)
        .clipShape(Capsule())
    }
    .buttonStyle(.plain)
    .disabled(!enabled)
  }

  private var foregroundColor: Color {
    if !enabled { return FlareColors.textDisabled }
    if selected { return semanticColor ?? FlareColors.textPrimary }
    return FlareColors.textSecondary
  }
}

struct IndicatorChip: View {
  let text: String
  let selected: Bool
  let color: Color
  let action: () -> Void

  var body: some View {
    Button(action: action) {
      HStack(spacing: selected ? 6 : 0) {
        if selected {
          Circle()
            .fill(color)
            .frame(width: 6, height: 6)
        }
        Text(text)
          .font(FlareTypography.labelMedium)
          .foregroundStyle(selected ? FlareColors.textPrimary : FlareColors.textSecondary)
      }
      .frame(height: 32)
      .padding(.horizontal, 12)
      .background(selected ? FlareColors.elevated : Color.clear)
      .clipShape(Capsule())
      .overlay(
        Capsule()
          .stroke(selected ? FlareColors.elevated : FlareColors.borderDefault, lineWidth: 1)
      )
      .animation(.easeOut(duration: 0.16), value: selected)
    }
    .buttonStyle(.plain)
  }
}

struct FlareSegmentedControl<Option: Hashable>: View {
  let options: [Option]
  let selected: Option
  let label: (Option) -> String
  let onSelect: (Option) -> Void

  @Namespace private var pillNamespace

  var body: some View {
    HStack(spacing: 4) {
      ForEach(options, id: \.self) { option in
        let isSelected = option == selected
        Button {
          withAnimation(.spring(response: 0.24, dampingFraction: 0.86)) {
            onSelect(option)
          }
        } label: {
          Text(label(option))
            .font(FlareTypography.labelMedium)
            .foregroundStyle(isSelected ? FlareColors.textPrimary : FlareColors.textSecondary)
            .frame(maxWidth: .infinity)
            .frame(height: 36)
            .background {
              if isSelected {
                Capsule()
                  .fill(FlareColors.elevated)
                  .matchedGeometryEffect(id: "segmentPill", in: pillNamespace)
              }
            }
        }
        .buttonStyle(.plain)
      }
    }
    .padding(4)
    .background(FlareColors.surface)
    .clipShape(Capsule())
    .overlay(Capsule().stroke(FlareColors.borderSubtle, lineWidth: 1))
  }
}

struct TimeRangeSelector<Option: Hashable>: View {
  let options: [Option]
  let selected: Option
  let label: (Option) -> String
  let onSelect: (Option) -> Void

  var body: some View {
    ScrollView(.horizontal, showsIndicators: false) {
      HStack(spacing: 4) {
        ForEach(options, id: \.self) { option in
          let isSelected = option == selected
          Button {
            onSelect(option)
          } label: {
            Text(label(option))
              .font(FlareTypography.labelSmall)
              .foregroundStyle(isSelected ? FlareColors.textPrimary : FlareColors.textTertiary)
              .padding(.horizontal, 10)
              .padding(.vertical, 6)
              .background(isSelected ? FlareColors.elevated : Color.clear)
              .clipShape(Capsule())
          }
          .buttonStyle(.plain)
        }
      }
    }
  }
}

struct InstrumentBadge: View {
  let text: String

  var body: some View {
    Text(text)
      .font(.system(size: 9, weight: .semibold))
      .foregroundStyle(FlareColors.textSecondary)
      .padding(.horizontal, 5)
      .padding(.vertical, 2)
      .background(FlareColors.elevated)
      .clipShape(RoundedRectangle(cornerRadius: 4, style: .continuous))
      .overlay(
        RoundedRectangle(cornerRadius: 4, style: .continuous)
          .stroke(FlareColors.borderSubtle, lineWidth: 1)
      )
  }
}

struct DeltaLabel: View {
  let text: String
  let positive: Bool

  var body: some View {
    Text(text)
      .font(FlareTypography.labelMedium)
      .monospacedDigit()
      .foregroundStyle(positive ? FlareColors.positive : FlareColors.negative)
  }
}

struct FlareFilterChipsView: View {
  let labels: [String]
  let selectedIndex: Int
  let onSelect: (Int) -> Void

  @Namespace private var filterNamespace

  var body: some View {
    ScrollView(.horizontal, showsIndicators: false) {
      HStack(spacing: 6) {
        ForEach(Array(labels.enumerated()), id: \.offset) { index, title in
          let isSelected = index == selectedIndex
          Button {
            withAnimation(.spring(response: 0.24, dampingFraction: 0.86)) {
              onSelect(index)
            }
          } label: {
            Text(title)
              .font(FlareTypography.labelMedium)
              .foregroundStyle(isSelected ? FlareColors.textPrimary : FlareColors.textSecondary)
              .padding(.horizontal, 14)
              .padding(.vertical, 8)
              .background {
                if isSelected {
                  Capsule()
                    .fill(FlareColors.elevated)
                    .matchedGeometryEffect(id: "filterChip", in: filterNamespace)
                }
              }
          }
          .buttonStyle(.plain)
        }
      }
      .padding(.horizontal, FlareSpacing.xxl)
    }
    .padding(.vertical, 4)
  }
}
