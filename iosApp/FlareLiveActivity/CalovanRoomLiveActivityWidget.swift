import ActivityKit
import AppIntents
import SwiftUI
import WidgetKit

struct CalovanRoomLiveActivityWidget: Widget {
  var body: some WidgetConfiguration {
    ActivityConfiguration(for: FlareRoomActivityAttributes.self) { context in
      CalovanRoomLockScreenAdaptiveView(context: context)
        .activityBackgroundTint(LivePalette.canvas)
        .activitySystemActionForegroundColor(LivePalette.positive)
        .widgetURL(context.attributes.deepLinkURL(marketId: context.state.marketId))
    } dynamicIsland: { context in
      DynamicIsland {
        DynamicIslandExpandedRegion(.leading) {
          HStack(spacing: 7) {
            LiveStatusDot(connected: context.state.connected, size: 7)
            VStack(alignment: .leading, spacing: 1) {
              Text(context.state.marketSymbol)
                .font(.system(size: 16, weight: .semibold))
                .foregroundStyle(LivePalette.textPrimary)
                .lineLimit(1)
              Text(context.attributes.venueName)
                .font(.system(size: 11, weight: .medium))
                .foregroundStyle(LivePalette.textTertiary)
                .lineLimit(1)
            }
          }
          .padding(.leading, 4)
        }

        DynamicIslandExpandedRegion(.trailing) {
          VStack(alignment: .trailing, spacing: 1) {
            if !context.state.markPriceText.isEmpty {
              Text(context.state.markPriceText)
                .font(.system(size: 15, weight: .semibold).monospacedDigit())
                .foregroundStyle(LivePalette.textPrimary)
                .contentTransition(.numericText())
                .lineLimit(1)
            } else {
              Text(context.attributes.roomId)
                .font(.system(size: 13, weight: .semibold).monospaced())
                .foregroundStyle(LivePalette.textSecondary)
                .lineLimit(1)
            }
            if let change = context.state.changePercent24h {
              Text(CalovanRoomActivityFormatter.deltaBadge(change))
                .font(.system(size: 11, weight: .medium).monospacedDigit())
                .foregroundStyle(change >= 0 ? LivePalette.positive : LivePalette.negative)
                .lineLimit(1)
            }
          }
          .padding(.trailing, 4)
        }

        DynamicIslandExpandedRegion(.bottom) {
          VStack(spacing: 8) {
            if let callout = context.state.calloutHeadline, !callout.isEmpty {
              LiveCalloutStrip(
                headline: callout,
                isPositive: context.state.calloutIsPositive,
                positionLabel: context.state.selfPositionLabel,
                positionRoe: context.state.selfPositionRoePercent
              )
            } else if let posLabel = context.state.selfPositionLabel {
              LivePositionStrip(
                label: posLabel,
                roePercent: context.state.selfPositionRoePercent
              )
            }

            HStack(spacing: 10) {
              if !context.state.avatarSeeds.isEmpty {
                LiveAvatarStack(
                  seeds: context.state.avatarSeeds,
                  activeSpeakerSeed: context.state.activeSpeakerSeed,
                  size: 20
                )
              }

              LiveVoicePresenceLine(
                state: context.state,
                startedAt: context.attributes.startedAt,
                compact: true
              )

              Spacer(minLength: 4)

              LiveActionControls(micMuted: context.state.micMuted, buttonSize: 32)
            }
            .padding(.horizontal, 4)
          }
          .padding(.top, 2)
        }
      } compactLeading: {
        HStack(spacing: 5) {
          LiveStatusDot(connected: context.state.connected, size: 6)
          Text(context.state.marketSymbol)
            .font(.system(size: 13, weight: .semibold))
            .foregroundStyle(LivePalette.textPrimary)
            .lineLimit(1)
          if context.state.activeSpeakerName != nil || !context.state.micMuted {
            Image(systemName: "waveform")
              .font(.system(size: 10, weight: .bold))
              .foregroundStyle(LivePalette.positive)
          }
        }
        .padding(.leading, 2)
      } compactTrailing: {
        CompactTrailingView(state: context.state)
          .padding(.trailing, 2)
      } minimal: {
        ZStack {
          if !context.state.micMuted && context.state.connected {
            Image(systemName: "waveform")
              .font(.system(size: 12, weight: .bold))
              .foregroundStyle(LivePalette.positive)
          } else {
            CalovanMiniMark(
              color: context.state.connected ? LivePalette.positive : LivePalette.warning
            )
            .frame(width: 15, height: 15)
          }
        }
      }
      .keylineTint(context.state.connected ? LivePalette.positive : LivePalette.warning)
      .widgetURL(context.attributes.deepLinkURL(marketId: context.state.marketId))
    }
    .supplementalActivityFamilies([.small])
  }
}

