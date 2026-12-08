package com.calovan.app.feature.settings

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.calovan.app.data.formatQuantity
import com.calovan.app.data.formatTokenBalance
import com.calovan.app.design.CalovanTextButtonTone
import com.calovan.app.design.CalovanTextButton
import com.calovan.app.design.ActionNotice
import com.calovan.app.design.ActionRow
import com.calovan.app.design.CalovanAddressField
import com.calovan.app.design.CalovanAmountField
import com.calovan.app.design.CalovanButton
import com.calovan.app.design.CalovanColors
import com.calovan.app.design.CalovanIcons
import com.calovan.app.design.CalovanQrCode
import com.calovan.app.design.CalovanRadius
import com.calovan.app.design.CalovanSegmentedControl
import com.calovan.app.design.CalovanSheet
import com.calovan.app.design.CalovanSheetFullHeight
import com.calovan.app.design.DetailRow
import com.calovan.app.design.LocalTransactionExplorer
import com.calovan.app.design.LocalVenue
import com.calovan.app.design.NoticeTone
import com.calovan.app.design.Outcome
import com.calovan.app.design.OutcomeIcon
import com.calovan.app.design.actionFailure
import com.calovan.app.design.emphasizedAddress
import com.calovan.app.design.fullBleed
import com.calovan.app.design.rememberOutcomeReveal
import com.calovan.app.design.shortAddress
import com.calovan.app.feature.onboarding.LocalCredentialParser
import com.calovan.app.feature.portfolio.FundingMode
import com.calovan.app.feature.portfolio.FundingSheet
import com.calovan.app.feature.portfolio.PortfolioIntent
import com.calovan.app.feature.portfolio.PortfolioViewModel
import com.calovan.app.venue.model.ActionState
import kotlin.math.floor
import kotlinx.coroutines.delay
import org.koin.compose.viewmodel.koinViewModel

/** Scoped owner whose lifetime ends when the active wallet changes. */
val LocalWalletViewModels = staticCompositionLocalOf<ViewModelStoreOwner?> { null }

enum class VenueCustodySheetKind {
  RECEIVE,
  FUNDING,
  WITHDRAW,
}

data class ActiveVenueCustodySheet(
  val venueId: String,
  val kind: VenueCustodySheetKind,
)

@Suppress("DEPRECATION")
@Composable
fun VenueReceiveSheet(
  address: String,
  onDismiss: () -> Unit,
) {
  val venue = LocalVenue.current
  val chain = venue.chain
  val receive = venue.receive
  val clipboard = LocalClipboardManager.current
  var copied by remember { mutableStateOf(false) }
  LaunchedEffect(copied) {
    if (copied) {
      delay(1_600)
      copied = false
    }
  }
  val accountLabel =
    if (venue.setup.openTradingAccount) "your ${chain.name} main wallet"
    else "your ${venue.displayName} wallet"
  val onCopy = {
    clipboard.setText(AnnotatedString(address))
    copied = true
  }
  CalovanSheet("Receive · ${venue.displayName}", onDismiss, heightFraction = CalovanSheetFullHeight) {
    Text(
      receive?.summary
        ?: "Send ${chain.depositAssets.joinToString(" or ")} on the ${chain.name} network to $accountLabel.",
      color = CalovanColors.TextSecondary,
      style = MaterialTheme.typography.bodyMedium,
    )
    BoxWithConstraints(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
      val codeSize = minOf(maxWidth * 0.84f, maxHeight - 112.dp, 320.dp).coerceAtLeast(168.dp)
      Column(horizontalAlignment = Alignment.CenterHorizontally) {
        CalovanQrCode(address, "QR code for your ${chain.name} address", Modifier.size(codeSize))
        ReceiveAddress(address, onCopy, Modifier.padding(top = 20.dp))
      }
    }
    ActionNotice(
      receive?.warning
        ?: ("Only send ${chain.name}-native ${chain.depositAssets.joinToString(" and ")}. Assets sent " +
          "from other networks can be lost for good."),
      tone = NoticeTone.INFO,
    )
    CalovanButton(
      text = if (copied) "Copied" else "Copy address",
      onClick = onCopy,
      modifier = Modifier.fillMaxWidth().padding(top = 16.dp),
    )
  }
}

