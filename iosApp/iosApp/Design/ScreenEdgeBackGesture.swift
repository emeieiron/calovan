import SwiftUI
import UIKit

/// The pan from the screen's left edge that iOS uses for going back. Reports how far the finger
/// has travelled, and on release how far it got and how fast it was moving.
struct ScreenEdgeBackGesture: UIGestureRecognizerRepresentable {
  var isEnabled: Bool
  let onChanged: (CGFloat) -> Void
  let onEnded: (_ distance: CGFloat, _ velocity: CGFloat) -> Void

  func makeUIGestureRecognizer(context: Context) -> UIScreenEdgePanGestureRecognizer {
    let recognizer = UIScreenEdgePanGestureRecognizer()
    recognizer.edges = .left
    return recognizer
  }

  func updateUIGestureRecognizer(
    _ recognizer: UIScreenEdgePanGestureRecognizer, context: Context
  ) {
    recognizer.isEnabled = isEnabled
  }

  func handleUIGestureRecognizerAction(
    _ recognizer: UIScreenEdgePanGestureRecognizer, context: Context
  ) {
    let distance = max(0, recognizer.translation(in: recognizer.view).x)
    switch recognizer.state {
    case .began, .changed:
      onChanged(distance)
    case .ended:
      onEnded(distance, recognizer.velocity(in: recognizer.view).x)
    case .cancelled, .failed:
      onEnded(0, 0)
    default:
      break
    }
  }
}
