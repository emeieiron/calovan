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
  var eyebrow: String? = nil
  var eyebrowColor: Color = CalovanColors.textTertiary
  var subtitle: String? = nil
  let venueRows: [WalletIntroVenueRow]
  var error: String? = nil
  @ViewBuilder let topBar: () -> TopBar
  @ViewBuilder let actions: () -> Actions

  var body: some View {
    VStack(spacing: 0) {
      topBar()

      ScrollView(showsIndicators: false) {
        VStack(alignment: .leading, spacing: 0) {
          if let eyebrow {
            HStack(spacing: 6) {
              Image(systemName: "shield.lefthalf.filled")
                .font(.system(size: 12, weight: .semibold))
                .foregroundStyle(CalovanColors.positive)
              Text(eyebrow)
                .font(CalovanTypography.labelSmall)
                .tracking(0.8)
                .foregroundStyle(eyebrowColor)
            }
            .padding(.top, 16)
          }

          Text("One wallet.\nEvery venue.")
            .font(CalovanTypography.headlineLarge)
            .foregroundStyle(CalovanColors.textPrimary)
            .padding(.top, eyebrow == nil ? 40 : 10)

          if let subtitle {
            Text(subtitle)
              .font(CalovanTypography.bodyMedium)
              .foregroundStyle(CalovanColors.textSecondary)
              .fixedSize(horizontal: false, vertical: true)
              .padding(.top, 10)
          }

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
                            ? CalovanTypography.labelLarge : CalovanTypography.titleSmall
                        )
                        .foregroundStyle(CalovanColors.textPrimary)

                      if let badge = row.highlightedBadge {
                        Text(badge)
                          .font(CalovanTypography.labelSmall)
                          .foregroundStyle(CalovanColors.positive)
                          .padding(.horizontal, 7)
                          .padding(.vertical, 2)
                          .background(CalovanColors.positiveMuted, in: Capsule())
                      }
                    }

                    if let sub = row.subtitle {
                      Text(sub)
                        .font(CalovanTypography.bodySmall)
                        .foregroundStyle(CalovanColors.textTertiary)
                    }
                  }

                  Spacer(minLength: 8)

                  if row.trailingIsPill {
                    Text(row.trailing)
                      .font(CalovanTypography.labelSmall)
                      .foregroundStyle(
                        row.trailingAccent ? CalovanColors.positive : CalovanColors.textSecondary
                      )
                      .padding(.horizontal, 8)
                      .padding(.vertical, 4)
                      .background(
                        row.trailingAccent
                          ? CalovanColors.positive.opacity(0.12) : CalovanColors.elevated,
                        in: Capsule()
                      )
                  } else {
                    Text(row.trailing)
                      .font(CalovanTypography.labelSmall)
                      .foregroundStyle(CalovanColors.textSecondary)
                      .lineLimit(1)
                  }
                }
                .padding(.horizontal, 16)
                .padding(.vertical, 14)

                if index < venueRows.count - 1 {
                  Rectangle()
                    .fill(CalovanColors.borderSubtle)
                    .frame(height: 1)
                    .padding(.leading, row.subtitle != nil ? 16 : 35)
                }
              }
            }
            .background(
              CalovanColors.surface,
              in: RoundedRectangle(cornerRadius: CalovanRadius.md, style: .continuous)
            )
            .overlay(
              RoundedRectangle(cornerRadius: CalovanRadius.md, style: .continuous)
                .stroke(CalovanColors.borderSubtle, lineWidth: 1)
            )
            .padding(.top, subtitle == nil ? 56 : 24)
          }

          HStack(alignment: .top, spacing: 8) {
            Image(systemName: "lock.fill")
              .font(.system(size: 12))
              .foregroundStyle(CalovanColors.textTertiary)
              .padding(.top, 2)
            Text(
              "Generated locally on this device. Only you hold your keys — Calovan never sees your recovery phrase."
            )
            .font(CalovanTypography.labelSmall)
            .foregroundStyle(CalovanColors.textTertiary)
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
    .background(CalovanColors.canvas.ignoresSafeArea())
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
      ("decibel", "Decibel", "Aptos · Perps & Spot", CalovanColors.info),
      ("hyperliquid", "Hyperliquid", "HyperCore · Perps & Spot", CalovanColors.indicatorCyan),
      ("jupiter", "Jupiter", "Solana · Perps & Predictions", CalovanColors.positive),
      ("phoenix", "Phoenix", "Solana · Orderbook Perps", CalovanColors.indicatorOrange),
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
      eyebrowColor: CalovanColors.textTertiary,
      subtitle: isVenueTargeted
        ? "One recovery phrase unlocks Decibel, Hyperliquid, Jupiter, and Phoenix — starting with \(venue.displayName)."
        : "One recovery phrase generated on your device unlocks trading across every venue in Calovan.",
      venueRows: venueRows,
      error: error
    ) {
      HStack {
        CalovanMarkView(glow: { _ in CalovanMarkMetrics.ignitionRest })
          .frame(width: 24, height: 24)
        Spacer()
        if let onBack {
          Button(action: onBack) {
            Image(systemName: "xmark")
              .font(.system(size: 13, weight: .semibold))
              .foregroundStyle(CalovanColors.textSecondary)
              .frame(width: 32, height: 32)
              .background(CalovanColors.elevated, in: Circle())
          }
          .buttonStyle(.calovanPress)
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
        CalovanButton(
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

      CalovanButton(
        text: "Create wallet",
        action: onCreate,
        style: hasReusableSources ? .outline : .primary,
        enabled: !busy
      )

      CalovanButton(
        text: "Import recovery phrase or key",
        action: onImport,
        style: .outline,
        enabled: !busy
      )
    }
    .sheet(isPresented: $showPhrasePicker) {
      if let onReusePhrase {
        CalovanSheetContainer(title: "Choose recovery phrase") {
          VStack(alignment: .leading, spacing: CalovanSpacing.md) {
            Text(
              "Derive your \(venue.chain.name) wallet from a recovery phrase already secured on this device."
            )
            .font(CalovanTypography.bodyMedium)
            .foregroundStyle(CalovanColors.textSecondary)

            ForEach(reusablePhraseSources, id: \.profileId) { source in
              Button {
                showPhrasePicker = false
                onReusePhrase(source)
              } label: {
                HStack(spacing: CalovanSpacing.sm) {
                  Image(systemName: "key")
                    .font(.system(size: 16, weight: .medium))
                    .foregroundStyle(CalovanColors.positive)
                    .frame(width: 32, height: 32)
                    .background(CalovanColors.elevated, in: Circle())
                  VStack(alignment: .leading, spacing: 2) {
                    Text("\(source.venueDisplayName) wallet")
                      .font(CalovanTypography.bodyLarge)
                      .foregroundStyle(CalovanColors.textPrimary)
                    Text(AddressFormatKt.shortAddress(address: source.ownerAddress))
                      .font(CalovanTypography.bodySmall)
                      .foregroundStyle(CalovanColors.textSecondary)
                  }
                  Spacer()
                  Image(systemName: "chevron.right")
                    .font(.system(size: 13, weight: .semibold))
                    .foregroundStyle(CalovanColors.textTertiary)
                }
                .padding(CalovanSpacing.md)
                .background(
                  CalovanColors.surface,
                  in: RoundedRectangle(cornerRadius: CalovanRadius.md, style: .continuous)
                )
                .overlay(
                  RoundedRectangle(cornerRadius: CalovanRadius.md, style: .continuous)
                    .stroke(CalovanColors.borderSubtle, lineWidth: 1)
                )
              }
              .buttonStyle(.calovanPress)
              .disabled(busy)
            }
          }
        }
        .presentationDetents([.medium])
        .calovanSheetChrome()
      }
    }
    .onAppear {
      onIntroShown()
    }
  }
}
