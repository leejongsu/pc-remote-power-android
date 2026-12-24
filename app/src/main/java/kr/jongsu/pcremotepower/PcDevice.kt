package kr.jongsu.pcremotepower

import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar
import java.util.Locale
import java.util.UUID

/**
 * PC 프로필 한 대. scheduleDays는 java.util.Calendar의 요일 상수(SUNDAY=1 ~ SATURDAY=7) 집합입니다.
 *
 * v2.0.0에서 추가된 agentPort·token 은 PC 에이전트(pc_power_agent.py)의 실시간 상태 확인과
 * 원격 끄기에 쓰입니다. 예전에 저장된 JSON에 이 값들이 없으면 기본값(47890, 빈 토큰)으로 읽어
 * 기존 설정은 그대로 유지됩니다.
 *
 * v2.1.0에서 추가된 wakeMode·iptimeHost·iptimePort·iptimeUser·iptimePass 는 ipTIME 공유기
 * 관리 화면(원격 관리 포트)에 로그인해 공유기 내장 WOL 기능으로 PC를 켜는 데 쓰입니다.
 * 예전 JSON에 없으면 wakeMode="udp"(직접 UDP 9)로 읽어 기존 동작을 그대로 유지합니다.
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
    var scheduleDays: Set<Int>,
    var agentPort: Int = DEFAULT_AGENT_PORT,
    var token: String = "",
    var wakeMode: String = MODE_UDP,
    var iptimeHost: String = "",
    var iptimePort: Int = DEFAULT_IPTIME_PORT,
    var iptimeUser: String = "",
    var iptimePass: String = ""
) {
    /** 정규화된 MAC("AA:BB:CC:DD:EE:FF"). 형식이 틀리면 null. */
    val normalizedMac: String?
        get() = MacUtils.normalizeMac(mac)

    val isIpTimeMode: Boolean
        get() = wakeMode == MODE_IPTIME

    /** ipTIME 모드에서 실제로 접속할 주소. 비어 있으면 기존 호스트(DDNS/IP)를 씁니다. */
    val ipTimeHostEffective: String
        get() = iptimeHost.trim().ifBlank { host.trim() }

    /** ipTIME 관리자 로그인에 필요한 값이 모두 있을 때만 원격 WOL CGI를 씁니다. */
    val hasIpTimeConfig: Boolean
        get() = isIpTimeMode && ipTimeHostEffective.isNotBlank() &&
            iptimeUser.isNotBlank() && iptimePass.isNotBlank() && iptimePort in 1..65535

    /**
     * 호스트와 MAC 주소가 모두 올바를 때만 실제로 WOL 신호를 보낼 수 있습니다.
     * ipTIME 모드에서는 ipTIME 주소(또는 기존 호스트)와 MAC이 있으면 됩니다.
     */
    val isReady: Boolean
        get() = normalizedMac != null && if (isIpTimeMode) {
            ipTimeHostEffective.isNotBlank() || host.isNotBlank()
        } else {
            host.isNotBlank()
        }

    /** 호스트와 비밀 토큰이 모두 있을 때 실시간 상태 확인·원격 끄기(에이전트)를 쓸 수 있습니다. */
    val hasAgent: Boolean
        get() = host.isNotBlank() && token.isNotBlank() && agentPort in 1..65535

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
            .put("agentPort", agentPort)
            .put("token", token)
            .put("wakeMode", wakeMode)
            .put("iptimeHost", iptimeHost)
            .put("iptimePort", iptimePort)
            .put("iptimeUser", iptimeUser)
            .put("iptimePass", iptimePass)
    }

    companion object {
        const val DEFAULT_AGENT_PORT = 47890
        const val DEFAULT_IPTIME_PORT = 8888
        const val MODE_UDP = "udp"
        const val MODE_IPTIME = "iptime"

        fun fromJson(obj: JSONObject): PcDevice {
            val days = mutableSetOf<Int>()
            val arr = obj.optJSONArray("scheduleDays")
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    val day = arr.optInt(i, -1)
                    if (day in 1..7) days.add(day)
                }
            }
            val savedAgentPort = obj.optInt("agentPort", DEFAULT_AGENT_PORT)
            val savedIpTimePort = obj.optInt("iptimePort", DEFAULT_IPTIME_PORT)
            val savedMode = obj.optString("wakeMode", MODE_UDP).trim()
            return PcDevice(
                id = obj.optString("id").ifBlank { UUID.randomUUID().toString() },
                name = obj.optString("name", "내 PC"),
                host = obj.optString("host", ""),
                mac = obj.optString("mac", ""),
                port = obj.optInt("port", 9).coerceIn(1, 65535),
                scheduleEnabled = obj.optBoolean("scheduleEnabled", false),
                scheduleHour = obj.optInt("scheduleHour", 8).coerceIn(0, 23),
                scheduleMinute = obj.optInt("scheduleMinute", 50).coerceIn(0, 59),
                scheduleDays = if (days.isEmpty()) weekdays() else days,
                agentPort = if (savedAgentPort in 1..65535) savedAgentPort else DEFAULT_AGENT_PORT,
                token = obj.optString("token", "").trim(),
                wakeMode = if (savedMode == MODE_IPTIME) MODE_IPTIME else MODE_UDP,
                iptimeHost = obj.optString("iptimeHost", "").trim(),
                iptimePort = if (savedIpTimePort in 1..65535) savedIpTimePort else DEFAULT_IPTIME_PORT,
                iptimeUser = obj.optString("iptimeUser", "").trim(),
                iptimePass = obj.optString("iptimePass", "")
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
                scheduleDays = weekdays(),
                agentPort = DEFAULT_AGENT_PORT,
                token = ""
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
                scheduleDays = weekdays(),
                agentPort = DEFAULT_AGENT_PORT,
                token = ""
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
            scheduleDays = weekdays(),
            agentPort = DEFAULT_AGENT_PORT,
            token = ""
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

    /** "AA:BB:CC:DD:EE:FF" → "AA-BB-CC-DD-EE-FF" (ipTIME WOL 목록의 표기). */
    fun toDashed(normalizedMac: String): String = normalizedMac.replace(':', '-')

    /** 서로 다른 표기("AA:BB:.." / "aa-bb-..")여도 같은 MAC 인지 비교합니다. */
    fun sameMac(a: String, b: String): Boolean {
        val na = normalizeMac(a) ?: return false
        val nb = normalizeMac(b) ?: return false
        return na.equals(nb, ignoreCase = true)
    }
}
