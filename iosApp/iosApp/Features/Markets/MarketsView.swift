import SharedLogic
import SwiftUI

struct RecentRoomBannerModel {
  let roomId: String
  let marketId: String?
  let marketSymbol: String?
  let venueId: String?
}

struct MarketsView: View {
  let sessionHost: IosCalovanSessionHost
  let reselectionCount: Int
  let onMarketClick: (String) -> Void
  let onPredictionClick: (_ eventId: String, _ marketId: String?) -> Void
  let onJoinRoom: (_ marketAddress: String?, _ roomId: String, _ venueId: String?) -> Void
  let onOpenSetup: (_ venueId: String) -> Void
  let onFinishSetup: (_ venueId: String, _ need: SetupNeed) -> Void
  /// A trade placed from one of this screen's sheets, reported once the sheet has gone.
  let onTradePlaced: (Double) -> Void

  private var viewModel: MarketsViewModel { sessionHost.unifiedMarketsViewModel }
  private var runtime: IosCalovanRuntime { sessionHost.currentRuntime() }
  @State private var state = MarketsUiState.companion.Empty
  @State private var prefs: CalovanPreferences? = nil
  @State private var selectedPageIndex: Int = 0
  /// The category each mode is narrowed to; a missing entry means All.
  @State private var categories: [MarketInstrumentFilter: String] = [:]
  /// The last list loaded for each prediction category. The catalog holds one category at a time,
  /// so without these, returning to a category briefly shows the previous one's events.
  @State private var predictionLists: [PredictionCategory: [PredictionRowItem]] = [:]
  /// The feed `predictionLists` last came from; price ticks resend it unchanged.
  @State private var listedPredictions: PredictionCatalogSnapshot? = nil
  /// Stars as tapped, until the shared state catches up. Saving a favorite waits on the catalog's
  /// refresh and a disk write, so the row would otherwise lag the tap.
  @State private var pendingFavorites: [String: Bool] = [:]
  /// Each mode's rows for its chosen category, built once per update.
  @State private var rows: [MarketInstrumentFilter: [MarketRowItem]] = [:]
  /// The last starred or unstarred market, drawn above its neighbours while its row slides.
  @State private var movingMarket: String? = nil
  @State private var pager = PagerProgress()
  @State private var showJoinRoomSheet = false
  @State private var intentTarget: IntentTradeTarget? = nil
  @State private var betTarget: PredictionBetTarget? = nil
  /// Where to go once the intent sheet is gone, so the next screen doesn't push under it.
  @State private var afterIntent: (() -> Void)? = nil
  @State private var placedAmount: Double? = nil
  @State private var joiningRoom = false
  @State private var joinRoomError: String? = nil

  init(
    sessionHost: IosCalovanSessionHost,
    reselectionCount: Int,
    onMarketClick: @escaping (String) -> Void,
    onPredictionClick: @escaping (_ eventId: String, _ marketId: String?) -> Void,
    onJoinRoom: @escaping (_ marketAddress: String?, _ roomId: String, _ venueId: String?) -> Void,
    onOpenSetup: @escaping (_ venueId: String) -> Void,
    onFinishSetup: @escaping (_ venueId: String, _ need: SetupNeed) -> Void,
    onTradePlaced: @escaping (Double) -> Void = { _ in }
  ) {
    self.sessionHost = sessionHost
    self.reselectionCount = reselectionCount
    self.onMarketClick = onMarketClick
    self.onPredictionClick = onPredictionClick
    self.onJoinRoom = onJoinRoom
    self.onOpenSetup = onOpenSetup
    self.onFinishSetup = onFinishSetup
    self.onTradePlaced = onTradePlaced
  }

  private var activeRoom: TradeRoomState? {
    runtime.shellState.value.activeRoom
  }

