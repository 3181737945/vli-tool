import Foundation

/// 与腾讯视频接口通信的客户端。
/// cookie 全部手动管理：关闭 URLSession 的自动 cookie 处理，
/// 每个请求显式拼 Cookie 头，避免系统把无关 cookie 带进来。
final class APIClient {
    private let session: URLSession

    private static let desktopUserAgent =
        "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 " +
        "(KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36"

    private static let mobileUserAgent =
        "Mozilla/5.0 (iPhone; CPU iPhone OS 16_1 like Mac OS X) AppleWebKit/537.51.1 " +
        "(KHTML, like Gecko) Mobile/11A465 QQLiveBrowser/9.02.20 AppType/UN " +
        "WebKitCore/WKWebView iOS cellPhone/iPhone 13 pro max AppBuild/25992 " +
        "ua_vversion_name/9.02.20.25992"

    private static let appVersion = "9.02.20.25992"

    init() {
        let configuration = URLSessionConfiguration.ephemeral
        configuration.httpCookieStorage = nil
        configuration.httpShouldSetCookies = false
        configuration.requestCachePolicy = .reloadIgnoringLocalCacheData
        configuration.timeoutIntervalForRequest = 30
        configuration.timeoutIntervalForResource = 60
        session = URLSession(configuration: configuration)
    }

    // MARK: - 基础请求

    private struct RawResponse {
        let data: Data
        let http: HTTPURLResponse
        var json: [String: Any]? { JSONHelper.parseObject(data) }
    }

    private func perform(_ request: URLRequest) async throws -> RawResponse {
        let (data, response) = try await session.data(for: request)
        guard let http = response as? HTTPURLResponse else {
            throw AppError.message("服务器响应异常")
        }
        guard (200..<300).contains(http.statusCode) else {
            throw AppError.message("请求失败（HTTP \(http.statusCode)）")
        }
        return RawResponse(data: data, http: http)
    }

    private func makeRequest(
        urlText: String,
        method: String,
        headers: [String: String],
        jsonBody: [String: Any]? = nil
    ) throws -> URLRequest {
        guard let url = URL(string: urlText) else {
            throw AppError.invalidURL
        }
        var request = URLRequest(url: url)
        request.httpMethod = method
        for (key, value) in headers {
            request.setValue(value, forHTTPHeaderField: key)
        }
        if let jsonBody = jsonBody {
            request.httpBody = try JSONSerialization.data(withJSONObject: jsonBody, options: [])
            if headers["Content-Type"] == nil {
                request.setValue("application/json", forHTTPHeaderField: "Content-Type")
            }
        }
        return request
    }

    /// 拼 Cookie 头：只保留 ASCII 内容，含中文等非 ASCII 的值直接丢弃，
    /// 避免请求头编码出错。
    private func cookieHeader(from cookies: [String: String]) -> String {
        let pairs = cookies
            .filter { key, value in
                key != "video_appid"
                    && !value.isEmpty
                    && key.allSatisfy { $0.isASCII && $0 != ";" && $0 != "=" }
                    && value.allSatisfy { $0.isASCII && $0 != ";" && $0 != "\n" && $0 != "\r" }
            }
            .sorted { $0.key < $1.key }
            .map { "\($0.key)=\($0.value)" }
        return pairs.joined(separator: "; ")
    }

    private func desktopHeaders(cookies: [String: String]) -> [String: String] {
        [
            "User-Agent": APIClient.desktopUserAgent,
            "Origin": "https://v.qq.com",
            "Referer": "https://v.qq.com/",
            "Cookie": cookieHeader(from: cookies)
        ]
    }

    private func guidCookies(device: DeviceProfile) -> [String: String] {
        [
            "video_guid": device.guid,
            "qq_domain_video_guid_verify": device.guid
        ]
    }

