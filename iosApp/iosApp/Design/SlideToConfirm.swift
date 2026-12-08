import SwiftUI

/// A track the thumb is dragged across to confirm, for actions a stray tap shouldn't take, such
/// as placing an order. Releasing short of the end springs the thumb back. VoiceOver gets a plain
/// button action instead of the drag.
struct SlideToConfirm: View {
  let label: String
  let tint: Color
  /// The colour drawn on the tinted thumb.
  let onTint: Color
  var enabled: Bool = true
  /// Holds the thumb at the end with a spinner while the action runs; it returns when this ends.
  var working: Bool = false
  let onConfirm: () -> Void

  @Environment(\.accessibilityReduceMotion) private var reduceMotion
  @State private var offset: CGFloat = 0
  @State private var dragging = false
  @State private var confirmed = false

  private let height: CGFloat = 58
  private let inset: CGFloat = 4

  var body: some View {
    GeometryReader { geo in
      let thumb = height - inset * 2
      let travel = max(1, geo.size.width - thumb - inset * 2)
      let progress = min(1, max(0, offset / travel))

      ZStack(alignment: .leading) {
        Capsule()
          .fill(tint.opacity(enabled ? 0.16 : 0.07))

        // The fill follows the thumb, so the track reads as being poured toward the end.
        Capsule()
          .fill(tint.opacity(enabled ? 0.22 : 0))
          .frame(width: thumb + inset * 2 + offset)

        Text(label)
          .font(CalovanTypography.labelLarge)
          .foregroundStyle(enabled ? tint : CalovanColors.textDisabled)
          .opacity(1 - progress * 1.4)
          .frame(maxWidth: .infinity)
          .padding(.leading, thumb)

        Circle()
          .fill(enabled ? tint : CalovanColors.elevated)
          .frame(width: thumb, height: thumb)
          .overlay {
            if working {
              ProgressView().tint(onTint)
            } else {
              Image(systemName: "arrow.right")
                .font(.system(size: 18, weight: .semibold))
                .foregroundStyle(enabled ? onTint : CalovanColors.textDisabled)
            }
          }
          .scaleEffect(dragging && !reduceMotion ? 1.06 : 1)
          .offset(x: inset + offset)
          .gesture(drag(travel: travel), including: enabled && !working ? .all : .none)
      }
      .frame(height: height)
      .onChange(of: working) { _, isWorking in
        // The action finished without leaving this screen, as when it fails: hand the slider back.
        if !isWorking && confirmed {
          confirmed = false
          withAnimation(CalovanMotion.settle) { offset = 0 }
        }
      }
      .onChange(of: enabled) { _, isEnabled in
        if !isEnabled && !working {
          withAnimation(CalovanMotion.settle) { offset = 0 }
        }
      }
    }
    .frame(height: height)
    .animation(CalovanMotion.settle, value: dragging)
    .accessibilityElement()
    .accessibilityLabel(label)
    .accessibilityAddTraits(.isButton)
    .accessibilityAction {
      if enabled && !working { onConfirm() }
    }
  }

  private func drag(travel: CGFloat) -> some Gesture {
    // Global space: the thumb moves under the finger, so local translation would jitter.
    DragGesture(minimumDistance: 0, coordinateSpace: .global)
      .onChanged { value in
        if !dragging {
          dragging = true
          CalovanHaptics.impact(.light)
        }
        let raw = max(0, value.translation.width)
        // Resistance past the end, so the thumb gives instead of stopping dead.
        offset = raw <= travel ? raw : travel + rubberBand(raw - travel, limit: 24)
      }
      .onEnded { value in
        dragging = false
        let flung = value.predictedEndTranslation.width >= travel
        if offset >= travel * 0.92 || (flung && offset >= travel * 0.6) {
          confirmed = true
          CalovanHaptics.notification(.success)
          withAnimation(CalovanMotion.settle) { offset = travel }
          onConfirm()
        } else {
          withAnimation(CalovanMotion.settle) { offset = 0 }
        }
      }
  }
}
