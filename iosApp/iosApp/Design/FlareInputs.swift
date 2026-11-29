import SwiftUI

struct FlareTextField: View {
  @Binding var text: String
  var label: String? = nil
  var placeholder: String = ""
  var supportingText: String? = nil
  var isError: Bool = false
  var enabled: Bool = true
  var readOnly: Bool = false
  var autoFocus: Bool = false
  var keyboardType: UIKeyboardType = .default
  var isSecure: Bool = false
  var leadingSystemImage: String? = nil
  var trailingSystemImage: String? = nil
  var trailingText: String? = nil
  var onTrailingTap: (() -> Void)? = nil
  var submitLabel: SubmitLabel = .done
  var onSubmit: (() -> Void)? = nil

  @FocusState private var focused: Bool

  var body: some View {
    VStack(alignment: .leading, spacing: 6) {
      if let label {
        Text(label)
          .font(FlareTypography.labelMedium)
          .foregroundStyle(labelColor)
      }
      HStack(spacing: 10) {
        if let leadingSystemImage {
          Image(systemName: leadingSystemImage)
            .font(.system(size: 16))
            .foregroundStyle(FlareColors.textTertiary)
        }
        Group {
          if readOnly {
            Text(text.isEmpty ? placeholder : text)
              .foregroundStyle(text.isEmpty ? FlareColors.textTertiary : FlareColors.textPrimary)
              .frame(maxWidth: .infinity, alignment: .leading)
          } else if isSecure {
            SecureField("", text: $text, prompt: promptText)
          } else {
            TextField("", text: $text, prompt: promptText)
          }
        }
        .font(FlareTypography.bodyLarge)
        .foregroundStyle(enabled ? FlareColors.textPrimary : FlareColors.textDisabled)
        .tint(isError ? FlareColors.negative : FlareColors.positive)
        .keyboardType(keyboardType)
        .textInputAutocapitalization(.never)
        .autocorrectionDisabled()
        .submitLabel(submitLabel)
        .focused($focused)
        .disabled(!enabled || readOnly)
        .onSubmit { onSubmit?() }

        if let trailingText {
          Button {
            onTrailingTap?()
          } label: {
            Text(trailingText)
              .font(FlareTypography.labelMedium)
              .foregroundStyle(FlareColors.positive)
              .padding(.horizontal, 10)
              .padding(.vertical, 5)
              .overlay(
                RoundedRectangle(cornerRadius: 8, style: .continuous)
                  .stroke(FlareColors.borderDefault, lineWidth: 1)
              )
          }
          .buttonStyle(.flarePress)
          .disabled(!enabled)
        } else if let trailingSystemImage {
          Button {
            onTrailingTap?()
          } label: {
            Image(systemName: trailingSystemImage)
              .font(.system(size: 16))
              .foregroundStyle(FlareColors.textSecondary)
          }
          .buttonStyle(.flarePress)
        }
      }
      .padding(.horizontal, 14)
      .padding(.vertical, 14)
      .background(enabled ? FlareColors.elevated : FlareColors.surface)
      .clipShape(RoundedRectangle(cornerRadius: FlareRadius.md, style: .continuous))
      .overlay(
        RoundedRectangle(cornerRadius: FlareRadius.md, style: .continuous)
          .stroke(borderColor, lineWidth: 1)
      )

      if let supportingText {
        Text(supportingText)
          .font(FlareTypography.bodySmall)
          .foregroundStyle(isError ? FlareColors.negative : FlareColors.textSecondary)
      }
    }
    .onAppear {
      if autoFocus && !readOnly && enabled {
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.05) {
          focused = true
        }
      }
    }
  }

  private var promptText: Text {
    Text(placeholder).foregroundStyle(FlareColors.textTertiary)
  }

  private var borderColor: Color {
    if !enabled { return FlareColors.borderSubtle.opacity(0.5) }
    if isError { return FlareColors.negative }
    if focused { return FlareColors.positive }
    return FlareColors.borderSubtle
  }

  private var labelColor: Color {
    if !enabled { return FlareColors.textDisabled }
    if isError { return FlareColors.negative }
    if focused { return FlareColors.textPrimary }
    return FlareColors.textSecondary
  }
}

struct FlareAmountField: View {
  @Binding var value: String
  var label: String = "Amount"
  var unit: String? = nil
  var availableText: String? = nil
  var onMaxClick: (() -> Void)? = nil
  var placeholder: String = "0.00"
  var supportingText: String? = nil
  var isError: Bool = false
  var enabled: Bool = true
  var valueHint: String? = nil
  var compact: Bool = false
  var loading: Bool = false

  @FocusState private var focused: Bool

