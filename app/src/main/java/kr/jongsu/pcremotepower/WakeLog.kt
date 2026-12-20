package kr.jongsu.pcremotepower

import org.json.JSONObject

/** WOL 전송 이력 한 건 (최대 20건 보관). */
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
        get() = if (source == SOURCE_SCHEDULE) "예약" else "수동"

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
