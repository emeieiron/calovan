import Foundation

enum FlareTab: Int, CaseIterable, Hashable {
  case markets = 0
  case portfolio = 1
  case activity = 2
  case account = 3

  var title: String {
    switch self {
    case .markets: "Markets"
    case .portfolio: "Portfolio"
    case .activity: "Activity"
    case .account: "Account"
    }
  }

  var systemImage: String {
    switch self {
    case .markets: "chart.line.uptrend.xyaxis"
    case .portfolio: "briefcase"
    case .activity: "clock.arrow.circlepath"
    case .account: "person.crop.circle"
    }
  }

  var selectedSystemImage: String {
    switch self {
    case .markets: "chart.line.uptrend.xyaxis"
    case .portfolio: "briefcase.fill"
    case .activity: "clock.arrow.circlepath"
    case .account: "person.crop.circle.fill"
    }
  }
}

enum FlareRoute: Hashable {
  case trade(marketAddress: String?, roomId: String?)
  case predictionDetail(eventId: String, marketId: String?)
  case position(market: String)
  case settings
  case accountSetup(mode: String, profileId: String?)

  var isDetailPage: Bool { true }
}
