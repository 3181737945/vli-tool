package com.linlang.vli

import org.json.JSONObject
import java.security.SecureRandom

/** 本机生成的设备标识，生成一次后持久保存。 */
data class DeviceProfile(
    val guid: String,
    val qimei36: String,
    val h38: String
) {
    fun toJson(): JSONObject = JSONObject()
        .put("guid", guid)
        .put("qimei36", qimei36)
        .put("h38", h38)

    companion object {
        fun generate(): DeviceProfile = DeviceProfile(
            guid = randomHex(32),
            qimei36 = randomHex(38),
            h38 = randomHex(38)
        )

        fun fromJson(json: JSONObject): DeviceProfile? {
            val guid = json.optString("guid")
            val qimei36 = json.optString("qimei36")
            val h38 = json.optString("h38")
            if (guid.isEmpty() || qimei36.isEmpty() || h38.isEmpty()) return null
            return DeviceProfile(guid, qimei36, h38)
        }

        private fun randomHex(count: Int): String {
            val digits = "0123456789abcdef"
            val random = SecureRandom()
            val builder = StringBuilder(count)
            repeat(count) { builder.append(digits[random.nextInt(digits.length)]) }
            return builder.toString()
        }
    }
}

/** 登录后保存的会话。cookie 字典原样保存在本机，不经过任何服务器。 */
data class SessionInfo(
    val cookies: MutableMap<String, String>,
    val nickname: String,
    val avatarURL: String,
    val role: String,
    var vuid: String,
    val loginTimestamp: Double
) {
    fun toJson(): JSONObject {
        val cookieJson = JSONObject()
        for ((key, value) in cookies) cookieJson.put(key, value)
        return JSONObject()
            .put("cookies", cookieJson)
            .put("nickname", nickname)
            .put("avatarURL", avatarURL)
            .put("role", role)
            .put("vuid", vuid)
            .put("loginTimestamp", loginTimestamp)
    }

    companion object {
        fun fromJson(json: JSONObject): SessionInfo? {
            val cookieJson = json.optJSONObject("cookies") ?: return null
            val cookies = mutableMapOf<String, String>()
            val keys = cookieJson.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                cookies[key] = cookieJson.optString(key)
            }
            if (cookies.isEmpty()) return null
            return SessionInfo(
                cookies = cookies,
                nickname = json.optString("nickname", "腾讯视频用户"),
                avatarURL = json.optString("avatarURL"),
                role = json.optString("role"),
                vuid = json.optString("vuid"),
                loginTimestamp = json.optDouble("loginTimestamp", 0.0)
            )
        }
    }
}

/** 可购买的短剧（固定两部）。 */
data class Drama(
    val title: String,
    val cid: String,
    val hlwOfferID: Int,
    val paidFromSet: Int,
    val paidToSet: Int
) {
    companion object {
        val all: List<Drama> = listOf(
            Drama(title = "致命的她", cid = "mzc003patmercdo", hlwOfferID = 457307, paidFromSet = 11, paidToSet = 83),
            Drama(title = "朴秘书，你要怎样啦", cid = "mzc0037w5w8565y", hlwOfferID = 457307, paidFromSet = 11, paidToSet = 82)
        )
    }
}

/** 单集信息。 */
data class Episode(
    val vid: String,
    val set: Int,
    val title: String
)

/** V 力值与会员状态。 */
data class GrowthInfo(
    val totalScore: Int?,
    val level: Int?,
    val monthScore: Int?,
    val monthLimit: Int?,
    val isSVIP: Boolean,
    val isVIP: Boolean
) {
    /** 每买一集预计增加的成长值；未识别到会员状态时返回 null。 */
    val growthPerEpisode: Int?
        get() = when {
            isSVIP -> 22
            isVIP -> 20
            else -> null
        }

    val membershipText: String
        get() = when {
            isSVIP -> "SVIP"
            isVIP -> "VIP"
            else -> "未识别"
        }
}

/** 钻石余额。1 钻石 = 0.01 元。 */
data class BalanceInfo(
    val count: Int,
    val displayCount: String?
) {
    val yuanText: String
        get() = String.format(java.util.Locale.US, "%.2f", count / 100.0)
}

/** 上一次购买的汇总，保存在本机。 */
data class BuyRunSummary(
    val finishedAt: Double,
    val dramaTitle: String,
    val boughtCount: Int,
    val skippedCount: Int,
    val failedCount: Int,
    val spentDiamonds: Int,
    val growthDelta: Int?,
    val stopReason: String
) {
    fun toJson(): JSONObject {
        val json = JSONObject()
            .put("finishedAt", finishedAt)
            .put("dramaTitle", dramaTitle)
            .put("boughtCount", boughtCount)
            .put("skippedCount", skippedCount)
            .put("failedCount", failedCount)
            .put("spentDiamonds", spentDiamonds)
            .put("stopReason", stopReason)
        if (growthDelta != null) json.put("growthDelta", growthDelta)
        return json
    }

    companion object {
        fun fromJson(json: JSONObject): BuyRunSummary = BuyRunSummary(
            finishedAt = json.optDouble("finishedAt", 0.0),
            dramaTitle = json.optString("dramaTitle"),
            boughtCount = json.optInt("boughtCount", 0),
            skippedCount = json.optInt("skippedCount", 0),
            failedCount = json.optInt("failedCount", 0),
            spentDiamonds = json.optInt("spentDiamonds", 0),
            growthDelta = if (json.has("growthDelta")) json.optInt("growthDelta") else null,
            stopReason = json.optString("stopReason")
        )
    }
}

/** 查价结果。 */
sealed class PriceCheckResult {
    data class Available(val priceText: String?) : PriceCheckResult()
    object AlreadyOwned : PriceCheckResult()
    data class Failed(val message: String) : PriceCheckResult()
}

/** 面向用户的错误，message 直接展示。 */
class AppException(message: String) : Exception(message)
