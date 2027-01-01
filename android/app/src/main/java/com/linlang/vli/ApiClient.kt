package com.linlang.vli

import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * 与腾讯视频接口通信的客户端，与 iOS 版 APIClient 1:1 对齐。
 * cookie 全部手动管理：每个请求显式拼 Cookie 头，不用系统 CookieManager，
 * 避免无关 cookie 被带进来。所有方法都是阻塞调用，必须在后台线程执行。
 */
class ApiClient {

    companion object {
        private const val DESKTOP_USER_AGENT =
            "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36"

        private const val MOBILE_USER_AGENT =
            "Mozilla/5.0 (iPhone; CPU iPhone OS 16_1 like Mac OS X) AppleWebKit/537.51.1 " +
                "(KHTML, like Gecko) Mobile/11A465 QQLiveBrowser/9.02.20 AppType/UN " +
                "WebKitCore/WKWebView iOS cellPhone/iPhone 13 pro max AppBuild/25992 " +
                "ua_vversion_name/9.02.20.25992"

        private const val APP_VERSION = "9.02.20.25992"
    }

    // MARK: - 基础请求

    private class RawResponse(
        val bodyText: String,
        val headers: Map<String, String>
    ) {
        val json: JSONObject? get() = JsonHelper.parseObject(bodyText)
    }

    private fun perform(
        urlText: String,
        method: String,
        headers: Map<String, String>,
        jsonBody: JSONObject? = null
    ): RawResponse {
        val connection = try {
            URL(urlText).openConnection() as HttpURLConnection
        } catch (e: Exception) {
            throw AppException("请求地址生成失败")
        }
        try {
            connection.requestMethod = method
            connection.connectTimeout = 30_000
            connection.readTimeout = 30_000
            connection.instanceFollowRedirects = true
            connection.useCaches = false
            for ((key, value) in headers) {
                connection.setRequestProperty(key, value)
            }
            if (jsonBody != null) {
                if (!headers.containsKey("Content-Type")) {
                    connection.setRequestProperty("Content-Type", "application/json")
                }
                val bytes = jsonBody.toString().toByteArray(Charsets.UTF_8)
                connection.doOutput = true
                connection.setFixedLengthStreamingMode(bytes.size)
                connection.outputStream.use { it.write(bytes) }
            }
            val status = connection.responseCode
            if (status !in 200..299) {
                throw AppException("请求失败（HTTP $status）")
            }
            val text = connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            val responseHeaders = mutableMapOf<String, String>()
            for ((key, values) in connection.headerFields) {
                if (key != null && values.isNotEmpty()) {
                    responseHeaders[key.lowercase()] = values[0]
                }
            }
            return RawResponse(text, responseHeaders)
        } catch (e: AppException) {
            throw e
        } catch (e: IOException) {
            throw AppException("网络请求失败：${e.message ?: "请检查网络"}")
        } finally {
            connection.disconnect()
        }
    }

    /**
     * 拼 Cookie 头：只保留 ASCII 内容，含中文等非 ASCII 的值直接丢弃，
     * 避免请求头编码出错。
     */
    private fun cookieHeader(cookies: Map<String, String>): String {
        return cookies.entries
            .filter { (key, value) ->
                key != "video_appid" &&
                    value.isNotEmpty() &&
                    key.all { it.code < 128 && it != ';' && it != '=' } &&
                    value.all { it.code < 128 && it != ';' && it != '\n' && it != '\r' }
            }
            .sortedBy { it.key }
            .joinToString("; ") { "${it.key}=${it.value}" }
    }

    private fun desktopHeaders(cookies: Map<String, String>): Map<String, String> = mapOf(
        "User-Agent" to DESKTOP_USER_AGENT,
        "Origin" to "https://v.qq.com",
        "Referer" to "https://v.qq.com/",
        "Cookie" to cookieHeader(cookies)
    )

    private fun guidCookies(device: DeviceProfile): Map<String, String> = mapOf(
        "video_guid" to device.guid,
        "qq_domain_video_guid_verify" to device.guid
    )

