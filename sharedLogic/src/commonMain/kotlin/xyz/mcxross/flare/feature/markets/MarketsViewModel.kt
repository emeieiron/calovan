package xyz.mcxross.flare.feature.markets

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import xyz.mcxross.flare.core.runSuspendCatching
import xyz.mcxross.flare.data.AssetCatalogRepository
import xyz.mcxross.flare.data.AssetMetadata
import xyz.mcxross.flare.data.MarketCatalog
import xyz.mcxross.flare.data.MarketQuote
import xyz.mcxross.flare.data.MarketsRepository
import xyz.mcxross.flare.data.PredictionCatalogSnapshot
import xyz.mcxross.flare.data.PredictionsRepository
import xyz.mcxross.flare.data.assetKey
import xyz.mcxross.flare.venue.DefaultPerpCategories
import xyz.mcxross.flare.venue.VenueDescriptor
import xyz.mcxross.flare.venue.model.MarketKind
import xyz.mcxross.flare.venue.model.PredictionCategory
import xyz.mcxross.flare.venue.model.PredictionEvent

enum class MarketInstrumentFilter {
  PERPETUALS,
  SPOT,
  PREDICTIONS,
}

/** Each product page keeps its own chip selection, so swiping between them never resets either. */
internal data class MarketPageFilter(
  val favoritesOnly: Boolean = true,
  val category: String? = null,
)

internal data class MarketFilter(
  val query: String = "",
  val instrument: MarketInstrumentFilter = MarketInstrumentFilter.PERPETUALS,
  val pages: Map<MarketInstrumentFilter, MarketPageFilter> =
    MarketInstrumentFilter.entries.associateWith {
      MarketPageFilter(favoritesOnly = it != MarketInstrumentFilter.PREDICTIONS)
    },
  val searching: Boolean = false,
) {
  val page: MarketPageFilter
    get() =
      pages[instrument]
        ?: MarketPageFilter(favoritesOnly = instrument != MarketInstrumentFilter.PREDICTIONS)

  fun updatePage(
    target: MarketInstrumentFilter?,
    transform: (MarketPageFilter) -> MarketPageFilter,
  ): MarketFilter {
    val key = target ?: instrument
    val defaultPage = MarketPageFilter(favoritesOnly = key != MarketInstrumentFilter.PREDICTIONS)
    return copy(pages = pages + (key to transform(pages[key] ?: defaultPage)))
  }
}

/**
 * One stop in the swipe sequence: a product and one of its chips. All, Watchlist, then each
 * category, for perpetuals and then spot.
 */
data class MarketPageKey(
  val instrument: MarketInstrumentFilter,
  val favoritesOnly: Boolean = false,
  val category: String? = null,
)

/** What one product page shows: its chips, its selection, and the markets that pass it. */
data class MarketPage(
  val favoritesOnly: Boolean = true,
  val category: String? = null,
  val categories: List<String> = emptyList(),
  val quotes: List<MarketQuote> = emptyList(),
)

/** Search spans perpetuals, spot, and predictions; each keeps its own ranked section. */
data class MarketSearchResults(
  val perpetuals: List<MarketQuote> = emptyList(),
  val spot: List<MarketQuote> = emptyList(),
  val predictions: List<PredictionEvent> = emptyList(),
) {
  val isEmpty: Boolean
    get() = perpetuals.isEmpty() && spot.isEmpty() && predictions.isEmpty()
}

data class MarketsUiState(
  val loading: Boolean = true,
  val query: String = "",
  val favoritesOnly: Boolean = true,
  val selectedInstrument: MarketInstrumentFilter = MarketInstrumentFilter.PERPETUALS,
  val availableInstruments: List<MarketInstrumentFilter> =
    listOf(MarketInstrumentFilter.PERPETUALS, MarketInstrumentFilter.SPOT),
  val selectedCategory: String? = null,
  val categories: List<String> = DefaultPerpCategories,
  val quotes: List<MarketQuote> = emptyList(),
  val stale: Boolean = true,
  val error: String? = null,
  val assets: Map<String, xyz.mcxross.flare.data.AssetMetadata> = emptyMap(),
  val searching: Boolean = false,
  val searchResults: MarketSearchResults = MarketSearchResults(),
  val predictions: PredictionCatalogSnapshot = PredictionCatalogSnapshot(),
  val pages: Map<MarketInstrumentFilter, MarketPage> = emptyMap(),
  val pageSequence: List<MarketPageKey> = MarketPageSequence,
  val pageQuotes: Map<MarketPageKey, List<MarketQuote>> = emptyMap(),
) {
  fun page(instrument: MarketInstrumentFilter): MarketPage = pages[instrument] ?: MarketPage()

  /**
   * One page's markets. Looked up here because reading [pageQuotes] from Swift converts the whole
   * map, hashing every key, on each read.
   */
  fun quotesFor(key: MarketPageKey): List<MarketQuote> = pageQuotes[key].orEmpty()

  /** One market's asset details, for the same reason as [quotesFor]. */
  fun assetFor(symbol: String): AssetMetadata? = assets[assetKey(symbol)]

  /** The chip currently chosen for [instrument], as a stop in the sequence. */
  fun currentKey(instrument: MarketInstrumentFilter): MarketPageKey =
    page(instrument).let { MarketPageKey(instrument, it.favoritesOnly, it.category) }

  companion object {
    val Empty = MarketsUiState(pageSequence = emptyList())
  }
}

