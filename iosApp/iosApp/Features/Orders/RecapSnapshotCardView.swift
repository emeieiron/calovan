import SharedLogic
import SwiftUI
import UIKit

struct RecapSharePayload {
  let eyebrow: String
  let badge: String
  let isPositive: Bool
  let headline: String
  let metrics: [(String, String)]
  let footer: String
}

func buildRecapSharePayload(from recap: SessionRecap) -> RecapSharePayload {
  if recap.kind == "ROOM" {
    let dur = recap.durationSeconds?.int64Value ?? 0
    let mins = dur / 60
    let secs = dur % 60
    let durText = mins > 0 ? "\(mins)m \(secs)s" : "\(secs)s"
    let roomBadge = recap.roomCode.map { "ROOM \($0)" } ?? "ROOM"
    return RecapSharePayload(
      eyebrow: "CALOVAN ROOM RECAP",
      badge: roomBadge.trimmingCharacters(in: .whitespacesAndNewlines),
      isPositive: true,
      headline: durText,
      metrics: [
        ("Participants", "\(recap.participantCount?.intValue ?? 1)"),
        ("Drawings", "\(recap.drawingCount?.intValue ?? 0)"),
        ("Market", recap.symbol),
      ],
      footer: recap.roomCode.map { "live.calovan.xyz/r/\($0)" } ?? "live.calovan.xyz"
    )
  }

  let side = recap.side ?? "LONG"
  let badge: String = {
    if let lev = recap.leverage?.intValue, lev > 1 {
      return "\(side) \(lev)×"
    }
    return side
  }()
  let pnl = recap.pnlUsd?.doubleValue
  let isPos = (pnl ?? 0) >= 0
  let entryPrice = recap.entryPrice?.doubleValue
  let headline: String = {
    if let pnl { return MarketsRepositoryKt.formatSignedBalance(value: pnl) }
    if let entryPrice { return MarketsRepositoryKt.formatPrice(value: entryPrice) }
    return recap.symbol
  }()

  var metrics: [(String, String)] = []
  if let entryPrice {
    metrics.append(("Entry", MarketsRepositoryKt.formatPrice(value: entryPrice)))
  }
  if let exitPrice = recap.exitPrice?.doubleValue {
    metrics.append(("Exit", MarketsRepositoryKt.formatPrice(value: exitPrice)))
  }
  if let roe = recap.roePercent?.doubleValue {
    let sign = roe >= 0 ? "+" : "−"
    metrics.append(("ROE", "\(sign)\(MarketsRepositoryKt.formatPercent(value: roe))"))
  }
  if let sizeLabel = recap.sizeLabel,
    !sizeLabel.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
  {
    metrics.append(("Size", sizeLabel))
  }

  return RecapSharePayload(
    eyebrow: pnl != nil ? "CALOVAN TRADE RECAP" : "CALOVAN EXECUTION",
    badge: badge,
    isPositive: isPos,
    headline: headline,
    metrics: metrics,
    footer: recap.roomCode.map { "live.calovan.xyz/r/\($0)" } ?? "flare.mcxross.xyz"
  )
}

struct RecapSnapshotCardView: View {
  let symbol: String
  let payload: RecapSharePayload

  private var accent: Color {
    payload.isPositive ? Color(hex: 0x22C55E) : Color(hex: 0xEF4444)
  }

  private var muted: Color { Color(hex: 0x8B95A7) }

  var body: some View {
    ZStack(alignment: .topLeading) {
      Color(hex: 0x0B0D12)

      RoundedRectangle(cornerRadius: 40, style: .continuous)
        .fill(Color(hex: 0x11151E))
        .overlay(
          RoundedRectangle(cornerRadius: 40, style: .continuous)
            .stroke(Color(hex: 0x242B38), lineWidth: 2.5)
        )
        .padding(56)

      VStack(alignment: .leading, spacing: 0) {
        Text(payload.eyebrow.uppercased())
          .font(.system(size: 30, weight: .bold, design: .monospaced))
          .foregroundStyle(muted)
          .padding(.top, 122)

        Text(symbol)
          .font(.system(size: 74, weight: .bold))
          .foregroundStyle(.white)
          .padding(.top, 28)

        Text(payload.badge)
          .font(.system(size: 30, weight: .bold))
          .foregroundStyle(accent)
          .padding(.horizontal, 28)
          .padding(.vertical, 16)
          .background(accent.opacity(0.16))
          .clipShape(RoundedRectangle(cornerRadius: CalovanRadius.lg, style: .continuous))
          .padding(.top, 26)

        Text(payload.headline)
          .font(.system(size: 72, weight: .bold, design: .monospaced))
          .foregroundStyle(accent)
          .padding(.top, 46)

        VStack(spacing: 22) {
          ForEach(Array(payload.metrics.prefix(4).enumerated()), id: \.offset) { _, metric in
            VStack(alignment: .leading, spacing: 10) {
              Text(metric.0.uppercased())
                .font(.system(size: 26, weight: .regular))
                .foregroundStyle(muted)
              Text(metric.1)
                .font(.system(size: 44, weight: .bold, design: .monospaced))
                .foregroundStyle(.white)
            }
            .frame(maxWidth: .infinity, minHeight: 142, alignment: .leading)
            .padding(.horizontal, 40)
            .background(Color(hex: 0x171C27))
            .clipShape(RoundedRectangle(cornerRadius: 26, style: .continuous))
          }
        }
        .padding(.top, 48)

        Spacer()

        Text(payload.footer.isEmpty ? "flare.mcxross.xyz" : payload.footer)
          .font(.system(size: 26, weight: .regular, design: .monospaced))
          .foregroundStyle(muted)
          .padding(.bottom, 102)
      }
      .padding(.horizontal, 116)
    }
    .frame(width: 1080, height: 1350)
  }
}

@MainActor
func renderRecapSnapshotImage(_ payload: RecapSharePayload, symbol: String) -> UIImage? {
  let renderer = ImageRenderer(content: RecapSnapshotCardView(symbol: symbol, payload: payload))
  renderer.scale = 1.0
  return renderer.uiImage
}
