package kr.jongsu.pcremotepower

import android.app.Activity
import android.app.TimePickerDialog
import android.view.LayoutInflater
import android.view.View
import android.widget.RadioGroup
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import com.google.android.material.button.MaterialButton
import com.google.android.material.chip.Chip
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import java.util.Calendar

/**
 * PC 프로필 추가/수정/삭제 다이얼로그.
 * device가 null이면 새 PC 추가, 아니면 기존 프로필 수정 모드입니다.
 *
 * v2.1.0: 전원 켜기 방식(ipTIME 원격 WOL / 직접 UDP 9)과 ipTIME 관리자 정보(주소·원격 관리 포트·아이디·비밀번호)를
 * 추가로 입력합니다.
 */
object DeviceEditDialog {
    private val HOST_REGEX = Regex("^[A-Za-z0-9]([A-Za-z0-9._-]*[A-Za-z0-9])?$")

    fun show(activity: Activity, device: PcDevice?, onChanged: () -> Unit) {
        val isNew = device == null
        val editing = device ?: PcDevice.newDevice()
        val store = DeviceStore(activity)
        val view = LayoutInflater.from(activity).inflate(R.layout.dialog_device_edit, null)

        val tilName = view.findViewById<TextInputLayout>(R.id.tilName)
        val etName = view.findViewById<TextInputEditText>(R.id.etName)
        val rgWakeMode = view.findViewById<RadioGroup>(R.id.rgWakeMode)
        val rbModeIpTime = view.findViewById<View>(R.id.rbModeIpTime)
        val rbModeUdp = view.findViewById<View>(R.id.rbModeUdp)
        val iptimePanel = view.findViewById<View>(R.id.iptimePanel)
        val tilHost = view.findViewById<TextInputLayout>(R.id.tilHost)
        val etHost = view.findViewById<TextInputEditText>(R.id.etHost)
        val tilMac = view.findViewById<TextInputLayout>(R.id.tilMac)
        val etMac = view.findViewById<TextInputEditText>(R.id.etMac)
        val tilPort = view.findViewById<TextInputLayout>(R.id.tilPort)
        val etPort = view.findViewById<TextInputEditText>(R.id.etPort)
        val tilIpTimeHost = view.findViewById<TextInputLayout>(R.id.tilIpTimeHost)
        val etIpTimeHost = view.findViewById<TextInputEditText>(R.id.etIpTimeHost)
        val tilIpTimePort = view.findViewById<TextInputLayout>(R.id.tilIpTimePort)
        val etIpTimePort = view.findViewById<TextInputEditText>(R.id.etIpTimePort)
        val tilIpTimeUser = view.findViewById<TextInputLayout>(R.id.tilIpTimeUser)
        val etIpTimeUser = view.findViewById<TextInputEditText>(R.id.etIpTimeUser)
        val tilIpTimePass = view.findViewById<TextInputLayout>(R.id.tilIpTimePass)
        val etIpTimePass = view.findViewById<TextInputEditText>(R.id.etIpTimePass)
        val tilAgentPort = view.findViewById<TextInputLayout>(R.id.tilAgentPort)
        val etAgentPort = view.findViewById<TextInputEditText>(R.id.etAgentPort)
        val tilToken = view.findViewById<TextInputLayout>(R.id.tilToken)
        val etToken = view.findViewById<TextInputEditText>(R.id.etToken)
        val swSchedule = view.findViewById<MaterialSwitch>(R.id.swSchedule)
        val schedulePanel = view.findViewById<View>(R.id.schedulePanel)
        val btnPickTime = view.findViewById<MaterialButton>(R.id.btnPickTime)
        val tvFormError = view.findViewById<TextView>(R.id.tvFormError)

        val chipIds = linkedMapOf(
            Calendar.MONDAY to R.id.chipMon,
            Calendar.TUESDAY to R.id.chipTue,
            Calendar.WEDNESDAY to R.id.chipWed,
            Calendar.THURSDAY to R.id.chipThu,
            Calendar.FRIDAY to R.id.chipFri,
            Calendar.SATURDAY to R.id.chipSat,
            Calendar.SUNDAY to R.id.chipSun
        )

        var hour = editing.scheduleHour
        var minute = editing.scheduleMinute

        fun updateTimeButton() {
            btnPickTime.text = "켜지는 시각  ${formatTime(hour, minute)}"
        }

        fun isIpTimeSelected(): Boolean = rgWakeMode.checkedRadioButtonId == R.id.rbModeIpTime

        fun updateModePanel() {
            iptimePanel.visibility = if (isIpTimeSelected()) View.VISIBLE else View.GONE
        }

        etName.setText(editing.name)
        etHost.setText(editing.host)
        etMac.setText(editing.mac)
        etPort.setText(editing.port.toString())
        etAgentPort.setText(editing.agentPort.toString())
        etToken.setText(editing.token)
        etIpTimeHost.setText(editing.iptimeHost)
        etIpTimePort.setText(editing.iptimePort.toString())
        etIpTimeUser.setText(editing.iptimeUser)
        etIpTimePass.setText(editing.iptimePass)
        if (editing.isIpTimeMode) {
            rgWakeMode.check(R.id.rbModeIpTime)
        } else {
            rgWakeMode.check(R.id.rbModeUdp)
        }
        updateModePanel()
        swSchedule.isChecked = editing.scheduleEnabled
        schedulePanel.visibility = if (editing.scheduleEnabled) View.VISIBLE else View.GONE
        chipIds.forEach { (day, chipId) ->
            view.findViewById<Chip>(chipId).isChecked = editing.scheduleDays.contains(day)
        }
        updateTimeButton()

        rgWakeMode.setOnCheckedChangeListener { _, _ ->
            updateModePanel()
            tvFormError.visibility = View.GONE
        }
        rbModeIpTime.setOnClickListener { updateModePanel() }
        rbModeUdp.setOnClickListener { updateModePanel() }

        swSchedule.setOnCheckedChangeListener { _, checked ->
            schedulePanel.visibility = if (checked) View.VISIBLE else View.GONE
            tvFormError.visibility = View.GONE
        }

        btnPickTime.setOnClickListener {
            TimePickerDialog(activity, { _, selectedHour, selectedMinute ->
                hour = selectedHour
                minute = selectedMinute
                updateTimeButton()
            }, hour, minute, true).show()
        }

        val builder = MaterialAlertDialogBuilder(activity)
            .setTitle(if (isNew) "PC 추가" else "PC 설정")
            .setView(view)
            .setPositiveButton("저장", null)
            .setNegativeButton("취소", null)
        if (!isNew) {
            builder.setNeutralButton("삭제", null)
        }
        val dialog = builder.create()

        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE)?.setOnClickListener {
                tilName.error = null
                tilHost.error = null
                tilMac.error = null
                tilPort.error = null
                tilIpTimeHost.error = null
                tilIpTimePort.error = null
                tilIpTimeUser.error = null
                tilIpTimePass.error = null
                tilAgentPort.error = null
                tilToken.error = null
                tvFormError.visibility = View.GONE

                val name = etName.text?.toString()?.trim().orEmpty()
                if (name.isEmpty()) {
                    tilName.error = "PC 이름을 입력해 주세요."
                    return@setOnClickListener
                }

                val host = etHost.text?.toString()?.trim().orEmpty()
                if (host.isNotEmpty() && !HOST_REGEX.matches(host)) {
                    tilHost.error = "호스트 형식이 올바르지 않습니다. 예: myhome.iptime.org 또는 192.168.0.255"
                    return@setOnClickListener
                }

                val rawMac = etMac.text?.toString()?.trim().orEmpty()
                val mac = if (rawMac.isEmpty()) "" else MacUtils.normalizeMac(rawMac)
                if (mac == null) {
                    tilMac.error = "MAC 주소 형식이 올바르지 않습니다. 예: AA:BB:CC:DD:EE:FF"
                    return@setOnClickListener
                }

                val portText = etPort.text?.toString()?.trim().orEmpty()
                val port: Int? = if (portText.isEmpty()) 9 else portText.toIntOrNull()
                if (port == null || port !in 1..65535) {
                    tilPort.error = "1~65535 사이 숫자를 입력해 주세요."
                    return@setOnClickListener
                }

                // v2.1.0: ipTIME 원격 WOL 설정
                val ipTimeMode = isIpTimeSelected()
                val ipTimeHost = etIpTimeHost.text?.toString()?.trim().orEmpty()
                if (ipTimeHost.isNotEmpty() && !HOST_REGEX.matches(ipTimeHost)) {
                    tilIpTimeHost.error = "ipTIME 주소 형식이 올바르지 않습니다. 예: 220.86.10.49 또는 dnucare.iptime.org"
                    return@setOnClickListener
                }
                val ipTimePortText = etIpTimePort.text?.toString()?.trim().orEmpty()
                val ipTimePort: Int? = if (ipTimePortText.isEmpty()) {
                    PcDevice.DEFAULT_IPTIME_PORT
                } else {
                    ipTimePortText.toIntOrNull()
                }
                if (ipTimePort == null || ipTimePort !in 1..65535) {
                    tilIpTimePort.error = "1~65535 사이 숫자를 입력해 주세요. (기본 8888)"
                    return@setOnClickListener
                }
                val ipTimeUser = etIpTimeUser.text?.toString()?.trim().orEmpty()
                val ipTimePass = etIpTimePass.text?.toString().orEmpty().trim()
                if (ipTimeMode) {
                    if (ipTimeUser.isNotEmpty() != ipTimePass.isNotEmpty()) {
                        if (ipTimeUser.isEmpty()) tilIpTimeUser.error = "아이디를 함께 입력해 주세요."
                        if (ipTimePass.isEmpty()) tilIpTimePass.error = "비밀번호를 함께 입력해 주세요."
                        return@setOnClickListener
                    }
                    if (ipTimeUser.isNotEmpty() && ipTimeHost.isEmpty() && host.isEmpty()) {
                        showFormError(tvFormError, activity, "ipTIME 공유기 주소(외부 IP 또는 DDNS)를 입력해 주세요.")
                        return@setOnClickListener
                    }
                }

                // v2.0.0: PC 에이전트 포트(기본 47890)와 비밀 토큰
                val agentPortText = etAgentPort.text?.toString()?.trim().orEmpty()
                val agentPort: Int = if (agentPortText.isEmpty()) {
                    PcDevice.DEFAULT_AGENT_PORT
                } else {
                    agentPortText.toIntOrNull() ?: 0
                }
                if (agentPort !in 1..65535) {
                    tilAgentPort.error = "1~65535 사이 숫자를 입력해 주세요. (기본 47890)"
                    return@setOnClickListener
                }

                val token = etToken.text?.toString()?.trim().orEmpty()
                if (token.any { it.isWhitespace() }) {
                    tilToken.error = "토큰에는 공백이 없어야 합니다. PC 화면의 32자 토큰을 그대로 붙여넣어 주세요."
                    return@setOnClickListener
                }
                if (token.isNotEmpty() && host.isEmpty()) {
                    showFormError(tvFormError, activity, "비밀 토큰을 쓰려면 호스트(DDNS 또는 IP)도 함께 입력해 주세요.")
                    return@setOnClickListener
                }

                val selectedDays = mutableSetOf<Int>()
                chipIds.forEach { (day, chipId) ->
                    if (view.findViewById<Chip>(chipId).isChecked) {
                        selectedDays.add(day)
                    }
                }

                val scheduleOn = swSchedule.isChecked
                if (scheduleOn && selectedDays.isEmpty()) {
                    showFormError(tvFormError, activity, "예약 켜기를 사용하려면 요일을 하나 이상 선택해 주세요.")
                    return@setOnClickListener
                }
                val hasWakeAddress = if (ipTimeMode) {
                    ipTimeHost.isNotEmpty() || host.isNotEmpty()
                } else {
                    host.isNotEmpty()
                }
                if (scheduleOn && (mac.isEmpty() || !hasWakeAddress)) {
                    showFormError(
                        tvFormError,
                        activity,
                        if (ipTimeMode) "예약 켜기를 사용하려면 MAC 주소와 ipTIME 주소(또는 호스트)를 입력해 주세요."
                        else "예약 켜기를 사용하려면 호스트와 MAC 주소를 모두 입력해 주세요."
                    )
                    return@setOnClickListener
                }

                val updated = editing.copy(
                    name = name,
                    host = host,
                    mac = mac,
                    port = port,
                    scheduleEnabled = scheduleOn,
                    scheduleHour = hour,
                    scheduleMinute = minute,
                    scheduleDays = selectedDays,
                    agentPort = agentPort,
                    token = token,
                    wakeMode = if (ipTimeMode) PcDevice.MODE_IPTIME else PcDevice.MODE_UDP,
                    iptimeHost = ipTimeHost,
                    iptimePort = ipTimePort,
                    iptimeUser = ipTimeUser,
                    iptimePass = ipTimePass
                )
                store.upsertDevice(updated)
                WakeScheduler.rescheduleDevice(activity, updated)
                dialog.dismiss()
                onChanged()
            }

            if (!isNew) {
                dialog.getButton(AlertDialog.BUTTON_NEUTRAL)?.apply {
                    setTextColor(ContextCompat.getColor(activity, R.color.status_err))
                    setOnClickListener {
                        MaterialAlertDialogBuilder(activity)
                            .setTitle("PC 삭제")
                            .setMessage("'${editing.name}' 설정과 예약을 삭제할까요?")
                            .setPositiveButton("삭제") { _, _ ->
                                store.deleteDevice(editing.id)
                                WakeScheduler.cancelDevice(activity, editing.id)
                                dialog.dismiss()
                                onChanged()
                            }
                            .setNegativeButton("취소", null)
                            .show()
                    }
                }
            }
        }

        dialog.show()
    }

    private fun showFormError(view: TextView, activity: Activity, message: String) {
        view.text = message
        view.setTextColor(ContextCompat.getColor(activity, R.color.status_err))
        view.visibility = View.VISIBLE
    }
}
