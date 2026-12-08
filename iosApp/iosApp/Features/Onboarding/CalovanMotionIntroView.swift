import SharedLogic
import SwiftUI

/// Native SwiftUI continuous 3-stroke Flare first-install motion intro powered by the shared
/// `IntroMotionEngine`.
///
/// Renders in a 16-bit half-float extended-linear Metal pipeline (`Canvas(colorMode: .extendedLinear)`):
/// 1. True GPU Gaussian-blurred linear-light atmospheric aurora (zero stop Mach-banding)
/// 2. Batched additive GPU optical bloom over C1 quadratic Bézier curves (zero concentric outline tubes)
/// 3. 1×1 physical Retina-pixel TPDF-IGN `.overlay` dithering (zero 8-bit OLED posterization,
///    preserving exact `#000000` pure black)
struct CalovanMotionIntroView: View {
  let onRevealComplete: () -> Void

  @Environment(\.accessibilityReduceMotion) private var reduceMotion
  @Environment(\.displayScale) private var displayScale
  @State private var startDate = Date()
  @State private var activeBeatId = 0
  @State private var revealing = false
  @State private var apertureFraction: CGFloat = 0
  @State private var finished = false

  private let beats = IntroMotionEngine.shared.beats

  var body: some View {
    if finished {
      EmptyView()
    } else {
      GeometryReader { geo in
        let size = geo.size
        let center = CGPoint(x: size.width * 0.5, y: size.height * 0.41)
        let maxRadius = hypot(size.width, size.height) * 1.15

        ZStack {
          if reduceMotion {
            reducedMotionContent
          } else {
            TimelineView(.animation(paused: false)) { timeline in
              let elapsedMs = max(0, timeline.date.timeIntervalSince(startDate) * 1000.0)
              let frame = IntroMotionEngine.shared.evaluateFrame(
                width: Float(size.width),
                height: Float(size.height),
                elapsedMs: elapsedMs
              )

              Canvas(opaque: true, colorMode: .extendedLinear, rendersAsynchronously: false) {
                ctx, canvasSize in
                renderFrame(frame, in: &ctx, size: canvasSize)
              }
              .onChange(of: Int(frame.beatIndex)) { _, newBeat in
                if newBeat != activeBeatId {
                  withAnimation(.timingCurve(0.22, 1, 0.36, 1, duration: 0.36)) {
                    activeBeatId = newBeat
                  }
                }
              }
              .onChange(of: frame.shouldRevealMarkets) { _, shouldReveal in
                if shouldReveal {
                  triggerReveal()
                }
              }
            }
          }

          // Ambient beat dots + minimal Skip + centered poetic beat caption
          VStack(spacing: 0) {
            HStack {
              HStack(spacing: 6) {
                ForEach(beats, id: \.id) { beat in
                  let isCurrent = Int(beat.id) == activeBeatId
                  Capsule()
                    .fill(dotColor(for: beat, isCurrent: isCurrent))
                    .frame(width: isCurrent ? 18 : 6, height: 6)
                    .animation(.timingCurve(0.22, 1, 0.36, 1, duration: 0.32), value: activeBeatId)
                }
              }
              Spacer()
              Button {
                triggerReveal()
              } label: {
                Text("Skip")
                  .font(CalovanTypography.labelMedium)
                  .foregroundStyle(Color.white.opacity(0.45))
                  .padding(.horizontal, 10)
                  .padding(.vertical, 6)
              }
              .buttonStyle(.plain)
              .accessibilityLabel("Skip intro")
            }
            .padding(.horizontal, 24)
            .padding(.top, max(geo.safeAreaInsets.top, 48) + 8)

            Spacer()

            VStack(spacing: 8) {
              Text(currentBeat.title)
                .font(CalovanTypography.headlineMedium)
                .tracking(-0.5)
                .foregroundStyle(CalovanColors.textPrimary)
                .multilineTextAlignment(.center)
                .id("title-\(currentBeat.id)")
                .transition(
                  .asymmetric(
                    insertion: .opacity
                      .combined(with: .offset(y: 8))
                      .animation(.timingCurve(0.22, 1, 0.36, 1, duration: 0.42).delay(0.08)),
                    removal: .opacity.animation(.easeOut(duration: 0.14))
                  )
                )

              Text(currentBeat.subtitle)
                .font(CalovanTypography.bodyMedium)
                .foregroundStyle(CalovanColors.textSecondary)
                .multilineTextAlignment(.center)
                .id("sub-\(currentBeat.id)")
                .transition(
                  .asymmetric(
                    insertion: .opacity
                      .combined(with: .offset(y: 6))
                      .animation(.timingCurve(0.22, 1, 0.36, 1, duration: 0.42).delay(0.10)),
                    removal: .opacity.animation(.easeOut(duration: 0.14))
                  )
                )
            }
            .padding(.horizontal, 32)
            .padding(.bottom, max(geo.safeAreaInsets.bottom, 24) + 54)
            .animation(.timingCurve(0.22, 1, 0.36, 1, duration: 0.42), value: activeBeatId)
          }
          .opacity(revealing ? 0 : 1)
          .animation(.easeOut(duration: 0.28), value: revealing)
        }
        .frame(width: size.width, height: size.height)
        .background(Color.black)
        .contentShape(Rectangle())
        .onTapGesture {
          triggerReveal()
        }
        .mask {
          InvertedCircleAperture(center: center, radius: apertureFraction * maxRadius)
            .fill(style: FillStyle(eoFill: true))
        }
      }
      .ignoresSafeArea()
      .onAppear {
        startDate = Date()
        if reduceMotion {
          Task { @MainActor in
            try? await Task.sleep(for: .seconds(1.8))
            triggerReveal()
          }
        }
      }
    }
  }

