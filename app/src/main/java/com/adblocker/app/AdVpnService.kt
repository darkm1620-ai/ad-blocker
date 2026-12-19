package com.adblocker.app

import android.content.Intent
import android.net.VpnService
import android.os.ParcelFileDescriptor
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.util.concurrent.Executors

/**
 * وضعان:
 * - "ads": VPN محلي يلتقط استعلامات DNS فقط ويردّ على نطاقات الإعلانات بعنوان فارغ.
 * - "fw" : جدار حماية؛ كل حركة التطبيقات المختارة تدخل إلى الـ VPN ثم تُسقَط فينقطع إنترنتها.
 */
class AdVpnService : VpnService() {

    companion object {
        const val ACTION_START = "com.adblocker.app.START"
        const val ACTION_STOP = "com.adblocker.app.STOP"

        private const val VPN_ADDRESS = "10.111.222.1"
        private const val VPN_ADDRESS6 = "fd00:1:fd00:1:fd00:1:fd00:1"
        private const val VPN_DNS = "10.111.222.2"
        private val UPSTREAMS = listOf("8.8.8.8", "1.1.1.1")

        @Volatile
        var running = false
    }

    private class Query(val name: String, val qtype: Int, val end: Int)

    private var tun: ParcelFileDescriptor? = null
    private var worker: Thread? = null
    private val pool = Executors.newFixedThreadPool(8)