    /** 会员/购买类接口用的移动端请求头：在登录 cookie 基础上补设备字段。 */
    private fun mobileHeaders(
        session: SessionInfo,
        device: DeviceProfile,
        refererPath: String
    ): Map<String, String> {
        val nowMillis = System.currentTimeMillis()
        val nowSeconds = nowMillis / 1000
        val cookies = HashMap(session.cookies)
        cookies["guid"] = device.guid
        cookies["vdevice_qimei36"] = device.qimei36
        cookies["_qimei_q36"] = device.qimei36
        cookies["_qimei_h38"] = device.h38
        cookies["app_ver"] = APP_VERSION
        cookies["call_type"] = "1"
        cookies["deviceModel"] = "iPhone%2013%20pro%20max"
        cookies["systemVersion"] = "16.1"
        cookies["vversion_platform_version"] =
            "sysver=ios16.1&device=iPhone&modify_time=&lang=zh_CN"
        cookies["ctime"] = nowMillis.toString()
        cookies["us_stamp"] = (nowMillis - 200000).toString()
        cookies["usid"] = nowMillis.toString() + "823"
        cookies["ussn"] = "1696418039000140"
        cookies["qad_device_platform"] = "5"
        cookies["v_login_time_init"] = nowSeconds.toString()
        cookies["v_next_refresh_time"] = "7200"
        cookies["v_role"] = "0"
        cookies["p_vuserid"] = "0"
        cookies["isDarkMode"] = "0"
        cookies["recommend_setting_code"] = "16"
        cookies["recommend_switch_value"] = "0"
        cookies["skp_mode"] = "0"
        cookies["video_guid"] = device.guid
        cookies["qq_domain_video_guid_verify"] = device.guid
        cookies.remove("video_appid")
        return mapOf(
            "User-Agent" to MOBILE_USER_AGENT,
            "Origin" to "https://film.video.qq.com",
            "Referer" to "https://film.video.qq.com" + refererPath,
            "Accept" to "application/json, text/plain, */*",
            "Cookie" to cookieHeader(cookies)
        )
    }

    // MARK: - 登录

    class QRCodeTicket(
        val qrCodeID: String,
        val expireTime: Int,
        val authURL: String,
        val deadlineMillis: Long
    )

    fun generateQRCode(device: DeviceProfile): QRCodeTicket {
        val urlText = "https://pbaccess.video.qq.com/trpc.anywhere_door.account.QRCode/GenQRCode" +
            "?video_appid=3000010&vversion_platform=2&vdevice_guid=${device.guid}"
        val body = JSONObject()
            .put("qrcode_id_type", 1)
            .put("last_qr_code_id", "")
        val response = perform(urlText, "POST", desktopHeaders(guidCookies(device)), body)
        val json = response.json
        val qrCodeID = JsonHelper.findString(json, listOf("qr_code_id"))
            ?: throw AppException(
                "生成授权链接失败：${JsonHelper.serverMessage(json) ?: "没有拿到授权编号"}"
            )
        val expireTime = JsonHelper.findInt(json, listOf("expire_time")) ?: 0
        val authURL = "https://m.v.qq.com/z/app/auth-page/index.html" +
            "?qr_code_id=${JsonHelper.urlEncoded(qrCodeID)}" +
            "&qr_expire_at=${expireTime.toLong() * 1000}" +
            "&_pc=web&_env=&ovscroll=1&hideLoading=true&hideMoreButton=1"
        // expire_time 正常是秒级时间戳；若返回的是时长（较小数值），按时长理解倒计时。
        val now = System.currentTimeMillis()
        val deadline = when {
            expireTime > 1_000_000_000 -> expireTime.toLong() * 1000
            expireTime > 0 -> now + expireTime.toLong() * 1000
            else -> now + 600_000
        }
        return QRCodeTicket(qrCodeID, expireTime, authURL, deadline)
    }

    /** 查询授权状态，返回原始状态文字（用于界面调试行与变化检测）。 */
    fun qrCodeStatus(qrCodeID: String, device: DeviceProfile): String {
        val urlText = "https://pbaccess.video.qq.com/trpc.anywhere_door.account.QRCode/QRCodeStatus" +
            "?video_appid=3000010&vversion_platform=2"
        val body = JSONObject().put("qr_code_id", qrCodeID)
        val response = perform(urlText, "POST", desktopHeaders(guidCookies(device)), body)
        val json = response.json ?: throw AppException("服务器没有返回数据")
        JsonHelper.findString(json, listOf("status"))?.let { return it }
        // 没找到 status 字段时，把顶层键名拼出来方便排查，但不中断轮询。
        val keys = mutableListOf<String>()
        val iterator = json.keys()
        while (iterator.hasNext()) keys.add(iterator.next())
        return "unknown(${keys.sorted().joinToString(",")})"
    }

