package kr.jongsu.pcremotepower

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * 예약 시각에 AlarmManager가 보내는 브로드캐스트를 받아
 * 백그라운드 스레드에서 전원 켜기 신호를 보내고(ipTIME 원격 WOL 또는 UDP) 다음 예약을 다시 등록합니다.
 * v2.1.0: 보낸 즉시 "전송됨"으로 기록하고, 화면이 없으므로 WakeVerifyWorker 가 /status 폴링으로
 * "켜짐 완료" 또는 "미확인"을 기록합니다.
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
                        // v2.1.0: 수동 켜기와 같은 WakeDispatcher 를 씁니다 (ipTIME 원격 WOL → 없으면 UDP 9).
                        val outcome = WakeDispatcher.send(store, device)
                        val log = if (outcome.sent) {
                            WakeLog.forDevice(
                                device,
                                true,
                                outcome.detail,
                                WakeLog.SOURCE_SCHEDULE,
                                WakeLog.STATUS_SENT
                            )
                        } else {
                            WakeLog.forDevice(
                                device,
                                false,
                                outcome.detail,
                                WakeLog.SOURCE_SCHEDULE
                            )
                        }
                        store.addLog(log)
                        if (outcome.sent && device.hasAgent) {
                            WakeVerifyWorker.enqueue(appContext, device.id, log.id, log.createdAt)
                        }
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
