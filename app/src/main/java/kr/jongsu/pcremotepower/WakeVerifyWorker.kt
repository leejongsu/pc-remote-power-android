package kr.jongsu.pcremotepower

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import java.util.concurrent.TimeUnit

/**
 * v2.1.0: "전송됨" 기록을 실제 부팅 결과("켜짐 완료" / "미확인")로 바꾸는 공통 규칙과 기록 갱신.
 */
object BootVerification {
    const val POLL_INTERVAL_SEC = 10
    const val TIMEOUT_SEC = 120

    fun confirmedDetail(elapsedSec: Int, hostname: String): String =
        if (hostname.isNotBlank()) "PC가 켜졌습니다 (${elapsedSec}초 · ${hostname})"
        else "PC가 켜졌습니다 (${elapsedSec}초)"

    fun unconfirmedDetail(): String =
        "미확인 (꺼짐 또는 응답 없음) · ${TIMEOUT_SEC}초 안에 PC 에이전트 응답이 없었습니다."

    /** /status 가 응답 → 기록을 "켜짐 완료"(초록)로 바꿉니다. */
    fun markConfirmed(store: DeviceStore, logId: Long, elapsedSec: Int, hostname: String) {
        store.updateLog(logId) { log ->
            log.copy(
                ok = true,
                status = WakeLog.STATUS_CONFIRMED,
                detail = confirmedDetail(elapsedSec, hostname)
            )
        }
    }

    /** 제한 시간 안에 응답 없음 → 기록을 "미확인"으로 바꿉니다. */
    fun markUnconfirmed(store: DeviceStore, logId: Long) {
        store.updateLog(logId) { log ->
            if (log.status == WakeLog.STATUS_CONFIRMED) {
                log
            } else {
                log.copy(
                    status = WakeLog.STATUS_UNCONFIRMED,
                    detail = "WOL 신호를 보냈지만 PC가 켜졌는지 확인하지 못했습니다. " + unconfirmedDetail()
                )
            }
        }
    }
}

/**
 * 예약 켜기(WakeAlarmReceiver)처럼 화면이 없을 때 WOL 신호를 보낸 뒤,
 * PC 에이전트 /status 를 10초마다 최대 120초 폴링해 실행 기록을 갱신합니다.
 * (수동 켜기는 MainActivity 가 같은 규칙으로 화면에서 바로 갱신합니다.)
 */
class WakeVerifyWorker(appContext: Context, params: WorkerParameters) : Worker(appContext, params) {

    override fun doWork(): Result {
        val deviceId = inputData.getString(KEY_DEVICE_ID) ?: return Result.success()
        val logId = inputData.getLong(KEY_LOG_ID, 0L)
        val sentAt = inputData.getLong(KEY_SENT_AT, 0L)
        val store = DeviceStore(applicationContext)
        val device = store.loadDevices().firstOrNull { it.id == deviceId } ?: return Result.success()
        if (!device.hasAgent) return Result.success()

        val timeoutMs = BootVerification.TIMEOUT_SEC * 1000L
        val intervalMs = BootVerification.POLL_INTERVAL_SEC * 1000L
        val deadline = sentAt + timeoutMs

        while (true) {
            if (System.currentTimeMillis() >= deadline) break
            val status = PowerAgentClient.fetchStatus(device)
            if (status is StatusCheck.On) {
                val elapsed = ((System.currentTimeMillis() - sentAt) / 1000L).toInt().coerceAtLeast(0)
                BootVerification.markConfirmed(store, logId, elapsed, status.hostname)
                return Result.success()
            }
            val nextPollAt = System.currentTimeMillis() + intervalMs
            if (nextPollAt > deadline) break
            try {
                Thread.sleep(intervalMs)
            } catch (e: InterruptedException) {
                break
            }
        }
        BootVerification.markUnconfirmed(store, logId)
        return Result.success()
    }

    companion object {
        const val KEY_DEVICE_ID = "device_id"
        const val KEY_LOG_ID = "log_id"
        const val KEY_SENT_AT = "sent_at"

        /** 예약 켜기 후 부팅 확인 작업을 예약합니다. (첫 확인은 10초 뒤) */
        fun enqueue(context: Context, deviceId: String, logId: Long, sentAt: Long) {
            val request = OneTimeWorkRequestBuilder<WakeVerifyWorker>()
                .setInitialDelay(BootVerification.POLL_INTERVAL_SEC.toLong(), TimeUnit.SECONDS)
                .setInputData(
                    workDataOf(
                        KEY_DEVICE_ID to deviceId,
                        KEY_LOG_ID to logId,
                        KEY_SENT_AT to sentAt
                    )
                )
                .setConstraints(
                    Constraints.Builder()
                        .setRequiredNetworkType(NetworkType.CONNECTED)
                        .build()
                )
                .build()
            WorkManager.getInstance(context.applicationContext)
                .enqueueUniqueWork("wake_verify_$logId", ExistingWorkPolicy.REPLACE, request)
        }
    }
}
