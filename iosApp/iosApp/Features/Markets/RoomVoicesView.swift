import Lottie
import SwiftUI

/// What the join sheet is doing, which the animation acts out.
enum RoomVoicesMood: Equatable {
  case idle
  case typing
  case ready
  case joining
  case failed
}

/// People in a room taking turns to talk. It livens up while a code is typed, saves a lime seat
/// for you once the code is valid, ripples while joining, and falls flat if joining fails.
struct RoomVoicesView: View {
  let mood: RoomVoicesMood

  @Environment(\.accessibilityReduceMotion) private var reduceMotion
  @State private var playback: LottiePlaybackMode = .paused(at: .frame(0))
  /// The loop to settle into once a one-off move, such as the seat arriving, has played.
  @State private var next: Segment? = nil
  /// Whether the seat for you is showing, which decides how the next move starts.
  @State private var seated = false

  private static let animation: LottieAnimation? = {
    if let url = Bundle.main.url(forResource: "room_voices", withExtension: "json") {
      return LottieAnimation.filepath(url.path)
    }
    return LottieAnimation.named("room_voices")
  }()

  var body: some View {
    Group {
      if let animation = Self.animation {
        LottieView(animation: animation)
          .resizable()
          .playbackMode(playback)
          .animationDidFinish { completed in
            guard completed, let loop = next else { return }
            next = nil
            playback = .playing(.fromFrame(loop.from, toFrame: loop.to, loopMode: .loop))
          }
      }
    }
    .aspectRatio(400 / 180, contentMode: .fit)
    .accessibilityHidden(true)
    .onAppear { act(mood) }
    .onChange(of: mood) { _, mood in act(mood) }
    .sensoryFeedback(trigger: mood) { _, mood in
      switch mood {
      case .ready: .impact(weight: .light)
      case .failed: .error
      default: nil
      }
    }
  }

  private func act(_ mood: RoomVoicesMood) {
    if reduceMotion {
      playback = .paused(at: .frame(Segment.still(for: mood)))
      seated = mood == .ready || mood == .joining
      return
    }
    switch mood {
    case .idle, .typing:
      let loop: Segment = mood == .idle ? .idle : .typing
      seated ? playOnce(.readyOut, then: loop) : play(loop)
      seated = false
    case .ready, .joining:
      let loop: Segment = mood == .ready ? .ready : .joining
      seated ? play(loop) : playOnce(.readyIn, then: loop)
      seated = true
    case .failed:
      // Ends on its last frame: the group back in place, the voices flat.
      playOnce(.error, then: nil)
      seated = false
    }
  }

  private func play(_ loop: Segment) {
    next = nil
    playback = .playing(.fromFrame(loop.from, toFrame: loop.to, loopMode: .loop))
  }

  private func playOnce(_ move: Segment, then loop: Segment?) {
    next = loop
    playback = .playing(.fromFrame(move.from, toFrame: move.to, loopMode: .playOnce))
  }

  /// Frame ranges in room_voices.json, written by iosApp/scripts/room_voices_lottie.py.
  struct Segment: Equatable {
    let from: AnimationFrameTime
    let to: AnimationFrameTime

    static let idle = Segment(from: 0, to: 180)
    static let typing = Segment(from: 180, to: 300)
    static let readyIn = Segment(from: 300, to: 330)
    static let ready = Segment(from: 330, to: 510)
    static let joining = Segment(from: 510, to: 630)
    static let error = Segment(from: 630, to: 690)
    static let readyOut = Segment(from: 690, to: 720)

    /// A still that still says the right thing, for Reduce Motion.
    static func still(for mood: RoomVoicesMood) -> AnimationFrameTime {
      switch mood {
      case .idle, .typing: 90
      case .ready: 390
      case .joining: 540
      case .failed: 689
      }
    }
  }
}
