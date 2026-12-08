import SharedLogic
import SwiftUI

struct TradeSheetsModifier: ViewModifier {
  let runtime: IosCalovanRuntime
  let state: TradeUiState
  let quote: MarketQuote
  @Binding var showTimeframes: Bool
  @Binding var showAlertsSheet: Bool
  @Binding var alertPrefillPrice: Double?
  @Binding var showStrategies: Bool
  @Binding var showAutoTrading: Bool
  @Binding var showRoomSheet: Bool
  @Binding var hadRoomOnSheetOpen: Bool
  let isGuestMode: Bool
  @Binding var sharePayload: SharePayload?
  let onIntent: (TradeIntent) -> Void
  var onJoinRoomInvite: ((String) -> Void)? = nil
  var onReturnToActiveRoom: ((TradeRoomState) -> Void)? = nil

  func body(content: Content) -> some View {
    let activeAccount = state.tradingAccountAddress ?? state.tradingKeyAddress

    content
      .background {
        Color.clear.sheet(isPresented: $showTimeframes) {
          ChartTimeframeSheetView(
            selected: state.timeframe,
            onSelect: { tf in
              onIntent(TradeIntentSelectTimeframe(timeframe: tf))
              showTimeframes = false
            },
            onDismiss: { showTimeframes = false }
          )
          .presentationDetents([.medium])
          .calovanSheetChrome()
        }
      }
      .background {
        Color.clear.sheet(
          isPresented: $showAlertsSheet,
          onDismiss: {
            onIntent(TradeIntentClearAlertError.shared)
            alertPrefillPrice = nil
          }
        ) {
          PriceAlertsSheetView(
            currentMarketId: quote.market.id,
            symbol: quote.market.symbol,
            markPrice: quote.markPrice,
            priceDecimals: quote.market.priceDecimals,
            initialPrice: alertPrefillPrice,
            inLiveRoom: state.room != nil,
            alerts: state.marketAlerts,
            activeAlerts: state.activeAlerts,
            maxActiveAlerts: state.maxActiveAlerts,
            alertBusy: state.alertBusy,
            alertError: state.alertError,
            alertCreatedSeq: state.alertCreatedSeq,
            onClearError: { onIntent(TradeIntentClearAlertError.shared) },
            onCreateAlert: { targetPrice, notifyRoom in
              onIntent(
                TradeIntentCreatePriceAlert(targetPrice: targetPrice, notifyRoom: notifyRoom))
            },
            onDeleteAlert: { alertId in
              onIntent(TradeIntentDeletePriceAlert(alertId: alertId))
            },
            onDismiss: { showAlertsSheet = false }
          )
          .presentationDetents([.medium, .large])
          .calovanSheetChrome()
        }
      }
      .background {
        Color.clear.sheet(isPresented: $showStrategies) {
          StrategiesSheetView(
            runtime: runtime,
            market: quote.market,
            timeframe: state.timeframe,
            account: activeAccount,
            onOpenAutoTrading: { showAutoTrading = true },
            onDismiss: { showStrategies = false }
          )
          .presentationDetents([.large])
          .calovanSheetChrome()
        }
      }
      .background {
        Color.clear.sheet(isPresented: $showAutoTrading) {
          AutoTradingSheetView(
            runtime: runtime,
            market: quote.market,
            timeframe: state.timeframe,
            account: activeAccount,
            onDismiss: { showAutoTrading = false }
          )
          .presentationDetents([.large])
          .calovanSheetChrome()
        }
      }
      .background {
        Color.clear.sheet(isPresented: $showRoomSheet) {
          TradeRoomSheetView(
            room: state.room,
            activeRoomElsewhere: state.activeRoomElsewhere,
            marketSymbol: quote.market.symbol,
            isSpot: quote.market.kind == .spot,
            isGuestMode: isGuestMode,
            roomBaseUrl: runtime.roomBaseUrl,
            currentVenueId: runtime.venue.descriptor.id,
            roomBusy: state.roomBusy,
            roomError: state.roomError,
            onStartRoom: { onIntent(TradeIntentStartRoom.shared) },
            onJoinRoom: { codeOrLink in
              if let onJoinRoomInvite {
                onJoinRoomInvite(codeOrLink)
              } else {
                onIntent(TradeIntentJoinRoom(codeOrLink: codeOrLink))
              }
            },
            onLeaveRoom: { onIntent(TradeIntentLeaveRoom.shared) },
            onEndRoomForEveryone: { onIntent(TradeIntentEndRoomForEveryone.shared) },
            onReturnToActiveRoom: { other in
              showRoomSheet = false
              if let onReturnToActiveRoom {
                onReturnToActiveRoom(other)
              } else if let marketId = other.marketId {
                onIntent(TradeIntentSelectMarket(marketAddress: marketId))
              }
            },
            onMoveRoomHere: {
              onIntent(TradeIntentSwitchRoomToCurrentMarket.shared)
              showRoomSheet = false
            },
            onSetPresenter: { id in onIntent(TradeIntentSetRoomPresenter(participantId: id)) },
            onFollowPresenter: { onIntent(TradeIntentFollowRoomPresenter.shared) },
            onSetHostOnlyDraw: { onIntent(TradeIntentSetRoomHostOnlyDraw(hostOnly: $0)) },
            onSetRoomLocked: { onIntent(TradeIntentSetRoomLocked(locked: $0)) },
            onClearDrawings: { onIntent(TradeIntentClearRoomDrawings.shared) },
            onMuteParticipant: { id in onIntent(TradeIntentMuteRoomParticipant(participantId: id))
            },
            onKickParticipant: { id in onIntent(TradeIntentKickRoomParticipant(participantId: id))
            },
            onUpdateDisplayName: { name in
              onIntent(TradeIntentUpdateRoomDisplayName(displayName: name))
            },
            onSetSharePosition: { onIntent(TradeIntentSetRoomSharePosition(share: $0)) },
            onSetHidePositionSize: { onIntent(TradeIntentSetRoomHidePositionSize(hideSize: $0)) },
            onSelectAudioDevice: { id in onIntent(TradeIntentSelectRoomAudioDevice(deviceId: id)) },
            onShareInvite: { payload in
              showRoomSheet = false
              sharePayload = payload
            },
            onClearError: { onIntent(TradeIntentClearRoomError.shared) },
            onDismiss: { showRoomSheet = false }
          )
          .presentationDetents(state.room != nil ? [.large] : [.medium, .large])
          .calovanSheetChrome()
        }
      }
      .onChange(of: state.room?.roomId) { oldValue, newValue in
        if showRoomSheet && !hadRoomOnSheetOpen && oldValue == nil && newValue != nil {
          showRoomSheet = false
        }
      }
      .background {
        Color.clear.sheet(item: $sharePayload) { payload in
          CalovanShareSheet(items: payload.items)
        }
      }
  }
}
