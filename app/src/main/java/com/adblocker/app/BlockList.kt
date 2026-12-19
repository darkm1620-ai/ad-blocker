package com.adblocker.app

import android.content.Context
import java.io.File

/** قائمة النطاقات المحجوبة. تُقرأ من الملف المحدَّث إن وُجد، وإلا من القائمة المدمجة. */
object BlockList {
    @Volatile
    private var domains: Set<String> = emptySet()

    fun load(ctx: Context) {
        val file = File(ctx.filesDir, "blocklist.txt")
        val lines = if (file.exists()) {
            file.readLines()
        } else {
            ctx.assets.open("blocklist.txt").bufferedReader().readLines()
        }
        val set = HashSet<String>(lines.size * 2)
        for (line in lines) {
            val d = line.trim().lowercase()
            if (d.isNotEmpty() && !d.startsWith("#")) set.add(d)
        }
        domains = set
    }

    fun size(): Int = domains.size

    /** يتحقق من النطاق ومن كل النطاقات الأم (مثلاً ads.example.com ثم example.com). */
    fun isBlocked(host: String): Boolean {
        var h = host.lowercase().trimEnd('.')
        val set = domains
        while (true) {
            if (set.contains(h)) return true
            val i = h.indexOf('.')
            if (i < 0) return false
            h = h.substring(i + 1)
            if (!h.contains('.')) return false
        }
    }

    /** يحوّل ملف hosts إلى قائمة نطاقات ويحفظه. يعيد عدد النطاقات. */
    fun saveFromHosts(ctx: Context, hostsText: String): Int {
        val skip = setOf("localhost", "localhost.localdomain", "local", "broadcasthost", "ip6-localhost", "ip6-loopback", "0.0.0.0")
        val out = LinkedHashSet<String>()
        for (raw in hostsText.lineSequence()) {
            val line = raw.substringBefore('#').trim()
            if (line.isEmpty()) continue
            val parts = line.split(Regex("\\s+"))
            val domain = when {
                parts.size >= 2 && (parts[0] == "0.0.0.0" || parts[0] == "127.0.0.1") -> parts[1]
                parts.size == 1 && parts[0].contains('.') -> parts[0]
                else -> continue
            }.lowercase()
            if (domain in skip || !domain.contains('.')) continue
            out.add(domain)
        }
        if (out.size < 1000) return 0
        File(ctx.filesDir, "blocklist.txt").writeText(out.joinToString("\n"))
        load(ctx)
        return out.size
    }
}