    /** 用已确认的授权编号换取登录会话。 */
    fun login(qrCodeID: String, device: DeviceProfile): SessionInfo {
        val urlText = "https://pbaccess.video.qq.com/trpc.anywhere_door.account.WebAccount/Login" +
            "?video_appid=3000010"
        val body = JSONObject()
            .put(
                "device_info", JSONObject()
                    .put("platform", "2")
                    .put("guid", device.guid)
                    .put("appid", "3000010")
                    .put("version", "2.130.0")
            )
            .put(
                "login_request", JSONObject()
                    .put("login_type", 4)
                    .put(
                        "sign_info", JSONObject()
                            .put("sign", "")
                            .put("original_data", "")
                            .put("h38", "")
                            .put("qimei36", "")
                    )
                    .put(
                        "qr_code_login_request", JSONObject()
                            .put("qr_code_id", qrCodeID)
                            .put("qq_app_id", "101483052")
                            .put("wx_app_id", "wx5ed58254bc0d6b7f")
                    )
            )
        val response = perform(urlText, "POST", desktopHeaders(guidCookies(device)), body)
        val json = response.json ?: throw AppException("服务器没有返回数据")
        val loginResponse = JsonHelper.findValue(json, "login_response") ?: json
        val vuSession = JsonHelper.findString(
            loginResponse, listOf("vusession", "v_vusession", "vqq_vusession")
        ) ?: throw AppException(
            "登录未完成：${JsonHelper.serverMessage(json) ?: "还没有确认授权"}"
        )
        val vuRefresh = JsonHelper.findString(loginResponse, listOf("vurefresh", "v_vurefresh")) ?: ""
        val vuid = JsonHelper.findString(
            loginResponse, listOf("vuid", "vuserid", "v_vuserid", "vqq_vuserid")
        ) ?: ""
        val nickname = JsonHelper.findString(loginResponse, listOf("user_nick", "nick")) ?: "腾讯视频用户"
        val avatar = JsonHelper.findString(loginResponse, listOf("user_head", "head")) ?: ""
        val role = JsonHelper.findString(loginResponse, listOf("role")) ?: ""
        val thirdAppID = JsonHelper.findString(loginResponse, listOf("app_id", "appid")) ?: ""
        val thirdOpenID = JsonHelper.findString(loginResponse, listOf("open_id", "openid")) ?: ""
        val accessToken = JsonHelper.findString(loginResponse, listOf("access_token")) ?: ""

        val nowSeconds = System.currentTimeMillis() / 1000
        val cookies = mutableMapOf<String, String>()
        if (vuid.isNotEmpty()) {
            cookies["vuserid"] = vuid
            cookies["v_vuserid"] = vuid
            cookies["vqq_vuserid"] = vuid
        }
        cookies["vusession"] = vuSession
        cookies["v_vusession"] = vuSession
        cookies["vqq_vusession"] = vuSession
        if (vuRefresh.isNotEmpty()) {
            cookies["v_vurefresh"] = vuRefresh
        }
        cookies["main_login"] = "qq"
        cookies["v_main_login"] = "qq"
        if (role.isNotEmpty()) {
            cookies["role"] = role
            cookies["v_role"] = role
        }
        cookies["p_vuserid"] = "0"
        cookies["v_p_vuserid"] = "0"
        if (thirdAppID.isNotEmpty()) {
            cookies["appid"] = thirdAppID
            cookies["v_t_appid"] = thirdAppID
            cookies["vqq_appid"] = thirdAppID
        }
        if (thirdOpenID.isNotEmpty()) {
            cookies["openid"] = thirdOpenID
            cookies["v_t_openid"] = thirdOpenID
            cookies["vqq_openid"] = thirdOpenID
        }
        if (accessToken.isNotEmpty()) {
            cookies["access_token"] = accessToken
            cookies["v_t_access_token"] = accessToken
            cookies["vqq_access_token"] = accessToken
        }
        cookies["video_platform"] = "5"
        cookies["v_login_time_init"] = nowSeconds.toString()
        cookies["last_refresh_time"] = nowSeconds.toString()
        cookies["next_refresh_time"] = "7200"
        cookies["v_next_refresh_time"] = "7200"
        cookies["video_guid"] = device.guid
        cookies["qq_domain_video_guid_verify"] = device.guid

        return SessionInfo(
            cookies = cookies,
            nickname = nickname,
            avatarURL = avatar,
            role = role,
            vuid = vuid,
            loginTimestamp = System.currentTimeMillis() / 1000.0
        )
    }

