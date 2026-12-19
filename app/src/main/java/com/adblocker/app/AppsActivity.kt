package com.adblocker.app

import android.content.pm.ApplicationInfo
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.CheckBox
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ProgressBar
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SwitchCompat

/** شاشة اختيار التطبيقات لجدار الحماية. */
class AppsActivity : AppCompatActivity() {

    private class Item(val pkg: String, val label: String, val icon: Drawable, val system: Boolean)

    private val all = ArrayList<Item>()
    private val shown = ArrayList<Item>()
    private val selected = HashSet<String>()
    private var showSystem = false
    private var query = ""
    private lateinit var adapter: BaseAdapter
    private lateinit var progress: ProgressBar

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        selected.addAll(Prefs.apps(this))
        val white = Prefs.fwType(this) == "white"

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#0F172A"))
            setPadding(dp(16), dp(16), dp(16), 0)
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }

        val tvHint = TextView(this).apply {
            text = getString(if (white) R.string.apps_hint_white else R.string.apps_hint_black)
            setTextColor(Color.parseColor("#CBD5E1"))
            textSize = 14f
            setPadding(0, 0, 0, dp(12))
        }

        val etSearch = EditText(this).apply {
            hint = getString(R.string.search_hint)
            setHintTextColor(Color.parseColor("#94A3B8"))
            setTextColor(Color.WHITE)
            setSingleLine()
            setBackgroundColor(Color.parseColor("#1E293B"))
            setPadding(dp(12), dp(12), dp(12), dp(12))
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, a: Int) {}
                override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) {}
                override fun afterTextChanged(s: Editable?) {
                    query = s?.toString() ?: ""
                    refresh()
                }
            })
        }

        val cbSystem = CheckBox(this).apply {
            text = getString(R.string.show_system)
            setTextColor(Color.parseColor("#CBD5E1"))
            setOnCheckedChangeListener { _, checked ->
                showSystem = checked
                refresh()
            }
        }

        progress = ProgressBar(this)

        val list = ListView(this).apply {
            divider = null
        }

        adapter = object : BaseAdapter() {
            override fun getCount(): Int = shown.size
            override fun getItem(position: Int): Any = shown[position]
            override fun getItemId(position: Int): Long = position.toLong()
            override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
                val row = (convertView as? LinearLayout) ?: buildRow()
                val item = shown[position]
                (row.getChildAt(0) as ImageView).setImageDrawable(item.icon)
                (row.getChildAt(1) as TextView).text = item.label
                (row.getChildAt(2) as SwitchCompat).isChecked = item.pkg in selected
                return row
            }
        }
        list.adapter = adapter
        list.setOnItemClickListener { _, _, pos, _ ->
            val pkg = shown[pos].pkg
            if (!selected.add(pkg)) selected.remove(pkg)
            Prefs.setApps(this, selected)
            adapter.notifyDataSetChanged()
        }

        root.addView(tvHint)
        root.addView(etSearch, LinearLayout.LayoutParams(-1, -2))
        root.addView(cbSystem)
        root.addView(progress, LinearLayout.LayoutParams(-2, -2).apply { gravity = Gravity.CENTER_HORIZONTAL })
        root.addView(list, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)

        Thread {
            val pm = packageManager
            val items = pm.getInstalledApplications(0)
                .filter { it.packageName != packageName }
                .map {
                    val sys = (it.flags and ApplicationInfo.FLAG_SYSTEM) != 0 &&
                        (it.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) == 0
                    Item(it.packageName, pm.getApplicationLabel(it).toString(), pm.getApplicationIcon(it), sys)
                }
            runOnUiThread {
                all.addAll(items)
                progress.visibility = View.GONE
                refresh()
            }
        }.start()
    }

    private fun buildRow(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(0, dp(8), 0, dp(8))
        addView(ImageView(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(44), dp(44))
        })
        addView(TextView(context).apply {
            setTextColor(Color.WHITE)
            textSize = 16f
            setPadding(dp(12), 0, dp(12), 0)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        addView(SwitchCompat(context).apply {
            isClickable = false
            isFocusable = false
        })
    }

    private fun refresh() {
        val q = query.trim().lowercase()
        val filtered = all.filter {
            (showSystem || !it.system || it.pkg in selected) &&
                (q.isEmpty() || it.label.lowercase().contains(q) || it.pkg.contains(q))
        }.sortedWith(compareByDescending<Item> { it.pkg in selected }.thenBy { it.label.lowercase() })
        shown.clear()
        shown.addAll(filtered)
        adapter.notifyDataSetChanged()
    }
}