  private var reducedMotionContent: some View {
    ZStack {
      Color.black
      CalovanAfterglowView(strength: 0.9)
      CalovanMarkView(glow: { _ in 0.85 })
        .frame(width: 84, height: 84)
        .offset(y: -60)
    }
  }

  private func triggerReveal() {
    guard !revealing else { return }
    revealing = true
    CalovanHaptics.impact(.soft)
    withAnimation(.timingCurve(0.22, 1, 0.36, 1, duration: 0.92)) {
      apertureFraction = 1.0
    }
    Task { @MainActor in
      try? await Task.sleep(for: .milliseconds(940))
      finished = true
      onRevealComplete()
    }
  }

  private func renderFrame(_ frame: IntroMotionFrame, in ctx: inout GraphicsContext, size: CGSize) {
    // Pure obsidian OLED black base
    ctx.fill(Path(CGRect(origin: .zero, size: size)), with: .color(.black))

    // 1. Hardware GPU Gaussian-blurred linear-light atmospheric aurora (C-infinity smooth, zero
    //    gradient stop Mach bands, melts seamlessly into pure #000000 around edges & captions)
    var auraCtx = ctx
    auraCtx.blendMode = .plusLighter
    auraCtx.drawLayer { layer in
      layer.blendMode = .plusLighter
      layer.addFilter(.blur(radius: max(64, size.width * 0.19)))
      for aura in frame.auras where aura.alpha > 0.002 {
        let c = Color(rgb: aura.rgb)
        let center = CGPoint(x: CGFloat(aura.x), y: CGFloat(aura.y))
        let blobR = CGFloat(aura.radius) * 0.30
        let rect = CGRect(
          x: center.x - blobR, y: center.y - blobR, width: blobR * 2, height: blobR * 2)
        layer.fill(
          Path(ellipseIn: rect),
          with: .color(c.opacity(Double(aura.alpha) * 1.15))
        )
      }
    }

    // Pre-build smooth C1 quadratic Bézier paths once per stroke so bloom & core share exact geometry.
    struct PreparedStroke {
      let stroke: IntroStrokeFrame
      let path: Path
      let color: Color
      let width: CGFloat
      let alpha: Double
    }

    let prepared: [PreparedStroke] = frame.strokes.compactMap { stroke in
      let pts = stroke.points
      guard pts.count >= 2, stroke.alpha > 0.004 else { return nil }
      return PreparedStroke(
        stroke: stroke,
        path: smoothPath(from: pts),
        color: Color(rgb: stroke.rgb),
        width: CGFloat(stroke.width),
        alpha: Double(stroke.alpha)
      )
    }

    var additiveCtx = ctx
    additiveCtx.blendMode = .plusLighter

    // 2. Acoustic liquid voice ribbons (Beat 3): GPU-feathered translucent light glass
    for item in prepared where item.stroke.hasRibbonFill {
      let pts = item.stroke.points
      let ribbon = smoothRibbonPath(from: pts)
      let startPt = CGPoint(x: CGFloat(pts.first!.x), y: CGFloat(frame.centerY) - 36)
      let endPt = CGPoint(x: CGFloat(pts.last!.x), y: CGFloat(frame.centerY) + 36)
      let fillGrad = Gradient(stops: [
        .init(color: item.color.opacity(0.0), location: 0),
        .init(color: item.color.opacity(0.24 * item.alpha), location: 0.5),
        .init(color: item.color.opacity(0.0), location: 1),
      ])
      additiveCtx.drawLayer { layer in
        layer.addFilter(.blur(radius: 5.0))
        layer.fill(ribbon, with: .linearGradient(fillGrad, startPoint: startPt, endPoint: endPt))
      }
    }

    // 3. Wide atmospheric GPU Gaussian bloom (single batched additive pass — silky optical falloff)
    additiveCtx.drawLayer { layer in
      layer.blendMode = .plusLighter
      layer.addFilter(.blur(radius: 22))
      for item in prepared {
        layer.stroke(
          item.path,
          with: .color(item.color.opacity(0.42 * item.alpha)),
          style: StrokeStyle(lineWidth: item.width * 1.85, lineCap: .round, lineJoin: .round)
        )
      }
    }

    // 4. Tight optical plasma envelope (eliminates concentric tube-outline posterization completely)
    additiveCtx.drawLayer { layer in
      layer.blendMode = .plusLighter
      layer.addFilter(.blur(radius: 6.5))
      for item in prepared {
        layer.stroke(
          item.path,
          with: .color(item.color.opacity(0.58 * item.alpha)),
          style: StrokeStyle(lineWidth: item.width * 1.15, lineCap: .round, lineJoin: .round)
        )
      }
    }

    // 5. Crisp anti-aliased primary luminous spine + continuous optical hot-filament core
    for item in prepared {
      ctx.stroke(
        item.path,
        with: .color(item.color.opacity(item.alpha)),
        style: StrokeStyle(lineWidth: item.width, lineCap: .round, lineJoin: .round)
      )
      let filamentOpacity = max(0.32, Double(item.stroke.coreStrength)) * item.alpha
      additiveCtx.drawLayer { layer in
        layer.addFilter(.blur(radius: 1.0))
        layer.stroke(
          item.path,
          with: .color(Color.white.opacity(filamentOpacity * 0.72)),
          style: StrokeStyle(
            lineWidth: max(1.0, item.width * 0.34), lineCap: .round, lineJoin: .round)
        )
      }
    }

    // 6. Focal luminous orbs (chart tip spark + climax glider orb)
    if let tipOrb = frame.tipOrb {
      drawOrb(tipOrb, in: &ctx)
    }
    if let climaxOrb = frame.climaxOrb {
      drawOrb(climaxOrb, in: &ctx)
    }

    // 7. Climax shockwave echo rings with optical bloom
    if !frame.shockwaveRings.isEmpty {
      let lime = Color(red: 196.0 / 255.0, green: 245.0 / 255.0, blue: 100.0 / 255.0)
      let center = CGPoint(x: CGFloat(frame.centerX), y: CGFloat(frame.centerY))
      additiveCtx.drawLayer { layer in
        layer.addFilter(.blur(radius: 8))
        for ring in frame.shockwaveRings {
          let r = CGFloat(ring.radius)
          let rect = CGRect(x: center.x - r, y: center.y - r, width: r * 2, height: r * 2)
          layer.stroke(
            Path(ellipseIn: rect),
            with: .color(lime.opacity(Double(ring.alpha) * 0.65)),
            style: StrokeStyle(lineWidth: CGFloat(ring.strokeWidth) * 2.0)
          )
        }
      }
      for ring in frame.shockwaveRings {
        let r = CGFloat(ring.radius)
        let rect = CGRect(x: center.x - r, y: center.y - r, width: r * 2, height: r * 2)
        ctx.stroke(
          Path(ellipseIn: rect),
          with: .color(lime.opacity(Double(ring.alpha))),
          style: StrokeStyle(lineWidth: CGFloat(ring.strokeWidth))
        )
      }
    }

    // 8. Final 1×1 physical Retina-pixel TPDF dither in 16-bit extended linear space to
    //    mathematically break 8-bit OLED quantization bands while keeping pure #000000 black.
    CalovanDitherTexture.applyOverlayDither(
      in: &ctx,
      size: size,
      displayScale: displayScale,
      opacity: 0.045
    )
  }

