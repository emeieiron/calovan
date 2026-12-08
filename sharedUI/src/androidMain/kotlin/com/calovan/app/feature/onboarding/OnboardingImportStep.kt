package com.calovan.app.feature.onboarding

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.calovan.app.data.CredentialFormat
import com.calovan.app.data.CredentialParser
import com.calovan.app.design.CalovanAddressField
import com.calovan.app.design.CalovanButton
import com.calovan.app.design.CalovanColors
import com.calovan.app.design.CalovanIcons
import com.calovan.app.design.CalovanRadius
import com.calovan.app.design.CalovanSegmentedControl
import com.calovan.app.design.LocalVenue
import com.calovan.app.design.ProtectFromScreenCapture
import kotlinx.coroutines.launch

private val Whitespace = Regex("\\s+")

/** Recognizes what is typed or pasted as a phrase or key; `App` provides the venue's parser. */
val LocalCredentialParser =
  staticCompositionLocalOf<CredentialParser> { error("No CredentialParser provided") }

@Composable
internal fun ImportStep(
  state: OnboardingUiState,
  onIntent: (OnboardingIntent) -> Unit,
  recoveryPhraseOnly: Boolean = false,
  topAccessory: (@Composable () -> Unit)? = null,
) {
  ProtectFromScreenCapture()
  val venue = LocalVenue.current
  val credentials = LocalCredentialParser.current
  val format = remember(state.input, credentials) { credentials.detect(state.input) }
  val words =
    remember(state.input) { state.input.trim().split(Whitespace).count(String::isNotEmpty) }
  val phraseAsTradingKey = state.apiImport && format == CredentialFormat.RECOVERY_PHRASE
  val keyInPhraseOnlyMode = recoveryPhraseOnly && format == CredentialFormat.PRIVATE_KEY
  val ready =
    if (recoveryPhraseOnly) {
      format == CredentialFormat.RECOVERY_PHRASE
    } else {
      format != CredentialFormat.UNKNOWN &&
        !phraseAsTradingKey &&
        (!state.apiImport || state.tradingAccountInput.isNotBlank()) &&
        (!state.apiImport || state.tradingAccountCheck.usable)
    }
  StepLayout(
    title = if (recoveryPhraseOnly) "Import recovery phrase" else "Import your account",
    subtitle =
      if (recoveryPhraseOnly) {
        "Enter a 12 or 24-word recovery phrase to unlock Jupiter, Phoenix, Decibel, and Hyperliquid."
      } else {
        "Enter the recovery phrase or private key of the ${venue.displayName} account you want to use."
      },
    actions = {
      SetupActions(state, onIntent) {
        CalovanButton(
          "Import",
          { onIntent(OnboardingIntent.ImportCredential) },
          Modifier.fillMaxWidth(),
          enabled = ready,
          working = state.busy,
        )
      }
    },
  ) {
    if (topAccessory != null) {
      Column(Modifier.padding(bottom = 16.dp)) { topAccessory() }
    }
    val submit =
      KeyboardActions(
        onDone = { if (ready && !state.busy) onIntent(OnboardingIntent.ImportCredential) },
      )
    SecretField(
      value = state.input,
      onValueChange = { onIntent(OnboardingIntent.ChangeInput(it)) },
      recognized =
        if (recoveryPhraseOnly) format == CredentialFormat.RECOVERY_PHRASE
        else format != CredentialFormat.UNKNOWN && !phraseAsTradingKey,
      recoveryPhraseOnly = recoveryPhraseOnly,
      enabled = !state.busy,
      imeAction = if (state.apiImport) ImeAction.Next else ImeAction.Done,
      keyboardActions = submit,
    )
    CredentialHint(
      when {
        state.input.isBlank() -> null
        keyInPhraseOnlyMode ->
          Hint(
            "Switch to Venue key above to import a single-chain private key.",
            HintTone.ALERT,
          )
        phraseAsTradingKey ->
          Hint("A trading key is a private key, not a recovery phrase.", HintTone.ALERT)
        format == CredentialFormat.RECOVERY_PHRASE ->
          Hint(
            if (recoveryPhraseOnly) "$words-word recovery phrase · All 3 venues"
            else "$words-word recovery phrase",
            HintTone.RECOGNIZED,
          )
        format == CredentialFormat.PRIVATE_KEY -> Hint("Private key", HintTone.RECOGNIZED)
        else ->
          Hint(
            if (recoveryPhraseOnly) "Enter your 12 or 24-word recovery phrase."
            else "Enter 12 or 24 words, or a private key.",
            HintTone.NEUTRAL,
          )
      },
    )
    val tradingKeys = venue.setup.enableTrading
    AnimatedVisibility(
      !recoveryPhraseOnly &&
        tradingKeys &&
        (format == CredentialFormat.PRIVATE_KEY || state.apiImport),
    ) {
      Column(Modifier.padding(top = 20.dp)) {
        CalovanSegmentedControl(
          listOf(false, true),
          state.apiImport,
          { onIntent(OnboardingIntent.SetApiImport(it)) },
          { if (it) "Trading key" else "Owner key" },
          Modifier.fillMaxWidth(),
          enabled = !state.busy,
        )
        Text(
          if (state.apiImport) {
            "A trading key can only trade for one account. Deposits and withdrawals stay with its owner."
          } else {
            "The key that owns the account. It can trade, deposit and withdraw."
          },
          Modifier.padding(top = 10.dp),
          style = MaterialTheme.typography.bodySmall,
          color = CalovanColors.TextSecondary,
        )
        if (state.apiImport) {
          // Scrolled into view together, so the hint isn't left under the keyboard.
          val tradingAccountView = remember { BringIntoViewRequester() }
          LaunchedEffect(state.tradingAccountCheck) {
            if (state.tradingAccountCheck != TradingAccountCheck.UNKNOWN) {
              tradingAccountView.bringIntoView()
            }
          }
          Column(Modifier.bringIntoViewRequester(tradingAccountView)) {
            CalovanAddressField(
              state.tradingAccountInput,
              { onIntent(OnboardingIntent.ChangeTradingAccount(it)) },
              Modifier.fillMaxWidth().padding(top = 16.dp),
              label = "Trading account",
              enabled = !state.busy,
              imeAction = ImeAction.Done,
              keyboardActions = submit,
            )
            CredentialHint(tradingAccountHint(state.tradingAccountCheck))
          }
        }
      }
    }
  }
}

