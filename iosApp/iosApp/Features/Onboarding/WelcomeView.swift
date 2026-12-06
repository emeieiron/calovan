import SharedLogic
import SwiftUI

struct WalletIntroVenueRow: Identifiable {
  let id: String
  let name: String
  var subtitle: String? = nil
  let trailing: String
  let accent: Color
  var highlightedBadge: String? = nil
  var trailingIsPill: Bool = false
  var trailingAccent: Bool = false
}

/// Shared self-custody wallet intro surface used by both the modal onboarding welcome step and the
/// inline Portfolio zero-wallet empty state.
struct WalletIntroSurfaceView<TopBar: View, Actions: View>: View {
  let eyebrow: String
  let eyebrowColor: Color
  let subtitle: String
  let venueRows: [WalletIntroVenueRow]
  var error: String? = nil
  @ViewBuilder let topBar: () -> TopBar
  @ViewBuilder let actions: () -> Actions

  var body: some View {
    VStack(spacing: 0) {
      topBar()

      ScrollView(showsIndicators: false) {
        VStack(alignment: .leading, spacing: 0) {
          HStack(spacing: 6) {
            Image(systemName: "shield.lefthalf.filled")
              .font(.system(size: 12, weight: .semibold))
              .foregroundStyle(FlareColors.positive)
            Text(eyebrow)
              .font(FlareTypography.labelSmall)
              .tracking(0.8)
              .foregroundStyle(eyebrowColor)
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

          if !venueRows.isEmpty {
            VStack(spacing: 0) {
              ForEach(Array(venueRows.enumerated()), id: \.element.id) { index, row in
                HStack(spacing: 10) {
                  Circle()
                    .fill(row.accent)
                    .frame(width: 7, height: 7)

                  VStack(alignment: .leading, spacing: 1) {
                    HStack(spacing: 8) {
                      Text(row.name)
                        .font(
                          row.subtitle != nil
                            ? FlareTypography.labelLarge : FlareTypography.titleSmall
                        )
                        .foregroundStyle(FlareColors.textPrimary)

                      if let badge = row.highlightedBadge {
                        Text(badge)
                          .font(FlareTypography.labelSmall)
                          .foregroundStyle(FlareColors.positive)
                          .padding(.horizontal, 7)
                          .padding(.vertical, 2)
                          .background(FlareColors.positiveMuted, in: Capsule())
                      }
                    }

                    if let sub = row.subtitle {
                      Text(sub)
                        .font(FlareTypography.bodySmall)
                        .foregroundStyle(FlareColors.textTertiary)
                    }
                  }

                  Spacer(minLength: 8)

                  if row.trailingIsPill {
                    Text(row.trailing)
                      .font(FlareTypography.labelSmall)
                      .foregroundStyle(
                        row.trailingAccent ? FlareColors.positive : FlareColors.textSecondary
                      )
                      .padding(.horizontal, 8)
                      .padding(.vertical, 4)
                      .background(
                        row.trailingAccent
                          ? FlareColors.positive.opacity(0.12) : FlareColors.elevated,
                        in: Capsule()
                      )
                  } else {
                    Text(row.trailing)
                      .font(FlareTypography.labelSmall)
                      .foregroundStyle(FlareColors.textSecondary)
                      .lineLimit(1)
                  }
                }
                .padding(.horizontal, 16)
                .padding(.vertical, 14)

                if index < venueRows.count - 1 {
                  Rectangle()
                    .fill(FlareColors.borderSubtle)
                    .frame(height: 1)
                    .padding(.leading, row.subtitle != nil ? 16 : 35)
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
            .padding(.top, 24)
          }

          HStack(alignment: .top, spacing: 8) {
            Image(systemName: "lock.fill")
              .font(.system(size: 12))
              .foregroundStyle(FlareColors.textTertiary)
              .padding(.top, 2)
            Text(
              "Generated locally on this device. Only you hold your keys — Calovan never sees your recovery phrase."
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
        .padding(.bottom, 20)
      }

      VStack(spacing: 10) {
        actions()
      }
      .padding(.horizontal, 24)
      .padding(.top, 12)
      .padding(.bottom, 18)
    }
    .background(FlareColors.canvas.ignoresSafeArea())
  }
}

struct WelcomeView: View {
  let venue: VenueDescriptor
  var isMultichainWalletSetup: Bool = false
  let intro: Bool
  let onIntroShown: () -> Void
  let busy: Bool
  var reusablePhraseSources: [ReusablePhraseSource] = []
  var error: String? = nil
  var onReusePhrase: ((ReusablePhraseSource) -> Void)? = nil
  let onCreate: () -> Void
  let onImport: () -> Void
  var onExplore: (() -> Void)? = nil
  var onBack: (() -> Void)? = nil

  @State private var showPhrasePicker = false

  private var isVenueTargeted: Bool {
    onBack != nil && !isMultichainWalletSetup
  }

  private var hasReusableSources: Bool {
    !reusablePhraseSources.isEmpty && onReusePhrase != nil
  }

  private var venueRows: [WalletIntroVenueRow] {
    let entries: [(String, String, String, Color)] = [
      ("decibel", "Decibel", "Aptos · Perps & Spot", FlareColors.info),
      ("hyperliquid", "Hyperliquid", "HyperCore · Perps & Spot", FlareColors.indicatorCyan),
      ("jupiter", "Jupiter", "Solana · Perps & Predictions", FlareColors.positive),
      ("phoenix", "Phoenix", "Solana · Orderbook Perps", FlareColors.indicatorOrange),
    ]
    return entries.map { id, name, detail, accent in
      WalletIntroVenueRow(
        id: id,
        name: name,
        trailing: detail,
        accent: accent,
        highlightedBadge: isVenueTargeted
          && id.caseInsensitiveCompare(venue.id) == .orderedSame ? "Next" : nil
      )
    }
  }

  var body: some View {
    WalletIntroSurfaceView(
      eyebrow: isVenueTargeted
        ? "SELF-CUSTODY · \(venue.displayName.uppercased())" : "SELF-CUSTODY WALLET",
      eyebrowColor: FlareColors.textTertiary,
      subtitle: isVenueTargeted
        ? "One recovery phrase unlocks Decibel, Hyperliquid, Jupiter, and Phoenix — starting with \(venue.displayName)."
        : "One recovery phrase generated on your device unlocks trading across every venue in Calovan.",
      venueRows: venueRows,
      error: error
    ) {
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
    } actions: {
      if hasReusableSources, let onReusePhrase {
        let reuseLabel =
          reusablePhraseSources.count == 1
          ? "Use \(reusablePhraseSources[0].venueDisplayName) recovery phrase"
          : "Use existing Calovan phrase"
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