    /** 续期会话。只在打开应用时与手动点击时调用，不做后台任务。 */
    fun refresh(session: SessionInfo, device: DeviceProfile): SessionInfo {
        val urlText =
            "https://pbaccess.video.qq.com/trpc.video_account_login.web_login_trpc.WebLoginTrpc/NewRefresh" +
                "?video_appid=3000010&vversion_platform=2"
        val body = JSONObject().put("type", "qq")
        val response = perform(urlText, "POST", desktopHeaders(session.cookies), body)
        val json = response.json ?: throw AppException("服务器没有返回数据")
        // 在副本上修改，失败时不污染现有会话。
        val updated = session.copy(cookies = HashMap(session.cookies))
        var changed = false
        JsonHelper.findString(json, listOf("vusession", "v_vusession", "vqq_vusession"))?.let {
            updated.cookies["vusession"] = it
            updated.cookies["v_vusession"] = it
            updated.cookies["vqq_vusession"] = it
            changed = true
        }
        JsonHelper.findString(json, listOf("vurefresh", "v_vurefresh"))?.let {
            updated.cookies["v_vurefresh"] = it
            changed = true
        }
        JsonHelper.findString(json, listOf("access_token", "v_t_access_token", "vqq_access_token"))?.let {
            updated.cookies["access_token"] = it
            updated.cookies["v_t_access_token"] = it
            updated.cookies["vqq_access_token"] = it
            changed = true
        }
        JsonHelper.findString(json, listOf("vuserid", "vuid", "v_vuserid", "vqq_vuserid"))?.let {
            updated.cookies["vuserid"] = it
            updated.cookies["v_vuserid"] = it
            updated.cookies["vqq_vuserid"] = it
            updated.vuid = it
            changed = true
        }
        if (!changed) {
            val code = JsonHelper.findInt(json, listOf("code", "ret", "retcode"))
            if (code != null && code != 0) {
                throw AppException("续期失败：${JsonHelper.serverMessage(json) ?: "错误码 $code"}")
            }
            // 没有返回新字段但也没有报错，视为沿用原会话。
        } else {
            updated.cookies["last_refresh_time"] = (System.currentTimeMillis() / 1000).toString()
            updated.cookies["next_refresh_time"] = "7200"
            updated.cookies["v_next_refresh_time"] = "7200"
        }
        updated.cookies.remove("video_appid")
        return updated
    }

    // MARK: - 余额与成长值

    fun diamondBalance(session: SessionInfo, device: DeviceProfile): BalanceInfo {
        val rpcData = JSONObject()
            .put("coin_type", 1)
            .put("platform", 5)
            .put("callerid", "1000005")
        val encoded = JsonHelper.urlEncoded(JsonHelper.jsonString(rpcData))
        val urlText =
            "https://vip.video.qq.com/rpc/trpc.vdiamond.diamond_balance.DiamondBalance/GetCoinsBalance" +
                "?rpc_data=$encoded"
        val response = perform(
            urlText, "GET",
            mobileHeaders(session, device, "/h5/buy/drama.html")
        )
        val json = response.json ?: throw AppException("服务器没有返回数据")
        val coinList = JsonHelper.findValue(json, "coinlist") as? JSONArray
        val first = coinList?.optJSONObject(0)
        val count = JsonHelper.intValue(first?.opt("count"))
            ?: throw AppException(
                "读取钻石余额失败：${JsonHelper.serverMessage(json) ?: "没有返回余额"}"
            )
        return BalanceInfo(count, JsonHelper.stringValue(first?.opt("display_count")))
    }

