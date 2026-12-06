import SharedLogic
import SwiftUI

private let placeholderWidths: [CGFloat] = [56, 72, 48, 64, 80, 52, 68, 44, 76, 60, 50, 70]

struct OnboardingBackupStepView: View {
  let state: OnboardingUiState
  let chain: VenueChain
  let onIntent: (OnboardingIntent) -> Void

  @Environment(\.accessibilityReduceMotion) private var reduceMotion
  @State private var revealProgress: Double = 0

  private var wordCount: Int {
    state.backupWords.isEmpty ? 12 : state.backupWords.count
  }

  private var shown: Bool {
    state.backupRevealed && !state.backupWords.isEmpty
  }

  var body: some View {
    OnboardingStepLayout(
      title: "Your recovery phrase",
      subtitle:
        "These \(wordCount) words are the only way to restore your account. Write them down in order and keep them offline."
    ) {
      VStack(alignment: .leading, spacing: 16) {
        phraseCard
        HStack(alignment: .top, spacing: 10) {
          Image(systemName: "shield")
            .font(.system(size: 16))
            .foregroundStyle(FlareColors.textTertiary)
          Text("Anyone with these words controls your account. Calovan will never ask for them.")
            .font(FlareTypography.bodySmall)
            .foregroundStyle(FlareColors.textSecondary)
        }
      }
    } actions: {
      OnboardingSetupActionsView(state: state, chain: chain, onIntent: onIntent) {
        if !state.backupRevealed {
          Text("Reveal your phrase and write it down to continue.")
            .font(FlareTypography.bodySmall)
            .foregroundStyle(FlareColors.textSecondary)
            .frame(maxWidth: .infinity)
            .multilineTextAlignment(.center)
        }
        FlareButton(
          text: "I’ve written it down",
          action: { onIntent(OnboardingIntentReviewBackup.shared) },
          enabled: state.backupRevealed && !state.backupWords.isEmpty && !state.busy
        )
      }
    }
    .protectSensitiveContent()
    .onChange(of: shown, initial: true) { _, isShown in
      if !isShown {
        revealProgress = 0
      } else if reduceMotion {
        revealProgress = 1
      } else {
        withAnimation(.linear(duration: 1.1)) {
          revealProgress = 1
        }
      }
    }
  }

  private var phraseCard: some View {
    let rows = (wordCount + 1) / 2
    return ZStack {
      HStack(alignment: .top, spacing: 12) {
        ForEach(0..<2, id: \.self) { column in
          VStack(alignment: .leading, spacing: 0) {
            ForEach(0..<rows, id: \.self) { row in
              let index = column * rows + row
              if index < wordCount {
                phraseWordRow(
                  index: index,
                  word: index < state.backupWords.count ? state.backupWords[index] : nil
                )
              }
            }
          }
          .frame(maxWidth: .infinity, alignment: .leading)
        }
      }
      .padding(.horizontal, 20)
      .padding(.vertical, 10)

      if !shown {
        Button {
          onIntent(OnboardingIntentRevealBackup.shared)
        } label: {
          VStack(spacing: 0) {
            ZStack {
              Circle()
                .fill(FlareColors.elevated)
                .frame(width: 52, height: 52)
              if state.busy {
                ProgressView()
                  .tint(FlareColors.positive)
              } else {
                Image(systemName: "eye")
                  .font(.system(size: 20, weight: .medium))
                  .foregroundStyle(FlareColors.positive)
              }
            }
            Text("Tap to reveal")
              .font(FlareTypography.labelLarge)
              .foregroundStyle(FlareColors.textPrimary)
              .padding(.top, 12)
            Text("Make sure no one can see your screen.")
              .font(FlareTypography.bodySmall)
              .foregroundStyle(FlareColors.textTertiary)
              .padding(.top, 4)
          }
          .frame(maxWidth: .infinity, maxHeight: .infinity)
          .background(FlareColors.surface.opacity(0.88))
        }
        .buttonStyle(.flarePress)
        .disabled(state.busy)
        .accessibilityLabel("Reveal recovery phrase")
      }
    }
    .background(FlareColors.surface)
    .clipShape(RoundedRectangle(cornerRadius: FlareRadius.lg, style: .continuous))
    .overlay(
      RoundedRectangle(cornerRadius: FlareRadius.lg, style: .continuous)
        .stroke(FlareColors.borderSubtle, lineWidth: 1)
    )
  }

  private func wordRevealFraction(index: Int) -> Double {
    let start = Double(index) / Double(max(1, wordCount)) * 0.55
    let local = max(0, min(1, (revealProgress - start) / 0.45))
    return 1 - pow(1 - local, 3)
  }

  private func phraseWordRow(index: Int, word: String?) -> some View {
    let revealed = wordRevealFraction(index: index)
    return HStack(spacing: 0) {
      Text(String(format: "%02d", index + 1))
        .font(FlareTypography.labelMedium)
        .monospacedDigit()
        .foregroundStyle(FlareColors.textTertiary)
        .frame(width: 30, alignment: .leading)

      ZStack(alignment: .leading) {
        RoundedRectangle(cornerRadius: 5, style: .continuous)
          .fill(FlareColors.elevated)
          .frame(width: placeholderWidths[index % placeholderWidths.count], height: 10)
          .opacity(1 - revealed)

        if let word {
          Text(word)
            .font(FlareTypography.interFont(size: 16, weight: .medium))
            .foregroundStyle(FlareColors.textPrimary)
            .opacity(revealed)
            .offset(y: (1 - revealed) * 6)
        }
      }
    }
    .frame(height: 44)
  }
}

