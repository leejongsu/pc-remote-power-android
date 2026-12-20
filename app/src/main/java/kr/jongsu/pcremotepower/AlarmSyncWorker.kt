package kr.jongsu.pcremotepower

import android.content.Context
import androidx.work.Worker
import androidx.work.WorkerParameters

/** 12시간마다 깨어나 모든 예약 알람을 다시 등록하는 보조 Worker. */
class AlarmSyncWorker(appContext: Context, params: WorkerParameters) : Worker(appContext, params) {
    override fun doWork(): Result {
        WakeScheduler.rescheduleAll(applicationContext)
        return Result.success()
    }
}
