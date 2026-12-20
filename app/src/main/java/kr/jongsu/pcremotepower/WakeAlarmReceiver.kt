package kr.jongsu.pcremotepower

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * 예약 시각에 AlarmManager가 보내는 브로드캐스트를 받아
 * 백그라운드 스레드에서 WOL 매직 패킷을 보내고 다음 예약을 다시 등록합니다.
 */
class WakeAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val deviceId = intent.getStringExtra(WakeScheduler.EXTRA_DEVICE_ID) ?: return
        val pendingResult = goAsync()
        val appContext = context.applicationContext
        Thread {
            try {
                val store = DeviceStore(appContext)
                val device = store.loadDevices().firstOrNull { it.id == deviceId }
                if (device != null && device.scheduleEnabled) {
                    if (device.isReady) {
                        val result = WolSender.send(device.host, device.port, device.mac)
                        store.addLog(
                            WakeLog.forDevice(device, result.ok, result.detail, WakeLog.SOURCE_SCHEDULE)
                        )
                    }
                    WakeScheduler.rescheduleDevice(appContext, device)
                } else {
                    WakeScheduler.cancelDevice(appContext, deviceId)
                }
            } catch (e: Exception) {
                // 예약 처리 중 오류가 나도 리시버는 정상 종료합니다.
            } finally {
                pendingResult.finish()
            }
        }.start()
    }
}
