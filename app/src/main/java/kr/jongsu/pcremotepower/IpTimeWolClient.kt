package kr.jongsu.pcremotepower

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets
import java.util.Locale

/** ipTIME 공유기 원격 관리 접속 정보. */
data class RouterConfig(
    val host: String,
    val port: Int,
    val user: String,
    val pass: String
)

enum class IpTimeLoginStatus {
    LOGGED_IN,
    CAPTCHA_REQUIRED,
    BAD_CREDENTIALS,
    UNREACHABLE,
    HTTP_ERROR,
    FAILED
}

data class IpTimeLoginResult(
    val status: IpTimeLoginStatus,
    val message: String,
    val cookie: String? = null
)

/** 보안문자(Captcha) 문제: captcha_file 값과 GIF 이미지. */
class CaptchaChallenge(
    val file: String,
    val imageUrl: String,
    val imageBytes: ByteArray
)

/** 사용자가 입력한 보안문자 답. */
data class CaptchaAnswer(val file: String, val code: String)

/**
 * wake() 결과.
 * - sent: WOL 신호를 공유기에 보냈는지 여부 (실제 부팅 여부는 아님)
 * - captchaRequired: ipTIME 보안문자(Captcha) 입력이 필요해 멈췄는지 여부
 * - cookie: 로그인 후 받은 efm_session_id (다음에 재사용)
 * - loginMethod: 이번에 세션을 어떻게 얻었는지 "session" | "password" | "captcha" | null
 */
data class IpTimeWakeResult(
    val sent: Boolean,
    val detail: String,
    val captchaRequired: Boolean = false,
    val cookie: String? = null,
    val loginMethod: String? = null
)

/**
 * 구형 ipTIME 공유기(N104Q 등, 펌웨어 9.x "sess-bin" CGI)의 원격 WOL 클라이언트.
 *
 * 1) GET  /sess-bin/login_session.cgi   → efm_session_id 세션 쿠키를 받습니다.
 * 2) POST /sess-bin/login_handler.cgi   → 관리자 아이디/비밀번호(+보안문자)로 로그인.
 *    응답 본문/헤더의 efm_session_id 를 세션 쿠키로 보관하고, WOL 목록 페이지로 로그인 여부를 확인합니다.
 * 3) POST /sess-bin/timepro.cgi         → tmenu=iframe&smenu=expertconfwollist&nomore=0&wakeupchk=<MAC>&act=wake
 *    (구형 펌웨어에 따라 GET ...smenu=wol... / ...cgi-bin...smenu=remotepc... 도 차례로 시도합니다.)
 *
 * Chrome 이 붙이는 Sec-Fetch-* / Upgrade-Insecure-Requests 헤더는 구형 N104Q 펌웨어가 400 Bad Request 로
 * 거부하므로 HttpURLConnection 의 최소 헤더(User-Agent: Mozilla/5.0, Referer, Cookie)만 보냅니다.
 * 블로킹 호출이므로 반드시 백그라운드 스레드에서 호출하세요.
 */
class IpTimeWolClient(private val config: RouterConfig, savedCookie: String? = null) {

    private val cookies = linkedMapOf<String, String>()
    private var loginPageLoaded = false
    private var captchaOnLoginPage = false

    init {
        if (!savedCookie.isNullOrBlank()) {
            cookies[COOKIE_NAME] = savedCookie.trim()
        }
    }

    /** 현재 세션 쿠키 값 (없으면 null). */
    val sessionCookie: String?
        get() = cookies[COOKIE_NAME]

    /** 로그인 전에 세션 쿠키를 받고 페이지를 한 번 불러 둡니다. (보안문자 문제를 받기 전에 호출) */
    fun prepareLogin(): Boolean {
        if (loginPageLoaded) return true
        return try {
            val page = request("GET", LOGIN_SESSION_PATH)
            if (page.code == 200) {
                loginPageLoaded = true
                captchaOnLoginPage = loginPageCaptchaOn(page.body)
                true
            } else {
                false
            }
        } catch (e: Exception) {
            false
        }
    }

