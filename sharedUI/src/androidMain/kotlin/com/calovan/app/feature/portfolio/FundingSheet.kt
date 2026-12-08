package com.calovan.app.feature.portfolio

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.calovan.app.core.decimalUnits
import com.calovan.app.core.toDecimalString
import com.calovan.app.data.formatQuantity
import com.calovan.app.data.formatTokenBalance
import com.calovan.app.design.ActionNotice
import com.calovan.app.design.CalovanAmountField
import com.calovan.app.design.CalovanButton
import com.calovan.app.design.CalovanColors
import com.calovan.app.design.CalovanIcons
import com.calovan.app.design.CalovanRadius
import com.calovan.app.design.CalovanSegmentedControl
import com.calovan.app.design.CalovanSheet
import com.calovan.app.design.DetailRow
import com.calovan.app.design.LocalVenue
import com.calovan.app.design.NoticeTone
import com.calovan.app.design.TransactionReceipt
import com.calovan.app.design.shortAddress
import com.calovan.app.venue.model.ActionState

@Composable
fun FundingSheet(state: PortfolioUiState, onIntent: (PortfolioIntent) -> Unit) {
  val mode = state.fundingMode ?: return
  val committed = state.fundingTransaction as? ActionState.Committed
  val withdrawal = LocalVenue.current.withdrawal
  val swap = state.fundingSwap
  CalovanSheet(
    title =
      when {
        swap.step != null -> null
        committed != null -> "Transfer complete"
        else -> "Transfer"
      },
    onDismiss = { if (!state.busy) onIntent(PortfolioIntent.CloseFunding) },
    dismissible = !state.busy,
  ) {
    if (swap.step != null) {
      FundingSwapContent(swap, onIntent)
      return@CalovanSheet
    }
    if (committed != null) {
      state.fundingNetworkFee?.let { fee ->
        DetailRow(
          "Fees",
          if (fee.covered) "Covered by Calovan"
          else "≈ ${LocalVenue.current.chain.feeAmount(fee.estimate)}",
        )
      }
      TransactionReceipt(
        when (mode) {
          FundingMode.DEPOSIT -> "Your USDC is now in your trading account."
          FundingMode.TO_SPOT -> "Your USDC is now in spot."
          FundingMode.TO_PERPS -> "Your USDC is now in perps."
          FundingMode.WITHDRAW ->
            withdrawal?.let { "Your USDC is on its way to your wallet on ${it.network}." }
              ?: "Your USDC is now in your wallet."
        },
        committed.reference,
        { onIntent(PortfolioIntent.CloseFunding) },
        enabled = !state.busy,
      )
      return@CalovanSheet
    }

    val isDeposit = mode == FundingMode.DEPOSIT
    val account = state.account.account.orEmpty()
    val owner = state.profile.ownerAddress.orEmpty()
    val walletLabel = withdrawal?.let { "Wallet on ${it.network}" } ?: "Wallet"
    val (fromLabel, fromAddress) =
      when (mode) {
        FundingMode.DEPOSIT -> "Wallet" to owner
        FundingMode.WITHDRAW -> "Trading account" to account
        FundingMode.TO_SPOT -> "Perps" to account
        FundingMode.TO_PERPS -> "Spot" to account
      }
    val (toLabel, toAddress) =
      when (mode) {
        FundingMode.DEPOSIT -> "Trading account" to account
        FundingMode.WITHDRAW -> walletLabel to owner
        FundingMode.TO_SPOT -> "Spot" to account
        FundingMode.TO_PERPS -> "Perps" to account
      }
    val availableUsdc = state.fundingAvailable(mode)
    val walletKnown =
      !isDeposit ||
        !swap.supported ||
        swap.balanceCurrent && swap.capacity != null && swap.balanceError == null
    val venue = LocalVenue.current
    val capacity = swap.capacity
    val inputSymbol = capacity?.inputSymbol ?: venue.chain.feeToken
    val outputSymbol = capacity?.outputSymbol ?: "USDC"
    val outputDecimals = capacity?.output?.decimals ?: 6
    val availableText =
      when {
        !walletKnown -> "Available: —"
        isDeposit && capacity != null ->
          "Available: ${formatTokenBalance(capacity.outputBalance.toDecimalString(outputDecimals))} $outputSymbol"
        else -> "Available: ${formatTokenBalance(availableUsdc)} $outputSymbol"
      }
    val amount = state.fundingAmount.toDoubleOrNull()
    val fee =
      withdrawal?.feeUsdc?.toDoubleOrNull()?.takeIf { mode == FundingMode.WITHDRAW && it > 0.0 }
    // Guard at the field: an amount above the balance is flagged before anything is signed.
    val units =
      decimalUnits(state.fundingAmount, "$outputSymbol amount", outputDecimals).getOrNull()
    val exceedsAvailable =
      if (isDeposit && capacity != null) units != null && units > capacity.outputBalance
      else amount != null && amount > availableUsdc + FUNDING_EPSILON
    val belowFee = fee != null && amount != null && amount > 0.0 && amount <= fee
    val transferPending =
      state.fundingTransaction is ActionState.Pending ||
        (state.fundingTransaction as? ActionState.Failed)?.let {
          it.reference != null && !it.committed && !it.definitelyNotSubmitted
        } == true
    val canTransfer =
      units != null &&
        units > 0uL &&
        walletKnown &&
        !exceedsAvailable &&
        !belowFee &&
        !transferPending &&
        (!state.showsNetworkFees || state.fundingNetworkFee != null)
    val needsUsdc =
      isDeposit &&
        (capacity?.outputBalance == 0uL || (swap.shortfall(state.fundingAmount) ?: 0uL) > 0uL)
    val offerSwap = needsUsdc && walletKnown && swap.canSwap && !transferPending
    val maxClick: (() -> Unit)? =
      if (availableUsdc > 0.0 && walletKnown) {
        {
          val maxStr =
            if (isDeposit && capacity != null)
              capacity.outputBalance.toDecimalString(outputDecimals)
            else if (availableUsdc % 1.0 == 0.0) availableUsdc.toLong().toString()
            else formatQuantity(availableUsdc, outputDecimals)
          onIntent(PortfolioIntent.ChangeFundingAmount(maxStr, immediate = true))
        }
      } else null

    Column(Modifier.heightIn(max = 540.dp).verticalScroll(rememberScrollState())) {
      if (state.canMovePerpSpot && !isDeposit) {
        CalovanSegmentedControl(
          listOf(FundingMode.WITHDRAW, FundingMode.TO_SPOT, FundingMode.TO_PERPS),
          mode,
          { onIntent(PortfolioIntent.SelectFundingMode(it)) },
          {
            when (it) {
              FundingMode.TO_SPOT -> "To spot"
              FundingMode.TO_PERPS -> "To perps"
              else -> "Withdraw"
            }
          },
          Modifier.fillMaxWidth().padding(bottom = 16.dp),
          enabled = !state.busy,
        )
      }
      // Intuitive From -> To direction card with switcher button
      Column(
        modifier =
          Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(CalovanRadius.Md))
            .background(CalovanColors.Elevated)
            .padding(horizontal = 16.dp, vertical = 14.dp),
      ) {
        // From section
        Column(modifier = Modifier.fillMaxWidth()) {
          Text(
            text = "From",
            style = MaterialTheme.typography.labelSmall,
            color = CalovanColors.TextSecondary,
          )
          Spacer(Modifier.height(4.dp))
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Text(
              text = fromLabel,
              style = MaterialTheme.typography.titleMedium,
              color = CalovanColors.TextPrimary,
            )
            Text(
              text = shortAddress(fromAddress),
              style = MaterialTheme.typography.bodySmall,
              color = CalovanColors.TextTertiary,
            )
          }
        }

        // Switcher button centered on divider
        Box(
          modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp),
          contentAlignment = Alignment.Center,
        ) {
          HorizontalDivider(color = CalovanColors.BorderSubtle)
          // Without in-app deposits there is only one direction to go.
          if (state.capabilities.inAppDeposit)
            Box(
              modifier =
                Modifier.size(40.dp)
                  .clip(CircleShape)
                  .background(CalovanColors.Surface)
                  .border(1.dp, CalovanColors.BorderDefault, CircleShape)
                  .clickable(
                    enabled = !state.busy,
                    role = Role.Button,
                    onClick = {
                      val next = if (isDeposit) FundingMode.WITHDRAW else FundingMode.DEPOSIT
                      onIntent(PortfolioIntent.OpenFunding(next))
                    },
                  ),
              contentAlignment = Alignment.Center,
            ) {
              Icon(
                imageVector = CalovanIcons.Swap,
                contentDescription = "Switch transfer direction",
                tint = CalovanColors.Positive,
                modifier = Modifier.size(22.dp),
              )
            }
        }

        // To section
        Column(modifier = Modifier.fillMaxWidth()) {
          Text(
            text = "To",
            style = MaterialTheme.typography.labelSmall,
            color = CalovanColors.TextSecondary,
          )
          Spacer(Modifier.height(4.dp))
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Text(
              text = toLabel,
              style = MaterialTheme.typography.titleMedium,
              color = CalovanColors.TextPrimary,
            )
            Text(
              text = shortAddress(toAddress),
              style = MaterialTheme.typography.bodySmall,
              color = CalovanColors.TextTertiary,
            )
          }
        }
      }

      CalovanAmountField(
        value = state.fundingAmount,
        onValueChange = { onIntent(PortfolioIntent.ChangeFundingAmount(it)) },
        label = "Amount",
        unit = outputSymbol,
        availableText = availableText,
        onMaxClick = maxClick,
        placeholder = "0.00",
        enabled = !state.busy && state.pendingWithdrawal == null && !transferPending,
        isError = walletKnown && exceedsAvailable && !offerSwap || belowFee,
        supportingText =
          when {
            walletKnown && exceedsAvailable && !offerSwap ->
              "Available: ${if (isDeposit && capacity != null) formatTokenBalance(capacity.outputBalance.toDecimalString(outputDecimals)) else formatTokenBalance(availableUsdc)} $outputSymbol."
            fee != null ->
              "${formatQuantity(fee, outputDecimals)} $outputSymbol of it pays the withdrawal fee."
            else -> null
          },
        modifier = Modifier.fillMaxWidth().padding(top = 16.dp),
      )
      if (offerSwap) {
        val shortfall = swap.shortfall(state.fundingAmount)?.takeIf { it > 0uL }
        Text(
          if (shortfall != null) "${shortfall.toDecimalString(outputDecimals)} $outputSymbol needed"
          else
            "${formatTokenBalance(capacity!!.maximumInput.toDecimalString(capacity.input.decimals))} $inputSymbol available to swap",
          Modifier.padding(top = 12.dp),
          style = MaterialTheme.typography.bodySmall,
          color = CalovanColors.TextSecondary,
        )
      } else if (needsUsdc && walletKnown && capacity != null && !swap.canSwap) {
        ActionNotice(
          "Available to swap: ${formatTokenBalance(capacity.maximumInput.toDecimalString(capacity.input.decimals))} $inputSymbol after fees.",
          Modifier.padding(top = 12.dp),
        )
      } else if (isDeposit && walletKnown && swap.canSwap && !transferPending) {
        Text(
          "Swap $inputSymbol for $outputSymbol",
          Modifier.clickable(enabled = !state.busy, role = Role.Button) {
              onIntent(PortfolioIntent.BeginFundingSwap)
            }
            .padding(vertical = 16.dp),
          style = MaterialTheme.typography.bodySmall,
          color = CalovanColors.Positive,
        )
      }
      if (transferPending) ActionNotice("Transfer pending", Modifier.padding(top = 12.dp))
      swap.balanceError?.let {
        ActionNotice(it, Modifier.padding(top = 12.dp), NoticeTone.ALERT)
      }
      swap.error?.let { ActionNotice(it, Modifier.padding(top = 12.dp), NoticeTone.ALERT) }
      (state.actionError ?: state.fundingFeeError)?.let { error ->
        ActionNotice(error, Modifier.padding(top = 12.dp), NoticeTone.ALERT)
      }
      if (state.showsNetworkFees && !offerSwap && units != null && units > 0uL) {
        DetailRow(
          "Fees",
          state.fundingNetworkFee?.let { fee ->
            if (fee.covered) "Covered by Calovan"
            else "≈ ${LocalVenue.current.chain.feeAmount(fee.estimate)}"
          } ?: "—",
        )
      }
      CalovanButton(
        text =
          when {
            state.busy -> "Transferring…"
            offerSwap -> "Swap $inputSymbol for $outputSymbol"
            transferPending -> "Transfer pending"
            mode == FundingMode.DEPOSIT -> "Transfer to trading account"
            mode == FundingMode.TO_SPOT -> "Move to spot"
            mode == FundingMode.TO_PERPS -> "Move to perps"
            else -> "Transfer to wallet"
          },
        onClick = {
          onIntent(
            if (offerSwap) PortfolioIntent.BeginFundingSwap else PortfolioIntent.SubmitFunding,
          )
        },
        modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
        enabled = (canTransfer || offerSwap) && !state.busy,
        working = state.busy,
      )
    }
  }
}

/** Tolerance for comparing a typed amount with a balance read as a double. */
private const val FUNDING_EPSILON = 1e-9