private val TradingAccountCheck.usable: Boolean
  get() = this == TradingAccountCheck.UNKNOWN || this == TradingAccountCheck.TRADING_ACCOUNT

private fun tradingAccountHint(check: TradingAccountCheck): Hint? =
  when (check) {
    TradingAccountCheck.UNKNOWN -> null
    TradingAccountCheck.TRADING_ACCOUNT -> Hint("Active trading account", HintTone.RECOGNIZED)
    TradingAccountCheck.CLOSED -> Hint("This trading account is closed.", HintTone.ALERT)
    TradingAccountCheck.KEY_ADDRESS ->
      Hint("That’s this key’s own address. Enter the account it trades for.", HintTone.ALERT)
    TradingAccountCheck.WALLET -> Hint("That’s a wallet, not a trading account.", HintTone.ALERT)
  }

/**
 * Where a recovery phrase or key goes. It stays masked unless the person asks to see it, and a
 * secret pasted in is cleared from the clipboard, where any app could read it.
 */
@Composable
private fun SecretField(
  value: String,
  onValueChange: (String) -> Unit,
  recognized: Boolean,
  recoveryPhraseOnly: Boolean,
  enabled: Boolean,
  imeAction: ImeAction,
  keyboardActions: KeyboardActions,
) {
  var visible by rememberSaveable { mutableStateOf(false) }
  val credentials = LocalCredentialParser.current
  val clipboardText = LocalClipboardManager.current
  val clipboard = LocalClipboard.current
  val scope = rememberCoroutineScope()
  val interaction = remember { MutableInteractionSource() }
  val focused by interaction.collectIsFocusedAsState()
  val border by
    animateColorAsState(
      when {
        recognized -> CalovanColors.Positive.copy(alpha = 0.6f)
        focused -> CalovanColors.BorderStrong
        else -> CalovanColors.BorderSubtle
      },
      label = "Secret field border",
    )
  val shape = RoundedCornerShape(CalovanRadius.Lg)
  val style = MaterialTheme.typography.bodyLarge
  BasicTextField(
    value = value,
    onValueChange = onValueChange,
    modifier =
      Modifier.fillMaxWidth()
        .clip(shape)
        .background(CalovanColors.Surface)
        .border(1.dp, border, shape)
        .padding(horizontal = 16.dp, vertical = 14.dp),
    enabled = enabled,
    singleLine = false,
    minLines = 4,
    keyboardOptions =
      KeyboardOptions(
        capitalization = KeyboardCapitalization.None,
        autoCorrectEnabled = false,
        keyboardType = KeyboardType.Password,
        imeAction = imeAction,
      ),
    keyboardActions = keyboardActions,
    visualTransformation =
      if (visible) VisualTransformation.None else PasswordVisualTransformation(),
    interactionSource = interaction,
    textStyle =
      style.copy(color = if (enabled) CalovanColors.TextPrimary else CalovanColors.TextDisabled),
    cursorBrush = SolidColor(CalovanColors.Positive),
    decorationBox = { field ->
      Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(
          Modifier.fillMaxWidth().heightIn(min = 28.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Text(
            if (recoveryPhraseOnly) "Recovery phrase" else "Recovery phrase or private key",
            Modifier.weight(1f),
            style = MaterialTheme.typography.labelSmall,
            color = CalovanColors.TextTertiary,
          )
          if (value.isEmpty()) {
            Box(
              Modifier.clip(RoundedCornerShape(CalovanRadius.Xs))
                .border(1.dp, CalovanColors.BorderDefault, RoundedCornerShape(CalovanRadius.Xs))
                .clickable(enabled = enabled, role = Role.Button, onClickLabel = "Paste") {
                  val pasted = clipboardText.getText()?.text?.trim().orEmpty()
                  if (pasted.isNotEmpty()) {
                    onValueChange(pasted)
                    if (credentials.detect(pasted) != CredentialFormat.UNKNOWN) {
                      scope.launch { clipboard.setClipEntry(null) }
                    }
                  }
                }
                .padding(horizontal = 10.dp, vertical = 5.dp),
            ) {
              Text(
                "Paste",
                style = MaterialTheme.typography.labelMedium,
                color = CalovanColors.Positive,
              )
            }
          } else {
            FieldAction(
              if (visible) CalovanIcons.Hide else CalovanIcons.Show,
              if (visible) "Hide" else "Show",
              enabled,
            ) {
              visible = !visible
            }
            FieldAction(CalovanIcons.Close, "Clear", enabled) { onValueChange("") }
          }
        }
        Box {
          if (value.isEmpty()) {
            Text(
              if (recoveryPhraseOnly) "12 or 24 words" else "12 or 24 words, or a private key",
              style = style,
              color = CalovanColors.TextDisabled,
            )
          }
          field()
        }
      }
    },
  )
}