    /** 보안문자 문제(captcha_file + GIF)를 받아옵니다. 실패하면 null. */
    fun fetchCaptcha(): CaptchaChallenge? {
        return try {
            val res = request("GET", CAPTCHA_PATH)
            if (res.code != 200) return null
            val (file, imagePath) = parseCaptchaHtml(res.body) ?: return null
            val path = normalizePath(imagePath)
            val imgRes = request("GET", path, refererPath = CAPTCHA_PATH, acceptGif = true)
            if (imgRes.code != 200 || imgRes.bytes.isEmpty()) return null
            CaptchaChallenge(file, baseUrl(config.host, config.port) + path, imgRes.bytes)
        } catch (e: Exception) {
            null
        }
    }

    /** 보안문자를 받아 두고 준비합니다. (login_session → captcha.cgi) */
    fun prepareCaptcha(): CaptchaChallenge? {
        prepareLogin()
        return fetchCaptcha()
    }

    /** 정규화된 MAC("AA:BB:CC:DD:EE:FF")으로 PC를 켭니다. */
    fun wake(
        colonMac: String,
        captcha: CaptchaAnswer? = null,
        allowPasswordOnly: Boolean = true
    ): IpTimeWakeResult {
        if (config.host.isBlank() || config.port !in 1..65535) {
            return IpTimeWakeResult(false, "ipTIME 주소와 원격 관리 포트(기본 8888)를 확인해 주세요.")
        }
        if (config.user.isBlank() || config.pass.isBlank()) {
            return IpTimeWakeResult(false, "ipTIME 관리자 아이디와 비밀번호를 먼저 설정해 주세요.")
        }
        val mac = MacUtils.normalizeMac(colonMac)
            ?: return IpTimeWakeResult(false, "MAC 주소 형식이 올바르지 않습니다.")

        // 1) 저장해 둔 세션이 아직 살아 있으면 바로 WOL을 보냅니다.
        if (hasValidSession()) {
            val result = sendWake(mac)
            return result.copy(cookie = sessionCookie, loginMethod = "session")
        }

        // 2) 보안문자 답이 있으면 보안문자와 함께 로그인합니다.
        if (captcha != null) {
            val login = login(captcha)
            return when (login.status) {
                IpTimeLoginStatus.LOGGED_IN ->
                    sendWake(mac).copy(cookie = sessionCookie, loginMethod = "captcha")
                IpTimeLoginStatus.CAPTCHA_REQUIRED ->
                    IpTimeWakeResult(
                        false,
                        "보안문자가 올바르지 않습니다. 새 보안문자로 다시 입력해 주세요.",
                        captchaRequired = true,
                        cookie = sessionCookie
                    )
                else ->
                    IpTimeWakeResult(false, login.message, captchaRequired = false, cookie = sessionCookie)
            }
        }

        // 3) 보안문자 없이 아이디/비밀번호만으로 로그인합니다.
        if (!allowPasswordOnly) {
            return IpTimeWakeResult(false, CAPTCHA_NEEDED_MESSAGE, captchaRequired = true)
        }
        val login = login(null)
        return when (login.status) {
            IpTimeLoginStatus.LOGGED_IN ->
                sendWake(mac).copy(cookie = sessionCookie, loginMethod = "password")
            IpTimeLoginStatus.CAPTCHA_REQUIRED ->
                IpTimeWakeResult(false, CAPTCHA_NEEDED_MESSAGE, captchaRequired = true, cookie = sessionCookie)
            else ->
                IpTimeWakeResult(false, login.message, cookie = sessionCookie)
        }
    }

    /** 보관 중인 세션 쿠키가 아직 유효한지 WOL 목록 페이지로 확인합니다. */
    private fun hasValidSession(): Boolean {
        if (sessionCookie.isNullOrBlank()) return false
        return try {
            val res = request("GET", WOL_LIST_PATH)
            res.code == 200 && !looksLikeLoginPage(res.body)
        } catch (e: Exception) {
            false
        }
    }

