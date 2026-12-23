package kr.jongsu.pcremotepower

import org.json.JSONObject

/** 전원 켜기·끄기 실행 이력 한 건 (최대 20건 보관). */
data class WakeLog(
    val id: Long,
    val deviceId: String,
    val deviceName: String,
    val ok: Boolean,
    val detail: String,
    val source: String,
    val createdAt: Long
) {
    val sourceLabel: String
        get() = when (source) {
            SOURCE_SCHEDULE -> "예약"
            SOURCE_SHUTDOWN -> "원격 종료"
            SOURCE_CANCEL -> "종료 취소"
            else -> "수동"
        }

    fun toJson(): JSONObject = JSONObject()
        .put("id", id)
        .put("deviceId", deviceId)
        .put("deviceName", deviceName)
        .put("ok", ok)
        .put("detail", detail)
        .put("source", source)
        .put("createdAt", createdAt)

    companion object {
        const val SOURCE_MANUAL = "manual"
        const val SOURCE_SCHEDULE = "schedule"
        const val SOURCE_SHUTDOWN = "shutdown"
        const val SOURCE_CANCEL = "cancel"

        fun forDevice(device: PcDevice, ok: Boolean, detail: String, source: String): WakeLog {
            val now = System.currentTimeMillis()
            return WakeLog(
                id = now,
                deviceId = device.id,
                deviceName = device.name,
                ok = ok,
                detail = detail,
                source = source,
                createdAt = now
            )
        }

        fun fromJson(obj: JSONObject): WakeLog = WakeLog(
            id = obj.optLong("id", 0L),
            deviceId = obj.optString("deviceId", ""),
            deviceName = obj.optString("deviceName", "PC"),
            ok = obj.optBoolean("ok", false),
            detail = obj.optString("detail", ""),
            source = obj.optString("source", SOURCE_MANUAL),
            createdAt = obj.optLong("createdAt", 0L)
        )
    }
}
