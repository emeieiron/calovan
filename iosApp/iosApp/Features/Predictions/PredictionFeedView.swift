import SharedLogic
import SwiftUI
import UIKit

/// The outcome and side a bet starts from.
struct PredictionBetTarget: Identifiable {
  let event: PredictionEvent
  let marketId: String
  let side: PredictionOutcomeSide

  var id: String { "\(event.eventId)|\(marketId)" }
}

/// Predictions as one flat, scrolling feed: a line about each event, its picture edge to edge,
/// the question, and Yes and No right under it.
struct PredictionFeedView: View {
  let rows: [PredictionRowItem]
  let loading: Bool
  let offline: Bool
  let onOpen: (_ eventId: String, _ marketId: String?) -> Void
  let onBet: (PredictionBetTarget) -> Void

  var body: some View {
    if loading && rows.isEmpty {
      VStack(alignment: .leading, spacing: 14) {
        CalovanSkeletonBox(width: 200, height: 14).padding(.horizontal, 16)
        Rectangle().fill(CalovanColors.surface).aspectRatio(1, contentMode: .fit)
        CalovanSkeletonBox(height: 22).padding(.horizontal, 16)
        Spacer()
      }
      .padding(.top, 8)
    } else if rows.isEmpty {
      EmptyStateView(
        title: offline ? "Predictions unavailable" : "No active events yet",
        message: offline ? "Check your connection and try again." : ""
      )
    } else {
      ScrollView(.vertical) {
        LazyVStack(spacing: 32) {
          ForEach(Array(rows.enumerated()), id: \.element.id) { index, row in
            PredictionPostView(
              event: row.event,
              onOpen: { onOpen(row.event.eventId, row.event.primaryMarket?.marketId) },
              onBet: { market, side in
                onBet(PredictionBetTarget(event: row.event, marketId: market.marketId, side: side))
              }
            )
            .onAppear { prefetch(after: index) }
          }
        }
        .padding(.top, 4)
        .padding(.bottom, 24)
      }
      .scrollIndicators(.never)
    }
  }

  private func prefetch(after index: Int) {
    let next = rows.dropFirst(index + 1).prefix(3).compactMap(\.event.imageUrl)
    guard !next.isEmpty else { return }
    Task {
      await PredictionImageLoader.shared.prefetch(next, maxPixel: PredictionPostImage.pixels)
    }
  }
}

struct PredictionPostView: View {
  let event: PredictionEvent
  let onOpen: () -> Void
  let onBet: (PredictionMarketOption, PredictionOutcomeSide) -> Void

  var body: some View {
    let outcomes = Self.openOutcomes(event)
    VStack(alignment: .leading, spacing: 0) {
      header(outcomes: outcomes)
        .padding(.horizontal, 16)
        .frame(height: 40)

      Button(action: onOpen) {
        PredictionPostImage(url: event.imageUrl)
      }
      .buttonStyle(.plain)
      .accessibilityLabel(event.title)
      .accessibilityHint("Opens the event")

      VStack(alignment: .leading, spacing: 14) {
        Button(action: onOpen) {
          Text(event.title)
            .font(CalovanTypography.interFont(size: 20, weight: .medium))
            .foregroundStyle(CalovanColors.textPrimary)
            .multilineTextAlignment(.leading)
            .frame(maxWidth: .infinity, alignment: .leading)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)

        if outcomes.count > 1 {
          outcomeList(outcomes)
        } else if let market = outcomes.first ?? event.primaryMarket {
          binary(market)
        }
      }
      .padding(.horizontal, 16)
      .padding(.top, 14)
    }
  }

  // MARK: - Pieces

