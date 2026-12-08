import SharedLogic
import SwiftUI

struct ReferralCodeFieldView: View {
  let state: ReferralUiState
  var optional: Bool = false
  var explainIneligible: Bool = false
  var isBusy: Bool = false
  let onCodeChange: (String) -> Void

  private var readOnlyCode: String? {
    if state.pending {
      return state.appliedCode ?? state.input
    } else if state.eligibility == .bound {
      return state.appliedCode ?? ""
    } else {
      return nil
    }
  }

  private var activeCodeText: String {
    (readOnlyCode ?? state.input).trimmingCharacters(in: .whitespacesAndNewlines)
  }

  var body: some View {
    VStack(alignment: .leading, spacing: 8) {
      if optional {
        HStack(spacing: 8) {
          Text("Referral code")
            .font(CalovanTypography.labelMedium)
            .foregroundStyle(CalovanColors.textSecondary)
          Text("Optional")
            .font(CalovanTypography.labelSmall)
            .foregroundStyle(CalovanColors.textTertiary)
        }
      }

      if explainIneligible && state.eligibility == .ineligible {
        Text("No referral code")
          .font(CalovanTypography.bodyMedium)
          .foregroundStyle(CalovanColors.textSecondary)
        Text("Codes can only be applied before your first deposit or trade.")
          .font(CalovanTypography.bodySmall)
          .foregroundStyle(CalovanColors.textTertiary)
      } else if let readOnlyCode {
        CalovanTextField(
          text: .constant(readOnlyCode),
          label: optional ? nil : "Referral code",
          readOnly: true
        )
        if state.pending {
          Text("Referral confirmation pending. Retry to submit the same code again.")
            .font(CalovanTypography.bodySmall)
            .foregroundStyle(CalovanColors.textSecondary)
        }
      } else {
        let isEditable = state.editable && !isBusy
        CalovanTextField(
          text: Binding(
            get: { state.input },
            set: onCodeChange
          ),
          label: optional ? nil : "Referral code",
          placeholder: "Enter a code",
          enabled: isEditable,
          trailingSystemImage: (!state.input.isEmpty && isEditable) ? "xmark.circle.fill" : nil,
          onTrailingTap: { onCodeChange("") }
        )
        if state.validating {
          CalovanSkeletonBox(width: 140, height: 14)
            .padding(.top, 2)
            .accessibilityLabel("Checking referral code")
        }
      }

      if !activeCodeText.isEmpty {
        Text(
          activeCodeText == state.suggestedCode
            ? "Calovan may earn referral rewards."
            : "Your referrer may earn rewards."
        )
        .font(CalovanTypography.bodySmall)
        .foregroundStyle(CalovanColors.textTertiary)
      }

      if let error = state.error, !(state.pending && error == "Referral confirmation pending") {
        Text(error)
          .font(CalovanTypography.bodySmall)
          .foregroundStyle(CalovanColors.negative)
      }
    }
  }
}