@Composable
private fun FieldAction(icon: ImageVector, label: String, enabled: Boolean, onClick: () -> Unit) {
  Box(
    Modifier.padding(start = 6.dp)
      .size(32.dp)
      .clip(CircleShape)
      .clickable(enabled = enabled, role = Role.Button, onClickLabel = label, onClick = onClick),
    contentAlignment = Alignment.Center,
  ) {
    Icon(icon, contentDescription = label, Modifier.size(18.dp), tint = CalovanColors.TextSecondary)
  }
}

private enum class HintTone {
  NEUTRAL,
  RECOGNIZED,
  ALERT,
}

private data class Hint(val message: String, val tone: HintTone)

/**
 * What the field holds, confirmed as it's typed or pasted, so no one has to guess before importing.
 */
@Composable
private fun CredentialHint(hint: Hint?) {
  AnimatedContent(
    targetState = hint,
    modifier = Modifier.padding(top = 10.dp).heightIn(min = 20.dp),
    transitionSpec = { fadeIn(tween(160)) togetherWith fadeOut(tween(120)) },
    label = "Credential hint",
  ) { shown ->
    if (shown == null) {
      Spacer(Modifier.fillMaxWidth())
    } else {
      val color =
        when (shown.tone) {
          HintTone.RECOGNIZED -> CalovanColors.Positive
          HintTone.ALERT -> CalovanColors.Negative
          HintTone.NEUTRAL -> CalovanColors.TextTertiary
        }
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        if (shown.tone == HintTone.RECOGNIZED) {
          Icon(CalovanIcons.Check, contentDescription = null, Modifier.size(16.dp), tint = color)
        }
        Text(shown.message, style = MaterialTheme.typography.bodySmall, color = color)
      }
    }
  }
}
