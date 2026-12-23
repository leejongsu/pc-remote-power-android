package kr.jongsu.pcremotepower

import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets

/** GitHub Release 의 최신 버전 정보. */
data class UpdateInfo(
    val version: String,
    val tagName: String,
    val notes: String,
    val apkUrl: String?,
    val apkName: String?,
    val htmlUrl: String
)

sealed class UpdateCheckResult {
    data class Available(val info: UpdateInfo) : UpdateCheckResult()
    data class UpToDate(val version: String) : UpdateCheckResult()
    data class Failed(val message: String) : UpdateCheckResult()
}

/**
 * GitHub Releases API 로 새 버전을 확인하고 APK 를 내려받습니다.
 * 저장소는 공개(public)라서 토큰 없이 동작합니다. 비공개이거나 API 가 실패하면
 * 브라우저로 릴리스 페이지를 여는 폴백을 제공합니다.
 */
object UpdateChecker {
    const val REPO = "leejongsu/pc-remote-power-android"
    const val RELEASES_PAGE = "https://github.com/$REPO/releases/latest"
    private const val API_URL = "https://api.github.com/repos/$REPO/releases/latest"
    private const val USER_AGENT = "PcRemotePower-Android"

    fun check(currentVersion: String): UpdateCheckResult {
        var conn: HttpURLConnection? = null
        try {
            val connection = (URL(API_URL).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 8000
                readTimeout = 8000
                useCaches = false
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("User-Agent", "$USER_AGENT/$currentVersion")
            }
            conn = connection
            val code = connection.responseCode
            if (code == 404) {
                return UpdateCheckResult.Failed("GitHub 릴리스가 아직 없거나 비공개 저장소입니다.")
            }
            if (code != 200) {
                return UpdateCheckResult.Failed("GitHub 응답 오류 (HTTP $code)")
            }
            val body = connection.inputStream.bufferedReader(StandardCharsets.UTF_8).use { it.readText() }
            val json = JSONObject(body)
            val tag = json.optString("tag_name", "").trim()
            val version = tag.removePrefix("v").removePrefix("V")
            if (version.isBlank()) {
                return UpdateCheckResult.Failed("릴리스 버전을 읽지 못했습니다.")
            }
            if (!isNewer(version, currentVersion)) {
                return UpdateCheckResult.UpToDate(currentVersion)
            }
            var apkUrl: String? = null
            var apkName: String? = null
            val assets = json.optJSONArray("assets")
            if (assets != null) {
                for (i in 0 until assets.length()) {
                    val asset = assets.optJSONObject(i) ?: continue
                    val name = asset.optString("name", "")
                    if (name.endsWith(".apk", ignoreCase = true)) {
                        val url = asset.optString("browser_download_url", "")
                        if (url.isNotBlank()) {
                            apkUrl = url
                            apkName = name
                            break
                        }
                    }
                }
            }
            return UpdateCheckResult.Available(
                UpdateInfo(
                    version = version,
                    tagName = tag,
                    notes = json.optString("body", ""),
                    apkUrl = apkUrl,
                    apkName = apkName,
                    htmlUrl = json.optString("html_url", RELEASES_PAGE).ifBlank { RELEASES_PAGE }
                )
            )
        } catch (e: IOException) {
            return UpdateCheckResult.Failed("업데이트 확인 실패 · 네트워크 연결을 확인해 주세요.")
        } catch (e: Exception) {
            return UpdateCheckResult.Failed("업데이트 확인 실패: ${e.message ?: e.javaClass.simpleName}")
        } finally {
            conn?.disconnect()
        }
    }

    /** "2.10.0" 과 "2.9.9" 처럼 숫자 부분을 차례로 비교합니다. latest 가 더 높으면 true. */
    fun isNewer(latest: String, current: String): Boolean {
        val a = versionParts(latest)
        val b = versionParts(current)
        val size = maxOf(a.size, b.size)
        for (i in 0 until size) {
            val x = a.getOrElse(i) { 0 }
            val y = b.getOrElse(i) { 0 }
            if (x != y) return x > y
        }
        return false
    }

    private fun versionParts(version: String): List<Int> =
        version.trim().removePrefix("v").removePrefix("V").split('.', '-', ' ')
            .map { part -> part.takeWhile { it.isDigit() }.toIntOrNull() ?: 0 }

    /**
     * APK 를 내부 캐시 폴더로 내려받습니다. (백그라운드 스레드에서 호출)
     * @return Pair(성공 여부, 성공 시 파일 경로 / 실패 시 메시지)
     */
    fun downloadApk(url: String, dest: File, onProgress: (Int) -> Unit): Pair<Boolean, String> {
        var conn: HttpURLConnection? = null
        var tmp: File? = null
        try {
            val connection = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                instanceFollowRedirects = true
                connectTimeout = 10000
                readTimeout = 30000
                useCaches = false
                setRequestProperty("Accept", "application/octet-stream")
                setRequestProperty("User-Agent", USER_AGENT)
            }
            conn = connection
            val code = connection.responseCode
            if (code != 200) {
                return Pair(false, "다운로드 실패 (HTTP $code)")
            }
            val total = connection.contentLengthLong
            dest.parentFile?.mkdirs()
            val part = File(dest.parentFile, dest.name + ".part")
            tmp = part
            var read = 0L
            var lastPercent = -1
            connection.inputStream.use { input ->
                FileOutputStream(part).use { output ->
                    val buf = ByteArray(16 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        output.write(buf, 0, n)
                        read += n
                        if (total > 0) {
                            val percent = ((read * 100) / total).toInt().coerceIn(0, 100)
                            if (percent != lastPercent) {
                                lastPercent = percent
                                onProgress(percent)
                            }
                        }
                    }
                    output.flush()
                }
            }
            if (part.length() < 100 * 1024L) {
                return Pair(false, "받은 파일이 APK 가 아닌 것 같습니다 (${part.length()}바이트).")
            }
            if (dest.exists()) dest.delete()
            if (!part.renameTo(dest)) {
                part.copyTo(dest, overwrite = true)
                part.delete()
            }
            tmp = null
            onProgress(100)
            return Pair(true, dest.absolutePath)
        } catch (e: IOException) {
            return Pair(false, "다운로드 실패 · ${e.message ?: "네트워크 오류"}")
        } catch (e: Exception) {
            return Pair(false, "다운로드 실패: ${e.message ?: e.javaClass.simpleName}")
        } finally {
            conn?.disconnect()
            tmp?.delete()
        }
    }
}