    /// 会员/购买类接口用的移动端请求头：在登录 cookie 基础上补设备字段。
    private func mobileHeaders(
        sessionInfo: SessionInfo,
        device: DeviceProfile,
        refererPath: String
    ) -> [String: String] {
        let nowSeconds = Int(Date().timeIntervalSince1970)
        let nowMillis = Int(Date().timeIntervalSince1970 * 1000)
        var cookies = sessionInfo.cookies
        cookies["guid"] = device.guid
        cookies["vdevice_qimei36"] = device.qimei36
        cookies["_qimei_q36"] = device.qimei36
        cookies["_qimei_h38"] = device.h38
        cookies["app_ver"] = APIClient.appVersion
        cookies["call_type"] = "1"
        cookies["deviceModel"] = "iPhone%2013%20pro%20max"
        cookies["systemVersion"] = "16.1"
        cookies["vversion_platform_version"] =
            "sysver=ios16.1&device=iPhone&modify_time=&lang=zh_CN"
        cookies["ctime"] = String(nowMillis)
        cookies["us_stamp"] = String(nowMillis - 200000)
        cookies["usid"] = String(nowMillis) + "823"
        cookies["ussn"] = "1696418039000140"
        cookies["qad_device_platform"] = "5"
        cookies["v_login_time_init"] = String(nowSeconds)
        cookies["v_next_refresh_time"] = "7200"
        cookies["v_role"] = "0"
        cookies["p_vuserid"] = "0"
        cookies["isDarkMode"] = "0"
        cookies["recommend_setting_code"] = "16"
        cookies["recommend_switch_value"] = "0"
        cookies["skp_mode"] = "0"
        cookies["video_guid"] = device.guid
        cookies["qq_domain_video_guid_verify"] = device.guid
        cookies.removeValue(forKey: "video_appid")
        return [
            "User-Agent": APIClient.mobileUserAgent,
            "Origin": "https://film.video.qq.com",
            "Referer": "https://film.video.qq.com" + refererPath,
            "Accept": "application/json, text/plain, */*",
            "Cookie": cookieHeader(from: cookies)
        ]
    }

    // MARK: - 登录

    struct QRCodeTicket {
        let qrCodeID: String
        let expireTime: Int
        let authURL: URL
        let deadline: Date
    }

    func generateQRCode(device: DeviceProfile) async throws -> QRCodeTicket {
        let urlText = "https://pbaccess.video.qq.com/trpc.anywhere_door.account.QRCode/GenQRCode"
            + "?video_appid=3000010&vversion_platform=2&vdevice_guid=\(device.guid)"
        let body: [String: Any] = ["qrcode_id_type": 1, "last_qr_code_id": ""]
        let request = try makeRequest(
            urlText: urlText,
            method: "POST",
            headers: desktopHeaders(cookies: guidCookies(device: device)),
            jsonBody: body
        )
        let response = try await perform(request)
        guard let json = response.json,
              let qrCodeID = JSONHelper.findString(in: json, keys: ["qr_code_id"]) else {
            let hint = JSONHelper.serverMessage(in: response.json) ?? "没有拿到授权编号"
            throw AppError.message("生成授权链接失败：\(hint)")
        }
        let expireTime = JSONHelper.findInt(in: json, keys: ["expire_time"]) ?? 0
        let authText = "https://m.v.qq.com/z/app/auth-page/index.html"
            + "?qr_code_id=\(JSONHelper.urlEncoded(qrCodeID))"
            + "&qr_expire_at=\(Int64(expireTime) * 1000)"
            + "&_pc=web&_env=&ovscroll=1&hideLoading=true&hideMoreButton=1"
        guard let authURL = URL(string: authText) else {
            throw AppError.invalidURL
        }
        // expire_time 正常是秒级时间戳；若返回的是时长（较小数值），按时长理解倒计时。
        let now = Date()
        let deadline: Date
        if expireTime > 1_000_000_000 {
            deadline = Date(timeIntervalSince1970: TimeInterval(expireTime))
        } else if expireTime > 0 {
            deadline = now.addingTimeInterval(TimeInterval(expireTime))
        } else {
            deadline = now.addingTimeInterval(600)
        }
        return QRCodeTicket(qrCodeID: qrCodeID, expireTime: expireTime, authURL: authURL, deadline: deadline)
    }

