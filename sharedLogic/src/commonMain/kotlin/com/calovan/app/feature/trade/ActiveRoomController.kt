package com.calovan.app.feature.trade

import com.calovan.app.core.runSuspendCatching
import com.calovan.app.data.AccountRepository
import com.calovan.app.data.MarketQuote
import com.calovan.app.data.MarketsRepository
import com.calovan.app.data.WalletRepository
import com.calovan.app.store.AppPreferences
import com.calovan.app.venue.VenueDescriptor
import com.calovan.app.venue.model.ChartTimeframe
import kotlin.time.Clock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

internal sealed interface RoomUndoEntry {
  data class Created(val drawing: SyncedChartDrawing) : RoomUndoEntry

  data class Modified(val previous: SyncedChartDrawing, val current: SyncedChartDrawing) :
    RoomUndoEntry

  data class Deleted(val drawing: SyncedChartDrawing) : RoomUndoEntry
}

private val UnsafeIdentityChars = Regex("[^A-Za-z0-9_-]")

/**
 * Live venue dependencies bound to the process-scoped [ActiveRoomController]. Re-binding this
 * context when the trader switches venues keeps the single room WebSocket and voice session alive
 * while re-targeting market resolution and self-position sync to the newly focused venue.
 */
data class RoomVenueContext(
  val venue: VenueDescriptor,
  val markets: MarketsRepository,
  val accounts: AccountRepository,
  val wallets: WalletRepository,
  val preferences: AppPreferences,
)

/**
 * Process-scoped owner for the active collaborative trading room so WebSocket sync, RealtimeKit
 * voice, undo history, and presenter state survive navigating between tabs, switching execution
 * venues on Trade, and brief background transitions such as opening the system share sheet.
 */
