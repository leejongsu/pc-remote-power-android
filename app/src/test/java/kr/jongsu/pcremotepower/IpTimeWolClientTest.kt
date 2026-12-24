package kr.jongsu.pcremotepower

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.URLDecoder
import java.nio.charset.Charset

/**
 * v2.1.0 ipTIME 원격 WOL 클라이언트의 순수 로직 단위 테스트.
 * 실제 공유기 응답 HTML(N104Q 로그인 페이지·보안문자 페이지)을 바탕으로 한 샘플을 사용합니다.
 */
class IpTimeWolClientTest {

    private val loginPageHtml = """
        <html><head><title>EFM Networks ipTIME N104Q</title></head><body>
        <form name="form" method="post" action="/sess-bin/login_handler.cgi">
        <input type="hidden" name="init_status" value="1">
        <input type="hidden" name="captcha_on" value="1">
        <input type="hidden" name="captcha_file">
        <input type="text" name="username" class="login_input" value="">
        <input type="password" name="passwd" class="login_input" value="">
        <input type="hidden" name="default_passwd" value="초기암호:admin(변경필요)">
        <input type="text" name="captcha_code" class="login_input">
        </form></body></html>
    """.trimIndent()

    private val captchaPageHtml = """
        <html><head></head><body style="margin:0 0 0 0; vertical-align:top;padding:0 0 0 0;">
        <form name="captcha_form">
        <input type="hidden" name="captcha_file" value="N05Zz3YgN1Ap4r5kcVW86hKB3mLe170t"><img border="0" cellpadding="0" cellspacing="0" width="200" height="70" src="/captcha/N05Zz3YgN1Ap4r5kcVW86hKB3mLe170t.gif"></form>
        </body></html>
    """.trimIndent()

    private fun decodeForm(form: String): Map<String, String> =
        form.split("&").associate { pair ->
            val key = URLDecoder.decode(pair.substringBefore("="), "UTF-8")
            val value = URLDecoder.decode(pair.substringAfter("="), "UTF-8")
            key to value
        }

    @Test
    fun baseUrlHandlesSchemePortAndSlash() {
        assertEquals("http://220.86.10.49:8888", IpTimeWolClient.baseUrl("220.86.10.49", 8888))
        assertEquals("http://220.86.10.49:8888", IpTimeWolClient.baseUrl("http://220.86.10.49/", 8888))
        assertEquals("http://dnucare.iptime.org:8888", IpTimeWolClient.baseUrl(" https://dnucare.iptime.org:8888/ ", 8888))
        assertEquals("http://dnucare.iptime.org:8888", IpTimeWolClient.baseUrl("dnucare.iptime.org", 8888))
        assertEquals("http://192.168.0.1", IpTimeWolClient.baseUrl("192.168.0.1", 80))
    }

    @Test
    fun normalizePathAddsLeadingSlash() {
        assertEquals("/sess-bin/login_session.cgi", IpTimeWolClient.normalizePath("sess-bin/login_session.cgi"))
        assertEquals("/captcha/a.gif", IpTimeWolClient.normalizePath("/captcha/a.gif"))
    }

    @Test
    fun loginFormWithoutCaptchaHasCaptchaOnZero() {
        val form = IpTimeWolClient.loginForm("사무실관리자", "p@ss word!", null)
        val fields = decodeForm(form)
        assertEquals("1", fields["init_status"])
        assertEquals("0", fields["captcha_on"])
        assertEquals("", fields["captcha_file"])
        assertEquals("사무실관리자", fields["username"])
        assertEquals("p@ss word!", fields["passwd"])
        assertEquals("초기암호:admin(변경필요)", fields["default_passwd"])
        assertEquals("", fields["captcha_code"])
        assertTrue(form.contains("passwd=p%40ss+word%21"))
    }