  /// What kind of event it is and when it closes, with its volume opposite.
  private func header(outcomes: [PredictionMarketOption]) -> some View {
    let ends = Self.endsText(outcomes.compactMap { $0.closeTimeMs?.int64Value }.min())
    return HStack(spacing: 6) {
      if event.isLive {
        Circle().fill(CalovanColors.positive).frame(width: 6, height: 6)
        Text("Live").foregroundStyle(CalovanColors.positive)
      }
      Text(event.category != .other ? event.category.label : "")
        .foregroundStyle(CalovanColors.textPrimary)
        + Text(
          ends.map { event.category != .other ? " · \($0)" : $0 } ?? ""
        )
        .foregroundStyle(CalovanColors.textSecondary)
      Spacer(minLength: 8)
      if event.volumeUsd > 0 {
        Text("\(PredictionModelsKt.formatCompactUsd(amount: event.volumeUsd)) vol")
          .foregroundStyle(CalovanColors.textTertiary)
      }
    }
    .font(CalovanTypography.labelMedium)
    .lineLimit(1)
  }

  /// One question, one answer: the chance, and the two ways to bet on it.
  private func binary(_ market: PredictionMarketOption) -> some View {
    VStack(alignment: .leading, spacing: 12) {
      HStack(alignment: .firstTextBaseline, spacing: 8) {
        Text("\(market.yesPercent)%")
          .font(CalovanTypography.interFont(size: 30, weight: .medium))
          .monospacedDigit()
          .foregroundStyle(CalovanColors.textPrimary)
          .contentTransition(.numericText(value: Double(market.yesPercent)))
        Text("chance of Yes")
          .font(CalovanTypography.bodyMedium)
          .foregroundStyle(CalovanColors.textSecondary)
      }
      ProbabilityBar(yes: market.yesPriceUsd)
      HStack(spacing: 10) {
        betButton(market: market, side: .yes, large: true)
        betButton(market: market, side: .no, large: true)
      }
      .padding(.top, 2)
    }
  }

  /// Several answers: the likeliest three, each with its own Yes and No.
  private func outcomeList(_ outcomes: [PredictionMarketOption]) -> some View {
    VStack(spacing: 4) {
      ForEach(outcomes.prefix(3), id: \.marketId) { market in
        HStack(spacing: 10) {
          if let url = market.imageUrl {
            PredictionImage(url: url, maxPixel: 96) {
              Circle().fill(CalovanColors.elevated)
            }
            .frame(width: 32, height: 32)
            .clipShape(Circle())
          }
          VStack(alignment: .leading, spacing: 1) {
            Text(market.outcomeLabel ?? market.title)
              .font(CalovanTypography.titleSmall)
              .foregroundStyle(CalovanColors.textPrimary)
              .lineLimit(1)
            Text("\(market.yesPercent)%")
              .font(CalovanTypography.labelMedium)
              .monospacedDigit()
              .foregroundStyle(CalovanColors.textSecondary)
          }
          Spacer(minLength: 6)
          betButton(market: market, side: .yes, large: false)
          betButton(market: market, side: .no, large: false)
        }
        .frame(minHeight: 48)
      }
      if outcomes.count > 3 {
        Button(action: onOpen) {
          HStack(spacing: 4) {
            Text("See all \(outcomes.count) outcomes")
            Image(systemName: "chevron.right").font(.system(size: 11, weight: .semibold))
          }
          .font(CalovanTypography.labelMedium)
          .foregroundStyle(CalovanColors.textSecondary)
          .frame(maxWidth: .infinity, alignment: .leading)
          .frame(height: 32)
          .contentShape(Rectangle())
        }
        .buttonStyle(.calovanPress)
      }
    }
  }

