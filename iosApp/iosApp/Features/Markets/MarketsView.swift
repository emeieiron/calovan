import SharedLogic
import SwiftUI

struct RecentRoomBannerModel {
  let roomId: String
  let marketId: String?
  let marketSymbol: String?
}

struct MarketsView: View {
  let runtime: IosFlareRuntime
  let reselectionCount: Int
  let onMarketClick: (String) -> Void
  let onPredictionClick: (_ eventId: String, _ marketId: String?) -> Void
  let onJoinRoom: (_ marketAddress: String?, _ roomId: String) -> Void

  @StateObject private var holder: ScopedViewModelHolder<MarketsViewModel>
  @State private var state = MarketsUiState(
    loading: true,
    query: "",
    favoritesOnly: true,
    selectedInstrument: .perpetuals,
    availableInstruments: [.perpetuals, .spot],
    selectedCategory: nil,
    categories: VenueKt.DefaultPerpCategories,
    quotes: [],
    stale: true,
    error: nil,
    assets: [:],
    searching: false,
    searchResults: MarketSearchResults(perpetuals: [], spot: [], predictions: []),
    predictions: PredictionCatalogSnapshot(
      events: [],
      category: .all,
      query: "",
      loading: false,
      error: nil,
      stale: true
    ),
    pages: [:],
    pageSequence: [],
    pageQuotes: [:]
  )
  @State private var prefs: FlarePreferences? = nil
  @State private var selectedPageIndex: Int = 0
  @State private var pager = PagerProgress()
  @State private var showJoinRoomSheet = false
  @State private var joiningRoom = false
  @State private var joinRoomError: String? = nil

