import SharedLogic
import SwiftUI
import UIKit

struct AccountNameSheetView: View {
  let editor: AccountNameEditor
  let onIntent: (SettingsIntent) -> Void

  @State private var nameText: String = ""
  @State private var copiedAddress: Bool = false
  @FocusState private var isFocused: Bool

  var body: some View {
    let trimmedCount = nameText.trimmingCharacters(in: .whitespacesAndNewlines).count

    FlareSheetContainer(title: editor.tradingAccount ? "Rename trading account" : "Rename wallet") {
      VStack(alignment: .leading, spacing: 0) {
        Button {
          UIPasteboard.general.string = editor.address
          copiedAddress = true
          Task {
            try? await Task.sleep(for: .milliseconds(1500))
            copiedAddress = false
          }
        } label: {
          HStack(spacing: 6) {
            Text(AddressFormatKt.shortAddress(address: editor.address))
              .font(FlareTypography.bodySmall)
              .foregroundStyle(FlareColors.textSecondary)
            Image(systemName: copiedAddress ? "checkmark" : "doc.on.doc")
              .font(.system(size: 12, weight: .medium))
              .foregroundStyle(copiedAddress ? FlareColors.positive : FlareColors.textSecondary)
          }
          .padding(.vertical, 4)
        }
        .buttonStyle(.flarePress)
        .accessibilityLabel("Copy address")

        FlareTextField(
          text: $nameText,
          label: "Name",
          placeholder: editor.defaultName,
          supportingText: editor.error ?? "Name on this device",
          isError: editor.error != nil,
          enabled: !editor.saving,
          autoFocus: true,
          trailingText: "\(trimmedCount)/\(AccountNamesKt.ACCOUNT_NAME_MAX_LENGTH)",
          submitLabel: .done,
          onSubmit: save
        )
        .focused($isFocused)
        .padding(.top, FlareSpacing.lg)
        .onChange(of: nameText) { _, newValue in
          if newValue != editor.name {
            onIntent(SettingsIntentChangeAccountName(name: newValue))
          }
        }

        if editor.hasCustomName {
          Button {
            nameText = editor.defaultName
            onIntent(SettingsIntentUseDefaultAccountName.shared)
          } label: {
            Text("Use default name")
              .font(FlareTypography.labelLarge)
              .foregroundStyle(
                (!editor.saving && !editor.useDefault)
                  ? FlareColors.textSecondary
                  : FlareColors.textDisabled
              )
              .padding(.top, FlareSpacing.sm)
          }
          .buttonStyle(.flarePress)
          .disabled(editor.saving || editor.useDefault)
        }

        FlareButton(
          text: "Save",
          action: save,
          enabled: editor.canSave,
          working: editor.saving
        )
        .padding(.top, FlareSpacing.xl)

        FlareButton(
          text: "Cancel",
          action: dismiss,
          style: .outline,
          enabled: !editor.saving
        )
        .padding(.top, FlareSpacing.sm)
      }
    }
    .interactiveDismissDisabled(editor.saving)
    .onAppear {
      nameText = editor.name
      isFocused = true
    }
    .onChange(of: editor.address) { _, _ in
      nameText = editor.name
    }
    .onChange(of: editor.profileId) { _, _ in
      nameText = editor.name
    }
  }

  private func save() {
    if editor.canSave {
      onIntent(SettingsIntentSaveAccountName.shared)
    }
  }

  private func dismiss() {
    if !editor.saving {
      onIntent(SettingsIntentDismissAccountName.shared)
    }
  }
}