  private var recentRoom: RecentRoomBannerModel? {
    guard activeRoom == nil,
      let prefs,
      let roomId = prefs.recentRoomId,
      !roomId.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
    else { return nil }

    let nowMs = Int64(Date().timeIntervalSince1970 * 1000)
    if prefs.recentRoomEndsAtMs > 0 && prefs.recentRoomEndsAtMs <= nowMs {
      return nil
    }
    return RecentRoomBannerModel(
      roomId: roomId,
      marketId: prefs.recentRoomMarketId,
      marketSymbol: prefs.recentRoomMarketSymbol,
      venueId: prefs.recentRoomVenueId
    )
  }

  private var instruments: [MarketInstrumentFilter] {
    state.availableInstruments
  }

  private var currentInstrument: MarketInstrumentFilter {
    guard !instruments.isEmpty else { return state.selectedInstrument }
    return instruments[max(0, min(instruments.count - 1, selectedPageIndex))]
  }

  /// The page the pager rests on. Reading it as optional lets a swipe report nil mid-flight
  /// without moving the selection.
  private var pagePosition: Binding<Int?> {
    Binding(
      get: { selectedPageIndex },
      set: { if let index = $0 { selectedPageIndex = index } }
    )
  }

  /// The categories a mode can narrow to, in the order the view model pages them.
  private func categoryOptions(_ instrument: MarketInstrumentFilter) -> [String] {
    state.pageSequence.compactMap { key in
      key.instrument == instrument && !key.favoritesOnly ? key.category : nil
    }
  }

  /// Watchlisted markets are pinned inside every list, so no page is watchlist-only.
  private func pageKey(_ instrument: MarketInstrumentFilter) -> MarketPageKey {
    MarketPageKey(instrument: instrument, favoritesOnly: false, category: categories[instrument])
  }

  private func showCurrentPage() {
    viewModel.onIntent(intent: MarketsIntentShowPage(key: pageKey(currentInstrument)))
  }

  /// A filter is used often, so its result appears at once rather than animating in.
  private func selectCategory(_ category: String?, for instrument: MarketInstrumentFilter) {
    categories[instrument] = category
    rebuildRows()
    viewModel.onIntent(intent: MarketsIntentShowPage(key: pageKey(instrument)))
  }

  /// Builds each mode's rows once per update, with quotes and assets looked up on the Kotlin side
  /// instead of converting whole maps into Swift.
  private func rebuildRows() {
    var built: [MarketInstrumentFilter: [MarketRowItem]] = [:]
    for instrument in state.availableInstruments where instrument != .predictions {
      built[instrument] = state.quotesFor(key: pageKey(instrument)).map { quote in
        MarketRowItem(quote: quote, asset: state.assetFor(symbol: quote.market.symbol))
      }
    }
    rows = built
  }

  private func apply(_ newState: MarketsUiState) {
    let firstLoad = state.pageSequence.isEmpty && !newState.pageSequence.isEmpty
    state = newState
    if firstLoad {
      if let index = newState.availableInstruments.firstIndex(of: newState.selectedInstrument) {
        selectedPageIndex = index
      }
      // Predictions is one feed of every category, so only the other modes restore a filter.
      if !newState.favoritesOnly, newState.selectedInstrument != .predictions,
        let category = newState.selectedCategory
      {
        categories[newState.selectedInstrument] = category
      }
    }
    rebuildRows()
    if !pendingFavorites.isEmpty {
      var saved: [String: Bool] = [:]
      for row in rows.values.joined() { saved[row.id] = row.quote.favorite }
      pendingFavorites = pendingFavorites.filter { saved[$0.key] != $0.value }
    }
    let catalog = newState.predictions
    if catalog !== listedPredictions {
      listedPredictions = catalog
      let fresh = !catalog.loading && !catalog.stale
      // A feed saved from last time shows until the fresh one lands.
      let firstList = predictionLists[catalog.category] == nil && !catalog.events.isEmpty
      if catalog.query.isEmpty, fresh || firstList {
        predictionLists[catalog.category] = catalog.events.map(PredictionRowItem.init)
        if firstList { warmPredictionImages(catalog.events) }
      }
    }
    if firstLoad {
      showCurrentPage()
    }
  }

