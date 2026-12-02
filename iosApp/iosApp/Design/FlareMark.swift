import Observation
import SwiftUI

enum FlareMarkMetrics {
  static let splashMarkSize: CGFloat = 72
  static let ignitionRest: Double = 0.5
  static let ignitionPeak: Double = 1.8
  private static let haloLayers = 14
  private static let haloSpread: CGFloat = 6
  private static let haloAlpha: Double = 0.03

  static func barStart(_ bar: Int, in size: CGSize) -> CGPoint {
    CGPoint(
      x: size.width * (0.15 + CGFloat(bar) * 0.26),
      y: size.height * 0.82
    )
  }

  static func barEnd(_ bar: Int, in size: CGSize) -> CGPoint {
    CGPoint(
      x: size.width * (0.39 + CGFloat(bar) * 0.26),
      y: size.height * (0.36 - CGFloat(bar) * 0.10)
    )
  }

  static func barStroke(in size: CGSize) -> CGFloat {
    size.width * 0.105
  }

  static func drawLitMark(
    in context: GraphicsContext,
    size: CGSize,
    barColor: (Int) -> Color,
    glow: (Int) -> Double
  ) {
    let stroke = barStroke(in: size)

    // Real GPU optical Gaussian bloom replaces the 14 stacked concentric halo tubes (zero stepping
    // and zero hard clipping box when drawn with an extended canvas).
    var glowCtx = context
    glowCtx.blendMode = .plusLighter
    glowCtx.drawLayer { layer in
      layer.blendMode = .plusLighter
      layer.addFilter(.blur(radius: stroke * 1.45))
      for bar in 0...2 {
        let level = glow(bar)
        guard level > 0 else { continue }
        var path = Path()
        path.move(to: barStart(bar, in: size))
        path.addLine(to: barEnd(bar, in: size))
        layer.stroke(
          path,
          with: .color(barColor(bar).opacity(min(0.85, 0.42 * level))),
          style: StrokeStyle(lineWidth: stroke * 1.35, lineCap: .round)
        )
      }
    }

    for bar in 0...2 {
      var path = Path()
      path.move(to: barStart(bar, in: size))
      path.addLine(to: barEnd(bar, in: size))
      context.stroke(
        path,
        with: .color(barColor(bar)),
        style: StrokeStyle(lineWidth: stroke, lineCap: .round)
      )
    }

    for bar in 0...2 {
      let heat = max(0, min(1, glow(bar) - 1))
      guard heat > 0 else { continue }
      let base = barColor(bar)
      let hotColor = Color(
        red: 0.7 * 1.0 + 0.3 * 0.77,
        green: 0.7 * 1.0 + 0.3 * 0.96,
        blue: 0.7 * 1.0 + 0.3 * 0.39,
        opacity: heat
      )
      let coreColor = base == FlareColors.positive ? hotColor : Color.white.opacity(heat * 0.85)
      var path = Path()
      path.move(to: barStart(bar, in: size))
      path.addLine(to: barEnd(bar, in: size))
      context.stroke(
        path,
        with: .color(coreColor),
        style: StrokeStyle(lineWidth: stroke * 0.42, lineCap: .round)
      )
    }
  }
}

struct FlareMarkView: View {
  var color: Color = FlareColors.positive
  var barColor: ((Int) -> Color)? = nil
  var glow: (Int) -> Double = { _ in 0 }

  var body: some View {
    GeometryReader { geo in
      let pad = max(geo.size.width, geo.size.height) * 0.55
      Canvas(opaque: false, colorMode: .extendedLinear, rendersAsynchronously: false) {
        context, _ in
        var translated = context
        translated.translateBy(x: pad, y: pad)
        FlareMarkMetrics.drawLitMark(
          in: translated,
          size: geo.size,
          barColor: barColor ?? { _ in color },
          glow: glow
        )
      }
      .frame(width: geo.size.width + pad * 2, height: geo.size.height + pad * 2)
      .position(x: geo.size.width * 0.5, y: geo.size.height * 0.5)
      .allowsHitTesting(false)
    }
  }
}

