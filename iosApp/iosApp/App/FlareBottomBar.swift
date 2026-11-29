import SharedLogic
import SwiftUI

struct FlareBottomBarView: View {
  let selectedTab: FlareTab
  let onSelectTab: (FlareTab) -> Void

  var body: some View {
    HStack(spacing: 0) {
      ForEach(FlareTab.allCases, id: \.self) { tab in
        let isSelected = tab == selectedTab
        Button {
          onSelectTab(tab)
        } label: {
          VStack(spacing: 5) {
            Image(systemName: isSelected ? tab.selectedSystemImage : tab.systemImage)
              .font(.system(size: 19, weight: isSelected ? .semibold : .regular))
              .frame(height: 22)
            Text(tab.title)
              .font(FlareTypography.labelSmall)
          }
          .foregroundStyle(isSelected ? FlareColors.textPrimary : FlareColors.textTertiary)
          .frame(maxWidth: .infinity)
          .frame(minHeight: 52)
          .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
      }
    }
    .frame(height: 64)
    .background(FlareColors.canvas)
    .animation(.easeOut(duration: 0.18), value: selectedTab)
  }
}

struct FloatingActiveRoomPillView: View {
  let room: TradeRoomState
  let onToggleMic: () -> Void
  let onClick: () -> Void

  var body: some View {
    HStack(spacing: 8) {
      Button(action: onClick) {
        HStack(spacing: 8) {
          Circle()
            .fill(room.connected ? FlareColors.positive : FlareColors.warning)
            .frame(width: 7, height: 7)
          let label = room.marketSymbol ?? room.marketId ?? "Room"
          let count = max(1, room.participants.count)
          Text("\(label) · Live (\(count))")
            .font(FlareTypography.labelMedium)
            .foregroundStyle(FlareColors.textPrimary)
            .lineLimit(1)
        }
      }
      .buttonStyle(.plain)

      Button(action: onToggleMic) {
        Image(systemName: room.micMuted ? "mic.slash.fill" : "mic.fill")
          .font(.system(size: 13, weight: .semibold))
          .foregroundStyle(room.micMuted ? FlareColors.textPrimary : Color.black)
          .frame(width: 30, height: 30)
          .background(room.micMuted ? FlareColors.elevated : FlareColors.positive)
          .clipShape(Circle())
      }
      .buttonStyle(.plain)
      .accessibilityLabel(room.micMuted ? "Unmute microphone" : "Mute microphone")
    }
    .frame(height: 42)
    .padding(.leading, 12)
    .padding(.trailing, 6)
    .background(FlareColors.surface.opacity(0.96))
    .clipShape(Capsule())
    .overlay(Capsule().stroke(FlareColors.borderDefault, lineWidth: 1))
  }
}