    /// 查询授权状态，返回原始状态文字（用于界面调试行与变化检测）。
    func qrCodeStatus(qrCodeID: String, device: DeviceProfile) async throws -> String {
        let urlText = "https://pbaccess.video.qq.com/trpc.anywhere_door.account.QRCode/QRCodeStatus"
            + "?video_appid=3000010&vversion_platform=2"
        let body: [String: Any] = ["qr_code_id": qrCodeID]
        let request = try makeRequest(
            urlText: urlText,
            method: "POST",
            headers: desktopHeaders(cookies: guidCookies(device: device)),
            jsonBody: body
        )
        let response = try await perform(request)
        guard let json = response.json else {
            throw AppError.emptyResponse
        }
        if let status = JSONHelper.findString(in: json, keys: ["status"]) {
            return status
        }
        // 没找到 status 字段时，把顶层键名拼出来方便排查，但不中断轮询。
        let keys = json.keys.sorted().joined(separator: ",")
        return "unknown(\(keys))"
    }

    /// 用已确认的授权编号换取登录会话。
    func login(qrCodeID: String, device: DeviceProfile) async throws -> SessionInfo {
        let urlText = "https://pbaccess.video.qq.com/trpc.anywhere_door.account.WebAccount/Login"
            + "?video_appid=3000010"
        let body: [String: Any] = [
            "device_info": [
                "platform": "2",
                "guid": device.guid,
                "appid": "3000010",
                "version": "2.130.0"
            ],
            "login_request": [
                "login_type": 4,
                "sign_info": [
                    "sign": "",
                    "original_data": "",
                    "h38": "",
                    "qimei36": ""
                ],
                "qr_code_login_request": [
                    "qr_code_id": qrCodeID,
                    "qq_app_id": "101483052",
                    "wx_app_id": "wx5ed58254bc0d6b7f"
                ]
            ]
        ]
        let request = try makeRequest(
            urlText: urlText,
            method: "POST",
            headers: desktopHeaders(cookies: guidCookies(device: device)),
            jsonBody: body
        )
        let response = try await perform(request)
        guard let json = response.json else {
            throw AppError.emptyResponse
        }
        let loginResponse = JSONHelper.findValue(in: json, key: "login_response") ?? json
        guard let vuSession = JSONHelper.findString(in: loginResponse, keys: ["vusession", "v_vusession", "vqq_vusession"]) else {
            let hint = JSONHelper.serverMessage(in: json) ?? "还没有确认授权"
            throw AppError.message("登录未完成：\(hint)")
        }
        let vuRefresh = JSONHelper.findString(in: loginResponse, keys: ["vurefresh", "v_vurefresh"]) ?? ""
        let vuid = JSONHelper.findString(in: loginResponse, keys: ["vuid", "vuserid", "v_vuserid", "vqq_vuserid"]) ?? ""
        let nickname = JSONHelper.findString(in: loginResponse, keys: ["user_nick", "nick"]) ?? "腾讯视频用户"
        let avatar = JSONHelper.findString(in: loginResponse, keys: ["user_head", "head"]) ?? ""
        let role = JSONHelper.findString(in: loginResponse, keys: ["role"]) ?? ""
        let thirdAppID = JSONHelper.findString(in: loginResponse, keys: ["app_id", "appid"]) ?? ""
        let thirdOpenID = JSONHelper.findString(in: loginResponse, keys: ["open_id", "openid"]) ?? ""
        let accessToken = JSONHelper.findString(in: loginResponse, keys: ["access_token"]) ?? ""

        let nowSeconds = Int(Date().timeIntervalSince1970)
        var cookies: [String: String] = [:]
        if !vuid.isEmpty {
            cookies["vuserid"] = vuid
            cookies["v_vuserid"] = vuid
            cookies["vqq_vuserid"] = vuid
        }
        cookies["vusession"] = vuSession
        cookies["v_vusession"] = vuSession
        cookies["vqq_vusession"] = vuSession
        if !vuRefresh.isEmpty {
            cookies["v_vurefresh"] = vuRefresh
        }
        cookies["main_login"] = "qq"
        cookies["v_main_login"] = "qq"
        if !role.isEmpty {
            cookies["role"] = role
            cookies["v_role"] = role
        }
        cookies["p_vuserid"] = "0"
        cookies["v_p_vuserid"] = "0"
        if !thirdAppID.isEmpty {
            cookies["appid"] = thirdAppID
            cookies["v_t_appid"] = thirdAppID
            cookies["vqq_appid"] = thirdAppID
        }
        if !thirdOpenID.isEmpty {
            cookies["openid"] = thirdOpenID
            cookies["v_t_openid"] = thirdOpenID
            cookies["vqq_openid"] = thirdOpenID
        }
        if !accessToken.isEmpty {
            cookies["access_token"] = accessToken
            cookies["v_t_access_token"] = accessToken
            cookies["vqq_access_token"] = accessToken
        }
        cookies["video_platform"] = "5"
        cookies["v_login_time_init"] = String(nowSeconds)
        cookies["last_refresh_time"] = String(nowSeconds)
        cookies["next_refresh_time"] = "7200"
        cookies["v_next_refresh_time"] = "7200"
        cookies["video_guid"] = device.guid
        cookies["qq_domain_video_guid_verify"] = device.guid

        return SessionInfo(
            cookies: cookies,
            nickname: nickname,
            avatarURL: avatar,
            role: role,
            vuid: vuid,
            loginTimestamp: Date().timeIntervalSince1970
        )
    }