@Composable
fun VenueFundingSheetHost(
  onDismiss: () -> Unit,
  viewModel: PortfolioViewModel = koinViewModel(),
) {
  val state by viewModel.uiState.collectAsStateWithLifecycle()
  var opened by remember { mutableStateOf(false) }
  LaunchedEffect(viewModel) { viewModel.onIntent(PortfolioIntent.OpenFunding(FundingMode.DEPOSIT)) }
  LaunchedEffect(state.fundingMode) {
    if (state.fundingMode != null) opened = true else if (opened) onDismiss()
  }
  DisposableEffect(viewModel) {
    onDispose { viewModel.onIntent(PortfolioIntent.CloseFunding) }
  }
  if (state.fundingMode != null) {
    FundingSheet(state = state, onIntent = viewModel::onIntent)
  }
}

@Composable
fun VenueWithdrawSheetHost(
  onDismiss: () -> Unit,
  viewModel: SettingsViewModel = koinViewModel(),
) {
  val state by viewModel.uiState.collectAsStateWithLifecycle()
  LaunchedEffect(viewModel) { viewModel.onIntent(SettingsIntent.OpenWithdraw) }
  DisposableEffect(viewModel) {
    onDispose { viewModel.onIntent(SettingsIntent.DismissWithdraw) }
  }
  WithdrawSheet(
    state = state,
    onIntent = viewModel::onIntent,
    onDismiss = {
      viewModel.onIntent(SettingsIntent.DismissWithdraw)
      onDismiss()
    },
  )
}

@Composable
private fun ReceiveAddress(address: String, onCopy: () -> Unit, modifier: Modifier = Modifier) {
  Text(
    emphasizedAddress(address),
    modifier
      .clip(RoundedCornerShape(CalovanRadius.Sm))
      .clickable(role = Role.Button, onClickLabel = "Copy address", onClick = onCopy)
      .padding(horizontal = 12.dp, vertical = 8.dp),
    style = MaterialTheme.typography.bodyMedium,
    textAlign = TextAlign.Center,
  )
}

private enum class WithdrawStage {
  FORM,
  REVIEW,
  SENT,
  FAILED,
}

@Composable
fun WithdrawSheet(
  state: SettingsUiState,
  onIntent: (SettingsIntent) -> Unit,
  onDismiss: () -> Unit,
  startInReview: Boolean = state.pendingWithdrawal != null,
) {
  var reviewing by rememberSaveable { mutableStateOf(startInReview) }
  val resuming = rememberSaveable { state.pendingWithdrawal != null }
  val transaction = state.withdrawTransaction
  val stage =
    when {
      transaction is ActionState.Committed -> WithdrawStage.SENT
      !state.withdrawing &&
        transaction != null &&
        (transaction is ActionState.Failed || state.withdrawError != null) -> WithdrawStage.FAILED
      reviewing || state.withdrawing -> WithdrawStage.REVIEW
      else -> WithdrawStage.FORM
    }
  CalovanSheet(
    title =
      when (stage) {
        WithdrawStage.FORM -> "Withdraw"
        WithdrawStage.REVIEW -> "Review withdrawal"
        WithdrawStage.SENT,
        WithdrawStage.FAILED -> null
      },
    onDismiss = onDismiss,
    dismissible = !state.withdrawing,
  ) {
    Column(Modifier.fullBleed().animateContentSize().padding(horizontal = 24.dp)) {
      when (stage) {
        WithdrawStage.FORM -> WithdrawForm(state, onIntent) { reviewing = true }
        WithdrawStage.REVIEW -> WithdrawReview(state, onIntent, resuming) { reviewing = false }
        WithdrawStage.SENT ->
          WithdrawSent(state, (transaction as ActionState.Committed).reference, onDismiss)
        WithdrawStage.FAILED ->
          WithdrawFailed(state, onIntent) {
            onIntent(SettingsIntent.EditWithdraw)
            reviewing = false
          }
      }
    }
  }
}