@MainActor
@Observable
final class FlareIgnitionController {
  var levels: [Double]

  init(initial: Double = 0) {
    self.levels = [initial, initial, initial]
  }

  func snapTo(_ level: Double) {
    levels = [level, level, level]
  }

  func ignite(
    reduceMotion: Bool,
    rest: Double = FlareMarkMetrics.ignitionRest,
    staggerSeconds: Double = 0.11,
    flareSeconds: Double = 0.24,
    settleSeconds: Double = 0.56
  ) async {
    if reduceMotion {
      snapTo(rest)
      return
    }
    await withTaskGroup(of: Void.self) { group in
      for bar in 0...2 {
        group.addTask { @MainActor in
          try? await Task.sleep(for: .seconds(Double(bar) * staggerSeconds))
          guard !Task.isCancelled else { return }
          await self.animateBar(
            bar,
            from: self.levels[bar],
            to: FlareMarkMetrics.ignitionPeak,
            duration: flareSeconds
          )
          guard !Task.isCancelled else { return }
          await self.animateBar(
            bar,
            from: self.levels[bar],
            to: rest,
            duration: settleSeconds
          )
        }
      }
    }
  }

  func light(bar: Int, level: Double, reduceMotion: Bool) async {
    guard (0...2).contains(bar) else { return }
    if reduceMotion || levels[bar] >= level {
      levels[bar] = level
      return
    }
    await animateBar(bar, from: levels[bar], to: FlareMarkMetrics.ignitionPeak, duration: 0.26)
    guard !Task.isCancelled else { return }
    await animateBar(bar, from: levels[bar], to: level, duration: 0.62)
  }

  private func animateBar(_ bar: Int, from start: Double, to target: Double, duration: Double) async
  {
    let steps = max(1, Int((duration * 60).rounded()))
    let frameNs = UInt64((duration / Double(steps)) * 1_000_000_000)
    for step in 1...steps {
      guard !Task.isCancelled else { return }
      let t = Double(step) / Double(steps)
      let eased = 1 - pow(1 - t, 3)
      levels[bar] = start + (target - start) * eased
      try? await Task.sleep(nanoseconds: frameNs)
    }
    levels[bar] = target
  }
}

struct FlareAfterglowView: View {
  @Environment(\.accessibilityReduceMotion) private var reduceMotion
  @Environment(\.displayScale) private var displayScale
  var strength: Double = 1.0
  @State private var breathing = false

  var body: some View {
    let factor = reduceMotion ? 1.0 : (breathing ? 1.0 : 0.78)
    Canvas(opaque: true, colorMode: .extendedLinear, rendersAsynchronously: false) { ctx, size in
      ctx.fill(Path(CGRect(origin: .zero, size: size)), with: .color(.black))
      let minSide = min(size.width, size.height)
      let blobR = minSide * 0.20
      let center = CGPoint(x: size.width * 0.5, y: size.height * 0.5)
      var glowCtx = ctx
      glowCtx.blendMode = .plusLighter
      glowCtx.drawLayer { layer in
        layer.addFilter(.blur(radius: minSide * 0.19))
        layer.fill(
          Path(
            ellipseIn: CGRect(
              x: center.x - blobR, y: center.y - blobR, width: blobR * 2, height: blobR * 2)),
          with: .color(FlareColors.positive.opacity(0.22 * strength * factor))
        )
      }
      FlareDitherTexture.applyOverlayDither(
        in: &ctx,
        size: size,
        displayScale: displayScale,
        opacity: 0.045
      )
    }
    .onAppear {
      guard !reduceMotion else { return }
      withAnimation(.easeInOut(duration: 4.2).repeatForever(autoreverses: true)) {
        breathing = true
      }
    }
  }
}

struct FlareSplashView: View {
  var glow: (Int) -> Double = { _ in 0 }

  var body: some View {
    ZStack {
      FlareColors.canvas.ignoresSafeArea()
      FlareMarkView(glow: glow)
        .frame(
          width: FlareMarkMetrics.splashMarkSize,
          height: FlareMarkMetrics.splashMarkSize
        )
    }
  }
}
