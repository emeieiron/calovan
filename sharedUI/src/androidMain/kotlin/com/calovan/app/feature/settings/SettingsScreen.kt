package com.calovan.app.feature.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.calovan.app.data.formatCalendarDate
import com.calovan.app.design.CalovanTextButtonTone
import com.calovan.app.design.CalovanTextButton
import com.calovan.app.design.ActionNotice
import com.calovan.app.design.ActionRow
import com.calovan.app.design.BackBar
import com.calovan.app.design.CalovanButton
import com.calovan.app.design.CalovanButtonStyle
import com.calovan.app.design.CalovanChip
import com.calovan.app.design.CalovanColors
import com.calovan.app.design.CalovanConfirmSheet
import com.calovan.app.design.CalovanIcons
import com.calovan.app.design.CalovanSheet
import com.calovan.app.design.CalovanSkeletonBox
import com.calovan.app.design.DetailRow
import com.calovan.app.design.LocalVenue
import com.calovan.app.design.NoticeTone
import com.calovan.app.design.SectionLabel
import com.calovan.app.design.SwitchRow
import com.calovan.app.design.UnavailableNotice
import com.calovan.app.design.rememberAppVersion
import com.calovan.app.design.rememberCalovanShimmer
import com.calovan.app.design.rememberSensitiveClipboard
import com.calovan.app.design.shortAddress
import com.calovan.app.feature.auto.AutoTradingRuntime
import com.calovan.app.feature.referrals.ReferralCodeField
import com.calovan.app.feature.referrals.ReferralEligibility
import com.calovan.app.store.CalovanPreferences
import com.calovan.app.store.walletDisplayName
import com.calovan.app.venue.Network
import com.calovan.app.venue.model.ActionKind
import com.calovan.app.venue.model.MarketKind
import com.calovan.app.venue.model.TradingKey
import com.calovan.app.venue.model.TradingKeyScope
import com.valentinilk.shimmer.shimmer
import org.koin.compose.koinInject
import org.koin.compose.viewmodel.koinViewModel

@Composable
fun SettingsRoute(
  onBack: () -> Unit,
  modifier: Modifier = Modifier,
  unifiedViewModel: UnifiedSettingsViewModel? = null,
  viewModel: SettingsViewModel = koinViewModel(),
  jevViewModel: JevSettingsViewModel = koinViewModel(),
) {
  val state by viewModel.uiState.collectAsStateWithLifecycle()
  val unifiedState = unifiedViewModel?.uiState?.collectAsStateWithLifecycle()?.value
  val lifecycleOwner = LocalLifecycleOwner.current
  LaunchedEffect(viewModel, lifecycleOwner) {
    lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
      viewModel.followReferralsWhileVisible()
    }
  }
  val autoRuntime: AutoTradingRuntime = koinInject()
  LifecycleEventEffect(Lifecycle.Event.ON_STOP) { viewModel.onIntent(SettingsIntent.HideSecret) }
  DisposableEffect(viewModel) { onDispose { viewModel.onIntent(SettingsIntent.HideSecret) } }
  val jevState by jevViewModel.uiState.collectAsStateWithLifecycle()
  LifecycleEventEffect(Lifecycle.Event.ON_STOP) { jevViewModel.onIntent(JevSettingsIntent.Dismiss) }
  DisposableEffect(jevViewModel) { onDispose { jevViewModel.onIntent(JevSettingsIntent.Dismiss) } }
  SettingsScreen(
    state,
    viewModel::onIntent,
    onBack,
    modifier,
    jevState,
    jevViewModel::onIntent,
    onStopAuto = { autoRuntime.pause("Paused in Settings") },
    unifiedState = unifiedState,
    onSelectDefaultVenue = { unifiedViewModel?.setDefaultVenue(it) },
    onToggleVenueEnabled = { id, enabled -> unifiedViewModel?.setVenueEnabled(id, enabled) },
    onSetGlobalSlippage = { bps ->
      unifiedViewModel?.setGlobalSlippageBps(bps)
        ?: viewModel.onIntent(SettingsIntent.SetSlippage(bps))
    },
  )
}

