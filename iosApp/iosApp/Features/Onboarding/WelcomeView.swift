import SharedLogic
import SwiftUI

struct WelcomeView: View {
  let venue: VenueDescriptor
  let venueStatus: VenueSetupStatus
  let hasMultipleVenues: Bool
  let isMultichainWalletSetup: Bool
  let intro: Bool
  let onIntroShown: () -> Void
  let busy: Bool
  let reusablePhraseSources: [ReusablePhraseSource]
  let error: String?
  let onReusePhrase: ((ReusablePhraseSource) -> Void)?
  let onCreate: () -> Void
  let onImport: () -> Void
  let onOpenVenueSwitcher: (() -> Void)?
  let onExplore: (() -> Void)?
  let onBack: (() -> Void)?

  @Environment(\.accessibilityReduceMotion) private var reduceMotion
  @State private var ignition: FlareIgnitionController
  @State private var glideProgress: CGFloat
  @State private var afterglowStrength: Double
  @State private var revealProgress: Double
  @State private var showPhrasePicker = false

  private let heroMarkSize: CGFloat = 96

  init(
    venue: VenueDescriptor,
    venueStatus: VenueSetupStatus = .notConfigured,
    hasMultipleVenues: Bool = false,
    isMultichainWalletSetup: Bool = false,
    intro: Bool,
    onIntroShown: @escaping () -> Void,
    busy: Bool,
    reusablePhraseSources: [ReusablePhraseSource] = [],
    error: String? = nil,
    onReusePhrase: ((ReusablePhraseSource) -> Void)? = nil,
    onCreate: @escaping () -> Void,
    onImport: @escaping () -> Void,
    onOpenVenueSwitcher: (() -> Void)? = nil,
    onExplore: (() -> Void)? = nil,
    onBack: (() -> Void)?
  ) {
    self.venue = venue
    self.venueStatus = venueStatus
    self.hasMultipleVenues = hasMultipleVenues
    self.isMultichainWalletSetup = isMultichainWalletSetup
    self.intro = intro
    self.onIntroShown = onIntroShown
    self.busy = busy
    self.reusablePhraseSources = reusablePhraseSources
    self.error = error
    self.onReusePhrase = onReusePhrase
    self.onCreate = onCreate
    self.onImport = onImport
    self.onOpenVenueSwitcher = onOpenVenueSwitcher
    self.onExplore = onExplore
    self.onBack = onBack
    let initial = intro ? 0.0 : 1.0
    _ignition = State(
      initialValue: FlareIgnitionController(initial: intro ? 0 : FlareMarkMetrics.ignitionRest))
    _glideProgress = State(initialValue: CGFloat(initial))
    _afterglowStrength = State(initialValue: initial)
    _revealProgress = State(initialValue: initial)
  }

  private var subtitle: String {
    if onBack == nil || isMultichainWalletSetup {
      return "Trade perps, spot, and predictions across venues\nfrom a wallet only you control."
    } else if venue.setup.openTradingAccount {
      return
        "Trade \(venue.displayName) perps and spot with a\nsmart trading account only you control."
    } else if venue.capabilities.predictions {
      return
        "Trade \(venue.displayName) perps, spot, and predictions\nfrom a wallet only you control."
    } else {
      return "Trade \(venue.displayName) perps and spot\nfrom a wallet only you control."
    }
  }

  private var hasReusableSources: Bool {
    !reusablePhraseSources.isEmpty && onReusePhrase != nil
  }

  private var venueDotColor: Color {
    switch venueStatus {
    case .ready: FlareColors.positive
    case .awaitingFunds, .needsSetup: FlareColors.warning
    case .notConfigured: FlareColors.textTertiary
    }
  }

