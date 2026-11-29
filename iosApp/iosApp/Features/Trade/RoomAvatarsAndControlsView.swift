import SharedLogic
import SwiftUI

struct RoomLiveDotView: View {
  let connected: Bool

  @Environment(\.accessibilityReduceMotion) private var reduceMotion
  @State private var pulsing = false

  var body: some View {
    ZStack {
      if connected && !reduceMotion {
        Circle()
          .fill(FlareColors.positive.opacity(pulsing ? 0.0 : 0.42))
          .frame(width: 7, height: 7)
          .scaleEffect(pulsing ? 1.85 : 1.0)
          .animation(
            .easeOut(duration: 1.5).repeatForever(autoreverses: false),
            value: pulsing
          )
      }

      Circle()
        .fill(connected ? FlareColors.positive : FlareColors.textTertiary.opacity(0.45))
        .frame(width: 7, height: 7)
    }
    .frame(width: 12, height: 12)
    .onAppear {
      pulsing = connected && !reduceMotion
    }
    .onChange(of: connected) { _, newValue in
      pulsing = newValue && !reduceMotion
    }
    .accessibilityLabel(connected ? "Live room active" : "Room reconnecting")
  }
}

struct RoomAvatarView: View {
  let participant: RoomParticipant
  var size: CGFloat = 28
  var ringColor: Color = FlareColors.canvas
  var speaking: Bool = false

  var body: some View {
    let palette = RoomIdenticon.palette(seed: participant.avatarSeed)
    let pattern = RoomIdenticon.bits(seed: participant.avatarSeed)
    let effectiveRing = speaking ? FlareColors.positive : ringColor

    ZStack {
      Canvas { context, canvasSize in
        let w = canvasSize.width
        let h = canvasSize.height
        let circle = Path(ellipseIn: CGRect(x: 0, y: 0, width: w, height: h))
        context.fill(circle, with: .color(palette.disc))
        context.stroke(circle, with: .color(palette.border), lineWidth: 0.75)

        let inset = w * 0.22
        let gridSpan = w - inset * 2
        let gap = gridSpan * 0.06
        let cell = (gridSpan - gap * 4) / 5
        let corner = cell * 0.35

        for row in 0..<5 {
          for col in 0..<5 {
            let mirroredCol = col < 3 ? col : (4 - col)
            let bitIndex = row * 3 + mirroredCol
            if ((pattern >> bitIndex) & 1) == 1 {
              let useSoft = (row == 2 && mirroredCol == 2) || (bitIndex % 4 == 0)
              let rect = CGRect(
                x: inset + CGFloat(col) * (cell + gap),
                y: inset + CGFloat(row) * (cell + gap),
                width: cell,
                height: cell
              )
              context.fill(
                Path(roundedRect: rect, cornerRadius: corner),
                with: .color(useSoft ? palette.softAccent : palette.accent)
              )
            }
          }
        }
      }
      .clipShape(Circle())

      if let urlString = participant.avatarUrl,
        !urlString.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty,
        let url = URL(string: urlString)
      {
        AsyncImage(url: url) { phase in
          if case .success(let image) = phase {
            image
              .resizable()
              .scaledToFill()
          }
        }
        .clipShape(Circle())
      }
    }
    .padding(1.5)
    .background(effectiveRing)
    .clipShape(Circle())
    .overlay {
      if speaking {
        Circle().stroke(FlareColors.positive, lineWidth: 1.5)
      }
    }
    .frame(width: size, height: size)
  }
}

struct RoomAvatarStackView: View {
  let participants: [RoomParticipant]
  var activeSpeakerId: String? = nil

  var body: some View {
    if !participants.isEmpty {
      let visible = Array(
        participants.prefix(Int(TradeRoomState.companion.MAX_VISIBLE_ROOM_AVATARS)))
      let overflow = max(0, participants.count - visible.count)
      let label =
        overflow > 0
        ? "\(participants.count) people in room (\(overflow) more)"
        : "\(participants.count) \(participants.count == 1 ? "person" : "people") in room"

      HStack(spacing: -6) {
        ForEach(visible, id: \.id) { participant in
          RoomAvatarView(
            participant: participant,
            size: 22,
            ringColor: FlareColors.canvas,
            speaking: activeSpeakerId != nil && participant.id == activeSpeakerId
          )
        }
        if overflow > 0 {
          Text("+\(overflow)")
            .font(.system(size: 10, weight: .medium))
            .foregroundStyle(FlareColors.textSecondary)
            .padding(.horizontal, 6)
            .frame(height: 22)
            .background(FlareColors.elevated)
            .clipShape(Capsule())
            .overlay(Capsule().stroke(FlareColors.borderSubtle, lineWidth: 1))
            .padding(1)
            .background(FlareColors.canvas)
            .clipShape(Capsule())
        }
      }
      .accessibilityElement(children: .combine)
      .accessibilityLabel(label)
    }
  }
}

struct CompactMicButtonView: View {
  let muted: Bool
  let action: () -> Void

  var body: some View {
    Button {
      FlareHaptics.impact(.light)
      action()
    } label: {
      Image(systemName: muted ? "mic.slash.fill" : "mic.fill")
        .font(.system(size: 15, weight: .semibold))
        .foregroundStyle(muted ? FlareColors.textPrimary : .black)
        .frame(width: 36, height: 36)
        .background(muted ? FlareColors.elevated : FlareColors.positive)
        .clipShape(Circle())
        .overlay {
          if muted {
            Circle().stroke(FlareColors.borderDefault, lineWidth: 1)
          }
        }
        .animation(.easeOut(duration: 0.16), value: muted)
    }
    .buttonStyle(.flarePress)
    .frame(minWidth: 44, minHeight: 44)
    .accessibilityLabel(muted ? "Unmute microphone" : "Mute microphone")
  }
}