    @Test
    fun loginFormWithCaptchaHasCaptchaOnOneAndAnswer() {
        val form = IpTimeWolClient.loginForm("admin", "1234", CaptchaAnswer("FILE123", "AB3KD"))
        val fields = decodeForm(form)
        assertEquals("1", fields["captcha_on"])
        assertEquals("FILE123", fields["captcha_file"])
        assertEquals("AB3KD", fields["captcha_code"])
        assertEquals("admin", fields["username"])
    }

    @Test
    fun wolFormCarriesEncodedColonMac() {
        val form = IpTimeWolClient.wolForm("98:83:89:7F:9F:DF")
        assertTrue(form.contains("tmenu=iframe"))
        assertTrue(form.contains("smenu=expertconfwollist"))
        assertTrue(form.contains("nomore=0"))
        assertTrue(form.contains("wakeupchk=98%3A83%3A89%3A7F%3A9F%3ADF"))
        assertTrue(form.contains("act=wake"))
        val fields = decodeForm(form)
        assertEquals("98:83:89:7F:9F:DF", fields["wakeupchk"])
    }

    @Test
    fun legacyWakePathsContainEncodedMac() {
        val p1 = IpTimeWolClient.legacyWakePath1("98:83:89:7F:9F:DF")
        assertTrue(p1.startsWith("/sess-bin/timepro.cgi?tmenu=expertconf&smenu=wol&act=wake&nom=1&wakeupchk="))
        assertTrue(p1.endsWith("98%3A83%3A89%3A7F%3A9F%3ADF"))
        val p2 = IpTimeWolClient.legacyWakePath2("98:83:89:7F:9F:DF")
        assertTrue(p2.startsWith("/cgi-bin/timepro.cgi?tmenu=expertconf&smenu=remotepc&act=wake&del=&wakeupchk="))
    }

    @Test
    fun parseSessionCookieFindsSetCookieSingleArg() {
        val body = "<script>setCookie('806Z800FticCF97T');location.href='/sess-bin/timepro.cgi';</script>"
        assertEquals("806Z800FticCF97T", IpTimeWolClient.parseSessionCookie(body))
    }

    @Test
    fun parseSessionCookieFindsTwoArgAndDocCookie() {
        val body1 = "<script>setCookie('efm_session_id', 'ABC123xyz');</script>"
        assertEquals("ABC123xyz", IpTimeWolClient.parseSessionCookie(body1))
        val body2 = "<script>document.cookie = \"efm_session_id=QWE123; path=/\";</script>"
        assertEquals("QWE123", IpTimeWolClient.parseSessionCookie(body2))
        assertNull(IpTimeWolClient.parseSessionCookie(loginPageHtml))
        assertNull(IpTimeWolClient.parseSessionCookie(""))
    }

    @Test
    fun parseCookieLineHandlesAttributes() {
        val parsed = IpTimeWolClient.parseCookieLine("efm_session_id=abcDEF123; path=/; expires=Sat, 01 Jan 2000 00:00:00 GMT")
        assertEquals("efm_session_id", parsed?.first)
        assertEquals("abcDEF123", parsed?.second)
        assertNull(IpTimeWolClient.parseCookieLine(""))
    }

    @Test
    fun loginPageIsDetected() {
        assertTrue(IpTimeWolClient.looksLikeLoginPage(loginPageHtml))
        assertFalse(IpTimeWolClient.looksLikeLoginPage("<table name=\"remotepc_wollist\"><tr><td>98-83-89-7F-9F-DF</td></tr></table>"))
    }

    @Test
    fun loginPageCaptchaOnIsRead() {
        assertTrue(IpTimeWolClient.loginPageCaptchaOn(loginPageHtml))
        assertFalse(IpTimeWolClient.loginPageCaptchaOn("<input type=\"hidden\" name=\"captcha_on\" value=\"0\">"))
        assertFalse(IpTimeWolClient.loginPageCaptchaOn(""))
    }

    @Test
    fun mentionsCaptchaDetectsWords() {
        assertTrue(IpTimeWolClient.mentionsCaptcha("보안문자가 일치하지 않습니다."))
        assertTrue(IpTimeWolClient.mentionsCaptcha("captcha error"))
        assertFalse(IpTimeWolClient.mentionsCaptcha("로그인 성공"))
    }