    /// 续期会话。只在打开应用时与手动点击时调用，不做后台任务。
    func refresh(sessionInfo: SessionInfo, device: DeviceProfile) async throws -> SessionInfo {
        let urlText = "https://pbaccess.video.qq.com/trpc.video_account_login.web_login_trpc.WebLoginTrpc/NewRefresh"
            + "?video_appid=3000010&vversion_platform=2"
        let body: [String: Any] = ["type": "qq"]
        let request = try makeRequest(
            urlText: urlText,
            method: "POST",
            headers: desktopHeaders(cookies: sessionInfo.cookies),
            jsonBody: body
        )
        let response = try await perform(request)
        guard let json = response.json else {
            throw AppError.emptyResponse
        }
        var updated = sessionInfo
        var changed = false
        if let value = JSONHelper.findString(in: json, keys: ["vusession", "v_vusession", "vqq_vusession"]) {
            updated.cookies["vusession"] = value
            updated.cookies["v_vusession"] = value
            updated.cookies["vqq_vusession"] = value
            changed = true
        }
        if let value = JSONHelper.findString(in: json, keys: ["vurefresh", "v_vurefresh"]) {
            updated.cookies["v_vurefresh"] = value
            changed = true
        }
        if let value = JSONHelper.findString(in: json, keys: ["access_token", "v_t_access_token", "vqq_access_token"]) {
            updated.cookies["access_token"] = value
            updated.cookies["v_t_access_token"] = value
            updated.cookies["vqq_access_token"] = value
            changed = true
        }
        if let value = JSONHelper.findString(in: json, keys: ["vuserid", "vuid", "v_vuserid", "vqq_vuserid"]) {
            updated.cookies["vuserid"] = value
            updated.cookies["v_vuserid"] = value
            updated.cookies["vqq_vuserid"] = value
            updated.vuid = value
            changed = true
        }
        if !changed {
            let code = JSONHelper.findInt(in: json, keys: ["code", "ret", "retcode"])
            if let code = code, code != 0 {
                let hint = JSONHelper.serverMessage(in: json) ?? "错误码 \(code)"
                throw AppError.message("续期失败：\(hint)")
            }
            // 没有返回新字段但也没有报错，视为沿用原会话。
        } else {
            updated.cookies["last_refresh_time"] = String(Int(Date().timeIntervalSince1970))
            updated.cookies["next_refresh_time"] = "7200"
            updated.cookies["v_next_refresh_time"] = "7200"
        }
        updated.cookies.removeValue(forKey: "video_appid")
        _ = device
        return updated
    }

