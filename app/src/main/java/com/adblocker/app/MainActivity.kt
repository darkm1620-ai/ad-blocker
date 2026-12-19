package com.adblocker.app

import android.content.Intent
import android.net.VpnService
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity

class MainActivity : AppCompatActivity() {

    private lateinit var btnToggle: Button
    private lateinit var btnUpdate: Button
    private lateinit var btnApps: Button
    private lateinit var tvStatus: TextView
    private lateinit var rgMode: RadioGroup
    private lateinit var rgType: RadioGroup
    private lateinit var rbAds: RadioButton
    private lateinit var rbFw: RadioButton
    private lateinit var rbBlack: RadioButton
    private lateinit var rbWhite: RadioButton
    private lateinit var fwBox: LinearLayout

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
        btnApps = findViewById(R.id.btnApps)
        tvStatus = findViewById(R.id.tvStatus)
        rgMode = findViewById(R.id.rgMode)
        rgType = findViewById(R.id.rgType)
        rbAds = findViewById(R.id.rbAds)
        rbFw = findViewById(R.id.rbFw)
        rbBlack = findViewById(R.id.rbBlack)
        rbWhite = findViewById(R.id.rbWhite)
        fwBox = findViewById(R.id.fwBox)

        if (Prefs.mode(this) == "fw") rbFw.isChecked = true else rbAds.isChecked = true
        if (Prefs.fwType(this) == "white") rbWhite.isChecked = true else rbBlack.isChecked = true

        rgMode.setOnCheckedChangeListener { _, id ->
            Prefs.setMode(this, if (id == R.id.rbFw) "fw" else "ads")
            render()
        }
        rgType.setOnCheckedChangeListener { _, id ->
            Prefs.setFwType(this, if (id == R.id.rbWhite) "white" else "black")
            render()
        }
        btnApps.setOnClickListener { startActivity(Intent(this, AppsActivity::class.java)) }
        btnUpdate.setOnClickListener { updateList() }

        btnToggle.setOnClickListener {
            if (AdVpnService.running) {
                startService(Intent(this, AdVpnService::class.java).setAction(AdVpnService.ACTION_STOP))
            } else {
                if (Prefs.mode(this) == "fw" && Prefs.fwType(this) == "black" && Prefs.apps(this).isEmpty()) {
                    Toast.makeText(this, R.string.choose_apps_first, Toast.LENGTH_LONG).show()
                } else {
                    val prepare = VpnService.prepare(this)
                    if (prepare != null) vpnPermission.launch(prepare) else startVpn()
                }
            }
        }

        // تحميل القائمة، وتحديثها تلقائياً كل 3 أيام
        Thread {
            BlockList.load(this)
            if (BlockList.isStale(this)) BlockList.updateFromWeb(this)
        }.start()
    }

    private fun startVpn() {
        startService(Intent(this, AdVpnService::class.java).setAction(AdVpnService.ACTION_START))
    }

    private fun render() {
        val on = AdVpnService.running
        val fw = Prefs.mode(this) == "fw"
        btnToggle.setText(if (on) R.string.stop else R.string.start)
        btnToggle.setBackgroundResource(if (on) R.drawable.bg_btn_on else R.drawable.bg_btn_off)
        tvStatus.setText(
            when {
                !on -> R.string.status_off
                fw -> R.string.status_fw_on
                else -> R.string.status_on
            }
        )
        fwBox.visibility = if (fw) View.VISIBLE else View.GONE
        val editable = !on
        rbAds.isEnabled = editable
        rbFw.isEnabled = editable
        rbBlack.isEnabled = editable
        rbWhite.isEnabled = editable
    }

    private fun updateList() {
        btnUpdate.isEnabled = false
        Toast.makeText(this, R.string.updating, Toast.LENGTH_SHORT).show()
        Thread {
            val count = BlockList.updateFromWeb(this)
            runOnUiThread {
                btnUpdate.isEnabled = true
                val msg = if (count > 0) getString(R.string.update_ok, count) else getString(R.string.update_fail)
                Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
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
