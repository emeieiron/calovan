import Observation
import SharedLogic
import SwiftUI

@MainActor
final class ScopedViewModelHolder<VM>: ObservableObject {
  private let owner: IosViewModelOwner
  let viewModel: VM

  init(runtime: IosCalovanRuntime, build: (IosViewModelOwner) -> VM) {
    let owner = runtime.createViewModelOwner()
    self.owner = owner
    self.viewModel = build(owner)
  }

  deinit {
    let owned = owner
    Task { @MainActor in
      owned.clear()
    }
  }
}

@MainActor
func collectStateFlow<S: AsyncSequence>(
  _ sequence: S,
  onEach: @escaping @MainActor (S.Element) -> Void
) async {
  do {
    for try await value in sequence {
      guard !Task.isCancelled else { return }
      onEach(value)
    }
  } catch {
    // Flow terminated or task cancelled during teardown.
  }
}