  private func betButton(market: PredictionMarketOption, side: PredictionOutcomeSide, large: Bool)
    -> some View
  {
    let isYes = side == .yes
    let price = isYes ? market.yesPriceUsd : market.noPriceUsd
    let cents = PredictionModelsKt.formatPredictionCents(priceUsd: price)
    return Button {
      CalovanHaptics.impact(.light)
      onBet(market, side)
    } label: {
      Text(large ? "\(isYes ? "Yes" : "No")  \(cents)" : "\(isYes ? "Yes" : "No") \(cents)")
        .font(large ? CalovanTypography.labelLarge : CalovanTypography.labelMedium)
        .monospacedDigit()
        .foregroundStyle(isYes ? Color(hex: 0x1A2410) : CalovanColors.negative)
        // Fixed widths keep the Yes and No columns lined up whatever the price.
        .frame(width: large ? nil : 76)
        .frame(maxWidth: large ? .infinity : nil)
        .frame(height: large ? 48 : 34)
        .background(
          Capsule().fill(isYes ? CalovanColors.positive : CalovanColors.negativeMuted)
        )
    }
    .buttonStyle(.calovanPress)
    .accessibilityLabel(
      "Bet \(isYes ? "Yes" : "No") on \(market.outcomeLabel ?? event.title), \(cents) a share")
  }

  // MARK: - Data

  static func openOutcomes(_ event: PredictionEvent) -> [PredictionMarketOption] {
    event.markets
      .filter { $0.status == .open }
      .sorted { $0.yesPriceUsd > $1.yesPriceUsd }
  }

  static func endsText(_ closeMs: Int64?) -> String? {
    guard let closeMs else { return nil }
    let end = Date(timeIntervalSince1970: TimeInterval(closeMs) / 1_000)
    let left = end.timeIntervalSinceNow
    guard left > 0 else { return nil }
    switch left {
    case ..<3_600: return "Ends in \(max(1, Int(left / 60)))m"
    case ..<86_400: return "Ends in \(Int(left / 3_600))h"
    case ..<(7 * 86_400): return "Ends in \(Int(left / 86_400))d"
    default:
      let sameYear = Calendar.current.isDate(end, equalTo: .now, toGranularity: .year)
      let style = Date.FormatStyle.dateTime.month(.abbreviated).day()
      return "Ends \(end.formatted(sameYear ? style : style.year()))"
    }
  }
}

/// The event's picture across the full width, at its own shape within the range a feed allows
/// (4:5 tall to 1.91:1 wide), so most pictures show whole and none take over the screen.
struct PredictionPostImage: View {
  static let pixels = 1_200

  let url: String?
  @State private var image: UIImage?

  init(url: String?) {
    self.url = url
    // A picture decoded earlier shows on the first frame, so the post never changes height.
    _image = State(
      initialValue: url.flatMap {
        PredictionImageLoader.shared.cachedImage(for: $0, maxPixel: Self.pixels)
      })
  }

  var body: some View {
    let aspect = image.map { min(1.91, max(0.8, $0.size.width / max(1, $0.size.height))) } ?? 1
    // Grey only while loading; behind a loaded picture it's the page, so logos with clear
    // backgrounds sit straight on it.
    Rectangle()
      .fill(image == nil ? CalovanColors.surface : CalovanColors.canvas)
      .aspectRatio(aspect, contentMode: .fit)
      .frame(maxWidth: .infinity)
      .overlay {
        if let image {
          Image(uiImage: image)
            .resizable()
            .scaledToFill()
        }
      }
      .clipped()
      .task(id: url) {
        guard image == nil, let url, !url.isEmpty else { return }
        let loaded = await PredictionImageLoader.shared.image(for: url, maxPixel: Self.pixels)
        guard !Task.isCancelled else { return }
        image = loaded
      }
  }
}

/// Yes against No as one bar, so the chance reads at a glance.
struct ProbabilityBar: View {
  let yes: Double

  var body: some View {
    GeometryReader { geo in
      let share = min(1, max(0, yes))
      HStack(spacing: 3) {
        Capsule().fill(CalovanColors.positive)
          .frame(width: max(4, (geo.size.width - 3) * share))
        Capsule().fill(CalovanColors.negative.opacity(0.7))
      }
    }
    .frame(height: 6)
    .animation(CalovanMotion.settle, value: yes)
    .accessibilityHidden(true)
  }
}
