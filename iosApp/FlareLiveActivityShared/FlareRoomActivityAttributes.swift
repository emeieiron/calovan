import ActivityKit
import Foundation

/// ActivityKit payload shared between the main `Flare` app target and `FlareLiveActivityExtension`.
/// Static attributes identify the live room session; `ContentState` streams live market price,
/// voice presence, active speaker, open position ROE, and trade/alert callouts.
public struct FlareRoomActivityAttributes: ActivityAttributes, Sendable {
  public struct ContentState: Codable, Hashable, Sendable {
    public let marketSymbol: String
    public let marketId: String?
    public let markPriceText: String
    public let compactPriceText: String
    public let changePercent24h: Double?
    public let connected: Bool
    public let participantCount: Int
    public let activeSpeakerName: String?
    public let activeSpeakerIsSelf: Bool
    public let micMuted: Bool
    public let voiceConnected: Bool
    public let unmutedCount: Int
    public let selfPositionLabel: String?
    public let selfPositionRoePercent: Double?
    public let calloutHeadline: String?
    public let calloutIsPositive: Bool?
    public let avatarSeeds: [Int32]
    public let activeSpeakerSeed: Int32?

    public init(
      marketSymbol: String,
      marketId: String? = nil,
      markPriceText: String = "",
      compactPriceText: String = "",
      changePercent24h: Double? = nil,
      connected: Bool = true,
      participantCount: Int = 1,
      activeSpeakerName: String? = nil,
      activeSpeakerIsSelf: Bool = false,
      micMuted: Bool = true,
      voiceConnected: Bool = false,
      unmutedCount: Int = 0,
      selfPositionLabel: String? = nil,
      selfPositionRoePercent: Double? = nil,
      calloutHeadline: String? = nil,
      calloutIsPositive: Bool? = nil,
      avatarSeeds: [Int32] = [],
      activeSpeakerSeed: Int32? = nil
    ) {
      self.marketSymbol = marketSymbol
      self.marketId = marketId
      self.markPriceText = markPriceText
      self.compactPriceText = compactPriceText
      self.changePercent24h = changePercent24h
      self.connected = connected
      self.participantCount = max(1, participantCount)
      self.activeSpeakerName = activeSpeakerName
      self.activeSpeakerIsSelf = activeSpeakerIsSelf
      self.micMuted = micMuted
      self.voiceConnected = voiceConnected
      self.unmutedCount = max(0, unmutedCount)
      self.selfPositionLabel = selfPositionLabel
      self.selfPositionRoePercent = selfPositionRoePercent
      self.calloutHeadline = calloutHeadline
      self.calloutIsPositive = calloutIsPositive
      self.avatarSeeds = Array(avatarSeeds.prefix(3))
      self.activeSpeakerSeed = activeSpeakerSeed
    }
  }

  public let roomId: String
  public let venueId: String
  public let venueName: String
  public let startedAt: Date

  public init(
    roomId: String,
    venueId: String,
    venueName: String,
    startedAt: Date = Date()
  ) {
    self.roomId = roomId
    self.venueId = venueId
    self.venueName = venueName
    self.startedAt = startedAt
  }

  /// Builds a `calovan://room/...` deep link accepted by `TradeRoomInviteKt.parseRoomInvite`.
  public func deepLinkURL(marketId: String?) -> URL? {
    var components = URLComponents()
    components.scheme = "calovan"
    components.host = "room"
    components.path = "/\(roomId)"
    var items: [URLQueryItem] = []
    let cleanVenue = venueId.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
    if !cleanVenue.isEmpty {
      items.append(URLQueryItem(name: "venue", value: cleanVenue))
    }
    if let marketId, !marketId.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
      items.append(URLQueryItem(name: "market", value: marketId))
    }
    if !items.isEmpty {
      components.queryItems = items
    }
    return components.url
  }
}