  var body: some View {
    ZStack {
      FlareColors.canvas.ignoresSafeArea()

      ScrollView(showsIndicators: false) {
        VStack(alignment: .leading, spacing: 0) {
          HStack(spacing: 4) {
            if let onBack {
              Button(action: onBack) {
                Image(systemName: "chevron.left")
                  .font(.system(size: 18, weight: .medium))
                  .foregroundStyle(FlareColors.textPrimary)
                  .frame(width: 40, height: 40)
              }
              .buttonStyle(.flarePress)
              .accessibilityLabel("Back")
            }
            Text("flare")
              .font(FlareTypography.headlineSmall)
              .foregroundStyle(FlareColors.textPrimary)
            Spacer()
          }
          .frame(minHeight: 48)
          .revealed(progress: revealProgress, order: 0)

          ZStack {
            FlareAfterglowView(strength: afterglowStrength)
              .frame(width: heroMarkSize * 2.8, height: heroMarkSize * 2.8)
            let currentSize =
              FlareMarkMetrics.splashMarkSize + (heroMarkSize - FlareMarkMetrics.splashMarkSize)
              * glideProgress
            FlareMarkView(glow: { ignition.levels[$0] })
              .frame(width: currentSize, height: currentSize)
          }
          .frame(maxWidth: .infinity, minHeight: heroMarkSize * 2.4)

          Text("A clearer way\nto trade.")
            .font(FlareTypography.displaySmall)
            .foregroundStyle(FlareColors.textPrimary)
            .revealed(progress: revealProgress, order: 1)

          Text(subtitle)
            .font(FlareTypography.bodyLarge)
            .foregroundStyle(FlareColors.textSecondary)
            .padding(.top, 16)
            .revealed(progress: revealProgress, order: 2)

          if onBack == nil, hasMultipleVenues, let onOpenVenueSwitcher {
            Button {
              FlareHaptics.impact(.light)
              onOpenVenueSwitcher()
            } label: {
              HStack(spacing: 6) {
                Circle()
                  .fill(venueDotColor)
                  .frame(width: 6, height: 6)
                Text(venue.displayName)
                  .font(FlareTypography.labelLarge)
                  .foregroundStyle(FlareColors.textPrimary)
                Image(systemName: "chevron.up.chevron.down")
                  .font(.system(size: 10, weight: .semibold))
                  .foregroundStyle(FlareColors.textSecondary)
              }
              .padding(.vertical, 8)
              .contentShape(Rectangle())
            }
            .buttonStyle(.flarePress)
            .padding(.top, 6)
            .revealed(progress: revealProgress, order: 2)
            .accessibilityLabel("Venue \(venue.displayName)")
            .accessibilityHint("Opens the venue switcher")
          }

          if let error, !error.isEmpty {
            ActionNoticeView(message: error, tone: .alert)
              .padding(.top, 16)
          }

          Spacer(minLength: 32)

          if hasReusableSources, let onReusePhrase {
            let reuseLabel =
              reusablePhraseSources.count == 1
              ? "Use \(reusablePhraseSources[0].venueDisplayName) recovery phrase"
              : "Use existing Flare phrase"
            FlareButton(
              text: reuseLabel,
              action: {
                if reusablePhraseSources.count == 1 {
                  onReusePhrase(reusablePhraseSources[0])
                } else {
                  showPhrasePicker = true
                }
              },
              enabled: !busy
            )
            .revealed(progress: revealProgress, order: 3)
            .padding(.bottom, 12)
          }

          FlareButton(
            text: "Create account",
            action: onCreate,
            style: hasReusableSources ? .outline : .primary,
            enabled: !busy
          )
          .revealed(progress: revealProgress, order: 3)

          FlareButton(
            text: "Import account",
            action: onImport,
            style: .outline,
            enabled: !busy
          )
          .padding(.top, 12)
          .revealed(progress: revealProgress, order: 4)

          if let onExplore {
            Button(action: onExplore) {
              Text("Explore markets")
                .font(FlareTypography.labelLarge)
                .foregroundStyle(FlareColors.textSecondary)
                .frame(maxWidth: .infinity, minHeight: 44)
            }
            .buttonStyle(.flarePress)
            .disabled(busy)
            .padding(.top, 8)
            .revealed(progress: revealProgress, order: 4)
          }
        }
        .padding(.horizontal, 24)
        .padding(.vertical, 16)
        .frame(minHeight: UIScreen.main.bounds.height * 0.85, alignment: .bottom)
      }
    }
    .sheet(isPresented: $showPhrasePicker) {
      if let onReusePhrase {
        FlareSheetContainer(title: "Choose recovery phrase") {
          VStack(alignment: .leading, spacing: FlareSpacing.md) {
            Text(
              "Derive your \(venue.chain.name) wallet from a recovery phrase already secured on this device."
            )
            .font(FlareTypography.bodyMedium)
            .foregroundStyle(FlareColors.textSecondary)

            ForEach(reusablePhraseSources, id: \.profileId) { source in
              Button {
                showPhrasePicker = false
                onReusePhrase(source)
              } label: {
                HStack(spacing: FlareSpacing.sm) {
                  Image(systemName: "key")
                    .font(.system(size: 16, weight: .medium))
                    .foregroundStyle(FlareColors.positive)
                    .frame(width: 32, height: 32)
                    .background(FlareColors.elevated, in: Circle())
                  VStack(alignment: .leading, spacing: 2) {
                    Text("\(source.venueDisplayName) wallet")
                      .font(FlareTypography.bodyLarge)
                      .foregroundStyle(FlareColors.textPrimary)
                    Text(AddressFormatKt.shortAddress(address: source.ownerAddress))
                      .font(FlareTypography.bodySmall)
                      .foregroundStyle(FlareColors.textSecondary)
                  }
                  Spacer()
                  Image(systemName: "chevron.right")
                    .font(.system(size: 13, weight: .semibold))
                    .foregroundStyle(FlareColors.textTertiary)
                }
                .padding(FlareSpacing.md)
                .background(
                  FlareColors.surface,
                  in: RoundedRectangle(cornerRadius: FlareRadius.md, style: .continuous)
                )
                .overlay(
                  RoundedRectangle(cornerRadius: FlareRadius.md, style: .continuous)
                    .stroke(FlareColors.borderSubtle, lineWidth: 1)
                )
              }
              .buttonStyle(.flarePress)
              .disabled(busy)
            }
          }
        }
        .presentationDetents([.medium])
        .presentationBackground(FlareColors.surface)
      }
    }
    .task {
      onIntroShown()
      let play = intro && !reduceMotion
      guard play else {
        glideProgress = 1
        ignition.snapTo(FlareMarkMetrics.ignitionRest)
        afterglowStrength = 1
        revealProgress = 1
        return
      }
      await withTaskGroup(of: Void.self) { group in
        group.addTask { @MainActor in
          try? await Task.sleep(for: .milliseconds(120))
          withAnimation(.timingCurve(0.05, 0.7, 0.1, 1.0, duration: 0.64)) {
            glideProgress = 1
          }
        }
        group.addTask { @MainActor in
          try? await Task.sleep(for: .milliseconds(320))
          await ignition.ignite(reduceMotion: false)
        }
        group.addTask { @MainActor in
          try? await Task.sleep(for: .milliseconds(460))
          withAnimation(.easeOut(duration: 0.90)) {
            afterglowStrength = 1
          }
        }
        group.addTask { @MainActor in
          try? await Task.sleep(for: .milliseconds(560))
          withAnimation(.linear(duration: 0.76)) {
            revealProgress = 1
          }
        }
      }
    }
  }
}

private struct RevealedModifier: ViewModifier {
  let progress: Double
  let order: Int

  private var eased: Double {
    let start = Double(order) * 0.1
    let local = max(0, min(1, (progress - start) / 0.5))
    return 1 - pow(1 - local, 3)
  }

  func body(content: Content) -> some View {
    content
      .opacity(eased)
      .offset(y: (1 - eased) * 14)
  }
}

extension View {
  fileprivate func revealed(progress: Double, order: Int) -> some View {
    modifier(RevealedModifier(progress: progress, order: order))
  }
}
