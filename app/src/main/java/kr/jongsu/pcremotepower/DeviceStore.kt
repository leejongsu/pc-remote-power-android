package kr.jongsu.pcremotepower

import android.content.Context
import org.json.JSONArray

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
        val arr = JSONArray()
        logs.forEach { arr.put(it.toJson()) }
        // 예약 알림 리시버가 곧바로 종료되어도 기록이 남도록 동기 저장합니다. (백그라운드 스레드에서 호출)
        prefs.edit().putString(KEY_LOGS, arr.toString()).commit()
        logs
    }

    companion object {
        private const val PREFS_NAME = "pc_remote_power"
        private const val KEY_DEVICES = "devices_v1"
        private const val KEY_LOGS = "wake_logs_v1"
        const val MAX_LOGS = 20
        private val LOCK = Any()
    }
}