    @Test
    fun parseCaptchaHtmlReadsFileAndImage() {
        val parsed = IpTimeWolClient.parseCaptchaHtml(captchaPageHtml)
        assertEquals("N05Zz3YgN1Ap4r5kcVW86hKB3mLe170t", parsed?.first)
        assertEquals("/captcha/N05Zz3YgN1Ap4r5kcVW86hKB3mLe170t.gif", parsed?.second)
        assertNull(IpTimeWolClient.parseCaptchaHtml(loginPageHtml))
    }

    @Test
    fun containsMacMatchesBothFormats() {
        val colon = "98:83:89:7F:9F:DF"
        assertTrue(IpTimeWolClient.containsMac("<td>98-83-89-7F-9F-DF</td>", colon))
        assertTrue(IpTimeWolClient.containsMac("wakeupchk=98:83:89:7F:9F:DF", colon))
        assertTrue(IpTimeWolClient.containsMac("98-83-89-7f-9f-df", colon))
        assertFalse(IpTimeWolClient.containsMac("<td>AA-BB-CC-DD-EE-FF</td>", colon))
    }

    @Test
    fun decodeHtmlHandlesUtf8AndEucKr() {
        val korean = "보안문자가 필요합니다"
        assertEquals(korean, IpTimeWolClient.decodeHtml(korean.toByteArray(Charsets.UTF_8)))
        val eucKr = korean.toByteArray(Charset.forName("EUC-KR"))
        assertEquals(korean, IpTimeWolClient.decodeHtml(eucKr))
        assertEquals("", IpTimeWolClient.decodeHtml(ByteArray(0)))
    }

    @Test
    fun macUtilsNormalizesAndConverts() {
        assertEquals("98:83:89:7F:9F:DF", MacUtils.normalizeMac("98-83-89-7f-9f-df"))
        assertEquals("98:83:89:7F:9F:DF", MacUtils.normalizeMac("9883897F9FDF"))
        assertEquals("98-83-89-7F-9F-DF", MacUtils.toDashed("98:83:89:7F:9F:DF"))
        assertTrue(MacUtils.sameMac("98-83-89-7F-9F-DF", "98:83:89:7f:9f:df"))
        assertFalse(MacUtils.sameMac("98-83-89-7F-9F-DF", "AA-BB-CC-DD-EE-FF"))
        assertNull(MacUtils.normalizeMac("not-a-mac"))
    }

    @Test
    fun wakeLogStatusLabelsAreHonest() {
        val sent = WakeLog(1L, "d", "사무실 PC", true, "detail", WakeLog.SOURCE_MANUAL, 1000L, WakeLog.STATUS_SENT)
        assertEquals("전송됨", sent.statusLabel)
        val confirmed = sent.copy(status = WakeLog.STATUS_CONFIRMED, detail = "PC가 켜졌습니다 (34초)")
        assertEquals("켜짐 완료", confirmed.statusLabel)
        val unconfirmed = sent.copy(status = WakeLog.STATUS_UNCONFIRMED)
        assertEquals("미확인", unconfirmed.statusLabel)
        val failed = sent.copy(ok = false, status = WakeLog.STATUS_OK)
        assertEquals("실패", failed.statusLabel)
        val shutdown = sent.copy(status = WakeLog.STATUS_OK, source = WakeLog.SOURCE_SHUTDOWN)
        assertEquals("성공", shutdown.statusLabel)
    }

    @Test
    fun updateCheckerVersionComparison() {
        assertTrue(UpdateChecker.isNewer("2.1.0", "2.0.1"))
        assertTrue(UpdateChecker.isNewer("2.10.0", "2.9.9"))
        assertFalse(UpdateChecker.isNewer("2.0.1", "2.0.1"))
        assertFalse(UpdateChecker.isNewer("2.0.0", "2.0.1"))
    }
}
