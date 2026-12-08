import SharedLogic
import SwiftUI

struct CalovanSheetContainer<Content: View>: View {
  let title: String?
  @ViewBuilder let content: Content

  init(title: String? = nil, @ViewBuilder content: () -> Content) {
    self.title = title
    self.content = content()
  }

  var body: some View {
    VStack(alignment: .leading, spacing: CalovanSpacing.lg) {
      if let title {
        Text(title)
          .font(CalovanTypography.titleLarge)
          .foregroundStyle(CalovanColors.textPrimary)
      }
      content
    }
    .frame(maxWidth: .infinity, alignment: .leading)
    .padding(.horizontal, CalovanSpacing.xxl)
    .padding(.top, CalovanSpacing.xl)
    .padding(.bottom, CalovanSpacing.xxl)
    .background(CalovanColors.surface)
    .presentationDragIndicator(.visible)
    .presentationBackground(CalovanColors.surface)
  }
}

struct TransactionReceiptView: View {
  let message: String
  var hash: String? = nil
  var explorer: TransactionExplorer? = nil
  var enabled: Bool = true
  let onDone: () -> Void

  @Environment(\.openURL) private var openURL

  var body: some View {
    VStack(alignment: .leading, spacing: CalovanSpacing.lg) {
      HStack(spacing: CalovanSpacing.md) {
        CalovanOutcomeIconView(outcome: .success)
          .scaleEffect(0.55)
          .frame(width: 44, height: 44)
        Text(message)
          .font(CalovanTypography.bodyLarge)
          .foregroundStyle(CalovanColors.textPrimary)
          .fixedSize(horizontal: false, vertical: true)
      }

      if let hash, let explorer, let urlString = explorer.url(hash: hash),
        let url = URL(string: urlString)
      {
        ActionRow(
          title: explorer.label,
          enabled: enabled,
          action: { openURL(url) }
        )
      }

      CalovanButton(
        text: "Done",
        action: onDone,
        enabled: enabled
      )
      .padding(.top, CalovanSpacing.sm)
    }
  }
}

struct CalovanConfirmSheetView<ExtraContent: View>: View {
  let title: String
  let message: String
  let confirmLabel: String
  var confirmStyle: CalovanButtonStyleKind = .sell
  var working: Bool = false
  var error: String? = nil
  let onConfirm: () -> Void
  let onDismiss: () -> Void
  @ViewBuilder let extraContent: () -> ExtraContent

  init(
    title: String,
    message: String,
    confirmLabel: String,
    confirmStyle: CalovanButtonStyleKind = .sell,
    working: Bool = false,
    error: String? = nil,
    onConfirm: @escaping () -> Void,
    onDismiss: @escaping () -> Void,
    @ViewBuilder content: @escaping () -> ExtraContent = { EmptyView() }
  ) {
    self.title = title
    self.message = message
    self.confirmLabel = confirmLabel
    self.confirmStyle = confirmStyle
    self.working = working
    self.error = error
    self.onConfirm = onConfirm
    self.onDismiss = onDismiss
    self.extraContent = content
  }

  var body: some View {
    CalovanSheetContainer(title: title) {
      VStack(alignment: .leading, spacing: CalovanSpacing.md) {
        Text(message)
          .font(CalovanTypography.bodyMedium)
          .foregroundStyle(CalovanColors.textSecondary)
          .fixedSize(horizontal: false, vertical: true)

        extraContent()

        if let error {
          ActionNoticeView(message: error, tone: .alert)
        }

        CalovanButton(
          text: confirmLabel,
          action: onConfirm,
          style: confirmStyle,
          enabled: !working,
          working: working
        )
        .padding(.top, CalovanSpacing.xs)
      }
    }
    .interactiveDismissDisabled(working)
  }
}
