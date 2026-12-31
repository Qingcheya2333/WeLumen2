package com.example.dx.feature.personal

object PickupCodeParser {

    data class ParsedPickup(
        val code: String,
        val station: String,
        val carrier: String,
        val summary: String
    )

    private val OTP_EXCLUDE_HINTS = listOf(
        "验证码", "校验码", "动态密码", "登录密码", "支付密码", "授权码", "安全码", "切勿泄露", "勿告诉他人"
    )

    private val PARCEL_HINTS = listOf(
        "取件码", "取货码", "提货码", "取件密码", "驿站", "快递柜", "丰巢", "菜鸟",
        "兔喜", "妈妈驿站", "近邻宝", "蜜罐", "速递易", "小兵驿站", "代收点", "包裹", "快递已到", "凭码"
    )

    private val CARRIER_KEYWORDS = listOf(
        "顺丰" to "顺丰",
        "京东" to "京东",
        "菜鸟" to "菜鸟",
        "丰巢" to "丰巢",
        "中通" to "中通",
        "圆通" to "圆通",
        "申通" to "申通",
        "韵达" to "韵达",
        "极兔" to "极兔",
        "邮政" to "邮政",
        "EMS" to "EMS",
        "德邦" to "德邦",
        "兔喜" to "兔喜"
    )

    private val EXPLICIT_CODE_REGEX = Regex(
        "(?:取件码|取货码|提货码|取件密码|取件号|凭码|密码为|取件口令|凭)[：:\\s为是]*([A-Za-z0-9]{1,4}(?:[-—][A-Za-z0-9]{1,5}){1,3}|[A-Za-z]?\\d{4,8})"
    )

    private val SHELF_CODE_REGEX = Regex(
        "(?<![0-9A-Za-z])([A-Za-z]?\\d{1,3}-\\d{1,3}(?:-\\d{1,5})?)(?![0-9A-Za-z])"
    )

    private val STATION_BRACKET_REGEX = Regex("【([^】]{2,18})】")
    private val STATION_LOCATION_REGEX = Regex(
        "(?:已到达|已存放在|已放入|已放至|请到|到|至|在)\\s*([^，,。！!\\n]{2,22}?(?:驿站|快递柜|丰巢|代收点|超市|丰巢柜|兔喜生活|妈妈驿站|近邻宝|小兵|服务站|柜))"
    )

    fun parse(rawText: String, titleHint: String = ""): ParsedPickup? {
        val text = rawText.trim()
        if (text.length < 6) return null
        val combined = if (titleHint.isNotBlank()) "$titleHint $text" else text

        if (OTP_EXCLUDE_HINTS.any { combined.contains(it) } && !combined.contains("取件码") && !combined.contains("驿站")) {
            return null
        }

        val hasParcelHint = PARCEL_HINTS.any { combined.contains(it, ignoreCase = true) }
        if (!hasParcelHint) return null

        val explicitMatch = EXPLICIT_CODE_REGEX.find(combined)
        val rawCode = explicitMatch?.groupValues?.getOrNull(1)?.replace("—", "-")
            ?: SHELF_CODE_REGEX.find(combined)?.groupValues?.getOrNull(1)
            ?: return null

        val code = rawCode.trim().uppercase()

        if (code.matches(Regex("^20\\d{2}-\\d{1,2}(-\\d{1,2})?$"))) return null
        if (code.length < 3 || code.length > 16) return null

        val carrier = CARRIER_KEYWORDS.firstOrNull { (kw, _) ->
            combined.contains(kw, ignoreCase = true)
        }?.second ?: "快递"

        val station = extractStation(combined, titleHint, carrier)
        val summary = text.replace("\n", " ").trim().take(80)
        return ParsedPickup(
            code = code,
            station = station,
            carrier = carrier,
            summary = summary
        )
    }

    private fun extractStation(combined: String, titleHint: String, carrier: String): String {
        STATION_LOCATION_REGEX.find(combined)?.groupValues?.getOrNull(1)?.trim()?.let { loc ->
            val clean = loc.replace(Regex("^[的在到至]"), "").trim()
            if (clean.length in 2..22) return clean
        }
        STATION_BRACKET_REGEX.find(combined)?.groupValues?.getOrNull(1)?.trim()?.let { tag ->
            if (tag.length in 2..16 && !tag.contains("中国移动") && !tag.contains("联通") && !tag.contains("电信")) {
                return tag
            }
        }
        if (titleHint.isNotBlank() && titleHint.length <= 16) return titleHint.trim()
        return when (carrier) {
            "菜鸟" -> "菜鸟驿站"
            "丰巢" -> "丰巢快递柜"
            "兔喜" -> "兔喜生活"
            else -> "${carrier}快递点"
        }
    }
}