    @Volatile
    private var firewallMode = false

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopVpn()
            return START_NOT_STICKY
        }
        startVpn()
        return START_STICKY
    }

    private fun startVpn() {
        if (running) return
        firewallMode = Prefs.mode(this) == "fw"

        val b = Builder().setSession("AdBlocker").addAddress(VPN_ADDRESS, 24).setBlocking(true)

        if (firewallMode) {
            b.addAddress(VPN_ADDRESS6, 128)
            b.addRoute("0.0.0.0", 0)
            b.addRoute("::", 0)
            val apps = Prefs.apps(this)
            if (Prefs.fwType(this) == "black") {
                var added = 0
                for (p in apps) {
                    try { b.addAllowedApplication(p); added++ } catch (_: Exception) {}
                }
                if (added == 0) { stopSelf(); return }
            } else {
                try { b.addDisallowedApplication(packageName) } catch (_: Exception) {}
                for (p in apps) {
                    try { b.addDisallowedApplication(p) } catch (_: Exception) {}
                }
            }
        } else {
            if (BlockList.size() == 0) BlockList.load(this)
            b.addDnsServer(VPN_DNS)
            b.addRoute(VPN_DNS, 32)
        }

        val pfd = b.establish()
        if (pfd == null) { stopSelf(); return }
        tun = pfd
        running = true
        worker = Thread { runLoop(pfd) }.also { it.start() }
    }

    private fun runLoop(pfd: ParcelFileDescriptor) {
        val input = FileInputStream(pfd.fileDescriptor)
        val output = FileOutputStream(pfd.fileDescriptor)
        val buf = ByteArray(32767)
        try {
            while (running) {
                val n = input.read(buf)
                if (n <= 0) continue
                if (firewallMode) continue            // جدار الحماية: إسقاط كل الحزم
                handlePacket(buf.copyOf(n), output)
            }
        } catch (_: Exception) {
        } finally {
            stopVpn()
        }
    }

    private fun handlePacket(p: ByteArray, out: FileOutputStream) {
        val len = p.size
        if (len < 28) return
        if (((p[0].toInt() shr 4) and 0xF) != 4) return          // IPv4 فقط
        val ihl = (p[0].toInt() and 0xF) * 4
        if (p[9].toInt() != 17) return                            // UDP فقط
        if (len < ihl + 8) return
        if (u16(p, ihl + 2) != 53) return

        val dns = p.copyOfRange(ihl + 8, len)
        val q = parseQuery(dns) ?: return

        if (BlockList.isBlocked(q.name)) {
            writeReply(p, ihl, blockedResponse(dns, q), out)
        } else {
            pool.execute { forward(p, ihl, dns, q, out) }
        }
    }

    private fun u16(b: ByteArray, i: Int): Int =
        ((b[i].toInt() and 0xFF) shl 8) or (b[i + 1].toInt() and 0xFF)

    private fun parseQuery(dns: ByteArray): Query? {
        if (dns.size < 17) return null
        if ((u16(dns, 2) and 0x8000) != 0) return null            // ليس استعلاماً
        if (u16(dns, 4) < 1) return null

        var i = 12
        val sb = StringBuilder()
        while (i < dns.size) {
            val l = dns[i].toInt() and 0xFF
            if (l == 0) { i++; break }
            if ((l and 0xC0) != 0) return null
            if (i + 1 + l > dns.size) return null
            if (sb.isNotEmpty()) sb.append('.')
            sb.append(String(dns, i + 1, l, Charsets.US_ASCII))
            i += 1 + l
        }
        if (i + 4 > dns.size) return null
        return Query(sb.toString(), u16(dns, i), i + 4)
    }

    /** A → 0.0.0.0 ، AAAA → :: ، وأي نوع آخر → ردّ فارغ. */
    private fun blockedResponse(dns: ByteArray, q: Query): ByteArray {
        val extra = when (q.qtype) { 1 -> 16; 28 -> 28; else -> 0 }
        val r = ByteArray(q.end + extra)
        System.arraycopy(dns, 0, r, 0, q.end)
        r[2] = 0x81.toByte()                                  // QR=1, RD=1
        r[3] = 0x80.toByte()                                  // RA=1, RCODE=0
        r[6] = 0
        r[7] = (if (extra > 0) 1 else 0).toByte()             // عدد الإجابات
        r[8] = 0; r[9] = 0; r[10] = 0; r[11] = 0
        if (extra > 0) {
            var o = q.end
            r[o++] = 0xC0.toByte(); r[o++] = 0x0C.toByte()    // مؤشر إلى الاسم
            r[o++] = 0; r[o++] = q.qtype.toByte()             // TYPE
            r[o++] = 0; r[o++] = 1                            // CLASS IN
            r[o++] = 0; r[o++] = 0; r[o++] = 0; r[o++] = 60   // TTL
            r[o++] = 0; r[o++] = (if (q.qtype == 1) 4 else 16).toByte()   // RDLENGTH
            // RDATA أصفار (0.0.0.0 أو ::)
        }
        return r
    }

    private fun forward(orig: ByteArray, ihl: Int, dns: ByteArray, q: Query, out: FileOutputStream) {
        for (server in UPSTREAMS) {
            var s: DatagramSocket? = null
            try {
                s = DatagramSocket()
                protect(s)                       // حتى لا يعود الاستعلام إلى الـ VPN نفسه
                s.soTimeout = 3000
                s.send(DatagramPacket(dns, dns.size, InetAddress.getByName(server), 53))
                val rb = ByteArray(4096)
                val rp = DatagramPacket(rb, rb.size)
                s.receive(rp)
                val resp = rb.copyOf(rp.length)
                if (hasBlockedCname(resp)) {
                    writeReply(orig, ihl, blockedResponse(dns, q), out)
                } else {
                    writeReply(orig, ihl, resp, out)
                }
                return
            } catch (_: Exception) {
            } finally {
                try { s?.close() } catch (_: Exception) {}
            }
        }
    }

    /** كشف التتبع المقنَّع: اسم عادي يشير بـ CNAME إلى نطاق إعلاني. */
    private fun hasBlockedCname(r: ByteArray): Boolean {
        try {
            if (r.size < 12) return false
            val qd = u16(r, 4)
            val an = u16(r, 6)
            var i = 12
            for (k in 0 until qd) i = skipName(r, i) + 4
            for (k in 0 until an) {
                i = skipName(r, i)
                val type = u16(r, i)
                val rdlen = u16(r, i + 8)
                val rd = i + 10
                if (type == 5 && BlockList.isBlocked(readName(r, rd))) return true
                i = rd + rdlen
            }
        } catch (_: Exception) {
        }
        return false
    }

    private fun skipName(r: ByteArray, off: Int): Int {
        var i = off
        while (true) {
            val l = r[i].toInt() and 0xFF
            if (l == 0) return i + 1
            if ((l and 0xC0) == 0xC0) return i + 2
            i += 1 + l
        }
    }

    private fun readName(r: ByteArray, off: Int): String {
        val sb = StringBuilder()
        var i = off
        var jumps = 0
        while (true) {
            val l = r[i].toInt() and 0xFF
            if (l == 0) break
            if ((l and 0xC0) == 0xC0) {
                i = ((l and 0x3F) shl 8) or (r[i + 1].toInt() and 0xFF)
                if (++jumps > 10) break
                continue
            }
            if (sb.isNotEmpty()) sb.append('.')
            sb.append(String(r, i + 1, l, Charsets.US_ASCII))
            i += 1 + l
        }
        return sb.toString()
    }

    private fun writeReply(orig: ByteArray, ihl: Int, payload: ByteArray, out: FileOutputStream) {
        val total = 20 + 8 + payload.size
        val r = ByteArray(total)
        r[0] = 0x45
        r[2] = (total shr 8).toByte(); r[3] = total.toByte()
        r[6] = 0x40                                   // DF
        r[8] = 64                                     // TTL
        r[9] = 17                                     // UDP
        System.arraycopy(orig, 16, r, 12, 4)          // المصدر = وجهة الطلب
        System.arraycopy(orig, 12, r, 16, 4)          // الوجهة = مصدر الطلب
        val cs = checksum(r, 0, 20)
        r[10] = (cs shr 8).toByte(); r[11] = cs.toByte()

        System.arraycopy(orig, ihl + 2, r, 20, 2)     // منفذ المصدر
        System.arraycopy(orig, ihl, r, 22, 2)         // منفذ الوجهة
        val ulen = 8 + payload.size
        r[24] = (ulen shr 8).toByte(); r[25] = ulen.toByte()
        System.arraycopy(payload, 0, r, 28, payload.size)
        try {
            synchronized(out) { out.write(r) }
        } catch (_: Exception) {
        }
    }

    private fun checksum(b: ByteArray, off: Int, len: Int): Int {
        var sum = 0L
        var i = off
        while (i < off + len - 1) {
            sum += (((b[i].toInt() and 0xFF) shl 8) or (b[i + 1].toInt() and 0xFF)).toLong()
            i += 2
        }
        while ((sum shr 16) != 0L) sum = (sum and 0xFFFF) + (sum shr 16)
        return (sum.inv() and 0xFFFF).toInt()
    }

    private fun stopVpn() {
        running = false
        try { tun?.close() } catch (_: Exception) {}
        tun = null
        stopSelf()
    }

    override fun onRevoke() {
        stopVpn()
        super.onRevoke()
    }

    override fun onDestroy() {
        running = false
        try { tun?.close() } catch (_: Exception) {}
        pool.shutdownNow()
        super.onDestroy()
    }
}