  /// Decodes the first pictures in the feed ahead of time, so its top posts open complete.
  private func warmPredictionImages(_ events: [PredictionEvent]) {
    let urls = events.prefix(3).compactMap(\.imageUrl)
    guard !urls.isEmpty else { return }
    Task { await PredictionImageLoader.shared.prefetch(urls, maxPixel: PredictionPostImage.pixels) }
  }

  private func predictionRows(_ category: String?) -> [PredictionRowItem] {
    let tag = PredictionCategory.companion.fromTag(raw: category)
    if let list = predictionLists[tag] { return list }
    let all = predictionLists[.all] ?? state.predictions.events.map(PredictionRowItem.init)
    return category == nil ? all : all.filter { $0.event.category == tag }
  }

  var body: some View {
    VStack(spacing: 0) {
      if state.searching {
        searchHeader
        MarketSearchResultsView(
          state: state,
          onIntent: viewModel.onIntent,
          onMarketClick: onMarketClick,
          onPredictionClick: onPredictionClick
        )
        .padding(.horizontal, 24)
      } else {
        Group {
          if state.pageSequence.isEmpty {
            Color.clear
          } else {
            // A SwiftUI paging scroll view rather than a page-style TabView: that one is a UIKit
            // page controller, which freezes halfway when its pages update during a programmatic
            // move.
            ScrollView(.horizontal) {
              LazyHStack(spacing: 0) {
                ForEach(Array(instruments.enumerated()), id: \.offset) { index, instrument in
                  pageView(for: instrument)
                    .containerRelativeFrame(.horizontal)
                    .id(index)
                }
              }
              .scrollTargetLayout()
            }
            .scrollTargetBehavior(.paging)
            .scrollIndicators(.never)
            .scrollPosition(id: pagePosition)
            .onScrollGeometryChange(for: CGFloat.self) { geometry in
              geometry.contentOffset.x / max(1, geometry.containerSize.width)
            } action: { _, position in
              pager.position = position
            }
            .onChange(of: selectedPageIndex) { _, _ in
              showCurrentPage()
            }
          }
        }
        // The lists scroll under the header, which takes the system bar material.
        .calovanTopBar {
          VStack(spacing: 0) {
            MarketsModeHeader(
              instruments: instruments,
              selectedIndex: selectedPageIndex,
              pager: pager,
              categoryOptions: categoryOptions,
              selectedCategories: categories,
              onSelect: { index in
                withAnimation(CalovanMotion.move) {
                  selectedPageIndex = index
                }
              },
              onSelectCategory: { category, instrument in
                selectCategory(category, for: instrument)
              },
              onJoinRoom: {
                joinRoomError = nil
                showJoinRoomSheet = true
              },
              onSearch: { viewModel.onIntent(intent: MarketsIntentOpenSearch.shared) }
            )
            if let banner = recentRoom {
              recentRoomBanner(banner)
            }
          }
        }
      }
    }
    .sensoryFeedback(.selection, trigger: selectedPageIndex)
    .background(CalovanColors.canvas)
    .calovanBottomSheet(isPresented: $showJoinRoomSheet, height: 440) {
      JoinRoomSheetView(
        joining: joiningRoom,
        error: joinRoomError,
        onJoin: joinRoomWithInvite,
        onClearError: { joinRoomError = nil },
        onDismiss: {
          joiningRoom = false
          joinRoomError = nil
          showJoinRoomSheet = false
        }
      )
    }
    .calovanBottomSheet(
      item: $betTarget,
      height: { $0.event.markets.count > 1 ? 440 : 420 },
      onDismiss: runAfterIntent
    ) { target in
      PredictionBetSheet(
        runtime: sessionHost.runtimeFor(venueId: "jupiter"),
        target: target,
        onOpenSetup: {
          afterIntent = { onOpenSetup("jupiter") }
          betTarget = nil
        },
        onFinishSetup: { need in
          afterIntent = { onFinishSetup("jupiter", need) }
          betTarget = nil
        },
        onClose: { betTarget = nil },
        onPlaced: { placedAmount = $0 }
      )
    }
    // A spot order is one line; a perp order wraps to three.
    .calovanBottomSheet(
      item: $intentTarget,
      height: { $0.spot ? 320 : 396 },
      onDismiss: runAfterIntent
    ) { target in
      IntentTradeSheet(
        sessionHost: sessionHost,
        canonicalId: target.id,
        onOpenMarket: { afterDismissingIntent { onMarketClick(target.id) } },
        onOpenSetup: { venueId in afterDismissingIntent { onOpenSetup(venueId) } },
        onFinishSetup: { venueId, need in afterDismissingIntent { onFinishSetup(venueId, need) } },
        onClose: { intentTarget = nil },
        onPlaced: { placedAmount = $0 }
      )
    }
    // The view model already knows every mode; reading it before the first frame keeps
    // Predictions from popping into the header a moment later.
    .onAppear {
      apply(viewModel.uiState.value)
    }
    .task {
      await withTaskGroup(of: Void.self) { group in
        group.addTask { @MainActor in
          await collectStateFlow(viewModel.uiState) { newState in
            apply(newState)
          }
        }
        group.addTask { @MainActor in
          await collectStateFlow(runtime.appPreferences.values) { updatedPrefs in
            prefs = updatedPrefs
          }
        }
      }
    }
    .onChange(of: reselectionCount) { _, _ in
      dismissKeyboard()
      viewModel.onIntent(intent: MarketsIntentCloseSearch.shared)
    }
  }