sealed interface MarketsIntent {
  data object OpenSearch : MarketsIntent

  data object CloseSearch : MarketsIntent

  data class Search(val value: String) : MarketsIntent

  data class ToggleFavorite(val marketAddress: String) : MarketsIntent

  /** [instrument] names the page the chip lives on; null means the page in view. */
  data class SetFavoritesOnly(
    val enabled: Boolean,
    val instrument: MarketInstrumentFilter? = null,
  ) : MarketsIntent

  data class SetCategory(
    val category: String?,
    val instrument: MarketInstrumentFilter? = null,
  ) : MarketsIntent

  data class SetInstrument(val instrument: MarketInstrumentFilter) : MarketsIntent

  /** A swipe settled on [key]: select its product and its chip together. */
  data class ShowPage(val key: MarketPageKey) : MarketsIntent
}

class MarketsViewModel(
  private val repository: MarketsRepository,
  private val assetCatalog: AssetCatalogRepository,
  venue: VenueDescriptor,
  private val predictions: PredictionsRepository? = null,
  /** Where page projection runs; off the main thread in the app, so a refresh can't drop frames. */
  computeDispatcher: CoroutineDispatcher = Dispatchers.Main.immediate,
) : ViewModel() {
  private val filter = MutableStateFlow(MarketFilter())
  private val predictionsEnabled = venue.capabilities.predictions && predictions != null
  private val availableInstruments = buildList {
    add(MarketInstrumentFilter.PERPETUALS)
    add(MarketInstrumentFilter.SPOT)
    if (predictionsEnabled) add(MarketInstrumentFilter.PREDICTIONS)
  }
  private val perpCategories = venue.perpCategories
  /** Fixed for the venue, so every state shares this one list. */
  private val pageSequence =
    if (perpCategories == DefaultPerpCategories && !predictionsEnabled) MarketPageSequence
    else marketPageSequence(perpCategories, includePredictions = predictionsEnabled)
  private var predictionFetchJob: Job? = null

  // Only the single stateIn upstream collector accesses this cache, in its sequential transform.
  // Keep one projection across filter changes; a new catalog or metadata instance invalidates it.
  private var projectedCatalog: MarketCatalog? = null
  private var projectedAssets: Map<String, AssetMetadata>? = null
  private var projectedPages: Map<MarketPageKey, List<MarketQuote>> = emptyMap()

  val uiState: StateFlow<MarketsUiState> =
    combine(
        repository.catalog,
        assetCatalog.assets,
        filter,
      ) { catalog, assets, f ->
        Triple(catalog, assets, f)
      }
      .let { baseFlow ->
        val predRepo = predictions
        if (predRepo == null) {
          val emptyPred = PredictionCatalogSnapshot()
          baseFlow.combine(kotlinx.coroutines.flow.flowOf(emptyPred)) {
            (catalog, assets, f),
            predCatalog ->
            buildUiState(catalog, assets, f, predCatalog)
          }
        } else {
          baseFlow.combine(predRepo.catalog) { (catalog, assets, f), predCatalog ->
            buildUiState(catalog, assets, f, predCatalog)
          }
        }
      }
      .flowOn(computeDispatcher)
      .stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue =
          MarketsUiState(
            availableInstruments = availableInstruments,
            categories = marketCategories(MarketInstrumentFilter.PERPETUALS, perpCategories),
            pageSequence = pageSequence,
          ),
      )

  private fun buildUiState(
    catalog: MarketCatalog,
    assets: Map<String, AssetMetadata>,
    f: MarketFilter,
    predictionSnapshot: PredictionCatalogSnapshot,
  ): MarketsUiState {
    if (catalog !== projectedCatalog || assets !== projectedAssets) {
      projectedPages = marketPageQuotes(catalog.quotes, assets, pageSequence)
      projectedCatalog = catalog
      projectedAssets = assets
    }
    val pageQuotes = projectedPages
    val pages = availableInstruments.associateWith { instrument ->
      val page =
        f.pages[instrument]
          ?: MarketPageFilter(favoritesOnly = instrument != MarketInstrumentFilter.PREDICTIONS)
      val key = MarketPageKey(instrument, page.favoritesOnly, page.category)
      MarketPage(
        favoritesOnly = page.favoritesOnly,
        category = page.category,
        categories = marketCategories(instrument, perpCategories),
        quotes = pageQuotes[key] ?: catalog.quotes.filter { it.matches(key, assets) },
      )
    }
    val selected = pages.getValue(f.instrument)
    val baseSearch =
      if (f.searching) searchMarkets(catalog.quotes, assets, f.query) else MarketSearchResults()
    val matchingPredictions =
      if (f.searching && predictionsEnabled && f.query.isNotBlank()) {
        val q = f.query.trim()
        predictionSnapshot.events.filter { event ->
          event.title.contains(q, ignoreCase = true) ||
            (event.subtitle?.contains(q, ignoreCase = true) == true) ||
            event.category.label.contains(q, ignoreCase = true)
        }
      } else {
        emptyList()
      }
    return MarketsUiState(
      loading = catalog.loading,
      query = f.query,
      favoritesOnly = selected.favoritesOnly,
      selectedInstrument = f.instrument,
      availableInstruments = availableInstruments,
      selectedCategory = selected.category,
      categories = selected.categories,
      quotes = selected.quotes,
      stale = catalog.stale,
      error = catalog.error,
      assets = assets,
      searching = f.searching,
      searchResults = baseSearch.copy(predictions = matchingPredictions),
      predictions = predictionSnapshot,
      pages = pages,
      pageSequence = pageSequence,
      pageQuotes = pageQuotes,
    )
  }

  init {
    viewModelScope.launch { repository.refresh() }
    viewModelScope.launch { runSuspendCatching { assetCatalog.refresh() } }
    // The live stream owns freshness from here: it reconnects on its own and backfills on connect.
    if (predictionsEnabled) {
      // Predictions load once markets have had their turn, so the feed is ready before it's opened.
      viewModelScope.launch {
        delay(PREDICTIONS_PRELOAD_DELAY_MS)
        if (predictions?.catalog?.value?.events.isNullOrEmpty() && predictionFetchJob == null) {
          refreshPredictions(category = PredictionCategory.ALL, query = "")
        }
      }
    }
  }

  fun onIntent(intent: MarketsIntent) {
    when (intent) {
      // Search is its own mode: browsing filters stay untouched so closing it returns to them.
      MarketsIntent.OpenSearch -> filter.update { it.copy(searching = true, query = "") }
      MarketsIntent.CloseSearch -> {
        filter.update { it.copy(searching = false, query = "") }
        if (predictionsEnabled && filter.value.instrument == MarketInstrumentFilter.PREDICTIONS) {
          refreshPredictions(
            category =
              PredictionCategory.fromTag(
                filter.value.pages[MarketInstrumentFilter.PREDICTIONS]?.category,
              ),
            query = "",
          )
        }
      }
      is MarketsIntent.Search -> {
        filter.update { it.copy(query = intent.value) }
        if (predictionsEnabled && intent.value.trim().length >= 2) {
          refreshPredictions(category = PredictionCategory.ALL, query = intent.value)
        }
      }
      is MarketsIntent.ToggleFavorite ->
        viewModelScope.launch { repository.toggleFavorite(intent.marketAddress) }
      is MarketsIntent.SetFavoritesOnly ->
        filter.update { f ->
          f.updatePage(intent.instrument) {
            it.copy(favoritesOnly = intent.enabled, category = null)
          }
        }
      is MarketsIntent.SetCategory -> {
        filter.update { f ->
          f.updatePage(intent.instrument) {
            it.copy(category = intent.category, favoritesOnly = false)
          }
        }
        if (predictionsEnabled && intent.instrument == MarketInstrumentFilter.PREDICTIONS) {
          refreshPredictions(category = PredictionCategory.fromTag(intent.category), query = "")
        }
      }
      is MarketsIntent.SetInstrument -> {
        filter.update { it.copy(instrument = intent.instrument) }
        if (predictionsEnabled && intent.instrument == MarketInstrumentFilter.PREDICTIONS) {
          val category = filter.value.pages[MarketInstrumentFilter.PREDICTIONS]?.category
          refreshPredictions(category = PredictionCategory.fromTag(category), query = "")
        }
      }
      is MarketsIntent.ShowPage -> {
        filter.update { f ->
          f.copy(instrument = intent.key.instrument).updatePage(intent.key.instrument) {
            MarketPageFilter(intent.key.favoritesOnly, intent.key.category)
          }
        }
        if (predictionsEnabled && intent.key.instrument == MarketInstrumentFilter.PREDICTIONS) {
          refreshPredictions(category = PredictionCategory.fromTag(intent.key.category), query = "")
        }
      }
    }
  }

  private fun refreshPredictions(category: PredictionCategory, query: String) {
    val repo = predictions ?: return
    predictionFetchJob?.cancel()
    predictionFetchJob = viewModelScope.launch {
      runSuspendCatching { repo.refreshEvents(category = category, query = query) }
    }
  }
}