    fun growth(session: SessionInfo, device: DeviceProfile): GrowthInfo {
        val merged = JSONObject()
        var lastError: Exception? = null
        for (type in listOf(1, 2)) {
            val urlText = "https://vip.video.qq.com/fcgi-bin/comm_cgi" +
                "?name=spp_vscore_user_mashup&type=$type&otype=xjson"
            try {
                val response = perform(
                    urlText, "GET",
                    mobileHeaders(session, device, "/x/grade/")
                )
                val json = response.json
                if (json != null) {
                    mergeMissing(merged, json)
                    // data 层里的字段也摊平一份，方便后面统一查找。
                    json.optJSONObject("data")?.let { mergeMissing(merged, it) }
                }
            } catch (e: Exception) {
                lastError = e
            }
        }
        if (merged.length() == 0 && lastError != null) {
            throw lastError
        }

        var totalScore: Int? = null
        var level: Int? = null
        val scoreInfo = JsonHelper.findValue(merged, "lscore_info") as? JSONObject
        if (scoreInfo != null) {
            totalScore = JsonHelper.intValue(scoreInfo.opt("score"))
            level = JsonHelper.intValue(scoreInfo.opt("level"))
        }
        var monthScore = JsonHelper.intValue(JsonHelper.findValue(merged, "lscore_month"))
        if (monthScore == null) {
            val monthDict = JsonHelper.findValue(merged, "lscore_month") as? JSONObject
            if (monthDict != null) {
                monthScore = JsonHelper.intValue(monthDict.opt("score"))
                    ?: JsonHelper.intValue(monthDict.opt("value"))
            }
        }
        val monthLimit = JsonHelper.intValue(JsonHelper.findValue(merged, "lscore_month_limit"))

        var isSVIP = false
        var isVIP = false
        val vipStatus = JsonHelper.findValue(merged, "vip_status") as? JSONObject
        if (vipStatus != null) {
            isSVIP = JsonHelper.boolValue(vipStatus.opt("svip"))
            isVIP = JsonHelper.boolValue(vipStatus.opt("hvip")) ||
                JsonHelper.boolValue(vipStatus.opt("vip"))
        }
        if (isSVIP) isVIP = true
        return GrowthInfo(totalScore, level, monthScore, monthLimit, isSVIP, isVIP)
    }

