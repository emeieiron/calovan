import SharedLogic
import SwiftUI

/// Room recaps and the share cards for orders and setups.
extension TradeView {
  func roomRecapBannerView(recap: SessionRecap) -> some View {
    let dur = max(0, recap.durationSeconds?.int64Value ?? 0)
    let mins = dur / 60
    let secs = dur % 60
    let durText = mins > 0 ? "\(mins)m \(secs)s" : "\(secs)s"

    return HStack(spacing: 8) {
      Text("Room recap · \(recap.symbol) (\(durText))")
        .font(CalovanTypography.labelSmall)
        .foregroundStyle(CalovanColors.textPrimary)
        .lineLimit(1)
      Spacer()
      Button("Share") {
        let payload = buildRecapSharePayload(from: recap)
        var items: [Any] = ["\(recap.symbol) room recap · \(durText)"]
        if let img = renderRecapSnapshotImage(payload, symbol: recap.symbol) {
          items.insert(img, at: 0)
        }
        sharePayload = SharePayload(items: items)
        runtime.activeRoomController.dismissLastRoomRecap()
      }
      .font(CalovanTypography.labelSmall)
      .foregroundStyle(CalovanColors.positive)

      Button {
        runtime.activeRoomController.dismissLastRoomRecap()
      } label: {
        Image(systemName: "xmark")
          .font(.system(size: 12, weight: .semibold))
          .foregroundStyle(CalovanColors.textSecondary)
      }
      .buttonStyle(.calovanPress)
      .accessibilityLabel("Dismiss recap")
    }
    .padding(.horizontal, 12)
    .padding(.vertical, 8)
    .calovanGlass(in: Capsule())
    .padding(.top, 8)
  }

  func shareCommittedOrderRecap(state: TradeUiState, quote: MarketQuote) {
    let recap = state.lastCommittedRecap
    let est = state.orderEstimate(side: side)
    let entryVal = recap?.entryPrice?.doubleValue ?? est?.entryPrice ?? quote.markPrice
    let sideBadge =
      (side == .buy ? "LONG" : "SHORT") + (quote.market.kind != .spot ? " \(state.leverage)×" : "")

    var metrics: [(String, String)] = [("Entry", MarketsRepositoryKt.formatPrice(value: entryVal))]
    if let sizeLabel = recap?.sizeLabel, !sizeLabel.isEmpty {
      metrics.append(("Size", sizeLabel))
    }
    if let profit = est?.profit?.doubleValue {
      metrics.append(("Target", MarketsRepositoryKt.formatSignedBalance(value: profit)))
    }
    if let loss = est?.loss?.doubleValue {
      metrics.append(("Stop risk", MarketsRepositoryKt.formatSignedBalance(value: loss)))
    }

    let payload = RecapSharePayload(
      eyebrow: "CALOVAN EXECUTION",
      badge: sideBadge,
      isPositive: side == .buy,
      headline: MarketsRepositoryKt.formatPrice(value: entryVal),
      metrics: metrics,
      footer: state.room.map { "live.calovan.xyz/r/\($0.roomId)" } ?? "flare.mcxross.xyz"
    )
    var items: [Any] = [
      "\(quote.market.symbol) \(sideBadge) @ \(MarketsRepositoryKt.formatPrice(value: entryVal))"
    ]
    if let img = renderRecapSnapshotImage(payload, symbol: quote.market.symbol) {
      items.insert(img, at: 0)
    }
    sharePayload = SharePayload(items: items)
  }

  @MainActor
  func sharePositionSetup(
    setup: SyncedChartDrawingPositionSetup,
    state: TradeUiState,
    quote: MarketQuote,
    room: TradeRoomState
  ) {
    let entryText = MarketsRepositoryKt.formatPrice(value: setup.entryPrice)
    let targetText = MarketsRepositoryKt.formatPrice(value: setup.targetPrice)
    let stopText = MarketsRepositoryKt.formatPrice(value: setup.stopPrice)
    let rrLabel =
      setup.riskRewardRatio.map {
        "1 : \(MarketsRepositoryKt.formatQuantity(value: $0.doubleValue, decimals: 2))"
      } ?? "—"
    let creator =
      room.participants.first(where: { $0.id == setup.authorId })?.displayName
      ?? room.selfDisplayName
    let sideWord = setup.isLong ? "LONG" : "SHORT"
    let text =
      "\(quote.market.symbol) \(sideWord) setup · Entry \(entryText) · Target \(targetText) · Stop \(stopText) (R:R \(rrLabel))"

    var items: [Any] = [text]
    if let image = renderSetupSnapshotImage(
      symbol: quote.market.symbol,
      isLong: setup.isLong,
      entryPrice: entryText,
      targetPrice: targetText,
      stopPrice: stopText,
      rrLabel: rrLabel,
      creatorName: creator,
      roomCode: room.roomId
    ) {
      items.insert(image, at: 0)
    }
    sharePayload = SharePayload(items: items)
  }
}
