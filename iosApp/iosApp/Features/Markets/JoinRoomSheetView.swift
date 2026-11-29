import SharedLogic
import SwiftUI

struct JoinRoomSheetView: View {
  let joining: Bool
  let error: String?
  let onJoin: (String) -> Void
  let onClearError: () -> Void
  let onDismiss: () -> Void

  @State private var inviteInput = ""

  private var parsedInvite: RoomInvite? {
    TradeRoomInviteKt.parseRoomInvite(raw: inviteInput)
  }

  var body: some View {
    FlareSheetContainer(title: "Join live room") {
      VStack(alignment: .leading, spacing: 0) {
        Text("Enter a room code or paste an invite link.")
          .font(FlareTypography.bodyMedium)
          .foregroundStyle(FlareColors.textSecondary)

        if let error {
          ActionNoticeView(message: error, tone: .alert)
            .padding(.top, 14)
        }

        FlareTextField(
          text: Binding(
            get: { inviteInput },
            set: { value in
              inviteInput = value
              if error != nil {
                onClearError()
              }
            }
          ),
          placeholder: "Room code or invite link",
          enabled: !joining
        )
        .padding(.top, 18)

        FlareButton(
          text: "Join room",
          action: {
            if parsedInvite != nil {
              onJoin(inviteInput)
            }
          },
          enabled: parsedInvite != nil && !joining,
          working: joining
        )
        .padding(.top, 16)
      }
    }
    .interactiveDismissDisabled(joining)
  }
}