@Composable
private fun WithdrawForm(
  state: SettingsUiState,
  onIntent: (SettingsIntent) -> Unit,
  onReview: () -> Unit,
) {
  val venue = LocalVenue.current
  val terms = venue.withdrawal
  val chainName =
    if (state.withdrawOnVenue) venue.chain.name else terms?.network ?: venue.chain.name
  val credentials = LocalCredentialParser.current
  val destination = state.withdrawDestination.trim()
  val addressInvalid = destination.isNotEmpty() && !credentials.isAddress(destination)
  val amount = state.withdrawAmount.toDoubleOrNull()
  val available = state.withdrawable
  val exceeds = amount != null && available != null && amount > available + BALANCE_EPSILON
  val fee = withdrawalFee(state)
  val coversFee = fee == null || (amount != null && amount > fee)
  val canReview =
    credentials.isAddress(destination) && amount != null && amount > 0.0 && !exceeds && coversFee
  if (terms?.internalTransfers == true) {
    CalovanSegmentedControl(
      listOf(false, true),
      state.withdrawOnVenue,
      { onIntent(SettingsIntent.SetWithdrawOnVenue(it)) },
      { if (it) "On ${venue.chain.name}" else "To ${terms.network}" },
      Modifier.fillMaxWidth().padding(bottom = 16.dp),
    )
  }
  Text(
    if (state.withdrawOnVenue) "Send USDC from your trading account to another $chainName account."
    else "Send USDC from your trading account to any $chainName address.",
    color = CalovanColors.TextSecondary,
    style = MaterialTheme.typography.bodyMedium,
  )
  CalovanAddressField(
    state.withdrawDestination,
    { onIntent(SettingsIntent.ChangeWithdrawDestination(it)) },
    Modifier.fillMaxWidth().padding(top = 20.dp),
    label = "Recipient",
    placeholder = "$chainName address",
    isError = addressInvalid,
    supportingText = if (addressInvalid) "Enter a valid $chainName address." else null,
  )
  CalovanAmountField(
    value = state.withdrawAmount,
    onValueChange = { onIntent(SettingsIntent.ChangeWithdrawAmount(it)) },
    label = "Amount",
    unit = "USDC",
    availableText = available?.let { "Available ${formatTokenBalance(it)} USDC" },
    onMaxClick =
      available
        ?.takeIf { it > 0.0 }
        ?.let { max ->
          { onIntent(SettingsIntent.ChangeWithdrawAmount(maxAmountInput(max), immediate = true)) }
        },
    isError = exceeds || !coversFee,
    supportingText =
      when {
        exceeds && available != null ->
          "You can withdraw up to ${formatTokenBalance(available)} USDC."
        fee != null -> "${formatQuantity(fee, 6)} USDC of it pays the withdrawal fee."
        else -> null
      },
    modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
  )
  state.withdrawError?.let {
    ActionNotice(
      actionFailure(it, WITHDRAWAL_FAILED),
      Modifier.padding(top = 12.dp),
      NoticeTone.ALERT,
    )
  }
  CalovanButton(
    "Review withdrawal",
    onReview,
    Modifier.fillMaxWidth().padding(top = 24.dp),
    enabled = canReview,
  )
}