  private var searchHeader: some View {
    HStack(spacing: 8) {
      CalovanSearchField(
        query: Binding(
          get: { state.query },
          set: { viewModel.onIntent(intent: MarketsIntentSearch(value: $0)) }
        ),
        placeholder: "Search all markets",
        autoFocus: true
      )
      Button("Cancel") {
        dismissKeyboard()
        viewModel.onIntent(intent: MarketsIntentCloseSearch.shared)
      }
      .font(CalovanTypography.labelLarge)
      .foregroundStyle(CalovanColors.positive)
    }
    .padding(.horizontal, 24)
    .padding(.top, 12)
    .padding(.bottom, 16)
  }

  private func recentRoomBanner(_ banner: RecentRoomBannerModel) -> some View {
    HStack(spacing: 10) {
      Button {
        let resolvedMarketId =
          RoomMarketQuotesKt.resolveRoomMarketQuote(
            quotes: state.quotes,
            marketId: banner.marketId,
            marketSymbol: banner.marketSymbol
          )?.market.id ?? banner.marketId
        onJoinRoom(resolvedMarketId, banner.roomId, banner.venueId)
      } label: {
        HStack(spacing: 10) {
          Circle()
            .fill(CalovanColors.positive)
            .frame(width: 8, height: 8)
          VStack(alignment: .leading, spacing: 2) {
            Text("Rejoin \(banner.marketSymbol ?? "live") room · \(banner.roomId)")
              .font(CalovanTypography.labelMedium)
              .foregroundStyle(CalovanColors.textPrimary)
              .lineLimit(1)
            Text("Tap to resume session and voice sync")
              .font(CalovanTypography.labelSmall)
              .foregroundStyle(CalovanColors.textSecondary)
              .lineLimit(1)
          }
          Spacer()
        }
      }
      .buttonStyle(.calovanPress)

      Button {
        Task { try? await runtime.clearRecentRoom() }
      } label: {
        Image(systemName: "xmark")
          .font(.system(size: 13, weight: .semibold))
          .foregroundStyle(CalovanColors.textSecondary)
          .frame(width: 32, height: 32)
      }
      .buttonStyle(.calovanPress)
      .accessibilityLabel("Dismiss rejoin room")
    }
    .padding(.leading, 14)
    .padding(.trailing, 6)
    .padding(.vertical, 8)
    .background(CalovanColors.surface)
    .clipShape(RoundedRectangle(cornerRadius: CalovanRadius.md, style: .continuous))
    .padding(.horizontal, 24)
    .padding(.vertical, 6)
  }