struct CutoutPillShape: Shape {
  let geometry: CutoutPillGeometry

  func path(in rect: CGRect) -> Path {
    let w = rect.width
    let h = rect.height
    let r = h / 2
    let f = min(CGFloat(geometry.filletRadiusPx), max(0.5, r - 0.5))
    let fxLocal = max(f, CGFloat(geometry.filletCenterX - geometry.rightOriginX))
    let cxLocal = CGFloat(geometry.radiusPx - geometry.rightOriginX)
    let rCut = CGFloat(geometry.cutoutRadiusPx)
    let alpha = Double(geometry.alphaDeg)

    var path = Path()
    path.move(to: CGPoint(x: fxLocal, y: 0))
    path.addArc(
      center: CGPoint(x: fxLocal, y: f),
      radius: f,
      startAngle: .degrees(270),
      endAngle: .degrees(180 - alpha),
      clockwise: true
    )
    path.addArc(
      center: CGPoint(x: cxLocal, y: r),
      radius: rCut,
      startAngle: .degrees(-alpha),
      endAngle: .degrees(alpha),
      clockwise: false
    )
    path.addArc(
      center: CGPoint(x: fxLocal, y: h - f),
      radius: f,
      startAngle: .degrees(180 + alpha),
      endAngle: .degrees(90),
      clockwise: true
    )
    path.addLine(to: CGPoint(x: max(fxLocal, w - r), y: h))
    path.addArc(
      center: CGPoint(x: max(0, w - r), y: r),
      radius: r,
      startAngle: .degrees(90),
      endAngle: .degrees(-90),
      clockwise: true
    )
    path.closeSubpath()
    return path
  }
}

struct RoomTradeCompoundButtonView: View {
  let text: String
  let micMuted: Bool
  let onToggleMic: () -> Void
  let onTradeClick: () -> Void
  var enabled: Bool = true
  var working: Bool = false

  private let buttonHeight: CGFloat = 52
  private let gap: CGFloat = 5
  private let fillet: CGFloat = 4

  var body: some View {
    let geometry = RoomDrawingGeometryKt.computeCutoutPillGeometry(
      heightPx: Float(buttonHeight),
      gapPx: Float(gap),
      filletPx: Float(fillet)
    )
    let cutoutShape = CutoutPillShape(geometry: geometry)
    let originX = CGFloat(geometry.rightOriginX)
    let notchDepth = CGFloat(geometry.notchDepthPx)
    let tradeFill: Color = (working || enabled) ? FlareColors.positive : FlareColors.surface
    let tradeText: Color = (working || enabled) ? .black : FlareColors.textDisabled

    ZStack(alignment: .leading) {
      Button {
        FlareHaptics.impact(.light)
        onToggleMic()
      } label: {
        Image(systemName: micMuted ? "mic.slash.fill" : "mic.fill")
          .font(.system(size: 19, weight: .semibold))
          .foregroundStyle(micMuted ? FlareColors.textPrimary : .black)
          .frame(width: buttonHeight, height: buttonHeight)
          .background(micMuted ? FlareColors.elevated : FlareColors.positive)
          .clipShape(Circle())
          .overlay {
            if micMuted {
              Circle().stroke(FlareColors.borderDefault, lineWidth: 1)
            }
          }
          .animation(.easeOut(duration: 0.16), value: micMuted)
      }
      .buttonStyle(.flarePress)
      .accessibilityLabel(micMuted ? "Unmute microphone" : "Mute microphone")

      Button(action: onTradeClick) {
        Text(text)
          .font(FlareTypography.labelLarge)
          .foregroundStyle(tradeText)
          .lineLimit(1)
          .padding(.leading, notchDepth + 8)
          .padding(.trailing, 8)
          .frame(maxWidth: .infinity, minHeight: buttonHeight, maxHeight: buttonHeight)
          .background(tradeFill)
          .clipShape(cutoutShape)
          .contentShape(cutoutShape)
          .flareShimmer(active: working)
      }
      .buttonStyle(.flarePress)
      .disabled(!enabled || working)
      .padding(.leading, originX)
    }
    .frame(maxWidth: .infinity)
    .frame(height: buttonHeight)
  }
}

private enum RoomIdenticon {
  struct Palette {
    let disc: Color
    let border: Color
    let accent: Color
    let softAccent: Color
  }

  private static let disc = Color(hex: 0x151715)
  private static let border = Color(hex: 0x2C2E2C)
  private static let accents: [Color] = [
    FlareColors.positive,
    FlareColors.indicatorCyan,
    FlareColors.negative,
    FlareColors.warning,
    Color(hex: 0xB39DFF),
    Color(hex: 0x7BE8B4),
  ]

  static func palette(seed: Int32) -> Palette {
    let masked = Int(seed & 0x7FFF_FFFF)
    let accent = accents[masked % accents.count]
    return Palette(
      disc: disc,
      border: border,
      accent: accent,
      softAccent: accent.opacity(0.48)
    )
  }

  static func bits(seed: Int32) -> Int32 {
    var h = seed &* -0x61c8_8647
    h ^= Int32(bitPattern: UInt32(bitPattern: h) >> 16)
    h = h &* -0x7a14_3595
    h ^= Int32(bitPattern: UInt32(bitPattern: h) >> 13)
    var mask = h & 0x7FFF
    if mask.nonzeroBitCount < 6 {
      mask |= 0x2AD5
    }
    return mask
  }
}
