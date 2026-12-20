package kr.jongsu.pcremotepower

import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar
import java.util.Locale
import java.util.UUID

/**
 * PC 프로필 한 대. scheduleDays는 java.util.Calendar의 요일 상수(SUNDAY=1 ~ SATURDAY=7) 집합입니다.
 */
data class PcDevice(
    val id: String,
    var name: String,
    var host: String,
    var mac: String,
    var port: Int,
    var scheduleEnabled: Boolean,
    var scheduleHour: Int,
    var scheduleMinute: Int,
    var scheduleDays: Set<Int>
) {
    /** 호스트와 MAC 주소가 모두 올바를 때만 실제로 WOL 신호를 보낼 수 있습니다. */
    val isReady: Boolean
        get() = host.isNotBlank() && MacUtils.normalizeMac(mac) != null

    fun toJson(): JSONObject {
        val days = JSONArray()
        scheduleDays.sorted().forEach { days.put(it) }
        return JSONObject()
            .put("id", id)
            .put("name", name)
            .put("host", host)
            .put("mac", mac)
            .put("port", port)
            .put("scheduleEnabled", scheduleEnabled)
            .put("scheduleHour", scheduleHour)
            .put("scheduleMinute", scheduleMinute)
            .put("scheduleDays", days)
    }

    companion object {
        fun fromJson(obj: JSONObject): PcDevice {
            val days = mutableSetOf<Int>()
            val arr = obj.optJSONArray("scheduleDays")
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    val day = arr.optInt(i, -1)
                    if (day in 1..7) days.add(day)
                }
            }
            return PcDevice(
                id = obj.optString("id").ifBlank { UUID.randomUUID().toString() },
                name = obj.optString("name", "내 PC"),
                host = obj.optString("host", ""),
                mac = obj.optString("mac", ""),
                port = obj.optInt("port", 9).coerceIn(1, 65535),
                scheduleEnabled = obj.optBoolean("scheduleEnabled", false),
                scheduleHour = obj.optInt("scheduleHour", 8).coerceIn(0, 23),
                scheduleMinute = obj.optInt("scheduleMinute", 50).coerceIn(0, 59),
                scheduleDays = if (days.isEmpty()) weekdays() else days
            )
        }

        fun weekdays(): Set<Int> = linkedSetOf(
            Calendar.MONDAY,
            Calendar.TUESDAY,
            Calendar.WEDNESDAY,
            Calendar.THURSDAY,
            Calendar.FRIDAY
        )

        /** 앱 첫 실행 시 들어 있는 기본 프리셋 2개. */
        fun defaultPresets(): List<PcDevice> = listOf(
            PcDevice(
                id = "preset-home-desktop",
                name = "집 데스크톱 (유선 LAN · WOL)",
                host = "",
                mac = "",
                port = 9,
                scheduleEnabled = true,
                scheduleHour = 8,
                scheduleMinute = 50,
                scheduleDays = weekdays()
            ),
            PcDevice(
                id = "preset-work-laptop",
                name = "회사 노트북 (유선 젠더 · WOL)",
                host = "",
                mac = "",
                port = 9,
                scheduleEnabled = false,
                scheduleHour = 9,
                scheduleMinute = 0,
                scheduleDays = weekdays()
            )
        )

        fun newDevice(): PcDevice = PcDevice(
            id = UUID.randomUUID().toString(),
            name = "",
            host = "",
            mac = "",
            port = 9,
            scheduleEnabled = false,
            scheduleHour = 8,
            scheduleMinute = 50,
            scheduleDays = weekdays()
        )
    }
}

/** 화면에 보여 줄 월~일 순서의 요일 상수 목록. */
val DAY_ORDER: List<Int> = listOf(
    Calendar.MONDAY,
    Calendar.TUESDAY,
    Calendar.WEDNESDAY,
    Calendar.THURSDAY,
    Calendar.FRIDAY,
    Calendar.SATURDAY,
    Calendar.SUNDAY
)

fun dayLabel(day: Int): String = when (day) {
    Calendar.MONDAY -> "월"
    Calendar.TUESDAY -> "화"
    Calendar.WEDNESDAY -> "수"
    Calendar.THURSDAY -> "목"
    Calendar.FRIDAY -> "금"
    Calendar.SATURDAY -> "토"
    Calendar.SUNDAY -> "일"
    else -> ""
}

fun daysLabel(days: Set<Int>): String {
    val selected = DAY_ORDER.filter { days.contains(it) }
    return when {
        selected.isEmpty() -> "요일 없음"
        selected.size == 7 -> "매일"
        selected == DAY_ORDER.take(5) -> "월~금"
        selected == DAY_ORDER.takeLast(2) -> "토·일"
        else -> selected.joinToString("·") { dayLabel(it) }
    }
}

fun formatTime(hour: Int, minute: Int): String = String.format(Locale.US, "%02d:%02d", hour, minute)

object MacUtils {
    private val PAIR_REGEX = Regex("^([0-9A-Fa-f]{2}[:-]){5}[0-9A-Fa-f]{2}$")
    private val PLAIN_REGEX = Regex("^[0-9A-Fa-f]{12}$")

    /** "AA:BB:CC:DD:EE:FF" 형식으로 정규화합니다. 형식이 틀리면 null. */
    fun normalizeMac(raw: String): String? {
        val trimmed = raw.trim()
        val hex = when {
            PAIR_REGEX.matches(trimmed) -> trimmed.replace(":", "").replace("-", "").uppercase(Locale.US)
            PLAIN_REGEX.matches(trimmed) -> trimmed.uppercase(Locale.US)
            else -> return null
        }
        return hex.chunked(2).joinToString(":")
    }
}
