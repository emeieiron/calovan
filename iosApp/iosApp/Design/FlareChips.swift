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
    .buttonStyle(.flarePress)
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
    .buttonStyle(.flarePress)
  }
}

struct FlareSegmentedControl<Option: Hashable>: View {
  let options: [Option]
  let selected: Option
  let label: (Option) -> String
  let onSelect: (Option) -> Void
  /// A fractional index that the thumb follows, such as a pager's live scroll position. Without
  /// one, the thumb springs to `selected`.
  var position: CGFloat? = nil

  @State private var frames: [Int: CGRect] = [:]
  @State private var pressed: Int? = nil

  private var selectedIndex: Int { options.firstIndex(of: selected) ?? 0 }

  var body: some View {
    HStack(spacing: 4) {
      ForEach(Array(options.enumerated()), id: \.offset) { index, option in
        let isSelected = option == selected
        Button {
          onSelect(option)
        } label: {
          ThumbLabel(
            text: label(option),
            emphasis: position.map { ThumbLabel.emphasis(index: index, position: $0) }
              ?? (isSelected ? 1 : 0),
            animated: position == nil
          )
            .frame(maxWidth: .infinity)
            .frame(height: 36)
            .contentShape(Capsule())
        }
        .buttonStyle(SlidingThumbItemStyle(index: index, pressed: $pressed))
        .onGeometryChange(for: CGRect.self) { $0.frame(in: .named(SlidingThumb.space)) } action: {
          frames[index] = $0
        }
      }
    }
    .background(alignment: .topLeading) {
      SlidingThumb(
        frames: frames,
        position: position ?? CGFloat(selectedIndex),
        pressed: pressed,
        animatesPosition: position == nil
      )
    }
    .coordinateSpace(.named(SlidingThumb.space))
    .padding(4)
    .background(FlareColors.surface, in: Capsule())
    .overlay(Capsule().stroke(FlareColors.borderSubtle, lineWidth: 1))
    .sensoryFeedback(.selection, trigger: selectedIndex)
  }
}

/// The selection pill shared by segments and chips. It sits at a fractional index, so it slides
/// continuously with whatever drives it, and leans toward a pressed item before the tap lands.
/// On iOS 26 it is Liquid Glass.
struct SlidingThumb: View {
  static let space = "slidingThumb"

  let frames: [Int: CGRect]
  let position: CGFloat
  let pressed: Int?
  var animatesPosition = false

  @Environment(\.accessibilityReduceMotion) private var reduceMotion

  var body: some View {
    let rect = thumbRect
    thumb
      .frame(width: rect.width, height: rect.height)
      .offset(x: rect.minX, y: rect.minY)
      .opacity(frames.isEmpty ? 0 : 1)
      .animation(FlareMotion.settle, value: pressed)
      .animation(animatesPosition ? FlareMotion.move : nil, value: position)
      .allowsHitTesting(false)
  }

  @ViewBuilder
  private var thumb: some View {
    if #available(iOS 26.0, *) {
      Capsule()
        .fill(FlareColors.elevated.opacity(0.55))
        .glassEffect(.regular, in: Capsule())
    } else {
      Capsule().fill(FlareColors.elevated)
    }
  }

  private var thumbRect: CGRect {
    guard let last = frames.keys.max() else { return .zero }
    let clamped = min(max(position, 0), CGFloat(last))
    let lower = Int(clamped.rounded(.down))
    let upper = min(lower + 1, last)
    var rect = Self.lerp(
      frames[lower] ?? .zero, frames[upper] ?? .zero, clamped - CGFloat(lower))

    guard let pressed, let target = frames[pressed] else { return rect }
    let resting = Int(clamped.rounded())
    if pressed == resting {
      // Pressing the selected item squeezes the thumb a little.
      let squeeze: CGFloat = reduceMotion ? 1 : 0.94
      rect = rect.insetBy(dx: rect.width * (1 - squeeze) / 2, dy: rect.height * (1 - squeeze) / 2)
    } else if !reduceMotion {
      // Pressing another item pulls the thumb toward it, so it reads as liquid, not a jump.
      rect = Self.lerp(rect, target, 0.14)
    }
    return rect
  }

  static func lerp(_ a: CGRect, _ b: CGRect, _ t: CGFloat) -> CGRect {
    CGRect(
      x: a.minX + (b.minX - a.minX) * t,
      y: a.minY + (b.minY - a.minY) * t,
      width: a.width + (b.width - a.width) * t,
      height: a.height + (b.height - a.height) * t
    )
  }
}

