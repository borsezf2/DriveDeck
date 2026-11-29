package com.harsh.drivedeck

import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.view.Gravity
import android.widget.CheckBox
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.util.Locale

/** Alerts: what to warn about, when, and how it looks and sounds. */
class AlertSettingsActivity : Base() {
    private val s get() = App.settings
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private lateinit var player: AlertFx.Player
    private lateinit var previewBox: FrameLayout
    private lateinit var previewSays: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        tts = TextToSpeech(this) { st -> ttsReady = st == TextToSpeech.SUCCESS; if (ttsReady) tts?.language = Locale("en", "IN") }
        player = AlertFx.Player(this) { if (ttsReady) tts else null }
        build()
    }

    override fun onDestroy() { player.close(); tts?.shutdown(); super.onDestroy() }

    private fun check(text: String, on: Boolean, f: (Boolean) -> Unit) = CheckBox(this).apply {
        this.text = text; setTextColor(Pal.soft); textSize = 14f; isChecked = on
        buttonTintList = android.content.res.ColorStateList.valueOf(Pal.accent); setOnCheckedChangeListener { _, b -> f(b); refreshPreview() }
    }

    private fun line(title: String, sub: String?, control: android.view.View) = row(12) {
        gravity = Gravity.CENTER_VERTICAL
        addView(col {
            addView(text(title, 16f))
            if (sub != null) addView(text(sub, 12f, Pal.dim))
        }, lp(0, WRAP, 1f))
        addView(control)
    }

    private val types = HazardType.all.filter { it != HazardType.OTHER }

    private fun preset(levels: Map<String, Int>, trust: Int) {
        types.forEach { s.setTypeLevel(it, levels[it] ?: 1) }
        s.alertTrust = trust; s.mineAlways = true
        toast("Applied"); build()
    }

    private fun build() {
        applyWindow(this)
        val root = col(0, 14) { setBackgroundColor(Pal.bg); setPadding(dp(20), dp(16), dp(20), dp(16)) }
        root.addView(row(10) {
            gravity = Gravity.CENTER_VERTICAL
            addView(iconButton(R.drawable.ic_back, "Back", 44) { finish() })
            addView(text("Alerts", 24f, bold = true), lp(0, WRAP, 1f))
            addView(text("Quick presets", 14f, Pal.dim))
            val B = HazardType.BUMP; val H = HazardType.HOLE; val R = HazardType.ROUGH; val U = HazardType.RUMBLE
            addView(pill("Only mine", 1, 44) { preset(types.associateWith { 0 }, 0) })
            addView(pill("Major only", 1, 44) { preset(mapOf(B to 2, H to 2, R to 0, U to 0), 2) })
            addView(pill("Balanced", 1, 44) { preset(mapOf(B to 1, H to 1, R to 2, U to 1), 2) })
            addView(pill("Everything", 1, 44) { preset(types.associateWith { 1 }, 3) })
        })
        val cols = row(14) { gravity = Gravity.TOP }
        fun column(title: String, color: Int, block: LinearLayout.() -> Unit) {
            cols.addView(card(20) {
                addView(ScrollView(context).apply {
                    addView(col(0, 14) { addView(text(title, 14f, color, bold = true).apply { letterSpacing = 0.08f }); block() })
                }, lp(MATCH, MATCH))
            }, LinearLayout.LayoutParams(0, MATCH, 1f))
        }

        // ------------------------------------------------ what
        column("WHAT TO WARN ABOUT", Pal.warnText) {
            addView(row { addView(text("Hazard", 12f, Pal.dim), lp(0, WRAP, 1f)); addView(text("Warn for", 12f, Pal.dim)); addView(text("How early", 12f, Pal.dim).apply { setPadding(dp(40), 0, dp(6), 0) }) })
            for (t in types) {
                val sized = t in AlertFx.sized
                val lvl = s.typeLevel(t)
                val opts = if (sized) AlertFx.levels else AlertFx.onOff
                val d = s.typeDist(t)
                addView(row(10) {
                    gravity = Gravity.CENTER_VERTICAL
                    addView(icon(hazardIcon(t), 22, hazardColor(t)))
                    addView(text(HazardType.name(t), 15f), lp(0, WRAP, 1f))
                    addView(chooser(opts, if (sized) lvl else if (lvl > 0) 1 else 0) { s.setTypeLevel(t, it); refreshPreview() })
                    addView(chooser(AlertFx.distances.map { if (it == 0) "Default" else "$it m" }, AlertFx.distances.indexOf(d).coerceAtLeast(0)) { s.setTypeDist(t, AlertFx.distances[it]) })
                })
            }
            addView(text("Size comes from how hard the jerk was. “Medium & big” skips the small bumps Indian roads are full of.", 12f, Pal.dim))
            addView(divider())
            addView(line("Spots I marked by voice", "Always warn, even if that type is off above", switchView(s.mineAlways) { s.mineAlways = it }))
            addView(line("Which spots count", "How sure the app must be before it warns",
                chooser(listOf("Only my marks & tags", "Confirmed only", "Confirmed + seen twice", "Anything likely"), s.alertTrust) { s.alertTrust = it }))
            addView(check("Quick heads-up for spots not confirmed yet (“Possible pothole ahead”)", s.alertHeadsUp) { s.alertHeadsUp = it })
        }

        // ------------------------------------------------ when
        column("WHEN", Pal.accent) {
            val dv = text("${s.alertDistance} m", 22f, Pal.accent, num = true)
            addView(row { addView(text("Warn me before", 16f), lp(0, WRAP, 1f)); addView(dv) })
            addView(slider(17, (s.alertDistance - 30) / 10) { s.alertDistance = 30 + it * 10; dv.text = "${s.alertDistance} m"; refreshPreview() })
            addView(row { addView(text("30 m", 12f, Pal.dim), lp(0, WRAP, 1f)); addView(text("200 m", 12f, Pal.dim)) })
            addView(text("Types with their own “How early” use that instead.", 12f, Pal.dim))
            addView(divider())
            addView(check("Warn earlier when driving fast", s.stretchAlert) { s.stretchAlert = it })
            addView(line("Seconds of warning at speed", "At 60 km/h, ${s.warnSeconds} s ≈ ${(60 / 3.6 * s.warnSeconds).toInt()} m",
                stepper("${s.warnSeconds} s", { s.warnSeconds = (s.warnSeconds - 1).coerceAtLeast(3); "${s.warnSeconds} s" }, { s.warnSeconds = (s.warnSeconds + 1).coerceAtMost(12); "${s.warnSeconds} s" })))
            addView(divider())
            addView(line("Second reminder", "Just before it, about 30 m away", segmented(listOf("Off", "Beep", "Say “now”"), s.alertReminder) { s.alertReminder = it }))
            addView(check("Combine hazards close together (“3 speed breakers ahead”)", s.combineNear) { s.combineNear = it })
            addView(line("Don't warn below", "Stays quiet in crawling traffic",
                stepper("${s.alertMinSpeed} km/h", { s.alertMinSpeed = (s.alertMinSpeed - 5).coerceAtLeast(0); "${s.alertMinSpeed} km/h" }, { s.alertMinSpeed = (s.alertMinSpeed + 5).coerceAtMost(40); "${s.alertMinSpeed} km/h" })))
            addView(check("Only beep, don't speak, during phone calls", s.quietInCalls) { s.quietInCalls = it })
        }

        // ------------------------------------------------ look & sound
        column("LOOK & SOUND", Pal.ok) {
            previewBox = FrameLayout(context).apply { setPadding(0, dp(6), 0, dp(6)) }
            addView(previewBox, lp(MATCH, WRAP))
            previewSays = text("", 13f, Pal.soft)
            addView(row(10) {
                gravity = Gravity.CENTER_VERTICAL
                addView(previewSays, lp(0, WRAP, 1f))
                addView(pill("▶ Test", 0, 44) { testAlert() })
            })
            addView(divider())
            addView(line("Banner over other apps", "Shows on top of Maps, YouTube etc.", switchView(s.alertBanner) { s.alertBanner = it; refreshPreview() }))
            addView(line("Size", null, segmented(listOf("Compact", "Normal", "Large"), s.bannerSize) { s.bannerSize = it; refreshPreview() }))
            addView(line("Position", null, segmented(listOf("Top", "Middle", "Bottom"), s.bannerPos) { s.bannerPos = it }))
            addView(line("Colour", "Red for big, orange for medium, amber for small", segmented(listOf("By size", "Always orange"), s.bannerColor) { s.bannerColor = it; refreshPreview() }))
            addView(divider())
            addView(line("Beep", null, switchView(s.alertBeep) { s.alertBeep = it; refreshPreview() }))
            addView(line("Beep sound", null, chooser(AlertFx.sounds, s.beepSound) { s.beepSound = it; player.beep(2, s) }))
            addView(divider())
            addView(line("Speak it", "English, Indian accent", switchView(s.alertVoice) { s.alertVoice = it; refreshPreview() }))
            addView(line("Wording", null, chooser(AlertFx.wordings, s.voiceWording) { s.voiceWording = it; refreshPreview() }))
            addView(check("Say the size (“big pothole”, “small speed breaker”)", s.sayHazardSize) { s.sayHazardSize = it })
            addView(line("Speaking speed", null, segmented(listOf("Slow", "Normal", "Fast"), s.voiceRate) { s.voiceRate = it }))
            val vv = text("${s.alertVolume}%", 15f, Pal.accent, num = true)
            addView(row { addView(text("Alert volume", 16f), lp(0, WRAP, 1f)); addView(vv) })
            addView(slider(70, s.alertVolume - 30) { s.alertVolume = 30 + it; vv.text = "${s.alertVolume}%" })
            addView(check("Lower the music while it speaks", s.duckMusic) { s.duckMusic = it })
        }

        root.addView(cols, lp(MATCH, 0, 1f))
        setContentView(root)
        refreshPreview()
    }

    private fun sample(): Pair<String, Int> {
        val t = listOf(HazardType.HOLE, HazardType.BUMP).firstOrNull { s.typeLevel(it) > 0 } ?: types.firstOrNull { s.typeLevel(it) > 0 } ?: HazardType.HOLE
        return t to 2
    }

    private fun refreshPreview() {
        if (!::previewBox.isInitialized) return
        val (t, sev) = sample()
        previewBox.removeAllViews()
        if (s.alertBanner) {
            val v = AlertFx.bannerView(this, t, sev, false, 1, "${severityName(sev)} · seen 4×", s) {}
            v.findViewWithTag<TextView>("dist")?.text = "${s.alertDistance} m"
            previewBox.addView(v, FrameLayout.LayoutParams(WRAP, WRAP, Gravity.CENTER_HORIZONTAL))
        } else previewBox.addView(text("No banner. The home screen card still shows it.", 13f, Pal.dim))
        val says = if (s.alertVoice) "Says: " + AlertFx.phrase(t, sev, false, 1, s.alertDistance.toDouble(), s) else "Silent voice"
        previewSays.text = says + if (s.alertBeep) " · with a beep" else ""
    }

    private fun testAlert() {
        val (t, sev) = sample()
        val ok = player.play(if (s.alertVoice) AlertFx.phrase(t, sev, false, 1, s.alertDistance.toDouble(), s) else null, sev, s)
        if (!ok) toast("Beep and voice are both off")
    }
}
