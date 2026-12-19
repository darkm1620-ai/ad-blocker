package com.adblocker.app

import android.content.Context
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/** قائمة النطاقات المحجوبة: القائمة المدمجة + قوائم منزَّلة من عدة مصادر. */
object BlockList {
    @Volatile
    private var domains: Set<String> = emptySet()

    /** نطاقات لا تُحجب أبداً حتى لا ينكسر الإنترنت أو التحديث. */
    private val neverBlock = setOf(
        "connectivitycheck.gstatic.com", "connectivitycheck.android.com", "clients3.google.com",
        "android.clients.google.com", "play.googleapis.com", "www.googleapis.com",
        "raw.githubusercontent.com", "github.com", "adaway.org", "adguardteam.github.io", "pgl.yoyo.org"
    )

    private val sources = listOf(
        "https://raw.githubusercontent.com/StevenBlack/hosts/master/hosts",
        "https://adaway.org/hosts.txt",
        "https://adguardteam.github.io/AdGuardSDNSFilter/Filters/filter.txt",
        "https://pgl.yoyo.org/adservers/serverlist.php?hostformat=hosts&showintro=0&mimetype=plaintext"
    )

    private val validDomain = Regex("^[a-z0-9_-]+(\\.[a-z0-9_-]+)*\\.[a-z0-9-]{2,}$")
    private val ipLike = Regex("^[0-9.]+$")

    fun load(ctx: Context) {
        val set = HashSet<String>(200000)
        try {
            ctx.assets.open("blocklist.txt").bufferedReader().use { set.addAll(parse(it.readText())) }
        } catch (_: Exception) {
        }
        val f = File(ctx.filesDir, "blocklist.txt")
        if (f.exists()) {
            try { set.addAll(parse(f.readText())) } catch (_: Exception) {}
        }
        domains = set
    }

    fun size(): Int = domains.size

    fun isStale(ctx: Context): Boolean =
        System.currentTimeMillis() - Prefs.lastUpdate(ctx) > 3L * 24 * 3600 * 1000

    /** يتحقق من النطاق ومن كل النطاقات الأم (ads.example.com ثم example.com). */
    fun isBlocked(host: String): Boolean {
        var h = host.lowercase().trimEnd('.')
        if (h in neverBlock) return false
        val set = domains
        while (true) {
            if (set.contains(h)) return true
            val i = h.indexOf('.')
            if (i < 0) return false
            h = h.substring(i + 1)
            if (!h.contains('.')) return false
        }
    }

    /** يقرأ صيغة hosts وصيغة AdGuard (||domain^) وصيغة نطاق في كل سطر. */
    private fun parse(text: String): Set<String> {
        val out = HashSet<String>()
        for (raw in text.lineSequence()) {
            val line = raw.trim()
            if (line.isEmpty() || line[0] == '#' || line[0] == '!' || line.startsWith("@@")) continue

            if (line.startsWith("||")) {
                val end = line.indexOf('^')
                if (end < 3) continue
                val rest = line.substring(end + 1)
                if (rest.isNotEmpty() && rest != "\$important") continue
                addIfValid(out, line.substring(2, end))
                continue
            }

            val parts = line.substringBefore('#').trim().split(Regex("\\s+"))
            when {
                parts.size >= 2 && (parts[0] == "0.0.0.0" || parts[0] == "127.0.0.1") -> addIfValid(out, parts[1])
                parts.size == 1 -> addIfValid(out, parts[0])
            }
        }
        return out
    }

    private fun addIfValid(out: MutableSet<String>, d: String) {
        val x = d.lowercase()
        if (x == "localhost" || ipLike.matches(x) || !validDomain.matches(x)) return
        out.add(x)
    }

    /** ينزّل كل المصادر ويدمجها. يعيد عدد النطاقات الكلي، أو 0 عند الفشل. */
    fun updateFromWeb(ctx: Context): Int {
        val all = HashSet<String>()
        for (u in sources) {
            try {
                val c = URL(u).openConnection() as HttpURLConnection
                c.connectTimeout = 15000
                c.readTimeout = 40000
                val text = c.inputStream.bufferedReader().use { it.readText() }
                all.addAll(parse(text))
            } catch (_: Exception) {
            }
        }
        if (all.size < 1000) return 0
        File(ctx.filesDir, "blocklist.txt").writeText(all.joinToString("\n"))
        Prefs.setLastUpdate(ctx, System.currentTimeMillis())
        load(ctx)
        return domains.size
    }
}
