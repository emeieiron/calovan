import SwiftUI

/// A sheet attached to the bottom edge at any height. iOS 26 floats sheets that stop short of full
/// height, inset from the screen's edges; this one runs edge to edge and down under the home
/// indicator, with only its top corners rounded. It's still modal: it sits above the whole app,
/// dims what's behind it, and closes with a drag down, a tap outside, or the escape gesture.
extension View {
  func calovanBottomSheet<Item: Identifiable, Sheet: View>(
    item: Binding<Item?>,
    height: @escaping (Item) -> CGFloat,
    onDismiss: (() -> Void)? = nil,
    @ViewBuilder content: @escaping (Item) -> Sheet
  ) -> some View {
    modifier(
      CalovanBottomSheetModifier(item: item, height: height, onDismiss: onDismiss, sheet: content))
  }

  func calovanBottomSheet<Sheet: View>(
    isPresented: Binding<Bool>,
    height: CGFloat,
    onDismiss: (() -> Void)? = nil,
    @ViewBuilder content: @escaping () -> Sheet
  ) -> some View {
    calovanBottomSheet(
      item: Binding(
        get: { isPresented.wrappedValue ? CalovanSheetToken() : nil },
        set: { isPresented.wrappedValue = $0 != nil }
      ),
      height: { _ in height },
      onDismiss: onDismiss,
      content: { _ in content() }
    )
  }

  /// Keeps a bottom sheet open while something it started is still running.
  func calovanSheetDismissDisabled(_ disabled: Bool) -> some View {
    preference(key: CalovanSheetDismissDisabledKey.self, value: disabled)
  }
}

private struct CalovanSheetToken: Identifiable {
  let id = 0
}

private struct CalovanSheetDismissDisabledKey: PreferenceKey {
  static let defaultValue = false
  static func reduce(value: inout Bool, nextValue: () -> Bool) { value = value || nextValue() }
}

private struct CalovanBottomSheetModifier<Item: Identifiable, Sheet: View>: ViewModifier {
  @Binding var item: Item?
  let height: (Item) -> CGFloat
  let onDismiss: (() -> Void)?
  let sheet: (Item) -> Sheet

  /// What the cover shows. It outlives `item` while the sheet animates away.
  @State private var shown: Item? = nil
  @State private var closing = false

  func body(content: Content) -> some View {
    content
      .fullScreenCover(
        isPresented: Binding(get: { shown != nil }, set: { if !$0 { finish() } }),
        onDismiss: onDismiss
      ) {
        if let shown {
          CalovanBottomSheetHost(
            height: height(shown),
            closing: closing,
            onRequestClose: { item = nil },
            onClosed: finish
          ) {
            sheet(shown)
          }
          .presentationBackground(.clear)
        }
      }
      .onChange(of: item?.id) { _, id in
        if id != nil, let item {
          closing = false
          // The cover itself appears without animation; the sheet animates inside it.
          withTransaction(\.disablesAnimations, true) { shown = item }
        } else if shown != nil {
          closing = true
        }
      }
  }

  private func finish() {
    closing = false
    if item != nil { item = nil }
    withTransaction(\.disablesAnimations, true) { shown = nil }
  }
}

private struct CalovanBottomSheetHost<Sheet: View>: View {
  let height: CGFloat
  let closing: Bool
  let onRequestClose: () -> Void
  let onClosed: () -> Void
  @ViewBuilder let sheet: Sheet

  @Environment(\.accessibilityReduceMotion) private var reduceMotion
  @State private var presented = false
  @State private var drag: CGFloat = 0
  @State private var dismissDisabled = false

  private static var cornerRadius: CGFloat { 34 }
  private static var shape: UnevenRoundedRectangle {
    UnevenRoundedRectangle(
      topLeadingRadius: cornerRadius, topTrailingRadius: cornerRadius, style: .continuous)
  }

  var body: some View {
    GeometryReader { geo in
      let travel = height + geo.safeAreaInsets.bottom
      ZStack(alignment: .bottom) {
        Color.black
          .opacity(presented ? 0.48 * (1 - min(1, drag / max(1, travel))) : 0)
          .ignoresSafeArea()
          .onTapGesture { if !dismissDisabled { onRequestClose() } }
          .accessibilityHidden(true)

        panel
          .offset(y: presented ? max(0, drag) : (reduceMotion ? 0 : travel))
          .opacity(reduceMotion && !presented ? 0 : 1)
          .gesture(dragToDismiss(travel: travel), including: dismissDisabled ? .subviews : .all)
      }
    }
    .onPreferenceChange(CalovanSheetDismissDisabledKey.self) { dismissDisabled = $0 }
    .onAppear {
      withAnimation(.spring(duration: 0.38, bounce: 0)) { presented = true }
    }
    .onChange(of: closing) { _, closing in
      guard closing else { return }
      withAnimation(.easeIn(duration: 0.22)) {
        presented = false
        drag = 0
      } completion: {
        onClosed()
      }
    }
  }

  private var panel: some View {
    VStack(spacing: 0) {
      Capsule()
        .fill(CalovanColors.borderStrong)
        .frame(width: 36, height: 5)
        .padding(.top, 7)
        .accessibilityHidden(true)
      sheet
        .frame(height: height - 12, alignment: .top)
    }
    .frame(maxWidth: .infinity)
    .background(alignment: .top) {
      // It runs on under the home indicator, and behind the keyboard when it's up.
      CalovanSheetGlass(shape: Self.shape)
        .ignoresSafeArea(edges: .bottom)
    }
    .contentShape(Self.shape)
    .accessibilityAddTraits(.isModal)
    .accessibilityAction(.escape) { if !dismissDisabled { onRequestClose() } }
  }

  private func dragToDismiss(travel: CGFloat) -> some Gesture {
    DragGesture(minimumDistance: 8, coordinateSpace: .global)
      .onChanged { value in
        // Only downward: lifting it would open a gap above the bottom edge.
        drag = max(0, value.translation.height)
      }
      .onEnded { value in
        let flung = value.predictedEndTranslation.height > travel * 0.6
        if drag > travel * 0.3 || (flung && drag > 20) {
          onRequestClose()
        } else {
          withAnimation(.spring(duration: 0.3, bounce: 0)) { drag = 0 }
        }
      }
  }
}

/// A system sheet's glass: regular Liquid Glass under the faint white frost UIKit lays over it,
/// matched against a stock sheet over the same content.
private struct CalovanSheetGlass: View {
  let shape: UnevenRoundedRectangle

  var body: some View {
    if #available(iOS 26.0, *) {
      shape
        .fill(Color.white.opacity(0.056))
        .glassEffect(.regular, in: shape)
    } else {
      shape
        .fill(CalovanColors.surface.opacity(0.94))
        .overlay(shape.stroke(CalovanColors.borderSubtle, lineWidth: 1))
    }
  }
}
