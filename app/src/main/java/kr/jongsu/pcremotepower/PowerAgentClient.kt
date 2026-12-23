package kr.jongsu.pcremotepower

import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets

/** 에이전트 관련 기본값. */
object AgentDefaults {
    const val AGENT_PORT = 47890
    const val SHUTDOWN_DELAY_SEC = 10
    const val STATUS_TIMEOUT_MS = 3000
}

/**
 * PC 카드에 표시할 실시간 상태.
 * - Unconfigured: 에이전트 포트/비밀 토큰이 없어 기존 WOL 켜기만 동작 (회색 #94A3B8)
 * - Checking: 상태 요청 중 (주황 #D97706 "확인 중…")
 * - On: 에이전트가 응답 (초록 #16A34A "켜짐")
 * - Off: 응답 없음/꺼짐/토큰 불일치 (빨강 #DC2626 "꺼짐 (또는 미연결)")
 */
sealed class StatusCheck {
    object Unconfigured : StatusCheck()
    object Checking : StatusCheck()
    data class On(val hostname: String, val uptimeSec: Long, val version: String) : StatusCheck()
    data class Off(val reason: String) : StatusCheck()
}

data class AgentActionResult(val ok: Boolean, val message: String, val dryRun: Boolean = false)

/** PC 에이전트(pc_power_agent.py) HTTP API 클라이언트. 반드시 백그라운드 스레드에서 호출하세요. */
object PowerAgentClient {

    /** GET /status — 타임아웃 3초. 네트워크 오류는 예외 대신 StatusCheck.Off 로 돌려줍니다. */
    fun fetchStatus(device: PcDevice): StatusCheck {
        if (!device.hasAgent) return StatusCheck.Unconfigured
        return try {
            val conn = open(device, "GET", "/status")
            try {
                val code = conn.responseCode
                if (code == 200) {
                    val json = JSONObject(readBody(conn))
                    val state = json.optString("state", "off")
                    if (json.optBoolean("ok", false) && state == "on") {
                        StatusCheck.On(
                            hostname = json.optString("hostname", ""),
                            uptimeSec = json.optLong("uptime_sec", 0L),
                            version = json.optString("version", "")
                        )
                    } else {
                        StatusCheck.Off("PC가 꺼져 있거나 상태를 받을 수 없습니다.")
                    }
                } else if (code == 401) {
                    StatusCheck.Off("토큰이 맞지 않습니다. PC 에이전트 설치 때 나온 32자 토큰을 다시 확인해 주세요.")
                } else {
                    StatusCheck.Off("상태 응답 오류 (HTTP $code)")
                }
            } finally {
                conn.disconnect()
            }
        } catch (e: IOException) {
            StatusCheck.Off("응답 없음 · PC가 꺼져 있거나 에이전트(47890)·포트포워드가 아직 설정되지 않았습니다.")
        } catch (e: Exception) {
            StatusCheck.Off("상태 확인 실패: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    /** POST /shutdown — 10초 뒤 종료 예약. */
    fun shutdown(device: PcDevice, delaySec: Int = AgentDefaults.SHUTDOWN_DELAY_SEC): AgentActionResult =
        post(device, "/shutdown", JSONObject().put("delay_sec", delaySec).toString())

    /** POST /cancel-shutdown — 예약된 종료 취소. */
    fun cancelShutdown(device: PcDevice): AgentActionResult =
        post(device, "/cancel-shutdown", "{}")

    /** POST /reboot — 10초 뒤 재시작 예약. */
    fun reboot(device: PcDevice, delaySec: Int = AgentDefaults.SHUTDOWN_DELAY_SEC): AgentActionResult =
        post(device, "/reboot", JSONObject().put("delay_sec", delaySec).toString())

    private fun post(device: PcDevice, path: String, jsonBody: String): AgentActionResult {
        if (!device.hasAgent) {
            return AgentActionResult(false, "에이전트 포트와 비밀 토큰을 먼저 설정해 주세요.")
        }
        return try {
            val conn = open(device, "POST", path)
            try {
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                conn.outputStream.use { it.write(jsonBody.toByteArray(StandardCharsets.UTF_8)) }
                val code = conn.responseCode
                val body = readBody(conn)
                val json = runCatching { JSONObject(body) }.getOrNull()
                val ok = code == 200 && json?.optBoolean("ok", false) == true
                val dryRun = json?.optBoolean("dry_run", false) == true
                val message = when {
                    ok -> json?.optString("message", "").orEmpty().ifBlank {
                        if (dryRun) "모의 실행으로 처리했습니다." else "요청을 보냈습니다."
                    }
                    code == 401 -> "토큰이 맞지 않습니다. PC 에이전트의 비밀 토큰을 확인해 주세요."
                    else -> json?.optString("error", "").orEmpty().ifBlank { "요청 실패 (HTTP $code)" }
                }
                AgentActionResult(ok, message, dryRun)
            } finally {
                conn.disconnect()
            }
        } catch (e: IOException) {
            AgentActionResult(false, "연결 실패 · PC가 꺼져 있거나 에이전트에 닿지 않습니다.")
        } catch (e: Exception) {
            AgentActionResult(false, "요청 실패: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    private fun open(device: PcDevice, method: String, path: String): HttpURLConnection {
        val host = device.host.trim()
            .removePrefix("http://")
            .removePrefix("https://")
            .trimEnd('/')
        val url = URL("http://$host:${device.agentPort}$path")
        val conn = url.openConnection() as HttpURLConnection
        conn.requestMethod = method
        conn.connectTimeout = AgentDefaults.STATUS_TIMEOUT_MS
        conn.readTimeout = AgentDefaults.STATUS_TIMEOUT_MS
        conn.useCaches = false
        conn.setRequestProperty("Authorization", "Bearer ${device.token}")
        conn.setRequestProperty("X-Power-Token", device.token)
        conn.setRequestProperty("Accept", "application/json")
        return conn
    }

    private fun readBody(conn: HttpURLConnection): String {
        val stream = if (conn.responseCode in 200..299) conn.inputStream else conn.errorStream
        if (stream == null) return ""
        return stream.bufferedReader(StandardCharsets.UTF_8).use { it.readText() }
    }
}

/** 예: 3725 → "1시간 2분", 90 → "1분", 90000 → "1일 1시간". */
fun formatUptime(seconds: Long): String {
    val s = seconds.coerceAtLeast(0L)
    val days = s / 86400
    val hours = (s % 86400) / 3600
    val minutes = (s % 3600) / 60
    return when {
        days > 0 -> "${days}일 ${hours}시간"
        hours > 0 -> "${hours}시간 ${minutes}분"
        else -> "${minutes}분"
    }
}
