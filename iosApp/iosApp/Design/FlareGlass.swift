import SwiftUI

/// Chrome that floats over content: Liquid Glass on iOS 26 and later, a translucent surface with a
/// hairline before that.
private struct FlareGlassModifier<S: Shape>: ViewModifier {
  let shape: S
  let tint: Color?
  let interactive: Bool
  let stroke: Color

  func body(content: Content) -> some View {
    if #available(iOS 26.0, *) {
      content.glassEffect(.regular.tint(tint).interactive(interactive), in: shape)
    } else {
      content
        .background(FlareColors.surface.opacity(0.94), in: shape)
        .overlay(shape.stroke(stroke, lineWidth: 1))
    }
  }
}

extension View {
  func flareGlass<S: Shape>(
    in shape: S,
    tint: Color? = nil,
    interactive: Bool = false,
    stroke: Color = FlareColors.borderDefault
  ) -> some View {
    modifier(FlareGlassModifier(shape: shape, tint: tint, interactive: interactive, stroke: stroke))
  }

  /// Groups nearby glass so it blends and morphs together on iOS 26 and later.
  @ViewBuilder
  func flareGlassGroup(spacing: CGFloat? = nil) -> some View {
    if #available(iOS 26.0, *) {
      GlassEffectContainer(spacing: spacing) { self }
    } else {
      self
    }
  }

  /// Lets the tab bar shrink while a tab scrolls down, on iOS 26 and later.
  @ViewBuilder
  func flareTabBarMinimizesOnScroll() -> some View {
    if #available(iOS 26.0, *) {
      tabBarMinimizeBehavior(.onScrollDown)
    } else {
      self
    }
  }
}