    /** 아이디/비밀번호(+보안문자)로 로그인합니다. */
    private fun login(captcha: CaptchaAnswer?): IpTimeLoginResult {
        if (!loginPageLoaded) {
            val page = try {
                request("GET", LOGIN_SESSION_PATH)
            } catch (e: IOException) {
                return unreachable(e)
            } catch (e: Exception) {
                return failed(e)
            }
            if (page.code == 400) {
                return IpTimeLoginResult(
                    IpTimeLoginStatus.HTTP_ERROR,
                    "ipTIME 공유기가 요청을 거부했습니다 (HTTP 400). 주소·포트(8888)를 확인해 주세요."
                )
            }
            if (page.code != 200) {
                return IpTimeLoginResult(
                    IpTimeLoginStatus.HTTP_ERROR,
                    "ipTIME 로그인 페이지 응답 오류 (HTTP ${page.code})"
                )
            }
            loginPageLoaded = true
            captchaOnLoginPage = loginPageCaptchaOn(page.body)
        }

        val form = loginForm(config.user, config.pass, captcha)
        val res = try {
            request("POST", LOGIN_HANDLER_PATH, formBody = form, refererPath = LOGIN_SESSION_PATH)
        } catch (e: IOException) {
            return unreachable(e)
        } catch (e: Exception) {
            return failed(e)
        }
        if (res.code == 400) {
            return IpTimeLoginResult(
                IpTimeLoginStatus.HTTP_ERROR,
                "ipTIME 공유기가 로그인 요청을 거부했습니다 (HTTP 400)."
            )
        }
        if (res.code != 200) {
            return IpTimeLoginResult(
                IpTimeLoginStatus.HTTP_ERROR,
                "ipTIME 로그인 응답 오류 (HTTP ${res.code})"
            )
        }

        val bodyCookie = parseSessionCookie(res.body)
        if (!bodyCookie.isNullOrBlank()) {
            cookies[COOKIE_NAME] = bodyCookie
        }
        if (hasValidSession()) {
            return IpTimeLoginResult(IpTimeLoginStatus.LOGGED_IN, "ipTIME 공유기 로그인 성공", sessionCookie)
        }

        val bodyMentionsCaptcha = mentionsCaptcha(res.body)
        return when {
            captcha != null -> {
                if (bodyMentionsCaptcha) {
                    IpTimeLoginResult(
                        IpTimeLoginStatus.CAPTCHA_REQUIRED,
                        "ipTIME 보안문자가 올바르지 않습니다.",
                        sessionCookie
                    )
                } else {
                    IpTimeLoginResult(
                        IpTimeLoginStatus.BAD_CREDENTIALS,
                        "ipTIME 관리자 아이디 또는 비밀번호가 맞지 않습니다.",
                        sessionCookie
                    )
                }
            }
            bodyMentionsCaptcha || captchaOnLoginPage -> IpTimeLoginResult(
                IpTimeLoginStatus.CAPTCHA_REQUIRED,
                CAPTCHA_NEEDED_MESSAGE,
                sessionCookie
            )
            else -> IpTimeLoginResult(
                IpTimeLoginStatus.BAD_CREDENTIALS,
                "ipTIME 관리자 아이디 또는 비밀번호가 맞지 않습니다.",
                sessionCookie
            )
        }
    }

