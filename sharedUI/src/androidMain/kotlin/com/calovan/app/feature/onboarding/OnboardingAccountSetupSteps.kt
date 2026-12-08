package com.calovan.app.feature.onboarding

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.calovan.app.design.CalovanAddressField
import com.calovan.app.design.CalovanButton
import com.calovan.app.design.CalovanButtonStyle
import com.calovan.app.design.CalovanColors
import com.calovan.app.design.CalovanIcons
import com.calovan.app.design.CalovanSkeletonBox
import com.calovan.app.design.LocalVenue
import com.calovan.app.design.SwitchRow
import com.calovan.app.design.rememberCalovanShimmer
import com.calovan.app.design.shortAddress
import com.calovan.app.feature.referrals.ReferralCodeField
import com.calovan.app.feature.referrals.ReferralEligibility
import com.calovan.app.venue.model.TradingAccount
import com.valentinilk.shimmer.shimmer

@Composable
internal fun SubaccountStep(state: OnboardingUiState, onIntent: (OnboardingIntent) -> Unit) {
  val ownerMode = state.profile.ownerAddress != null
  when {
    !ownerMode ->
      StepLayout(
        title = "Your trading account",
        subtitle = "Enter the trading account this key can trade for.",
        actions = {
          SetupActions(state, onIntent) {
            CalovanButton(
              "Continue",
              { onIntent(OnboardingIntent.ContinueSubaccount) },
              Modifier.fillMaxWidth(),
              enabled = state.input.isNotBlank(),
              working = state.busy,
            )
          }
        },
      ) {
        CalovanAddressField(
          state.input,
          { onIntent(OnboardingIntent.ChangeInput(it)) },
          Modifier.fillMaxWidth(),
          label = "Trading account",
          enabled = !state.busy,
        )
      }
    state.subaccounts.isNotEmpty() ->
      StepLayout(
        title = "Choose an account",
        subtitle = "Pick the trading account to use on this phone.",
        actions = {
          SetupActions(state, onIntent) {
            CalovanButton(
              "Continue",
              { onIntent(OnboardingIntent.ContinueSubaccount) },
              Modifier.fillMaxWidth(),
              enabled = state.selectedSubaccount != null,
              working = state.busy,
            )
          }
        },
      ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
          state.subaccounts.forEachIndexed { position, subaccount ->
            AccountOption(
              subaccount,
              position,
              selected = subaccount.address == state.selectedSubaccount,
              enabled = !state.busy,
            ) {
              onIntent(OnboardingIntent.SelectSubaccount(subaccount.address))
            }
          }
        }
      }
    state.subaccountsLoaded -> {
      val referralActive =
        (state.referral.enabled || state.referral.pending) &&
          state.referral.eligibility != ReferralEligibility.INELIGIBLE
      StepLayout(
        title = "Create your trading account",
        subtitle =
          "This wallet doesn’t have a ${LocalVenue.current.displayName} trading account yet. " +
            "Calovan will open one and enable trading on this phone. You’ll confirm twice.",
        actions = {
          SetupActions(state, onIntent) {
            CalovanButton(
              when {
                state.referral.pending ->
                  if (state.referral.tradingAccount == null) "Retry referral" else "Continue"
                state.error != null -> "Try again"
                else -> "Create account"
              },
              { onIntent(OnboardingIntent.CreateSubaccount) },
              Modifier.fillMaxWidth(),
              working = state.busy,
              enabled = !referralActive || state.referral.canContinue,
            )
            CalovanButton(
              "Check again",
              { onIntent(OnboardingIntent.DiscoverSubaccounts) },
              Modifier.fillMaxWidth(),
              enabled = !state.busy,
              style = CalovanButtonStyle.OUTLINE,
            )
          }
        },
      ) {
        if (referralActive) {
          ReferralCodeField(
            state.referral.copy(applying = state.busy || state.referral.applying),
            { onIntent(OnboardingIntent.ChangeReferralCode(it)) },
            optional = true,
          )
        }
        NetworkFeeLine(
          "Network fees",
          covered = state.setupFee == null,
          modifier = Modifier.padding(top = if (referralActive) 24.dp else 0.dp),
        )
      }
    }
    state.busy || state.accountLookupError == null ->
      StepLayout(
        title = "Find your account",
        subtitle = null,
        actions = {},
      ) {
        val shimmer = rememberCalovanShimmer()
        Column(Modifier.shimmer(shimmer), verticalArrangement = Arrangement.spacedBy(10.dp)) {
          repeat(2) {
            CalovanSkeletonBox(
              Modifier.fillMaxWidth().height(72.dp),
              RoundedCornerShape(16.dp),
              CalovanColors.Surface,
            )
          }
        }
      }
    else ->
      StepLayout(
        title = "Find your account",
        subtitle = state.accountLookupError,
        actions = { SetupActions(state, onIntent) {} },
      )
  }
}