  @ViewBuilder
  private func pageView(for instrument: MarketInstrumentFilter) -> some View {
    let options = categoryOptions(instrument)
    let category = categories[instrument]

    if instrument == .predictions {
      PredictionFeedView(
        rows: predictionRows(nil),
        loading: state.predictions.loading,
        offline: state.predictions.error != nil,
        onOpen: onPredictionClick,
        onBet: { betTarget = $0 }
      )
    } else {
      MarketQuotesPageView(
        rows: rows[instrument] ?? [],
        loading: state.loading,
        offline: state.error != nil,
        // A mode with a single category would repeat it on every row.
        showsKind: category == nil && options.count >= 2,
        favoriteOverrides: pendingFavorites,
        movingMarket: movingMarket,
        onToggleFavorite: { row in
          pendingFavorites[row.id] = !(pendingFavorites[row.id] ?? row.quote.favorite)
          movingMarket = row.id
          viewModel.onIntent(
            intent: MarketsIntentToggleFavorite(marketAddress: row.quote.market.id))
        },
        onMarketClick: onMarketClick,
        onMarketLongPress: { address in
          let row = rows[instrument]?.first { $0.id == address }
          intentTarget = IntentTradeTarget(id: address, spot: row?.quote.market.kind == .spot)
        }
      )
      .id(category ?? "all")
    }
  }

  private func afterDismissingIntent(_ action: @escaping () -> Void) {
    afterIntent = action
    intentTarget = nil
  }

  private func runAfterIntent() {
    if let amount = placedAmount {
      placedAmount = nil
      onTradePlaced(amount)
    }
    let action = afterIntent
    afterIntent = nil
    action?()
  }

  private func joinRoomWithInvite(_ raw: String) {
    guard let invite = TradeRoomInviteKt.parseRoomInvite(raw: raw) else {
      joinRoomError = "Enter a valid room code or invite link."
      return
    }
    if (invite.marketId != nil && invite.venueId != nil) || !runtime.hasRoomClient {
      showJoinRoomSheet = false
      joinRoomError = nil
      onJoinRoom(invite.marketId, invite.roomId, invite.venueId)
      return
    }
    joiningRoom = true
    joinRoomError = nil
    Task {
      do {
        let meta = try await runtime.peekRoom(roomId: invite.roomId)
        joiningRoom = false
        showJoinRoomSheet = false
        let resolvedMarketId =
          RoomMarketQuotesKt.resolveRoomMarketQuote(
            quotes: state.quotes,
            marketId: meta?.marketId,
            marketSymbol: meta?.marketSymbol
          )?.market.id ?? meta?.marketId
        onJoinRoom(resolvedMarketId, meta?.roomId ?? invite.roomId, invite.venueId ?? meta?.venue)
      } catch {
        joiningRoom = false
        joinRoomError =
          error.localizedDescription.isEmpty
          ? "Room not found or has ended."
          : error.localizedDescription
      }
    }
  }

  private func dismissKeyboard() {
    UIApplication.shared.sendAction(
      #selector(UIResponder.resignFirstResponder), to: nil, from: nil, for: nil)
  }
}

extension String {
  /// A native Swift copy of a string that came from Kotlin. Swift treats Kotlin strings as foreign:
  /// hashing or comparing one, as SwiftUI does with every row id on every update, reads it one
  /// character at a time through Objective-C.
  init(nativeCopyOf string: String) {
    self = String(decoding: Array(string.utf8), as: UTF8.self)
  }
}

/// A market row with a native id and its asset already resolved.
struct MarketRowItem: Identifiable {
  let id: String
  let quote: MarketQuote
  let asset: AssetMetadata?

  init(quote: MarketQuote, asset: AssetMetadata?) {
    self.id = String(nativeCopyOf: quote.market.id)
    self.quote = quote
    self.asset = asset
  }
}

/// A prediction event row with a native id.
struct PredictionRowItem: Identifiable {
  let id: String
  let event: PredictionEvent

