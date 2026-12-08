import SwiftUI
import UIKit

struct SetupSnapshotCardView: View {
  let symbol: String
  let isLong: Bool
  let entryPrice: String
  let targetPrice: String
  let stopPrice: String
  let rrLabel: String
  let creatorName: String?
  let roomCode: String?

  private var accentColor: Color {
    isLong ? Color(hex: 0x22C55E) : Color(hex: 0xEF4444)
  }

  private var footerText: String {
    var parts: [String] = []
    if let creatorName, !creatorName.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
      parts.append(creatorName)
    }
    if let roomCode, !roomCode.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
      parts.append("live.mcxross.xyz/r/\(roomCode)")
    } else {
      parts.append("live.mcxross.xyz")
    }
    return parts.joined(separator: "  ·  ")
  }

  var body: some View {
    ZStack {
      Color(hex: 0x0B0D12)

      RoundedRectangle(cornerRadius: 40, style: .continuous)
        .fill(Color(hex: 0x11151E))
        .overlay(
          RoundedRectangle(cornerRadius: 40, style: .continuous)
            .stroke(Color(hex: 0x242B38), lineWidth: 2.5)
        )
        .padding(56)

      VStack(alignment: .leading, spacing: 0) {
        Text("CALOVAN LIVE ROOM")
          .font(.system(size: 30, weight: .bold, design: .monospaced))
          .foregroundStyle(Color(hex: 0x8B95A7))

        Text(symbol)
          .font(.system(size: 78, weight: .bold))
          .foregroundStyle(.white)
          .padding(.top, 28)

        Text(isLong ? "LONG SETUP" : "SHORT SETUP")
          .font(.system(size: 32, weight: .bold))
          .foregroundStyle(accentColor)
          .padding(.horizontal, 26)
          .padding(.vertical, 16)
          .background(accentColor.opacity(0.16))
          .clipShape(RoundedRectangle(cornerRadius: CalovanRadius.lg, style: .continuous))
          .padding(.top, 22)

        VStack(spacing: 28) {
          metricRow(label: "ENTRY", value: entryPrice, tint: .white)
          metricRow(label: "TARGET", value: targetPrice, tint: Color(hex: 0x22C55E))
          metricRow(label: "STOP", value: stopPrice, tint: Color(hex: 0xEF4444))
        }
        .padding(.top, 56)

        HStack {
          Text("RISK : REWARD   \(rrLabel)")
            .font(.system(size: 38, weight: .bold, design: .monospaced))
            .foregroundStyle(Color(hex: 0xD1FAE5))
          Spacer()
        }
        .padding(.horizontal, 40)
        .frame(height: 116)
        .background(Color(hex: 0x22C55E).opacity(0.10))
        .clipShape(RoundedRectangle(cornerRadius: CalovanRadius.xl, style: .continuous))
        .padding(.top, 26)

        Spacer()

        Text(footerText)
          .font(.system(size: 28, weight: .regular, design: .monospaced))
          .foregroundStyle(Color(hex: 0x6B7280))
          .lineLimit(1)
      }
      .padding(116)
    }
    .frame(width: 1080, height: 1350)
  }

  private func metricRow(label: String, value: String, tint: Color) -> some View {
    VStack(alignment: .leading, spacing: 14) {
      Text(label)
        .font(.system(size: 30, weight: .regular))
        .foregroundStyle(Color(hex: 0x8B95A7))
      Text(value)
        .font(.system(size: 54, weight: .bold, design: .monospaced))
        .foregroundStyle(tint)
    }
    .frame(maxWidth: .infinity, alignment: .leading)
    .padding(.horizontal, 40)
    .frame(height: 168)
    .background(Color(hex: 0x171C27))
    .clipShape(RoundedRectangle(cornerRadius: 28, style: .continuous))
  }
}

@MainActor
func renderSetupSnapshotImage(
  symbol: String,
  isLong: Bool,
  entryPrice: String,
  targetPrice: String,
  stopPrice: String,
  rrLabel: String,
  creatorName: String?,
  roomCode: String?
) -> UIImage? {
  let renderer = ImageRenderer(
    content: SetupSnapshotCardView(
      symbol: symbol,
      isLong: isLong,
      entryPrice: entryPrice,
      targetPrice: targetPrice,
      stopPrice: stopPrice,
      rrLabel: rrLabel,
      creatorName: creatorName,
      roomCode: roomCode
    )
  )
  renderer.scale = 1.0
  renderer.proposedSize = ProposedViewSize(width: 1080, height: 1350)
  return renderer.uiImage
}