    /** 로그인된 세션으로 공유기 내장 WOL 기능을 실행합니다. */
    private fun sendWake(colonMac: String): IpTimeWakeResult {
        val dashMac = MacUtils.toDashed(colonMac)

        // 1) WOL 목록 페이지 확인 (인증 상태 점검)
        val list = try {
            request("GET", WOL_LIST_PATH)
        } catch (e: IOException) {
            return IpTimeWakeResult(false, "ipTIME 공유기 연결 실패 · ${e.message ?: "네트워크 오류"}")
        } catch (e: Exception) {
            return IpTimeWakeResult(false, "ipTIME 공유기 연결 실패: ${e.message ?: e.javaClass.simpleName}")
        }
        if (list.code == 400) {
            return IpTimeWakeResult(
                false,
                "ipTIME 공유기가 WOL 페이지 요청을 거부했습니다 (HTTP 400)."
            )
        }
        if (list.code != 200) {
            return IpTimeWakeResult(false, "ipTIME WOL 페이지 응답 오류 (HTTP ${list.code})")
        }
        if (looksLikeLoginPage(list.body)) {
            return IpTimeWakeResult(false, "ipTIME 로그인 세션이 만료되었습니다. 다시 시도해 주세요.")
        }

        // 2) 목록(iframe) 방식 POST: 콜론 MAC → 대시 MAC. 목록 페이지가 WOL 목록이 아니면 구형 경로를 먼저 시도합니다.
        val listBodyLower = list.body.lowercase(Locale.US)
        val listIsWolPage = containsMac(list.body, colonMac) ||
            listBodyLower.contains("wollist") || listBodyLower.contains("wakeupchk")
        val listAttempts = listOf(
            WakeAttempt("POST", TIMEPRO_PATH, wolForm(colonMac), true),
            WakeAttempt("POST", TIMEPRO_PATH, wolForm(dashMac), true)
        )
        val legacyAttempts = listOf(
            WakeAttempt("GET", legacyWakePath1(colonMac), null, false),
            WakeAttempt("GET", legacyWakePath2(colonMac), null, false)
        )
        val attempts = if (listIsWolPage) listAttempts + legacyAttempts else legacyAttempts + listAttempts
        var lastProblem = "ipTIME 공유기가 WOL 요청을 받아들이지 않았습니다."
        for (attempt in attempts) {
            val res = try {
                request(
                    attempt.method,
                    attempt.path,
                    formBody = attempt.formBody,
                    refererPath = if (attempt.isListPost) WOL_LIST_PATH else TIMEPRO_PATH
                )
            } catch (e: IOException) {
                lastProblem = "ipTIME 공유기 연결 실패 · ${e.message ?: "네트워크 오류"}"
                continue
            } catch (e: Exception) {
                lastProblem = "ipTIME 공유기 요청 실패: ${e.message ?: e.javaClass.simpleName}"
                continue
            }
            if (res.code == 400) {
                lastProblem = "ipTIME 공유기가 WOL 요청을 거부했습니다 (HTTP 400)."
                continue
            }
            if (res.code !in 200..399) {
                lastProblem = "ipTIME WOL 응답 오류 (HTTP ${res.code})"
                continue
            }
            if (looksLikeLoginPage(res.body)) {
                lastProblem = "ipTIME 로그인 세션이 만료되었습니다. 다시 시도해 주세요."
                continue
            }
            if (attempt.isListPost) {
                if (containsMac(res.body, colonMac) || !looksLikeErrorPage(res.body)) {
                    return IpTimeWakeResult(true, "ipTIME WOL 신호를 보냈습니다. 실제 부팅 확인 중...")
                }
                lastProblem = "ipTIME 공유기가 WOL 요청을 처리하지 못했습니다."
            } else {
                // 구형 펌웨어 경로: MAC 이 응답에 보이거나, 정상 페이지/리다이렉트면 접수된 것으로 봅니다.
                if (containsMac(res.body, colonMac) || res.code in 300..399 ||
                    res.body.isBlank() || looksLikeErrorPage(res.body).not()
                ) {
                    return IpTimeWakeResult(true, "ipTIME WOL 신호를 보냈습니다. 실제 부팅 확인 중...")
                }
                lastProblem = "ipTIME 공유기가 WOL 요청을 처리하지 못했습니다."
            }
        }
        return IpTimeWakeResult(false, lastProblem)
    }

    private data class WakeAttempt(
        val method: String,
        val path: String,
        val formBody: String?,
        val isListPost: Boolean
    )

    private class HttpResult(
        val code: Int,
        val body: String,
        val bytes: ByteArray,
        val location: String?
    )

    private fun cookieHeader(): String? {
        if (cookies.isEmpty()) return null
        return cookies.entries.joinToString("; ") { "${it.key}=${it.value}" }
    }

