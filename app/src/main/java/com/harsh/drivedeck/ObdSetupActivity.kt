package com.harsh.drivedeck

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings as AndroidSettings
import android.view.Gravity
import android.view.View
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.util.Locale

/** OBD-II: pair/choose adapter, live readings with alert limits and show/hide, fault codes. */
class ObdSetupActivity : Base() {
    private lateinit var status: TextView
    private lateinit var devices: LinearLayout
    private lateinit var readings: LinearLayout
    private lateinit var codes: TextView
    private lateinit var proto: TextView
    private val liveViews = HashMap<String, TextView>()
    private val l: () -> Unit = { update() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        applyWindow(this)
        val root = col(0, 16) { setBackgroundColor(Pal.bg); setPadding(dp(24), dp(20), dp(24), dp(20)) }
        status = text("", 15f).apply { setPadding(dp(16), dp(10), dp(16), dp(10)) }
        root.addView(row(14) {
            addView(iconButton(R.drawable.ic_back, "Back", 44) { finish() })
            addView(text("Vehicle · OBD-II", 24f, bold = true), lp(0, WRAP, 1f))
            addView(status)
        })
        val body = row(16) { gravity = Gravity.TOP }
        devices = col(0, 10)
        proto = text("", 14f)
        body.addView(col(0, 16) {
            addView(card(22) {
                addView(label("First time"))
                for ((i, t) in listOf("Plug the ELM327 into the port under the steering wheel, ignition on", "Pair it in Bluetooth settings (PIN 1234 or 0000)", "Choose it below. DriveDeck reconnects by itself every drive").withIndex())
                    addView(row(12) { setPadding(0, dp(12), 0, 0); gravity = Gravity.TOP
                        addView(text("${i + 1}", 14f, Pal.onAccent, bold = true).apply { gravity = Gravity.CENTER; background = rounded(Pal.accent, dpf(14f)) }, LinearLayout.LayoutParams(dp(28), dp(28)))
                        addView(text(t, 15f), lp(0, WRAP, 1f)) })
            })
            addView(card(22) {
                addView(row { addView(label("Paired devices"), lp(0, WRAP, 1f)); addView(text("Bluetooth settings", 14f, Pal.accent).apply { setOnClickListener { startActivity(Intent(AndroidSettings.ACTION_BLUETOOTH_SETTINGS)) } }) })
                addView(ScrollView(context).apply { addView(devices) }, lp(MATCH, 0, 1f).apply { topMargin = dp(10) })
                addView(divider())
                addView(row { addView(col { addView(text("Protocol", 13f, Pal.dim)); addView(proto) }, lp(0, WRAP, 1f)); addView(pill("Turn OBD off", 1, 40) { App.settings.obdAddress = null; RecordingService.send(this@ObdSetupActivity, RecordingService.ACTION_OBD); renderDevices() }) }, lp(MATCH, WRAP).apply { topMargin = dp(10) })
            }, lp(MATCH, 0, 1f))
        }, LinearLayout.LayoutParams(dp(400), MATCH))

        readings = col(0)
        codes = text("", 13f, Pal.dim)
        body.addView(card(22) {
            addView(row {
                addView(label("Reading"), lp(0, WRAP, 1f))
                addView(label("Live").apply { gravity = Gravity.CENTER }, LinearLayout.LayoutParams(dp(110), WRAP))
                addView(label("Alert when").apply { gravity = Gravity.CENTER }, LinearLayout.LayoutParams(dp(190), WRAP))
                addView(label("Show").apply { gravity = Gravity.END }, LinearLayout.LayoutParams(dp(60), WRAP))
            })
            addView(ScrollView(context).apply { addView(readings) }, lp(MATCH, 0, 1f))
            addView(divider())
            addView(row(14) {
                setPadding(0, dp(14), 0, 0)
                addView(icon(R.drawable.ic_info, 28, 0xFFFFB547.toInt()))
                addView(col { addView(text("Check-engine codes", 16f)); addView(codes) }, lp(0, WRAP, 1f))
                addView(pill("Read codes", 1, 48) { if (!Live.obdConnected) toast("Connect the adapter first") else { RecordingService.send(this@ObdSetupActivity, RecordingService.ACTION_CODES); codes.text = "Reading…" } })
            })
        }, LinearLayout.LayoutParams(0, MATCH, 1f))
        root.addView(body, lp(MATCH, 0, 1f))
        setContentView(root)
        buildReadings()
        renderDevices()
    }

