package kr.jongsu.pcremotepower

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.UnknownHostException

data class WakeResult(val ok: Boolean, val detail: String)

object WolSender {
    private const val MAGIC_HEADER_BYTES = 6
    private const val MAC_REPEAT = 16
    const val PACKET_SIZE = MAGIC_HEADER_BYTES + 6 * MAC_REPEAT

    /** 네트워크 연결이 있는지 확인합니다. (ACCESS_NETWORK_STATE 권한 사용) */
    fun hasNetwork(context: Context): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return true
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    /** 102바이트 WOL 매직 패킷: 0xFF 6개 + MAC 주소 6바이트를 16회 반복. */
    fun buildMagicPacket(mac: String): ByteArray {
        val normalized = MacUtils.normalizeMac(mac)
            ?: throw IllegalArgumentException("MAC 주소 형식이 올바르지 않습니다.")
        val macBytes = normalized.split(":").map { it.toInt(16).toByte() }
        val packet = ByteArray(PACKET_SIZE)
        for (i in 0 until MAGIC_HEADER_BYTES) {
            packet[i] = 0xFF.toByte()
        }
        for (repeat in 0 until MAC_REPEAT) {
            val offset = MAGIC_HEADER_BYTES + repeat * macBytes.size
            for (j in macBytes.indices) {
                packet[offset + j] = macBytes[j]
            }
        }
        return packet
    }

    /** 블로킹 호출입니다. 반드시 백그라운드 스레드에서 호출하세요. */
    fun send(host: String, port: Int, mac: String): WakeResult {
        val target = host.trim()
        if (target.isEmpty()) {
            return WakeResult(false, "호스트(ipTIME DDNS 또는 IP)가 비어 있습니다.")
        }
        if (port !in 1..65535) {
            return WakeResult(false, "UDP 포트는 1~65535 사이여야 합니다.")
        }
        return try {
            val packetBytes = buildMagicPacket(mac)
            val address = InetAddress.getAllByName(target).firstOrNull { it is Inet4Address }
                ?: return WakeResult(false, "IPv4 주소를 찾을 수 없습니다: $target")
            val ip = address.hostAddress ?: target
            val packet = DatagramPacket(packetBytes, packetBytes.size, address, port)
            DatagramSocket().use { socket ->
                socket.broadcast = true
                socket.send(packet)
            }
            WakeResult(true, "$target ($ip:$port)로 WOL 매직 패킷(102바이트)을 보냈습니다.")
        } catch (e: IllegalArgumentException) {
            WakeResult(false, e.message ?: "MAC 주소 형식이 올바르지 않습니다.")
        } catch (e: UnknownHostException) {
            WakeResult(false, "주소($target)를 찾을 수 없습니다. ipTIME DDNS 이름이나 IP를 확인해 주세요.")
        } catch (e: Exception) {
            WakeResult(false, "전송 실패: ${e.message ?: e.javaClass.simpleName}")
        }
    }
}
