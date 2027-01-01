import Foundation

/// 接口返回结构比较松散（数字有时是字符串、字段层级不固定），
/// 这里用宽容的解析方式取值，避免因为类型对不上就整体失败。
enum JSONHelper {
    static func parseObject(_ data: Data) -> [String: Any]? {
        guard !data.isEmpty else { return nil }
        let object = try? JSONSerialization.jsonObject(with: data, options: [])
        return object as? [String: Any]
    }

    static func jsonString(_ object: [String: Any]) -> String {
        guard let data = try? JSONSerialization.data(withJSONObject: object, options: [.sortedKeys]),
              let text = String(data: data, encoding: .utf8) else {
            return "{}"
        }
        return text
    }

    static func urlEncoded(_ text: String) -> String {
        var allowed = CharacterSet.alphanumerics
        allowed.insert(charactersIn: "-._~")
        return text.addingPercentEncoding(withAllowedCharacters: allowed) ?? text
    }

    /// 把任意 JSON 值尽量转成字符串。
    static func stringValue(_ value: Any?) -> String? {
        guard let value = value else { return nil }
        if let text = value as? String {
            let trimmed = text.trimmingCharacters(in: .whitespacesAndNewlines)
            return trimmed.isEmpty ? nil : trimmed
        }
        if let number = value as? NSNumber {
            return number.stringValue
        }
        return nil
    }

    /// 把任意 JSON 值尽量转成整数（兼容字符串数字与浮点数）。
    static func intValue(_ value: Any?) -> Int? {
        guard let value = value else { return nil }
        if let number = value as? NSNumber {
            return number.intValue
        }
        if let text = value as? String {
            let trimmed = text.trimmingCharacters(in: .whitespacesAndNewlines)
            if let int = Int(trimmed) { return int }
            if let double = Double(trimmed) { return Int(double) }
            return nil
        }
        return nil
    }

    /// 把任意 JSON 值尽量转成布尔（兼容 0/1、"1"/"true"）。
    static func boolValue(_ value: Any?) -> Bool {
        guard let value = value else { return false }
        if let number = value as? NSNumber {
            return number.intValue != 0
        }
        if let text = value as? String {
            let lowered = text.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
            return lowered == "1" || lowered == "true" || lowered == "yes"
        }
        return false
    }

    /// 在嵌套字典里递归查找某个键，返回第一个命中的值。
    static func findValue(in object: Any?, key: String, depth: Int = 0) -> Any? {
        guard depth <= 6, let object = object else { return nil }
        if let dict = object as? [String: Any] {
            if let direct = dict[key] {
                return direct
            }
            for child in dict.values {
                if let found = findValue(in: child, key: key, depth: depth + 1) {
                    return found
                }
            }
        } else if let array = object as? [Any] {
            for child in array {
                if let found = findValue(in: child, key: key, depth: depth + 1) {
                    return found
                }
            }
        }
        return nil
    }

    static func findString(in object: Any?, keys: [String]) -> String? {
        for key in keys {
            if let text = stringValue(findValue(in: object, key: key)) {
                return text
            }
        }
        return nil
    }

    static func findInt(in object: Any?, keys: [String]) -> Int? {
        for key in keys {
            if let number = intValue(findValue(in: object, key: key)) {
                return number
            }
        }
        return nil
    }

    /// 提取接口返回里的提示文字（如果有）。
    static func serverMessage(in object: Any?) -> String? {
        findString(in: object, keys: ["msg", "message", "errmsg", "error_msg", "retmsg"])
    }
}
