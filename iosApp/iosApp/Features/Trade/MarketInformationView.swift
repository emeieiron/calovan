import SharedLogic
import SwiftUI

struct MarketInformationView: View {
  let state: TradeUiState
  let quote: MarketQuote
  @Binding var showBook: Bool

  var body: some View {
    let isSpot = quote.market.kind == .spot

    VStack(alignment: .leading, spacing: 0) {
      Text("Market stats")
        .font(FlareTypography.labelLarge)
        .foregroundStyle(FlareColors.textSecondary)
        .textCase(.uppercase)
        .padding(.top, 16)

      if isSpot {
        DetailRow(
          label: "24h volume", value: MarketsRepositoryKt.formatCompact(value: quote.volume24h))
        DetailRow(label: "Base asset", value: quote.market.symbol)
        DetailRow(label: "Quote asset", value: quote.market.quoteAsset ?? "USDC")
      } else {
        DetailRow(
          label: "24h volume", value: MarketsRepositoryKt.formatCompact(value: quote.volume24h))
        DetailRow(
          label: "Open interest",
          value: MarketsRepositoryKt.formatCompact(value: quote.openInterest))
        DetailRow(
          label: "Funding rate",
          value: quote.fundingRateBps.map {
            "\(MarketsRepositoryKt.formatQuantity(value: $0.doubleValue / 100.0, decimals: 4))%"
          } ?? "—"
        )
        DetailRow(label: "Maximum leverage", value: "\(quote.market.maxLeverage)×")
      }

      Button {
        showBook.toggle()
      } label: {
        Text(showBook ? "Hide order book" : "Order book & recent trades")
          .font(FlareTypography.labelLarge)
          .foregroundStyle(FlareColors.positive)
          .frame(maxWidth: .infinity)
          .padding(.vertical, 12)
      }
      .buttonStyle(.flarePress)

      if showBook {
        let book = state.marketDetails.orderBook
        let bidText =
          book?.bestBid.flatMap(Double.init).map { MarketsRepositoryKt.formatPrice(value: $0) }
          ?? "—"
        let askText =
          book?.bestAsk.flatMap(Double.init).map { MarketsRepositoryKt.formatPrice(value: $0) }
          ?? "—"
        Text(
          (state.marketDetails.stale || book == nil)
            ? "Order book unavailable"
            : "Live order book · best bid \(bidText) · best ask \(askText)"
        )
        .font(FlareTypography.bodyMedium)
        .foregroundStyle(FlareColors.textSecondary)

        HStack(alignment: .top, spacing: 12) {
          orderBookColumn(title: "Bids", levels: Array((book?.bids ?? []).prefix(5)))
          orderBookColumn(title: "Asks", levels: Array((book?.asks ?? []).prefix(5)))
        }
        .padding(.top, 12)

        Text("Recent trades")
          .font(FlareTypography.labelMedium)
          .foregroundStyle(FlareColors.textPrimary)
          .padding(.top, 20)

        if state.marketDetails.recentTrades.isEmpty {
          Text("No recent trades")
            .font(FlareTypography.labelSmall)
            .foregroundStyle(FlareColors.textSecondary)
            .padding(.top, 8)
        } else {
          ForEach(Array(state.marketDetails.recentTrades.prefix(8).enumerated()), id: \.offset) {
            _, trade in
            HStack {
              Text(trade.isBuy ? "B · Buy" : "S · Sell")
                .font(FlareTypography.labelSmall)
                .foregroundStyle(trade.isBuy ? FlareColors.positive : FlareColors.negative)
                .frame(maxWidth: .infinity, alignment: .leading)
              Text(MarketsRepositoryKt.formatPrice(value: trade.price))
                .font(FlareTypography.labelSmall)
                .monospacedDigit()
                .frame(maxWidth: .infinity, alignment: .leading)
              Text(MarketsRepositoryKt.formatQuantity(value: trade.size, decimals: 4))
                .font(FlareTypography.labelSmall)
                .monospacedDigit()
                .foregroundStyle(FlareColors.textSecondary)
                .frame(maxWidth: .infinity, alignment: .leading)
            }
            .padding(.top, 7)
          }
        }
      }
    }
  }

  private func orderBookColumn(title: String, levels: [OrderBookLevel]) -> some View {
    VStack(alignment: .leading, spacing: 6) {
      Text(title)
        .font(FlareTypography.labelMedium)
        .foregroundStyle(FlareColors.textPrimary)
      HStack {
        Text("Price")
        Spacer()
        Text("Size")
      }
      .font(FlareTypography.labelSmall)
      .foregroundStyle(FlareColors.textSecondary)

      if levels.isEmpty {
        Text("—")
          .font(FlareTypography.labelSmall)
          .foregroundStyle(FlareColors.textSecondary)
      } else {
        ForEach(Array(levels.enumerated()), id: \.offset) { _, level in
          HStack {
            Text(Double(level.price).map { MarketsRepositoryKt.formatPrice(value: $0) } ?? "—")
            Spacer()
            Text(
              Double(level.size).map { MarketsRepositoryKt.formatQuantity(value: $0, decimals: 4) }
                ?? "—"
            )
            .foregroundStyle(FlareColors.textSecondary)
          }
          .font(FlareTypography.labelSmall)
          .monospacedDigit()
        }
      }
    }
    .frame(maxWidth: .infinity, alignment: .leading)
  }
}
