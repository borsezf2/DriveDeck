package com.harsh.drivedeck

import android.content.Context
import android.content.res.ColorStateList
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.roundToInt

/** Everything about how a hazard alert is chosen, worded, drawn and played. Shared by the service, overlay and settings preview. */
object AlertFx {
    val levels = listOf("Off", "Any size", "Medium & big", "Big only")
    val onOff = listOf("Off", "On")
    val sized = setOf(HazardType.BUMP, HazardType.HOLE, HazardType.ROUGH)
    val distances = listOf(0, 50, 80, 100, 120, 150, 200)
    val wordings = listOf("“Speed breaker”", "“Speed breaker, 80 metres”", "“Speed breaker ahead in 80 metres”", "“Speed breaker in 80 metres, slow down”")
    val sounds = listOf("Soft", "Double", "Urgent", "Match the size")

    /** Does this hazard's type and size pass the per-type setting? */
    fun typeOn(type: String, severity: Int, s: Settings): Boolean = when (s.typeLevel(type)) {
        0 -> false
        1 -> true
        2 -> severity >= 1
        else -> severity >= 2
    }

    fun wanted(c: Cluster, s: Settings) = (c.mine && s.mineAlways) || typeOn(c.type, c.severity, s)

    fun trusted(c: Cluster, s: Settings) = c.mine || c.manual > 0 || when (s.alertTrust) {
        0 -> false
        1 -> c.state == "confirmed"
        2 -> c.state == "confirmed" || (c.state == "likely" && c.hits >= 2)
        else -> c.state == "confirmed" || c.state == "likely"
    }

    /** How far ahead to warn for this hazard at the current speed. */
    fun distance(type: String, s: Settings, speedKmh: Float): Double {
        val own = s.typeDist(type)
        val base = (if (own > 0) own else s.alertDistance).toDouble()
        return if (s.stretchAlert) maxOf(base, speedKmh / 3.6 * s.warnSeconds) else base
    }

    fun plural(type: String) = when (type) {
        HazardType.BUMP -> "speed breakers"; HazardType.HOLE -> "potholes"; HazardType.ROUGH -> "bad patches"
        HazardType.RUMBLE -> "sets of rumble strips"; HazardType.WORK -> "road works"; HazardType.RAIL -> "railway crossings"
        HazardType.WATER -> "waterlogged spots"; else -> "hazards"
    }

    fun title(type: String, count: Int) = if (count > 1) "$count ${plural(type)}" else HazardType.name(type)

    fun phrase(type: String, severity: Int, mine: Boolean, count: Int, metres: Double, s: Settings): String {
        val m = ((metres / 10).roundToInt() * 10).coerceAtLeast(10)
        val size = if (s.sayHazardSize && type in sized) when (severity) { 0 -> "small "; 2 -> "big "; else -> "" } else ""
        var name = if (count > 1) "$count $size${plural(type)}" else size + HazardType.spoken(type).lowercase()
        if (mine && count == 1) name = "your marked $name"
        name = name.replaceFirstChar { it.uppercase() }
        return when (s.voiceWording) {
            0 -> name
            1 -> "$name, $m metres"
            2 -> "$name ahead in $m metres"
            else -> "$name in $m metres, slow down"
        }
    }

    /** Banner colours: background, text. */
    fun colors(severity: Int, mine: Boolean, s: Settings): Pair<Int, Int> = if (s.bannerColor == 1) Pal.warn to Pal.onWarn else when {
        severity >= 2 -> Pal.red to 0xFFFFFFFF.toInt()
        severity == 0 && !mine -> Pal.amber to Pal.onWarn
        else -> Pal.warn to Pal.onWarn
    }

    fun gravity(s: Settings) = when (s.bannerPos) { 1 -> Gravity.CENTER; 2 -> Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL; else -> Gravity.TOP or Gravity.CENTER_HORIZONTAL }

    fun scale(s: Settings) = when (s.bannerSize) { 0 -> 0.8f; 2 -> 1.3f; else -> 1f }