  init(_ event: PredictionEvent) {
    self.id = String(nativeCopyOf: event.eventId)
    self.event = event
  }
}

private enum MarketListItem: Identifiable {
  case quote(MarketRowItem)
  case divider

  var id: String {
    switch self {
    case .quote(let row): row.id
    case .divider: "pinned-divider"
    }
  }
}

/// One mode's markets. Watchlisted ones are pinned above a hairline; the rest follow.
private struct MarketQuotesPageView: View {
  let rows: [MarketRowItem]
  let loading: Bool
  let offline: Bool
  /// Off once a category is chosen, where every row would repeat it.
  let showsKind: Bool
  let favoriteOverrides: [String: Bool]
  let movingMarket: String?
  let onToggleFavorite: (MarketRowItem) -> Void
  let onMarketClick: (String) -> Void
  let onMarketLongPress: (String) -> Void

  @Environment(\.displayScale) private var displayScale

  private func isFavorite(_ row: MarketRowItem) -> Bool {
    favoriteOverrides[row.id] ?? row.quote.favorite
  }

  var body: some View {
    let pinned = rows.filter(isFavorite)
    let rest = rows.filter { !isFavorite($0) }
    let items: [MarketListItem] =
      pinned.map(MarketListItem.quote)
      + (pinned.isEmpty || rest.isEmpty ? [] : [.divider])
      + rest.map(MarketListItem.quote)

    if loading && rows.isEmpty {
      VStack(alignment: .leading, spacing: 0) {
        MarketListSkeletonView()
        Spacer()
      }
      .padding(.horizontal, 24)
    } else if rows.isEmpty {
      EmptyStateView(
        title: offline ? "Market data unavailable" : "No markets here yet",
        message: offline ? "" : "Swipe to see other markets."
      )
    } else {
      // A List, not a stack: it builds only the rows on screen and recycles them, and it moves a
      // row to its new place when the order changes. A lazy stack replaces a moved row instead,
      // and a plain stack lays out every market at once whenever a page appears.
      List {
        // One list, so starring a market moves its row rather than removing and re-adding it.
        ForEach(items) { item in
          Group {
            switch item {
            case .quote(let item):
              row(item)
            case .divider:
              Rectangle()
                .fill(CalovanColors.borderSubtle)
                .frame(height: 1 / displayScale)
                .padding(.vertical, 6)
            }
          }
          .listRowInsets(rowInsets)
          .listRowSeparator(.hidden)
          .listRowBackground(Color.clear)
        }
      }
      .listStyle(.plain)
      .scrollContentBackground(.hidden)
      .scrollIndicators(.hidden)
      .environment(\.defaultMinListRowHeight, 0)
      .contentMargins(.top, 4, for: .scrollContent)
      // A starred market slides up into the pinned group instead of jumping there.
      .animation(CalovanMotion.move, value: pinned.map(\.id))
    }
  }

  private func row(_ item: MarketRowItem) -> some View {
    MarketQuoteRowView(
      quote: item.quote,
      asset: item.asset,
      showsKindBadge: false,
      showsKind: showsKind,
      favorite: isFavorite(item),
      onToggleFavorite: { _ in onToggleFavorite(item) },
      onMarketClick: onMarketClick,
      onMarketLongPress: onMarketLongPress
    )
    // Opaque, and the moving row on top, so a row sliding past others glides over them cleanly.
    .background(CalovanColors.canvas)
    .zIndex(item.id == movingMarket ? 1 : 0)
  }

  private var rowInsets: EdgeInsets {
    EdgeInsets(top: 0, leading: 24, bottom: 0, trailing: 24)
  }
}

private struct MarketSearchResultsView: View {
  let state: MarketsUiState
  let onIntent: (MarketsIntent) -> Void
  let onMarketClick: (String) -> Void
  let onPredictionClick: (_ eventId: String, _ marketId: String?) -> Void

