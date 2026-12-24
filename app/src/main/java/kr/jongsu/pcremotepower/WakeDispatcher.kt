package kr.jongsu.pcremotepower

/**
 * 켜기 요청 결과.
 * - sent: WOL 신호를 공유기(ipTIME) 또는 UDP 로 보냈는지 여부. 실제 부팅 여부는 별도 확인(전송됨 → 켜짐 완료/미확인).
 * - captchaRequired: ipTIME 보안문자(Captcha) 입력이 필요해 멈췄는지 여부
 */
data class WakeOutcome(
    val sent: Boolean,
    val detail: String,
    val captchaRequired: Boolean = false
)

/**
 * v2.1.0: "지금 전원 켜기" 와 예약 켜기 모두 이 곳을 거칩니다.
 * - ipTIME 모드 + 관리자 정보 있음 → IpTimeWolClient 로 공유기 내장 WOL 기능 실행
 * - ipTIME 모드 + 관리자 정보 없음 → 기존 호스트로 UDP 9 매직 패킷 대체 전송
 * - 직접 UDP 모드 → 기존 WolSender
 */
object WakeDispatcher {

    /** ipTIME 세션을 저장하는 키 (기기·공유기·아이디가 바뀌면 새로 로그인). */
    fun routerSessionKey(device: PcDevice): String =
        "${device.id}|${device.ipTimeHostEffective.lowercase()}|${device.iptimePort}|${device.iptimeUser}"

    fun createIpTimeClient(store: DeviceStore, device: PcDevice): IpTimeWolClient {
        val saved = store.loadRouterSession(routerSessionKey(device))
        val config = RouterConfig(
            host = device.ipTimeHostEffective,
            port = device.iptimePort,
            user = device.iptimeUser,
            pass = device.iptimePass
        )
        return IpTimeWolClient(config, saved.cookie)
    }

    /** 보안문자 없이 아이디/비밀번호만으로 로그인을 시도해도 되는지. */
    fun allowPasswordOnly(store: DeviceStore, device: PcDevice): Boolean {
        val saved = store.loadRouterSession(routerSessionKey(device))
        return !saved.captchaRequired || saved.passwordOnlyOk
    }

    /** 전체 흐름: (세션 재사용 → 로그인) → 공유기 WOL → 세션·학습 결과 저장. */
    fun send(store: DeviceStore, device: PcDevice, captcha: CaptchaAnswer? = null): WakeOutcome {
        if (!device.isReady) {
            return WakeOutcome(
                false,
                if (device.isIpTimeMode) "MAC 주소와 ipTIME 주소(또는 호스트)를 먼저 입력해 주세요. '설정'에서 입력할 수 있습니다."
                else "MAC 주소와 호스트를 먼저 입력해 주세요. '설정'에서 입력할 수 있습니다."
            )
        }
        if (device.isIpTimeMode) {
            if (device.hasIpTimeConfig) {
                val session = store.loadRouterSession(routerSessionKey(device))
                val savedCookie = session.cookie
                val client = createIpTimeClient(store, device)
                val allowPassword = captcha == null && (!session.captchaRequired || session.passwordOnlyOk)
                val mac = device.normalizedMac ?: return WakeOutcome(false, "MAC 주소 형식이 올바르지 않습니다.")
                val result = client.wake(mac, captcha, allowPassword)
                return recordIpTimeResult(store, device, result, client.sessionCookie ?: savedCookie)
            }
            if (device.host.isBlank()) {
                return WakeOutcome(false, "ipTIME 관리자 아이디·비밀번호를 입력하거나, 직접 UDP용 호스트를 입력해 주세요.")
            }
            val udp = WolSender.send(device.host, device.port, device.mac)
            return if (udp.ok) {
                WakeOutcome(true, "UDP 매직 패킷을 보냈습니다 (${device.host}:${device.port} · ipTIME 로그인 미설정으로 대체 전송). 실제 부팅 확인 중...")
            } else {
                WakeOutcome(false, udp.detail)
            }
        }
        val udp = WolSender.send(device.host, device.port, device.mac)
        return if (udp.ok) {
            WakeOutcome(true, "UDP 매직 패킷을 보냈습니다 (${device.host}:${device.port}). 실제 부팅 확인 중...")
        } else {
            WakeOutcome(false, udp.detail)
        }
    }

    /**
     * IpTimeWolClient.wake() 결과를 세션 저장소에 반영하고 WakeOutcome 으로 바꿉니다.
     * (보안문자 입력 창에서 직접 만든 클라이언트의 결과도 이 함수로 기록합니다.)
     */
    fun recordIpTimeResult(
        store: DeviceStore,
        device: PcDevice,
        result: IpTimeWakeResult,
        cookieFallback: String? = null
    ): WakeOutcome {
        val key = routerSessionKey(device)
        val saved = store.loadRouterSession(key)
        val newCookie = result.cookie ?: cookieFallback
        var updated = saved
        if (!newCookie.isNullOrBlank() && newCookie != saved.cookie) {
            updated = updated.copy(cookie = newCookie, savedAt = System.currentTimeMillis())
        }
        when {
            result.loginMethod == "password" -> {
                // 보안문자 없이 아이디/비밀번호만으로 로그인이 통했다는 뜻 → 다음부터는 보안문자 없이 시도
                updated = updated.copy(captchaRequired = false, passwordOnlyOk = true)
            }
            result.loginMethod == "captcha" -> {
                updated = updated.copy(captchaRequired = true)
            }
            result.captchaRequired -> {
                updated = updated.copy(captchaRequired = true)
            }
        }
        if (updated != saved) {
            store.saveRouterSession(key, updated)
        }
        return WakeOutcome(result.sent, result.detail, result.captchaRequired)
    }
}
