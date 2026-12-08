import SwiftUI

struct CalovanTextField: View {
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
          .font(CalovanTypography.labelMedium)
          .foregroundStyle(labelColor)
      }
      HStack(spacing: 10) {
        if let leadingSystemImage {
          Image(systemName: leadingSystemImage)
            .font(.system(size: 16))
            .foregroundStyle(CalovanColors.textTertiary)
        }
        Group {
          if readOnly {
            Text(text.isEmpty ? placeholder : text)
              .foregroundStyle(text.isEmpty ? CalovanColors.textTertiary : CalovanColors.textPrimary)
              .frame(maxWidth: .infinity, alignment: .leading)
          } else if isSecure {
            SecureField("", text: $text, prompt: promptText)
          } else {
            TextField("", text: $text, prompt: promptText)
          }
        }
        .font(CalovanTypography.bodyLarge)
        .foregroundStyle(enabled ? CalovanColors.textPrimary : CalovanColors.textDisabled)
        .tint(isError ? CalovanColors.negative : CalovanColors.positive)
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
              .font(CalovanTypography.labelMedium)
              .foregroundStyle(CalovanColors.positive)
              .padding(.horizontal, 10)
              .padding(.vertical, 5)
              .overlay(
                RoundedRectangle(cornerRadius: CalovanRadius.xs, style: .continuous)
                  .stroke(CalovanColors.borderDefault, lineWidth: 1)
              )
          }
          .buttonStyle(.calovanPress)
          .disabled(!enabled)
        } else if let trailingSystemImage {
          Button {
            onTrailingTap?()
          } label: {
            Image(systemName: trailingSystemImage)
              .font(.system(size: 16))
              .foregroundStyle(CalovanColors.textSecondary)
          }
          .buttonStyle(.calovanPress)
        }
      }
      .padding(.horizontal, 14)
      .padding(.vertical, 14)
      .background(enabled ? CalovanColors.elevated : CalovanColors.surface)
      .clipShape(RoundedRectangle(cornerRadius: CalovanRadius.md, style: .continuous))
      .overlay(
        RoundedRectangle(cornerRadius: CalovanRadius.md, style: .continuous)
          .stroke(borderColor, lineWidth: 1)
      )

      if let supportingText {
        Text(supportingText)
          .font(CalovanTypography.bodySmall)
          .foregroundStyle(isError ? CalovanColors.negative : CalovanColors.textSecondary)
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
    Text(placeholder).foregroundStyle(CalovanColors.textTertiary)
  }

  private var borderColor: Color {
    if !enabled { return CalovanColors.borderSubtle.opacity(0.5) }
    if isError { return CalovanColors.negative }
    if focused { return CalovanColors.positive }
    return CalovanColors.borderSubtle
  }

  private var labelColor: Color {
    if !enabled { return CalovanColors.textDisabled }
    if isError { return CalovanColors.negative }
    if focused { return CalovanColors.textPrimary }
    return CalovanColors.textSecondary
  }
}

struct CalovanAmountField: View {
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
          .font(CalovanTypography.labelMedium)
          .foregroundStyle(labelColor)
        Spacer()
        if let availableText {
          if loading {
            CalovanSkeletonBox(width: 84, height: 14)
          } else {
            Text(availableText)
              .font(CalovanTypography.labelSmall)
              .monospacedDigit()
              .foregroundStyle(CalovanColors.textSecondary)
          }
        }
      }

      HStack(spacing: 10) {
        TextField(
          "",
          text: $value,
          prompt: Text(placeholder).foregroundStyle(CalovanColors.textTertiary)
        )
        .font(compact ? CalovanTypography.titleMedium : CalovanTypography.headlineSmall)
        .monospacedDigit()
        .foregroundStyle(enabled ? CalovanColors.textPrimary : CalovanColors.textDisabled)
        .tint(isError ? CalovanColors.negative : CalovanColors.positive)
        .keyboardType(.decimalPad)
        .focused($focused)
        .disabled(!enabled)

        if let unit, !unit.isEmpty {
          Text(unit)
            .font(CalovanTypography.labelMedium)
            .foregroundStyle(CalovanColors.textSecondary)
        }

        if let onMaxClick {
          Button(action: onMaxClick) {
            Text("MAX")
              .font(CalovanTypography.labelSmall)
              .foregroundStyle(CalovanColors.positive)
              .padding(.horizontal, 10)
              .padding(.vertical, 6)
              .background(CalovanColors.positiveMuted)
              .clipShape(Capsule())
          }
          .buttonStyle(.calovanPress)
          .disabled(!enabled)
        }
      }
      .padding(.horizontal, 14)
      .padding(.vertical, compact ? 12 : 16)
      .background(enabled ? CalovanColors.elevated : CalovanColors.surface)
      .clipShape(RoundedRectangle(cornerRadius: CalovanRadius.md, style: .continuous))
      .overlay(
        RoundedRectangle(cornerRadius: CalovanRadius.md, style: .continuous)
          .stroke(borderColor, lineWidth: 1)
      )

      if let text = supportingText ?? valueHint {
        Text(text)
          .font(CalovanTypography.bodySmall)
          .monospacedDigit()
          .foregroundStyle(
            isError && supportingText != nil ? CalovanColors.negative : CalovanColors.textSecondary)
      }
    }
  }

  private var borderColor: Color {
    if !enabled { return CalovanColors.borderSubtle.opacity(0.5) }
    if isError { return CalovanColors.negative }
    if focused { return CalovanColors.positive }
    return CalovanColors.borderSubtle
  }

  private var labelColor: Color {
    if !enabled { return CalovanColors.textDisabled }
    if isError { return CalovanColors.negative }
    if focused { return CalovanColors.textPrimary }
    return CalovanColors.textTertiary
  }
}

struct CalovanSearchField: View {
  @Binding var query: String
  var placeholder: String = "Search"
  var autoFocus: Bool = false

  var body: some View {
    CalovanTextField(
      text: $query,
      placeholder: placeholder,
      autoFocus: autoFocus,
      leadingSystemImage: "magnifyingglass",
      trailingSystemImage: query.isEmpty ? nil : "xmark.circle.fill",
      onTrailingTap: { query = "" }
    )
  }
}

struct CalovanAddressField: View {
  @Binding var value: String
  var label: String? = "Address"
  var placeholder: String = "0x…"
  var supportingText: String? = nil
  var isError: Bool = false
  var enabled: Bool = true
  var submitLabel: SubmitLabel = .done
  var onSubmit: (() -> Void)? = nil

  var body: some View {
    CalovanTextField(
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
        CalovanAmountField(
          value: $takeProfit,
          label: "Take profit",
          unit: "USDC",
          enabled: enabled,
          compact: true
        )
        CalovanAmountField(
          value: $stopLoss,
          label: "Stop loss",
          unit: "USDC",
          enabled: enabled,
          compact: true
        )
      }
      Text("Exit prices trigger a closing order. Execution price can vary.")
        .font(CalovanTypography.bodySmall)
        .foregroundStyle(CalovanColors.textSecondary)
    }
  }
}
