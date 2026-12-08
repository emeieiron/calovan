package com.calovan.app

import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavController
import androidx.navigation.NavDestination
import androidx.navigation.NavDestination.Companion.hasRoute
import com.calovan.app.data.AccountSnapshot
import com.calovan.app.design.pagePopEnter
import com.calovan.app.design.pagePopExit
import com.calovan.app.design.pagePredictivePopEnter
import com.calovan.app.design.pagePredictivePopExit
import com.calovan.app.design.pagePushEnter
import com.calovan.app.design.pagePushExit
import com.calovan.app.design.pageTabEnter
import com.calovan.app.design.pageTabExit
import com.calovan.app.di.CalovanAppHost
import com.calovan.app.di.VenueSummary
import com.calovan.app.feature.settings.UnifiedSettingsUiState
import com.calovan.app.feature.trade.TradeVenueResolver
import com.calovan.app.store.DEFAULT_ENABLED_VENUE_IDS
import com.calovan.app.venue.model.MarketKind

internal fun navigateToTradeTarget(
  navController: NavController,
  host: CalovanAppHost,
  venueId: String,
  venueSummaries: List<VenueSummary>,
  venueSnapshots: Map<String, AccountSnapshot>,
  unifiedSettingsState: UnifiedSettingsUiState,
  canonicalIdOrMarketId: String?,
  preferredVenueId: String?,
  roomId: String?,
) {
  val cleanPreferredVenue =
    preferredVenueId?.trim()?.lowercase()?.takeIf { id ->
      id.isNotEmpty() && host.venueById(id) != null
    }
  if (canonicalIdOrMarketId.isNullOrBlank()) {
    navController.navigate(
      TradeDestination(
        marketAddress = canonicalIdOrMarketId,
        roomId = roomId,
        venueId = cleanPreferredVenue ?: venueId,
      ),
    ) {
      launchSingleTop = true
    }
    return
  }
  val catalog = host.unifiedMarketsRepository.catalog.value
  val market =
    catalog.marketByCanonicalId(canonicalIdOrMarketId)
      ?: cleanPreferredVenue?.let { catalog.marketForVenueListing(it, canonicalIdOrMarketId) }
      ?: catalog.markets.firstOrNull { m ->
        m.listings.any { it.marketId.equals(canonicalIdOrMarketId, ignoreCase = true) }
      }
      ?: catalog.markets
        .filter { it.symbol.equals(canonicalIdOrMarketId.trim(), ignoreCase = true) }
        .let { matches ->
          matches.firstOrNull { it.kind == MarketKind.PERP } ?: matches.firstOrNull()
        }
  if (market == null) {
    navController.navigate(
      TradeDestination(
        marketAddress = canonicalIdOrMarketId,
        roomId = roomId,
        venueId = cleanPreferredVenue ?: unifiedSettingsState.defaultVenueId,
      ),
    ) {
      launchSingleTop = true
    }
    return
  }
  val enabled = unifiedSettingsState.enabledVenueIds.ifEmpty { DEFAULT_ENABLED_VENUE_IDS }
  val explicit = cleanPreferredVenue?.let { market.listingFor(it) }
  val target =
    when {
      explicit != null ->
        Triple(market.canonicalId, explicit.venueId.lowercase(), explicit.marketId)
      cleanPreferredVenue != null ->
        Triple(market.canonicalId, cleanPreferredVenue, market.symbol)
      else -> {
        val resolved =
          TradeVenueResolver.resolveInitialTarget(
            market = market,
            defaultVenueId = unifiedSettingsState.defaultVenueId,
            enabledVenueIds = enabled,
            summaries = venueSummaries,
            snapshots = venueSnapshots,
          )
        Triple(resolved.canonicalId, resolved.venueId, resolved.marketId)
      }
    }
  navController.navigate(
    TradeDestination(
      marketAddress = target.third,
      roomId = roomId,
      canonicalId = target.first,
      venueId = target.second,
    ),
  ) {
    launchSingleTop = true
  }
}

internal fun AnimatedContentTransitionScope<NavBackStackEntry>.shellEnterTransition():
  EnterTransition {
  val fromTab = initialState.destination.tabOrder()
  val toTab = targetState.destination.tabOrder()
  return when {
    targetState.destination.isDetailPage() -> pagePushEnter()
    fromTab != null && toTab != null && fromTab != toTab ->
      pageTabEnter(forward = toTab > fromTab)
    else -> EnterTransition.None
  }
}

internal fun AnimatedContentTransitionScope<NavBackStackEntry>.shellExitTransition():
  ExitTransition {
  val fromTab = initialState.destination.tabOrder()
  val toTab = targetState.destination.tabOrder()
  return when {
    targetState.destination.hasRoute<AccountSetupDestination>() -> ExitTransition.None
    targetState.destination.isDetailPage() -> pagePushExit()
    fromTab != null && toTab != null && fromTab != toTab ->
      pageTabExit(forward = toTab > fromTab)
    else -> ExitTransition.None
  }
}

internal fun AnimatedContentTransitionScope<NavBackStackEntry>.shellPopEnterTransition():
  EnterTransition {
  val fromTab = initialState.destination.tabOrder()
  val toTab = targetState.destination.tabOrder()
  return when {
    initialState.destination.hasRoute<AccountSetupDestination>() -> EnterTransition.None
    initialState.destination.isDetailPage() -> pagePopEnter()
    fromTab != null && toTab != null && fromTab != toTab ->
      pageTabEnter(forward = toTab > fromTab)
    else -> EnterTransition.None
  }
}

internal fun AnimatedContentTransitionScope<NavBackStackEntry>.shellPopExitTransition():
  ExitTransition {
  val fromTab = initialState.destination.tabOrder()
  val toTab = targetState.destination.tabOrder()
  return when {
    initialState.destination.isDetailPage() -> pagePopExit()
    fromTab != null && toTab != null && fromTab != toTab ->
      pageTabExit(forward = toTab > fromTab)
    else -> ExitTransition.None
  }
}

internal fun AnimatedContentTransitionScope<NavBackStackEntry>.shellPredictivePopEnterTransition(edge: Int):
  EnterTransition {
  val fromTab = initialState.destination.tabOrder()
  val toTab = targetState.destination.tabOrder()
  return when {
    initialState.destination.isDetailPage() -> pagePredictivePopEnter(edge)
    fromTab != null && toTab != null && fromTab != toTab ->
      pageTabEnter(forward = toTab > fromTab)
    else -> EnterTransition.None
  }
}

internal fun AnimatedContentTransitionScope<NavBackStackEntry>.shellPredictivePopExitTransition(edge: Int):
  ExitTransition {
  val fromTab = initialState.destination.tabOrder()
  val toTab = targetState.destination.tabOrder()
  return when {
    initialState.destination.isDetailPage() -> pagePredictivePopExit(edge)
    fromTab != null && toTab != null && fromTab != toTab ->
      pageTabExit(forward = toTab > fromTab)
    else -> ExitTransition.None
  }
}

private fun NavDestination.tabOrder(): Int? =
  when {
    hasRoute<MarketsDestination>() -> 0
    hasRoute<PortfolioDestination>() -> 1
    else -> null
  }

internal fun NavDestination.isDetailPage(): Boolean =
  hasRoute<TradeDestination>() ||
    hasRoute<PredictionDetailDestination>() ||
    hasRoute<PositionDestination>() ||
    hasRoute<OrdersDestination>() ||
    hasRoute<AccountDestination>() ||
    hasRoute<SettingsDestination>() ||
    hasRoute<AccountSetupDestination>()
