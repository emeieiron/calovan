import SharedLogic
import SwiftUI

struct AutoLimitsSheetView: View {
  let config: StrategiesAutoRunConfig
  let symbol: String
  let active: Bool
  let onSave: (StrategiesAutoRunConfig) -> Void
  let onDismiss: () -> Void

  @State private var orderSize: String = ""
  @State private var maxPosition: String = ""
  @State private var maxNotional: String = ""
  @State private var maxOrders: String = ""
  @State private var duration: String = ""
  @State private var cooldown: String = ""
  @State private var slippage: String = ""
  @State private var leverage: String = ""
  @State private var minConfidence: String = ""

  private var candidateConfig: StrategiesAutoRunConfig? {
    guard let orders = Int32(maxOrders.trimmingCharacters(in: .whitespacesAndNewlines)),
      let mins = Int32(duration.trimmingCharacters(in: .whitespacesAndNewlines)),
      let cd = Int32(cooldown.trimmingCharacters(in: .whitespacesAndNewlines)),
      let slip = Int32(slippage.trimmingCharacters(in: .whitespacesAndNewlines)),
      let lev = Int32(leverage.trimmingCharacters(in: .whitespacesAndNewlines)),
      let conf = Double(minConfidence.trimmingCharacters(in: .whitespacesAndNewlines))
    else {
      return nil
    }
    return AutoTradingPresentationKt.createAutoRunConfig(
      strategy: config.strategy,
      mode: config.mode,
      orderSize: orderSize.trimmingCharacters(in: .whitespacesAndNewlines),
      maxPositionSize: maxPosition.trimmingCharacters(in: .whitespacesAndNewlines),
      maxTotalNotional: maxNotional.trimmingCharacters(in: .whitespacesAndNewlines),
      maxOrders: orders,
      durationMinutes: mins,
      cooldownSeconds: cd,
      slippageBps: slip,
      leverage: config.mode == .simulation ? 1 : lev,
      minConfidence: conf
    )
  }

  private var validationError: String? {
    guard let candidate = candidateConfig else {
      return "Enter valid numbers for all run limits."
    }
    return AutoTradingPresentationKt.validateAutoRunConfig(config: candidate)
  }

  var body: some View {
    let isRealMode = config.mode == .real

    CalovanSheetContainer(title: "Run limits") {
      ScrollView(showsIndicators: false) {
        VStack(alignment: .leading, spacing: CalovanSpacing.md) {
          if active {
            ActionNoticeView(
              message: "Pause the active run before modifying limits.",
              tone: .info
            )
          }

          limitField(
            title: "Order size (\(symbol))",
            text: $orderSize,
            keyboard: .decimalPad,
            enabled: !active
          )
          limitField(
            title: "Max position size (\(symbol))",
            text: $maxPosition,
            keyboard: .decimalPad,
            enabled: !active
          )
          limitField(
            title: "Max total notional (USDC)",
            text: $maxNotional,
            keyboard: .decimalPad,
            enabled: !active
          )
          limitField(
            title: "Max orders (1–10000)",
            text: $maxOrders,
            keyboard: .numberPad,
            enabled: !active
          )
          limitField(
            title: "Duration in minutes (1–1440)",
            text: $duration,
            keyboard: .numberPad,
            enabled: !active
          )
          limitField(
            title: "Cooldown in seconds (0–3600)",
            text: $cooldown,
            keyboard: .numberPad,
            enabled: !active
          )
          limitField(
            title: "Slippage in bps (0–1000)",
            text: $slippage,
            keyboard: .numberPad,
            enabled: !active
          )
          limitField(
            title: isRealMode ? "Leverage (1–100x)" : "Leverage (Simulation fixed at 1x)",
            text: $leverage,
            keyboard: .numberPad,
            enabled: !active && isRealMode
          )
          limitField(
            title: "Min Jev confidence (0.0–1.0)",
            text: $minConfidence,
            keyboard: .decimalPad,
            enabled: !active
          )

          if let validationError {
            ActionNoticeView(message: validationError, tone: .alert)
          }

          CalovanButton(
            text: "Save limits",
            action: {
              if let candidateConfig {
                onSave(candidateConfig)
                onDismiss()
              }
            },
            enabled: !active && candidateConfig != nil && validationError == nil
          )
          .padding(.top, CalovanSpacing.xs)

          CalovanButton(text: "Cancel", action: onDismiss, style: .outline)
        }
      }
    }
    .onAppear(perform: syncFromConfig)
    .onChange(of: config) { _, _ in syncFromConfig() }
  }

  private func limitField(
    title: String,
    text: Binding<String>,
    keyboard: UIKeyboardType,
    enabled: Bool
  ) -> some View {
    CalovanTextField(
      text: text,
      label: title,
      enabled: enabled,
      keyboardType: keyboard
    )
  }

  private func syncFromConfig() {
    orderSize = config.orderSize
    maxPosition = config.maxPositionSize
    maxNotional = config.maxTotalNotional
    maxOrders = String(config.maxOrders)
    duration = String(config.durationMinutes)
    cooldown = String(config.cooldownSeconds)
    slippage = String(config.slippageBps)
    leverage = config.mode == .simulation ? "1" : String(config.leverage)
    minConfidence = String(config.minConfidence)
  }
}
