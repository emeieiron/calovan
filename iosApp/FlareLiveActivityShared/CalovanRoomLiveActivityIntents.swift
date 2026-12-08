import AppIntents
import Foundation

/// Main-actor hook wired by `CalovanAppStore` so interactive `LiveActivityIntent` buttons
/// (Mute/Unmute and Leave Room) act directly on the live room inside the app process.
@MainActor
public final class CalovanRoomLiveActivityActionBridge {
  public static let shared = CalovanRoomLiveActivityActionBridge()

  public var onToggleMic: (() -> Void)?
  public var onLeaveRoom: (() -> Void)?

  private init() {}

  public func performToggleMic() {
    onToggleMic?()
  }

  public func performLeaveRoom() {
    onLeaveRoom?()
  }
}

/// Interactive Lock Screen / Dynamic Island button intent to toggle the room microphone.
public struct ToggleFlareRoomMicIntent: LiveActivityIntent {
  public static var title: LocalizedStringResource = "Toggle Calovan Room Mic"
  public static var description = IntentDescription(
    "Mutes or unmutes your microphone in the active Calovan trading room."
  )
  public static var openAppWhenRun: Bool = false

  public init() {}

  public func perform() async throws -> some IntentResult {
    await MainActor.run {
      CalovanRoomLiveActivityActionBridge.shared.performToggleMic()
    }
    return .result()
  }
}

/// Interactive Lock Screen / Dynamic Island button intent to leave the active trading room.
public struct LeaveFlareRoomIntent: LiveActivityIntent {
  public static var title: LocalizedStringResource = "Leave Calovan Room"
  public static var description = IntentDescription(
    "Leaves the active Calovan trading room and dismisses the Live Activity."
  )
  public static var openAppWhenRun: Bool = false

  public init() {}

  public func perform() async throws -> some IntentResult {
    await MainActor.run {
      CalovanRoomLiveActivityActionBridge.shared.performLeaveRoom()
    }
    return .result()
  }
}
