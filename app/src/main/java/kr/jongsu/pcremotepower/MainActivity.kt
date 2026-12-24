package kr.jongsu.pcremotepower

import android.app.AlarmManager
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Movie
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.view.LayoutInflater
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

class MainActivity : AppCompatActivity() {

    private lateinit var store: DeviceStore
    private val executor = Executors.newSingleThreadExecutor()
    private val downloadExecutor = Executors.newSingleThreadExecutor()
    private val handler = Handler(Looper.getMainLooper())
    private val timeFormat = SimpleDateFormat("MM-dd HH:mm:ss", Locale.KOREA)
    private val wakeButtons = mutableMapOf<String, MaterialButton>()

    // v2.0.0: PC 카드별 실시간 상태·원격 종료 UI
    // v2.0.1: 상태 색(켜짐=초록·꺼짐=빨강)을 카드 왼쪽 점(dot)과 배지 원·글씨에 함께 적용
    private class DeviceHolder(
        val dot: TextView,
        val badgeDot: View,
        val badge: TextView,
        val detail: TextView,
        val powerRow: View,
        val btnPowerOff: MaterialButton,
        val btnCancel: MaterialButton
    )

    private val holders = mutableMapOf<String, DeviceHolder>()
    private val statusMap = mutableMapOf<String, StatusCheck>()
    private val checkingIds = mutableSetOf<String>()
    private val countdownRemaining = mutableMapOf<String, Int>()
    private val countdownTasks = mutableMapOf<String, Runnable>()

    // v2.1.0: WOL 신호 전송 후 실제 부팅 확인(에이전트 /status 폴링) 상태
    private val pollingNotes = mutableMapOf<String, String>()
    private val pollTasks = mutableMapOf<String, Runnable>()
    private val pollingIds = mutableSetOf<String>()

    // v2.0.0: 앱 업데이트
    private lateinit var tvVersion: TextView
    private lateinit var btnCheckUpdate: MaterialButton
    private var downloadingUpdate = false
    private var pendingInstallFile: File? = null

    private lateinit var resultCard: MaterialCardView
    private lateinit var tvResult: TextView
    private lateinit var deviceContainer: LinearLayout
    private lateinit var logContainer: LinearLayout
    private lateinit var logCard: MaterialCardView
    private lateinit var tvDeviceCount: TextView
    private lateinit var tvLogCount: TextView
    private lateinit var tvExactStatus: TextView
    private lateinit var tvBatteryStatus: TextView
    private lateinit var btnExactAlarm: MaterialButton
    private lateinit var btnBattery: MaterialButton

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        setContentView(R.layout.activity_main)

        store = DeviceStore(this)
        applyWindowInsets(findViewById(R.id.rootScroll))

        resultCard = findViewById(R.id.resultCard)
        tvResult = findViewById(R.id.tvResult)
        deviceContainer = findViewById(R.id.deviceContainer)
        logContainer = findViewById(R.id.logContainer)
        logCard = findViewById(R.id.logCard)
        tvDeviceCount = findViewById(R.id.tvDeviceCount)
        tvLogCount = findViewById(R.id.tvLogCount)
        tvExactStatus = findViewById(R.id.tvExactStatus)
        tvBatteryStatus = findViewById(R.id.tvBatteryStatus)
        btnExactAlarm = findViewById(R.id.btnExactAlarm)
        btnBattery = findViewById(R.id.btnBattery)
        tvVersion = findViewById(R.id.tvVersion)
        btnCheckUpdate = findViewById(R.id.btnCheckUpdate)

        tvVersion.text = "현재 버전 v${currentVersionName()}"

        findViewById<MaterialButton>(R.id.btnAddDevice).setOnClickListener {
            DeviceEditDialog.show(this, null) {
                refreshAll()
                refreshStatuses()
            }
        }
        findViewById<MaterialButton>(R.id.btnHeroGuide).setOnClickListener {
            startActivity(Intent(this, GuideActivity::class.java))
        }
        findViewById<MaterialButton>(R.id.btnOpenGuide).setOnClickListener {
            startActivity(Intent(this, GuideActivity::class.java))
        }
        findViewById<MaterialButton>(R.id.btnRefreshStatus).setOnClickListener {
            refreshStatuses()
        }
        btnCheckUpdate.setOnClickListener { checkForUpdates() }
        btnExactAlarm.setOnClickListener { openExactAlarmSettings() }
        btnBattery.setOnClickListener { requestIgnoreBatteryOptimization() }

