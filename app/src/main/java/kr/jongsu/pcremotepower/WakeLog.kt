package kr.jongsu.pcremotepower

import org.json.JSONObject

/**
 * 전원 켜기·끄기 실행 이력 한 건 (최대 20건 보관).
 *
 * v2.1.0: 켜기 기록은 신호를 보낸 순간을 "성공"이라고 쓰지 않습니다.
 * - STATUS_SENT        "전송됨"   : WOL 신호를 보낸 직후 (아직 PC가 켜졌는지 모름)
 * - STATUS_CONFIRMED   "켜짐 완료": PC 에이전트 /status 가 응답해 실제 부팅을 확인
 * - STATUS_UNCONFIRMED "미확인"   : 제한 시간 안에 /status 응답이 없음
 * - STATUS_OK          "성공"     : 원격 종료·종료 취소 등 에이전트가 응답한 동작 (v2.0.1 이전 기록과 동일)
 */
data class WakeLog(
    val id: Long,
    val deviceId: String,
    val deviceName: String,
    val ok: Boolean,
    val detail: String,
    val source: String,
    val createdAt: Long,
    val status: String = STATUS_OK
) {
    val sourceLabel: String
        get() = when (source) {
            SOURCE_SCHEDULE -> "예약"
            SOURCE_SHUTDOWN -> "원격 종료"
            SOURCE_CANCEL -> "종료 취소"
            else -> "수동"
        }

    /** 화면에 표시하는 상태 이름. */
    val statusLabel: String
        get() = when {
            !ok -> "실패"
            status == STATUS_SENT -> "전송됨"
            status == STATUS_CONFIRMED -> "켜짐 완료"
            status == STATUS_UNCONFIRMED -> "미확인"
            else -> "성공"
        }

    fun toJson(): JSONObject = JSONObject()
        .put("id", id)
        .put("deviceId", deviceId)
        .put("deviceName", deviceName)
        .put("ok", ok)
        .put("detail", detail)
        .put("source", source)
        .put("createdAt", createdAt)
        .put("status", status)

    companion object {
        const val SOURCE_MANUAL = "manual"
        const val SOURCE_SCHEDULE = "schedule"
        const val SOURCE_SHUTDOWN = "shutdown"
        const val SOURCE_CANCEL = "cancel"

        const val STATUS_OK = "ok"
        const val STATUS_SENT = "sent"
        const val STATUS_CONFIRMED = "confirmed"
        const val STATUS_UNCONFIRMED = "unconfirmed"

        fun forDevice(
            device: PcDevice,
            ok: Boolean,
            detail: String,
            source: String,
            status: String = STATUS_OK
        ): WakeLog {
            val now = System.currentTimeMillis()
            return WakeLog(
                id = now,
                deviceId = device.id,
                deviceName = device.name,
                ok = ok,
                detail = detail,
                source = source,
                createdAt = now,
                status = status
            )
        }

        fun fromJson(obj: JSONObject): WakeLog = WakeLog(
            id = obj.optLong("id", 0L),
            deviceId = obj.optString("deviceId", ""),
            deviceName = obj.optString("deviceName", "PC"),
            ok = obj.optBoolean("ok", false),
            detail = obj.optString("detail", ""),
            source = obj.optString("source", SOURCE_MANUAL),
            createdAt = obj.optLong("createdAt", 0L),
            status = obj.optString("status", STATUS_OK).ifBlank { STATUS_OK }
        )
    }
}