  private var trimmedQuery: String {
    state.query.trimmingCharacters(in: .whitespacesAndNewlines)
  }

  var body: some View {
    let results = state.searchResults
    if results.isEmpty {
      if state.error != nil && state.quotes.isEmpty {
        EmptyStateView(title: "Market data unavailable", message: "")
      } else if state.loading && state.quotes.isEmpty {
        MarketListSkeletonView()
      } else {
        EmptyStateView(
          title: trimmedQuery.isEmpty
            ? "Search every market" : "No markets match “\(trimmedQuery)”",
          message: trimmedQuery.isEmpty
            ? "Type a ticker, name, or category. Starred markets appear here."
            : "Try a ticker, asset name, or category."
        )
      }
    } else {
      let firstSection: String =
        !results.perpetuals.isEmpty
        ? "Perpetuals"
        : (!results.spot.isEmpty ? "Spot" : "Predictions")
      ScrollView(showsIndicators: false) {
        LazyVStack(spacing: 0) {
          if trimmedQuery.isEmpty {
            MarketSectionHeaderView(title: "Your watchlist", showPriceLabel: true)
          }

          if !results.perpetuals.isEmpty {
            MarketSectionHeaderView(
              title: "Perpetuals",
              showPriceLabel: !trimmedQuery.isEmpty && firstSection == "Perpetuals",
              subdued: trimmedQuery.isEmpty
            )
            ForEach(results.perpetuals, id: \.market.id) { quote in
              MarketQuoteRowView(
                quote: quote,
                asset: state.assetFor(symbol: quote.market.symbol),
                onToggleFavorite: { onIntent(MarketsIntentToggleFavorite(marketAddress: $0)) },
                onMarketClick: onMarketClick
              )
            }
          }

          if !results.spot.isEmpty {
            MarketSectionHeaderView(
              title: "Spot",
              showPriceLabel: !trimmedQuery.isEmpty && firstSection == "Spot",
              subdued: trimmedQuery.isEmpty
            )
            ForEach(results.spot, id: \.market.id) { quote in
              MarketQuoteRowView(
                quote: quote,
                asset: state.assetFor(symbol: quote.market.symbol),
                onToggleFavorite: { onIntent(MarketsIntentToggleFavorite(marketAddress: $0)) },
                onMarketClick: onMarketClick
              )
            }
          }

          if !results.predictions.isEmpty {
            MarketSectionHeaderView(
              title: "Predictions",
              showPriceLabel: false,
              subdued: trimmedQuery.isEmpty
            )
            ForEach(results.predictions, id: \.eventId) { event in
              PredictionEventRowView(event: event, onPredictionClick: onPredictionClick)
              Divider().overlay(CalovanColors.borderSubtle)
            }
          }
        }
      }
      .scrollDismissesKeyboard(.interactively)
    }
  }
}

/// The pager's live scroll position in pages, such as 1.4 while swiping from the second page to
/// the third. Only the header reads it, so the pages don't re-render on every frame.
@MainActor
@Observable
final class PagerProgress {
  var position: CGFloat = 0
}

/// The modes as plain type: the active one at full white, the others at 35%. Brightness follows
/// the pager, so a swipe hands it from one word to the next. A mode with multiple categories
/// (such as Perps) embeds its category dropdown directly in the active mode title rather than
/// taking a separate filter row beneath the header.
private struct MarketsModeHeader: View {
  let instruments: [MarketInstrumentFilter]
  let selectedIndex: Int
  let pager: PagerProgress
  let categoryOptions: (MarketInstrumentFilter) -> [String]
  let selectedCategories: [MarketInstrumentFilter: String]
  let onSelect: (Int) -> Void
  let onSelectCategory: (String?, MarketInstrumentFilter) -> Void
  let onJoinRoom: () -> Void
  let onSearch: () -> Void

