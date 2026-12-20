package kr.jongsu.pcremotepower

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** 기기 재부팅·앱 업데이트 후 예약 알람과 주기적 동기화 작업을 다시 등록합니다. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val appContext = context.applicationContext
        WakeScheduler.rescheduleAll(appContext)
        WakeScheduler.ensurePeriodicSync(appContext)
    }
}
