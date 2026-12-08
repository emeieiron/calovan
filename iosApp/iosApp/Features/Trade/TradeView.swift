import SharedLogic
import SwiftUI

struct TradeView: View {
  let sessionHost: IosCalovanSessionHost
  let initialVenueId: String
  var canonicalId: String? = nil
  let marketAddress: String?
  var roomId: String? = nil
  var isGuestMode: Bool = false
  let onBack: () -> Void
  let onOpenSetup: (_ venueId: String) -> Void
  var onOpenActivity: (() -> Void)? = nil
  let onFinishSetup: (_ venueId: String, _ need: SetupNeed) -> Void
  /// Called once when an order is confirmed, with the margin it put up.
  var onOrderPlaced: ((Double) -> Void)? = nil
  var onVenueSwitched: ((String) -> Void)? = nil

  @Environment(\.openURL) private var openURL

  @State private var activeVenueId: String
  @State private var activeMarketAddress: String?
  @State private var activeRoomId: String?
  @State private var showVenuePicker = false
  @State private var holder: ScopedViewModelHolder<TradeViewModel>? = nil
  @State private var preparedKey: String? = nil
  @State private var state: TradeUiState? = nil
  @State private var asset: AssetMetadata? = nil
  @State private var alertBanner: TriggeredAlertBanner? = nil
  @State private var recentRoomRecap: SessionRecap? = nil

  @State private var chartWindow = TradeChartWindow()
  @State var side: OrderSide = .buy
  @State private var trading = false
  @State private var reviewing = false
  @State private var exitsOpen = false
  @State private var showBook = false
  @State private var showTimeframes = false
  @State private var showAlertsSheet = false
  @State private var alertPrefillPrice: Double? = nil
  @State private var showStrategies = false
  @State private var showAutoTrading = false
  @State private var showRoomSheet = false
  @State private var selectedDrawingId: String? = nil
  @State private var hadRoomOnSheetOpen = false
  @State var sharePayload: SharePayload? = nil

  init(
    sessionHost: IosCalovanSessionHost,
    initialVenueId: String,
    canonicalId: String? = nil,
    marketAddress: String?,
    roomId: String? = nil,
    isGuestMode: Bool = false,
    onBack: @escaping () -> Void,
    onOpenSetup: @escaping (_ venueId: String) -> Void,
    onOpenActivity: (() -> Void)? = nil,
    onFinishSetup: @escaping (_ venueId: String, _ need: SetupNeed) -> Void,
    onOrderPlaced: ((Double) -> Void)? = nil,
    onVenueSwitched: ((String) -> Void)? = nil
  ) {
    self.sessionHost = sessionHost
    self.initialVenueId = initialVenueId
    self.canonicalId = canonicalId
    self.marketAddress = marketAddress
    self.roomId = roomId
    self.isGuestMode = isGuestMode
    self.onBack = onBack
    self.onOpenSetup = onOpenSetup
    self.onOpenActivity = onOpenActivity
    self.onFinishSetup = onFinishSetup
    self.onOrderPlaced = onOrderPlaced
    self.onVenueSwitched = onVenueSwitched
    _activeVenueId = State(initialValue: initialVenueId)
    _activeMarketAddress = State(initialValue: marketAddress)
    _activeRoomId = State(initialValue: roomId)
  }

  var runtime: IosCalovanRuntime {
    sessionHost.runtimeFor(venueId: activeVenueId)
  }

  private var effectiveCanonicalId: String? {
    if let canonicalId { return canonicalId }
    guard let id = activeMarketAddress else { return nil }
    return sessionHost.canonicalMarketForVenueListing(venueId: activeVenueId, marketId: id)?
      .canonicalId
      ?? sessionHost.resolveTradeTarget(canonicalIdOrMarketId: id, preferredVenueId: activeVenueId)?
        .canonicalId
  }

  private var venueOptions: [TradeVenueOption] {
    guard let cid = effectiveCanonicalId else { return [] }
    return sessionHost.tradeVenueOptions(canonicalId: cid, selectedVenueId: activeVenueId)
  }

  private var activeVenueStatus: VenueSetupStatus {
    sessionHost.venueSummaries.value.first(where: {
      $0.venueId.caseInsensitiveCompare(activeVenueId) == .orderedSame
    })?.setupStatus ?? .notConfigured
  }