    private fun request(
        method: String,
        pathAndQuery: String,
        formBody: String? = null,
        refererPath: String? = null,
        acceptGif: Boolean = false
    ): HttpResult {
        val base = baseUrl(config.host, config.port)
        val url = URL(base + normalizePath(pathAndQuery))
        val conn = url.openConnection() as HttpURLConnection
        try {
            conn.requestMethod = method
            conn.instanceFollowRedirects = false
            conn.useCaches = false
            conn.connectTimeout = CONNECT_TIMEOUT_MS
            conn.readTimeout = READ_TIMEOUT_MS
            // 구형 ipTIME 펌웨어는 Chrome 의 Sec-Fetch-* / Upgrade-Insecure-Requests 헤더에 400 을 돌려줍니다.
            // HttpURLConnection 이 보내는 최소 헤더만 유지합니다.
            conn.setRequestProperty("User-Agent", "Mozilla/5.0")
            conn.setRequestProperty("Accept", if (acceptGif) "image/gif,*/*" else "text/html,*/*")
            conn.setRequestProperty("Accept-Language", "ko-KR,ko;q=0.9")
            conn.setRequestProperty("Cache-Control", "no-cache")
            conn.setRequestProperty("Pragma", "no-cache")
            conn.setRequestProperty("Referer", base + normalizePath(refererPath ?: LOGIN_SESSION_PATH))
            val cookie = cookieHeader()
            if (cookie != null) {
                conn.setRequestProperty("Cookie", cookie)
            }
            if (formBody != null) {
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
                val bytes = formBody.toByteArray(StandardCharsets.UTF_8)
                conn.outputStream.use { it.write(bytes) }
            }
            val code = conn.responseCode
            // Set-Cookie 헤더 반영
            for ((name, values) in conn.headerFields) {
                if (name != null && name.equals("Set-Cookie", ignoreCase = true) && values != null) {
                    for (line in values) {
                        val parsed = parseCookieLine(line)
                        if (parsed != null) {
                            cookies[parsed.first] = parsed.second
                        }
                    }
                }
            }
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val bytes = stream?.use { it.readBytes() } ?: ByteArray(0)
            val body = if (acceptGif) "" else decodeHtml(bytes)
            val location: String? = conn.getHeaderField("Location")
            return HttpResult(code, body, bytes, location)
        } finally {
            conn.disconnect()
        }
    }

    private fun unreachable(e: IOException): IpTimeLoginResult =
        IpTimeLoginResult(
            IpTimeLoginStatus.UNREACHABLE,
            "ipTIME 공유기에 연결하지 못했습니다 · 주소·포트(8888)와 네트워크(5G/Wi‑Fi)를 확인해 주세요."
        )

    private fun failed(e: Exception): IpTimeLoginResult =
        IpTimeLoginResult(
            IpTimeLoginStatus.FAILED,
            "ipTIME 로그인 실패: ${e.message ?: e.javaClass.simpleName}"
        )

