import SharedLogic
import SwiftUI
import UIKit

struct TradeRoomSheetView: View {
  let room: TradeRoomState?
  let activeRoomElsewhere: TradeRoomState?
  let marketSymbol: String
  let isSpot: Bool
  let isGuestMode: Bool
  let roomBaseUrl: String
  let currentVenueId: String
  let roomBusy: Bool
  let roomError: String?
  let onStartRoom: () -> Void
  let onJoinRoom: (String) -> Void
  let onLeaveRoom: () -> Void
  let onEndRoomForEveryone: () -> Void
  let onReturnToActiveRoom: (TradeRoomState) -> Void
  let onMoveRoomHere: () -> Void
  let onSetPresenter: (String) -> Void
  let onFollowPresenter: () -> Void
  let onSetHostOnlyDraw: (Bool) -> Void
  let onSetRoomLocked: (Bool) -> Void
  let onClearDrawings: () -> Void
  let onMuteParticipant: (String) -> Void
  let onKickParticipant: (String) -> Void
  let onUpdateDisplayName: (String) -> Void
  let onSetSharePosition: (BooleanLiteralType) -> Void
  let onSetHidePositionSize: (BooleanLiteralType) -> Void
  let onSelectAudioDevice: (String) -> Void
  let onShareInvite: (SharePayload) -> Void
  let onClearError: () -> Void
  let onDismiss: () -> Void

  @State private var inviteInput = ""
  @State private var aliasDraft = ""
  @State private var copied = false