  private func switchToVenueAndMarket(
    venueId: String,
    marketId: String?,
    roomId nextRoomId: String?
  ) {
    _ = sessionHost.focusRuntime(venueId: venueId)
    onVenueSwitched?(venueId)
    holder = nil
    preparedKey = nil
    state = nil
    trading = false
    reviewing = false
    exitsOpen = false
    chartWindow.reset()
    activeVenueId = venueId
    activeMarketAddress = marketId
    activeRoomId = nextRoomId
  }

  private func switchExecutionVenue(to option: TradeVenueOption) {
    guard
      option.venueId.caseInsensitiveCompare(activeVenueId) != .orderedSame
        || option.marketId != activeMarketAddress
    else { return }
    switchToVenueAndMarket(
      venueId: option.venueId,
      marketId: option.marketId,
      roomId: activeRoomId
    )
  }

  private func returnToActiveRoom(
    _ other: TradeRoomState,
    onIntent: (TradeIntent) -> Void
  ) {
    if let targetVenue = other.activeVenueId ?? other.hostVenueId,
      let matchedVenue = sessionHost.venueDescriptors.first(where: {
        $0.id.caseInsensitiveCompare(targetVenue) == .orderedSame
      })?.id,
      matchedVenue.caseInsensitiveCompare(activeVenueId) != .orderedSame
    {
      switchToVenueAndMarket(
        venueId: matchedVenue,
        marketId: other.marketId ?? other.marketSymbol,
        roomId: other.roomId
      )
    } else if let marketId = other.marketId {
      onIntent(TradeIntentSelectMarket(marketAddress: marketId))
    }
  }

  private func joinRoomFromSheet(
    _ rawInvite: String,
    onIntent: @escaping (TradeIntent) -> Void
  ) {
    guard let invite = TradeRoomInviteKt.parseRoomInvite(raw: rawInvite) else {
      onIntent(TradeIntentJoinRoom(codeOrLink: rawInvite))
      return
    }
    Task { @MainActor in
      let meta: RoomMetaDto? =
        (invite.venueId == nil || invite.marketId == nil)
        ? (try? await runtime.peekRoom(roomId: invite.roomId))
        : nil
      let rawTargetVenue = invite.venueId ?? meta?.venue
      if let rawTargetVenue,
        let matchedVenue = sessionHost.venueDescriptors.first(where: {
          $0.id.caseInsensitiveCompare(rawTargetVenue) == .orderedSame
        })?.id,
        matchedVenue.caseInsensitiveCompare(activeVenueId) != .orderedSame
      {
        showRoomSheet = false
        switchToVenueAndMarket(
          venueId: matchedVenue,
          marketId: meta?.marketId ?? meta?.marketSymbol ?? invite.marketId,
          roomId: invite.roomId
        )
      } else {
        onIntent(TradeIntentJoinRoom(codeOrLink: rawInvite))
      }
    }
  }

  private func currentStage(state: TradeUiState) -> TradeStage {
    if state.orderSent { return .result }
    if state.orderBusy { return .review }
    if reviewing && state.orderError != nil { return .failure }
    if reviewing { return .review }
    if trading { return .edit }
    return .market
  }

  private var sessionKey: String {
    "\(activeVenueId)|\(activeMarketAddress ?? "")|\(activeRoomId ?? "")"
  }

  /// Runs before the first frame: selecting a known market fills the state at once, so the page
  /// slides in already showing it instead of a placeholder that swaps out mid-transition.
  private func prepareSession() {
    guard preparedKey != sessionKey else { return }
    let activeRuntime = sessionHost.focusRuntime(venueId: activeVenueId)
    let scoped = ScopedViewModelHolder(runtime: activeRuntime) { $0.tradeViewModel() }
    holder = scoped
    preparedKey = sessionKey
    let vm = scoped.viewModel
    vm.onIntent(intent: TradeIntentSelectMarket(marketAddress: activeMarketAddress))
    if let activeRoomId {
      vm.onIntent(intent: TradeIntentJoinRoom(codeOrLink: activeRoomId))
    }
    state = vm.uiState.value
    resolveAsset()
  }

  /// Looks up only this market's asset, on the Kotlin side.
  private func resolveAsset() {
    asset = state?.quote.flatMap { runtime.assetMetadata(symbol: $0.market.symbol) }
  }