// MARK: - Lock Screen & Supplemental Small (Watch Smart Stack)

private struct CalovanRoomLockScreenAdaptiveView: View {
  @Environment(\.activityFamily) private var activityFamily
  let context: ActivityViewContext<FlareRoomActivityAttributes>

  var body: some View {
    if activityFamily == .small {
      CalovanRoomSmallFamilyView(context: context)
    } else {
      CalovanRoomLockScreenBannerView(context: context)
    }
  }
}

private struct CalovanRoomSmallFamilyView: View {
  let context: ActivityViewContext<FlareRoomActivityAttributes>

  var body: some View {
    VStack(alignment: .leading, spacing: 6) {
      HStack(spacing: 5) {
        LiveStatusDot(connected: context.state.connected, size: 6)
        Text("\(context.state.marketSymbol) Room")
          .font(.system(size: 13, weight: .semibold))
          .foregroundStyle(LivePalette.textPrimary)
          .lineLimit(1)
        Spacer(minLength: 4)
        if !context.state.compactPriceText.isEmpty {
          Text(context.state.compactPriceText)
            .font(.system(size: 12, weight: .semibold).monospacedDigit())
            .foregroundStyle(LivePalette.textPrimary)
            .lineLimit(1)
        }
      }

      HStack(spacing: 6) {
        if let speaker = context.state.activeSpeakerName {
          Image(systemName: "waveform")
            .font(.system(size: 10, weight: .bold))
            .foregroundStyle(LivePalette.positive)
          Text(speaker)
            .font(.system(size: 11, weight: .medium))
            .foregroundStyle(LivePalette.positive)
            .lineLimit(1)
        } else {
          Text("\(context.state.participantCount) live")
            .font(.system(size: 11, weight: .medium))
            .foregroundStyle(LivePalette.textSecondary)
        }
        Spacer(minLength: 4)
        Text(context.attributes.startedAt, style: .timer)
          .font(.system(size: 11, weight: .medium).monospacedDigit())
          .foregroundStyle(LivePalette.textTertiary)
          .multilineTextAlignment(.trailing)
      }
    }
    .padding(.horizontal, 12)
    .padding(.vertical, 10)
  }
}

private struct CalovanRoomLockScreenBannerView: View {
  let context: ActivityViewContext<FlareRoomActivityAttributes>

