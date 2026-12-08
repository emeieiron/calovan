package com.calovan.app.feature.referrals

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.calovan.app.design.CalovanColors
import com.calovan.app.design.CalovanIcons
import com.calovan.app.design.CalovanSkeletonBox
import com.calovan.app.design.CalovanTextField
import com.calovan.app.design.rememberCalovanShimmer
import com.valentinilk.shimmer.shimmer

@Composable
fun ReferralCodeField(
  state: ReferralUiState,
  onCodeChange: (String) -> Unit,
  modifier: Modifier = Modifier,
  optional: Boolean = false,
  explainIneligible: Boolean = false,
) {
  val readOnlyCode =
    when {
      state.pending -> state.appliedCode ?: state.input
      state.eligibility == ReferralEligibility.BOUND -> state.appliedCode.orEmpty()
      else -> null
    }
  Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
    if (optional) {
      Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
          "Referral code",
          style = MaterialTheme.typography.labelMedium,
          color = CalovanColors.TextSecondary,
        )
        Text(
          "Optional",
          Modifier.padding(start = 8.dp),
          style = MaterialTheme.typography.labelSmall,
          color = CalovanColors.TextTertiary,
        )
      }
    }
    if (explainIneligible && state.eligibility == ReferralEligibility.INELIGIBLE) {
      Text(
        "No referral code",
        style = MaterialTheme.typography.bodyMedium,
        color = CalovanColors.TextSecondary,
      )
      Text(
        "Codes can only be applied before your first deposit or trade.",
        style = MaterialTheme.typography.bodySmall,
        color = CalovanColors.TextTertiary,
      )
    } else if (readOnlyCode != null) {
      CalovanTextField(
        readOnlyCode,
        {},
        Modifier.fillMaxWidth(),
        label = if (optional) null else "Referral code",
        readOnly = true,
      )
      if (state.pending) {
        Text(
          "Referral confirmation pending. Retry to submit the same code again.",
          style = MaterialTheme.typography.bodySmall,
          color = CalovanColors.TextSecondary,
        )
      }
    } else {
      CalovanTextField(
        value = state.input,
        onValueChange = onCodeChange,
        modifier = Modifier.fillMaxWidth(),
        label = if (optional) null else "Referral code",
        placeholder = "Enter a code",
        enabled = state.editable,
        trailingIcon =
          if (state.input.isNotEmpty() && state.editable) {
            {
              Box(
                Modifier.size(48.dp)
                  .clickable(role = Role.Button, onClickLabel = "Clear referral code") {
                    onCodeChange("")
                  }
                  .semantics { contentDescription = "Clear referral code" },
                contentAlignment = Alignment.Center,
              ) {
                Icon(
                  CalovanIcons.Close,
                  contentDescription = null,
                  modifier = Modifier.size(20.dp),
                  tint = CalovanColors.TextTertiary,
                )
              }
            }
          } else null,
      )
      if (state.validating) {
        val shimmer = rememberCalovanShimmer()
        CalovanSkeletonBox(
          Modifier.fillMaxWidth(0.42f).padding(top = 2.dp).shimmer(shimmer).semantics {
            contentDescription = "Checking referral code"
          },
        )
      }
    }
    if (state.input.isNotBlank() || readOnlyCode?.isNotBlank() == true) {
      Text(
        if ((readOnlyCode ?: state.input).trim() == state.suggestedCode)
          "Calovan may earn referral rewards."
        else "Your referrer may earn rewards.",
        style = MaterialTheme.typography.bodySmall,
        color = CalovanColors.TextTertiary,
      )
    }
    state.error
      ?.takeUnless { state.pending && it == "Referral confirmation pending" }
      ?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = CalovanColors.Negative) }
  }
}