  /// C1-continuous quadratic midpoint Bézier smoothing across sampled points.
  private func smoothPath(from pts: [IntroStrokePoint]) -> Path {
    var path = Path()
    guard pts.count >= 2 else { return path }
    let p0 = CGPoint(x: CGFloat(pts[0].x), y: CGFloat(pts[0].y))
    path.move(to: p0)
    if pts.count == 2 {
      path.addLine(to: CGPoint(x: CGFloat(pts[1].x), y: CGFloat(pts[1].y)))
      return path
    }
    for i in 1..<(pts.count - 1) {
      let curr = CGPoint(x: CGFloat(pts[i].x), y: CGFloat(pts[i].y))
      let next = CGPoint(x: CGFloat(pts[i + 1].x), y: CGFloat(pts[i + 1].y))
      let mid = CGPoint(x: (curr.x + next.x) * 0.5, y: (curr.y + next.y) * 0.5)
      path.addQuadCurve(to: mid, control: curr)
    }
    let last = CGPoint(x: CGFloat(pts[pts.count - 1].x), y: CGFloat(pts[pts.count - 1].y))
    path.addLine(to: last)
    return path
  }

  private func smoothRibbonPath(from pts: [IntroStrokePoint]) -> Path {
    var ribbon = Path()
    guard let first = pts.first else { return ribbon }
    ribbon.move(to: CGPoint(x: CGFloat(first.x), y: CGFloat(first.y - first.ribbonAmp * 0.35)))
    for i in 1..<(pts.count - 1) {
      let c = CGPoint(x: CGFloat(pts[i].x), y: CGFloat(pts[i].y - pts[i].ribbonAmp * 0.35))
      let n = CGPoint(
        x: CGFloat(pts[i + 1].x), y: CGFloat(pts[i + 1].y - pts[i + 1].ribbonAmp * 0.35))
      ribbon.addQuadCurve(to: CGPoint(x: (c.x + n.x) * 0.5, y: (c.y + n.y) * 0.5), control: c)
    }
    let last = pts[pts.count - 1]
    ribbon.addLine(to: CGPoint(x: CGFloat(last.x), y: CGFloat(last.y - last.ribbonAmp * 0.35)))
    ribbon.addLine(to: CGPoint(x: CGFloat(last.x), y: CGFloat(last.y + last.ribbonAmp * 0.95)))
    for i in stride(from: pts.count - 2, through: 1, by: -1) {
      let c = CGPoint(x: CGFloat(pts[i].x), y: CGFloat(pts[i].y + pts[i].ribbonAmp * 0.95))
      let n = CGPoint(
        x: CGFloat(pts[i - 1].x), y: CGFloat(pts[i - 1].y + pts[i - 1].ribbonAmp * 0.95))
      ribbon.addQuadCurve(to: CGPoint(x: (c.x + n.x) * 0.5, y: (c.y + n.y) * 0.5), control: c)
    }
    ribbon.addLine(to: CGPoint(x: CGFloat(first.x), y: CGFloat(first.y + first.ribbonAmp * 0.95)))
    ribbon.closeSubpath()
    return ribbon
  }