@Composable
fun SettingsScreen(
  state: SettingsUiState,
  onIntent: (SettingsIntent) -> Unit,
  onBack: () -> Unit,
  modifier: Modifier = Modifier,
  jevState: JevSettingsUiState = JevSettingsUiState(),
  onJevIntent: (JevSettingsIntent) -> Unit = {},
  onStopAuto: (() -> Unit)? = null,
  unifiedState: UnifiedSettingsUiState? = null,
  onSelectDefaultVenue: (String) -> Unit = {},
  onToggleVenueEnabled: (String, Boolean) -> Unit = { _, _ -> },
  onSetGlobalSlippage: (Int) -> Unit = { onIntent(SettingsIntent.SetSlippage(it)) },
) {
  val venue = LocalVenue.current
  var showAccess by remember { mutableStateOf(false) }
  var showBuilderSheet by remember { mutableStateOf(false) }
  var showReferralSheet by remember { mutableStateOf(false) }
  LaunchedEffect(state.profile) { showReferralSheet = false }
  LaunchedEffect(state.referralManaged, state.referral.enabled, state.referral.pending) {
    if (state.referralManaged && !state.referral.enabled && !state.referral.pending)
      showReferralSheet = false
  }
  var revokeProduct by remember { mutableStateOf<MarketKind?>(null) }
  var revokeAddress by remember { mutableStateOf<String?>(null) }
  var showSecurity by remember { mutableStateOf(false) }
  var removal by remember { mutableStateOf<SettingsIntent?>(null) }

  Column(
    modifier
      .fillMaxSize()
      .background(CalovanColors.Canvas)
      .verticalScroll(rememberScrollState())
      .padding(horizontal = 24.dp),
  ) {
    BackBar(title = "Settings", onBack = onBack)

    if (unifiedState != null && unifiedState.venues.isNotEmpty()) {
      SectionLabel("Venues")
      Text(
        "Default venue",
        Modifier.padding(top = 4.dp),
        style = MaterialTheme.typography.bodyLarge,
      )
      Text(
        "Preferred exchange when an asset trades on multiple venues.",
        Modifier.padding(top = 6.dp),
        color = CalovanColors.TextSecondary,
        style = MaterialTheme.typography.bodySmall,
      )
      Row(
        Modifier.fillMaxWidth().padding(top = 14.dp, bottom = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        unifiedState.venues.forEach { summary ->
          CalovanChip(
            text = summary.descriptor.displayName,
            selected = unifiedState.defaultVenueId == summary.venueId,
            onClick = { onSelectDefaultVenue(summary.venueId) },
            modifier = Modifier.weight(1f),
            horizontalPadding = 4.dp,
          )
        }
      }
      unifiedState.venues.forEach { summary ->
        val enabled = unifiedState.isVenueEnabled(summary.venueId)
        SwitchRow(
          title = summary.descriptor.displayName,
          subtitle =
            "Include ${summary.descriptor.chainSubtitle} markets in feed and Trade switcher.",
          checked = enabled,
          onCheckedChange = { next -> onToggleVenueEnabled(summary.venueId, next) },
          enabled = unifiedState.canDisableVenue(summary.venueId),
        )
      }
      HorizontalDivider(Modifier.padding(vertical = 16.dp), color = CalovanColors.BorderSubtle)
    }

    SectionLabel("Trading")
    Text(
      "Maximum slippage",
      Modifier.padding(top = 4.dp),
      style = MaterialTheme.typography.bodyLarge,
    )
    Text(
      "Global default across all venues. Orders cancel if price moves beyond this threshold.",
      Modifier.padding(top = 6.dp),
      color = CalovanColors.TextSecondary,
      style = MaterialTheme.typography.bodySmall,
    )
    Row(
      Modifier.fillMaxWidth().padding(top = 14.dp),
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      val currentSlippage = unifiedState?.globalSlippageBps ?: state.preferences.slippageBps
      listOf(10, 50, 100, 200).forEach { bps ->
        CalovanChip(
          "${bps / 100.0}%",
          currentSlippage == bps,
          { onSetGlobalSlippage(bps) },
          Modifier.weight(1f),
        )
      }
    }

    Spacer(Modifier.height(8.dp))

    SwitchRow(
      "Confirm transactions",
      if (state.preferences.autoTradingActive)
        "Off while real auto trading is active. Restored when the run stops."
      else
        "Ask for your fingerprint, face, or passcode before each order, cancellation, or position change.",
      state.preferences.confirmTransactions,
      { onIntent(SettingsIntent.SetConfirmTransactions(it)) },
      enabled = !state.busy && !state.preferences.autoTradingActive,
    )
    if (state.preferences.autoTradingActive && onStopAuto != null) {
      ActionRow(
        "Pause auto trading",
        "Stop new orders and restore transaction confirmation",
        onClick = onStopAuto,
      )
    }

    ActionRow(
      "Trading access",
      "Devices and keys that can place orders",
      CalovanIcons.Device,
      onClick = {
        showAccess = true
        onIntent(SettingsIntent.LoadDelegations)
      },
    )

    ActionRow(
      "Jev confluence",
      if (jevState.metadata.enabled) "Enabled"
      else if (jevState.metadata.configured) "API key saved · Off"
      else "Optional strategy second opinion",
      CalovanIcons.Key,
      onClick = { onJevIntent(JevSettingsIntent.Open) },
    )

    val offersBuilder = state.defaultBuilderAddress.isNotBlank()
    val managedReferralVisible = state.referral.enabled || state.referral.pending
    if (
      state.profile.ownerAddress != null &&
        (offersBuilder || state.referralManaged && managedReferralVisible)
    ) {
      SectionLabel("Protocol & Rewards")
      if (offersBuilder) {
        ActionRow(
          "Builder support",
          builderStatus(state.preferences),
          CalovanIcons.Heart,
          onClick = { showBuilderSheet = true },
        )
      }
      if (state.referralManaged && managedReferralVisible) {
        ActionRow(
          "Referral code",
          when {
            state.referral.pending -> "Confirmation pending"
            state.referral.eligibility == ReferralEligibility.BOUND ->
              state.referral.appliedCode.orEmpty()
            else -> "Enter a referral code"
          },
          CalovanIcons.Gift,
          onClick = { showReferralSheet = true },
        )
      }
    }

    ActionRow(
      "Security & recovery",
      "Back up keys and manage this device",
      CalovanIcons.Key,
      onClick = { showSecurity = true },
    )

    SectionLabel("About")
    DetailRow("Network", "${venue.chain.name} ${venue.network.label()}")
    DetailRow("DEX Protocol", venue.displayName)
    rememberAppVersion().takeIf(String::isNotBlank)?.let { DetailRow("Version", it) }

    state.error?.let {
      ActionNotice(it, Modifier.padding(top = 16.dp, bottom = 24.dp), NoticeTone.ALERT)
    }
    Spacer(Modifier.height(24.dp))
  }

  if (jevState.sheetOpen) JevKeySheet(jevState, onJevIntent)

  // A confirmation takes the place of the sheet that asked for it, rather than stacking on it.
  if (showAccess && revokeAddress == null) {
    CalovanSheet("Trading access", { showAccess = false }) {
      Text(
        "These keys can place and cancel orders for your trading account. Only your wallet can " +
          "move funds.",
        color = CalovanColors.TextSecondary,
        style = MaterialTheme.typography.bodyMedium,
      )
      Spacer(Modifier.height(12.dp))
      state.delegations.forEach { key ->
        val thisDevice = key.address.equals(state.profile.apiWalletAddress, ignoreCase = true)
        ActionRow(
          if (thisDevice) "This device" else shortAddress(key.address),
          tradingKeySummary(key),
          enabled = !state.busy,
          onClick = { revokeAddress = key.address },
        )
      }
      if (state.delegationsLoaded && state.delegations.isEmpty()) {
        Text("Nothing can trade for this account yet.")
      }
      if (!state.delegationsLoaded && state.error == null) {
        val shimmer = rememberCalovanShimmer()
        Column(
          Modifier.fillMaxWidth().padding(top = 12.dp).semantics {
            contentDescription = "Loading authorized keys"
          },
          verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          repeat(2) {
            CalovanSkeletonBox(Modifier.fillMaxWidth().height(52.dp).shimmer(shimmer))
          }
        }
      }
      state.error?.let { ActionNotice(it, Modifier.padding(top = 12.dp), NoticeTone.ALERT) }
    }
  }

  revokeAddress?.let { address ->
    val thisDevice = address.equals(state.profile.apiWalletAddress, ignoreCase = true)
    CalovanConfirmSheet(
      title = if (thisDevice) "Turn off trading here?" else "Revoke trading access?",
      message =
        if (thisDevice) {
          "This device will stop placing orders until you enable trading again. Your funds stay " +
            "in your account."
        } else {
          "${shortAddress(address)} will no longer be able to trade for this account."
        },
      confirmLabel = if (thisDevice) "Turn off" else "Revoke",
      onConfirm = {
        revokeAddress = null
        onIntent(SettingsIntent.RevokeDelegate(address))
      },
      onDismiss = { revokeAddress = null },
    )
  }

  if (showSecurity && state.revealedSecret == null && removal == null) {
    CalovanSheet("Security & recovery", { showSecurity = false }) {
      if (state.profile.ownerAddress != null) {
        ActionRow(
          "Show recovery phrase",
          enabled = !state.busy,
          onClick = { onIntent(SettingsIntent.ExportOwner) },
        )
      }
      if (state.profile.apiWalletAddress != null) {
        ActionRow(
          "Show trading key",
          enabled = !state.busy,
          onClick = { onIntent(SettingsIntent.ExportApi) },
        )
        ActionRow(
          "Remove trading key",
          "Remove this key from this device",
          enabled = !state.busy,
          onClick = { removal = SettingsIntent.RemoveApi },
        )
      }
      if (state.profile.ownerAddress != null) {
        ActionRow(
          "Remove owner key",
          "Remove this wallet from this device",
          enabled = !state.busy,
          onClick = { removal = SettingsIntent.RemoveOwner },
        )
      }
      if (state.profile.apiOnly) {
        Text(
          "Deposits and withdrawals require your main wallet.",
          Modifier.padding(top = 16.dp),
          color = CalovanColors.TextSecondary,
          style = MaterialTheme.typography.bodyMedium,
        )
      }
    }
  }

  state.revealedSecret?.let { secret ->
    CalovanSheet(
      state.revealedSecretLabel.orEmpty(),
      { onIntent(SettingsIntent.HideSecret) },
      secure = true,
    ) {
      val sensitiveClipboard = rememberSensitiveClipboard()
      var copied by remember(secret) { mutableStateOf(false) }
      Text(
        "Keep this private. Anyone who has it can use your account.",
        color = CalovanColors.TextSecondary,
        style = MaterialTheme.typography.bodyMedium,
      )
      Text(secret, Modifier.padding(vertical = 24.dp), style = MaterialTheme.typography.bodyLarge)
      if (copied) {
        Text(
          "Copied. Clipboard clears automatically in 60 seconds.",
          Modifier.padding(bottom = 12.dp),
          color = CalovanColors.TextSecondary,
          style = MaterialTheme.typography.bodySmall,
        )
      }
      CalovanButton(
        if (copied) "Copied" else "Copy secret",
        onClick = {
          sensitiveClipboard.copy(state.revealedSecretLabel ?: "Secret", secret)
          copied = true
        },
        Modifier.fillMaxWidth(),
      )
      CalovanButton(
        "Hide",
        { onIntent(SettingsIntent.HideSecret) },
        Modifier.fillMaxWidth().padding(top = 12.dp),
        style = CalovanButtonStyle.OUTLINE,
      )
    }
  }

  removal?.let { intent ->
    val profiles = state.preferences.profiles
    val active = profiles.firstOrNull { it.id == state.preferences.activeProfileId }
    val walletLabel =
      active?.walletDisplayName(profiles.indexOf(active).coerceAtLeast(0)) ?: "Wallet"
    val removed =
      if (intent == SettingsIntent.RemoveApi) {
        "$walletLabel’s trading key, ${shortAddress(state.profile.apiWalletAddress.orEmpty())}"
      } else {
        "$walletLabel, ${shortAddress(state.profile.ownerAddress.orEmpty())}"
      }
    val advice =
      when {
        intent != SettingsIntent.RemoveApi ->
          "Save your recovery phrase or private key first. You’ll need it to return."
        state.profile.ownerAddress != null ->
          "Trading stops on this device until you enable trading again, which makes a new key."
        else -> "Save its private key first. You’ll need it to trade from this device again."
      }
    CalovanConfirmSheet(
      title = "Remove from this device?",
      message = "This removes $removed. $advice",
      confirmLabel = "Remove",
      onConfirm = {
        removal = null
        showSecurity = false
        onIntent(intent)
      },
      onDismiss = { removal = null },
    )
  }

  if (showBuilderSheet && revokeProduct == null) {
    val preferences = state.preferences
    CalovanSheet("Builder support", { showBuilderSheet = false }) {
      val maxRateText =
        builderRateLabel(venue.maxBuilderFeeBps.takeIf { it > 0 } ?: state.maxBuilderFeeBps)
      Text(
        "Support Calovan with a small share of each order. Perpetuals and spot each have their own " +
          (if (venue.builderFee?.separateSpotApproval != false) "rate and on-chain approval"
          else "rate, under one on-chain approval") +
          ", capped at $maxRateText by ${venue.displayName}. " +
          "It applies to every trading account in this wallet.",
        color = CalovanColors.TextSecondary,
        style = MaterialTheme.typography.bodyMedium,
      )
      listOf(
          Triple(MarketKind.PERP, preferences.builderApproved, preferences.builderFeeBps),
          Triple(MarketKind.SPOT, preferences.spotBuilderApproved, preferences.spotBuilderFeeBps),
        )
        .filter { (product) -> product == MarketKind.PERP || state.capabilities.spot }
        .forEachIndexed { index, (product, approved, bps) ->
          if (index > 0)
            HorizontalDivider(Modifier.padding(top = 24.dp), color = CalovanColors.BorderSubtle)
          BuilderProductSection(
            title = if (product == MarketKind.PERP) "Perpetuals" else "Spot",
            approved = approved,
            basisPoints = bps,
            maxRateText = maxRateText,
            pending = state.builderPending == product,
            enabled =
              !state.busy &&
                state.profile.ownerAddress != null &&
                state.capabilities.unavailableReason(ActionKind.SETUP) == null,
            onRate = { onIntent(SettingsIntent.SetBuilderFeeBps(product, it)) },
            onRevoke = { revokeProduct = product },
          )
        }
      state.builderSelfPay?.let { offer ->
        ActionNotice(
          "Calovan can’t cover the network fee right now, so your wallet pays it: about " +
            "${venue.chain.feeAmount(offer.estimate)}.",
          Modifier.padding(top = 16.dp),
        )
        CalovanButton(
          if (offer.basisPoints == null) "Pay the fee and revoke" else "Pay the fee and approve",
          { onIntent(SettingsIntent.ConfirmBuilderSelfPay) },
          Modifier.fillMaxWidth().padding(top = 12.dp),
          working = state.builderPending == offer.product,
          enabled = !state.busy,
        )
      }
      state.capabilities.unavailableReason(ActionKind.SETUP)?.let {
        UnavailableNotice(it, state.setupNeed, Modifier.padding(top = 16.dp))
      }
      Spacer(Modifier.height(24.dp))
      Text(
        "Paid to Calovan’s builder address, ${shortAddress(preferences.builderAddress ?: state.defaultBuilderAddress)}",
        color = CalovanColors.TextTertiary,
        style = MaterialTheme.typography.bodySmall,
      )
      state.error?.let {
        Spacer(Modifier.height(16.dp))
        ActionNotice(it, tone = NoticeTone.ALERT)
      }
    }
  }

  if (showReferralSheet && state.referralManaged) {
    CalovanSheet("Referral code", { showReferralSheet = false }) {
      ReferralCodeField(
        state.referral,
        { onIntent(SettingsIntent.ChangeReferralCode(it)) },
        explainIneligible = true,
      )
      if (
        state.referral.eligibility != ReferralEligibility.INELIGIBLE &&
          state.referral.eligibility != ReferralEligibility.BOUND
      ) {
        Spacer(Modifier.height(20.dp))
        CalovanButton(
          if (state.referral.pending) "Retry referral" else "Apply code",
          { onIntent(SettingsIntent.RedeemReferralCode) },
          Modifier.fillMaxWidth(),
          enabled = state.referral.canApply || state.referral.pending && !state.referral.applying,
          working = state.referral.applying,
        )
      }
    }
  }

  revokeProduct?.let { product ->
    val name = if (product == MarketKind.PERP) "perpetuals" else "spot"
    CalovanConfirmSheet(
      title = "Revoke $name approval?",
      message =
        "This submits an on-chain transaction. Your $name orders will stop including the builder fee.",
      confirmLabel = "Revoke",
      onConfirm = {
        revokeProduct = null
        onIntent(SettingsIntent.RevokeBuilderFee(product))
      },
      onDismiss = { revokeProduct = null },
    )
  }
}

private fun Network.label(): String = name.lowercase().replaceFirstChar(Char::uppercase)

private val BuilderRates = listOf(0 to "Off", 2 to "0.02%", 5 to "0.05%", 10 to "0.10%")

private fun builderRateLabel(bps: Int): String =
  BuilderRates.firstOrNull { it.first == bps }?.second ?: "${bps / 100.0}%"

/** Each product's live rate, e.g. "Perpetuals 0.05% · Spot 0.02%". */
private fun builderStatus(preferences: CalovanPreferences): String =
  listOfNotNull(
      "Perpetuals ${builderRateLabel(preferences.builderFeeBps)}"
        .takeIf {
          preferences.builderApproved && preferences.builderFeeBps > 0
        },
      "Spot ${builderRateLabel(preferences.spotBuilderFeeBps)}"
        .takeIf {
          preferences.spotBuilderApproved && preferences.spotBuilderFeeBps > 0
        },
    )
    .joinToString(" · ")
    .ifEmpty { "Off" }

/**
 * One product's builder support: its approval, its own rate, and a way to revoke. Picking a rate on
 * an unapproved product asks the wallet to approve it first.
 */
@Composable
private fun BuilderProductSection(
  title: String,
  approved: Boolean,
  basisPoints: Int,
  maxRateText: String,
  pending: Boolean,
  enabled: Boolean,
  onRate: (Int) -> Unit,
  onRevoke: () -> Unit,
) {
  Row(
    Modifier.fillMaxWidth().padding(top = 24.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Column(Modifier.weight(1f)) {
      Text(title, style = MaterialTheme.typography.titleSmall)
      Text(
        when {
          pending -> if (approved) "Revoking on-chain…" else "Approving on-chain…"
          approved -> "Approved on-chain up to $maxRateText"
          else -> "Not approved. Picking a rate asks your wallet to approve it."
        },
        Modifier.padding(top = 4.dp),
        color = CalovanColors.TextSecondary,
        style = MaterialTheme.typography.bodySmall,
      )
    }
    if (approved) {
      // No trailing inset, so the label lines up with the chips' right edge.
      CalovanTextButton(
        "Revoke",
        onRevoke,
        enabled = enabled,
        tone = CalovanTextButtonTone.QUIET,
        contentPadding = PaddingValues(start = 12.dp),
      )
    }
  }
  Spacer(Modifier.height(12.dp))
  Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    // Nothing is charged without an approval, so the rate reads as off until one exists.
    val effective = if (approved) basisPoints else 0
    BuilderRates.forEach { (bps, label) ->
      CalovanChip(label, effective == bps, { onRate(bps) }, Modifier.weight(1f), enabled = enabled)
    }
  }
}

/** What a trading key actually permits, in place of the venue's raw permission. */
private fun tradingKeySummary(key: TradingKey): String {
  val scope =
    when (key.scope) {
      TradingKeyScope.ALL_MARKETS -> "Can trade all markets"
      TradingKeyScope.PERP_MARKETS -> "Can trade perp markets"
      TradingKeyScope.SPOT_MARKETS -> "Can trade spot markets"
      TradingKeyScope.ONE_MARKET -> "Can trade ${key.marketId ?: "one market"}"
    }
  val expiry = key.expiresAtMs?.let { " · expires ${formatCalendarDate(it)}" }
  return scope + expiry.orEmpty()
}