class ActiveRoomController(
  private val roomClient: TradeRoomClient?,
  markets: MarketsRepository,
  accounts: AccountRepository,
  wallets: WalletRepository,
  preferences: AppPreferences,
  venue: VenueDescriptor,
) {
  private val initialContext =
    RoomVenueContext(
      venue = venue,
      markets = markets,
      accounts = accounts,
      wallets = wallets,
      preferences = preferences,
    )
  private val venueContextFlow = MutableStateFlow(initialContext)
  private val touchedPreferences = MutableStateFlow(listOf(preferences))

  private val currentContext: RoomVenueContext
    get() = venueContextFlow.value
  private val markets: MarketsRepository
    get() = currentContext.markets
  private val accounts: AccountRepository
    get() = currentContext.accounts
  private val wallets: WalletRepository
    get() = currentContext.wallets
  private val preferences: AppPreferences
    get() = currentContext.preferences
  private val venue: VenueDescriptor
    get() = currentContext.venue

  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

  private val mutableRoom = MutableStateFlow<TradeRoomState?>(null)
  val room: StateFlow<TradeRoomState?> = mutableRoom.asStateFlow()

  private val mutableLastRoomRecap = MutableStateFlow<SessionRecap?>(null)
  val lastRoomRecap: StateFlow<SessionRecap?> = mutableLastRoomRecap.asStateFlow()

  private val mutableBusy = MutableStateFlow(false)
  val roomBusy: StateFlow<Boolean> = mutableBusy.asStateFlow()

  private val mutableError = MutableStateFlow<String?>(null)
  val roomError: StateFlow<String?> = mutableError.asStateFlow()

  private val mutableVoiceCommands = MutableSharedFlow<RoomVoiceCommand>(extraBufferCapacity = 16)
  val voiceCommands: SharedFlow<RoomVoiceCommand> = mutableVoiceCommands.asSharedFlow()

  private val mutableViewportSyncTarget = MutableStateFlow<RoomViewportSyncTarget?>(null)
  val viewportSyncTarget: StateFlow<RoomViewportSyncTarget?> =
    mutableViewportSyncTarget.asStateFlow()

  private val mutableMarketNavigationEvents =
    MutableSharedFlow<Pair<String, String>>(extraBufferCapacity = 4)
  val marketNavigationEvents: SharedFlow<Pair<String, String>> =
    mutableMarketNavigationEvents.asSharedFlow()

  private val fallbackNonce = Clock.System.now().toEpochMilliseconds().toString(16)
  private var roomJob: Job? = null
  private var roomSocketJob: Job? = null
  private var recentDeleteClearJob: Job? = null
  private var noticeClearJob: Job? = null
  private var calloutClearJob: Job? = null
  private var alertBannerClearJob: Job? = null
  private val voice = ActiveRoomVoice(roomClient, scope, mutableRoom, mutableVoiceCommands)
  private val pointerExpiryJobs = mutableMapOf<String, Job>()
  private val reactionExpiryJobs = mutableMapOf<String, Job>()
  private val roomOutgoing = MutableSharedFlow<RoomSocketCommand>(extraBufferCapacity = 64)
  private val pendingDrawingSyncJobs = mutableMapOf<String, Job>()
  private val lastDrawingSyncAt = mutableMapOf<String, Long>()
  private var lastViewportSyncAtMs = 0L
  private var lastPointerSyncAtMs = 0L
  private var pendingViewportJob: Job? = null
  private var lastSyncedSelfPosition: SyncedRoomPosition? = null
  private var localDraggingDrawingId: String? = null
  private var dragInitialDrawing: SyncedChartDrawing? = null
  private val dirtyUpserts = mutableMapOf<String, SyncedChartDrawing>()
  private val dirtyRemovals = mutableSetOf<String>()
  private val undoStack = mutableListOf<RoomUndoEntry>()
  private var syncGeneration = 0L
  private var roomJoinedAtMs: Long? = null
  private var peakParticipantCount: Int = 1
  // The server lets a host who left back in only with their original token.
  private val leftRoomTokens = MutableStateFlow<Map<String, String>>(emptyMap())

  init {
    startContextObserver()
  }

  /**
   * Re-binds this process-scoped controller to [context] when the trader focuses another venue on
   * Trade, keeping the active room WebSocket and voice session alive uninterrupted.
   */
  fun bindVenueContext(context: RoomVenueContext) {
    val previous = venueContextFlow.value
    if (
      previous.venue.id.equals(context.venue.id, ignoreCase = true) &&
        previous.markets === context.markets &&
        previous.accounts === context.accounts
    ) {
      return
    }
    touchedPreferences.update { list ->
      if (list.any { it === context.preferences }) list else list + context.preferences
    }
    venueContextFlow.value = context
    rebindActiveRoomToContext(context)
  }

  private fun rebindActiveRoomToContext(context: RoomVenueContext) {
    val active = mutableRoom.value ?: return
    val quotes = context.markets.catalog.value.quotes
    val resolvedQuote = resolveRoomMarketQuote(quotes, active.marketId, active.marketSymbol) ?: return
    val nextVenueId = context.venue.id.lowercase()
    mutableRoom.update { state ->
      val current = state?.takeIf { it.roomId == active.roomId } ?: return@update state
      current.copy(
        marketId = resolvedQuote.market.id,
        marketSymbol = resolvedQuote.market.symbol,
        activeVenueId = nextVenueId,
      )
    }
  }

  @OptIn(ExperimentalCoroutinesApi::class)
  private fun startContextObserver() {
    scope.launch {
      venueContextFlow
        .flatMapLatest { ctx ->
          combine(
            ctx.accounts.snapshot,
            ctx.markets.catalog,
            ctx.preferences.values,
            mutableRoom.map { it?.roomId to it?.marketId }.distinctUntilChanged(),
          ) { _, catalog, prefs, roomKey ->
            Triple(ctx, catalog, prefs to roomKey)
          }
        }
        .collect { (ctx, catalog, prefsAndKey) ->
          val (prefs, roomKey) = prefsAndKey
          val active = mutableRoom.value ?: return@collect
          if (active.roomId != roomKey.first) return@collect
          val resolvedQuote =
            resolveRoomMarketQuote(
              catalog.quotes,
              active.marketId,
              active.marketSymbol,
            )
          val nextVenueId = ctx.venue.id.lowercase()
          // If this venue's catalog is loaded and does not list the room's market, leave the room
          // anchored to its last matched venue so viewing an unrelated market never clears self pos.
          if (catalog.quotes.isNotEmpty() && resolvedQuote == null) {
            return@collect
          }
          val resolvedMarketId =
            resolvedQuote?.market?.id
              ?: active.marketId?.takeIf {
                active.activeVenueId == null ||
                  active.activeVenueId.equals(nextVenueId, ignoreCase = true)
              }
          val nextSelfPos =
            if (prefs.roomSharePosition && resolvedMarketId != null) {
              buildSelfRoomPosition(
                marketId = resolvedMarketId,
                selfId = active.participantId,
                hideSize = prefs.roomHidePositionSize,
                ctx = ctx,
              )
            } else {
              null
            }
          mutableRoom.update { state ->
            val current = state?.takeIf { it.roomId == active.roomId } ?: return@update state
            val others = current.positions.filterNot { it.isSelf }
            val nextPositions = if (nextSelfPos != null) listOf(nextSelfPos) + others else others
            current.copy(
              marketId = resolvedQuote?.market?.id ?: current.marketId,
              marketSymbol = resolvedQuote?.market?.symbol ?: current.marketSymbol,
              activeVenueId = if (resolvedQuote != null) nextVenueId else current.activeVenueId,
              sharePosition = prefs.roomSharePosition,
              hidePositionSize = prefs.roomHidePositionSize,
              selfDisplayName = prefs.roomDisplayName ?: current.selfDisplayName,
              positions = nextPositions,
            )
          }
          if (nextSelfPos != lastSyncedSelfPosition) {
            lastSyncedSelfPosition = nextSelfPos
            roomOutgoing.tryEmit(RoomSocketCommand.SyncPosition(nextSelfPos))
          }
        }
    }
  }

  fun startRoom(
    marketId: String,
    marketSymbol: String?,
    timeframe: ChartTimeframe,
  ) {
    val client = roomClient
    if (client == null) {
      mutableError.value = "Live rooms are unavailable right now."
      return
    }
    if (mutableRoom.value != null) leaveRoom()
    roomJob?.cancel()
    mutableBusy.value = true
    mutableError.value = null
    roomJob = scope.launch {
      val participantId = resolveParticipantId()
      val prefs = preferences.values.first()
      val avatarSeed = participantId.hashCode()
      runSuspendCatching {
        client.createRoom(
          CreateRoomRequestDto(
            marketId = marketId,
            marketSymbol = marketSymbol,
            participantId = participantId,
            avatarSeed = avatarSeed,
            displayName = prefs.roomDisplayName,
            venue = venue.id,
            timeframe = timeframe.name,
          ),
        )
      }
        .onSuccess { joined ->
          applyJoinedRoom(joined, resolvedMarketId = marketId, resolvedSymbol = marketSymbol, prefs)
        }
        .onFailure { err ->
          mutableBusy.value = false
          mutableError.value = err.message ?: "Couldn’t start live room."
        }
    }
  }

  fun joinRoom(
    rawInvite: String,
    onMarketResolved: ((String) -> Unit)? = null,
  ) {
    val invite = parseRoomInvite(rawInvite)
    if (invite == null) {
      mutableError.value = "Enter a valid room code or invite link."
      return
    }
    val existing = mutableRoom.value
    if (existing != null && existing.roomId.equals(invite.roomId, ignoreCase = true)) {
      return
    }
    val client = roomClient
    if (client == null) {
      mutableError.value = "Live rooms are unavailable right now."
      return
    }
    if (existing != null) leaveRoom()
    roomJob?.cancel()
    mutableBusy.value = true
    mutableError.value = null
    val leftToken = leftRoomTokens.value[invite.roomId.uppercase()]
    roomJob = scope.launch {
      val participantId = resolveParticipantId()
      val prefs = preferences.values.first()
      val avatarSeed = participantId.hashCode()
      val existingToken = resolveSavedRoomToken(invite.roomId, prefs) ?: leftToken
      runSuspendCatching {
        client.joinRoom(
          invite.roomId,
          JoinRoomRequestDto(
            participantId = participantId,
            avatarSeed = avatarSeed,
            displayName = prefs.roomDisplayName,
            venue = venue.id,
          ),
          existingToken = existingToken,
        )
      }
        .onSuccess { joined ->
          val quotes = waitForCatalogQuotes()
          val resolvedQuote = resolveRoomMarketQuote(quotes, joined.marketId, joined.marketSymbol)
          if (quotes.isNotEmpty() && resolvedQuote == null) {
            runSuspendCatching { client.leaveRoom(joined.roomId, joined.participantToken) }
            mutableBusy.value = false
            mutableError.value =
              "${joined.marketSymbol ?: joined.marketId} isn’t available on ${venue.displayName}."
            return@onSuccess
          }
          val marketId = resolvedQuote?.market?.id ?: joined.marketId
          val symbol = resolvedQuote?.market?.symbol ?: joined.marketSymbol
          onMarketResolved?.invoke(marketId)
          applyJoinedRoom(joined, resolvedMarketId = marketId, resolvedSymbol = symbol, prefs)
        }
        .onFailure { err ->
          mutableBusy.value = false
          mutableError.value = err.message ?: "Couldn’t join live room."
        }
    }
  }

  private suspend fun waitForCatalogQuotes(): List<MarketQuote> {
    val current = markets.catalog.value.quotes
    if (current.isNotEmpty()) return current
    return withTimeoutOrNull(CATALOG_WAIT_TIMEOUT_MS) {
      markets.catalog.map { it.quotes }.first { it.isNotEmpty() }
    } ?: markets.catalog.value.quotes
  }

  private suspend fun resolveParticipantId(): String {
    val prefs = preferences.values.first()
    val profile = wallets.profile.first()
    val accountId =
      prefs.selectedSubaccount
        ?: profile.apiWalletAddress
        ?: profile.ownerAddress
        ?: "trader-$fallbackNonce"
    val install = preferences.installationId().take(8)
    val cleanBase = accountId.replace(UnsafeIdentityChars, "").take(96)
    return "${cleanBase}:$install".take(120)
  }

  private fun applyJoinedRoom(
    joined: RoomJoinResponseDto,
    resolvedMarketId: String,
    resolvedSymbol: String?,
    prefs: com.calovan.app.store.CalovanPreferences,
  ) {
    lastSyncedSelfPosition = null
    dirtyUpserts.clear()
    dirtyRemovals.clear()
    undoStack.clear()
    localDraggingDrawingId = null
    dragInitialDrawing = null
    voice.lastVoiceTokenRoomId = null

    val snapshot = joined.snapshot
    val isHost = joined.role == "owner" || snapshot.ownerId == joined.participantId
    val resolvedOwnerId = snapshot.ownerId.ifBlank { if (isHost) joined.participantId else "" }
    val activeVenueId = venue.id.lowercase()
    val hostVenueId =
      resolveHostVenueId(
        explicitVenue = joined.venue ?: snapshot.venue,
        participants = snapshot.participants,
        ownerId = resolvedOwnerId,
        fallbackVenueId = if (isHost) activeVenueId else null,
      )
    val viewport = snapshot.viewport.toDomain()
    val initialSelfPos =
      if (prefs.roomSharePosition) {
        buildSelfRoomPosition(resolvedMarketId, joined.participantId, prefs.roomHidePositionSize)
      } else null
    val serverPositions = snapshot.positions.map { it.toDomain(joined.participantId) }
    val combinedPositions =
      if (initialSelfPos != null && serverPositions.none { it.isSelf }) {
        listOf(initialSelfPos) + serverPositions
      } else {
        serverPositions
      }

    roomJoinedAtMs = Clock.System.now().toEpochMilliseconds()
    peakParticipantCount = snapshot.participants.size.coerceAtLeast(1)
    mutableLastRoomRecap.value = null
    mutableRoom.value =
      TradeRoomState(
        roomId = joined.roomId,
        marketId = resolvedMarketId,
        marketSymbol = resolvedSymbol ?: joined.marketSymbol,
        participantId = joined.participantId,
        participantToken = joined.participantToken,
        ownerId = resolvedOwnerId,
        presenterId = snapshot.presenterId.ifBlank { snapshot.ownerId },
        isHost = isHost,
        connected = false,
        hostOnlyDraw = snapshot.settings.hostOnlyDraw,
        locked = snapshot.settings.locked,
        followingPresenter = !isHost,
        presenterViewport = viewport,
        sharePosition = prefs.roomSharePosition,
        hidePositionSize = prefs.roomHidePositionSize,
        selfDisplayName = prefs.roomDisplayName,
        participants =
          snapshot.participants
            .map { it.toDomain() }
            .ifEmpty {
              listOf(
                RoomParticipant(
                  id = joined.participantId,
                  avatarSeed = joined.participantId.hashCode(),
                  displayName = prefs.roomDisplayName,
                  venue = venue.id,
                  isHost = isHost,
                ),
              )
            },
        drawings = snapshot.drawings.mapNotNull { it.toDomain() },
        positions = combinedPositions,
        micMuted = true,
        voiceStatus = RoomVoiceStatus.IDLE,
        hostVenueId = hostVenueId,
        activeVenueId = activeVenueId,
      )
    mutableBusy.value = false
    mutableError.value = null
    leftRoomTokens.update { it - joined.roomId.uppercase() }
    scope.launch {
      persistRecentRoom(
        roomId = joined.roomId,
        marketId = resolvedMarketId,
        marketSymbol = resolvedSymbol ?: joined.marketSymbol,
        participantToken = joined.participantToken,
        endsAtMs = joined.endsAt,
        venueId = hostVenueId ?: activeVenueId,
      )
    }

    if (!isHost && viewport.rightTimeMs != null) {
      mutableViewportSyncTarget.value =
        RoomViewportSyncTarget(
          generation = ++syncGeneration,
          rightTimeMs = viewport.rightTimeMs,
          visibleCandles = viewport.visibleCandles,
          animate = false,
        )
    } else {
      mutableViewportSyncTarget.value = null
    }

    startRoomSocket(
      roomId = joined.roomId,
      selfId = joined.participantId,
      participantToken = joined.participantToken,
    )
    voice.connectVoiceListenOnly(joined.roomId, joined.participantToken)
  }

  private fun startRoomSocket(roomId: String, selfId: String, participantToken: String) {
    val client = roomClient ?: return
    roomSocketJob?.cancel()
    roomSocketJob = scope.launch {
      var backoffMs = ROOM_RECONNECT_BASE_MS
      while (mutableRoom.value?.roomId == roomId) {
        var closeReason = RoomSessionCloseReason.Transient
        var failed = false
        var connectedThisAttempt = false
        try {
          closeReason =
            client.connectSession(
              roomId = roomId,
              selfId = selfId,
              participantToken = participantToken,
              outgoing = roomOutgoing,
              onConnected = {
                connectedThisAttempt = true
                backoffMs = ROOM_RECONNECT_BASE_MS
                mutableRoom.update { state ->
                  val current = state?.takeIf { it.roomId == roomId } ?: return@update state
                  current.copy(connected = true)
                }
                val active = mutableRoom.value?.takeIf { it.roomId == roomId }
                if (active != null) {
                  val pos =
                    if (active.sharePosition && active.marketId != null) {
                      buildSelfRoomPosition(active.marketId, selfId, active.hidePositionSize)
                    } else null
                  lastSyncedSelfPosition = pos
                  roomOutgoing.tryEmit(RoomSocketCommand.SyncPosition(pos))
                  if (
                    active.voiceStatus == RoomVoiceStatus.IDLE ||
                      active.voiceStatus == RoomVoiceStatus.ERROR
                  ) {
                    voice.connectVoiceListenOnly(roomId, participantToken)
                  }
                }
              },
              onEvent = { event -> handleRoomSocketEvent(roomId, event) },
            )
        } catch (cancelled: CancellationException) {
          throw cancelled
        } catch (error: Throwable) {
          failed = true
          val msg = error.message.orEmpty()
          if (msg.contains("403") || msg.contains("401") || msg.contains("410")) {
            closeReason = RoomSessionCloseReason.Unauthorized
          }
        }

        if (mutableRoom.value?.roomId != roomId) return@launch
        when (closeReason) {
          RoomSessionCloseReason.RoomEnded -> {
            scope.launch { clearAllRecentRooms() }
            teardownLocally("This live room has ended.")
            return@launch
          }
          RoomSessionCloseReason.Kicked -> {
            scope.launch { clearAllRecentRooms() }
            teardownLocally("You were removed from the room by the host.")
            return@launch
          }
          RoomSessionCloseReason.Unauthorized -> {
            scope.launch { clearAllRecentRooms() }
            teardownLocally("Your room session expired.")
            return@launch
          }
          RoomSessionCloseReason.Transient -> {
            if (connectedThisAttempt) {
              mutableRoom.update { state ->
                state?.takeIf { it.roomId == roomId }?.copy(connected = false)
              }
            }
            delay(backoffMs)
            if (failed) {
              backoffMs = (backoffMs * 2).coerceAtMost(ROOM_RECONNECT_MAX_MS)
            }
          }
        }
      }
    }
  }

  internal fun handleRoomSocketEvent(roomId: String, event: RoomSocketEvent) {
    val current = mutableRoom.value?.takeIf { it.roomId == roomId } ?: return
    when (event) {
      is RoomSocketEvent.Snapshot -> {
        val snap = event.snapshot
        val selfId = current.participantId
        val viewport = snap.viewport.toDomain()
        val pendingUpserts = dirtyUpserts.values.toList()
        val pendingRemovals = dirtyRemovals.toSet()
        dirtyUpserts.clear()
        dirtyRemovals.clear()

        val mergedDrawings =
          snap.drawings
            .mapNotNull { it.toDomain() }
            .filterNot { it.id in pendingRemovals }
            .toMutableList()
        for (dirty in pendingUpserts) {
          val idx = mergedDrawings.indexOfFirst { it.id == dirty.id }
          if (idx >= 0) mergedDrawings[idx] = dirty else mergedDrawings.add(dirty)
        }
        val activeDrag = localDraggingDrawingId?.let { id ->
          current.drawings.firstOrNull { it.id == id }
        }
        if (activeDrag != null) {
          val idx = mergedDrawings.indexOfFirst { it.id == activeDrag.id }
          if (idx >= 0) mergedDrawings[idx] = activeDrag else mergedDrawings.add(activeDrag)
        }

        val isHost = snap.ownerId == selfId
        val shouldFollow = !isHost && current.followingPresenter
        mutableRoom.update { state ->
          val room = state?.takeIf { it.roomId == roomId } ?: return@update state
          val nextHostVenueId =
            resolveHostVenueId(
              explicitVenue = snap.venue,
              participants = snap.participants,
              ownerId = snap.ownerId,
              fallbackVenueId = room.hostVenueId,
            )
          room.copy(
            connected = true,
            ownerId = snap.ownerId,
            presenterId = snap.presenterId.ifBlank { snap.ownerId },
            isHost = isHost,
            hostOnlyDraw = snap.settings.hostOnlyDraw,
            locked = snap.settings.locked,
            presenterViewport = viewport,
            participants = snap.participants.map { it.toDomain() },
            drawings = mergedDrawings,
            positions = snap.positions.map { it.toDomain(selfId) },
            editingDrawings =
              if (snap.settings.hostOnlyDraw && !isHost) false else room.editingDrawings,
            hostVenueId = nextHostVenueId,
          )
        }

        // Flush any mutations performed while offline.
        pendingRemovals.forEach { roomOutgoing.tryEmit(RoomSocketCommand.RemoveDrawing(it)) }
        pendingUpserts.forEach { roomOutgoing.tryEmit(RoomSocketCommand.UpsertDrawing(it)) }

        if (shouldFollow && viewport.rightTimeMs != null) {
          mutableViewportSyncTarget.value =
            RoomViewportSyncTarget(
              generation = ++syncGeneration,
              rightTimeMs = viewport.rightTimeMs,
              visibleCandles = viewport.visibleCandles,
              animate = true,
            )
        }
      }

      is RoomSocketEvent.Presence ->
        mutableRoom.update { state ->
          val room = state?.takeIf { it.roomId == roomId } ?: return@update state
          peakParticipantCount = maxOf(peakParticipantCount, event.participants.size)
          room.copy(participants = event.participants)
        }

      is RoomSocketEvent.DrawingUpserted -> {
        val incoming = event.drawing
        if (
          incoming.id == localDraggingDrawingId ||
            incoming.id in dirtyUpserts ||
            incoming.id in dirtyRemovals
        ) {
          return
        }
        mutableRoom.update { state ->
          val room = state?.takeIf { it.roomId == roomId } ?: return@update state
          val existing = room.drawings.firstOrNull { it.id == incoming.id }
          if (
            existing != null &&
              existing.revision > 0L &&
              incoming.revision in 1L until existing.revision
          ) {
            return@update room
          }
          room.upsertDrawing(incoming)
        }
      }

      is RoomSocketEvent.DrawingRemoved -> {
        if (event.drawingId == localDraggingDrawingId) return
        mutableRoom.update { state ->
          val room = state?.takeIf { it.roomId == roomId } ?: return@update state
          room.removeDrawing(event.drawingId)
        }
      }

      RoomSocketEvent.DrawingsCleared -> {
        undoStack.clear()
        dirtyUpserts.clear()
        dirtyRemovals.clear()
        mutableRoom.update { state ->
          val room = state?.takeIf { it.roomId == roomId } ?: return@update state
          room.copy(drawings = emptyList(), canUndo = false, recentDeletedDrawing = null)
        }
        showTransientNotice(roomId, "Host cleared all drawings.")
      }

      is RoomSocketEvent.PositionsUpdated ->
        mutableRoom.update { state ->
          val room = state?.takeIf { it.roomId == roomId } ?: return@update state
          room.syncPositions(event.positions)
        }

      is RoomSocketEvent.ViewportUpdated -> {
        val vp = event.viewport
        var shouldSyncChart = false
        mutableRoom.update { state ->
          val room = state?.takeIf { it.roomId == roomId } ?: return@update state
          if (room.isPresenter) return@update room
          shouldSyncChart = room.followingPresenter
          room.copy(
            presenterId = event.presenterId.ifBlank { room.presenterId },
            presenterViewport = vp,
          )
        }
        if (shouldSyncChart && vp.rightTimeMs != null) {
          mutableViewportSyncTarget.value =
            RoomViewportSyncTarget(
              generation = ++syncGeneration,
              rightTimeMs = vp.rightTimeMs,
              visibleCandles = vp.visibleCandles,
              animate = true,
            )
        }
      }

      is RoomSocketEvent.RoomMetaUpdated -> {
        val prevIsHost = current.isHost
        val nextIsHost = event.ownerId == current.participantId
        mutableRoom.update { state ->
          val room = state?.takeIf { it.roomId == roomId } ?: return@update state
          val lockedOutOfEdit = event.settings.hostOnlyDraw && !nextIsHost
          val updatedParticipants = room.participants.map { p -> p.copy(isHost = p.id == event.ownerId) }
          val nextHostVenueId =
            updatedParticipants
              .firstOrNull { it.id == event.ownerId }
              ?.venue
              ?.trim()
              ?.lowercase()
              ?.takeIf { it.isNotEmpty() } ?: room.hostVenueId
          room.copy(
            ownerId = event.ownerId,
            presenterId = event.presenterId.ifBlank { event.ownerId },
            isHost = nextIsHost,
            hostOnlyDraw = event.settings.hostOnlyDraw,
            locked = event.settings.locked,
            editingDrawings = if (lockedOutOfEdit) false else room.editingDrawings,
            participants = updatedParticipants,
            hostVenueId = nextHostVenueId,
          )
        }
        if (!prevIsHost && nextIsHost) {
          showTransientNotice(roomId, "You are now the host.")
        }
      }

      is RoomSocketEvent.MarketChanged -> {
        undoStack.clear()
        dirtyUpserts.clear()
        dirtyRemovals.clear()
        lastSyncedSelfPosition = null
        val quotes = markets.catalog.value.quotes
        val targetQuote = resolveRoomMarketQuote(quotes, event.marketId, event.marketSymbol)
        if (quotes.isNotEmpty() && targetQuote == null) {
          mutableRoom.update { state ->
            val room = state?.takeIf { it.roomId == roomId } ?: return@update state
            room.copy(
              drawings = emptyList(),
              positions = emptyList(),
              editingLocks = emptyMap(),
              canUndo = false,
              recentDeletedDrawing = null,
              followingPresenter = false,
            )
          }
          val foreignLabel = event.marketSymbol ?: event.marketId
          val localLabel = current.marketSymbol ?: current.marketId ?: "current market"
          showTransientNotice(
            roomId,
            "$foreignLabel isn’t listed on ${venue.displayName} — staying on $localLabel.",
          )
          return
        }
        val localMarketId = targetQuote?.market?.id ?: event.marketId
        val localSymbol = targetQuote?.market?.symbol ?: event.marketSymbol
        mutableRoom.update { state ->
          val room = state?.takeIf { it.roomId == roomId } ?: return@update state
          room.copy(
            marketId = localMarketId,
            marketSymbol = localSymbol,
            drawings = emptyList(),
            positions = emptyList(),
            editingLocks = emptyMap(),
            canUndo = false,
            recentDeletedDrawing = null,
            presenterViewport = event.viewport,
            followingPresenter = !room.isPresenter,
          )
        }
        mutableMarketNavigationEvents.tryEmit(localMarketId to roomId)
        showTransientNotice(roomId, "Moved room to ${localSymbol ?: localMarketId}.")
      }

      is RoomSocketEvent.EditingLock ->
        mutableRoom.update { state ->
          val room = state?.takeIf { it.roomId == roomId } ?: return@update state
          val nextLocks = room.editingLocks.toMutableMap()
          nextLocks.entries.removeAll { it.value == event.participantId }
          if (event.drawingId != null) {
            nextLocks[event.drawingId] = event.participantId
          }
          room.copy(editingLocks = nextLocks)
        }

      is RoomSocketEvent.ForceMute -> {
        mutableVoiceCommands.tryEmit(RoomVoiceCommand.SetMuted(true))
        showTransientNotice(roomId, "Host muted your microphone.")
      }

      is RoomSocketEvent.PointerUpdated -> {
        pointerExpiryJobs.remove(event.participantId)?.cancel()
        mutableRoom.update { state ->
          val room = state?.takeIf { it.roomId == roomId } ?: return@update state
          val next = room.laserPointers.toMutableMap()
          if (event.pointer == null) next.remove(event.participantId)
          else next[event.participantId] = event.pointer
          room.copy(laserPointers = next)
        }
        if (event.pointer != null) {
          val targetId = event.participantId
          pointerExpiryJobs[targetId] = scope.launch {
            delay(POINTER_EXPIRY_MS)
            mutableRoom.update { state ->
              val room = state?.takeIf { it.roomId == roomId } ?: return@update state
              if (targetId !in room.laserPointers) room
              else room.copy(laserPointers = room.laserPointers - targetId)
            }
          }
        }
      }

      is RoomSocketEvent.TradeCalloutReceived -> {
        mutableRoom.update { state ->
          val room = state?.takeIf { it.roomId == roomId } ?: return@update state
          val updatedList = (room.tradeCallouts + event.callout).takeLast(MAX_TRADE_CALLOUTS)
          room.copy(tradeCallouts = updatedList, activeCalloutBanner = event.callout)
        }
        calloutClearJob?.cancel()
        calloutClearJob = scope.launch {
          delay(CALLOUT_BANNER_MS)
          mutableRoom.update { state ->
            state
              ?.takeIf { it.roomId == roomId && it.activeCalloutBanner?.id == event.callout.id }
              ?.copy(activeCalloutBanner = null) ?: state
          }
        }
      }

      is RoomSocketEvent.ReactionAdded -> {
        val reaction = event.reaction
        mutableRoom.update { state ->
          val room = state?.takeIf { it.roomId == roomId } ?: return@update state
          room.copy(reactions = (room.reactions + reaction).takeLast(MAX_REACTIONS))
        }
        reactionExpiryJobs[reaction.id] = scope.launch {
          delay(REACTION_DURATION_MS)
          reactionExpiryJobs.remove(reaction.id)
          mutableRoom.update { state ->
            val room = state?.takeIf { it.roomId == roomId } ?: return@update state
            room.copy(reactions = room.reactions.filterNot { it.id == reaction.id })
          }
        }
      }

      is RoomSocketEvent.PriceAlertHitReceived -> {
        mutableRoom.update { state ->
          val room = state?.takeIf { it.roomId == roomId } ?: return@update state
          room.copy(activeAlertBanner = event.alert)
        }
        alertBannerClearJob?.cancel()
        alertBannerClearJob = scope.launch {
          delay(ALERT_BANNER_MS)
          mutableRoom.update { state ->
            state
              ?.takeIf { it.roomId == roomId && it.activeAlertBanner?.id == event.alert.id }
              ?.copy(activeAlertBanner = null) ?: state
          }
        }
      }

      RoomSocketEvent.RoomEnded -> {
        mutableRoom.value?.let { recordRoomRecap(it) }
        scope.launch { clearAllRecentRooms() }
        teardownLocally("This live room has ended.")
      }

      is RoomSocketEvent.ServerError -> {
        val badId = event.drawingId
        if (badId != null && (event.code == "drawing_limit" || event.code == "drawing_locked")) {
          dirtyUpserts.remove(badId)
          dirtyRemovals.remove(badId)
          if (event.code == "drawing_limit") {
            mutableRoom.update { state ->
              val room = state?.takeIf { it.roomId == roomId } ?: return@update state
              room.removeDrawing(badId)
            }
          }
          showTransientNotice(roomId, event.message)
        } else {
          mutableError.value = event.message
        }
      }
    }
  }

  fun setEditingDrawings(editing: Boolean) {
    mutableRoom.update { room ->
      room ?: return@update null
      if (editing && !room.canEditDrawings) {
        showTransientNotice(room.roomId, "Host locked chart annotations.")
        return@update room
      }
      room.copy(editingDrawings = editing)
    }
  }

  fun selectDrawTool(tool: ChartDrawTool) {
    mutableRoom.update { it?.copy(activeTool = tool) }
  }

  fun beginDrawingDrag(drawingId: String, initialSnapshot: SyncedChartDrawing?) {
    localDraggingDrawingId = drawingId
    dragInitialDrawing = initialSnapshot
    if (mutableRoom.value?.connected == true) {
      roomOutgoing.tryEmit(RoomSocketCommand.EditingLock(drawingId))
    }
  }

  fun endDrawingDrag(drawingId: String, finalDrawing: SyncedChartDrawing?, deleted: Boolean) {
    val prior = dragInitialDrawing
    if (localDraggingDrawingId == drawingId) {
      localDraggingDrawingId = null
      dragInitialDrawing = null
    }
    if (mutableRoom.value?.connected == true) {
      roomOutgoing.tryEmit(RoomSocketCommand.EditingLock(null))
    }
    when {
      deleted && prior != null -> pushUndo(RoomUndoEntry.Deleted(prior))
      !deleted && finalDrawing != null && prior == null ->
        pushUndo(RoomUndoEntry.Created(finalDrawing))
      !deleted && finalDrawing != null && prior != null && finalDrawing != prior ->
        pushUndo(RoomUndoEntry.Modified(prior, finalDrawing))
    }
  }

  fun upsertDrawing(drawing: SyncedChartDrawing, recordUndo: Boolean = false) {
    val active = mutableRoom.value ?: return
    if (!active.canEditDrawings) {
      showTransientNotice(active.roomId, "Only the host can edit drawings right now.")
      return
    }
    val existing = active.drawings.firstOrNull { it.id == drawing.id }
    mutableRoom.update {
      it?.upsertDrawing(drawing)?.copy(canUndo = undoStack.isNotEmpty() || recordUndo)
    }
    if (recordUndo) {
      if (existing == null) pushUndo(RoomUndoEntry.Created(drawing))
      else if (existing != drawing) pushUndo(RoomUndoEntry.Modified(existing, drawing))
    }
    scheduleDrawingSync(drawing)
  }

  fun removeDrawing(drawingId: String, showUndoPill: Boolean = true) {
    val active = mutableRoom.value ?: return
    if (!active.canEditDrawings) {
      showTransientNotice(active.roomId, "Only the host can edit drawings right now.")
      return
    }
    val target = active.drawings.firstOrNull { it.id == drawingId }
    pendingDrawingSyncJobs.remove(drawingId)?.cancel()
    mutableRoom.update { state ->
      val room = state ?: return@update null
      room
        .removeDrawing(drawingId)
        .copy(
          recentDeletedDrawing = if (showUndoPill) target else room.recentDeletedDrawing,
          canUndo = undoStack.isNotEmpty() || target != null,
        )
    }
    if (showUndoPill && target != null) {
      recentDeleteClearJob?.cancel()
      recentDeleteClearJob = scope.launch {
        delay(RECENT_DELETE_TOAST_MS)
        mutableRoom.update { it?.copy(recentDeletedDrawing = null) }
      }
    }
    if (active.connected) {
      dirtyUpserts.remove(drawingId)
      roomOutgoing.tryEmit(RoomSocketCommand.RemoveDrawing(drawingId))
    } else {
      dirtyUpserts.remove(drawingId)
      dirtyRemovals.add(drawingId)
    }
  }

  fun undoLastDrawingAction() {
    val entry = undoStack.removeLastOrNull() ?: return
    val active = mutableRoom.value ?: return
    if (!active.canEditDrawings) return
    when (entry) {
      is RoomUndoEntry.Created -> removeDrawing(entry.drawing.id, showUndoPill = false)
      is RoomUndoEntry.Modified -> upsertDrawing(entry.previous, recordUndo = false)
      is RoomUndoEntry.Deleted -> upsertDrawing(entry.drawing, recordUndo = false)
    }
    mutableRoom.update { it?.copy(canUndo = undoStack.isNotEmpty()) }
  }

  fun undoRecentDelete() {
    val deleted = mutableRoom.value?.recentDeletedDrawing ?: return
    recentDeleteClearJob?.cancel()
    mutableRoom.update { it?.copy(recentDeletedDrawing = null) }
    upsertDrawing(deleted, recordUndo = false)
  }

  fun onLocalViewportChanged(
    timeframe: ChartTimeframe,
    rightTimeMs: Long,
    visibleCandles: Double,
    isUserGesture: Boolean,
  ) {
    val room = mutableRoom.value ?: return
    val viewport =
      RoomViewportState(
        timeframe = timeframe,
        rightTimeMs = rightTimeMs,
        visibleCandles = visibleCandles,
        updatedAtMs = Clock.System.now().toEpochMilliseconds(),
      )
    if (room.isPresenter) {
      mutableRoom.update { it?.copy(presenterViewport = viewport) }
      scheduleViewportSync(viewport)
    } else if (isUserGesture && room.followingPresenter) {
      mutableRoom.update { it?.copy(followingPresenter = false) }
    }
  }

  fun onTimeframeChangedByUser(timeframe: ChartTimeframe) {
    val room = mutableRoom.value ?: return
    if (room.isPresenter) {
      val updated =
        (room.presenterViewport ?: RoomViewportState(timeframe)).copy(
          timeframe = timeframe,
          updatedAtMs = Clock.System.now().toEpochMilliseconds(),
        )
      mutableRoom.update { it?.copy(presenterViewport = updated) }
      roomOutgoing.tryEmit(RoomSocketCommand.SyncViewport(updated))
    } else if (room.followingPresenter) {
      mutableRoom.update { it?.copy(followingPresenter = false) }
    }
  }

  fun followPresenter() {
    val room = mutableRoom.value ?: return
    val vp = room.presenterViewport
    mutableRoom.update { it?.copy(followingPresenter = true) }
    if (vp?.rightTimeMs != null) {
      mutableViewportSyncTarget.value =
        RoomViewportSyncTarget(
          generation = ++syncGeneration,
          rightTimeMs = vp.rightTimeMs,
          visibleCandles = vp.visibleCandles,
          animate = true,
        )
    }
  }

  fun jumpToTime(timeMs: Long) {
    val room = mutableRoom.value ?: return
    if (!room.isPresenter) {
      mutableRoom.update { it?.copy(followingPresenter = false) }
    }
    mutableViewportSyncTarget.value =
      RoomViewportSyncTarget(
        generation = ++syncGeneration,
        rightTimeMs = timeMs,
        visibleCandles = room.presenterViewport?.visibleCandles,
        animate = true,
      )
  }

  fun setPresenter(participantId: String) {
    val room = mutableRoom.value ?: return
    if (!room.isHost && (room.hostOnlyDraw || participantId != room.participantId)) return
    roomOutgoing.tryEmit(RoomSocketCommand.SetPresenter(participantId))
  }

  fun setHostOnlyDraw(hostOnly: Boolean) {
    val room = mutableRoom.value ?: return
    if (!room.isHost) return
    roomOutgoing.tryEmit(RoomSocketCommand.SetSettings(hostOnlyDraw = hostOnly))
  }

  fun setRoomLocked(locked: Boolean) {
    val room = mutableRoom.value ?: return
    if (!room.isHost) return
    roomOutgoing.tryEmit(RoomSocketCommand.SetSettings(locked = locked))
  }

  fun clearAllDrawings() {
    val room = mutableRoom.value ?: return
    if (!room.isHost) return
    roomOutgoing.tryEmit(RoomSocketCommand.ClearDrawings)
  }

  fun muteParticipant(participantId: String) {
    val room = mutableRoom.value ?: return
    if (!room.isHost || participantId == room.participantId) return
    roomOutgoing.tryEmit(RoomSocketCommand.MuteParticipant(participantId))
  }

  fun kickParticipant(participantId: String) {
    val room = mutableRoom.value ?: return
    if (!room.isHost || participantId == room.participantId) return
    roomOutgoing.tryEmit(RoomSocketCommand.KickParticipant(participantId))
  }

  fun switchRoomMarket(marketId: String, marketSymbol: String?, timeframe: ChartTimeframe) {
    val room = mutableRoom.value ?: return
    if (!room.isHost) return
    undoStack.clear()
    dirtyUpserts.clear()
    dirtyRemovals.clear()
    mutableRoom.update { state ->
      state?.copy(
        marketId = marketId,
        marketSymbol = marketSymbol,
        drawings = emptyList(),
        positions = emptyList(),
        canUndo = false,
        recentDeletedDrawing = null,
      )
    }
    roomOutgoing.tryEmit(RoomSocketCommand.SwitchMarket(marketId, marketSymbol, timeframe))
  }

  fun updateDisplayName(name: String) {
    val clean = name.trim().take(32).takeIf { it.isNotEmpty() }
    scope.launch {
      for (prefs in touchedPreferences.value) {
        runSuspendCatching { prefs.setRoomDisplayName(clean) }
      }
    }
    mutableRoom.update { it?.copy(selfDisplayName = clean) }
    if (mutableRoom.value != null) {
      roomOutgoing.tryEmit(RoomSocketCommand.UpdateProfile(clean))
    }
  }

  fun setSharePosition(enabled: Boolean) {
    scope.launch {
      for (prefs in touchedPreferences.value) {
        runSuspendCatching { prefs.setRoomSharePosition(enabled) }
      }
    }
  }

  fun setHidePositionSize(hidden: Boolean) {
    scope.launch {
      for (prefs in touchedPreferences.value) {
        runSuspendCatching { prefs.setRoomHidePositionSize(hidden) }
      }
    }
  }

  fun toggleMic() = voice.toggleMic()

  fun selectAudioDevice(deviceId: String) = voice.selectAudioDevice(deviceId)

  fun updateVoiceState(
    status: RoomVoiceStatus,
    muted: Boolean,
    error: String?,
    activeSpeakerId: String?,
    unmutedParticipantIds: Set<String>,
    audioDevices: List<RoomAudioDevice>,
    selectedAudioDeviceId: String?,
  ) =
    voice.updateVoiceState(
      status,
      muted,
      error,
      activeSpeakerId,
      unmutedParticipantIds,
      audioDevices,
      selectedAudioDeviceId,
    )

  fun onBackgroundChanged(inBackground: Boolean) {
    val room = mutableRoom.value ?: return
    if (inBackground && !room.micMuted) {
      mutableVoiceCommands.tryEmit(RoomVoiceCommand.SetMuted(true))
    }
  }

  fun leaveRoom() {
    val active = mutableRoom.value
    val client = roomClient
    if (active != null) recordRoomRecap(active)
    scope.launch { clearAllRecentRooms() }
    teardownLocally(notice = null)
    if (active?.participantToken != null) {
      val key = active.roomId.uppercase()
      leftRoomTokens.update { tokens ->
        (tokens - key + (key to active.participantToken)).entries
          .toList()
          .takeLast(MAX_LEFT_ROOM_TOKENS)
          .associate { it.key to it.value }
      }
    }
    if (active?.participantToken != null && client != null) {
      scope.launch {
        runSuspendCatching { client.leaveRoom(active.roomId, active.participantToken) }
      }
    }
  }

  fun endRoomForEveryone() {
    val active = mutableRoom.value
    val client = roomClient
    if (active == null || !active.isHost) {
      leaveRoom()
      return
    }
    recordRoomRecap(active)
    scope.launch { clearAllRecentRooms() }
    teardownLocally(notice = null)
    if (active.participantToken != null && client != null) {
      scope.launch {
        runSuspendCatching { client.endRoom(active.roomId, active.participantToken) }
      }
    }
  }

  fun dismissLastRoomRecap() {
    mutableLastRoomRecap.value = null
  }

  fun clearError() {
    mutableError.value = null
  }

  fun clearNotice() {
    mutableRoom.update { it?.copy(notice = null) }
  }

  fun moveLaserPointer(timeMs: Long?, price: Double?) {
    val room = mutableRoom.value ?: return
    if (!room.connected || room.participantToken == null) return
    val selfId = room.participantId
    if (timeMs == null || price == null) {
      lastPointerSyncAtMs = 0L
      mutableRoom.update { it?.copy(laserPointers = it.laserPointers - selfId) }
      roomOutgoing.tryEmit(RoomSocketCommand.PointerMove(null, null))
      return
    }
    val now = Clock.System.now().toEpochMilliseconds()
    val localPointer =
      RoomLaserPointer(
        participantId = selfId,
        avatarSeed = selfId.hashCode(),
        displayName = room.selfDisplayName,
        timeMs = timeMs,
        price = price,
        updatedAtMs = now,
      )
    mutableRoom.update { it?.copy(laserPointers = it.laserPointers + (selfId to localPointer)) }
    if (now - lastPointerSyncAtMs >= POINTER_SYNC_THROTTLE_MS) {
      lastPointerSyncAtMs = now
      roomOutgoing.tryEmit(RoomSocketCommand.PointerMove(timeMs, price))
    }
  }

  fun broadcastTradeCallout(
    action: String,
    isLong: Boolean,
    price: Double,
    leverage: Int? = null,
    pnlPercent: Double? = null,
    marketSymbol: String? = null,
  ) {
    val room = mutableRoom.value ?: return
    if (!room.connected || !room.sharePosition || price <= 0.0 || !price.isFinite()) return
    roomOutgoing.tryEmit(
      RoomSocketCommand.TradeCallout(
        action = action,
        isLong = isLong,
        price = price,
        leverage = leverage,
        pnlPercent = pnlPercent,
        marketSymbol = marketSymbol ?: room.marketSymbol,
      ),
    )
  }

  fun sendReaction(kind: RoomReactionKind, drawingId: String? = null) {
    val room = mutableRoom.value ?: return
    if (!room.connected || room.participantToken == null) return
    roomOutgoing.tryEmit(RoomSocketCommand.React(kind.wireName, drawingId))
  }

  fun sendPriceAlertHit(symbol: String, targetPrice: Double, direction: String) {
    val room = mutableRoom.value ?: return
    if (!room.connected || room.participantToken == null) return
    if (!targetPrice.isFinite() || targetPrice <= 0.0) return
    val cleanDir = if (direction.equals("below", ignoreCase = true)) "below" else "above"
    roomOutgoing.tryEmit(
      RoomSocketCommand.PriceAlertHit(
        symbol = symbol.ifBlank { room.marketSymbol ?: "Market" },
        targetPrice = targetPrice,
        direction = cleanDir,
      ),
    )
  }

  fun showDrawingLockedNotice() {
    val active = mutableRoom.value ?: return
    showTransientNotice(active.roomId, "Only the host can edit drawings right now.")
  }

  fun close() {
    val active = mutableRoom.value
    val client = roomClient
    if (active?.participantToken != null && client != null) {
      scope.launch { runCatching { client.leaveRoom(active.roomId, active.participantToken) } }
    }
    teardownLocally(notice = null)
    scope.cancel()
  }

  private fun pushUndo(entry: RoomUndoEntry) {
    undoStack.add(entry)
    while (undoStack.size > MAX_UNDO_ENTRIES) {
      undoStack.removeAt(0)
    }
    mutableRoom.update { it?.copy(canUndo = undoStack.isNotEmpty()) }
  }

  private fun scheduleDrawingSync(drawing: SyncedChartDrawing) {
    val room = mutableRoom.value ?: return
    if (room.participantToken == null) return
    if (!room.connected) {
      dirtyRemovals.remove(drawing.id)
      dirtyUpserts[drawing.id] = drawing
      return
    }
    pendingDrawingSyncJobs.remove(drawing.id)?.cancel()
    val now = Clock.System.now().toEpochMilliseconds()
    val last = lastDrawingSyncAt[drawing.id] ?: 0L
    val elapsed = now - last
    if (elapsed >= DRAWING_SYNC_THROTTLE_MS) {
      lastDrawingSyncAt[drawing.id] = now
      roomOutgoing.tryEmit(RoomSocketCommand.UpsertDrawing(drawing))
    } else {
      pendingDrawingSyncJobs[drawing.id] = scope.launch {
        delay(DRAWING_SYNC_THROTTLE_MS - elapsed)
        lastDrawingSyncAt[drawing.id] = Clock.System.now().toEpochMilliseconds()
        roomOutgoing.tryEmit(RoomSocketCommand.UpsertDrawing(drawing))
      }
    }
  }

  private fun scheduleViewportSync(viewport: RoomViewportState) {
    val room = mutableRoom.value ?: return
    if (room.participantToken == null || !room.connected) return
    pendingViewportJob?.cancel()
    val now = Clock.System.now().toEpochMilliseconds()
    val elapsed = now - lastViewportSyncAtMs
    if (elapsed >= VIEWPORT_SYNC_THROTTLE_MS) {
      lastViewportSyncAtMs = now
      roomOutgoing.tryEmit(RoomSocketCommand.SyncViewport(viewport))
    } else {
      pendingViewportJob = scope.launch {
        delay(VIEWPORT_SYNC_THROTTLE_MS - elapsed)
        lastViewportSyncAtMs = Clock.System.now().toEpochMilliseconds()
        roomOutgoing.tryEmit(RoomSocketCommand.SyncViewport(viewport))
      }
    }
  }

  private fun showTransientNotice(roomId: String, message: String) {
    noticeClearJob?.cancel()
    mutableRoom.update { state ->
      state?.takeIf { it.roomId == roomId }?.copy(notice = message)
    }
    noticeClearJob = scope.launch {
      delay(NOTICE_DURATION_MS)
      mutableRoom.update { state ->
        state?.takeIf { it.roomId == roomId }?.copy(notice = null)
      }
    }
  }

  private suspend fun resolveSavedRoomToken(
    roomId: String,
    activePrefs: com.calovan.app.store.CalovanPreferences,
  ): String? {
    activePrefs.recentRoomToken
      ?.takeIf { activePrefs.recentRoomId.equals(roomId, ignoreCase = true) }
      ?.let { return it }
    for (prefs in touchedPreferences.value) {
      val values = runSuspendCatching { prefs.values.first() }.getOrNull() ?: continue
      values.recentRoomToken
        ?.takeIf { values.recentRoomId.equals(roomId, ignoreCase = true) }
        ?.let { return it }
    }
    return null
  }

  private suspend fun persistRecentRoom(
    roomId: String,
    marketId: String,
    marketSymbol: String?,
    participantToken: String,
    endsAtMs: Long,
    venueId: String?,
  ) {
    for (prefs in touchedPreferences.value) {
      runSuspendCatching {
        prefs.setRecentRoom(
          roomId = roomId,
          marketId = marketId,
          marketSymbol = marketSymbol,
          participantToken = participantToken,
          endsAtMs = endsAtMs,
          venueId = venueId,
        )
      }
    }
  }

  private suspend fun clearAllRecentRooms() {
    for (prefs in touchedPreferences.value) {
      runSuspendCatching { prefs.clearRecentRoom() }
    }
  }

  private fun resolveHostVenueId(
    explicitVenue: String?,
    participants: List<RoomParticipantDto>,
    ownerId: String,
    fallbackVenueId: String?,
  ): String? {
    explicitVenue?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }?.let { return it }
    participants
      .firstOrNull { (ownerId.isNotBlank() && it.id == ownerId) || it.role == "owner" }
      ?.venue
      ?.trim()
      ?.lowercase()
      ?.takeIf { it.isNotEmpty() }
      ?.let { return it }
    return fallbackVenueId?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
  }

  internal fun buildSelfRoomPosition(
    marketId: String,
    selfId: String,
    hideSize: Boolean,
    ctx: RoomVenueContext = currentContext,
  ): SyncedRoomPosition? {
    val position =
      ctx.accounts.snapshot.value.positions.firstOrNull { it.marketId == marketId } ?: return null
    val signedSize = position.size.toDoubleOrNull()
    if (signedSize == null || signedSize == 0.0) return null
    val draft =
      SyncedRoomPosition(
        id = "self:${position.marketId}",
        participantId = selfId,
        avatarSeed = selfId.hashCode(),
        isLong = signedSize > 0.0,
        entryPrice = position.entryPrice,
        leverage = position.leverage,
        sizeLabel = if (hideSize) null else position.size,
        isSelf = true,
      )
    val markPrice =
      ctx.markets.catalog.value.quotes.firstOrNull { it.market.id == marketId }?.markPrice ?: 0.0
    return draft.copy(roePercent = computePositionRoePercent(draft, markPrice))
  }

  private fun teardownLocally(notice: String?) {
    roomJob?.cancel()
    roomJob = null
    roomSocketJob?.cancel()
    roomSocketJob = null
    voice.voiceJob?.cancel()
    voice.voiceJob = null
    voice.voiceRefreshJob?.cancel()
    voice.voiceRefreshJob = null
    voice.voiceReconnectJob?.cancel()
    voice.voiceReconnectJob = null
    pendingViewportJob?.cancel()
    pendingViewportJob = null
    recentDeleteClearJob?.cancel()
    recentDeleteClearJob = null
    noticeClearJob?.cancel()
    noticeClearJob = null
    calloutClearJob?.cancel()
    calloutClearJob = null
    alertBannerClearJob?.cancel()
    alertBannerClearJob = null
    pointerExpiryJobs.values.forEach { it.cancel() }
    pointerExpiryJobs.clear()
    reactionExpiryJobs.values.forEach { it.cancel() }
    reactionExpiryJobs.clear()
    pendingDrawingSyncJobs.values.forEach { it.cancel() }
    pendingDrawingSyncJobs.clear()
    lastDrawingSyncAt.clear()
    dirtyUpserts.clear()
    dirtyRemovals.clear()
    undoStack.clear()
    localDraggingDrawingId = null
    dragInitialDrawing = null
    lastSyncedSelfPosition = null
    voice.lastVoiceTokenRoomId = null
    roomJoinedAtMs = null
    peakParticipantCount = 1
    lastPointerSyncAtMs = 0L
    mutableViewportSyncTarget.value = null
    mutableVoiceCommands.tryEmit(RoomVoiceCommand.Disconnect)
    mutableRoom.value = null
    mutableBusy.value = false
    mutableError.value = notice
  }

  private fun recordRoomRecap(room: TradeRoomState) {
    val now = Clock.System.now().toEpochMilliseconds()
    val joinedAt = roomJoinedAtMs ?: now
    val durationSec = ((now - joinedAt) / 1000L).coerceAtLeast(1L)
    val participants = maxOf(peakParticipantCount, room.participants.size, 1)
    if (durationSec < MIN_RECAP_DURATION_SEC && room.drawings.isEmpty() && participants <= 1) {
      return
    }
    mutableLastRoomRecap.value =
      SessionRecap(
        id = "room_${room.roomId}_$now",
        kind = "ROOM",
        symbol = room.marketSymbol ?: room.marketId ?: "Market",
        marketId = room.marketId.orEmpty(),
        side = null,
        leverage = null,
        entryPrice = null,
        exitPrice = null,
        sizeLabel = null,
        pnlUsd = null,
        roePercent = null,
        rMultiple = null,
        roomCode = room.roomId,
        participantCount = participants,
        drawingCount = room.drawings.size,
        durationSeconds = durationSec,
        createdAtMs = now,
      )
  }

  private companion object {
    const val CATALOG_WAIT_TIMEOUT_MS = 5_000L
    const val ROOM_RECONNECT_BASE_MS = 2_000L
    const val ROOM_RECONNECT_MAX_MS = 15_000L
    const val DRAWING_SYNC_THROTTLE_MS = 60L
    const val VIEWPORT_SYNC_THROTTLE_MS = 100L
    const val POINTER_SYNC_THROTTLE_MS = 50L
    const val POINTER_EXPIRY_MS = 1_800L
    const val CALLOUT_BANNER_MS = 6_000L
    const val ALERT_BANNER_MS = 6_000L
    const val MIN_RECAP_DURATION_SEC = 5L
    const val REACTION_DURATION_MS = 3_500L
    const val RECENT_DELETE_TOAST_MS = 4_000L
    const val NOTICE_DURATION_MS = 3_500L
    const val MAX_UNDO_ENTRIES = 30
    const val MAX_LEFT_ROOM_TOKENS = 8
    const val MAX_TRADE_CALLOUTS = 6
    const val MAX_REACTIONS = 6
  }
}