    companion object {
        const val COOKIE_NAME = "efm_session_id"
        const val LOGIN_SESSION_PATH = "/sess-bin/login_session.cgi"
        const val LOGIN_HANDLER_PATH = "/sess-bin/login_handler.cgi"
        const val CAPTCHA_PATH = "/sess-bin/captcha.cgi"
        const val TIMEPRO_PATH = "/sess-bin/timepro.cgi"
        const val WOL_LIST_PATH = "/sess-bin/timepro.cgi?tmenu=iframe&smenu=expertconfwollist"

        const val CONNECT_TIMEOUT_MS = 8000
        const val READ_TIMEOUT_MS = 8000

        const val DEFAULT_PASS_MARK = "초기암호:admin(변경필요)"
        const val CAPTCHA_NEEDED_MESSAGE =
            "ipTIME 보안문자(Captcha) 입력이 필요합니다. 잠시 후 보안문자 입력 창이 열리면 그림의 문자를 입력해 주세요."

        private val SET_COOKIE_SESSION_REGEX = Regex("setCookie\\(\\s*['\"]efm_session_id['\"]\\s*,\\s*['\"]([^'\"]*)['\"]\\s*\\)")
        private val SET_COOKIE_PAIR_REGEX = Regex("setCookie\\(\\s*['\"]([^'\"]+)['\"]\\s*,\\s*['\"]([^'\"]*)['\"]\\s*\\)")
        private val SET_COOKIE_SINGLE_REGEX = Regex("setCookie\\(\\s*['\"]([^'\"]+)['\"]\\s*\\)")
        private val DOC_COOKIE_REGEX = Regex("efm_session_id\\s*=\\s*([A-Za-z0-9_.-]+)")
        private val CAPTCHA_JS_REGEX = Regex("captcha", RegexOption.IGNORE_CASE)
        private val CAPTCHA_FILE_REGEXES = listOf(
            Regex("name=[\"']?captcha_file[\"']?[^>]*value=[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE),
            Regex("value=[\"']([^\"']+)[\"'][^>]*name=[\"']?captcha_file[\"']?", RegexOption.IGNORE_CASE)
        )
        private val CAPTCHA_IMG_REGEX = Regex("src=[\"']([^\"']*captcha[^\"']*\\.gif)[\"']", RegexOption.IGNORE_CASE)
        private val CAPTCHA_ON_REGEX = Regex("name=[\"']?captcha_on[\"']?[^>]*value=[\"']?1", RegexOption.IGNORE_CASE)

        /** "http://host:port" 형태의 기본 주소. host 에 스킴이나 포트가 붙어 와도 정리합니다. */
        fun baseUrl(host: String, port: Int): String {
            var h = host.trim()
            if (h.startsWith("http://", ignoreCase = true)) h = h.substring(7)
            if (h.startsWith("https://", ignoreCase = true)) h = h.substring(8)
            h = h.substringBefore('/')
            var hostOnly = h
            var explicitPort: Int? = null
            val colon = h.lastIndexOf(':')
            if (colon > 0 && h.indexOf(':') == colon) {
                val p = h.substring(colon + 1).toIntOrNull()
                if (p != null && p in 1..65535) {
                    hostOnly = h.substring(0, colon)
                    explicitPort = p
                }
            }
            val finalPort = explicitPort ?: port
            return if (finalPort == 80) "http://$hostOnly" else "http://$hostOnly:$finalPort"
        }

        fun normalizePath(path: String): String {
            val p = path.trim()
            return when {
                p.startsWith("/") -> p
                else -> "/$p"
            }
        }

        /** application/x-www-form-urlencoded 본문 만들기. */
        fun encodeForm(fields: List<Pair<String, String>>): String =
            fields.joinToString("&") { (key, value) ->
                URLEncoder.encode(key, "UTF-8") + "=" + URLEncoder.encode(value, "UTF-8")
            }

        /** ipTIME 로그인 폼(login_handler.cgi). captcha 가 null 이면 captcha_on=0. */
        fun loginForm(user: String, pass: String, captcha: CaptchaAnswer?): String =
            encodeForm(
                listOf(
                    "init_status" to "1",
                    "captcha_on" to if (captcha != null) "1" else "0",
                    "captcha_file" to (captcha?.file ?: ""),
                    "username" to user,
                    "passwd" to pass,
                    "default_passwd" to DEFAULT_PASS_MARK,
                    "captcha_code" to (captcha?.code ?: "")
                )
            )

        /** WOL 목록(iframe) 페이지의 PC 켜기 폼. */
        fun wolForm(macValue: String): String =
            encodeForm(
                listOf(
                    "tmenu" to "iframe",
                    "smenu" to "expertconfwollist",
                    "nomore" to "0",
                    "wakeupchk" to macValue,
                    "act" to "wake"
                )
            )

        /** 구형 펌웨어 경로 1: sess-bin timepro expertconf → wol. */
        fun legacyWakePath1(macValue: String): String =
            "/sess-bin/timepro.cgi?tmenu=expertconf&smenu=wol&act=wake&nom=1&wakeupchk=" +
                URLEncoder.encode(macValue, "UTF-8")

        /** 구형 펌웨어 경로 2: cgi-bin timepro expertconf → remotepc. */
        fun legacyWakePath2(macValue: String): String =
            "/cgi-bin/timepro.cgi?tmenu=expertconf&smenu=remotepc&act=wake&del=&wakeupchk=" +
                URLEncoder.encode(macValue, "UTF-8")

        /** 로그인 응답 본문에서 세션 쿠키 값을 찾습니다. (setCookie('값') / setCookie('이름','값') / efm_session_id=값) */
        fun parseSessionCookie(body: String): String? {
            if (body.isEmpty()) return null
            SET_COOKIE_SESSION_REGEX.find(body)?.let { m ->
                val value = m.groupValues[1]
                if (value.isNotBlank()) return value
            }
            SET_COOKIE_PAIR_REGEX.find(body)?.let { m ->
                val value = m.groupValues[2]
                if (value.isNotBlank()) return value
            }
            SET_COOKIE_SINGLE_REGEX.find(body)?.let { m ->
                val value = m.groupValues[1]
                if (value.isNotBlank() && !value.contains('=')) return value
            }
            DOC_COOKIE_REGEX.find(body)?.let { m ->
                val value = m.groupValues[1]
                if (value.isNotBlank()) return value
            }
            return null
        }

        /** "efm_session_id=abc; path=/" 형태의 Set-Cookie 값 → (이름, 값). */
        fun parseCookieLine(line: String): Pair<String, String>? {
            val first = line.substringBefore(';').trim()
            val eq = first.indexOf('=')
            if (eq <= 0) return null
            val name = first.substring(0, eq).trim()
            val value = first.substring(eq + 1).trim()
            if (name.isEmpty() || value.isEmpty()) return null
            return name to value
        }

        /** 응답 본문이 로그인 페이지인지 (세션이 없거나 만료됨). */
        fun looksLikeLoginPage(body: String): Boolean {
            if (body.isEmpty()) return false
            val lower = body.lowercase(Locale.US)
            return lower.contains("login_handler.cgi") ||
                lower.contains("name=\"passwd\"") ||
                lower.contains("name='passwd'") ||
                lower.contains("name=passwd")
        }

        /** 응답 본문에 대상 MAC(콜론 또는 대시 표기)이 들어 있는지. */
        fun containsMac(body: String, colonMac: String): Boolean {
            if (body.isEmpty()) return false
            val dash = MacUtils.toDashed(colonMac)
            return body.contains(colonMac, ignoreCase = true) || body.contains(dash, ignoreCase = true)
        }

        fun looksLikeErrorPage(body: String): Boolean {
            if (body.isEmpty()) return false
            val lower = body.lowercase(Locale.US)
            return lower.contains("400 bad request") || lower.contains("bad request") ||
                lower.contains("error") || body.contains("잘못된") || body.contains("오류")
        }

        /** 본문 또는 로그인 페이지에 captcha 관련 언급이 있는지. */
        fun mentionsCaptcha(body: String): Boolean {
            if (body.isEmpty()) return false
            return CAPTCHA_JS_REGEX.containsMatchIn(body) ||
                body.contains("보안문자") || body.contains("문자열") || body.contains("문자 입력")
        }

        /** 로그인 페이지 HTML 의 hidden captcha_on 값이 1인지. */
        fun loginPageCaptchaOn(html: String): Boolean {
            if (html.isEmpty()) return false
            return CAPTCHA_ON_REGEX.containsMatchIn(html)
        }

        /** captcha.cgi 응답 HTML → (captcha_file, 이미지 경로). 실패하면 null. */
        fun parseCaptchaHtml(html: String): Pair<String, String>? {
            if (html.isEmpty()) return null
            var file: String? = null
            for (regex in CAPTCHA_FILE_REGEXES) {
                val m = regex.find(html)
                if (m != null) {
                    file = m.groupValues[1].trim()
                    break
                }
            }
            val imgMatch = CAPTCHA_IMG_REGEX.find(html)
            val imgPath = imgMatch?.groupValues?.get(1)?.trim()
            if (file.isNullOrBlank()) {
                if (imgPath.isNullOrBlank()) return null
                val name = imgPath.substringAfterLast('/').removeSuffix(".gif")
                if (name.isBlank()) return null
                file = name
            }
            val path = if (imgPath.isNullOrBlank()) "/captcha/$file.gif" else imgPath
            return file to path
        }

        /** 응답 바이트 해독. UTF-8 로 엄격하게 읽고, 실패하면 구형 ipTIME 페이지 인코딩(EUC-KR)으로 읽습니다. */
        fun decodeHtml(bytes: ByteArray): String {
            if (bytes.isEmpty()) return ""
            return try {
                val decoder = StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                decoder.decode(ByteBuffer.wrap(bytes)).toString()
            } catch (e: CharacterCodingException) {
                try {
                    String(bytes, Charset.forName("EUC-KR"))
                } catch (e2: Exception) {
                    String(bytes, StandardCharsets.ISO_8859_1)
                }
            }
        }
    }
}