@Composable
private fun AccountOption(
  subaccount: TradingAccount,
  position: Int,
  selected: Boolean,
  enabled: Boolean,
  onSelect: () -> Unit,
) {
  val shape = RoundedCornerShape(16.dp)
  val border by
    animateColorAsState(
      if (selected) CalovanColors.Positive else CalovanColors.BorderSubtle,
      label = "Account border",
    )
  Row(
    Modifier.fillMaxWidth()
      .clip(shape)
      .background(CalovanColors.Surface)
      .border(1.dp, border, shape)
      .selectable(selected, enabled = enabled, role = Role.RadioButton, onClick = onSelect)
      .padding(16.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Column(Modifier.weight(1f)) {
      Text(
        subaccount.label.orEmpty().ifBlank {
          if (subaccount.primary) "Primary account" else "Account ${position + 1}"
        },
        style = MaterialTheme.typography.titleMedium,
      )
      Text(
        shortAddress(subaccount.address),
        Modifier.padding(top = 2.dp),
        style = MaterialTheme.typography.bodySmall,
        color = CalovanColors.TextSecondary,
      )
    }
    val ring by
      animateColorAsState(
        if (selected) CalovanColors.Positive else CalovanColors.BorderStrong,
        label = "Account ring",
      )
    Box(Modifier.size(22.dp).border(2.dp, ring, CircleShape), contentAlignment = Alignment.Center) {
      if (selected) Box(Modifier.size(10.dp).background(CalovanColors.Positive, CircleShape))
    }
  }
}

/**
 * A new wallet's last step: Flare opens its trading account and enables trading, all sponsored.
 * What has gone through stays checked off, so a retry after a failure or an interruption only does
 * what's left.
 */
@Composable
internal fun OpenAccountStep(state: OnboardingUiState, onIntent: (OnboardingIntent) -> Unit) {
  val stalled = !state.busy && (state.error != null || state.setupFee != null)
  val referralActive =
    !state.accountOpened &&
      (state.referral.enabled || state.referral.pending) &&
      state.referral.eligibility != ReferralEligibility.INELIGIBLE
  val venueName = LocalVenue.current.displayName
  StepLayout(
    title = "Open your trading account",
    subtitle =
      "Calovan opens a $venueName trading account for your new wallet and adds a trading key to this " +
        "phone, so your orders sign instantly. The key can trade, but it can’t move funds out.",
    actions = {
      SetupActions(state, onIntent) {
        CalovanButton(
          when {
            state.referral.pending && !state.accountOpened ->
              if (state.referral.tradingAccount == null) "Retry referral" else "Continue"
            stalled -> "Try again"
            state.accountOpened -> "Enable trading"
            else -> "Open account"
          },
          { onIntent(OnboardingIntent.OpenAccount) },
          Modifier.fillMaxWidth(),
          working = state.busy,
          enabled = !referralActive || state.referral.canContinue,
        )
      }
    },
  ) {
    Column(
      Modifier.fillMaxWidth()
        .clip(RoundedCornerShape(18.dp))
        .background(CalovanColors.Surface)
        .padding(horizontal = 16.dp),
    ) {
      SetupTask(
        "Trading account",
        when {
          state.accountOpened -> TaskStatus.DONE
          state.busy -> TaskStatus.WORKING
          stalled -> TaskStatus.STALLED
          else -> TaskStatus.WAITING
        },
        waiting = "A $venueName account for your new wallet",
        working = "Opening…",
        done = "Open",
        stalled = "Not opened yet",
      )
      HorizontalDivider(color = CalovanColors.BorderSubtle)
      SetupTask(
        "Trading on this phone",
        when {
          !state.accountOpened -> TaskStatus.WAITING
          state.busy -> TaskStatus.WORKING
          stalled -> TaskStatus.STALLED
          else -> TaskStatus.WAITING
        },
        waiting = if (state.accountOpened) "Ready to enable" else "Once the account is open",
        working = "Enabling…",
        done = "Enabled",
        stalled = "Not enabled yet",
      )
    }
    Box(
      Modifier.fillMaxWidth()
        .padding(top = 12.dp)
        .clip(RoundedCornerShape(18.dp))
        .background(CalovanColors.Surface)
        .padding(horizontal = 16.dp),
    ) {
      SwitchRow(
        "Support Calovan",
        "Adds 0.05% to your trades to fund Calovan’s development. Change it anytime in Settings.",
        state.builderOptIn,
        { if (!state.busy) onIntent(OnboardingIntent.SetBuilderOptIn(it)) },
      )
    }
    if (referralActive) {
      ReferralCodeField(
        state.referral.copy(applying = state.busy || state.referral.applying),
        { onIntent(OnboardingIntent.ChangeReferralCode(it)) },
        optional = true,
        modifier = Modifier.padding(top = 24.dp),
      )
    }
    NetworkFeeLine(
      "Network fees",
      covered = state.setupFee == null,
      modifier = Modifier.padding(top = if (referralActive) 24.dp else 16.dp),
    )
  }
}

private enum class TaskStatus {
  WAITING,
  WORKING,
  DONE,
  STALLED,
}

@Composable
private fun SetupTask(
  title: String,
  status: TaskStatus,
  waiting: String,
  working: String,
  done: String,
  stalled: String,
) {
  Row(
    Modifier.fillMaxWidth().padding(vertical = 14.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Box(Modifier.size(22.dp), contentAlignment = Alignment.Center) {
      when (status) {
        TaskStatus.WAITING ->
          Box(Modifier.size(18.dp).border(1.5.dp, CalovanColors.BorderStrong, CircleShape))
        TaskStatus.WORKING ->
          CircularProgressIndicator(
            Modifier.size(18.dp),
            color = CalovanColors.Positive,
            strokeWidth = 2.dp,
          )
        TaskStatus.DONE ->
          Icon(
            CalovanIcons.CheckCircle,
            contentDescription = null,
            Modifier.size(22.dp),
            tint = CalovanColors.Positive,
          )
        TaskStatus.STALLED ->
          Box(Modifier.size(18.dp).border(1.5.dp, CalovanColors.Warning, CircleShape))
      }
    }
    Column(Modifier.weight(1f).padding(start = 14.dp)) {
      Text(title, style = MaterialTheme.typography.bodyLarge)
      Text(
        when (status) {
          TaskStatus.WAITING -> waiting
          TaskStatus.WORKING -> working
          TaskStatus.DONE -> done
          TaskStatus.STALLED -> stalled
        },
        Modifier.padding(top = 2.dp),
        style = MaterialTheme.typography.bodySmall,
        color =
          when (status) {
            TaskStatus.DONE -> CalovanColors.Positive
            TaskStatus.STALLED -> CalovanColors.Warning
            else -> CalovanColors.TextSecondary
          },
      )
    }
  }
}

@Composable
internal fun EnableTradingStep(state: OnboardingUiState, onIntent: (OnboardingIntent) -> Unit) {
  val account = state.selectedSubaccount?.let(::shortAddress)
  StepLayout(
    title = "Enable trading",
    subtitle =
      "Calovan adds a trading key to this phone so your orders sign instantly. It can trade" +
        (account?.let { " for $it" } ?: "") +
        ", but it can’t move funds out.",
    actions = {
      SetupActions(state, onIntent) {
        CalovanButton(
          if (state.error != null) "Try again" else "Enable trading",
          { onIntent(OnboardingIntent.EnableTrading) },
          Modifier.fillMaxWidth(),
          working = state.busy,
        )
      }
    },
  ) {
    val venue = LocalVenue.current
    val builderFee = venue.builderFee
    if (builderFee != null && builderFee.offeredInSetup) {
      Box(
        Modifier.fillMaxWidth()
          .clip(RoundedCornerShape(18.dp))
          .background(CalovanColors.Surface)
          .padding(horizontal = 16.dp),
      ) {
        // Held as chosen while trading is being enabled, rather than greyed out to look switched
        // off.
        SwitchRow(
          "Support Calovan",
          "Adds ${percentOfBps(builderFee.defaultBps)} to your trades to fund Calovan’s development. " +
            "Change it anytime in Settings.",
          state.builderOptIn,
          { if (!state.busy) onIntent(OnboardingIntent.SetBuilderOptIn(it)) },
        )
      }
    }
    if (venue.feePolicy.showsNetworkFees) {
      NetworkFeeLine("Network fee", covered = state.setupFee == null, Modifier.padding(top = 16.dp))
    }
  }
}

/**
 * Says up front who pays for an on-chain step, before the person is asked to approve anything, and
 * stops claiming Flare covers it once Flare couldn't.
 */
@Composable
private fun NetworkFeeLine(label: String, covered: Boolean, modifier: Modifier = Modifier) {
  Row(
    modifier.fillMaxWidth().padding(horizontal = 4.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Text(
      label,
      Modifier.weight(1f),
      style = MaterialTheme.typography.bodyMedium,
      color = CalovanColors.TextSecondary,
    )
    if (covered) {
      Icon(
        CalovanIcons.CheckCircle,
        contentDescription = null,
        Modifier.size(16.dp),
        tint = CalovanColors.Positive,
      )
      Text(
        "Covered by Calovan",
        Modifier.padding(start = 6.dp),
        style = MaterialTheme.typography.bodyMedium,
      )
    } else {
      Text(
        "Not covered right now",
        style = MaterialTheme.typography.bodyMedium,
        color = CalovanColors.Warning,
      )
    }
  }
}

/** Basis points as a percentage with two decimals, as in 0.05%. */
private fun percentOfBps(bps: Int): String =
  "${bps / 100}.${(bps % 100).toString().padStart(2, '0')}%"