  init(
    runtime: IosFlareRuntime,
    reselectionCount: Int,
    onMarketClick: @escaping (String) -> Void,
    onPredictionClick: @escaping (_ eventId: String, _ marketId: String?) -> Void,
    onJoinRoom: @escaping (_ marketAddress: String?, _ roomId: String) -> Void
  ) {
    self.runtime = runtime
    self.reselectionCount = reselectionCount
    self.onMarketClick = onMarketClick
    self.onPredictionClick = onPredictionClick
    self.onJoinRoom = onJoinRoom
    _holder = StateObject(
      wrappedValue: ScopedViewModelHolder(runtime: runtime) { $0.marketsViewModel() })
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
      marketSymbol: prefs.recentRoomMarketSymbol
    )
  }

  private var sequence: [MarketPageKey] {
    state.pageSequence
  }

  private var currentKey: MarketPageKey? {
    guard !sequence.isEmpty else { return nil }
    let safeIndex = max(0, min(sequence.count - 1, selectedPageIndex))
    return sequence[safeIndex]
  }

  /// The page the pager rests on. Reading it as optional lets a swipe report nil mid-flight
  /// without moving the selection.
  private var pagePosition: Binding<Int?> {
    Binding(
      get: { selectedPageIndex },
      set: { if let index = $0 { selectedPageIndex = index } }
    )
  }

  private var currentInstrument: MarketInstrumentFilter {
    currentKey?.instrument ?? state.selectedInstrument
  }

  var body: some View {
    VStack(spacing: 0) {
      topHeader
      if !state.searching {
        filterControls
      }

      if state.searching {
        MarketSearchResultsView(
          state: state,
          onIntent: holder.viewModel.onIntent,
          onMarketClick: onMarketClick,
          onPredictionClick: onPredictionClick
        )
        .padding(.horizontal, 24)
      } else {
        if let banner = recentRoom {
          recentRoomBanner(banner)
        }
        if !sequence.isEmpty {
          // A SwiftUI paging scroll view rather than a page-style TabView: that one is a UIKit page
          // controller, which freezes halfway when its pages update during a programmatic move.
          ScrollView(.horizontal) {
            LazyHStack(spacing: 0) {
              ForEach(Array(sequence.enumerated()), id: \.offset) { index, pageKey in
                pageView(for: pageKey)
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
          .onChange(of: selectedPageIndex) { _, idx in
            guard idx >= 0, idx < sequence.count else { return }
            holder.viewModel.onIntent(intent: MarketsIntentShowPage(key: sequence[idx]))
          }
        }
      }
    }
    .background(FlareColors.canvas)
    .sheet(isPresented: $showJoinRoomSheet) {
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
      .presentationDetents([.medium])
    }
    .task {
      await withTaskGroup(of: Void.self) { group in
        group.addTask { @MainActor in
          await collectStateFlow(holder.viewModel.uiState) { newState in
            let wasEmpty = state.pageSequence.isEmpty
            state = newState
            if wasEmpty && !newState.pageSequence.isEmpty {
              let target = newState.currentKey(instrument: newState.selectedInstrument)
              if let idx = newState.pageSequence.firstIndex(of: target) {
                selectedPageIndex = idx
              }
            }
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
      holder.viewModel.onIntent(intent: MarketsIntentCloseSearch.shared)
    }
  }

  @ViewBuilder
  private var topHeader: some View {
    if state.searching {
      HStack(spacing: 8) {
        FlareSearchField(
          query: Binding(
            get: { state.query },
            set: { holder.viewModel.onIntent(intent: MarketsIntentSearch(value: $0)) }
          ),
          placeholder: "Search all markets",
          autoFocus: true
        )
        Button("Cancel") {
          dismissKeyboard()
          holder.viewModel.onIntent(intent: MarketsIntentCloseSearch.shared)
        }
        .font(FlareTypography.labelLarge)
        .foregroundStyle(FlareColors.positive)
      }
      .padding(.horizontal, 24)
      .padding(.top, 12)
      .padding(.bottom, 16)
    } else {
      HStack(alignment: .center) {
        Text("Markets")
          .font(FlareTypography.headlineMedium)
          .foregroundStyle(FlareColors.textPrimary)
        Spacer()
        HStack(spacing: 4) {
          Button {
            joinRoomError = nil
            showJoinRoomSheet = true
          } label: {
            Image(systemName: "person.2.wave.2")
              .font(.system(size: 18))
              .foregroundStyle(FlareColors.textPrimary)
              .frame(width: 48, height: 48)
          }
          .buttonStyle(.flarePress)
          .accessibilityLabel("Join live room")

          Button {
            holder.viewModel.onIntent(intent: MarketsIntentOpenSearch.shared)
          } label: {
            Image(systemName: "magnifyingglass")
              .font(.system(size: 18))
              .foregroundStyle(FlareColors.textPrimary)
              .frame(width: 48, height: 48)
          }
          .buttonStyle(.flarePress)
          .accessibilityLabel("Search markets")
        }
      }
      .padding(.leading, 24)
      .padding(.trailing, 12)
      .padding(.top, 16)
      .padding(.bottom, 12)
    }
  }

  private var filterControls: some View {
    MarketsFilterBar(
      sequence: sequence,
      instruments: state.availableInstruments,
      currentInstrument: currentInstrument,
      currentKey: currentKey,
      pager: pager,
      onSelectPage: { index in
        withAnimation(FlareMotion.move) {
          selectedPageIndex = index
        }
      },
      onSelectInstrument: { instrument in
        let target = state.currentKey(instrument: instrument)
        if let index = sequence.firstIndex(of: target) {
          withAnimation(FlareMotion.move) {
            selectedPageIndex = index
          }
        }
      }
    )
  }

  private func recentRoomBanner(_ banner: RecentRoomBannerModel) -> some View {
    HStack(spacing: 10) {
      Button {
        let resolvedMarketId =
          ActiveRoomControllerKt.resolveRoomMarketQuote(
            quotes: state.quotes,
            marketId: banner.marketId,
            marketSymbol: banner.marketSymbol
          )?.market.id ?? banner.marketId
        onJoinRoom(resolvedMarketId, banner.roomId)
      } label: {
        HStack(spacing: 10) {
          Circle()
            .fill(FlareColors.positive)
            .frame(width: 8, height: 8)
          VStack(alignment: .leading, spacing: 2) {
            Text("Rejoin \(banner.marketSymbol ?? "live") room · \(banner.roomId)")
              .font(FlareTypography.labelMedium)
              .foregroundStyle(FlareColors.textPrimary)
              .lineLimit(1)
            Text("Tap to resume session and voice sync")
              .font(FlareTypography.labelSmall)
              .foregroundStyle(FlareColors.textSecondary)
              .lineLimit(1)
          }
          Spacer()
        }
      }
      .buttonStyle(.flarePress)

      Button {
        Task { try? await runtime.clearRecentRoom() }
      } label: {
        Image(systemName: "xmark")
          .font(.system(size: 13, weight: .semibold))
          .foregroundStyle(FlareColors.textSecondary)
          .frame(width: 32, height: 32)
      }
      .buttonStyle(.flarePress)
      .accessibilityLabel("Dismiss rejoin room")
    }
    .padding(.leading, 14)
    .padding(.trailing, 6)
    .padding(.vertical, 8)
    .background(FlareColors.surface)
    .clipShape(RoundedRectangle(cornerRadius: FlareRadius.md, style: .continuous))
    .padding(.horizontal, 24)
    .padding(.vertical, 6)
  }

  @ViewBuilder
  private func pageView(for key: MarketPageKey) -> some View {
    if key.instrument == .predictions {
      let category = PredictionCategory.companion.fromTag(raw: key.category)
      let events =
        key.category == nil
        ? state.predictions.events
        : state.predictions.events.filter { $0.category == category }
      let title = key.category == nil ? "All predictions" : category.label
      PredictionEventsPageView(
        events: events,
        loading: state.predictions.loading,
        offline: state.predictions.error != nil,
        title: title,
        onPredictionClick: onPredictionClick
      )
    } else {
      let quotes = state.pageQuotes[key] ?? []
      MarketPageContentView(
        quotes: quotes,
        loading: state.loading,
        offline: state.error != nil,
        assets: state.assets,
        key: key,
        onToggleFavorite: { address in
          holder.viewModel.onIntent(intent: MarketsIntentToggleFavorite(marketAddress: address))
        },
        onMarketClick: onMarketClick
      )
    }
  }

  private func joinRoomWithInvite(_ raw: String) {
    guard let invite = TradeRoomInviteKt.parseRoomInvite(raw: raw) else {
      joinRoomError = "Enter a valid room code or invite link."
      return
    }
    if invite.marketId != nil || !runtime.hasRoomClient {
      showJoinRoomSheet = false
      joinRoomError = nil
      onJoinRoom(invite.marketId, invite.roomId)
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
          ActiveRoomControllerKt.resolveRoomMarketQuote(
            quotes: state.quotes,
            marketId: meta?.marketId,
            marketSymbol: meta?.marketSymbol
          )?.market.id ?? meta?.marketId
        onJoinRoom(resolvedMarketId, meta?.roomId ?? invite.roomId)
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

private struct MarketPageContentView: View {
  let quotes: [MarketQuote]
  let loading: Bool
  let offline: Bool
  let assets: [String: AssetMetadata]
  let key: MarketPageKey
  let onToggleFavorite: (String) -> Void
  let onMarketClick: (String) -> Void

  private var title: String {
    MarketsViewModelKt.marketSectionTitle(favoritesOnly: key.favoritesOnly, category: key.category)
  }

  var body: some View {
    if loading && quotes.isEmpty {
      VStack(alignment: .leading, spacing: 0) {
        MarketSectionHeaderView(title: title, showPriceLabel: true)
        MarketListSkeletonView()
        Spacer()
      }
      .padding(.horizontal, 24)
    } else if quotes.isEmpty {
      EmptyStateView(
        title: offline
          ? "Market data unavailable"
          : (key.favoritesOnly ? "Your watchlist starts here" : "No markets here yet"),
        message: offline
          ? ""
          : (key.favoritesOnly
            ? "Tap the star beside a market to follow it here." : "Swipe to see other markets.")
      )
    } else {
      ScrollView(showsIndicators: false) {
        LazyVStack(spacing: 0) {
          MarketSectionHeaderView(title: title, showPriceLabel: true)
          ForEach(quotes, id: \.market.id) { quote in
            let metadata = assets[AssetCatalogRepositoryKt.assetKey(symbol: quote.market.symbol)]
            MarketQuoteRowView(
              quote: quote,
              asset: metadata,
              onToggleFavorite: onToggleFavorite,
              onMarketClick: onMarketClick
            )
          }
        }
        .padding(.horizontal, 24)
      }
    }
  }
}

private struct PredictionEventsPageView: View {
  let events: [PredictionEvent]
  let loading: Bool
  let offline: Bool
  let title: String
  let onPredictionClick: (_ eventId: String, _ marketId: String?) -> Void

  var body: some View {
    if loading && events.isEmpty {
      VStack(alignment: .leading, spacing: 0) {
        MarketSectionHeaderView(title: title, showPriceLabel: false)
        MarketListSkeletonView()
        Spacer()
      }
      .padding(.horizontal, 24)
    } else if events.isEmpty {
      EmptyStateView(
        title: offline ? "Predictions unavailable" : "No active events yet",
        message: offline ? "" : "Try another category or search."
      )
    } else {
      ScrollView(showsIndicators: false) {
        LazyVStack(spacing: 0) {
          MarketSectionHeaderView(title: title, showPriceLabel: false)
          ForEach(events, id: \.eventId) { event in
            PredictionEventRowView(event: event, onPredictionClick: onPredictionClick)
            Divider().overlay(FlareColors.borderSubtle)
          }
        }
        .padding(.horizontal, 24)
        .padding(.vertical, 4)
      }
    }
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
                asset: state.assets[AssetCatalogRepositoryKt.assetKey(symbol: quote.market.symbol)],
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
                asset: state.assets[AssetCatalogRepositoryKt.assetKey(symbol: quote.market.symbol)],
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
              Divider().overlay(FlareColors.borderSubtle)
            }
          }
        }
      }
      .scrollDismissesKeyboard(.interactively)
    }
  }
}

/// The pager's live scroll position in pages, such as 1.4 while swiping from the second page to
/// the third. Only the filter bar reads it, so the pages don't re-render on every frame.
@MainActor
@Observable
final class PagerProgress {
  var position: CGFloat = 0
}

/// The instrument segments and category chips. Their thumbs follow the pager as it scrolls, so a
/// swipe drags the selection along with the finger instead of jumping when the page settles.
private struct MarketsFilterBar: View {
  let sequence: [MarketPageKey]
  let instruments: [MarketInstrumentFilter]
  let currentInstrument: MarketInstrumentFilter
  let currentKey: MarketPageKey?
  let pager: PagerProgress
  let onSelectPage: (Int) -> Void
  let onSelectInstrument: (MarketInstrumentFilter) -> Void

  var body: some View {
    let chips = sequence.filter { $0.instrument == currentInstrument }
    let firstChipPage = sequence.firstIndex { $0.instrument == currentInstrument } ?? 0

    VStack(spacing: 4) {
      FlareSegmentedControl(
        options: instruments,
        selected: currentInstrument,
        label: { instrument in
          switch instrument {
          case .perpetuals: "Perpetuals"
          case .spot: "Spot"
          case .predictions: "Predictions"
          }
        },
        onSelect: onSelectInstrument,
        position: segmentPosition
      )
      .padding(.horizontal, 24)

      FlareFilterChipsView(
        labels: chips.map(Self.chipLabel),
        selectedIndex: currentKey.flatMap { chips.firstIndex(of: $0) } ?? 0,
        onSelect: { chipIndex in
          guard chipIndex >= 0, chipIndex < chips.count,
            let index = sequence.firstIndex(of: chips[chipIndex])
          else { return }
          onSelectPage(index)
        },
        position: min(max(pager.position - CGFloat(firstChipPage), 0), CGFloat(max(0, chips.count - 1)))
      )
    }
  }

  /// Between two pages of different instruments, the segment thumb sits between their segments.
  private var segmentPosition: CGFloat? {
    guard !sequence.isEmpty else { return nil }
    let last = sequence.count - 1
    let position = min(max(pager.position, 0), CGFloat(last))
    let lower = Int(position.rounded(.down))
    let upper = min(lower + 1, last)
    guard let from = instruments.firstIndex(of: sequence[lower].instrument),
      let to = instruments.firstIndex(of: sequence[upper].instrument)
    else { return nil }
    let progress = position - CGFloat(lower)
    return CGFloat(from) + CGFloat(to - from) * progress
  }

  private static func chipLabel(_ key: MarketPageKey) -> String {
    if key.favoritesOnly { return "Watchlist" }
    if let category = key.category {
      return MarketsViewModelKt.marketCategoryLabel(category: category)
    }
    return "All"
  }
}