private fun String.normalizedCategory(): String? = trim().lowercase().takeIf { it.isNotEmpty() }

private fun MarketQuote.matches(
  key: MarketPageKey,
  assets: Map<String, xyz.mcxross.flare.data.AssetMetadata>,
): Boolean {
  val matchesInstrument =
    when (key.instrument) {
      MarketInstrumentFilter.PERPETUALS -> market.kind == MarketKind.PERP
      MarketInstrumentFilter.SPOT -> market.kind == MarketKind.SPOT
      MarketInstrumentFilter.PREDICTIONS -> false
    }
  return matchesInstrument &&
    (!key.favoritesOnly || favorite) &&
    (key.category == null ||
      (assets[assetKey(market.symbol)]?.kind?.normalizedCategory()
        ?: market.category.normalizedCategory()) == key.category)
}

internal fun marketCategories(
  instrument: MarketInstrumentFilter,
  perpCategories: List<String> = DefaultPerpCategories,
): List<String> =
  when (instrument) {
    MarketInstrumentFilter.PERPETUALS -> perpCategories
    MarketInstrumentFilter.SPOT -> spotCategoryTabs
    MarketInstrumentFilter.PREDICTIONS -> predictionCategoryTabs
  }

/** The markets on every stop of the sequence, so neighbouring pages are ready mid-swipe. */
fun marketPageQuotes(
  quotes: List<MarketQuote>,
  assets: Map<String, xyz.mcxross.flare.data.AssetMetadata>,
  sequence: List<MarketPageKey> = MarketPageSequence,
): Map<MarketPageKey, List<MarketQuote>> {
  val buckets = LinkedHashMap<MarketPageKey, MutableList<MarketQuote>>(sequence.size)
  var perpAll: MutableList<MarketQuote>? = null
  var perpFav: MutableList<MarketQuote>? = null
  val perpByCategory = HashMap<String, MutableList<MarketQuote>>()
  var spotAll: MutableList<MarketQuote>? = null
  var spotFav: MutableList<MarketQuote>? = null
  val spotByCategory = HashMap<String, MutableList<MarketQuote>>()
  val fallbackKeys = ArrayList<MarketPageKey>()

  for (key in sequence) {
    val bucket = ArrayList<MarketQuote>()
    buckets[key] = bucket
    if (key.favoritesOnly && key.category != null) {
      fallbackKeys += key
    } else {
      when (key.instrument) {
        MarketInstrumentFilter.PERPETUALS ->
          when {
            key.favoritesOnly -> perpFav = bucket
            key.category != null -> perpByCategory[key.category] = bucket
            else -> perpAll = bucket
          }
        MarketInstrumentFilter.SPOT ->
          when {
            key.favoritesOnly -> spotFav = bucket
            key.category != null -> spotByCategory[key.category] = bucket
            else -> spotAll = bucket
          }
        MarketInstrumentFilter.PREDICTIONS -> Unit
      }
    }
  }

  val needCategory =
    perpByCategory.isNotEmpty() || spotByCategory.isNotEmpty() || fallbackKeys.isNotEmpty()
  for (quote in quotes) {
    val market = quote.market
    val resolvedCategory =
      if (needCategory) {
        assets[assetKey(market.symbol)]?.kind?.normalizedCategory()
          ?: market.category.normalizedCategory()
      } else {
        null
      }
    when (market.kind) {
      MarketKind.PERP -> {
        perpAll?.add(quote)
        if (quote.favorite) perpFav?.add(quote)
        if (resolvedCategory != null) perpByCategory[resolvedCategory]?.add(quote)
      }
      MarketKind.SPOT -> {
        spotAll?.add(quote)
        if (quote.favorite) spotFav?.add(quote)
        if (resolvedCategory != null) spotByCategory[resolvedCategory]?.add(quote)
      }
    }
    if (fallbackKeys.isNotEmpty()) {
      for (extra in fallbackKeys) {
        if (quote.matches(extra, assets)) {
          buckets.getValue(extra).add(quote)
        }
      }
    }
  }
  return buckets
}