    // MARK: - 余额与成长值

    func diamondBalance(sessionInfo: SessionInfo, device: DeviceProfile) async throws -> BalanceInfo {
        let rpcData: [String: Any] = ["coin_type": 1, "platform": 5, "callerid": "1000005"]
        let encoded = JSONHelper.urlEncoded(JSONHelper.jsonString(rpcData))
        let urlText = "https://vip.video.qq.com/rpc/trpc.vdiamond.diamond_balance.DiamondBalance/GetCoinsBalance"
            + "?rpc_data=\(encoded)"
        let request = try makeRequest(
            urlText: urlText,
            method: "GET",
            headers: mobileHeaders(sessionInfo: sessionInfo, device: device, refererPath: "/h5/buy/drama.html")
        )
        let response = try await perform(request)
        guard let json = response.json else {
            throw AppError.emptyResponse
        }
        guard let coinList = JSONHelper.findValue(in: json, key: "coinlist") as? [Any],
              let first = coinList.first as? [String: Any],
              let count = JSONHelper.intValue(first["count"]) else {
            let hint = JSONHelper.serverMessage(in: json) ?? "没有返回余额"
            throw AppError.message("读取钻石余额失败：\(hint)")
        }
        return BalanceInfo(count: count, displayCount: JSONHelper.stringValue(first["display_count"]))
    }

    func growth(sessionInfo: SessionInfo, device: DeviceProfile) async throws -> GrowthInfo {
        var merged: [String: Any] = [:]
        var lastError: Error?
        for type in [1, 2] {
            let urlText = "https://vip.video.qq.com/fcgi-bin/comm_cgi"
                + "?name=spp_vscore_user_mashup&type=\(type)&otype=xjson"
            do {
                let request = try makeRequest(
                    urlText: urlText,
                    method: "GET",
                    headers: mobileHeaders(sessionInfo: sessionInfo, device: device, refererPath: "/x/grade/")
                )
                let response = try await perform(request)
                if let json = response.json {
                    for (key, value) in json where merged[key] == nil {
                        merged[key] = value
                    }
                    // data 层里的字段也摊平一份，方便后面统一查找。
                    if let data = json["data"] as? [String: Any] {
                        for (key, value) in data where merged[key] == nil {
                            merged[key] = value
                        }
                    }
                }
            } catch {
                lastError = error
            }
        }
        if merged.isEmpty, let lastError = lastError {
            throw lastError
        }

        var totalScore: Int?
        var level: Int?
        if let scoreInfo = JSONHelper.findValue(in: merged, key: "lscore_info") as? [String: Any] {
            totalScore = JSONHelper.intValue(scoreInfo["score"])
            level = JSONHelper.intValue(scoreInfo["level"])
        }
        var monthScore = JSONHelper.intValue(JSONHelper.findValue(in: merged, key: "lscore_month"))
        if monthScore == nil,
           let monthDict = JSONHelper.findValue(in: merged, key: "lscore_month") as? [String: Any] {
            monthScore = JSONHelper.intValue(monthDict["score"]) ?? JSONHelper.intValue(monthDict["value"])
        }
        let monthLimit = JSONHelper.intValue(JSONHelper.findValue(in: merged, key: "lscore_month_limit"))

        var isSVIP = false
        var isVIP = false
        if let vipStatus = JSONHelper.findValue(in: merged, key: "vip_status") as? [String: Any] {
            isSVIP = JSONHelper.boolValue(vipStatus["svip"])
            isVIP = JSONHelper.boolValue(vipStatus["hvip"]) || JSONHelper.boolValue(vipStatus["vip"])
        }
        if isSVIP {
            isVIP = true
        }
        return GrowthInfo(
            totalScore: totalScore,
            level: level,
            monthScore: monthScore,
            monthLimit: monthLimit,
            isSVIP: isSVIP,
            isVIP: isVIP
        )
    }