  var body: some View {
    let state = context.state
    let attrs = context.attributes

    VStack(alignment: .leading, spacing: 11) {
      // Top row: Brand mark + room identity vs live mark price & 24h delta.
      HStack(alignment: .center, spacing: 8) {
        CalovanMiniMark(color: state.connected ? LivePalette.positive : LivePalette.warning)
          .frame(width: 17, height: 17)

        VStack(alignment: .leading, spacing: 2) {
          HStack(spacing: 6) {
            LiveStatusDot(connected: state.connected, size: 6)
            Text("\(state.marketSymbol) Room")
              .font(.system(size: 15, weight: .semibold))
              .foregroundStyle(LivePalette.textPrimary)
              .lineLimit(1)
            Text(attrs.venueName)
              .font(.system(size: 10, weight: .semibold))
              .foregroundStyle(LivePalette.textSecondary)
              .padding(.horizontal, 6)
              .padding(.vertical, 2)
              .background(LivePalette.elevated, in: Capsule())
              .overlay(Capsule().stroke(LivePalette.borderSubtle, lineWidth: 0.75))
          }
          Text(state.connected ? "Live · \(attrs.roomId)" : "Reconnecting · \(attrs.roomId)")
            .font(.system(size: 11, weight: .medium).monospaced())
            .foregroundStyle(state.connected ? LivePalette.textTertiary : LivePalette.warning)
            .lineLimit(1)
        }

        Spacer(minLength: 8)

        VStack(alignment: .trailing, spacing: 2) {
          if !state.markPriceText.isEmpty {
            Text(state.markPriceText)
              .font(.system(size: 16, weight: .semibold).monospacedDigit())
              .foregroundStyle(LivePalette.textPrimary)
              .contentTransition(.numericText())
              .lineLimit(1)
          }
          if let change = state.changePercent24h {
            Text(CalovanRoomActivityFormatter.deltaBadge(change))
              .font(.system(size: 11, weight: .semibold).monospacedDigit())
              .foregroundStyle(change >= 0 ? LivePalette.positive : LivePalette.negative)
              .lineLimit(1)
          }
        }
      }

      // Middle contextual strip: live trade callout / price alert or synced open position ROE.
      if let callout = state.calloutHeadline, !callout.isEmpty {
        LiveCalloutStrip(
          headline: callout,
          isPositive: state.calloutIsPositive,
          positionLabel: state.selfPositionLabel,
          positionRoe: state.selfPositionRoePercent
        )
      } else if let posLabel = state.selfPositionLabel {
        LivePositionStrip(label: posLabel, roePercent: state.selfPositionRoePercent)
      }

      // Bottom row: participant avatars, active speaker / duration, and interactive voice controls.
      HStack(spacing: 10) {
        if !state.avatarSeeds.isEmpty {
          LiveAvatarStack(
            seeds: state.avatarSeeds,
            activeSpeakerSeed: state.activeSpeakerSeed,
            size: 22
          )
        }

        LiveVoicePresenceLine(state: state, startedAt: attrs.startedAt, compact: false)

        Spacer(minLength: 6)

        LiveActionControls(micMuted: state.micMuted, buttonSize: 34)
      }
    }
    .padding(.horizontal, 16)
    .padding(.vertical, 14)
  }
}

// MARK: - Compact Trailing & Shared Subviews

private struct CompactTrailingView: View {
  let state: FlareRoomActivityAttributes.ContentState

  var body: some View {
    if let roe = state.selfPositionRoePercent {
      Text(CalovanRoomActivityFormatter.signedPercent(roe, compact: true))
        .font(.system(size: 13, weight: .semibold).monospacedDigit())
        .foregroundStyle(roe >= 0 ? LivePalette.positive : LivePalette.negative)
        .contentTransition(.numericText())
        .lineLimit(1)
    } else if !state.compactPriceText.isEmpty {
      let tint: Color =
        if let change = state.changePercent24h {
          change >= 0 ? LivePalette.positive : LivePalette.negative
        } else {
          LivePalette.textPrimary
        }
      Text(state.compactPriceText)
        .font(.system(size: 13, weight: .semibold).monospacedDigit())
        .foregroundStyle(tint)
        .contentTransition(.numericText())
        .lineLimit(1)
    } else {
      HStack(spacing: 3) {
        Image(systemName: "person.2.fill")
          .font(.system(size: 10, weight: .semibold))
          .foregroundStyle(LivePalette.textSecondary)
        Text("\(state.participantCount)")
          .font(.system(size: 12, weight: .semibold).monospacedDigit())
          .foregroundStyle(LivePalette.textPrimary)
      }
    }
  }
}

private struct LiveVoicePresenceLine: View {
  let state: FlareRoomActivityAttributes.ContentState
  let startedAt: Date
  let compact: Bool

  var body: some View {
    HStack(spacing: 5) {
      if let speaker = state.activeSpeakerName {
        Image(systemName: "waveform")
          .font(.system(size: 11, weight: .bold))
          .foregroundStyle(LivePalette.positive)
        Text(state.activeSpeakerIsSelf ? "You’re speaking" : "\(speaker) speaking")
          .font(.system(size: compact ? 12 : 12.5, weight: .semibold))
          .foregroundStyle(LivePalette.positive)
          .lineLimit(1)
      } else {
        Text("\(state.participantCount) live")
          .font(.system(size: compact ? 12 : 12.5, weight: .medium))
          .foregroundStyle(LivePalette.textSecondary)
          .lineLimit(1)
        if !compact {
          Text("·")
            .foregroundStyle(LivePalette.textTertiary)
          Text(state.micMuted ? "Listening" : "Mic live")
            .font(.system(size: 12, weight: .medium))
            .foregroundStyle(state.micMuted ? LivePalette.textTertiary : LivePalette.positive)
            .lineLimit(1)
        }
      }

      Text("·")
        .font(.system(size: 11, weight: .medium))
        .foregroundStyle(LivePalette.textTertiary)

      Text(startedAt, style: .timer)
        .font(.system(size: compact ? 11.5 : 12, weight: .medium).monospacedDigit())
        .foregroundStyle(LivePalette.textTertiary)
        .frame(maxWidth: 44, alignment: .leading)
        .lineLimit(1)
    }
  }
}

