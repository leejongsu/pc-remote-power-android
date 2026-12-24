package kr.jongsu.pcremotepower

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * ipTIME 공유기에 로그인해 받은 세션 정보 (v2.1.0).
 * - cookie: efm_session_id (다음 켜기 때 로그인 없이 재사용)
 * - captchaRequired: 이 공유기는 보안문자(Captcha) 로그인이 필요하다고 확인됨
 * - passwordOnlyOk: 보안문자 없이 아이디/비밀번호만으로 로그인이 통했다고 확인됨
 */
data class RouterSession(
    val cookie: String = "",
    val savedAt: Long = 0L,
    val captchaRequired: Boolean = false,
    val passwordOnlyOk: Boolean = false
)

/**
 * PC 프로필과 실행 이력을 SharedPreferences에 JSON 문자열로 저장합니다.
 * 앱 내부 저장소만 사용하며 외부로 전송하지 않습니다.
 */
class DeviceStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun loadDevices(): MutableList<PcDevice> = synchronized(LOCK) {
        val raw = prefs.getString(KEY_DEVICES, null)
        if (raw == null) {
            val presets = PcDevice.defaultPresets().toMutableList()
            saveDevicesLocked(presets)
            presets
        } else {
            try {
                parseDevices(raw)
            } catch (e: Exception) {
                PcDevice.defaultPresets().toMutableList()
            }
        }
    }

    fun saveDevices(devices: List<PcDevice>) = synchronized(LOCK) {
        saveDevicesLocked(devices)
    }

    private fun saveDevicesLocked(devices: List<PcDevice>) {
        val arr = JSONArray()
        devices.forEach { arr.put(it.toJson()) }
        prefs.edit().putString(KEY_DEVICES, arr.toString()).apply()
    }

    private fun parseDevices(raw: String): MutableList<PcDevice> {
        val result = mutableListOf<PcDevice>()
        val arr = JSONArray(raw)
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            try {
                result.add(PcDevice.fromJson(obj))
            } catch (e: Exception) {
                // 손상된 항목은 건너뜁니다.
            }
        }
        return result
    }

    fun upsertDevice(device: PcDevice) = synchronized(LOCK) {
        val devices = loadDevices()
        val index = devices.indexOfFirst { it.id == device.id }
        if (index >= 0) devices[index] = device else devices.add(device)
        saveDevicesLocked(devices)
    }

    fun deleteDevice(deviceId: String) = synchronized(LOCK) {
        val devices = loadDevices()
        devices.removeAll { it.id == deviceId }
        saveDevicesLocked(devices)
    }

    fun loadLogs(): List<WakeLog> = synchronized(LOCK) {
        val raw = prefs.getString(KEY_LOGS, null)
        if (raw == null) {
            emptyList()
        } else {
            val list = mutableListOf<WakeLog>()
            try {
                val arr = JSONArray(raw)
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    try {
                        list.add(WakeLog.fromJson(obj))
                    } catch (e: Exception) {
                        // 손상된 기록은 건너뜁니다.
                    }
                }
            } catch (e: Exception) {
                // JSON이 깨진 경우 빈 목록으로 처리합니다.
            }
            list
        }
    }

    /** 새 기록을 맨 앞에 넣고 최대 20건만 남깁니다. 백그라운드 스레드에서 호출하세요. */
    fun addLog(log: WakeLog): List<WakeLog> = synchronized(LOCK) {
        val logs = loadLogs().toMutableList()
        logs.add(0, log)
        while (logs.size > MAX_LOGS) {
            logs.removeAt(logs.size - 1)
        }
        persistLogsLocked(logs)
        logs
    }

    /**
     * 같은 id 의 기록을 바꿔 끼웁니다. (v2.1.0: 전송됨 → 켜짐 완료 / 미확인 갱신)
     * id 가 없으면 null 을 돌려줍니다.
     */
    fun updateLog(logId: Long, transform: (WakeLog) -> WakeLog): WakeLog? {
        var result: WakeLog? = null
        synchronized(LOCK) {
            val logs = loadLogs().toMutableList()
            val index = logs.indexOfFirst { it.id == logId }
            if (index >= 0) {
                val updated = transform(logs[index])
                logs[index] = updated
                persistLogsLocked(logs)
                result = updated
            }
        }
        return result
    }

    private fun persistLogsLocked(logs: List<WakeLog>) {
        val arr = JSONArray()
        logs.forEach { arr.put(it.toJson()) }
        // 예약 알림 리시버·백그라운드 작업이 곧바로 종료되어도 기록이 남도록 동기 저장합니다.
        prefs.edit().putString(KEY_LOGS, arr.toString()).commit()
    }

    // ---- v2.1.0: ipTIME 세션 저장 -------------------------------------------

    fun loadRouterSession(key: String): RouterSession = synchronized(LOCK) {
        val raw = prefs.getString(KEY_ROUTER_SESSIONS, null) ?: return@synchronized RouterSession()
        try {
            val root = JSONObject(raw)
            val obj = root.optJSONObject(key) ?: return@synchronized RouterSession()
            RouterSession(
                cookie = obj.optString("cookie", ""),
                savedAt = obj.optLong("savedAt", 0L),
                captchaRequired = obj.optBoolean("captchaRequired", false),
                passwordOnlyOk = obj.optBoolean("passwordOnlyOk", false)
            )
        } catch (e: Exception) {
            RouterSession()
        }
    }

    fun saveRouterSession(key: String, session: RouterSession) = synchronized(LOCK) {
        val root = try {
            prefs.getString(KEY_ROUTER_SESSIONS, null)?.let { JSONObject(it) } ?: JSONObject()
        } catch (e: Exception) {
            JSONObject()
        }
        root.put(
            key,
            JSONObject()
                .put("cookie", session.cookie)
                .put("savedAt", session.savedAt)
                .put("captchaRequired", session.captchaRequired)
                .put("passwordOnlyOk", session.passwordOnlyOk)
        )
        prefs.edit().putString(KEY_ROUTER_SESSIONS, root.toString()).apply()
    }

    companion object {
        private const val PREFS_NAME = "pc_remote_power"
        private const val KEY_DEVICES = "devices_v1"
        private const val KEY_LOGS = "wake_logs_v1"
        private const val KEY_ROUTER_SESSIONS = "router_sessions_v1"
        const val MAX_LOGS = 20
        private val LOCK = Any()
    }
}
