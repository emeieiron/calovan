import SharedLogic
import SwiftUI
import UIKit

struct ReceiveSheetView: View {
  let title: String
  let accountLabel: String
  let address: String
  let venue: VenueDescriptor
  let onDismiss: () -> Void

  @State private var copied = false

  private var summaryText: String {
    if let summary = venue.receive?.summary, !summary.isEmpty {
      return summary
    }
    let assets = venue.chain.depositAssets.joined(separator: " or ")
    return "Send \(assets) on the \(venue.chain.name) network to \(accountLabel)."
  }

  private var warningText: String {
    if let warning = venue.receive?.warning, !warning.isEmpty {
      return warning
    }
    let assets = venue.chain.depositAssets.joined(separator: " and ")
    return
      "Only send \(venue.chain.name)-native \(assets). Assets sent from other networks can be lost for good."
  }

  var body: some View {
    CalovanSheetContainer(title: title) {
      VStack(spacing: CalovanSpacing.lg) {
        Text(summaryText)
          .font(CalovanTypography.bodySmall)
          .foregroundStyle(CalovanColors.textSecondary)
          .multilineTextAlignment(.center)

        CalovanQrCodeView(content: address, size: 196)
          .padding(CalovanSpacing.md)
          .background(Color.white)
          .clipShape(RoundedRectangle(cornerRadius: CalovanRadius.md, style: .continuous))

        emphasizedAddressText(address)
          .font(.system(size: 14, weight: .medium, design: .monospaced))
          .multilineTextAlignment(.center)
          .textSelection(.enabled)
          .padding(.horizontal, CalovanSpacing.md)
          .padding(.vertical, CalovanSpacing.sm)
          .frame(maxWidth: .infinity)
          .background(CalovanColors.elevated)
          .clipShape(RoundedRectangle(cornerRadius: CalovanRadius.sm, style: .continuous))
          .overlay(
            RoundedRectangle(cornerRadius: CalovanRadius.sm, style: .continuous)
              .stroke(CalovanColors.borderSubtle, lineWidth: 1)
          )

        ActionNoticeView(message: warningText, tone: .info)

        VStack(spacing: CalovanSpacing.sm) {
          CalovanButton(
            text: copied ? "Copied" : "Copy address",
            action: {
              UIPasteboard.general.string = address
              copied = true
              Task {
                try? await Task.sleep(for: .milliseconds(1600))
                copied = false
              }
            }
          )

          CalovanButton(
            text: "Done",
            action: onDismiss,
            style: .outline
          )
        }
      }
    }
  }
}

func emphasizedAddressText(_ address: String) -> Text {
  let trimmed = address.trimmingCharacters(in: .whitespacesAndNewlines)
  let prefix = trimmed.hasPrefix("0x") ? "0x" : ""
  let body = String(trimmed.dropFirst(prefix.count))
  let emphasisCount = 6

  guard body.count > emphasisCount * 2 else {
    return Text(trimmed).foregroundColor(CalovanColors.textPrimary)
  }

  let breakAt = (body.count + 1) / 2
  let chars = Array(body)
  var attributed = AttributedString()

  if !prefix.isEmpty {
    var prefixAttr = AttributedString(prefix)
    prefixAttr.foregroundColor = CalovanColors.textPrimary
    attributed.append(prefixAttr)
  }

  for (index, ch) in chars.enumerated() {
    if index == breakAt {
      attributed.append(AttributedString("\n"))
    }
    var part = AttributedString(String(ch))
    let isBright = index < emphasisCount || index >= chars.count - emphasisCount
    part.foregroundColor = isBright ? CalovanColors.textPrimary : CalovanColors.textTertiary
    attributed.append(part)
  }

  return Text(attributed)
}