/// Items over a sliding thumb dim on press and report it, so the thumb can respond as one piece
/// with the label instead of the label shrinking away from it.
struct SlidingThumbItemStyle: ButtonStyle {
  let index: Int
  @Binding var pressed: Int?

  func makeBody(configuration: Configuration) -> some View {
    configuration.label
      .opacity(configuration.isPressed ? 0.7 : 1)
      .animation(.easeOut(duration: 0.1), value: configuration.isPressed)
      .onChange(of: configuration.isPressed) { _, isPressed in
        if isPressed {
          pressed = index
        } else if pressed == index {
          pressed = nil
        }
      }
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
          .buttonStyle(.flarePress)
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
  /// A fractional index the thumb follows; see `FlareSegmentedControl.position`.
  var position: CGFloat? = nil

  @State private var frames: [Int: CGRect] = [:]
  @State private var pressed: Int? = nil

  var body: some View {
    ScrollViewReader { proxy in
      ScrollView(.horizontal, showsIndicators: false) {
        HStack(spacing: 6) {
          ForEach(Array(labels.enumerated()), id: \.offset) { index, title in
            let isSelected = index == selectedIndex
            Button {
              onSelect(index)
            } label: {
              ThumbLabel(
                text: title,
                emphasis: position.map { ThumbLabel.emphasis(index: index, position: $0) }
                  ?? (isSelected ? 1 : 0),
                animated: position == nil
              )
                .padding(.horizontal, 14)
                .padding(.vertical, 8)
                .contentShape(Capsule())
            }
            .buttonStyle(SlidingThumbItemStyle(index: index, pressed: $pressed))
            .onGeometryChange(for: CGRect.self) { $0.frame(in: .named(SlidingThumb.space)) } action: {
              frames[index] = $0
            }
            .id(index)
          }
        }
        .background(alignment: .topLeading) {
          SlidingThumb(
            frames: frames,
            position: position ?? CGFloat(selectedIndex),
            pressed: pressed,
            animatesPosition: position == nil
          )
        }
        .coordinateSpace(.named(SlidingThumb.space))
        .padding(.horizontal, FlareSpacing.xxl)
      }
      // Keep the selected chip in view as the pages change under it.
      .onChange(of: selectedIndex) { _, index in
        withAnimation(FlareMotion.move) { proxy.scrollTo(index, anchor: .center) }
      }
      .onChange(of: labels) { _, newLabels in
        frames = frames.filter { $0.key < newLabels.count }
        proxy.scrollTo(selectedIndex, anchor: .center)
      }
    }
    .padding(.vertical, 4)
    .sensoryFeedback(.selection, trigger: selectedIndex)
  }
}

/// A label whose brightness follows how close the thumb is, so it lights up as the thumb arrives
/// instead of switching when the selection changes.
private struct ThumbLabel: View {
  let text: String
  let emphasis: CGFloat
  /// Off while a pager drives the thumb, so brightness tracks the finger without lag.
  let animated: Bool

  var body: some View {
    Text(text)
      .font(FlareTypography.labelMedium)
      .foregroundStyle(FlareColors.textSecondary)
      .overlay {
        Text(text)
          .font(FlareTypography.labelMedium)
          .foregroundStyle(FlareColors.textPrimary)
          .opacity(emphasis)
      }
      .animation(animated ? .easeOut(duration: 0.16) : nil, value: emphasis)
  }

  static func emphasis(index: Int, position: CGFloat) -> CGFloat {
    max(0, 1 - abs(position - CGFloat(index)))
  }
}