  private func drawOrb(_ orb: IntroOrb, in ctx: inout GraphicsContext) {
    let r = CGFloat(orb.radius)
    guard r > 0.5, orb.alpha > 0.01 else { return }
    let center = CGPoint(x: CGFloat(orb.x), y: CGFloat(orb.y))
    let color = Color(rgb: orb.rgb)
    let inner = Color(argbHex: orb.innerHex)
    let alpha = Double(orb.alpha)

    // Real GPU optical bloom halo around the luminous orb (smooth, band-free)
    var orbHaloCtx = ctx
    orbHaloCtx.blendMode = .plusLighter
    orbHaloCtx.drawLayer { layer in
      layer.addFilter(.blur(radius: max(12, r * 1.9)))
      let glowR = r * 1.45
      layer.fill(
        Path(
          ellipseIn: CGRect(
            x: center.x - glowR, y: center.y - glowR, width: glowR * 2, height: glowR * 2)),
        with: .color(color.opacity(0.68 * alpha))
      )
    }

    // Specular luminous sphere
    let coreGrad = Gradient(stops: [
      .init(color: .white.opacity(alpha), location: 0),
      .init(color: inner.opacity(alpha), location: 0.38),
      .init(color: color.opacity(0.92 * alpha), location: 0.85),
      .init(color: color.opacity(0.0), location: 1.0),
    ])
    let litCenter = CGPoint(x: center.x - r * 0.24, y: center.y - r * 0.24)
    ctx.fill(
      Path(ellipseIn: CGRect(x: center.x - r, y: center.y - r, width: r * 2, height: r * 2)),
      with: .radialGradient(coreGrad, center: litCenter, startRadius: 0, endRadius: r * 1.25)
    )
  }