  var body: some View {
    HStack(alignment: .center, spacing: 0) {
      // The largest size that fits the row, so narrow phones keep all modes on one line.
      ViewThatFits(in: .horizontal) {
        tabs(size: 28)
        tabs(size: 26)
        tabs(size: 24)
        tabs(size: 22)
        tabs(size: 20)
        tabs(size: 18)
      }
      Spacer(minLength: 8)
      iconButton("person.2.wave.2", label: "Join live room", action: onJoinRoom)
      iconButton("magnifyingglass", label: "Search markets", action: onSearch)
    }
    .padding(.leading, 24)
    .padding(.trailing, 10)
    .padding(.top, 16)
    .padding(.bottom, 8)
  }

  private func tabs(size: CGFloat) -> some View {
    HStack(alignment: .center, spacing: size * 0.56) {
      ForEach(Array(instruments.enumerated()), id: \.offset) { index, instrument in
        let emphasis = max(0, 1 - abs(pager.position - CGFloat(index)))
        let options = instrument == .predictions ? [] : categoryOptions(instrument)
        let hasFilter = options.count >= 2
        let isActive = index == selectedIndex
        let selectedCategory = selectedCategories[instrument]
        let labelText =
          (isActive && selectedCategory != nil)
          ? Self.categoryLabel(selectedCategory!)
          : Self.title(instrument)

        if isActive && hasFilter {
          Menu {
            Picker(
              "Category",
              selection: Binding(
                get: { selectedCategory ?? "" },
                set: { onSelectCategory($0.isEmpty ? nil : $0, instrument) }
              )
            ) {
              Text("All \(Self.title(instrument))").tag("")
              ForEach(options, id: \.self) { option in
                Text(Self.categoryLabel(option)).tag(option)
              }
            }
          } label: {
            tabLabel(
              text: labelText,
              size: size,
              emphasis: emphasis,
              showsChevron: true,
              filtered: selectedCategory != nil
            )
          }
          .menuIndicator(.hidden)
          .sensoryFeedback(.selection, trigger: selectedCategory)
          .accessibilityLabel("\(labelText), filter categories")
          .accessibilityAddTraits(.isSelected)
        } else {
          Button {
            onSelect(index)
          } label: {
            tabLabel(
              text: labelText,
              size: size,
              emphasis: emphasis,
              showsChevron: hasFilter,
              filtered: false
            )
          }
          .buttonStyle(.calovanPress)
          .accessibilityAddTraits(emphasis > 0.5 ? .isSelected : [])
        }
      }
    }
  }

  private func tabLabel(
    text: String,
    size: CGFloat,
    emphasis: CGFloat,
    showsChevron: Bool,
    filtered: Bool
  ) -> some View {
    HStack(alignment: .center, spacing: 4) {
      Text(text)
        .font(CalovanTypography.interFont(size: size, weight: .medium))
        .foregroundStyle(CalovanColors.textPrimary)
        .opacity(0.35 + 0.65 * emphasis)
        .contentTransition(.identity)
      if showsChevron {
        Image(systemName: "chevron.down")
          .font(.system(size: max(11, size * 0.42), weight: .semibold))
          .foregroundStyle(filtered ? CalovanColors.positive : CalovanColors.textSecondary)
          .opacity(0.35 + 0.65 * emphasis)
          .offset(y: 1)
      }
    }
    .fixedSize()
    .transaction { $0.animation = nil }
    .contentShape(Rectangle())
  }

  private func iconButton(_ symbol: String, label: String, action: @escaping () -> Void)
    -> some View
  {
    Button(action: action) {
      Image(systemName: symbol)
        .font(.system(size: 18))
        .foregroundStyle(CalovanColors.textPrimary)
        .frame(width: 40, height: 44)
        .contentShape(Rectangle())
    }
    .buttonStyle(.calovanPress)
    .accessibilityLabel(label)
  }

  private static func title(_ instrument: MarketInstrumentFilter) -> String {
    switch instrument {
    case .perpetuals: "Perps"
    case .spot: "Spot"
    case .predictions: "Predictions"
    }
  }

  private static func categoryLabel(_ category: String) -> String {
    MarketsViewModelKt.marketCategoryLabel(category: category)
  }
}
