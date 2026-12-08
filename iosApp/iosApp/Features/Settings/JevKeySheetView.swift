import SharedLogic
import SwiftUI

struct JevKeySheetView: View {
  let state: JevSettingsUiState
  let onIntent: (JevSettingsIntent) -> Void

  @FocusState private var keyFocused: Bool

  var body: some View {
    let configured = state.metadata.configured
    let hasInput = !state.keyInput.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty

    CalovanSheetContainer(title: "Jev API key") {
      VStack(alignment: .leading, spacing: CalovanSpacing.md) {
        Text(
          configured
            ? "A Jev key is encrypted and stored in Keychain on this device. Paste a new key to replace it, or remove the saved key."
            : "Enter a Jev API key to enable AI confluence filtering across Strategies and Auto-Trading."
        )
        .font(CalovanTypography.bodySmall)
        .foregroundStyle(CalovanColors.textSecondary)

        CalovanTextField(
          text: Binding(
            get: { state.keyInput },
            set: { onIntent(JevSettingsIntentChangeKey(value: $0)) }
          ),
          label: "API key",
          placeholder: "Paste Jev key…",
          enabled: !state.busy,
          autoFocus: true,
          isSecure: true,
          submitLabel: .done,
          onSubmit: {
            if hasInput && !state.busy {
              onIntent(JevSettingsIntentSave.shared)
            }
          }
        )
        .focused($keyFocused)

        if let notice = state.notice {
          let isError =
            notice.lowercased().contains("could not") || notice.lowercased().contains("failed")
          ActionNoticeView(message: notice, tone: isError ? .alert : .info)
        }

        VStack(spacing: CalovanSpacing.sm) {
          CalovanButton(
            text: "Save key",
            action: { onIntent(JevSettingsIntentSave.shared) },
            enabled: hasInput && !state.busy,
            working: state.busy
          )

          CalovanButton(
            text: "Test key",
            action: { onIntent(JevSettingsIntentCheck.shared) },
            style: .outline,
            enabled: hasInput && !state.busy
          )

          if configured {
            CalovanButton(
              text: "Remove saved key",
              action: { onIntent(JevSettingsIntentRemove.shared) },
              style: .sell,
              enabled: !state.busy
            )
          }

          CalovanButton(
            text: "Close",
            action: { onIntent(JevSettingsIntentDismiss.shared) },
            style: .outline,
            enabled: !state.busy
          )
        }
        .padding(.top, CalovanSpacing.xs)
      }
      .protectSensitiveContent()
    }
    .interactiveDismissDisabled(state.busy)
    .onAppear {
      keyFocused = true
    }
  }
}