@Composable
private fun WithdrawReview(
  state: SettingsUiState,
  onIntent: (SettingsIntent) -> Unit,
  resuming: Boolean,
  onEdit: () -> Unit,
) {
  val pending = state.pendingWithdrawal?.takeIf { resuming || !state.withdrawing }
  val addresses = LocalCredentialParser.current
  val sendsOn =
    state.profile.ownerAddress?.let { owner ->
      !addresses.sameAddress(state.withdrawDestination.trim(), owner)
    } ?: true
  pending?.let {
    ActionNotice(
      if (it.withdrawalCommitted)
        "Your USDC reached your wallet but wasn’t sent on yet. Confirm to finish sending it."
      else "Your last withdrawal didn’t finish. Confirm to pick it up where it stopped.",
      Modifier.padding(bottom = 20.dp),
    )
  }
  Text("${withdrawAmountText(state)} USDC", style = MaterialTheme.typography.displaySmall)
  Text(
    "From your trading account",
    Modifier.padding(top = 4.dp),
    color = CalovanColors.TextSecondary,
    style = MaterialTheme.typography.bodyMedium,
  )
  Text(
    "To",
    Modifier.padding(top = 24.dp),
    color = CalovanColors.TextSecondary,
    style = MaterialTheme.typography.labelMedium,
  )
  Text(
    emphasizedAddress(state.withdrawDestination.trim()),
    Modifier.padding(top = 6.dp),
    style = MaterialTheme.typography.bodyLarge,
  )
  HorizontalDivider(Modifier.padding(top = 16.dp), color = CalovanColors.BorderSubtle)
  val venue = LocalVenue.current
  val chain = venue.chain
  DetailRow(
    "Network",
    if (state.withdrawOnVenue) chain.name else venue.withdrawal?.network ?: chain.name,
  )
  withdrawalFee(state)?.let { fee ->
    DetailRow("Withdrawal fee", "${formatQuantity(fee, 6)} USDC")
    state.withdrawAmount.toDoubleOrNull()?.let {
      DetailRow("Recipient gets", "${formatQuantity((it - fee).coerceAtLeast(0.0), 6)} USDC")
    }
  }
  if (state.showsNetworkFees)
    DetailRow(
      "Fees",
      state.withdrawNetworkFee?.let { fee ->
        if (fee.covered) "Covered by Calovan" else "≈ ${chain.feeAmount(fee.estimate)}"
      } ?: "—",
    )
  if (state.withdrawOnVenue)
    Text(
      "${chain.name} may charge a one-time fee to activate an address that has never used it.",
      Modifier.padding(top = 12.dp),
      color = CalovanColors.TextSecondary,
      style = MaterialTheme.typography.bodySmall,
    )
  Text(
    "Withdrawals can’t be reversed. Check the address before you confirm.",
    Modifier.padding(top = 12.dp),
    color = CalovanColors.TextSecondary,
    style = MaterialTheme.typography.bodySmall,
  )
  (state.withdrawError ?: state.withdrawFeeError)
    ?.takeIf { state.withdrawTransaction == null }
    ?.let {
      ActionNotice(
        actionFailure(it, WITHDRAWAL_FAILED),
        Modifier.padding(top = 16.dp),
        NoticeTone.ALERT,
      )
    }
  CalovanButton(
    when {
      state.withdrawing && sendsOn && state.pendingWithdrawal?.withdrawalCommitted == true ->
        "Sending to recipient…"
      state.withdrawing -> "Withdrawing…"
      pending != null -> "Finish withdrawal"
      else -> "Confirm withdrawal"
    },
    { onIntent(SettingsIntent.SubmitWithdraw) },
    Modifier.fillMaxWidth().padding(top = 24.dp),
    working = state.withdrawing,
  )
  if (pending == null) QuietAction("Edit", onEdit, enabled = !state.withdrawing)
}