    // MARK: - 剧集与购买

    func episodes(drama: Drama, sessionInfo: SessionInfo, device: DeviceProfile) async throws -> [Episode] {
        let urlText = "https://vip.video.qq.com/fcgi-bin/comm_cgi"
            + "?name=select_episode&cmd=25421&otype=xjson"
            + "&cid=\(JSONHelper.urlEncoded(drama.cid))"
            + "&vid=l3559dosgly&plat=7&callerid=1000005"
            + "&version=\(APIClient.appVersion)&guid=\(device.guid)&isMiniVids=true"
        let request = try makeRequest(
            urlText: urlText,
            method: "GET",
            headers: mobileHeaders(sessionInfo: sessionInfo, device: device, refererPath: "/h5/buy/drama.html")
        )
        let response = try await perform(request)
        guard let json = response.json else {
            throw AppError.emptyResponse
        }
        guard let list = JSONHelper.findValue(in: json, key: "episode_info_list") as? [Any] else {
            let hint = JSONHelper.serverMessage(in: json) ?? "没有返回剧集列表"
            throw AppError.message("读取剧集失败：\(hint)")
        }
        var result: [Episode] = []
        for item in list {
            guard let dict = item as? [String: Any],
                  let vid = JSONHelper.stringValue(dict["vid"]) else {
                continue
            }
            let set = JSONHelper.intValue(dict["set"]) ?? 0
            let title = JSONHelper.stringValue(dict["title"])
                ?? JSONHelper.stringValue(dict["episode_title"])
                ?? "第\(set)集"
            result.append(Episode(vid: vid, set: set, title: title))
        }
        result.sort { $0.set < $1.set }
        return result
    }

    private func publicParam(drama: Drama, episode: Episode, device: DeviceProfile) -> [String: Any] {
        [
            "sub_service": "1000005",
            "remark": "",
            "guid": device.guid,
            "cid": drama.cid,
            "vid": episode.vid,
            "type": "4",
            "iaptype": "1",
            "report_servtype": "4",
            "pre_bid": "",
            "need_ticket_check": ""
        ]
    }

    func priceCheck(
        drama: Drama,
        episode: Episode,
        sessionInfo: SessionInfo,
        device: DeviceProfile
    ) async throws -> PriceCheckResult {
        let rpcData: [String: Any] = [
            "hlwofferid": String(drama.hlwOfferID),
            "offerid": "1450021642",
            "platform": 7,
            "callerid": "1000005",
            "public_param": publicParam(drama: drama, episode: episode, device: device)
        ]
        let encoded = JSONHelper.urlEncoded(JSONHelper.jsonString(rpcData))
        let urlText = "https://vip.video.qq.com/rpc/trpc.single_pay.single_pay_price.SinglePayPriceTrpc/SinglePayPrice"
            + "?rpc_data=\(encoded)"
        let request = try makeRequest(
            urlText: urlText,
            method: "GET",
            headers: mobileHeaders(sessionInfo: sessionInfo, device: device, refererPath: "/h5/buy/drama.html")
        )
        let response = try await perform(request)
        let retText = response.http.value(forHTTPHeaderField: "trpc-func-ret")?
            .trimmingCharacters(in: .whitespaces)
        // 已拥有优先判断，避免对已买的集重复下单。
        if retText == "-311003" {
            return .alreadyOwned
        }
        let displayPrice = JSONHelper.findString(in: response.json, keys: ["display_price"])
        if let displayPrice = displayPrice {
            return .available(priceText: displayPrice)
        }
        if retText == "0" {
            return .available(priceText: nil)
        }
        let hint = JSONHelper.serverMessage(in: response.json)
            ?? retText.map { "返回码 \($0)" }
            ?? "没有返回价格"
        return .failed(message: hint)
    }

