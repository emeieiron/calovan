import UIKit

/// Pages hide the navigation bar to draw their own header, which also turns off the edge swipe back.
/// This turns it back on whenever there is a page to go back to.
extension UINavigationController: @retroactive UIGestureRecognizerDelegate {
  override open func viewDidLoad() {
    super.viewDidLoad()
    interactivePopGestureRecognizer?.delegate = self
  }

  public func gestureRecognizerShouldBegin(_ gestureRecognizer: UIGestureRecognizer) -> Bool {
    viewControllers.count > 1
  }

  // The edge swipe wins over a chart pan or list scroll that starts at the same edge.
  public func gestureRecognizer(
    _ gestureRecognizer: UIGestureRecognizer,
    shouldBeRequiredToFailBy otherGestureRecognizer: UIGestureRecognizer
  ) -> Bool {
    gestureRecognizer == interactivePopGestureRecognizer
  }
}