  private var currentBeat: IntroBeat {
    beats.first(where: { Int($0.id) == activeBeatId }) ?? beats[0]
  }

  private func dotColor(for beat: IntroBeat, isCurrent: Bool) -> Color {
    if isCurrent {
      return Color(argbHex: beat.accentHex)
    } else if Int(beat.id) < activeBeatId {
      return Color.white.opacity(0.42)
    } else {
      return Color.white.opacity(0.16)
    }
  }
}

private struct InvertedCircleAperture: Shape {
  var center: CGPoint
  var radius: CGFloat

  var animatableData: CGFloat {
    get { radius }
    set { radius = newValue }
  }

  func path(in rect: CGRect) -> Path {
    var path = Path()
    path.addRect(rect)
    if radius > 0.5 {
      let circleRect = CGRect(
        x: center.x - radius,
        y: center.y - radius,
        width: radius * 2,
        height: radius * 2
      )
      path.addEllipse(in: circleRect)
    }
    return path
  }
}

extension Color {
  fileprivate init(rgb: IntroRgb) {
    self.init(
      red: Double(rgb.r) / 255.0,
      green: Double(rgb.g) / 255.0,
      blue: Double(rgb.b) / 255.0
    )
  }

  fileprivate init(argbHex: Int64) {
    let a = Double((argbHex >> 24) & 0xFF) / 255.0
    let r = Double((argbHex >> 16) & 0xFF) / 255.0
    let g = Double((argbHex >> 8) & 0xFF) / 255.0
    let b = Double(argbHex & 0xFF) / 255.0
    self.init(red: r, green: g, blue: b, opacity: a)
  }
}