struct OnboardingConfirmBackupStepView: View {
  let state: OnboardingUiState
  let chain: VenueChain
  let onIntent: (OnboardingIntent) -> Void

  private var indices: [Int] {
    state.confirmationIndices.map { $0.intValue }
  }

  private var confirmed: Bool {
    guard !indices.isEmpty else { return false }
    return indices.allSatisfy { index in
      let key = KotlinInt(int: Int32(index))
      let chosen = state.confirmations[key]
      let expected = index < state.backupWords.count ? state.backupWords[index] : nil
      return chosen != nil && chosen == expected
    }
  }

  var body: some View {
    OnboardingStepLayout(
      title: "Confirm your phrase",
      subtitle: "Tap the right word for each position."
    ) {
      VStack(alignment: .leading, spacing: 28) {
        ForEach(indices, id: \.self) { index in
          let key = KotlinInt(int: Int32(index))
          let options = state.confirmationOptions[key] ?? []
          let answer = index < state.backupWords.count ? state.backupWords[index] : nil
          let chosen = state.confirmations[key]
          WordQuestionView(
            position: index + 1,
            options: options,
            answer: answer,
            chosen: chosen,
            enabled: !state.busy,
            onChoose: { word in
              onIntent(OnboardingIntentChangeConfirmation(index: Int32(index), value: word))
            }
          )
        }
      }
    } actions: {
      OnboardingSetupActionsView(state: state, chain: chain, onIntent: onIntent) {
        FlareButton(
          text: "Confirm",
          action: { onIntent(OnboardingIntentConfirmBackup.shared) },
          enabled: confirmed,
          working: state.busy
        )
      }
    }
    .protectSensitiveContent()
  }
}

private struct WordQuestionView: View {
  let position: Int
  let options: [String]
  let answer: String?
  let chosen: String?
  let enabled: Bool
  let onChoose: (String) -> Void

  @State private var missedOption: String? = nil

  var body: some View {
    VStack(alignment: .leading, spacing: 10) {
      Text("Word \(position)")
        .font(FlareTypography.labelMedium)
        .foregroundStyle(FlareColors.textSecondary)

      HStack(spacing: 8) {
        ForEach(options, id: \.self) { option in
          WordChoiceChip(
            word: option,
            correct: chosen == option,
            missed: missedOption == option,
            faded: chosen != nil && chosen != option,
            enabled: enabled && chosen == nil
          ) {
            if option == answer {
              FlareHaptics.notification(.success)
            } else {
              FlareHaptics.notification(.error)
              missedOption = option
            }
            onChoose(option)
          }
        }
      }
    }
    .task(id: missedOption) {
      guard missedOption != nil else { return }
      try? await Task.sleep(for: .milliseconds(700))
      missedOption = nil
    }
  }
}

private struct WordChoiceChip: View {
  let word: String
  let correct: Bool
  let missed: Bool
  let faded: Bool
  let enabled: Bool
  let action: () -> Void

  @Environment(\.accessibilityReduceMotion) private var reduceMotion
  @State private var shakeOffset: CGFloat = 0

  private var containerColor: Color {
    if correct { return FlareColors.positiveMuted }
    if missed { return FlareColors.negativeMuted }
    return FlareColors.surface
  }

  private var borderColor: Color {
    if correct { return FlareColors.positive }
    if missed { return FlareColors.negative }
    return FlareColors.borderDefault
  }

  private var textColor: Color {
    if correct { return FlareColors.positive }
    if missed { return FlareColors.negative }
    return FlareColors.textPrimary
  }

  var body: some View {
    Button(action: action) {
      HStack(spacing: 6) {
        if correct {
          Image(systemName: "checkmark")
            .font(.system(size: 13, weight: .semibold))
            .foregroundStyle(textColor)
        }
        Text(word)
          .font(FlareTypography.labelLarge)
          .foregroundStyle(textColor)
          .lineLimit(1)
      }
      .frame(maxWidth: .infinity)
      .frame(height: 52)
      .background(containerColor)
      .clipShape(RoundedRectangle(cornerRadius: FlareRadius.md, style: .continuous))
      .overlay(
        RoundedRectangle(cornerRadius: FlareRadius.md, style: .continuous)
          .stroke(borderColor, lineWidth: 1)
      )
      .opacity(faded ? 0.4 : 1.0)
      .offset(x: shakeOffset)
    }
    .buttonStyle(.flarePress)
    .disabled(!enabled)
    .task(id: missed) {
      guard missed, !reduceMotion else {
        shakeOffset = 0
        return
      }
      let offsets: [CGFloat] = [-8, 8, -6, 5, -2, 0]
      for value in offsets {
        withAnimation(.linear(duration: 0.055)) {
          shakeOffset = value
        }
        try? await Task.sleep(for: .milliseconds(55))
      }
    }
  }
}