        WakeScheduler.ensurePeriodicSync(this)
    }

    override fun onResume() {
        super.onResume()
        // 화면에 돌아오면 권한 상태와 예약 알람을 최신 상태로 맞춥니다.
        WakeScheduler.rescheduleAll(this)
        refreshAll()
        refreshStatuses()
        tryInstallPendingApk()
    }

    override fun onDestroy() {
        super.onDestroy()
        handler.removeCallbacksAndMessages(null)
        executor.shutdownNow()
        downloadExecutor.shutdownNow()
    }

    private fun applyWindowInsets(root: View) {
        val baseLeft = root.paddingLeft
        val baseTop = root.paddingTop
        val baseRight = root.paddingRight
        val baseBottom = root.paddingBottom
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            view.setPadding(
                baseLeft + bars.left,
                baseTop + bars.top,
                baseRight + bars.right,
                baseBottom + bars.bottom
            )
            insets
        }
    }

    private fun refreshAll() {
        updateSystemStatus()
        renderDevices()
        renderLogs()
    }

    private fun updateSystemStatus() {
        val alarmManager = getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val exactOk = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarmManager.canScheduleExactAlarms()
        if (exactOk) {
            tvExactStatus.text = "정확한 알람: 사용 가능"
            tvExactStatus.setTextColor(ContextCompat.getColor(this, R.color.status_ok))
            btnExactAlarm.visibility = View.GONE
        } else {
            tvExactStatus.text = "정확한 알람: 권한 필요 (예약이 몇 분 늦어질 수 있어요)"
            tvExactStatus.setTextColor(ContextCompat.getColor(this, R.color.status_warn))
            btnExactAlarm.visibility = View.VISIBLE
        }

        val powerManager = getSystemService(Context.POWER_SERVICE) as PowerManager
        val batteryOk = powerManager.isIgnoringBatteryOptimizations(packageName)
        if (batteryOk) {
            tvBatteryStatus.text = "배터리 최적화 예외: 적용됨"
            tvBatteryStatus.setTextColor(ContextCompat.getColor(this, R.color.status_ok))
            btnBattery.visibility = View.GONE
        } else {
            tvBatteryStatus.text = "배터리 최적화 예외: 설정 권장 (예약이 지연될 수 있어요)"
            tvBatteryStatus.setTextColor(ContextCompat.getColor(this, R.color.status_warn))
            btnBattery.visibility = View.VISIBLE
        }
    }

    private fun renderDevices() {
        val devices = store.loadDevices()
        deviceContainer.removeAllViews()
        wakeButtons.clear()
        holders.clear()
        tvDeviceCount.text = "${devices.size}대"

        val inflater = LayoutInflater.from(this)
        devices.forEach { device ->
            val item = inflater.inflate(R.layout.item_device, deviceContainer, false)
            val tvName = item.findViewById<TextView>(R.id.tvDeviceName)
            val tvMeta = item.findViewById<TextView>(R.id.tvDeviceMeta)
            val tvDot = item.findViewById<TextView>(R.id.tvDeviceDot)
            val tvSchedTime = item.findViewById<TextView>(R.id.tvSchedTime)
            val tvSchedDays = item.findViewById<TextView>(R.id.tvSchedDays)
            val btnEdit = item.findViewById<MaterialButton>(R.id.btnEditDevice)
            val btnWake = item.findViewById<MaterialButton>(R.id.btnWakeDevice)

            tvName.text = device.name.ifBlank { "이름 없는 PC" }
            // v2.0.1: 왼쪽 점(tvDeviceDot)의 색은 호스트 입력 여부가 아니라 실시간 상태에 맞춰
            // updateDeviceViews() 에서 정합니다(켜짐=초록 · 꺼짐=빨강 · 확인 중=주황 · 미설정=회색).
            if (device.isReady) {
                tvMeta.text = if (device.isIpTimeMode) {
                    val router = "${device.ipTimeHostEffective}:${device.iptimePort}"
                    if (device.hasIpTimeConfig) {
                        "ipTIME 원격 WOL · $router · ${device.mac}"
                    } else {
                        "UDP 9 대체 전송 (ipTIME 로그인 미설정) · ${device.host}:${device.port} · ${device.mac}"
                    }
                } else {
                    "UDP · ${device.host}:${device.port} · ${device.mac}"
                }
            } else {
                tvMeta.text = if (device.isIpTimeMode) {
                    "MAC 주소와 ipTIME 주소(또는 호스트)를 입력하면 원격 켜기가 활성화됩니다"
                } else {
                    "호스트와 MAC 주소를 입력하면 원격 켜기가 활성화됩니다"
                }
            }

            if (device.scheduleEnabled) {
                tvSchedTime.text = formatTime(device.scheduleHour, device.scheduleMinute)
                val days = daysLabel(device.scheduleDays)
                tvSchedDays.text = if (device.isReady) days else "$days · 주소 입력 후 작동"
            } else {
                tvSchedTime.text = "예약 꺼짐"
                tvSchedDays.text = "수동 실행만 사용"
            }

            btnEdit.setOnClickListener {
                DeviceEditDialog.show(this, device) {
                    refreshAll()
                    refreshStatuses()
                }
            }
            btnWake.setOnClickListener { wakeNow(device) }
            wakeButtons[device.id] = btnWake

            val holder = DeviceHolder(
                dot = tvDot,
                badgeDot = item.findViewById(R.id.statusBadgeDot),
                badge = item.findViewById(R.id.tvStatusBadge),
                detail = item.findViewById(R.id.tvStatusDetail),
                powerRow = item.findViewById(R.id.powerRow),
                btnPowerOff = item.findViewById(R.id.btnPowerOff),
                btnCancel = item.findViewById(R.id.btnCancelShutdown)
            )
            holder.btnPowerOff.setOnClickListener { confirmPowerOff(device) }
            holder.btnCancel.setOnClickListener { cancelShutdownRequest(device) }
            holders[device.id] = holder

            deviceContainer.addView(item)
            updateDeviceViews(device)
        }
    }

    // ---- v2.0.0: 실시간 상태 확인 ------------------------------------------

    /** 설정된 모든 PC에 GET /status 를 보내 카드 배지를 갱신합니다. (기본 타임아웃 3초) */
    private fun refreshStatuses() {
        val devices = store.loadDevices()
        val validIds = devices.map { it.id }.toSet()
        statusMap.keys.retainAll(validIds)
        devices.forEach { device ->
            if (!device.hasAgent) {
                checkingIds.remove(device.id)
                statusMap[device.id] = StatusCheck.Unconfigured
                updateDeviceViews(device)
                return@forEach
            }
            // v2.1.0: 전송 직후 부팅 확인(폴링) 중인 기기는 폴링 결과가 우선입니다.
            if (pollingIds.contains(device.id)) return@forEach
            if (checkingIds.contains(device.id)) return@forEach
            checkingIds.add(device.id)
            statusMap[device.id] = StatusCheck.Checking
            updateDeviceViews(device)
            val snapshot = device
            executor.execute {
                val result = PowerAgentClient.fetchStatus(snapshot)
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    checkingIds.remove(snapshot.id)
                    // v2.1.0: 부팅 확인(폴링) 중이면 폴링이 상태를 관리합니다.
                    if (pollingIds.contains(snapshot.id)) return@runOnUiThread
                    // 그사이 설정이 바뀌었으면 이전 토큰으로 받은 결과를 버립니다.
                    val current = store.loadDevices().firstOrNull { it.id == snapshot.id } ?: return@runOnUiThread
                    if (!current.hasAgent) {
                        statusMap[current.id] = StatusCheck.Unconfigured
                    } else if (current.host != snapshot.host || current.token != snapshot.token || current.agentPort != snapshot.agentPort) {
                        // 새 설정으로 다시 확인하도록 비웁니다.
                        statusMap.remove(current.id)
                        refreshStatuses()
                        return@runOnUiThread
                    } else {
                        statusMap[current.id] = result
                    }
                    updateDeviceViews(current)
                }
            }
        }
    }

    /**
     * v2.0.1: 상태 색을 카드 왼쪽 점(tvDeviceDot) · 배지 색 원 · 배지 글씨에 한 번에 적용합니다.
     * 켜짐=초록(#16A34A) · 꺼짐/미연결=빨강(#DC2626) · 확인 중=주황(#D97706) · 미설정=회색(#94A3B8)
     */
    private fun applyStatusColor(holder: DeviceHolder, colorRes: Int) {
        val color = ContextCompat.getColor(this, colorRes)
        holder.dot.setTextColor(color)
        holder.badge.setTextColor(color)
        holder.badgeDot.backgroundTintList = ColorStateList.valueOf(color)
    }

    private fun updateDeviceViews(device: PcDevice) {
        val holder = holders[device.id] ?: return
        val remaining = countdownRemaining[device.id]
        if (remaining != null) {
            holder.badge.text = "${remaining}초 뒤 종료합니다…"
            applyStatusColor(holder, R.color.status_err)
            holder.detail.text = "종료를 멈추려면 [종료 취소]를 누르세요. (10초 유예)"
            holder.detail.visibility = View.VISIBLE
            holder.powerRow.visibility = View.VISIBLE
            holder.btnPowerOff.visibility = View.GONE
            holder.btnCancel.visibility = View.VISIBLE
            holder.btnCancel.isEnabled = true
            holder.btnCancel.text = "종료 취소 ($remaining)"
            return
        }

        holder.btnPowerOff.visibility = View.VISIBLE
        holder.btnCancel.visibility = View.GONE
        holder.btnPowerOff.text = "전원 끄기"

        val status = if (!device.hasAgent) StatusCheck.Unconfigured else (statusMap[device.id] ?: StatusCheck.Checking)
        when (status) {
            is StatusCheck.Unconfigured -> {
                holder.badge.text = "켜짐 확인 안 함 (에이전트 미설정)"
                applyStatusColor(holder, R.color.status_muted)
                holder.detail.text = "PC 에이전트의 비밀 토큰을 설정하면 실시간 상태와 원격 끄기를 쓸 수 있어요. 지금은 켜기(WOL)만 동작합니다."
                holder.detail.visibility = View.VISIBLE
                holder.powerRow.visibility = View.GONE
            }
            is StatusCheck.Checking -> {
                holder.badge.text = "확인 중…"
                applyStatusColor(holder, R.color.status_warn)
                val note = pollingNotes[device.id]
                if (note != null) {
                    holder.detail.text = note
                    holder.detail.visibility = View.VISIBLE
                } else {
                    holder.detail.visibility = View.GONE
                }
                holder.powerRow.visibility = View.VISIBLE
                holder.btnPowerOff.isEnabled = false
            }
            is StatusCheck.On -> {
                val uptime = formatUptime(status.uptimeSec)
                holder.badge.text = if (status.hostname.isNotBlank()) {
                    "켜짐 (가동 $uptime · ${status.hostname})"
                } else {
                    "켜짐 (가동 $uptime)"
                }
                applyStatusColor(holder, R.color.status_ok)
                holder.detail.text = "에이전트 응답 정상" + if (status.version.isNotBlank()) " · v${status.version}" else ""
                holder.detail.visibility = View.VISIBLE
                holder.powerRow.visibility = View.VISIBLE
                holder.btnPowerOff.isEnabled = true
                holder.btnPowerOff.text = "전원 끄기 (10초 뒤 종료)"
            }
            is StatusCheck.Off -> {
                holder.badge.text = "꺼짐 (또는 미연결)"
                applyStatusColor(holder, R.color.status_err)
                holder.detail.text = status.reason.ifBlank { "PC가 꺼져 있거나 에이전트에 닿지 않습니다." }
                holder.detail.visibility = View.VISIBLE
                holder.powerRow.visibility = View.VISIBLE
                holder.btnPowerOff.isEnabled = false
            }
        }
    }

    // ---- v2.0.0: 원격 끄기 (확인 팝업 → 10초 유예 → 취소) --------------------

    private fun confirmPowerOff(device: PcDevice) {
        if (!device.hasAgent) {
            showResult(false, "에이전트 포트와 비밀 토큰을 먼저 설정해 주세요.")
            return
        }
        val label = device.name.ifBlank { "PC" }
        MaterialAlertDialogBuilder(this)
            .setTitle("원격 종료")
            .setMessage(
                "정말 ${label}를 끌까요?\n\n" +
                    "확인하면 ${AgentDefaults.SHUTDOWN_DELAY_SEC}초 뒤에 종료되고, " +
                    "그동안 카드의 [종료 취소] 버튼으로 멈출 수 있습니다."
            )
            .setPositiveButton("끄기") { _, _ -> requestShutdown(device) }
            .setNegativeButton("취소", null)
            .show()
    }

    private fun requestShutdown(device: PcDevice) {
        val holder = holders[device.id]
        holder?.btnPowerOff?.isEnabled = false
        holder?.btnPowerOff?.text = "종료 요청 중…"
        executor.execute {
            val result = PowerAgentClient.shutdown(device, AgentDefaults.SHUTDOWN_DELAY_SEC)
            store.addLog(WakeLog.forDevice(device, result.ok, result.message, WakeLog.SOURCE_SHUTDOWN))
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (result.ok) {
                    showResult(true, "원격 종료 요청 · ${result.message}")
                } else {
                    showResult(false, "원격 종료 실패 · ${result.message}")
                }
                renderLogs()
                if (result.ok) {
                    startCountdown(device)
                } else {
                    updateDeviceViews(device)
                }
            }
        }
    }

    private fun startCountdown(device: PcDevice) {
        stopCountdown(device.id)
        countdownRemaining[device.id] = AgentDefaults.SHUTDOWN_DELAY_SEC
        updateDeviceViews(device)
        scheduleCountdownTick(device)
    }

    private fun scheduleCountdownTick(device: PcDevice) {
        val runnable = Runnable {
            if (isFinishing || isDestroyed) return@Runnable
            val remaining = (countdownRemaining[device.id] ?: 0) - 1
            if (remaining > 0) {
                countdownRemaining[device.id] = remaining
                updateDeviceViews(device)
                scheduleCountdownTick(device)
            } else {
                countdownRemaining.remove(device.id)
                countdownTasks.remove(device.id)
                onCountdownFinished(device)
            }
        }
        countdownTasks[device.id] = runnable
        handler.postDelayed(runnable, 1000L)
    }

    private fun stopCountdown(deviceId: String) {
        countdownTasks.remove(deviceId)?.let { handler.removeCallbacks(it) }
        countdownRemaining.remove(deviceId)
    }

    private fun onCountdownFinished(device: PcDevice) {
        val holder = holders[device.id] ?: return
        holder.badge.text = "꺼짐 (종료 요청 완료)"
        applyStatusColor(holder, R.color.status_err)
        holder.detail.text = "10초 유예가 끝나 PC가 종료되었습니다. 다시 켜려면 [지금 전원 켜기]를 누르세요."
        holder.detail.visibility = View.VISIBLE
        holder.powerRow.visibility = View.VISIBLE
        holder.btnPowerOff.visibility = View.VISIBLE
        holder.btnPowerOff.isEnabled = false
        holder.btnPowerOff.text = "전원 끄기"
        holder.btnCancel.visibility = View.GONE
        // PC가 꺼진 뒤 실제 상태를 잠시 후 다시 확인합니다.
        handler.postDelayed({
            if (!isFinishing && !isDestroyed) refreshStatuses()
        }, 8000L)
    }

    private fun cancelShutdownRequest(device: PcDevice) {
        val holder = holders[device.id]
        holder?.btnCancel?.isEnabled = false
        holder?.btnCancel?.text = "취소 중…"
        executor.execute {
            val result = PowerAgentClient.cancelShutdown(device)
            store.addLog(WakeLog.forDevice(device, result.ok, result.message, WakeLog.SOURCE_CANCEL))
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (result.ok) {
                    showResult(true, "종료 취소 · ${result.message}")
                } else {
                    showResult(false, "종료 취소 실패 · ${result.message}")
                }
                renderLogs()
                if (result.ok) {
                    stopCountdown(device.id)
                    updateDeviceViews(device)
                    refreshStatuses()
                } else {
                    updateDeviceViews(device)
                }
            }
        }
    }

    // ---- v2.0.0: 앱 업데이트 확인 -------------------------------------------

    private fun currentVersionName(): String = try {
        packageManager.getPackageInfo(packageName, 0).versionName ?: "2.1.0"
    } catch (e: Exception) {
        "2.1.0"
    }

    private fun checkForUpdates() {
        if (downloadingUpdate) return
        val current = currentVersionName()
        btnCheckUpdate.isEnabled = false
        btnCheckUpdate.text = "🔄 확인 중…"
        executor.execute {
            val result = UpdateChecker.check(current)
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                btnCheckUpdate.isEnabled = true
                btnCheckUpdate.text = "🔄 업데이트 확인"
                when (result) {
                    is UpdateCheckResult.UpToDate -> showInfoDialog(
                        "업데이트 확인",
                        "지금이 최신 버전입니다. (v${result.version})"
                    )
                    is UpdateCheckResult.Failed -> showUpdateFailedDialog(result.message, current)
                    is UpdateCheckResult.Available -> showUpdateAvailableDialog(result.info)
                }
            }
        }
    }

    private fun showUpdateFailedDialog(message: String, current: String) {
        MaterialAlertDialogBuilder(this)
            .setTitle("업데이트 확인")
            .setMessage(
                "$message\n\n현재 버전: v$current\n" +
                    "GitHub 릴리스 페이지를 브라우저에서 열어 직접 받아 보실 수 있습니다."
            )
            .setPositiveButton("브라우저에서 열기") { _, _ -> openBrowser(UpdateChecker.RELEASES_PAGE) }
            .setNegativeButton("닫기", null)
            .show()
    }

    private fun showUpdateAvailableDialog(info: UpdateInfo) {
        val message = buildString {
            append("현재 버전: v").append(currentVersionName()).append('\n')
            append("새 버전: v").append(info.version).append("\n\n")
            if (info.apkUrl == null) {
                append("이 릴리스에는 APK 파일이 없습니다. 릴리스 페이지에서 받아 주세요.")
            } else {
                append("탭 한 번으로 APK를 내려받은 뒤 설치 화면을 엽니다.\n")
                append("(처음에는 '이 출처의 앱 설치'를 허용해 주셔야 합니다.)")
            }
            if (info.notes.isNotBlank()) {
                append("\n\n").append(info.notes.take(600))
            }
        }
        val builder = MaterialAlertDialogBuilder(this)
            .setTitle("새 버전 v${info.version}")
            .setMessage(message)
            .setNegativeButton("나중에", null)
        if (info.apkUrl != null) {
            builder.setPositiveButton("다운로드 및 설치") { _, _ -> startUpdateDownload(info) }
        } else {
            builder.setPositiveButton("릴리스 페이지 열기") { _, _ -> openBrowser(info.htmlUrl) }
        }
        builder.show()
    }

    private fun startUpdateDownload(info: UpdateInfo) {
        val url = info.apkUrl ?: return
        if (downloadingUpdate) return
        downloadingUpdate = true
        btnCheckUpdate.isEnabled = false
        btnCheckUpdate.text = "⬇ 내려받는 중… 0%"
        val fileName = info.apkName?.takeIf { it.endsWith(".apk", ignoreCase = true) }
            ?: "pc-remote-power-v${info.version}.apk"
        val dest = File(File(cacheDir, "update"), fileName)
        downloadExecutor.execute {
            val (ok, detail) = UpdateChecker.downloadApk(url, dest) { percent ->
                runOnUiThread {
                    if (!isFinishing && !isDestroyed) {
                        btnCheckUpdate.text = "⬇ 내려받는 중… ${percent}%"
                    }
                }
            }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                downloadingUpdate = false
                btnCheckUpdate.isEnabled = true
                btnCheckUpdate.text = "🔄 업데이트 확인"
                if (ok) {
                    pendingInstallFile = dest
                    tryInstallPendingApk()
                } else {
                    MaterialAlertDialogBuilder(this)
                        .setTitle("다운로드 실패")
                        .setMessage("$detail\n\n브라우저에서 릴리스 페이지를 열어 직접 받아 보실 수 있습니다.")
                        .setPositiveButton("브라우저에서 열기") { _, _ -> openBrowser(info.htmlUrl) }
                        .setNegativeButton("닫기", null)
                        .show()
                }
            }
        }
    }

    private fun tryInstallPendingApk() {
        val file = pendingInstallFile ?: return
        if (!file.exists()) {
            pendingInstallFile = null
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !packageManager.canRequestPackageInstalls()) {
            MaterialAlertDialogBuilder(this)
                .setTitle("설치 권한 허용")
                .setMessage("업데이트 APK를 설치하려면 이 앱의 '출처를 알 수 없는 앱 설치' 권한이 필요합니다.\n\n[설정으로 이동]을 누른 뒤 '허용'을 켜고 뒤로 돌아오면 설치 화면이 열립니다.")
                .setPositiveButton("설정으로 이동") { _, _ ->
                    try {
                        startActivity(
                            Intent(
                                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                Uri.parse("package:$packageName")
                            )
                        )
                    } catch (e: Exception) {
                        openAppDetailsSettings()
                    }
                }
                .setNegativeButton("취소") { _, _ -> pendingInstallFile = null }
                .show()
            return
        }
        try {
            val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", file)
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            pendingInstallFile = null
            startActivity(intent)
        } catch (e: Exception) {
            pendingInstallFile = null
            showInfoDialog("설치 화면을 열지 못했습니다", "${e.message ?: "알 수 없는 오류"}\n\n${file.absolutePath}")
        }
    }

    private fun showInfoDialog(title: String, message: String) {
        MaterialAlertDialogBuilder(this)
            .setTitle(title)
            .setMessage(message)
            .setPositiveButton("확인", null)
            .show()
    }

    private fun openBrowser(url: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (e: Exception) {
            showResult(false, "브라우저를 열 수 없습니다: $url")
        }
    }

    // ---- WOL 켜기 (v2.1.0: ipTIME 원격 WOL + UDP + 정직한 상태) -----------------

    private fun restoreWakeButton(deviceId: String) {
        val button = wakeButtons[deviceId]
        button?.isEnabled = true
        button?.text = "지금 전원 켜기"
    }

    private fun wakeNow(device: PcDevice) {
        if (!device.isReady) {
            showResultCard(
                "실패",
                if (device.isIpTimeMode) "MAC 주소와 ipTIME 주소(또는 호스트)를 먼저 입력해 주세요. '설정'에서 입력할 수 있습니다."
                else "MAC 주소와 호스트를 먼저 입력해 주세요. '설정'에서 입력할 수 있습니다.",
                R.color.status_err
            )
            return
        }
        val button = wakeButtons[device.id]
        button?.isEnabled = false
        button?.text = "신호 전송 중…"
        executor.execute {
            if (!WolSender.hasNetwork(this)) {
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    restoreWakeButton(device.id)
                    showResultCard("실패", "네트워크에 연결되어 있지 않습니다.", R.color.status_err)
                }
                return@execute
            }
            // v2.1.0: ipTIME 원격 WOL(공유기 내장 WOL 기능) 또는 UDP 9 를 같은 경로로 보냅니다.
            val outcome = WakeDispatcher.send(store, device)
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                when {
                    outcome.sent -> onWakeSignalSent(device, outcome, WakeLog.SOURCE_MANUAL)
                    outcome.captchaRequired -> {
                        restoreWakeButton(device.id)
                        showResultCard("보안문자 필요", outcome.detail, R.color.status_warn)
                        openCaptchaDialog(device)
                    }
                    else -> {
                        store.addLog(WakeLog.forDevice(device, false, outcome.detail, WakeLog.SOURCE_MANUAL))
                        renderDevices()
                        renderLogs()
                        showResultCard("실패", outcome.detail, R.color.status_err)
                    }
                }
            }
        }
    }

    /** WOL 신호를 보낸 직후: 기록은 "전송됨"(주황)으로 남기고, 에이전트로 실제 부팅을 확인합니다. */
    private fun onWakeSignalSent(device: PcDevice, outcome: WakeOutcome, source: String) {
        val log = WakeLog.forDevice(device, true, outcome.detail, source, WakeLog.STATUS_SENT)
        store.addLog(log)
        renderDevices()
        renderLogs()
        showResultCard("전송됨", outcome.detail, R.color.status_warn)
        if (device.hasAgent) {
            startBootPolling(device, log.id, log.createdAt)
        }
    }

    // ---- v2.1.0: 전송됨 → 켜짐 완료 / 미확인 (에이전트 /status 폴링) -------------

    private fun startBootPolling(device: PcDevice, logId: Long, sentAt: Long) {
        pollingIds.add(device.id)
        pollingNotes[device.id] = "WOL 신호 전송 후 부팅 확인 중… (0초 경과)"
        checkingIds.remove(device.id)
        statusMap[device.id] = StatusCheck.Checking
        updateDeviceViews(device)
        schedulePollTick(device.id, logId, sentAt)
    }

    private fun schedulePollTick(deviceId: String, logId: Long, sentAt: Long) {
        pollTasks.remove(deviceId)?.let { handler.removeCallbacks(it) }
        val tick = object : Runnable {
            override fun run() {
                if (isFinishing || isDestroyed) return
                val current = store.loadDevices().firstOrNull { it.id == deviceId }
                if (current == null || !current.hasAgent) {
                    stopBootPolling(deviceId)
                    return
                }
                val elapsed = ((System.currentTimeMillis() - sentAt) / 1000L).toInt().coerceAtLeast(0)
                if (elapsed >= BootVerification.TIMEOUT_SEC) {
                    finishBootPollingTimeout(current, logId)
                    return
                }
                executor.execute {
                    val status = PowerAgentClient.fetchStatus(current)
                    handler.post {
                        if (isFinishing || isDestroyed) return@post
                        if (status is StatusCheck.On) {
                            val nowElapsed = ((System.currentTimeMillis() - sentAt) / 1000L).toInt().coerceAtLeast(0)
                            stopBootPolling(deviceId)
                            checkingIds.remove(deviceId)
                            statusMap[deviceId] = status
                            updateDeviceViews(current)
                            BootVerification.markConfirmed(store, logId, nowElapsed, status.hostname)
                            renderLogs()
                            showResultCard(
                                "켜짐 완료",
                                BootVerification.confirmedDetail(nowElapsed, status.hostname),
                                R.color.status_ok
                            )
                        } else {
                            pollingNotes[deviceId] = "WOL 신호 전송 후 부팅 확인 중… (${elapsed}초 경과)"
                            updateDeviceViews(current)
                            schedulePollTick(deviceId, logId, sentAt)
                        }
                    }
                }
            }
        }
        pollTasks[deviceId] = tick
        handler.postDelayed(tick, BootVerification.POLL_INTERVAL_SEC * 1000L)
    }

    private fun finishBootPollingTimeout(device: PcDevice, logId: Long) {
        stopBootPolling(device.id)
        BootVerification.markUnconfirmed(store, logId)
        renderLogs()
        showResultCard("미확인", BootVerification.unconfirmedDetail(), R.color.status_err)
        statusMap.remove(device.id)
        refreshStatuses()
    }

    private fun stopBootPolling(deviceId: String) {
        pollTasks.remove(deviceId)?.let { handler.removeCallbacks(it) }
        pollingNotes.remove(deviceId)
        pollingIds.remove(deviceId)
    }

    // ---- v2.1.0: ipTIME 보안문자(Captcha) 입력 창 ------------------------------

    private fun openCaptchaDialog(device: PcDevice) {
        if (!device.hasIpTimeConfig) {
            showResultCard("실패", "ipTIME 관리자 아이디·비밀번호를 먼저 설정해 주세요.", R.color.status_err)
            return
        }
        val client = WakeDispatcher.createIpTimeClient(store, device)
        val button = wakeButtons[device.id]
        button?.isEnabled = false
        button?.text = "보안문자 확인 중…"
        executor.execute {
            val challenge = client.prepareCaptcha()
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (challenge == null) {
                    restoreWakeButton(device.id)
                    showResultCard(
                        "보안문자 실패",
                        "ipTIME 보안문자 그림을 받지 못했습니다. 공유기 주소·포트(8888)를 확인해 주세요.",
                        R.color.status_err
                    )
                } else {
                    showCaptchaDialog(device, client, challenge, null)
                }
            }
        }
    }

    private fun showCaptchaDialog(
        device: PcDevice,
        client: IpTimeWolClient,
        initial: CaptchaChallenge,
        initialMessage: String?
    ) {
        val view = LayoutInflater.from(this).inflate(R.layout.dialog_captcha, null)
        val ivCaptcha = view.findViewById<ImageView>(R.id.ivCaptcha)
        val tilCaptcha = view.findViewById<TextInputLayout>(R.id.tilCaptcha)
        val etCaptcha = view.findViewById<TextInputEditText>(R.id.etCaptcha)
        val tvMessage = view.findViewById<TextView>(R.id.tvCaptchaMessage)

        var current = initial

        fun applyChallenge(challenge: CaptchaChallenge, message: String?) {
            current = challenge
            ivCaptcha.setImageBitmap(decodeCaptchaGif(challenge.imageBytes))
            etCaptcha.setText("")
            tilCaptcha.error = null
            tvMessage.text = buildString {
                append(message ?: "위 그림의 보안문자(영문·숫자)를 입력하면 PC를 켭니다.")
                append("\n공유기 설정에서 보안문자를 끄면 다음부터는 바로 켜집니다.")
            }
        }
        applyChallenge(initial, initialMessage)

        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle("ipTIME 보안문자")
            .setView(view)
            .setPositiveButton("켜기", null)
            .setNeutralButton("다른 문자", null)
            .setNegativeButton("취소", null)
            .create()

        dialog.setOnDismissListener {
            restoreWakeButton(device.id)
        }
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE)?.setOnClickListener {
                val code = etCaptcha.text?.toString()?.trim().orEmpty()
                if (code.isEmpty()) {
                    tilCaptcha.error = "보안문자를 입력해 주세요."
                    return@setOnClickListener
                }
                tilCaptcha.error = null
                val mac = device.normalizedMac ?: return@setOnClickListener
                val positive = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
                positive?.isEnabled = false
                val answer = CaptchaAnswer(current.file, code)
                executor.execute {
                    val result = client.wake(mac, answer, false)
                    val outcome = WakeDispatcher.recordIpTimeResult(store, device, result, client.sessionCookie)
                    runOnUiThread {
                        if (isFinishing || isDestroyed) return@runOnUiThread
                        when {
                            outcome.sent -> {
                                dialog.dismiss()
                                onWakeSignalSent(device, outcome, WakeLog.SOURCE_MANUAL)
                            }
                            outcome.captchaRequired -> {
                                executor.execute {
                                    val next = client.fetchCaptcha()
                                    runOnUiThread {
                                        if (isFinishing || isDestroyed) return@runOnUiThread
                                        positive?.isEnabled = true
                                        if (next != null) {
                                            applyChallenge(next, outcome.detail)
                                        } else {
                                            dialog.dismiss()
                                            restoreWakeButton(device.id)
                                            showResultCard(
                                                "보안문자 실패",
                                                "새 보안문자 그림을 받지 못했습니다. 다시 시도해 주세요.",
                                                R.color.status_err
                                            )
                                        }
                                    }
                                }
                            }
                            else -> {
                                dialog.dismiss()
                                store.addLog(WakeLog.forDevice(device, false, outcome.detail, WakeLog.SOURCE_MANUAL))
                                renderDevices()
                                renderLogs()
                                showResultCard("실패", outcome.detail, R.color.status_err)
                            }
                        }
                    }
                }
            }
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL)?.setOnClickListener {
                val neutral = dialog.getButton(AlertDialog.BUTTON_NEUTRAL)
                neutral?.isEnabled = false
                executor.execute {
                    val next = client.fetchCaptcha()
                    runOnUiThread {
                        if (isFinishing || isDestroyed) return@runOnUiThread
                        neutral?.isEnabled = true
                        if (next != null) {
                            applyChallenge(next, null)
                        } else {
                            tilCaptcha.error = "새 보안문자를 받지 못했습니다."
                        }
                    }
                }
            }
        }
        dialog.show()
    }

    @Suppress("DEPRECATION")
    private fun decodeCaptchaGif(bytes: ByteArray): Bitmap? {
        try {
            val movie = Movie.decodeByteArray(bytes, 0, bytes.size) ?: return null
            val w = if (movie.width() > 0) movie.width() else 200
            val h = if (movie.height() > 0) movie.height() else 70
            val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            canvas.drawColor(Color.WHITE)
            movie.setTime(0)
            movie.draw(canvas, 0f, 0f)
            return bitmap
        } catch (e: Exception) {
            return null
        }
    }

    private fun showResult(ok: Boolean, message: String) {
        showResultCard(if (ok) "성공" else "실패", message, if (ok) R.color.status_ok else R.color.status_err)
    }

    private fun showResultCard(prefix: String, message: String, colorRes: Int) {
        resultCard.visibility = View.VISIBLE
        tvResult.text = "$prefix · $message\n${timeFormat.format(Date())}"
        tvResult.setTextColor(ContextCompat.getColor(this, colorRes))
    }

    private fun renderLogs() {
        val logs = store.loadLogs()
        logContainer.removeAllViews()
        tvLogCount.text = "${logs.size}건 / 최대 ${DeviceStore.MAX_LOGS}건"
        if (logs.isEmpty()) {
            logCard.visibility = View.GONE
            return
        }
        logCard.visibility = View.VISIBLE
        val inflater = LayoutInflater.from(this)
        logs.forEach { log ->
            val item = inflater.inflate(R.layout.item_log, logContainer, false)
            val tvStatus = item.findViewById<TextView>(R.id.tvLogStatus)
            val tvName = item.findViewById<TextView>(R.id.tvLogName)
            val tvSource = item.findViewById<TextView>(R.id.tvLogSource)
            val tvTime = item.findViewById<TextView>(R.id.tvLogTime)
            val tvDetail = item.findViewById<TextView>(R.id.tvLogDetail)

            // v2.1.0: 전송됨(주황) → 켜짐 완료(초록) / 미확인·실패(빨강)
            tvStatus.text = log.statusLabel
            val statusColorRes = when {
                !log.ok -> R.color.status_err
                log.status == WakeLog.STATUS_SENT -> R.color.status_warn
                log.status == WakeLog.STATUS_UNCONFIRMED -> R.color.status_err
                else -> R.color.status_ok
            }
            tvStatus.setTextColor(ContextCompat.getColor(this, statusColorRes))
            tvName.text = log.deviceName
            tvSource.text = log.sourceLabel
            tvTime.text = if (log.createdAt > 0L) timeFormat.format(Date(log.createdAt)) else ""
            tvDetail.text = log.detail
            logContainer.addView(item)
        }
    }

    private fun openExactAlarmSettings() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            try {
                startActivity(
                    Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:$packageName"))
                )
            } catch (e: Exception) {
                openAppDetailsSettings()
            }
        } else {
            openAppDetailsSettings()
        }
    }

    private fun requestIgnoreBatteryOptimization() {
        try {
            startActivity(
                Intent(
                    Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                    Uri.parse("package:$packageName")
                )
            )
        } catch (e: Exception) {
            try {
                startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            } catch (e2: Exception) {
                openAppDetailsSettings()
            }
        }
    }

    private fun openAppDetailsSettings() {
        try {
            startActivity(
                Intent(
                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:$packageName")
                )
            )
        } catch (e: Exception) {
            // 열 수 있는 설정 화면이 없으면 무시합니다.
        }
    }
}
