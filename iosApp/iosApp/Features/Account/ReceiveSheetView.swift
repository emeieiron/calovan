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
    FlareSheetContainer(title: title) {
      VStack(spacing: FlareSpacing.lg) {
        Text(summaryText)
          .font(FlareTypography.bodySmall)
          .foregroundStyle(FlareColors.textSecondary)
          .multilineTextAlignment(.center)

        FlareQrCodeView(content: address, size: 196)
          .padding(FlareSpacing.md)
          .background(Color.white)
          .clipShape(RoundedRectangle(cornerRadius: FlareRadius.md, style: .continuous))

        emphasizedAddressText(address)
          .font(.system(size: 14, weight: .medium, design: .monospaced))
          .multilineTextAlignment(.center)
          .textSelection(.enabled)
          .padding(.horizontal, FlareSpacing.md)
          .padding(.vertical, FlareSpacing.sm)
          .frame(maxWidth: .infinity)
          .background(FlareColors.elevated)
          .clipShape(RoundedRectangle(cornerRadius: FlareRadius.sm, style: .continuous))
          .overlay(
            RoundedRectangle(cornerRadius: FlareRadius.sm, style: .continuous)
              .stroke(FlareColors.borderSubtle, lineWidth: 1)
          )

        ActionNoticeView(message: warningText, tone: .info)

        VStack(spacing: FlareSpacing.sm) {
          FlareButton(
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

          FlareButton(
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
    return Text(trimmed).foregroundColor(FlareColors.textPrimary)
  }

  let breakAt = (body.count + 1) / 2
  let chars = Array(body)
  var attributed = AttributedString()

  if !prefix.isEmpty {
    var prefixAttr = AttributedString(prefix)
    prefixAttr.foregroundColor = FlareColors.textPrimary
    attributed.append(prefixAttr)
  }

  for (index, ch) in chars.enumerated() {
    if index == breakAt {
      attributed.append(AttributedString("\n"))
    }
    var part = AttributedString(String(ch))
    let isBright = index < emphasisCount || index >= chars.count - emphasisCount
    part.foregroundColor = isBright ? FlareColors.textPrimary : FlareColors.textTertiary
    attributed.append(part)
  }

  return Text(attributed)
}
