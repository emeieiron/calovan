import SharedLogic
import SwiftUI

struct MarketSectionHeaderView: View {
  let title: String
  let showPriceLabel: Bool
  var subdued: Bool = false

  var body: some View {
    HStack(alignment: .bottom) {
      Text(title)
        .font(subdued ? FlareTypography.labelMedium : FlareTypography.titleMedium)
        .foregroundStyle(subdued ? FlareColors.textSecondary : FlareColors.textPrimary)
      Spacer()
      if showPriceLabel {
        Text("Price / 24h")
          .font(FlareTypography.bodySmall)
          .foregroundStyle(FlareColors.textSecondary)
      }
    }
    .padding(.top, 8)
    .padding(.bottom, 12)
  }
}

struct MarketQuoteRowView: View {
  let quote: MarketQuote
  let asset: AssetMetadata?
  /// Off on a page that is all one kind, where a SPOT badge on every row says nothing.
  var showsKindBadge = true
  var showsKind = true
  /// The star as the person last set it, when that is ahead of the saved state.
  var favorite: Bool? = nil
  let onToggleFavorite: (String) -> Void
  let onMarketClick: (String) -> Void
  var onMarketLongPress: ((String) -> Void)? = nil

  var body: some View {
    let address = quote.market.id
    MarketListRowView(
      asset: AssetIdentityKt.resolveMarketIdentity(market: quote.market, metadata: asset),
      price: MarketsRepositoryKt.formatPrice(value: quote.markPrice),
      delta: MarketsRepositoryKt.formatPercent(value: quote.changePercent24h),
      positive: quote.changePercent24h >= 0,
      favorite: favorite ?? quote.favorite,
      badgeText: showsKindBadge && quote.market.kind == .spot ? "SPOT" : nil,
      showsKind: showsKind,
      onClick: { onMarketClick(address) },
      onFavorite: { onToggleFavorite(address) },
      onLongPress: onMarketLongPress.map { handler in { handler(address) } }
    )
  }
}

struct PredictionEventRowView: View {
  let event: PredictionEvent
  /// Off once the list is filtered to one category, where every row would repeat it.
  var showsCategory = true
  let onPredictionClick: (_ eventId: String, _ marketId: String?) -> Void

  var body: some View {
    let primary = event.primaryMarket
    Button {
      onPredictionClick(event.eventId, primary?.marketId)
    } label: {
      HStack(spacing: 12) {
        VStack(alignment: .leading, spacing: 4) {
          HStack(spacing: 6) {
            if event.isLive {
              Circle()
                .fill(FlareColors.positive)
                .frame(width: 6, height: 6)
            }
            if showsCategory {
              Text(event.category.label)
                .font(FlareTypography.labelSmall)
                .foregroundStyle(FlareColors.textSecondary)
            }
            if event.volumeUsd > 0 {
              Text(
                "\(showsCategory ? "· " : "")Vol \(PredictionModelsKt.formatCompactUsd(amount: event.volumeUsd))"
              )
              .font(FlareTypography.labelSmall)
              .foregroundStyle(FlareColors.textTertiary)
            }
          }

          Text(event.title)
            .font(FlareTypography.titleSmall)
            .foregroundStyle(FlareColors.textPrimary)
            .lineLimit(2)
            .multilineTextAlignment(.leading)

          if let primary, event.markets.count > 1 {
            Text("\(event.markets.count) outcomes · Lead: \(primary.outcomeLabel ?? primary.title)")
              .font(FlareTypography.bodySmall)
              .foregroundStyle(FlareColors.textSecondary)
              .lineLimit(1)
          }
        }
        Spacer(minLength: 8)
        if let primary {
          VStack(alignment: .trailing, spacing: 4) {
            Text("YES \(PredictionModelsKt.formatPredictionCents(priceUsd: primary.yesPriceUsd))")
              .font(FlareTypography.labelLarge)
              .monospacedDigit()
              .foregroundStyle(FlareColors.positive)

            Text("NO \(PredictionModelsKt.formatPredictionCents(priceUsd: primary.noPriceUsd))")
              .font(FlareTypography.labelSmall)
              .monospacedDigit()
              .foregroundStyle(FlareColors.negative)
          }
        }
      }
      .padding(.vertical, 14)
      .contentShape(Rectangle())
    }
    .buttonStyle(.flareRowPress)
  }
}

struct MarketListSkeletonView: View {
  var count: Int = 8

  var body: some View {
    VStack(spacing: 0) {
      ForEach(0..<count, id: \.self) { _ in
        HStack(spacing: 12) {
          FlareSkeletonBox(width: 40, height: 40, cornerRadius: 20)
          VStack(alignment: .leading, spacing: 6) {
            FlareSkeletonBox(width: 72, height: 15)
            FlareSkeletonBox(width: 112, height: 12)
          }
          Spacer()
          VStack(alignment: .trailing, spacing: 6) {
            FlareSkeletonBox(width: 68, height: 15)
            FlareSkeletonBox(width: 48, height: 12)
          }
        }
        .padding(.vertical, 10)
      }
    }
  }
}