/**
 * Every stop a swipe passes through, in chip order: perpetuals, spot, and optionally predictions.
 */
fun marketPageSequence(
  perpCategories: List<String> = DefaultPerpCategories,
  includePredictions: Boolean = false,
): List<MarketPageKey> =
  listOf(MarketInstrumentFilter.PERPETUALS, MarketInstrumentFilter.SPOT).flatMap { instrument ->
    listOf(MarketPageKey(instrument), MarketPageKey(instrument, favoritesOnly = true)) +
      marketCategories(instrument, perpCategories).map { MarketPageKey(instrument, category = it) }
  } +
    if (includePredictions) {
      listOf(MarketPageKey(MarketInstrumentFilter.PREDICTIONS)) +
        predictionCategoryTabs.map {
          MarketPageKey(MarketInstrumentFilter.PREDICTIONS, category = it)
        }
    } else {
      emptyList()
    }

private val spotCategoryTabs = listOf("crypto")
private val predictionCategoryTabs =
  listOf("crypto", "politics", "sports", "economics", "tech", "culture")

/**
 * The sequence never changes, so every state shares this one list: screens holding it see the same
 * instance on each price tick and don't recompose for it. Declared after the category lists it
 * reads.
 */
internal val MarketPageSequence: List<MarketPageKey> = marketPageSequence()