  var body: some View {
    Group {
      if let room {
        connectedRoomContent(room: room)
      } else {
        VStack(alignment: .leading, spacing: FlareSpacing.lg) {
          Text("Live room")
            .font(FlareTypography.titleLarge)
            .foregroundStyle(FlareColors.textPrimary)

          if let other = activeRoomElsewhere {
            activeElsewhereContent(other: other)
          } else {
            startOrJoinContent
          }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(.horizontal, FlareSpacing.xxl)
        .padding(.top, 28)
        .padding(.bottom, 28)
        .background(FlareColors.surface)
      }
    }
    .presentationDragIndicator(.visible)
    .presentationBackground(FlareColors.surface)
    .interactiveDismissDisabled(roomBusy)
    .onAppear {
      aliasDraft = room?.selfDisplayName ?? ""
    }
    .onChange(of: room?.roomId) { _, _ in
      aliasDraft = room?.selfDisplayName ?? ""
      copied = false
    }
    .onChange(of: room?.selfDisplayName) { _, newValue in
      aliasDraft = newValue ?? ""
    }
  }

  @ViewBuilder
  private func activeElsewhereContent(other: TradeRoomState) -> some View {
    let otherSymbol = other.marketSymbol ?? other.marketId ?? "other"
    VStack(alignment: .leading, spacing: 0) {
      Text("You’re currently in a live \(otherSymbol) room (\(other.roomId)).")
        .font(FlareTypography.bodyMedium)
        .foregroundStyle(FlareColors.textSecondary)

      FlareButton(
        text: "Return to \(otherSymbol) room",
        action: {
          onReturnToActiveRoom(other)
        }
      )
      .padding(.top, 18)

      if other.isHost {
        FlareButton(
          text: "Move room to \(marketSymbol)",
          action: onMoveRoomHere,
          style: .outline
        )
        .padding(.top, 10)
      }

      FlareButton(
        text: "Leave \(otherSymbol) room",
        action: onLeaveRoom,
        style: .destructive
      )
      .padding(.top, 10)
    }
  }

  private var startOrJoinContent: some View {
    let parsedInvite = TradeRoomInviteKt.parseRoomInvite(raw: inviteInput)

    return VStack(alignment: .leading, spacing: 0) {
      Text(
        isSpot
          ? "Annotate \(marketSymbol) together and talk live."
          : "Annotate \(marketSymbol) together, sync open positions, and talk live."
      )
      .font(FlareTypography.bodyMedium)
      .foregroundStyle(FlareColors.textSecondary)

      if let roomError {
        ActionNoticeView(message: roomError, tone: .alert)
          .padding(.top, 14)
      }

      FlareButton(
        text: "Start \(marketSymbol) room",
        action: onStartRoom,
        enabled: !roomBusy,
        working: roomBusy
      )
      .padding(.top, 20)

      HStack(spacing: 12) {
        Rectangle().fill(FlareColors.borderSubtle).frame(height: 1)
        Text("or join")
          .font(FlareTypography.labelSmall)
          .foregroundStyle(FlareColors.textTertiary)
        Rectangle().fill(FlareColors.borderSubtle).frame(height: 1)
      }
      .padding(.vertical, 18)

      FlareTextField(
        text: Binding(
          get: { inviteInput },
          set: { next in
            inviteInput = next
            if roomError != nil { onClearError() }
          }
        ),
        placeholder: "Room code or invite link",
        enabled: !roomBusy
      )

      FlareButton(
        text: "Join room",
        action: {
          if parsedInvite != nil {
            onJoinRoom(inviteInput)
          }
        },
        style: .outline,
        enabled: parsedInvite != nil && !roomBusy,
        working: roomBusy
      )
      .padding(.top, 12)
    }
  }

  @ViewBuilder
  private func connectedRoomContent(room: TradeRoomState) -> some View {
    let inviteUrl = TradeRoomInviteKt.formatRoomInviteUrl(
      roomId: room.roomId, baseUrl: roomBaseUrl, venueId: currentVenueId)
    let count = max(1, room.participants.count)
    let peopleLabel = count == 1 ? "1 trader" : "\(count) traders"
    let lockTag = room.locked ? " · Locked" : ""

    VStack(alignment: .leading, spacing: 0) {
      VStack(alignment: .leading, spacing: 6) {
        Text("Live room")
          .font(FlareTypography.titleLarge)
          .foregroundStyle(FlareColors.textPrimary)

        HStack(spacing: 8) {
          RoomLiveDotView(connected: room.connected)
          Text(room.connected ? "Connected · \(peopleLabel)\(lockTag)" : "Reconnecting…")
            .font(FlareTypography.bodyMedium)
            .foregroundStyle(FlareColors.textSecondary)
        }
      }
      .frame(maxWidth: .infinity, alignment: .leading)
      .padding(.horizontal, FlareSpacing.xxl)
      .padding(.top, 28)
      .padding(.bottom, 16)

      ScrollView(showsIndicators: false) {
        VStack(alignment: .leading, spacing: 0) {
          roomCodeCard(room: room, inviteUrl: inviteUrl)

          presenterSection(room: room)
            .padding(.top, 12)

          privacyAndNameSection(room: room)
            .padding(.top, 22)

          if room.isHost {
            hostControlsSection(room: room)
              .padding(.top, 22)
          }

          if room.audioDevices.count > 1 {
            audioDevicesSection(room: room)
              .padding(.top, 22)
          }

          if !room.participants.isEmpty {
            participantsSection(room: room)
              .padding(.top, 22)
          }

          if let voiceError = room.voiceError {
            ActionNoticeView(message: voiceError, tone: .alert)
              .padding(.top, 16)
          }

          if room.isHost {
            FlareButton(
              text: "Leave room",
              action: {
                onLeaveRoom()
                onDismiss()
              }, style: .outline
            )
            .padding(.top, 24)

            FlareButton(
              text: "End room for everyone",
              action: {
                onEndRoomForEveryone()
                onDismiss()
              }, style: .destructive
            )
            .padding(.top, 10)
          } else {
            FlareButton(
              text: "Leave room",
              action: {
                onLeaveRoom()
                onDismiss()
              }, style: .destructive
            )
            .padding(.top, 24)
          }
        }
        .padding(.horizontal, FlareSpacing.xxl)
        .padding(.top, 2)
        .padding(.bottom, 32)
      }
    }
    .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
    .background(FlareColors.surface)
    .task(id: copied) {
      guard copied else { return }
      try? await Task.sleep(for: .seconds(2))
      if !Task.isCancelled { copied = false }
    }
  }

  private func roomCodeCard(room: TradeRoomState, inviteUrl: String) -> some View {
    VStack(alignment: .leading, spacing: 8) {
      HStack {
        VStack(alignment: .leading, spacing: 2) {
          Text("Room code")
            .font(FlareTypography.labelSmall)
            .foregroundStyle(FlareColors.textTertiary)
          Text(room.roomId)
            .font(FlareTypography.titleLarge.weight(.semibold))
            .monospacedDigit()
            .foregroundStyle(FlareColors.textPrimary)
        }
        Spacer()

        HStack(spacing: 12) {
          Button {
            UIPasteboard.general.string = inviteUrl
            FlareHaptics.selection()
            copied = true
          } label: {
            Label(copied ? "Copied" : "Copy", systemImage: copied ? "checkmark" : "doc.on.doc")
              .font(FlareTypography.labelMedium)
              .foregroundStyle(FlareColors.positive)
          }
          .buttonStyle(.flarePress)

          Button {
            let text = "Trade \(marketSymbol) with me on Flare (room \(room.roomId)): \(inviteUrl)"
            onShareInvite(SharePayload(items: [text]))
          } label: {
            Label("Share", systemImage: "square.and.arrow.up")
              .font(FlareTypography.labelMedium)
              .foregroundStyle(FlareColors.positive)
          }
          .buttonStyle(.flarePress)
        }
      }

      Text(inviteUrl)
        .font(FlareTypography.bodySmall)
        .foregroundStyle(FlareColors.textTertiary)
        .lineLimit(1)
        .truncationMode(.middle)
    }
    .padding(.horizontal, 16)
    .padding(.vertical, 14)
    .background(FlareColors.elevated)
    .clipShape(RoundedRectangle(cornerRadius: 16, style: .continuous))
    .overlay(
      RoundedRectangle(cornerRadius: 16, style: .continuous)
        .stroke(FlareColors.borderSubtle, lineWidth: 1)
    )
  }

  private func presenterSection(room: TradeRoomState) -> some View {
    let presenter = room.participants.first(where: { $0.id == room.presenterId })
    let label =
      room.isPresenter
      ? "You are presenting"
      : "\(participantDisplayLabel(presenter, fallbackId: room.presenterId)) presenting"

    return HStack(spacing: 10) {
      Image(systemName: "person.wave.2")
        .font(.system(size: 13, weight: .medium))
        .foregroundStyle(room.isPresenter ? FlareColors.positive : FlareColors.textSecondary)

      Text(label)
        .font(FlareTypography.bodySmall)
        .foregroundStyle(FlareColors.textSecondary)

      Spacer()

      HStack(spacing: 12) {
        if !room.isPresenter && !room.followingPresenter {
          Button("Follow", action: onFollowPresenter)
            .font(FlareTypography.labelMedium)
            .foregroundStyle(FlareColors.positive)
        }
        if !room.isPresenter && (room.isHost || !room.hostOnlyDraw) {
          Button("Present") {
            onSetPresenter(room.participantId)
          }
          .font(FlareTypography.labelMedium)
          .foregroundStyle(FlareColors.positive)
        }
      }
    }
    .padding(.horizontal, 14)
    .padding(.vertical, 10)
    .background(FlareColors.elevated)
    .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
    .overlay(
      RoundedRectangle(cornerRadius: 12, style: .continuous)
        .stroke(FlareColors.borderSubtle, lineWidth: 1)
    )
  }

  private func privacyAndNameSection(room: TradeRoomState) -> some View {
    let trimmedDraft = aliasDraft.trimmingCharacters(in: .whitespacesAndNewlines)
    let currentName = room.selfDisplayName ?? ""

    return VStack(alignment: .leading, spacing: 10) {
      Text("Your name & privacy")
        .font(FlareTypography.labelSmall)
        .foregroundStyle(FlareColors.textTertiary)

      HStack(spacing: 8) {
        FlareTextField(
          text: Binding(
            get: { aliasDraft },
            set: { aliasDraft = String($0.prefix(32)) }
          ),
          placeholder: "Display name (optional)"
        )

        if trimmedDraft != currentName {
          Button("Save") {
            onUpdateDisplayName(aliasDraft)
          }
          .font(FlareTypography.labelMedium)
          .foregroundStyle(FlareColors.positive)
        }
      }

      if !isSpot && !isGuestMode {
        VStack(spacing: 2) {
          roomSwitchRow(
            title: "Share my position",
            isOn: Binding(
              get: { room.sharePosition },
              set: { onSetSharePosition($0) }
            )
          )
          if room.sharePosition {
            roomSwitchRow(
              title: "Hide position size",
              isOn: Binding(
                get: { room.hidePositionSize },
                set: { onSetHidePositionSize($0) }
              )
            )
          }
        }
        .padding(.top, 2)
      }
    }
  }

  private func hostControlsSection(room: TradeRoomState) -> some View {
    VStack(alignment: .leading, spacing: 8) {
      Text("Host controls")
        .font(FlareTypography.labelSmall)
        .foregroundStyle(FlareColors.textTertiary)

      VStack(spacing: 2) {
        roomSwitchRow(
          title: "Host-only drawing",
          isOn: Binding(
            get: { room.hostOnlyDraw },
            set: { onSetHostOnlyDraw($0) }
          )
        )
        roomSwitchRow(
          title: "Lock room",
          isOn: Binding(
            get: { room.locked },
            set: { onSetRoomLocked($0) }
          )
        )
      }

      if !room.drawings.isEmpty {
        FlareButton(
          text: "Clear all drawings (\(room.drawings.count))",
          action: onClearDrawings,
          style: .outline
        )
        .padding(.top, 8)
      }
    }
  }

  private func roomSwitchRow(title: String, isOn: Binding<Bool>) -> some View {
    Toggle(isOn: isOn) {
      Text(title)
        .font(FlareTypography.bodyMedium)
        .foregroundStyle(FlareColors.textPrimary)
    }
    .tint(FlareColors.positive)
    .padding(.vertical, 4)
  }

  private func audioDevicesSection(room: TradeRoomState) -> some View {
    VStack(alignment: .leading, spacing: 10) {
      Text("Audio output")
        .font(FlareTypography.labelSmall)
        .foregroundStyle(FlareColors.textTertiary)

      ScrollView(.horizontal, showsIndicators: false) {
        HStack(spacing: 8) {
          ForEach(room.audioDevices, id: \.id) { device in
            let selected = device.id == room.selectedAudioDeviceId
            Button {
              onSelectAudioDevice(device.id)
            } label: {
              Text(device.label)
                .font(FlareTypography.labelMedium)
                .foregroundStyle(selected ? FlareColors.textPrimary : FlareColors.textSecondary)
                .padding(.horizontal, 14)
                .padding(.vertical, 8)
                .background(selected ? FlareColors.elevated : FlareColors.surface)
                .clipShape(Capsule())
                .overlay(
                  Capsule().stroke(
                    selected ? FlareColors.positive : FlareColors.borderDefault,
                    lineWidth: 1
                  )
                )
            }
            .buttonStyle(.flarePress)
          }
        }
        .padding(.horizontal, 1)
        .padding(.vertical, 2)
      }
    }
  }

  private func participantsSection(room: TradeRoomState) -> some View {
    VStack(alignment: .leading, spacing: 12) {
      Text("In room")
        .font(FlareTypography.labelSmall)
        .foregroundStyle(FlareColors.textTertiary)

      ForEach(Array(room.participants.prefix(12)), id: \.id) { participant in
        participantRow(room: room, participant: participant)
      }
    }
  }

  private func participantRow(room: TradeRoomState, participant: RoomParticipant) -> some View {
    let isSelf = participant.id == room.participantId
    let isParticipantHost = participant.isHost || participant.id == room.ownerId
    let isPresenting = participant.id == room.presenterId
    let isUnmuted = isSelf ? !room.micMuted : room.unmutedParticipantIds.contains(participant.id)
    let isSpeaking = participant.id == room.activeSpeakerId
    let baseName = participantDisplayLabel(participant, fallbackId: participant.id)
    let venueTag: String? = {
      guard !isSelf,
        let venue = participant.venue,
        !venue.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty,
        venue.caseInsensitiveCompare(currentVenueId) != .orderedSame
      else { return nil }
      return venue.prefix(1).uppercased() + venue.dropFirst()
    }()
    let tags = [
      isSelf ? "You" : nil,
      isParticipantHost ? "Host" : nil,
      isPresenting ? "Presenting" : nil,
      venueTag,
    ].compactMap { $0 }.joined(separator: " · ")
    let fullLabel = tags.isEmpty ? baseName : "\(baseName) (\(tags))"

    return HStack(spacing: 10) {
      RoomAvatarView(
        participant: participant,
        size: 26,
        ringColor: FlareColors.canvas,
        speaking: isSpeaking
      )

      Text(fullLabel)
        .font(FlareTypography.bodyMedium)
        .foregroundStyle(FlareColors.textPrimary)
        .lineLimit(1)

      Spacer(minLength: 4)

      Image(systemName: isUnmuted ? "mic.fill" : "mic.slash.fill")
        .font(.system(size: 14))
        .foregroundStyle(isUnmuted ? FlareColors.positive : FlareColors.textTertiary)
        .accessibilityLabel(isUnmuted ? "Mic active" : "Muted")

      if room.isHost && !isSelf {
        if !isPresenting {
          Button("Present") {
            onSetPresenter(participant.id)
          }
          .font(FlareTypography.labelSmall)
          .foregroundStyle(FlareColors.positive)
        }
        if isUnmuted {
          Button {
            onMuteParticipant(participant.id)
          } label: {
            Image(systemName: "mic.slash")
              .font(.system(size: 14))
              .foregroundStyle(FlareColors.textSecondary)
              .frame(width: 32, height: 32)
          }
          .buttonStyle(.flarePress)
          .accessibilityLabel("Mute participant")
        }
        Button {
          onKickParticipant(participant.id)
        } label: {
          Image(systemName: "xmark")
            .font(.system(size: 13, weight: .semibold))
            .foregroundStyle(FlareColors.negative)
            .frame(width: 32, height: 32)
        }
        .buttonStyle(.flarePress)
        .accessibilityLabel("Remove participant")
      }
    }
  }

  private func participantDisplayLabel(_ participant: RoomParticipant?, fallbackId: String)
    -> String
  {
    if let custom = participant?.displayName?.trimmingCharacters(in: .whitespacesAndNewlines),
      !custom.isEmpty
    {
      return custom
    }
    let raw = participant?.id ?? fallbackId
    let id = String(
      raw.split(separator: ":", maxSplits: 1, omittingEmptySubsequences: false).first
        ?? Substring(raw))
    if id.count <= 14 { return id }
    return "\(id.prefix(6))…\(id.suffix(4))"
  }
}
