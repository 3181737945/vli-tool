package com.linlang.vli

import org.json.JSONArray
import org.json.JSONObject

/**
 * 接口返回结构比较松散（数字有时是字符串、字段层级不固定），
 * 这里用宽容的解析方式取值，避免因为类型对不上就整体失败。
 * 与 iOS 版 JSONHelper 行为一致。
 */
object JsonHelper {

    fun parseObject(text: String?): JSONObject? {
        if (text.isNullOrEmpty()) return null
        return try {
            JSONObject(text)
        } catch (e: Exception) {
            null
        }
    }

    fun jsonString(obj: JSONObject): String = obj.toString()

    /** 只保留 RFC 3986 未保留字符，其余全部百分号编码（与 iOS 版一致）。 */
    fun urlEncoded(text: String): String {
        val builder = StringBuilder()
        for (byte in text.toByteArray(Charsets.UTF_8)) {
            val value = byte.toInt() and 0xFF
            val ch = value.toChar()
            val unreserved = ch in 'A'..'Z' || ch in 'a'..'z' || ch in '0'..'9' ||
                ch == '-' || ch == '.' || ch == '_' || ch == '~'
            if (unreserved) {
                builder.append(ch)
            } else {
                builder.append('%')
                builder.append("0123456789ABCDEF"[value shr 4])
                builder.append("0123456789ABCDEF"[value and 0x0F])
            }
        }
        return builder.toString()
    }

    /** 把任意 JSON 值尽量转成字符串。 */
    fun stringValue(value: Any?): String? {
        if (value == null || value === JSONObject.NULL) return null
        if (value is String) {
            val trimmed = value.trim()
            return trimmed.ifEmpty { null }
        }
        if (value is Number) {
            // 整数型数字不要带 ".0"
            val asLong = value.toLong()
            return if (value.toDouble() == asLong.toDouble()) asLong.toString() else value.toString()
        }
        return null
    }

    /** 把任意 JSON 值尽量转成整数（兼容字符串数字与浮点数）。 */
    fun intValue(value: Any?): Int? {
        if (value == null || value === JSONObject.NULL) return null
        if (value is Number) return value.toInt()
        if (value is String) {
            val trimmed = value.trim()
            trimmed.toIntOrNull()?.let { return it }
            trimmed.toDoubleOrNull()?.let { return it.toInt() }
            return null
        }
        return null
    }

    /** 把任意 JSON 值尽量转成布尔（兼容 0/1、"1"/"true"）。 */
    fun boolValue(value: Any?): Boolean {
        if (value == null || value === JSONObject.NULL) return false
        if (value is Boolean) return value
        if (value is Number) return value.toInt() != 0
        if (value is String) {
            return when (value.trim().lowercase()) {
                "1", "true", "yes" -> true
                else -> false
            }
        }
        return false
    }

    /** 在嵌套结构里递归查找某个键，返回第一个命中的值。 */
    fun findValue(obj: Any?, key: String, depth: Int = 0): Any? {
        if (depth > 6 || obj == null || obj === JSONObject.NULL) return null
        if (obj is JSONObject) {
            if (obj.has(key)) return obj.opt(key)
            val keys = obj.keys()
            while (keys.hasNext()) {
                val found = findValue(obj.opt(keys.next()), key, depth + 1)
                if (found != null) return found
            }
        } else if (obj is JSONArray) {
            for (i in 0 until obj.length()) {
                val found = findValue(obj.opt(i), key, depth + 1)
                if (found != null) return found
            }
        }
        return null
    }

    fun findString(obj: Any?, keys: List<String>): String? {
        for (key in keys) {
            stringValue(findValue(obj, key))?.let { return it }
        }
        return null
    }

    fun findInt(obj: Any?, keys: List<String>): Int? {
        for (key in keys) {
            intValue(findValue(obj, key))?.let { return it }
        }
        return null
    }

    /** 提取接口返回里的提示文字（如果有）。 */
    fun serverMessage(obj: Any?): String? =
        findString(obj, listOf("msg", "message", "errmsg", "error_msg", "retmsg"))
}