  var body: some View {
    let vm = holder?.viewModel

    VStack(spacing: 0) {
      if let state, let vm {
        let stage = currentStage(state: state)
        topHeaderBar(state: state, stage: stage, onIntent: vm.onIntent)

        if let quote = state.quote {
          TradeSurfaceLayoutView(
            stage: stage,
            pullEnabled: stage != .market && !state.orderBusy,
            onPullReturn: { handleBack(state: state, stage: stage, onIntent: vm.onIntent) },
            context: {
              let draftOverlay: DraftOrderOverlay? = {
                guard stage == .edit else { return nil }
                let est = state.orderEstimate(side: side)
                return DraftOrderOverlay(
                  entryPrice: est.map { KotlinDouble(double: $0.entryPrice) }
                    ?? state.entryPrice(side: side).flatMap(Double.init).map {
                      KotlinDouble(double: $0)
                    },
                  takeProfitPrice: quote.market.kind == .spot
                    ? nil
                    : Double(state.takeProfitInput).map { KotlinDouble(double: $0) },
                  stopLossPrice: quote.market.kind == .spot
                    ? nil
                    : Double(state.stopLossInput).map { KotlinDouble(double: $0) },
                  estLiquidationPrice: est?.estLiquidationPrice,
                  isLong: side == .buy
                )
              }()

              TradeMarketContextView(
                state: state,
                stage: stage,
                window: chartWindow,
                draftOverlay: draftOverlay,
                allowChartDoubleTap: { point in
                  guard stage == .market, state.room?.editingDrawings != true else { return false }
                  if let room = state.room, let metrics = chartWindow.plotMetrics {
                    let hit = RoomDrawingGeometryKt.findDrawingTarget(
                      drawings: room.drawings,
                      metrics: metrics,
                      pointer: ChartPoint(x: Float(point.x), y: Float(point.y)),
                      handleHitRadiusPx: 28,
                      bodyHitRadiusPx: 18,
                      minSetupWidthPx: 36
                    )
                    if hit != nil { return false }
                  }
                  return true
                },
                onChartHoldToDraw: (stage == .market && state.room != nil
                  && state.room?.editingDrawings != true)
                  ? {
                    guard let room = state.room else { return }
                    selectedDrawingId = nil
                    if room.canEditDrawings {
                      vm.onIntent(intent: TradeIntentSetRoomDrawingEdit(editing: true))
                    } else {
                      vm.onIntent(intent: TradeIntentRoomDrawingLockedHint.shared)
                    }
                  } : nil,
                onReachHistoryStart: { vm.onIntent(intent: TradeIntentLoadOlderCandles.shared) },
                onViewportChanged: { rightTimeMs, visibleCandles, isUserGesture in
                  vm.onIntent(
                    intent: TradeIntentLocalChartViewportChanged(
                      rightTimeMs: rightTimeMs,
                      visibleCandles: visibleCandles,
                      isUserGesture: isUserGesture
                    ))
                },
                onToggleStyle: {
                  vm.onIntent(
                    intent: TradeIntentSelectChartStyle(style: state.chartStyle.flipped()))
                },
                onConfirmPositionEdit: { edit in
                  if edit.line is ChartEditableLinePositionTp {
                    vm.onIntent(
                      intent: TradeIntentUpdatePositionTpSlFromChart(
                        takeProfit: KotlinDouble(double: edit.newPrice),
                        stopLoss: nil
                      ))
                  } else if edit.line is ChartEditableLinePositionSl {
                    vm.onIntent(
                      intent: TradeIntentUpdatePositionTpSlFromChart(
                        takeProfit: nil,
                        stopLoss: KotlinDouble(double: edit.newPrice)
                      ))
                  } else if let limitLine = edit.line as? ChartEditableLineLimitOrderLine {
                    vm.onIntent(
                      intent: TradeIntentReplaceLimitOrderFromChart(
                        order: limitLine.order,
                        newPrice: edit.newPrice
                      ))
                  }
                },
                onDismissPositionNotice: {
                  vm.onIntent(intent: TradeIntentClearChartPositionNotice.shared)
                }
              ) {
                if stage == .market, let room = state.room {
                  TradeRoomOverlayView(
                    room: room,
                    window: chartWindow,
                    candles: state.candles,
                    markPrice: quote.markPrice,
                    showTradeActions: !isGuestMode,
                    selectedDrawingId: $selectedDrawingId,
                    onIntent: vm.onIntent,
                    onUsePositionSetup: { setup in
                      vm.onIntent(intent: TradeIntentApplyPositionSetup(setup: setup))
                      side = setup.isLong ? .buy : .sell
                      exitsOpen = true
                      selectedDrawingId = nil
                      trading = true
                    },
                    onSharePositionSetup: { setup in
                      sharePositionSetup(setup: setup, state: state, quote: quote, room: room)
                    },
                    onCreateAlertAtPrice: { price in
                      alertPrefillPrice = price
                      showAlertsSheet = true
                    }
                  )
                }
              }
            },
            bodyContent: {
              stageBodyView(state: state, quote: quote, stage: stage, onIntent: vm.onIntent)
            },
            actionBar: {
              actionBarView(state: state, quote: quote, stage: stage, onIntent: vm.onIntent)
            }
          )
          .modifier(
            TradeSheetsModifier(
              runtime: runtime,
              state: state,
              quote: quote,
              showTimeframes: $showTimeframes,
              showAlertsSheet: $showAlertsSheet,
              alertPrefillPrice: $alertPrefillPrice,
              showStrategies: $showStrategies,
              showAutoTrading: $showAutoTrading,
              showRoomSheet: $showRoomSheet,
              hadRoomOnSheetOpen: $hadRoomOnSheetOpen,
              isGuestMode: isGuestMode,
              sharePayload: $sharePayload,
              onIntent: vm.onIntent,
              onJoinRoomInvite: { rawInvite in
                joinRoomFromSheet(rawInvite, onIntent: vm.onIntent)
              },
              onReturnToActiveRoom: { other in
                returnToActiveRoom(other, onIntent: vm.onIntent)
              }
            ))
        } else if state.error != nil {
          Spacer()
          EmptyStateView(title: "Market data unavailable", message: state.error ?? "")
          Spacer()
        } else {
          loadingSkeleton
        }
      } else {
        BackBar(title: "Market", onBack: onBack)
        loadingSkeleton
      }
    }
    .background(CalovanColors.canvas.ignoresSafeArea())
    .onAppear(perform: prepareSession)
    .task(id: sessionKey) {
      prepareSession()
      guard let vm = holder?.viewModel else { return }

      await withTaskGroup(of: Void.self) { group in
        group.addTask {
          await collectStateFlow(vm.uiState) { newState in
            let wasCommitted =
              state?.orderSent == true && state?.transaction is ActionStateCommitted
            if newState.orderSent, newState.transaction is ActionStateCommitted, !wasCommitted {
              let estimate = newState.orderEstimate(side: side)
              onOrderPlaced?(estimate?.margin ?? estimate?.value ?? 0)
            }
            let prevMarketId = state?.quote?.market.id
            let prevTimeframe = state?.timeframe
            state = newState
            if newState.quote?.market.id != prevMarketId {
              resolveAsset()
            }
            if newState.quote?.market.id != prevMarketId || newState.timeframe != prevTimeframe {
              chartWindow.reset()
            }
          }
        }
        group.addTask {
          try? await vm.followLiveChart()
        }
        group.addTask {
          try? await vm.followMarketDetails()
        }
        group.addTask {
          // The catalog arrives once after launch; re-resolve when it does.
          await collectStateFlow(runtime.assetCatalog.assets) { _ in
            resolveAsset()
          }
        }
        if let monitor = runtime.priceAlertMonitor {
          group.addTask {
            await collectStateFlow(monitor.latestBanner) { banner in
              alertBanner = banner
            }
          }
        }
        group.addTask {
          await collectStateFlow(runtime.activeRoomController.lastRoomRecap) { recap in
            recentRoomRecap = recap
          }
        }
      }
    }
    .onDisappear {
      holder = nil
      preparedKey = nil
    }
    .sheet(isPresented: $showVenuePicker) {
      TradeVenuePickerSheet(
        symbol: state?.quote?.market.symbol ?? "Market",
        options: venueOptions,
        onSelect: { option in switchExecutionVenue(to: option) },
        onDismiss: { showVenuePicker = false }
      )
      .presentationDetents([.medium, .large])
      .calovanSheetChrome()
    }
  }

