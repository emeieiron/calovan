import SwiftUI
import UIKit

struct SwipeActionRowView<Content: View>: View {
  let label: String
  var enabled: Bool = true
  var color: Color = FlareColors.negative
  let onAction: () -> Void
  @ViewBuilder let content: () -> Content

  @State private var offsetX: CGFloat = 0
  @State private var armed = false

  private let threshold: CGFloat = 88
  private let overdragResistance: CGFloat = 0.35

  var body: some View {
    ZStack(alignment: .trailing) {
      Text(label)
        .font(FlareTypography.labelLarge)
        .foregroundStyle(color)
        .opacity(Double(min(1, max(0, -offsetX / threshold))))
        .padding(.trailing, 8)

      content()
        .background(FlareColors.canvas)
        .offset(x: offsetX)
        .gesture(
          DragGesture(minimumDistance: 10)
            .onChanged { value in
              guard enabled else { return }
              let tx = min(0, value.translation.width)
              if -tx <= threshold {
                offsetX = tx
              } else {
                let extra = -tx - threshold
                offsetX = -(threshold + extra * overdragResistance)
              }
              let shouldArm = -offsetX >= threshold
              if shouldArm != armed {
                armed = shouldArm
                if shouldArm {
                  FlareHaptics.impact(.medium)
                }
              }
            }
            .onEnded { value in
              let triggered = enabled && (-offsetX >= threshold || value.velocity.width < -1500)
              withAnimation(.spring(response: 0.28, dampingFraction: 0.8)) {
                offsetX = 0
                armed = false
              }
              if triggered {
                FlareHaptics.impact(.rigid)
                onAction()
              }
            }
        )
    }
    .accessibilityAction(named: label) {
      if enabled { onAction() }
    }
  }
}
