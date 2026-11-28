import AVFoundation
import Foundation
import RealtimeKit
import Shared

final class RoomVoiceBridge:
    NSObject,
    IosRoomVoiceDelegate,
    RtkMeetingRoomEventListener,
    RtkSelfEventListener,
    RtkParticipantsEventListener
{
    static let shared = RoomVoiceBridge()

    private var client: RealtimeKitClient?
    private var cachedAudioDevices: [AudioDevice] = []
    private var pendingUnmuteAfterJoin = false
    private var sessionGeneration: Int64 = 0
    private var currentStatusName: String = "IDLE"
    private var isMicMuted: Bool = true

    func install() {
        IosRoomVoiceBridge.shared.register(delegate: self)
    }

    func connect(authToken: String, startMuted: Bool) {
        cleanupClient()
        sessionGeneration += 1
        let gen = sessionGeneration
        pendingUnmuteAfterJoin = !startMuted
        isMicMuted = true
        currentStatusName = "CONNECTING"
        IosRoomVoiceBridge.shared.onStatusChanged(statusName: currentStatusName, error: nil)
        IosRoomVoiceBridge.shared.onMicMutedChanged(muted: true)
        IosRoomVoiceBridge.shared.onActiveSpeakerChanged(participantId: nil)
        IosRoomVoiceBridge.shared.onUnmutedParticipantsChanged(ids: [])

        let created = RealtimeKitiOSClientBuilder().build()
        client = created
        created.addMeetingRoomEventListener(meetingRoomEventListener: self)
        created.addSelfEventListener(selfEventListener: self)
        created.addParticipantsEventListener(participantsEventListener: self)

        let info = RtkMeetingInfo(authToken: authToken, enableAudio: false, enableVideo: false)
        created.doInit(
            meetingInfo: info,
            onSuccess: { [weak self] in
                guard let self, self.sessionGeneration == gen else { return }
                self.configureAudioSession()
                created.joinRoom(
                    onSuccess: { [weak self] in
                        guard let self, self.sessionGeneration == gen else { return }
                        self.currentStatusName = "CONNECTED"
                        IosRoomVoiceBridge.shared.onStatusChanged(statusName: "CONNECTED", error: nil)
                        let devices = created.localUser.getAudioDevices()
                        let selected = created.localUser.getSelectedAudioDevice()
                        self.updateAudioDevicesState(devices: devices, selected: selected)
                        self.refreshUnmutedParticipants()
                        if self.pendingUnmuteAfterJoin {
                            self.setMuted(muted: false)
                        }
                    },
                    onFailure: { [weak self] err in
                        guard let self, self.sessionGeneration == gen else { return }
                        self.currentStatusName = "ERROR"
                        self.isMicMuted = true
                        IosRoomVoiceBridge.shared.onMicMutedChanged(muted: true)
                        IosRoomVoiceBridge.shared.onStatusChanged(
                            statusName: "ERROR",
                            error: err.message.isEmpty ? "Room audio could not join." : err.message
                        )
                    }
                )
            },
            onFailure: { [weak self] err in
                guard let self, self.sessionGeneration == gen else { return }
                self.currentStatusName = "ERROR"
                self.isMicMuted = true
                IosRoomVoiceBridge.shared.onMicMutedChanged(muted: true)
                IosRoomVoiceBridge.shared.onStatusChanged(
                    statusName: "ERROR",
                    error: err.message.isEmpty ? "Room audio could not initialize." : err.message
                )
            }
        )
    }

    func setMuted(muted: Bool) {
        if muted {
            pendingUnmuteAfterJoin = false
            isMicMuted = true
            IosRoomVoiceBridge.shared.onMicMutedChanged(muted: true)
            client?.localUser.disableAudio(onResult: { [weak self] err in
                guard let self else { return }
                if let err {
                    IosRoomVoiceBridge.shared.onStatusChanged(
                        statusName: self.currentStatusName,
                        error: err.message.isEmpty ? "Couldn't mute microphone." : err.message
                    )
                } else {
                    self.refreshUnmutedParticipants()
                }
            })
            refreshUnmutedParticipants()
            return
        }

        requestMicPermissionIfNeeded { [weak self] granted in
            guard let self else { return }
            guard granted else {
                self.pendingUnmuteAfterJoin = false
                self.isMicMuted = true
                IosRoomVoiceBridge.shared.onMicMutedChanged(muted: true)
                IosRoomVoiceBridge.shared.onStatusChanged(
                    statusName: self.currentStatusName,
                    error: "Allow microphone access in Settings to talk in the room."
                )
                return
            }

            guard let active = self.client, self.currentStatusName == "CONNECTED" else {
                self.pendingUnmuteAfterJoin = true
                return
            }

            self.pendingUnmuteAfterJoin = false
            self.isMicMuted = false
            IosRoomVoiceBridge.shared.onMicMutedChanged(muted: false)
            IosRoomVoiceBridge.shared.onStatusChanged(statusName: self.currentStatusName, error: nil)
            active.localUser.enableAudio(onResult: { [weak self] err in
                guard let self else { return }
                if let err {
                    self.isMicMuted = true
                    IosRoomVoiceBridge.shared.onMicMutedChanged(muted: true)
                    IosRoomVoiceBridge.shared.onStatusChanged(
                        statusName: self.currentStatusName,
                        error: err.message.isEmpty ? "Couldn't enable microphone." : err.message
                    )
                }
                self.refreshUnmutedParticipants()
            })
        }
    }

    func selectAudioDevice(deviceId: String) {
        guard let active = client else { return }
        let target = cachedAudioDevices.first(where: { $0.id == deviceId })
            ?? active.localUser.getAudioDevices().first(where: { $0.id == deviceId })
        guard let target else { return }
        active.localUser.setAudioDevice(rtkAudioDevice: target)
        updateAudioDevicesState(devices: active.localUser.getAudioDevices(), selected: target)
    }

    func disconnect() {
        sessionGeneration += 1
        pendingUnmuteAfterJoin = false
        cachedAudioDevices = []
        isMicMuted = true
        currentStatusName = "IDLE"
        cleanupClient()
        try? AVAudioSession.sharedInstance().setActive(false, options: .notifyOthersOnDeactivation)
        IosRoomVoiceBridge.shared.onStatusChanged(statusName: "IDLE", error: nil)
        IosRoomVoiceBridge.shared.onMicMutedChanged(muted: true)
        IosRoomVoiceBridge.shared.onActiveSpeakerChanged(participantId: nil)
        IosRoomVoiceBridge.shared.onUnmutedParticipantsChanged(ids: [])
        IosRoomVoiceBridge.shared.onAudioDevicesChanged(deviceIds: [], deviceLabels: [], selectedId: nil)
    }

    private func cleanupClient() {
        guard let active = client else { return }
        client = nil
        active.removeMeetingRoomEventListener(meetingRoomEventListener: self)
        active.removeSelfEventListener(selfEventListener: self)
        active.removeParticipantsEventListener(participantsEventListener: self)
        active.leaveRoom(onSuccess: {}, onFailure: { _ in })
        active.release(onSuccess: {}, onFailure: { _ in })
    }

    private func configureAudioSession() {
        let session = AVAudioSession.sharedInstance()
        try? session.setCategory(
            .playAndRecord,
            mode: .voiceChat,
            options: [.defaultToSpeaker, .allowBluetooth]
        )
        try? session.setActive(true)
    }

    private func requestMicPermissionIfNeeded(_ completion: @escaping (Bool) -> Void) {
        if #available(iOS 17.0, *) {
            switch AVAudioApplication.shared.recordPermission {
            case .granted:
                completion(true)
            case .denied:
                completion(false)
            case .undetermined:
                AVAudioApplication.requestRecordPermission { granted in
                    DispatchQueue.main.async { completion(granted) }
                }
            @unknown default:
                completion(false)
            }
        } else {
            let session = AVAudioSession.sharedInstance()
            switch session.recordPermission {
            case .granted:
                completion(true)
            case .denied:
                completion(false)
            case .undetermined:
                session.requestRecordPermission { granted in
                    DispatchQueue.main.async { completion(granted) }
                }
            @unknown default:
                completion(false)
            }
        }
    }

    private func updateAudioDevicesState(devices: [AudioDevice], selected: AudioDevice?) {
        cachedAudioDevices = devices
        let ids = devices.map { $0.id }
        let labels = devices.map { device in
            let display = device.type.displayName
            return display.isEmpty ? device.type.deviceType : display
        }
        IosRoomVoiceBridge.shared.onAudioDevicesChanged(
            deviceIds: ids,
            deviceLabels: labels,
            selectedId: selected?.id
        )
    }

    private func refreshUnmutedParticipants() {
        guard let active = client else { return }
        var ids = [String]()
        if !isMicMuted || active.localUser.audioEnabled {
            let custom = active.localUser.customParticipantId
            let selfId = (custom?.isEmpty == false ? custom : nil) ?? active.localUser.userId
            if !selfId.isEmpty { ids.append(selfId) }
        }
        for remote in active.participants.joined where remote.audioEnabled {
            let custom = remote.customParticipantId
            let remoteId = (custom?.isEmpty == false ? custom : nil) ?? remote.userId
            if !remoteId.isEmpty { ids.append(remoteId) }
        }
        IosRoomVoiceBridge.shared.onUnmutedParticipantsChanged(ids: ids)
    }

    // MARK: - RtkMeetingRoomEventListener & RtkConnectionEventListener

    func onActiveTabUpdate(meeting: RealtimeKitClient, activeTab: ActiveTab) {}

    func onMeetingEnded() {
        disconnect()
    }

    func onMeetingInitCompleted(meeting: RealtimeKitClient) {}

    func onMeetingInitFailed(error: MeetingError) {
        currentStatusName = "ERROR"
        isMicMuted = true
        IosRoomVoiceBridge.shared.onMicMutedChanged(muted: true)
        IosRoomVoiceBridge.shared.onStatusChanged(
            statusName: "ERROR",
            error: error.message.isEmpty ? "Room audio could not initialize." : error.message
        )
    }

    func onMeetingInitStarted() {}

    func onMeetingRoomJoinCompleted(meeting: RealtimeKitClient) {}

    func onMeetingRoomJoinFailed(error: MeetingError) {
        currentStatusName = "ERROR"
        isMicMuted = true
        IosRoomVoiceBridge.shared.onMicMutedChanged(muted: true)
        IosRoomVoiceBridge.shared.onStatusChanged(
            statusName: "ERROR",
            error: error.message.isEmpty ? "Room audio could not join." : error.message
        )
    }

    func onMeetingRoomJoinStarted() {}

    func onMeetingRoomLeaveCompleted() {
        currentStatusName = "IDLE"
        isMicMuted = true
        IosRoomVoiceBridge.shared.onStatusChanged(statusName: "IDLE", error: nil)
        IosRoomVoiceBridge.shared.onMicMutedChanged(muted: true)
        IosRoomVoiceBridge.shared.onActiveSpeakerChanged(participantId: nil)
        IosRoomVoiceBridge.shared.onUnmutedParticipantsChanged(ids: [])
    }

    func onMeetingRoomLeaveStarted() {}

    func onMediaConnectionUpdate(update: MediaConnectionUpdate) {}

    func onSocketConnectionUpdate(newState: SocketConnectionState) {
        if newState.socketState == .failed || newState.isReconnectionFailure {
            currentStatusName = "ERROR"
            isMicMuted = true
            IosRoomVoiceBridge.shared.onMicMutedChanged(muted: true)
            IosRoomVoiceBridge.shared.onStatusChanged(statusName: "ERROR", error: "Room audio disconnected.")
        } else if newState.socketState == .connected && currentStatusName == "ERROR" {
            currentStatusName = "CONNECTED"
            IosRoomVoiceBridge.shared.onStatusChanged(statusName: "CONNECTED", error: nil)
        }
    }

    // MARK: - RtkSelfEventListener

    func onAudioDeviceChanged(audioDevice: AudioDevice) {
        guard let active = client else { return }
        updateAudioDevicesState(devices: active.localUser.getAudioDevices(), selected: audioDevice)
    }

    func onAudioDevicesUpdated(devices: [AudioDevice]) {
        updateAudioDevicesState(devices: devices, selected: client?.localUser.getSelectedAudioDevice())
    }

    func onAudioUpdate(isEnabled: Bool) {
        isMicMuted = !isEnabled
        IosRoomVoiceBridge.shared.onMicMutedChanged(muted: !isEnabled)
        refreshUnmutedParticipants()
    }

    func onMeetingRoomJoinedWithoutCameraPermission() {}

    func onMeetingRoomJoinedWithoutMicPermission() {
        isMicMuted = true
        IosRoomVoiceBridge.shared.onMicMutedChanged(muted: true)
    }

    func onPermissionsUpdated(permission: SelfPermissions) {}

    func onPinned() {}

    func onRemovedFromMeeting() {
        disconnect()
    }

    func onScreenShareStartFailed(reason: String) {}

    func onScreenShareUpdate(isEnabled: Bool) {}

    func onUnpinned() {}

    func onUpdate(participant: RtkSelfParticipant) {}

    func onVideoDeviceChanged(videoDevice: VideoDevice) {}

    func onVideoUpdate(isEnabled: Bool) {}

    func onWaitListStatusUpdate(waitListStatus: WaitListStatus) {}

    // MARK: - RtkParticipantsEventListener

    func onActiveParticipantsChanged(active: [RtkRemoteParticipant]) {
        refreshUnmutedParticipants()
    }

    func onActiveSpeakerChanged(participant: RtkRemoteParticipant?) {
        let id = participant.map { remote -> String in
            let custom = remote.customParticipantId
            return (custom?.isEmpty == false ? custom : nil) ?? remote.userId
        }
        IosRoomVoiceBridge.shared.onActiveSpeakerChanged(participantId: id)
    }

    func onAllParticipantsUpdated(allParticipants: [RtkParticipant]) {
        refreshUnmutedParticipants()
    }

    func onAudioUpdate(participant: RtkRemoteParticipant, isEnabled: Bool) {
        refreshUnmutedParticipants()
    }

    func onNewBroadcastMessage(type: String, payload: [String: Any]) {}

    func onParticipantJoin(participant: RtkRemoteParticipant) {
        refreshUnmutedParticipants()
    }

    func onParticipantLeave(participant: RtkRemoteParticipant) {
        refreshUnmutedParticipants()
    }

    func onParticipantPinned(participant: RtkRemoteParticipant) {}

    func onParticipantUnpinned(participant: RtkRemoteParticipant) {}

    func onScreenShareUpdate(participant: RtkRemoteParticipant, isEnabled: Bool) {}

    func onUpdate(participants: RtkParticipants) {
        refreshUnmutedParticipants()
    }

    func onVideoUpdate(participant: RtkRemoteParticipant, isEnabled: Bool) {}
}