/**
 * Ranks every market, perpetual and spot, against [query]: exact ticker, ticker prefix, name
 * prefix, anything containing the text, then category. An empty query lists the watchlist.
 */
fun searchMarkets(
  quotes: List<MarketQuote>,
  assets: Map<String, xyz.mcxross.flare.data.AssetMetadata>,
  query: String,
): MarketSearchResults {
  val normalized = query.trim().lowercase()
  val matches =
    if (normalized.isEmpty()) quotes.filter { it.favorite }
    else
      quotes
        .mapNotNull { quote ->
          marketMatchRank(quote, assets[assetKey(quote.market.symbol)], normalized)?.let {
            quote to it
          }
        }
        .sortedBy { it.second }
        .map { it.first }
  return MarketSearchResults(
    perpetuals = matches.filter { it.market.kind == MarketKind.PERP },
    spot = matches.filter { it.market.kind == MarketKind.SPOT },
  )
}

private fun marketMatchRank(
  quote: MarketQuote,
  asset: xyz.mcxross.flare.data.AssetMetadata?,
  query: String,
): Int? {
  val ticker = quote.market.symbol.substringBefore('/').lowercase()
  val names = listOfNotNull(quote.market.displayName, asset?.name).map { it.lowercase() }
  val kind = (asset?.kind ?: quote.market.category).lowercase()
  return when {
    ticker == query -> 0
    ticker.startsWith(query) -> 1
    names.any { it.startsWith(query) } -> 2
    ticker.contains(query) || names.any { it.contains(query) } -> 3
    kind.isNotBlank() &&
      (kind.contains(query) || marketCategoryLabel(kind).lowercase().contains(query)) -> 4
    else -> null
  }
}

fun marketCategoryLabel(category: String): String =
  when (category.trim().lowercase()) {
    "equity" -> "Equities"
    else -> category.trim().replaceFirstChar(Char::titlecase)
  }

fun marketSectionTitle(state: MarketsUiState): String =
  marketSectionTitle(state.favoritesOnly, state.selectedCategory)

fun marketSectionTitle(favoritesOnly: Boolean, category: String?): String =
  when {
    favoritesOnly -> "Your watchlist"
    category != null -> marketCategoryLabel(category)
    else -> "All markets"
  }

private const val PREDICTIONS_PRELOAD_DELAY_MS = 1_500L