  @ViewBuilder
  private func topHeaderBar(
    state: TradeUiState,
    stage: TradeStage,
    onIntent: @escaping (TradeIntent) -> Void
  ) -> some View {
    let identity = state.quote.map { quote in
      AssetIdentityKt.resolveAssetIdentity(
        symbol: quote.market.symbol,
        fallbackName: quote.market.displayName,
        metadata: asset
      )
    }
    let kindLabel = state.quote?.market.kind == .spot ? "Spot" : "Perp"

    HStack(spacing: 6) {
      Button {
        handleBack(state: state, stage: stage, onIntent: onIntent)
      } label: {
        Image(systemName: "chevron.left")
          .font(.system(size: 18, weight: .medium))
          .foregroundStyle(CalovanColors.textPrimary)
          .frame(width: 36, height: 40)
      }
      .buttonStyle(.calovanPress)
      .accessibilityLabel("Back")
      .disabled(state.orderBusy)

      if stage == .review {
        Text(state.orderBusy ? "Submitting order" : "Review order")
          .font(CalovanTypography.titleLarge)
          .foregroundStyle(CalovanColors.textPrimary)
          .lineLimit(1)
          .transition(.opacity)
      } else if let identity {
        HStack(alignment: .center, spacing: 10) {
          CalovanAssetIconView(
            symbol: identity.symbol,
            iconUrl: identity.iconUrl,
            iconSha256: identity.iconSha256,
            size: 32
          )
          VStack(alignment: .leading, spacing: 1) {
            Text(identity.name)
              .font(CalovanTypography.titleMedium)
              .foregroundStyle(CalovanColors.textPrimary)
              .lineLimit(1)
            Text("\(identity.symbol) · \(kindLabel)")
              .font(CalovanTypography.labelSmall)
              .foregroundStyle(CalovanColors.textSecondary)
              .lineLimit(1)
          }
        }
        .layoutPriority(0)
      } else {
        Text("Market")
          .font(CalovanTypography.titleLarge)
          .foregroundStyle(CalovanColors.textPrimary)
          .lineLimit(1)
      }

      Spacer(minLength: 8)

      if stage == .review && !state.orderBusy {
        HStack(spacing: 8) {
          if let room = state.room {
            CompactMicButtonView(muted: room.micMuted) {
              onIntent(TradeIntentToggleRoomMic.shared)
            }
          }
          Button("Edit") {
            reviewing = false
          }
          .font(CalovanTypography.labelLarge)
          .foregroundStyle(CalovanColors.positive)
          .padding(.trailing, 4)
        }
      } else if stage != .review {
        HStack(spacing: 6) {
          if state.quote != nil {
            TradeVenueHeaderPill(
              venueName: runtime.venue.descriptor.displayName,
              status: activeVenueStatus,
              canSwitch: venueOptions.count > 1,
              action: { showVenuePicker = true }
            )
            .layoutPriority(1)
          }

          if stage == .market {
            if let room = state.room, room.canEditDrawings {
              Button {
                selectedDrawingId = nil
                onIntent(TradeIntentToggleRoomDrawingEdit.shared)
              } label: {
                Image(systemName: room.editingDrawings ? "pencil.circle.fill" : "pencil.circle")
                  .font(.system(size: 19, weight: .medium))
                  .foregroundStyle(
                    room.editingDrawings ? CalovanColors.indicatorCyan : CalovanColors.textSecondary
                  )
                  .frame(minWidth: 36, minHeight: 40)
              }
              .buttonStyle(.calovanPress)
              .accessibilityLabel(room.editingDrawings ? "Exit drawing mode" : "Draw on chart")
            }

            Button {
              hadRoomOnSheetOpen = (state.room != nil)
              showRoomSheet = true
            } label: {
              HStack(spacing: 6) {
                if let room = state.room {
                  RoomLiveDotView(connected: room.connected)
                  RoomAvatarStackView(
                    participants: room.participants,
                    activeSpeakerId: room.activeSpeakerId
                  )
                } else if let other = state.activeRoomElsewhere {
                  Circle()
                    .fill(other.connected ? CalovanColors.positive : CalovanColors.warning)
                    .frame(width: 7, height: 7)
                  Text(other.marketSymbol ?? "Live room")
                    .font(CalovanTypography.labelSmall)
                    .foregroundStyle(CalovanColors.textPrimary)
                    .lineLimit(1)
                } else {
                  Image(systemName: "person.2")
                    .font(.system(size: 17, weight: .medium))
                    .foregroundStyle(CalovanColors.textPrimary)
                }
              }
              .frame(minWidth: 38, minHeight: 40)
              .padding(.horizontal, state.activeRoomElsewhere != nil && state.room == nil ? 6 : 0)
            }
            .buttonStyle(.calovanPress)
            .accessibilityLabel(state.room != nil ? "Manage live room" : "Start or join live room")
          } else if let room = state.room {
            CompactMicButtonView(muted: room.micMuted) {
              onIntent(TradeIntentToggleRoomMic.shared)
            }
          } else {
            Button {
              hadRoomOnSheetOpen = false
              showRoomSheet = true
            } label: {
              Image(systemName: "person.2")
                .font(.system(size: 17, weight: .medium))
                .foregroundStyle(CalovanColors.textPrimary)
                .frame(minWidth: 38, minHeight: 40)
            }
            .buttonStyle(.calovanPress)
            .accessibilityLabel("Start or join live room")
          }
        }
      }
    }
    .padding(.leading, CalovanSpacing.md)
    .padding(.trailing, CalovanSpacing.lg)
    .padding(.vertical, CalovanSpacing.sm)
    .animation(CalovanMotion.enter(0.2), value: stage)
  }

