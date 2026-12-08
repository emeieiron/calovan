import SharedLogic
import SwiftUI
import UserNotifications

struct PriceAlertsSheetView: View {
  let currentMarketId: String
  let symbol: String
  let markPrice: Double
  let priceDecimals: Int32
  let initialPrice: Double?
  let inLiveRoom: Bool
  let alerts: [PriceAlertEntity]
  let activeAlerts: [PriceAlertEntity]
  let maxActiveAlerts: Int32
  let alertBusy: Bool
  let alertError: String?
  let alertCreatedSeq: Int64
  let onClearError: () -> Void
  let onCreateAlert: (Double, Bool) -> Void
  let onDeleteAlert: (String) -> Void
  let onDismiss: () -> Void

  @State private var priceInput: String = ""
  @State private var notifyRoom: Bool = false
  @State private var baselineCreatedSeq: Int64 = 0

  var body: some View {
    let activeCount = activeAlerts.count
    let limit = Int(maxActiveAlerts)
    let atLimit = activeCount >= limit
    let otherActiveAlerts = activeAlerts.filter { $0.marketId != currentMarketId }
    let parsedTarget = Double(priceInput).flatMap { ($0.isFinite && $0 > 0) ? $0 : nil }

    let directionHint: String? = {
      guard let target = parsedTarget, markPrice > 0 else { return nil }
      let formatted = MarketsRepositoryKt.formatPrice(value: target)
      return target >= markPrice
        ? "Triggers when \(symbol) crosses above \(formatted)"
        : "Triggers when \(symbol) crosses below \(formatted)"
    }()

    CalovanSheetContainer(title: "\(symbol) alerts") {
      ScrollView(showsIndicators: false) {
        VStack(alignment: .leading, spacing: CalovanSpacing.md) {
          HStack {
            Text("\(activeCount) / \(limit) active alerts")
              .font(CalovanTypography.labelMedium)
              .foregroundStyle(atLimit ? CalovanColors.warning : CalovanColors.textSecondary)
            Spacer()
            if atLimit {
              Text("Limit reached")
                .font(CalovanTypography.labelSmall)
                .foregroundStyle(CalovanColors.warning)
            }
          }

          CalovanAmountField(
            value: Binding(
              get: { priceInput },
              set: { next in
                onClearError()
                priceInput = sanitizedDecimalInput(next)
              }
            ),
            label: "Target price (USD)",
            unit: "USDC"
          )

          if let directionHint {
            Text(directionHint)
              .font(CalovanTypography.labelSmall)
              .foregroundStyle(CalovanColors.textSecondary)
          }

          if let alertError {
            ActionNoticeView(message: alertError, tone: .alert)
          } else if atLimit {
            ActionNoticeView(
              message:
                "You can keep up to \(limit) active alerts at a time. Remove one to add another.",
              tone: .info
            )
          }

          if inLiveRoom {
            SwitchRow(
              title: "Notify live room",
              subtitle: "Broadcast a banner to the room when triggered",
              isOn: $notifyRoom
            )
          }

          CalovanButton(
            text: alertBusy ? "Saving alert…" : "Set alert",
            action: {
              guard let target = parsedTarget else { return }
              requestNotificationAuthorization()
              onCreateAlert(target, notifyRoom && inLiveRoom)
            },
            enabled: parsedTarget != nil && !atLimit && !alertBusy,
            working: alertBusy
          )

          if !alerts.isEmpty {
            Divider().overlay(CalovanColors.borderSubtle)
            Text("Saved for \(symbol)")
              .font(CalovanTypography.labelMedium)
              .foregroundStyle(CalovanColors.textSecondary)

            ForEach(alerts, id: \.id) { alert in
              AlertRowItemView(
                alert: alert,
                showSymbol: false,
                onDelete: { onDeleteAlert(alert.id) }
              )
            }
          }

          if !otherActiveAlerts.isEmpty {
            Divider().overlay(CalovanColors.borderSubtle)
            Text("Active on other markets")
              .font(CalovanTypography.labelMedium)
              .foregroundStyle(CalovanColors.textSecondary)

            ForEach(otherActiveAlerts, id: \.id) { alert in
              AlertRowItemView(
                alert: alert,
                showSymbol: true,
                onDelete: { onDeleteAlert(alert.id) }
              )
            }
          }
        }
      }
    }
    .onAppear {
      baselineCreatedSeq = alertCreatedSeq
      notifyRoom = inLiveRoom
      let initial = initialPrice ?? markPrice
      priceInput = TradePresentationKt.formatEditablePriceInput(
        price: initial, decimals: priceDecimals)
    }
    .onChange(of: alertCreatedSeq) { _, nextSeq in
      if nextSeq > baselineCreatedSeq {
        onDismiss()
      }
    }
  }

  private func requestNotificationAuthorization() {
    UNUserNotificationCenter.current().requestAuthorization(options: [.alert, .sound, .badge]) {
      _, _ in
    }
  }

  private func sanitizedDecimalInput(_ raw: String) -> String {
    var sawDot = false
    return raw.reduce(into: "") { acc, ch in
      if ch.isNumber {
        acc.append(ch)
      } else if ch == ".", !sawDot {
        sawDot = true
        acc.append(ch)
      }
    }
  }
}

private struct AlertRowItemView: View {
  let alert: PriceAlertEntity
  let showSymbol: Bool
  let onDelete: () -> Void

  var body: some View {
    let isAbove = alert.direction.caseInsensitiveCompare("ABOVE") == .orderedSame
    let statusLabel: String = {
      if !alert.enabled, let triggered = alert.triggeredAtMs?.int64Value {
        let nowMs = Int64(Date().timeIntervalSince1970 * 1000)
        return "Triggered \(TimeFormattingKt.formatRelativeTime(unixMs: triggered, nowMs: nowMs))"
      }
      if !alert.enabled { return "Paused" }
      if alert.notifyRoom { return "Active · notifies room" }
      return "Active"
    }()
    let titlePrefix = showSymbol ? "\(alert.symbol) · " : ""

    HStack(spacing: 10) {
      Text(isAbove ? "Above" : "Below")
        .font(CalovanTypography.labelSmall)
        .foregroundStyle(alert.enabled ? CalovanColors.indicatorOrange : CalovanColors.textTertiary)
        .padding(.horizontal, 8)
        .padding(.vertical, 3)
        .background(CalovanColors.elevated)
        .clipShape(Capsule())
        .overlay(
          Capsule().stroke(
            alert.enabled ? CalovanColors.indicatorOrange.opacity(0.55) : CalovanColors.borderSubtle,
            lineWidth: 1
          )
        )

      VStack(alignment: .leading, spacing: 2) {
        Text("\(titlePrefix)\(MarketsRepositoryKt.formatPrice(value: alert.targetPrice))")
          .font(CalovanTypography.bodyMedium)
          .monospacedDigit()
          .foregroundStyle(alert.enabled ? CalovanColors.textPrimary : CalovanColors.textSecondary)
        Text(statusLabel)
          .font(CalovanTypography.labelSmall)
          .foregroundStyle(CalovanColors.textTertiary)
      }

      Spacer()

      Button(action: onDelete) {
        Image(systemName: "xmark")
          .font(.system(size: 13, weight: .semibold))
          .foregroundStyle(CalovanColors.textSecondary)
          .frame(width: 36, height: 36)
          .contentShape(Rectangle())
      }
      .buttonStyle(.calovanPress)
      .accessibilityLabel("Delete alert")
    }
    .padding(.vertical, 4)
  }
}