    private fun mergeMissing(target: JSONObject, source: JSONObject) {
        val keys = source.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            if (!target.has(key)) target.put(key, source.opt(key))
        }
    }

    // MARK: - 剧集与购买

    fun episodes(drama: Drama, session: SessionInfo, device: DeviceProfile): List<Episode> {
        val urlText = "https://vip.video.qq.com/fcgi-bin/comm_cgi" +
            "?name=select_episode&cmd=25421&otype=xjson" +
            "&cid=${JsonHelper.urlEncoded(drama.cid)}" +
            "&vid=l3559dosgly&plat=7&callerid=1000005" +
            "&version=$APP_VERSION&guid=${device.guid}&isMiniVids=true"
        val response = perform(
            urlText, "GET",
            mobileHeaders(session, device, "/h5/buy/drama.html")
        )
        val json = response.json ?: throw AppException("服务器没有返回数据")
        val list = JsonHelper.findValue(json, "episode_info_list") as? JSONArray
            ?: throw AppException(
                "读取剧集失败：${JsonHelper.serverMessage(json) ?: "没有返回剧集列表"}"
            )
        val result = mutableListOf<Episode>()
        for (i in 0 until list.length()) {
            val dict = list.optJSONObject(i) ?: continue
            val vid = JsonHelper.stringValue(dict.opt("vid")) ?: continue
            val set = JsonHelper.intValue(dict.opt("set")) ?: 0
            val title = JsonHelper.stringValue(dict.opt("title"))
                ?: JsonHelper.stringValue(dict.opt("episode_title"))
                ?: "第${set}集"
            result.add(Episode(vid, set, title))
        }
        result.sortBy { it.set }
        return result
    }

    private fun publicParam(drama: Drama, episode: Episode, device: DeviceProfile): JSONObject =
        JSONObject()
            .put("sub_service", "1000005")
            .put("remark", "")
            .put("guid", device.guid)
            .put("cid", drama.cid)
            .put("vid", episode.vid)
            .put("type", "4")
            .put("iaptype", "1")
            .put("report_servtype", "4")
            .put("pre_bid", "")
            .put("need_ticket_check", "")

    fun priceCheck(
        drama: Drama,
        episode: Episode,
        session: SessionInfo,
        device: DeviceProfile
    ): PriceCheckResult {
        val rpcData = JSONObject()
            // hlwofferid 必须发字符串，发数字会报 err hlwofferid（iOS 实测）。
            .put("hlwofferid", drama.hlwOfferID.toString())
            .put("offerid", "1450021642")
            .put("platform", 7)
            .put("callerid", "1000005")
            .put("public_param", publicParam(drama, episode, device))
        val encoded = JsonHelper.urlEncoded(JsonHelper.jsonString(rpcData))
        val urlText =
            "https://vip.video.qq.com/rpc/trpc.single_pay.single_pay_price.SinglePayPriceTrpc/SinglePayPrice" +
                "?rpc_data=$encoded"
        val response = perform(
            urlText, "GET",
            mobileHeaders(session, device, "/h5/buy/drama.html")
        )
        val retText = response.headers["trpc-func-ret"]?.trim()
        // 已拥有优先判断，避免对已买的集重复下单。
        if (retText == "-311003") {
            return PriceCheckResult.AlreadyOwned
        }
        val displayPrice = JsonHelper.findString(response.json, listOf("display_price"))
        if (displayPrice != null) {
            return PriceCheckResult.Available(displayPrice)
        }
        if (retText == "0") {
            return PriceCheckResult.Available(null)
        }
        val hint = JsonHelper.serverMessage(response.json)
            ?: retText?.let { "返回码 $it" }
            ?: "没有返回价格"
        return PriceCheckResult.Failed(hint)
    }

    /** 下单，成功返回订单号。 */
    fun createOrder(
        drama: Drama,
        episode: Episode,
        session: SessionInfo,
        device: DeviceProfile
    ): String {
        val aid = "V0\$\$2:7\$4:18882\$5:${drama.cid}\$6:${episode.vid}" +
            "\$39:0\$53:15\$54:15\$29:7_${device.qimei36}\$3:9.02.20\$34:1"
        // 下单的 public_param 不带 guid、带 callerid（查价则带 guid 不带 callerid）。
        val param = publicParam(drama, episode, device)
        param.remove("guid")
        param.put("callerid", "1000005")
        val body = JSONObject()
            // hlwofferid 必须发字符串，发数字会报 err hlwofferid（iOS 实测）。
            .put("hlwofferid", drama.hlwOfferID.toString())
            .put("aid", aid)
            .put("offerid", 1450021642)
            .put("pay_count", 1)
            .put("plat", 7)
            .put("pf", "qq_m_qq-2001-android-2011-hollywood")
            .put("iaptype", 1)
            .put("order_type", 0)
            .put("pay_type", 1)
            .put("guid", device.guid)
            .put("public_param", param)
            .put("pay_resources", JSONObject())
        val urlText = "https://vip.video.qq.com/fcgi-bin/comm_cgi" +
            "?name=SinglePayAccess&cmd=23803&otype=xjson"
        val headers = mobileHeaders(session, device, "/h5/buy/drama.html").toMutableMap()
        // Content-Type 是表单类型，但 body 实际是 JSON 字符串（iOS 实测必须如此）。
        headers["Content-Type"] = "application/x-www-form-urlencoded"
        val response = perform(urlText, "POST", headers, body)
        val json = response.json ?: throw AppException("服务器没有返回数据")
        val orderID = JsonHelper.findString(json, listOf("order_id"))
        var code: Int? = null
        val result = JsonHelper.findValue(json, "result") as? JSONObject
        if (result != null) {
            code = JsonHelper.intValue(result.opt("code"))
        }
        if (code == null) {
            code = JsonHelper.intValue(json.opt("code"))
        }
        if (orderID != null && (code == null || code == 0)) {
            return orderID
        }
        val hint = JsonHelper.serverMessage(json)
            ?: code?.let { "错误码 $it" }
            ?: "没有返回订单号"
        throw AppException("下单失败：$hint")
    }

    /** 支付订单（扣钻石）。 */
    fun payOrder(orderID: String, session: SessionInfo, device: DeviceProfile) {
        val body = JSONObject()
            .put("order_id", orderID)
            .put("guid", device.guid)
        val urlText = "https://vip.video.qq.com/fcgi-bin/comm_cgi" +
            "?name=SinglePayDefray&cmd=25587&otype=xjson"
        val headers = mobileHeaders(session, device, "/h5/buy/drama.html").toMutableMap()
        // Content-Type 是表单类型，但 body 实际是 JSON 字符串（iOS 实测必须如此）。
        headers["Content-Type"] = "application/x-www-form-urlencoded"
        val response = perform(urlText, "POST", headers, body)
        val json = response.json ?: throw AppException("服务器没有返回数据")
        var code: Int? = null
        val result = JsonHelper.findValue(json, "result") as? JSONObject
        if (result != null) {
            code = JsonHelper.intValue(result.opt("code"))
        }
        if (code == null) {
            code = JsonHelper.intValue(json.opt("code"))
                ?: JsonHelper.intValue(json.opt("ret"))
        }
        if (code != 0) {
            val hint = JsonHelper.serverMessage(json)
                ?: code?.let { "错误码 $it" }
                ?: "没有返回支付结果"
            throw AppException("支付失败：$hint")
        }
    }
}