  @ViewBuilder
  private func stageBodyView(
    state: TradeUiState,
    quote: MarketQuote,
    stage: TradeStage,
    onIntent: @escaping (TradeIntent) -> Void
  ) -> some View {
    GeometryReader { geo in
      let editorMinHeight = max(120, geo.size.height - 24)
      ScrollViewReader { proxy in
        ScrollView(showsIndicators: false) {
          VStack(alignment: .leading, spacing: 0) {
            Color.clear
              .frame(height: 0)
              .id("trade-body-top")

            Group {
              switch stage {
              case .market:
                marketBodyContent(state: state, quote: quote, onIntent: onIntent)
              case .edit:
                OrderEditorView(
                  state: state,
                  side: side,
                  onSideChange: { side = $0 },
                  onIntent: onIntent,
                  exitsOpen: $exitsOpen
                )
                .frame(minHeight: editorMinHeight, alignment: .topLeading)
              case .review:
                OrderReviewStatusView(
                  state: state,
                  side: side,
                  venue: runtime.venue.descriptor,
                  minHeight: editorMinHeight
                )
              case .failure:
                OrderFailureView(state: state, side: side, minHeight: editorMinHeight) {
                  reviewing = false
                }
              case .result:
                let committed = state.transaction as? ActionStateCommitted
                OrderResultView(
                  state: state,
                  side: side,
                  venue: runtime.venue.descriptor,
                  minHeight: editorMinHeight,
                  onShareRecap: committed == nil
                    ? nil
                    : {
                      shareCommittedOrderRecap(state: state, quote: quote)
                    },
                  onOpenActivity: onOpenActivity.map { open in
                    {
                      returnToMarket(state: state, onIntent: onIntent)
                      open()
                    }
                  },
                  onViewTransaction: committed.flatMap { tx in
                    runtime.explorer.url(hash: tx.reference).flatMap(URL.init(string:)).map { url in
                      { openURL(url) }
                    }
                  }
                )
              }
            }
            .padding(.horizontal, 24)
            .padding(.top, stage == .market ? 12 : 0)
            .padding(.bottom, 24)
            .animation(CalovanMotion.enter(0.18), value: stage)
          }
        }
        .onChange(of: stage) { _, _ in
          proxy.scrollTo("trade-body-top", anchor: .top)
        }
      }
    }
  }