    private fun buildReadings() {
        readings.removeAllViews(); liveViews.clear()
        val s = App.settings
        for (r in ObdReadings.all) {
            val live = text("--", 20f, num = true).apply { gravity = Gravity.CENTER }
            liveViews[r.key] = live
            val alertView: View = when {
                r.warnAbove != null -> chooserNum("above", r, true)
                r.warnBelow != null -> chooserNum("below", r, false)
                else -> text("off", 14f, Pal.dim).apply { gravity = Gravity.CENTER }
            }
            readings.addView(row {
                setPadding(0, dp(12), 0, dp(12))
                addView(text(r.label, 16f), lp(0, WRAP, 1f))
                addView(live, LinearLayout.LayoutParams(dp(110), WRAP))
                addView(alertView, LinearLayout.LayoutParams(dp(190), WRAP))
                addView(CheckBox(context).apply {
                    isChecked = r.key in s.obdShow; buttonTintList = android.content.res.ColorStateList.valueOf(Pal.accent)
                    setOnCheckedChangeListener { _, b -> s.obdShow = if (b) s.obdShow + r.key else s.obdShow - r.key }
                }, LinearLayout.LayoutParams(dp(60), WRAP))
            })
            readings.addView(divider())
        }
    }

    private fun chooserNum(word: String, r: ObdReadings.R, above: Boolean): View {
        val k = r.key + if (above) "_hi" else "_lo"
        val def = (if (above) r.warnAbove else r.warnBelow)!!
        val cur = App.settings.obdAlert(k, def)
        val tv = text("$word ${fmtV(r, cur)}", 14f).apply { gravity = Gravity.CENTER; setPadding(dp(12), dp(10), dp(12), dp(10)); background = rounded(Pal.bg, dpf(12f), Pal.border, dp(1)) }
        tv.setOnClickListener {
            val step = (r.max - r.min) / 20f
            val opts = (0..20).map { r.min + it * step }
            dialog().setTitle("${r.label}: alert $word").setItems(opts.map { fmtV(r, it) }.toTypedArray()) { _, i -> App.settings.setObdAlert(k, opts[i]); tv.text = "$word ${fmtV(r, opts[i])}" }.show()
        }
        return row { gravity = Gravity.CENTER; addView(tv) }
    }

    private fun fmtV(r: ObdReadings.R, v: Float) = (if (r.key == "volts") String.format(Locale.US, "%.1f", v) else String.format(Locale.US, "%,d", v.toInt())) + if (r.unit.isNotEmpty()) " ${r.unit}" else ""

    @SuppressLint("MissingPermission")
    private fun renderDevices() {
        devices.removeAllViews()
        if (Build.VERSION.SDK_INT >= 31 && checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
            devices.addView(pill("Allow Bluetooth", 0) { requestPermissions(arrayOf(Manifest.permission.BLUETOOTH_CONNECT), 1) }); return
        }
        val adapter = getSystemService(BluetoothManager::class.java)?.adapter
        if (adapter == null) { devices.addView(text("This tablet has no Bluetooth", 15f, Pal.dim)); return }
        if (!adapter.isEnabled) { devices.addView(text("Bluetooth is off. Turn it on, then come back.", 15f, Pal.dim)); return }
        val list = try { adapter.bondedDevices.toList() } catch (e: SecurityException) { emptyList() }
        if (list.isEmpty()) devices.addView(text("No paired devices yet. Pair your OBD adapter in Bluetooth settings first.", 15f, Pal.dim))
        val cur = App.settings.obdAddress
        for (d in list.sortedByDescending { (it.name ?: "").contains("OBD", true) }) {
            val inUse = d.address == cur
            devices.addView(row(14) {
                setPadding(dp(16), dp(12), dp(16), dp(12))
                background = if (inUse) rounded(Pal.accentTint, dpf(16f), Pal.accent, dp(2)) else rounded(0, dpf(16f), Pal.border, dp(1))
                addView(icon(R.drawable.ic_engine, 24, if (inUse) Pal.accent else Pal.dim))
                addView(col { addView(text(d.name ?: "Unknown device", 16f)); addView(text(d.address + if (inUse) " · in use" else "", 13f, Pal.dim)) }, lp(0, WRAP, 1f))
                setOnClickListener { App.settings.obdAddress = d.address; RecordingService.send(this@ObdSetupActivity, RecordingService.ACTION_OBD); renderDevices() }
            })
        }
    }

    private fun update() {
        status.text = Live.obdStatus
        status.setTextColor(if (Live.obdConnected) Pal.ok else Pal.soft)
        status.background = rounded(if (Live.obdConnected) Pal.okBg else Pal.card, dpf(20f))
        proto.text = Live.obd?.protocol ?: "—"
        for (r in ObdReadings.all) {
            val v = ObdReadings.value(Live.obd, r.key)
            liveViews[r.key]?.apply { text = ObdReadings.fmt(r.key, v) + if (v != null && r.unit.isNotEmpty()) " ${r.unit}" else ""; setTextColor(if (ObdReadings.warn(r, v)) Pal.warnText else if (v == null) Pal.dim else Pal.text) }
        }
        codes.text = Live.obdCodes ?: "Not checked yet"
    }

    override fun onResume() { super.onResume(); Live.listen(l); update() }
    override fun onPause() { super.onPause(); Live.unlisten(l) }
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults); renderDevices(); RecordingService.send(this, RecordingService.ACTION_OBD)
    }
}