  var body: some View {
    VStack(alignment: .leading, spacing: compact ? 6 : 8) {
      HStack {
        Text(label)
          .font(FlareTypography.labelMedium)
          .foregroundStyle(labelColor)
        Spacer()
        if let availableText {
          if loading {
            FlareSkeletonBox(width: 84, height: 14)
          } else {
            Text(availableText)
              .font(FlareTypography.labelSmall)
              .monospacedDigit()
              .foregroundStyle(FlareColors.textSecondary)
          }
        }
      }

      HStack(spacing: 10) {
        TextField(
          "",
          text: $value,
          prompt: Text(placeholder).foregroundStyle(FlareColors.textTertiary)
        )
        .font(compact ? FlareTypography.titleMedium : FlareTypography.headlineSmall)
        .monospacedDigit()
        .foregroundStyle(enabled ? FlareColors.textPrimary : FlareColors.textDisabled)
        .tint(isError ? FlareColors.negative : FlareColors.positive)
        .keyboardType(.decimalPad)
        .focused($focused)
        .disabled(!enabled)

        if let unit, !unit.isEmpty {
          Text(unit)
            .font(FlareTypography.labelMedium)
            .foregroundStyle(FlareColors.textSecondary)
        }

        if let onMaxClick {
          Button(action: onMaxClick) {
            Text("MAX")
              .font(FlareTypography.labelSmall)
              .foregroundStyle(FlareColors.positive)
              .padding(.horizontal, 10)
              .padding(.vertical, 6)
              .background(FlareColors.positiveMuted)
              .clipShape(Capsule())
          }
          .buttonStyle(.flarePress)
          .disabled(!enabled)
        }
      }
      .padding(.horizontal, 14)
      .padding(.vertical, compact ? 12 : 16)
      .background(enabled ? FlareColors.elevated : FlareColors.surface)
      .clipShape(RoundedRectangle(cornerRadius: FlareRadius.md, style: .continuous))
      .overlay(
        RoundedRectangle(cornerRadius: FlareRadius.md, style: .continuous)
          .stroke(borderColor, lineWidth: 1)
      )

      if let text = supportingText ?? valueHint {
        Text(text)
          .font(FlareTypography.bodySmall)
          .monospacedDigit()
          .foregroundStyle(
            isError && supportingText != nil ? FlareColors.negative : FlareColors.textSecondary)
      }
    }
  }

  private var borderColor: Color {
    if !enabled { return FlareColors.borderSubtle.opacity(0.5) }
    if isError { return FlareColors.negative }
    if focused { return FlareColors.positive }
    return FlareColors.borderSubtle
  }

  private var labelColor: Color {
    if !enabled { return FlareColors.textDisabled }
    if isError { return FlareColors.negative }
    if focused { return FlareColors.textPrimary }
    return FlareColors.textTertiary
  }
}

struct FlareSearchField: View {
  @Binding var query: String
  var placeholder: String = "Search"
  var autoFocus: Bool = false

  var body: some View {
    FlareTextField(
      text: $query,
      placeholder: placeholder,
      autoFocus: autoFocus,
      leadingSystemImage: "magnifyingglass",
      trailingSystemImage: query.isEmpty ? nil : "xmark.circle.fill",
      onTrailingTap: { query = "" }
    )
  }
}

struct FlareAddressField: View {
  @Binding var value: String
  var label: String? = "Address"
  var placeholder: String = "0x…"
  var supportingText: String? = nil
  var isError: Bool = false
  var enabled: Bool = true
  var submitLabel: SubmitLabel = .done
  var onSubmit: (() -> Void)? = nil

  var body: some View {
    FlareTextField(
      text: $value,
      label: label,
      placeholder: placeholder,
      supportingText: supportingText,
      isError: isError,
      enabled: enabled,
      trailingSystemImage: value.isEmpty ? nil : "xmark.circle.fill",
      trailingText: value.isEmpty ? "Paste" : nil,
      onTrailingTap: {
        if value.isEmpty {
          if let pasted = UIPasteboard.general.string?.trimmingCharacters(
            in: .whitespacesAndNewlines),
            !pasted.isEmpty
          {
            value = pasted
          }
        } else {
          value = ""
        }
      },
      submitLabel: submitLabel,
      onSubmit: onSubmit
    )
  }
}

struct ExitPriceFieldsView: View {
  @Binding var takeProfit: String
  @Binding var stopLoss: String
  var enabled: Bool = true

  var body: some View {
    VStack(alignment: .leading, spacing: 10) {
      HStack(spacing: 8) {
        FlareAmountField(
          value: $takeProfit,
          label: "Take profit",
          unit: "USDC",
          enabled: enabled,
          compact: true
        )
        FlareAmountField(
          value: $stopLoss,
          label: "Stop loss",
          unit: "USDC",
          enabled: enabled,
          compact: true
        )
      }
      Text("Exit prices trigger a closing order. Execution price can vary.")
        .font(FlareTypography.bodySmall)
        .foregroundStyle(FlareColors.textSecondary)
    }
  }
}