  private func marketBodyContent(
    state: TradeUiState,
    quote: MarketQuote,
    onIntent: @escaping (TradeIntent) -> Void
  ) -> some View {
    let hasActiveAlert = state.marketAlerts.contains(where: \.enabled)

    return VStack(alignment: .leading, spacing: 0) {
      HStack(spacing: 8) {
        ChartStyleToggleView(style: state.chartStyle) {
          onIntent(TradeIntentSelectChartStyle(style: state.chartStyle.flipped()))
        }
        ChartTimeframeButtonView(timeframe: state.timeframe) {
          showTimeframes = true
        }
        Spacer()
        IndicatorChip(
          text: "RSI",
          selected: state.showRsi,
          color: CalovanColors.indicatorCyan,
          action: { onIntent(TradeIntentToggleRsi.shared) }
        )
        IndicatorChip(
          text: "MACD",
          selected: state.showMacd,
          color: CalovanColors.indicatorOrange,
          action: { onIntent(TradeIntentToggleMacd.shared) }
        )
        Button {
          alertPrefillPrice = nil
          showAlertsSheet = true
        } label: {
          Image(systemName: hasActiveAlert ? "bell.fill" : "bell")
            .font(.system(size: 14, weight: .semibold))
            .foregroundStyle(
              hasActiveAlert ? CalovanColors.indicatorOrange : CalovanColors.textSecondary
            )
            .frame(width: 34, height: 34)
            .background(hasActiveAlert ? CalovanColors.elevated : Color.clear)
            .clipShape(Circle())
            .overlay(
              Circle().stroke(
                hasActiveAlert
                  ? CalovanColors.indicatorOrange.opacity(0.55) : CalovanColors.borderDefault,
                lineWidth: 1
              )
            )
        }
        .buttonStyle(.calovanPress)
        .accessibilityLabel("Price alerts")
      }
      .frame(minHeight: 44)

      if let alertBanner {
        let verb =
          alertBanner.direction.caseInsensitiveCompare("ABOVE") == .orderedSame ? "above" : "below"
        Button {
          runtime.priceAlertMonitor?.dismissBanner()
        } label: {
          ActionNoticeView(
            message:
              "\(alertBanner.symbol) crossed \(verb) \(MarketsRepositoryKt.formatPrice(value: alertBanner.targetPrice))",
            tone: .info
          )
        }
        .buttonStyle(.calovanPress)
        .padding(.top, 8)
      }

      if let recentRoomRecap {
        roomRecapBannerView(recap: recentRoomRecap)
      }

      TradeIndicatorsView(
        candles: state.candles,
        window: chartWindow,
        showRsi: state.showRsi,
        showMacd: state.showMacd
      )

      if let err = state.error, !state.stale {
        ActionNoticeView(message: err, tone: .alert)
          .padding(.top, 16)
      }
      if let orderErr = state.orderError {
        ActionNoticeView(message: orderErr, tone: .alert)
          .padding(.top, 16)
      }

      if !isGuestMode {
        ActionRow(
          title: "Strategies",
          subtitle: "Independent signals · optional Jev confluence",
          action: { showStrategies = true }
        )
        .padding(.top, 8)
      }

      MarketInformationView(state: state, quote: quote, showBook: $showBook)
    }
  }