private struct LiveCalloutStrip: View {
  let headline: String
  let isPositive: Bool?
  let positionLabel: String?
  let positionRoe: Double?

  var body: some View {
    let dotColor: Color =
      switch isPositive {
      case true: LivePalette.positive
      case false: LivePalette.negative
      case nil: LivePalette.cyan
      }
    HStack(spacing: 7) {
      Circle()
        .fill(dotColor)
        .frame(width: 6, height: 6)
      Text(headline)
        .font(.system(size: 12, weight: .medium))
        .foregroundStyle(LivePalette.textPrimary)
        .lineLimit(1)
      Spacer(minLength: 4)
      if let positionLabel, let positionRoe {
        Text(
          "\(positionLabel) \(CalovanRoomActivityFormatter.signedPercent(positionRoe, compact: true))"
        )
        .font(.system(size: 11, weight: .semibold).monospacedDigit())
        .foregroundStyle(positionRoe >= 0 ? LivePalette.positive : LivePalette.negative)
        .lineLimit(1)
      }
    }
    .padding(.horizontal, 10)
    .padding(.vertical, 6)
    .background(LivePalette.elevated, in: RoundedRectangle(cornerRadius: 10, style: .continuous))
    .overlay(
      RoundedRectangle(cornerRadius: 10, style: .continuous)
        .stroke(LivePalette.borderSubtle, lineWidth: 0.75)
    )
  }
}

private struct LivePositionStrip: View {
  let label: String
  let roePercent: Double?

  var body: some View {
    let isLong = label.uppercased().hasPrefix("LONG")
    let badgeTint = isLong ? LivePalette.positive : LivePalette.negative
    let badgeBg = isLong ? LivePalette.positiveMuted : LivePalette.negativeMuted

    HStack(spacing: 8) {
      Text(label)
        .font(.system(size: 10.5, weight: .semibold).monospacedDigit())
        .foregroundStyle(badgeTint)
        .padding(.horizontal, 7)
        .padding(.vertical, 3)
        .background(badgeBg, in: Capsule())

      Text("Synced in room")
        .font(.system(size: 11.5, weight: .medium))
        .foregroundStyle(LivePalette.textSecondary)
        .lineLimit(1)

      Spacer(minLength: 4)

      if let roePercent {
        Text(CalovanRoomActivityFormatter.signedPercent(roePercent, compact: true))
          .font(.system(size: 13, weight: .semibold).monospacedDigit())
          .foregroundStyle(roePercent >= 0 ? LivePalette.positive : LivePalette.negative)
          .contentTransition(.numericText())
      }
    }
    .padding(.horizontal, 10)
    .padding(.vertical, 6)
    .background(LivePalette.elevated, in: RoundedRectangle(cornerRadius: 10, style: .continuous))
    .overlay(
      RoundedRectangle(cornerRadius: 10, style: .continuous)
        .stroke(LivePalette.borderSubtle, lineWidth: 0.75)
    )
  }
}

private struct LiveActionControls: View {
  let micMuted: Bool
  let buttonSize: CGFloat

  var body: some View {
    HStack(spacing: 8) {
      Button(intent: ToggleFlareRoomMicIntent()) {
        Image(systemName: micMuted ? "mic.slash.fill" : "mic.fill")
          .font(.system(size: buttonSize * 0.42, weight: .semibold))
          .foregroundStyle(micMuted ? LivePalette.textPrimary : Color.black)
          .frame(width: buttonSize, height: buttonSize)
          .background(micMuted ? LivePalette.elevated : LivePalette.positive, in: Circle())
          .overlay {
            if micMuted {
              Circle().stroke(LivePalette.borderDefault, lineWidth: 1)
            }
          }
      }
      .buttonStyle(.plain)
      .accessibilityLabel(micMuted ? "Unmute room microphone" : "Mute room microphone")

      Button(intent: LeaveFlareRoomIntent()) {
        Image(systemName: "xmark")
          .font(.system(size: buttonSize * 0.36, weight: .bold))
          .foregroundStyle(LivePalette.negative)
          .frame(width: buttonSize, height: buttonSize)
          .background(LivePalette.negativeMuted, in: Circle())
      }
      .buttonStyle(.plain)
      .accessibilityLabel("Leave trading room")
    }
  }
}