    /** The banner itself. The distance text is tagged "dist", the subtitle "sub". */
    fun bannerView(ctx: Context, type: String, severity: Int, mine: Boolean, count: Int, sub: String, s: Settings, onDismiss: (() -> Unit)?): LinearLayout {
        val k = scale(s)
        val (bg, fg) = colors(severity, mine, s)
        return ctx.row((14 * k).toInt()) {
            setPadding(ctx.dp((20 * k).toInt()), ctx.dp((10 * k).toInt()), ctx.dp((12 * k).toInt()), ctx.dp((10 * k).toInt()))
            background = rounded(bg, ctx.dpf(24f * k))
            elevation = ctx.dpf(12f)
            addView(ImageView(ctx).apply {
                setImageResource(hazardIcon(type)); imageTintList = ColorStateList.valueOf(fg)
                layoutParams = LinearLayout.LayoutParams(ctx.dp((48 * k).toInt()), ctx.dp((48 * k).toInt()))
            })
            addView(ctx.col {
                addView(ctx.text(title(type, count), 24f * k, fg, bold = true))
                addView(ctx.text(sub, 14f * k, fg).apply { tag = "sub" })
            }, lp(0, WRAP, 1f))
            addView(ctx.text("", 40f * k, fg, num = true).apply { tag = "dist" })
            if (onDismiss != null) addView(ctx.text("✕", 22f * k, fg).apply {
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(ctx.dp((60 * k).toInt()), ctx.dp((60 * k).toInt()))
                background = rounded(0, ctx.dpf(18f * k), fg, ctx.dp(2))
                contentDescription = "Not there"
                setOnClickListener { onDismiss() }
            })
        }
    }

    fun bannerWidth(ctx: Context, s: Settings) = ctx.dp((560 * scale(s)).toInt())

    /** Plays beeps and speech with the user's volume, speed and ducking choices. */
    class Player(private val ctx: Context, private val tts: () -> TextToSpeech?) {
        private val am = ctx.getSystemService(AudioManager::class.java)
        private var tone: ToneGenerator? = null
        private var toneVol = -1
        private var focus: AudioFocusRequest? = null
        private val release = Runnable { focus?.let { try { am.abandonAudioFocusRequest(it) } catch (_: Exception) {} }; focus = null }

        private fun inCall() = am.mode == AudioManager.MODE_IN_CALL || am.mode == AudioManager.MODE_IN_COMMUNICATION

        fun beep(severity: Int, s: Settings) {
            if (toneVol != s.alertVolume || tone == null) {
                tone?.release(); tone = try { ToneGenerator(AudioManager.STREAM_MUSIC, s.alertVolume) } catch (_: Exception) { null }; toneVol = s.alertVolume
            }
            val pick = if (s.beepSound == 3) (severity.coerceIn(0, 2)) else s.beepSound
            when (pick) {
                0 -> tone?.startTone(ToneGenerator.TONE_PROP_BEEP, 180)
                1 -> tone?.startTone(ToneGenerator.TONE_PROP_BEEP2, 300)
                else -> tone?.startTone(ToneGenerator.TONE_CDMA_ALERT_CALL_GUARD, 500)
            }
        }

        /** speech may be null for beep-only. Returns false if nothing played. */
        fun play(speech: String?, severity: Int, s: Settings, beep: Boolean = s.alertBeep): Boolean {
            val call = inCall() && s.quietInCalls
            if (beep) beep(severity, s)
            val t = tts()
            if (speech == null || t == null || call || Live.listening) return beep
            if (s.duckMusic) duck(speech.length)
            t.setSpeechRate(when (s.voiceRate) { 0 -> 0.85f; 2 -> 1.2f; else -> 1f })
            val p = Bundle().apply {
                putInt(TextToSpeech.Engine.KEY_PARAM_STREAM, AudioManager.STREAM_MUSIC)
                putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, s.alertVolume / 100f)
            }
            App.main.postDelayed({ t.speak(speech, TextToSpeech.QUEUE_FLUSH, p, "alert${System.nanoTime()}") }, if (beep) 350L else 0L)
            return true
        }

        private fun duck(chars: Int) {
            App.main.removeCallbacks(release)
            if (focus == null) {
                val f = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                    .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                    .build()
                try { am.requestAudioFocus(f); focus = f } catch (_: Exception) {}
            }
            App.main.postDelayed(release, 1200L + chars * 75L)
        }

        fun close() { App.main.removeCallbacks(release); release.run(); tone?.release(); tone = null }
    }
}

