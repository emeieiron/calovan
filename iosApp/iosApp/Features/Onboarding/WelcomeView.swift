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

  @State private var showPhrasePicker = false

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
    onBack: (() -> Void)? = nil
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
  }

  private var isVenueTargeted: Bool {
    onBack != nil && !isMultichainWalletSetup
  }

  private var eyebrowText: String {
    if isVenueTargeted {
      return "SELF-CUSTODY · \(venue.displayName.uppercased())"
    }
    return "SELF-CUSTODY WALLET"
  }

  private var subtitle: String {
    if isVenueTargeted {
      return
        "One recovery phrase unlocks Decibel, Hyperliquid, and Jupiter — starting with \(venue.displayName)."
    }
    return
      "One recovery phrase generated on your device unlocks trading across every venue in Flare."
  }

  private var hasReusableSources: Bool {
    !reusablePhraseSources.isEmpty && onReusePhrase != nil
  }

  private var venueRows: [(id: String, name: String, detail: String, accent: Color)] {
    [
      (
        id: "decibel", name: "Decibel", detail: "Aptos · Perps & Spot", accent: FlareColors.positive
      ),
      (
        id: "hyperliquid", name: "Hyperliquid", detail: "HyperCore · Perps & Spot",
        accent: FlareColors.indicatorCyan
      ),
      (
        id: "jupiter", name: "Jupiter", detail: "Solana · Perps & Predictions",
        accent: FlareColors.indicatorOrange
      ),
    ]
  }

  var body: some View {
    VStack(spacing: 0) {
      // Dedicated security modal header: quiet brand mark left, circular close button right.
      HStack {
        FlareMarkView(glow: { _ in FlareMarkMetrics.ignitionRest })
          .frame(width: 24, height: 24)
        Spacer()
        if let onBack {
          Button(action: onBack) {
            Image(systemName: "xmark")
              .font(.system(size: 13, weight: .semibold))
              .foregroundStyle(FlareColors.textSecondary)
              .frame(width: 32, height: 32)
              .background(FlareColors.elevated, in: Circle())
          }
          .buttonStyle(.flarePress)
          .disabled(busy)
          .accessibilityLabel("Close")
        }
      }
      .padding(.horizontal, 24)
      .frame(height: 56)

      ScrollView(showsIndicators: false) {
        VStack(alignment: .leading, spacing: 0) {
          HStack(spacing: 6) {
            Image(systemName: "lock.shield")
              .font(.system(size: 12, weight: .semibold))
              .foregroundStyle(FlareColors.positive)
            Text(eyebrowText)
              .font(FlareTypography.labelSmall)
              .tracking(0.8)
              .foregroundStyle(FlareColors.textTertiary)
          }
          .padding(.top, 16)

          Text("One wallet.\nEvery venue.")
            .font(FlareTypography.headlineLarge)
            .foregroundStyle(FlareColors.textPrimary)
            .padding(.top, 10)

          Text(subtitle)
            .font(FlareTypography.bodyMedium)
            .foregroundStyle(FlareColors.textSecondary)
            .fixedSize(horizontal: false, vertical: true)
            .padding(.top, 10)

          // Multichain coverage summary card — makes clear what one local key unlocks.
          VStack(spacing: 0) {
            ForEach(Array(venueRows.enumerated()), id: \.element.id) { index, row in
              let highlighted =
                isVenueTargeted && row.id.caseInsensitiveCompare(venue.id) == .orderedSame
              HStack(spacing: 12) {
                Circle()
                  .fill(row.accent)
                  .frame(width: 7, height: 7)

                Text(row.name)
                  .font(FlareTypography.titleSmall)
                  .foregroundStyle(FlareColors.textPrimary)

                if highlighted {
                  Text("Next")
                    .font(FlareTypography.labelSmall)
                    .foregroundStyle(FlareColors.positive)
                    .padding(.horizontal, 7)
                    .padding(.vertical, 2)
                    .background(FlareColors.positiveMuted, in: Capsule())
                }

                Spacer(minLength: 8)

                Text(row.detail)
                  .font(FlareTypography.labelSmall)
                  .foregroundStyle(FlareColors.textSecondary)
                  .lineLimit(1)
              }
              .padding(.horizontal, 16)
              .padding(.vertical, 15)

              if index < venueRows.count - 1 {
                Rectangle()
                  .fill(FlareColors.borderSubtle)
                  .frame(height: 1)
                  .padding(.leading, 35)
              }
            }
          }
          .background(
            FlareColors.surface,
            in: RoundedRectangle(cornerRadius: 16, style: .continuous)
          )
          .overlay(
            RoundedRectangle(cornerRadius: 16, style: .continuous)
              .stroke(FlareColors.borderSubtle, lineWidth: 1)
          )
          .padding(.top, 28)

          HStack(alignment: .top, spacing: 8) {
            Image(systemName: "checkmark.shield")
              .font(.system(size: 13, weight: .medium))
              .foregroundStyle(FlareColors.textTertiary)
              .padding(.top, 1)
            Text(
              "Generated locally on this device. Only you hold your keys — Flare never sees your recovery phrase."
            )
            .font(FlareTypography.labelSmall)
            .foregroundStyle(FlareColors.textTertiary)
            .fixedSize(horizontal: false, vertical: true)
          }
          .padding(.top, 16)

          if let error, !error.isEmpty {
            ActionNoticeView(message: error, tone: .alert)
              .padding(.top, 16)
          }
        }
        .padding(.horizontal, 24)
        .padding(.bottom, 24)
      }

      // Pinned bottom action dock for calm, thumb-friendly wallet creation or import.
      VStack(spacing: 12) {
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
        }

        FlareButton(
          text: "Create wallet",
          action: onCreate,
          style: hasReusableSources ? .outline : .primary,
          enabled: !busy
        )

        FlareButton(
          text: "Import recovery phrase or key",
          action: onImport,
          style: .outline,
          enabled: !busy
        )

        if let onExplore {
          Button(action: onExplore) {
            Text("Explore markets")
              .font(FlareTypography.labelLarge)
              .foregroundStyle(FlareColors.textSecondary)
              .frame(maxWidth: .infinity, minHeight: 40)
          }
          .buttonStyle(.flarePress)
          .disabled(busy)
        }
      }
      .padding(.horizontal, 24)
      .padding(.top, 12)
      .padding(.bottom, 20)
    }
    .background(FlareColors.canvas.ignoresSafeArea())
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
    .onAppear {
      onIntroShown()
    }
  }
}
