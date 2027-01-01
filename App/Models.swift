import Foundation

/// 本机生成的设备标识，生成一次后持久保存。
struct DeviceProfile: Codable, Equatable {
    var guid: String
    var qimei36: String
    var h38: String

    static func generate() -> DeviceProfile {
        DeviceProfile(
            guid: randomHex(count: 32),
            qimei36: randomHex(count: 38),
            h38: randomHex(count: 38)
        )
    }

    private static func randomHex(count: Int) -> String {
        let digits: [Character] = Array("0123456789abcdef")
        var result = ""
        result.reserveCapacity(count)
        for _ in 0..<count {
            let index = Int.random(in: 0..<digits.count)
            result.append(digits[index])
        }
        return result
    }
}

/// 登录后保存的会话。cookie 字典原样存入钥匙串，不经过任何服务器。
struct SessionInfo: Codable, Equatable {
    var cookies: [String: String]
    var nickname: String
    var avatarURL: String
    var role: String
    var vuid: String
    var loginTimestamp: Double
}

/// 可购买的短剧（固定两部）。
struct Drama: Identifiable, Hashable {
    var id: String { cid }
    let title: String
    let cid: String
    let hlwOfferID: Int
    let paidFromSet: Int

    static let all: [Drama] = [
        Drama(title: "致命的她", cid: "mzc003patmercdo", hlwOfferID: 457307, paidFromSet: 11),
        Drama(title: "朴秘书，你要怎样啦", cid: "mzc0037w5w8565y", hlwOfferID: 457307, paidFromSet: 11)
    ]
}

/// 单集信息。
struct Episode: Identifiable, Hashable {
    var id: String { vid }
    let vid: String
    let set: Int
    let title: String
}

/// V 力值与会员状态。
struct GrowthInfo: Equatable {
    var totalScore: Int?
    var level: Int?
    var monthScore: Int?
    var monthLimit: Int?
    var isSVIP: Bool
    var isVIP: Bool

    /// 每买一集预计增加的成长值；未识别到会员状态时返回 nil。
    var growthPerEpisode: Int? {
        if isSVIP { return 22 }
        if isVIP { return 20 }
        return nil
    }

    var membershipText: String {
        if isSVIP { return "SVIP" }
        if isVIP { return "VIP" }
        return "未识别"
    }
}

/// 钻石余额。1 钻石 = 0.01 元。
struct BalanceInfo: Equatable {
    var count: Int
    var displayCount: String?

    var yuanText: String {
        String(format: "%.2f", Double(count) / 100.0)
    }
}

/// 上一次购买的汇总，保存在本机。
struct BuyRunSummary: Codable, Equatable {
    var finishedAt: Double
    var dramaTitle: String
    var boughtCount: Int
    var skippedCount: Int
    var failedCount: Int
    var spentDiamonds: Int
    var growthDelta: Int?
    var stopReason: String

    var finishedDate: Date {
        Date(timeIntervalSince1970: finishedAt)
    }
}

/// 查价结果。
enum PriceCheckResult: Equatable {
    case available(priceText: String?)
    case alreadyOwned
    case failed(message: String)
}

enum AppError: LocalizedError {
    case message(String)
    case invalidURL
    case emptyResponse

    var errorDescription: String? {
        switch self {
        case .message(let text):
            return text
        case .invalidURL:
            return "请求地址生成失败"
        case .emptyResponse:
            return "服务器没有返回数据"
        }
    }
}