    /// 下单，成功返回订单号。
    func createOrder(
        drama: Drama,
        episode: Episode,
        sessionInfo: SessionInfo,
        device: DeviceProfile
    ) async throws -> String {
        let aid = "V0$$2:7$4:18882$5:\(drama.cid)$6:\(episode.vid)"
            + "$39:0$53:15$54:15$29:7_\(device.qimei36)$3:9.02.20$34:1"
        var param = publicParam(drama: drama, episode: episode, device: device)
        param.removeValue(forKey: "guid")
        param["callerid"] = "1000005"
        let body: [String: Any] = [
            "hlwofferid": String(drama.hlwOfferID),
            "aid": aid,
            "offerid": 1450021642,
            "pay_count": 1,
            "plat": 7,
            "pf": "qq_m_qq-2001-android-2011-hollywood",
            "iaptype": 1,
            "order_type": 0,
            "pay_type": 1,
            "guid": device.guid,
            "public_param": param,
            "pay_resources": [String: Any]()
        ]
        let urlText = "https://vip.video.qq.com/fcgi-bin/comm_cgi"
            + "?name=SinglePayAccess&cmd=23803&otype=xjson"
        var headers = mobileHeaders(sessionInfo: sessionInfo, device: device, refererPath: "/h5/buy/drama.html")
        headers["Content-Type"] = "application/x-www-form-urlencoded"
        let request = try makeRequest(urlText: urlText, method: "POST", headers: headers, jsonBody: body)
        let response = try await perform(request)
        guard let json = response.json else {
            throw AppError.emptyResponse
        }
        let orderID = JSONHelper.findString(in: json, keys: ["order_id"])
        var code: Int?
        if let result = JSONHelper.findValue(in: json, key: "result") as? [String: Any] {
            code = JSONHelper.intValue(result["code"])
        }
        if code == nil {
            code = JSONHelper.intValue(json["code"])
        }
        if let orderID = orderID, code == nil || code == 0 {
            return orderID
        }
        let hint = JSONHelper.serverMessage(in: json)
            ?? code.map { "错误码 \($0)" }
            ?? "没有返回订单号"
        throw AppError.message("下单失败：\(hint)")
    }

    /// 支付订单（扣钻石）。
    func payOrder(
        orderID: String,
        sessionInfo: SessionInfo,
        device: DeviceProfile
    ) async throws {
        let body: [String: Any] = ["order_id": orderID, "guid": device.guid]
        let urlText = "https://vip.video.qq.com/fcgi-bin/comm_cgi"
            + "?name=SinglePayDefray&cmd=25587&otype=xjson"
        var headers = mobileHeaders(sessionInfo: sessionInfo, device: device, refererPath: "/h5/buy/drama.html")
        headers["Content-Type"] = "application/x-www-form-urlencoded"
        let request = try makeRequest(urlText: urlText, method: "POST", headers: headers, jsonBody: body)
        let response = try await perform(request)
        guard let json = response.json else {
            throw AppError.emptyResponse
        }
        var code: Int?
        if let result = JSONHelper.findValue(in: json, key: "result") as? [String: Any] {
            code = JSONHelper.intValue(result["code"])
        }
        if code == nil {
            code = JSONHelper.intValue(json["code"]) ?? JSONHelper.intValue(json["ret"])
        }
        guard code == 0 else {
            let hint = JSONHelper.serverMessage(in: json)
                ?? code.map { "错误码 \($0)" }
                ?? "没有返回支付结果"
            throw AppError.message("支付失败：\(hint)")
        }
    }
}
