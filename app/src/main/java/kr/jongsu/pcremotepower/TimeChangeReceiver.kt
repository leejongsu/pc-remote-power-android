package kr.jongsu.pcremotepower

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** 기기 시각이나 시간대가 바뀌면 예약 알람을 새 시각 기준으로 다시 계산합니다. */
class TimeChangeReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        WakeScheduler.rescheduleAll(context.applicationContext)
    }
}