/// Pure-Swift formatting & deterministic identicon helpers shared across app & widget targets.
public enum CalovanRoomActivityFormatter {
  /// Compact price fit for Dynamic Island compact trailing (e.g. `$84.2K`, `$1.54K`, `$61.94`).
  public static func compactPrice(_ value: Double) -> String {
    guard value.isFinite, value > 0 else { return "" }
    switch value {
    case 100_000...:
      return String(format: "$%.0fK", value / 1_000)
    case 10_000...:
      return String(format: "$%.1fK", value / 1_000)
    case 1_000...:
      return String(format: "$%.2fK", value / 1_000)
    case 10...:
      return String(format: "$%.2f", value)
    case 1...:
      return String(format: "$%.2f", value)
    case 0.01...:
      return String(format: "$%.3f", value)
    default:
      return String(format: "$%.4f", value)
    }
  }

  /// Full tabular mark price for Lock Screen and expanded Dynamic Island.
  public static func markPrice(_ value: Double) -> String {
    guard value.isFinite, value > 0 else { return "" }
    let formatter: NumberFormatter
    switch value {
    case 1_000...: formatter = thousandsPriceFormatter
    case 10...: formatter = tensPriceFormatter
    case 1...: formatter = unitPriceFormatter
    case 0.01...: formatter = centsPriceFormatter
    default: formatter = subCentPriceFormatter
    }
    return formatter.string(from: NSNumber(value: value)) ?? compactPrice(value)
  }

  private static let thousandsPriceFormatter = priceFormatter(fractionDigits: 2...2)
  private static let tensPriceFormatter = priceFormatter(fractionDigits: 2...3)
  private static let unitPriceFormatter = priceFormatter(fractionDigits: 3...4)
  private static let centsPriceFormatter = priceFormatter(fractionDigits: 4...5)
  private static let subCentPriceFormatter = priceFormatter(fractionDigits: 5...6)

  private static func priceFormatter(fractionDigits: ClosedRange<Int>) -> NumberFormatter {
    let formatter = NumberFormatter()
    formatter.numberStyle = .currency
    formatter.currencySymbol = "$"
    formatter.locale = Locale(identifier: "en_US")
    formatter.usesGroupingSeparator = true
    formatter.groupingSeparator = ","
    formatter.decimalSeparator = "."
    formatter.minimumFractionDigits = fractionDigits.lowerBound
    formatter.maximumFractionDigits = fractionDigits.upperBound
    return formatter
  }

  public static func signedPercent(_ value: Double, compact: Bool = false) -> String {
    guard value.isFinite else { return "" }
    let sign = value >= 0 ? "+" : "−"
    let mag = abs(value)
    if compact {
      return mag >= 100
        ? String(format: "%@%.0f%%", sign, mag)
        : String(format: "%@%.1f%%", sign, mag)
    }
    return String(format: "%@%.2f%%", sign, mag)
  }

  public static func deltaBadge(_ value: Double) -> String {
    guard value.isFinite else { return "" }
    let arrow = value >= 0 ? "▲" : "▼"
    return String(format: "%@ %.2f%%", arrow, abs(value))
  }

  /// Matches `TradeRoomPresentationKt.roomAvatarAccentIndex` bit-for-bit.
  public static func avatarAccentIndex(seed: Int32, paletteSize: Int) -> Int {
    guard paletteSize > 0 else { return 0 }
    let positive = Int(seed & 0x7FFF_FFFF)
    return positive % paletteSize
  }

  /// Matches `TradeRoomPresentationKt.roomIdenticonBits` bit-for-bit.
  public static func identiconBits(seed: Int32) -> Int32 {
    var h = seed &* Int32(bitPattern: 0x9E37_79B9)
    h = h ^ Int32(bitPattern: UInt32(bitPattern: h) >> 16)
    h = h &* Int32(bitPattern: 0x85EB_CA6B)
    h = h ^ Int32(bitPattern: UInt32(bitPattern: h) >> 13)
    var mask = h & 0x7FFF
    if mask.nonzeroBitCount < 6 {
      mask = mask | 0x2AD5
    }
    return mask
  }
}
