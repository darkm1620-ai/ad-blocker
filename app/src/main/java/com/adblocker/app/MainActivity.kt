package com.adblocker.app

import android.content.Intent
import android.net.VpnService
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.Button
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import java.net.HttpURLConnection
import java.net.URL

class MainActivity : AppCompatActivity() {

    private lateinit var btnToggle: Button
    private lateinit var btnUpdate: Button
    private lateinit var tvStatus: TextView
    private lateinit var tvStats: TextView
    private lateinit var tvList: TextView

    private val handler = Handler(Looper.getMainLooper())
    private val refresh = object : Runnable {
        override fun run() {
            render()
            handler.postDelayed(this, 700)
        }
    }

    private val vpnPermission =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
            if (res.resultCode == RESULT_OK) startVpn()
            else Toast.makeText(this, R.string.permission_denied, Toast.LENGTH_LONG).show()
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        btnToggle = findViewById(R.id.btnToggle)
        btnUpdate = findViewById(R.id.btnUpdate)
        tvStatus = findViewById(R.id.tvStatus)
        tvStats = findViewById(R.id.tvStats)
        tvList = findViewById(R.id.tvList)

        Thread {
            BlockList.load(this)
            runOnUiThread { render() }
        }.start()

        btnToggle.setOnClickListener {
            if (AdVpnService.running) {
                startService(Intent(this, AdVpnService::class.java).setAction(AdVpnService.ACTION_STOP))
            } else {
                val prepare = VpnService.prepare(this)
                if (prepare != null) vpnPermission.launch(prepare) else startVpn()
            }
        }
        btnUpdate.setOnClickListener { updateList() }
        findViewById<Button>(R.id.btnBrowser).setOnClickListener {
            startActivity(Intent(this, BrowserActivity::class.java))
        }
    }

    private fun startVpn() {
        startService(Intent(this, AdVpnService::class.java).setAction(AdVpnService.ACTION_START))
    }

    private fun render() {
        val on = AdVpnService.running
        btnToggle.setText(if (on) R.string.stop else R.string.start)
        btnToggle.setBackgroundResource(if (on) R.drawable.bg_btn_on else R.drawable.bg_btn_off)
        tvStatus.setText(if (on) R.string.status_on else R.string.status_off)
        tvStats.text = getString(
            R.string.stats,
            AdVpnService.blockedCount.get(),
            AdVpnService.totalCount.get()
        )
        tvList.text = getString(R.string.list_size, BlockList.size())
    }

    private fun updateList() {
        btnUpdate.isEnabled = false
        Toast.makeText(this, R.string.updating, Toast.LENGTH_SHORT).show()
        Thread {
            var count = 0
            try {
                val conn = URL("https://raw.githubusercontent.com/StevenBlack/hosts/master/hosts")
                    .openConnection() as HttpURLConnection
                conn.connectTimeout = 15000
                conn.readTimeout = 30000
                val text = conn.inputStream.bufferedReader().use { it.readText() }
                count = BlockList.saveFromHosts(this, text)
            } catch (_: Exception) {
            }
            runOnUiThread {
                btnUpdate.isEnabled = true
                val msg = if (count > 0) getString(R.string.update_ok, count) else getString(R.string.update_fail)
                Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
                render()
            }
        }.start()
    }

    override fun onResume() {
        super.onResume()
        handler.post(refresh)
    }

    override fun onPause() {
        super.onPause()
        handler.removeCallbacks(refresh)
    }
}
