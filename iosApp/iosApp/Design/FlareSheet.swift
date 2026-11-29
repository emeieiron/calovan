import SharedLogic
import SwiftUI

struct FlareSheetContainer<Content: View>: View {
  let title: String?
  @ViewBuilder let content: Content

  init(title: String? = nil, @ViewBuilder content: () -> Content) {
    self.title = title
    self.content = content()
  }

  var body: some View {
    VStack(alignment: .leading, spacing: FlareSpacing.lg) {
      if let title {
        Text(title)
          .font(FlareTypography.titleLarge)
          .foregroundStyle(FlareColors.textPrimary)
      }
      content
    }
    .frame(maxWidth: .infinity, alignment: .leading)
    .padding(.horizontal, FlareSpacing.xxl)
    .padding(.top, FlareSpacing.xl)
    .padding(.bottom, FlareSpacing.xxl)
    .background(FlareColors.surface)
    .presentationDragIndicator(.visible)
    .presentationBackground(FlareColors.surface)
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
    VStack(alignment: .leading, spacing: FlareSpacing.lg) {
      HStack(spacing: FlareSpacing.md) {
        FlareOutcomeIconView(outcome: .success)
          .scaleEffect(0.55)
          .frame(width: 44, height: 44)
        Text(message)
          .font(FlareTypography.bodyLarge)
          .foregroundStyle(FlareColors.textPrimary)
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

      FlareButton(
        text: "Done",
        action: onDone,
        enabled: enabled
      )
      .padding(.top, FlareSpacing.sm)
    }
  }
}

struct FlareConfirmSheetView<ExtraContent: View>: View {
  let title: String
  let message: String
  let confirmLabel: String
  var confirmStyle: FlareButtonStyleKind = .sell
  var working: Bool = false
  var error: String? = nil
  let onConfirm: () -> Void
  let onDismiss: () -> Void
  @ViewBuilder let extraContent: () -> ExtraContent

  init(
    title: String,
    message: String,
    confirmLabel: String,
    confirmStyle: FlareButtonStyleKind = .sell,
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
    FlareSheetContainer(title: title) {
      VStack(alignment: .leading, spacing: FlareSpacing.md) {
        Text(message)
          .font(FlareTypography.bodyMedium)
          .foregroundStyle(FlareColors.textSecondary)
          .fixedSize(horizontal: false, vertical: true)

        extraContent()

        if let error {
          ActionNoticeView(message: error, tone: .alert)
        }

        FlareButton(
          text: confirmLabel,
          action: onConfirm,
          style: confirmStyle,
          enabled: !working,
          working: working
        )
        .padding(.top, FlareSpacing.xs)
      }
    }
    .interactiveDismissDisabled(working)
  }
}
