import Foundation

/// The two places the app lives, switched by the portal pill. Each keeps its own stack.
enum FlareTab: Int, CaseIterable, Hashable {
  case markets = 0
  case portfolio = 1
}

enum FlareRoute: Hashable {
  case trade(marketAddress: String?, roomId: String?)
  case predictionDetail(eventId: String, marketId: String?)
  case position(market: String)
  case activity
  case account
  case settings
  case accountSetup(mode: String, profileId: String?)

  var isDetailPage: Bool { true }
}