private struct LiveStatusDot: View {
  let connected: Bool
  let size: CGFloat

  var body: some View {
    Circle()
      .fill(connected ? LivePalette.positive : LivePalette.warning)
      .frame(width: size, height: size)
  }
}

private struct LiveAvatarStack: View {
  let seeds: [Int32]
  let activeSpeakerSeed: Int32?
  let size: CGFloat

  var body: some View {
    HStack(spacing: -6) {
      ForEach(Array(seeds.prefix(3).enumerated()), id: \.offset) { _, seed in
        LiveMiniIdenticon(
          seed: seed,
          speaking: activeSpeakerSeed == seed,
          size: size
        )
      }
    }
  }
}

private struct LiveMiniIdenticon: View {
  let seed: Int32
  let speaking: Bool
  let size: CGFloat

  private static let accents: [Color] = [
    LivePalette.positive,
    LivePalette.cyan,
    LivePalette.negative,
    LivePalette.warning,
    Color(red: 0xB3 / 255, green: 0x9D / 255, blue: 0xFF / 255),
    Color(red: 0x7B / 255, green: 0xE8 / 255, blue: 0xB4 / 255),
  ]

  var body: some View {
    let idx = CalovanRoomActivityFormatter.avatarAccentIndex(
      seed: seed, paletteSize: Self.accents.count)
    let accent = Self.accents[idx]
    let bits = CalovanRoomActivityFormatter.identiconBits(seed: seed)

    Canvas { context, canvasSize in
      let w = canvasSize.width
      let h = canvasSize.height
      let circle = Path(ellipseIn: CGRect(x: 0, y: 0, width: w, height: h))
      context.fill(
        circle, with: .color(Color(red: 0x15 / 255, green: 0x17 / 255, blue: 0x15 / 255)))

      let inset = w * 0.24
      let span = w - inset * 2
      let gap = span * 0.06
      let cell = (span - gap * 4) / 5
      let radius = cell * 0.35

      for row in 0..<5 {
        for col in 0..<5 {
          let mirrored = col < 3 ? col : (4 - col)
          let bitIndex = row * 3 + mirrored
          if ((bits >> bitIndex) & 1) == 1 {
            let soft = (row == 2 && mirrored == 2) || (bitIndex % 4 == 0)
            let rect = CGRect(
              x: inset + CGFloat(col) * (cell + gap),
              y: inset + CGFloat(row) * (cell + gap),
              width: cell,
              height: cell
            )
            context.fill(
              Path(roundedRect: rect, cornerRadius: radius),
              with: .color(soft ? accent.opacity(0.5) : accent)
            )
          }
        }
      }
    }
    .frame(width: size, height: size)
    .clipShape(Circle())
    .overlay(
      Circle().stroke(
        speaking ? LivePalette.positive : LivePalette.canvas,
        lineWidth: speaking ? 1.5 : 1.25
      )
    )
  }
}

/// Crisp vector rendering of the 3 slanted rounded-cap Flare bars.
private struct CalovanMiniMark: View {
  let color: Color

  var body: some View {
    Canvas { context, size in
      let stroke = size.width * 0.135
      for bar in 0...2 {
        var path = Path()
        path.move(
          to: CGPoint(
            x: size.width * (0.15 + CGFloat(bar) * 0.26),
            y: size.height * 0.84
          )
        )
        path.addLine(
          to: CGPoint(
            x: size.width * (0.39 + CGFloat(bar) * 0.26),
            y: size.height * (0.36 - CGFloat(bar) * 0.10)
          )
        )
        context.stroke(
          path,
          with: .color(color),
          style: StrokeStyle(lineWidth: stroke, lineCap: .round)
        )
      }
    }
  }
}

