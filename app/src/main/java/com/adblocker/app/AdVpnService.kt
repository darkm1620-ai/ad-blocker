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
import java.util.concurrent.atomic.AtomicLong

/**
 * يُنشئ VPN محلياً (لا يخرج أي شيء إلى خادم VPN) لالتقاط استعلامات DNS فقط.
 * النطاقات الإعلانية يُرد عليها بـ 0.0.0.0، وبقية الاستعلامات تُمرَّر إلى DNS عادي.
 */
class AdVpnService : VpnService() {

    companion object {
        const val ACTION_START = "com.adblocker.app.START"
        const val ACTION_STOP = "com.adblocker.app.STOP"

        private const val VPN_ADDRESS = "10.111.222.1"
        private const val VPN_DNS = "10.111.222.2"
        private const val UPSTREAM_DNS = "8.8.8.8"

        @Volatile
        var running = false
        val blockedCount = AtomicLong(0)
        val totalCount = AtomicLong(0)
    }

    private class Query(val name: String, val qtype: Int, val end: Int)

    private var tun: ParcelFileDescriptor? = null
    private var worker: Thread? = null
    private val pool = Executors.newFixedThreadPool(8)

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
        BlockList.load(this)
        val pfd = Builder()
            .setSession("AdBlocker")
            .addAddress(VPN_ADDRESS, 24)
            .addDnsServer(VPN_DNS)
            .addRoute(VPN_DNS, 32)
            .setBlocking(true)
            .establish() ?: return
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
        val dstPort = ((p[ihl + 2].toInt() and 0xFF) shl 8) or (p[ihl + 3].toInt() and 0xFF)
        if (dstPort != 53) return

        val dns = p.copyOfRange(ihl + 8, len)
        val q = parseQuery(dns) ?: return
        totalCount.incrementAndGet()

        if (BlockList.isBlocked(q.name)) {
            blockedCount.incrementAndGet()
            writeReply(p, ihl, blockedResponse(dns, q), out)
        } else {
            pool.execute { forward(p, ihl, dns, out) }
        }
    }

    private fun parseQuery(dns: ByteArray): Query? {
        if (dns.size < 17) return null
        val flags = ((dns[2].toInt() and 0xFF) shl 8) or (dns[3].toInt() and 0xFF)
        if ((flags and 0x8000) != 0) return null                  // ليس استعلاماً
        val qd = ((dns[4].toInt() and 0xFF) shl 8) or (dns[5].toInt() and 0xFF)
        if (qd < 1) return null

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
        val qtype = ((dns[i].toInt() and 0xFF) shl 8) or (dns[i + 1].toInt() and 0xFF)
        return Query(sb.toString(), qtype, i + 4)
    }

    /** ردّ DNS: A → 0.0.0.0 ، وغير ذلك (مثل AAAA) → ردّ فارغ. */
    private fun blockedResponse(dns: ByteArray, q: Query): ByteArray {
        val isA = q.qtype == 1
        val r = ByteArray(q.end + if (isA) 16 else 0)
        System.arraycopy(dns, 0, r, 0, q.end)
        r[2] = 0x81.toByte()                 // QR=1, RD=1
        r[3] = 0x80.toByte()                 // RA=1, RCODE=0
        r[6] = 0; r[7] = if (isA) 1 else 0   // عدد الإجابات
        r[8] = 0; r[9] = 0; r[10] = 0; r[11] = 0
        if (isA) {
            var o = q.end
            r[o++] = 0xC0.toByte(); r[o++] = 0x0C        // مؤشر إلى الاسم
            r[o++] = 0; r[o++] = 1                       // TYPE A
            r[o++] = 0; r[o++] = 1                       // CLASS IN
            r[o++] = 0; r[o++] = 0; r[o++] = 0; r[o++] = 60   // TTL
            r[o++] = 0; r[o++] = 4                       // RDLENGTH
            // RDATA = 0.0.0.0 (أصفار)
        }
        return r
    }

    private fun forward(orig: ByteArray, ihl: Int, dns: ByteArray, out: FileOutputStream) {
        var s: DatagramSocket? = null
        try {
            s = DatagramSocket()
            protect(s)                       // حتى لا يعود الاستعلام إلى الـ VPN نفسه
            s.soTimeout = 4000
            val addr = InetAddress.getByName(UPSTREAM_DNS)
            s.send(DatagramPacket(dns, dns.size, addr, 53))
            val rb = ByteArray(4096)
            val rp = DatagramPacket(rb, rb.size)
            s.receive(rp)
            writeReply(orig, ihl, rb.copyOf(rp.length), out)
        } catch (_: Exception) {
        } finally {
            try { s?.close() } catch (_: Exception) {}
        }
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