@Composable
private fun WithdrawSent(state: SettingsUiState, hash: String, onDone: () -> Unit) {
  val explorer = LocalTransactionExplorer.current
  val browser = LocalUriHandler.current
  val revealed = rememberOutcomeReveal()
  val amount = withdrawAmountText(state)
  val recipient = shortAddress(state.withdrawDestination.trim())
  OutcomeIcon(Outcome.SUCCESS)
  Column(revealed) {
    Text(
      "Withdrawal complete",
      Modifier.padding(top = 16.dp),
      style = MaterialTheme.typography.headlineSmall,
    )
    Text(
      "$amount USDC was sent to $recipient.",
      Modifier.padding(top = 6.dp),
      color = CalovanColors.TextSecondary,
      style = MaterialTheme.typography.bodyMedium,
    )
  }
  Column(Modifier.padding(top = 16.dp).then(revealed)) {
    DetailRow("Amount", "$amount USDC")
    DetailRow("To", recipient)
    explorer.url(hash)?.let { url ->
      ActionRow(
        explorer.label,
        icon = CalovanIcons.External,
        onClick = { runCatching { browser.openUri(url) } },
      )
    }
  }
  CalovanButton("Done", onDone, Modifier.fillMaxWidth().padding(top = 24.dp))
}

@Composable
private fun WithdrawFailed(
  state: SettingsUiState,
  onIntent: (SettingsIntent) -> Unit,
  onEdit: () -> Unit,
) {
  val pending = state.pendingWithdrawal
  val revealed = rememberOutcomeReveal()
  val raw = state.withdrawError ?: (state.withdrawTransaction as? ActionState.Failed)?.message
  val cause =
    actionFailure(raw, "")
      .trim()
      .takeIf { it.isNotEmpty() }
      ?.let { if (it.endsWith('.')) it else "$it." }
  val funds =
    when {
      pending?.withdrawalCommitted == true ->
        "Your USDC is in your wallet and wasn’t sent on. Try again to finish."
      pending?.withdrawalReference != null ->
        "It isn’t clear yet whether it went through. Trying again checks first, so nothing is sent twice."
      else -> "Your USDC is still in your trading account."
    }
  OutcomeIcon(Outcome.FAILURE)
  Column(revealed) {
    Text(
      "Withdrawal didn’t go through",
      Modifier.padding(top = 16.dp),
      style = MaterialTheme.typography.headlineSmall,
    )
    Text(
      listOfNotNull(cause, funds).joinToString(" "),
      Modifier.padding(top = 6.dp),
      color = CalovanColors.TextSecondary,
      style = MaterialTheme.typography.bodyMedium,
    )
  }
  Column(Modifier.padding(top = 16.dp).then(revealed)) {
    DetailRow("Amount", "${withdrawAmountText(state)} USDC")
    DetailRow("To", shortAddress(state.withdrawDestination.trim()))
  }
  CalovanButton(
    "Try again",
    { onIntent(SettingsIntent.SubmitWithdraw) },
    Modifier.fillMaxWidth().padding(top = 24.dp),
    working = state.withdrawing,
  )
  if (pending == null) QuietAction("Edit withdrawal", onEdit, enabled = !state.withdrawing)
}

@Composable
private fun QuietAction(label: String, onClick: () -> Unit, enabled: Boolean = true) {
  CalovanTextButton(
    label,
    onClick,
    Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(top = 4.dp),
    enabled = enabled,
    tone = CalovanTextButtonTone.QUIET,
  )
}

@Composable
private fun withdrawalFee(state: SettingsUiState): Double? =
  LocalVenue.current.withdrawal?.feeUsdc?.toDoubleOrNull()?.takeIf {
    !state.withdrawOnVenue && it > 0.0
  }

private fun withdrawAmountText(state: SettingsUiState): String =
  state.withdrawAmount.toDoubleOrNull()?.let { formatQuantity(it, 6) } ?: state.withdrawAmount

private fun maxAmountInput(balance: Double): String {
  val micros = floor(balance * 1_000_000).toLong().coerceAtLeast(0)
  val fraction = (micros % 1_000_000).toString().padStart(6, '0').trimEnd('0')
  return (micros / 1_000_000).toString() + if (fraction.isEmpty()) "" else ".$fraction"
}

private const val WITHDRAWAL_FAILED = "Your withdrawal didn’t go through."
private const val BALANCE_EPSILON = 1e-9