private enum LivePalette {
  static let canvas = Color(red: 0x0A / 255, green: 0x0A / 255, blue: 0x0A / 255)
  static let elevated = Color(red: 0x1A / 255, green: 0x1A / 255, blue: 0x1A / 255)
  static let borderSubtle = Color(red: 0x26 / 255, green: 0x26 / 255, blue: 0x26 / 255)
  static let borderDefault = Color(red: 0x36 / 255, green: 0x36 / 255, blue: 0x36 / 255)
  static let textPrimary = Color(red: 0xF5 / 255, green: 0xF5 / 255, blue: 0xF5 / 255)
  static let textSecondary = Color(red: 0xA3 / 255, green: 0xA3 / 255, blue: 0xA3 / 255)
  static let textTertiary = Color(red: 0x8B / 255, green: 0x8D / 255, blue: 0x89 / 255)
  static let positive = Color(red: 0xC4 / 255, green: 0xF5 / 255, blue: 0x64 / 255)
  static let positiveMuted = Color(red: 0x20 / 255, green: 0x2B / 255, blue: 0x14 / 255)
  static let negative = Color(red: 0xFF / 255, green: 0x76 / 255, blue: 0x6B / 255)
  static let negativeMuted = Color(red: 0x43 / 255, green: 0x14 / 255, blue: 0x09 / 255)
  static let warning = Color(red: 0xF5 / 255, green: 0xB7 / 255, blue: 0x00 / 255)
  static let cyan = Color(red: 0x64 / 255, green: 0xD9 / 255, blue: 0xE7 / 255)
}

// MARK: - SwiftUI Previews

#Preview("Lock Screen · Live Callout", as: .content, using: FlareRoomActivityAttributes.preview) {
  CalovanRoomLiveActivityWidget()
} contentStates: {
  FlareRoomActivityAttributes.ContentState.previewSpeaking
  FlareRoomActivityAttributes.ContentState.previewPosition
}

#Preview(
  "Dynamic Island · Expanded", as: .dynamicIsland(.expanded),
  using: FlareRoomActivityAttributes.preview
) {
  CalovanRoomLiveActivityWidget()
} contentStates: {
  FlareRoomActivityAttributes.ContentState.previewSpeaking
}

#Preview(
  "Dynamic Island · Compact", as: .dynamicIsland(.compact),
  using: FlareRoomActivityAttributes.preview
) {
  CalovanRoomLiveActivityWidget()
} contentStates: {
  FlareRoomActivityAttributes.ContentState.previewSpeaking
}

extension FlareRoomActivityAttributes {
  fileprivate static let preview = FlareRoomActivityAttributes(
    roomId: "XK7P2M",
    venueId: "decibel",
    venueName: "Decibel",
    startedAt: Date().addingTimeInterval(-252)
  )
}

extension FlareRoomActivityAttributes.ContentState {
  fileprivate static let previewSpeaking = FlareRoomActivityAttributes.ContentState(
    marketSymbol: "BTC",
    marketId: "perp:BTC",
    markPriceText: "$84,215.50",
    compactPriceText: "$84.2K",
    changePercent24h: 2.45,
    connected: true,
    participantCount: 4,
    activeSpeakerName: "Alex",
    activeSpeakerIsSelf: false,
    micMuted: false,
    voiceConnected: true,
    unmutedCount: 2,
    selfPositionLabel: "LONG 20×",
    selfPositionRoePercent: 14.2,
    calloutHeadline: "Alex · Long 10× @ $84.1K",
    calloutIsPositive: true,
    avatarSeeds: [101, 202, 303],
    activeSpeakerSeed: 202
  )

  fileprivate static let previewPosition = FlareRoomActivityAttributes.ContentState(
    marketSymbol: "SOL",
    marketId: "perp:SOL",
    markPriceText: "$148.92",
    compactPriceText: "$148.92",
    changePercent24h: -1.84,
    connected: true,
    participantCount: 3,
    activeSpeakerName: nil,
    activeSpeakerIsSelf: false,
    micMuted: true,
    voiceConnected: true,
    unmutedCount: 0,
    selfPositionLabel: "SHORT 10×",
    selfPositionRoePercent: 6.8,
    calloutHeadline: nil,
    calloutIsPositive: nil,
    avatarSeeds: [404, 505, 606],
    activeSpeakerSeed: nil
  )
}
