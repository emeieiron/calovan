import Foundation

/// The two places the app lives, switched by the portal pill. Each keeps its own stack.
enum FlareTab: Int, CaseIterable, Hashable {
  case markets = 0
  case portfolio = 1
}

enum FlareRoute: Hashable {
  case trade(canonicalId: String?, venueId: String, marketAddress: String?, roomId: String?)
  case predictionDetail(eventId: String, marketId: String?)
  case position(venueId: String, market: String)
  case activity
  case account
  case settings

  var isDetailPage: Bool { true }
}

struct AccountSetupPresentation: Identifiable, Hashable {
  let id = UUID()
  let venueId: String
  let mode: String
  let profileId: String?
}

enum VenueSheetKind: Hashable {
  case receive
  case funding
  case withdraw
}

struct VenueSheetPresentation: Identifiable, Hashable {
  let id = UUID()
  let venueId: String
  let kind: VenueSheetKind
}