  @ViewBuilder
  private func actionBarView(
    state: TradeUiState,
    quote: MarketQuote,
    stage: TradeStage,
    onIntent: @escaping (TradeIntent) -> Void
  ) -> some View {
    let inputError = state.orderInputError(side: side)
    let actionsUnavailable = state.capabilities.unavailableReason(kind: .trading)
    let twapUnavailable =
      (stage == .edit && state.orderType == .twap)
      ? state.capabilities.unavailableReason(kind: .twap)
      : nil
    let setupNeed =
      (actionsUnavailable == state.setupNeed?.reason)
      ? state.setupNeed
      : nil
    let needsAccountSetup = setupNeed != nil || state.tradingKeyAddress == nil

    let enabled: Bool = {
      if stage == .review && state.orderFeesNeedRetry {
        return !state.orderBusy && !state.feeReviewLoading
      }
      switch stage {
      case .market:
        return isGuestMode || needsAccountSetup || (!state.orderBusy && actionsUnavailable == nil)
      case .result:
        return !state.orderBusy
      case .edit:
        if needsAccountSetup {
          return !state.orderBusy && twapUnavailable == nil
        }
        return state.tradingEnabled && inputError == nil && !state.sizeInput.isEmpty
          && twapUnavailable == nil && !state.orderBusy && !state.feeReviewLoading
          && (state.orderType != .limit || !state.limitPriceInput.isEmpty)
      case .review, .failure:
        return state.tradingEnabled && inputError == nil && !state.sizeInput.isEmpty
          && twapUnavailable == nil && !state.orderBusy && !state.feeReviewLoading
          && (state.orderType != .limit || !state.limitPriceInput.isEmpty)
      }
    }()

    let actionLabel: String = {
      switch stage {
      case .market:
        if isGuestMode { return "Set up wallet to trade" }
        return "Trade \(quote.market.symbol)"
      case .edit:
        return "Review order"
      case .review:
        if state.orderBusy { return "Placing your order…" }
        if state.orderFeesNeedRetry { return "Retry" }
        return "Confirm \(side == .buy ? "buy" : "sell")"
      case .result:
        return "Done"
      case .failure:
        return "Review order"
      }
    }()

    let notice: String? = {
      if isGuestMode && stage == .market { return nil }
      if stage == .market { return needsAccountSetup ? nil : actionsUnavailable }
      return twapUnavailable
    }()

    let prefetchKey =
      "\(stage == .edit && enabled && !needsAccountSetup)|\(side)|\(state.sizeInput)|\(state.limitPriceInput)|\(state.orderType)|\(state.leverage)|\(state.takeProfitInput)|\(state.stopLossInput)|\(state.twapDurationMinutesInput)|\(state.twapFrequencyMinutesInput)"

    VStack(spacing: 0) {
      Divider().overlay(CalovanColors.borderSubtle)
      if let notice {
        Text(notice)
          .font(CalovanTypography.bodySmall)
          .foregroundStyle(CalovanColors.textSecondary)
          .frame(maxWidth: .infinity, alignment: .leading)
          .padding(.horizontal, 24)
          .padding(.top, 10)
      }

      let performPrimaryAction: () -> Void = {
        switch stage {
        case .market:
          if isGuestMode {
            onOpenSetup(activeVenueId)
          } else {
            // Let users explore the order composer freely; intelligent setup triggers on order review.
            trading = true
          }
        case .edit:
          if let setupNeed {
            onFinishSetup(activeVenueId, setupNeed)
          } else if state.tradingKeyAddress == nil {
            onOpenSetup(activeVenueId)
          } else {
            reviewing = true
            onIntent(TradeIntentPrepareOrderFees(side: side))
          }
        case .review:
          if !state.feeReviewPrepared || state.orderFeesNeedRetry {
            onIntent(TradeIntentPrepareOrderFees(side: side))
          } else {
            onIntent(TradeIntentSubmit(side: side))
          }
        case .result:
          returnToMarket(state: state, onIntent: onIntent)
        case .failure:
          onIntent(TradeIntentPrepareOrderFees(side: side))
        }
      }

      if stage == .market, let room = state.room {
        RoomTradeCompoundButtonView(
          text: actionLabel,
          micMuted: room.micMuted,
          onToggleMic: { onIntent(TradeIntentToggleRoomMic.shared) },
          onTradeClick: performPrimaryAction,
          enabled: enabled,
          working: state.orderBusy
        )
        .padding(.horizontal, 24)
        .padding(.vertical, 12)
      } else {
        CalovanButton(
          text: actionLabel,
          action: performPrimaryAction,
          enabled: enabled,
          working: state.orderBusy
        )
        .padding(.horizontal, 24)
        .padding(.vertical, 12)
      }
    }
    .background(CalovanColors.canvas)
    .task(id: prefetchKey) {
      guard stage == .edit && enabled && !needsAccountSetup else { return }
      try? await Task.sleep(for: .milliseconds(500))
      guard !Task.isCancelled else { return }
      onIntent(TradeIntentPrefetchOrderFees(side: side))
    }
  }

  private func handleBack(
    state: TradeUiState, stage: TradeStage, onIntent: @escaping (TradeIntent) -> Void
  ) {
    guard !state.orderBusy else { return }
    if stage == .market && state.room?.editingDrawings == true {
      onIntent(TradeIntentSetRoomDrawingEdit(editing: false))
    } else if stage == .market {
      onBack()
    } else if stage == .review || stage == .failure {
      reviewing = false
    } else {
      returnToMarket(state: state, onIntent: onIntent)
    }
  }

  private func returnToMarket(state: TradeUiState, onIntent: @escaping (TradeIntent) -> Void) {
    if state.orderSent {
      onIntent(TradeIntentDismissOrderReceipt.shared)
    }
    reviewing = false
    trading = false
  }

  private var loadingSkeleton: some View {
    VStack(alignment: .leading, spacing: 16) {
      CalovanSkeletonBox(width: 180, height: 32)
      CalovanSkeletonBox(height: 240)
      CalovanSkeletonBox(height: 52)
      Spacer()
    }
    .padding(24)
    .frame(maxWidth: .infinity, maxHeight: .infinity)
  }
}
