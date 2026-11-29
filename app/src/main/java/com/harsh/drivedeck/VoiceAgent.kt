package com.harsh.drivedeck

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale

/**
 * Asks you by voice and listens for an exact answer:
 *   "yes speed breaker" · "yes pothole" · "no"        (after a jerk / after passing an unconfirmed spot)
 *   "yes gone" · "no"                                  (when a spot you marked has felt quiet for a while)
 * Pauses music while asking. Never asks during a call. One question at a time.
 */
class VoiceAgent(private val ctx: Context, private val tts: () -> TextToSpeech?) {

    enum class Kind { JERK, PASS, GONE }
    data class Ask(val kind: Kind, val clusterId: Long, val eventId: Long, val type: String, val at: Long = System.currentTimeMillis(), var tries: Int = 0)

    private val am = ctx.getSystemService(AudioManager::class.java)
    private val queue = ArrayDeque<Ask>()
    private var busy = false
    private var current: Ask? = null
    private var recognizer: SpeechRecognizer? = null
    private var focus: AudioFocusRequest? = null
    private val askedRecently = HashMap<Long, Long>()   // clusterId -> time

    var micAllowed: () -> Boolean = { true }

    private fun canListen() = ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED &&
            SpeechRecognizer.isRecognitionAvailable(ctx) && micAllowed()

    private fun inCall() = am.mode == AudioManager.MODE_IN_CALL || am.mode == AudioManager.MODE_IN_COMMUNICATION

    fun enqueue(a: Ask) {
        val s = App.settings
        if (!s.voiceHelper || !canListen()) return
        val last = askedRecently[a.clusterId] ?: 0
        if (a.kind != Kind.GONE && System.currentTimeMillis() - last < 10 * 60_000) return   // don't ask about the same spot twice in 10 min
        if (queue.any { it.clusterId == a.clusterId && it.kind == a.kind }) return
        queue.addLast(a)
        while (queue.size > 4) queue.removeFirst()
        next()
    }

    private fun next() {
        if (busy) return
        val now = System.currentTimeMillis()
        while (queue.isNotEmpty() && now - queue.first().at > (if (queue.first().kind == Kind.GONE) 120_000 else 45_000)) queue.removeFirst()
        val a = queue.removeFirstOrNull() ?: return
        if (inCall()) { queue.addFirst(a); App.main.postDelayed({ next() }, 15_000); return }
        busy = true; current = a
        askedRecently[a.clusterId] = now
        val question = when (a.kind) {
            Kind.JERK -> "That was a big jerk. Was it a speed breaker or a pothole? Say yes speed breaker, yes pothole, or no."
            Kind.PASS -> "Did you just cross a ${HazardType.spoken(a.type).lowercase()}? Say yes speed breaker, yes pothole, or no."
            Kind.GONE -> "The ${HazardType.spoken(a.type).lowercase()} you marked here wasn't felt for a while. Is it gone? Say yes gone, or no."
        }
        Live.voicePrompt = when (a.kind) {
            Kind.GONE -> "Listening… say “yes gone” or “no”"
            else -> "Listening… say “yes speed breaker”, “yes pothole” or “no”"
        }
        grabFocus()
        speak(question) { listen() }
    }

    private fun speak(text: String, then: (() -> Unit)?) {
        val t = tts()
        if (t == null) { then?.invoke(); return }
        val id = "va${System.nanoTime()}"
        t.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {}
            override fun onDone(utteranceId: String?) { if (utteranceId == id) App.main.postDelayed({ then?.invoke() }, 250) }
            @Deprecated("Deprecated in Java") override fun onError(utteranceId: String?) { if (utteranceId == id) App.main.post { then?.invoke() } }
        })
        val p = Bundle().apply { putInt(TextToSpeech.Engine.KEY_PARAM_STREAM, AudioManager.STREAM_MUSIC) }
        t.speak(text, TextToSpeech.QUEUE_FLUSH, p, id)
    }

    private fun listen() {
        Live.listening = true; Live.changed()
        val r = recognizer ?: SpeechRecognizer.createSpeechRecognizer(ctx).also { recognizer = it }
        r.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {}
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {}
            override fun onPartialResults(partialResults: Bundle?) {}
            override fun onEvent(eventType: Int, params: Bundle?) {}
            override fun onError(error: Int) { handle(emptyList(), error) }
            override fun onResults(results: Bundle?) { handle(results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION) ?: emptyList(), 0) }
        })
        val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-IN")
            .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5)
            .putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
            .putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1200L)
        try { r.startListening(i) } catch (e: Exception) { handle(emptyList(), -1) }
    }

    /** Strict match on the exact phrases. */
    private fun parse(heard: List<String>, kind: Kind): String? {
        for (raw in heard) {
            val h = " " + raw.lowercase(Locale.US).replace(Regex("[^a-z ]"), " ").replace(Regex("\\s+"), " ").trim() + " "
            val yes = h.contains(" yes ")
            if (kind == Kind.GONE) {
                if (yes && h.contains(" gone ")) return "gone"
                if (h.trim() == "no" || h.startsWith(" no ")) return "no"
                continue
            }
            if (yes && (h.contains("speed breaker") || h.contains("speedbreaker") || h.contains("speed brake") || h.contains("speed braker"))) return HazardType.BUMP
            if (yes && (h.contains("pothole") || h.contains("pot hole") || h.contains("potholes"))) return HazardType.HOLE
            if (h.trim() == "no" || h.startsWith(" no ")) return "no"
        }
        return null
    }

    private fun handle(heard: List<String>, error: Int) {
        Live.listening = false
        val a = current ?: run { finish(); return }
        val ans = parse(heard, a.kind)
        if (ans == null) {
            if (a.tries == 0 && (heard.isNotEmpty() || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT || error == SpeechRecognizer.ERROR_NO_MATCH)) {
                a.tries++
                val again = if (a.kind == Kind.GONE) "Sorry, say yes gone, or no." else "Sorry, say yes speed breaker, yes pothole, or no."
                speak(again) { listen() }
                return
            }
            Live.voiceLast = if (heard.isEmpty()) "No answer — skipped" else "Didn't catch “${heard.first()}” — skipped"
            finish(); return
        }
        apply(a, ans)
        finish()
    }

    private fun apply(a: Ask, ans: String) {
        val db = App.db
        val c = db.cluster(a.clusterId)
        when (a.kind) {
            Kind.GONE -> {
                if (c != null) {
                    if (ans == "gone") { c.state = "removed"; db.updateCluster(c); speak("Okay, removed.", null); Live.voiceLast = "Removed: ${HazardType.name(c.type)}" }
                    else { c.consecMisses = 0; db.updateCluster(c); speak("Okay, keeping it.", null); Live.voiceLast = "Kept: ${HazardType.name(c.type)}" }
                }
            }
            else -> {
                val ev = if (a.eventId > 0) db.event(a.eventId) else null
                if (ans == "no") {
                    if (ev != null) Clusterer.review(ev, null)
                    else if (c != null) { c.rejects++; Clusterer.updateState(c); db.updateCluster(c) }
                    speak("Okay.", null); Live.voiceLast = "Marked: not a hazard"
                } else {
                    if (ev != null) { Clusterer.review(ev, ans); ev.source = "voice"; db.updateEvent(ev) }
                    val cl = db.cluster(ev?.clusterId?.takeIf { it > 0 } ?: a.clusterId)
                    if (cl != null) Clusterer.voiceLabel(cl, ans)
                    speak("Saved, ${HazardType.spoken(ans).lowercase()}.", null)
                    Live.voiceLast = "Saved by voice: ${HazardType.name(ans)}"
                }
            }
        }
        Live.changed()
    }

    private fun finish() {
        current = null; busy = false; Live.voicePrompt = null; Live.listening = false
        App.main.postDelayed({ releaseFocus() }, 1500)
        Live.changed()
        App.main.postDelayed({ next() }, 2000)
    }

    private fun grabFocus() {
        val f = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANT).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            .build()
        focus = f
        try { am.requestAudioFocus(f) } catch (_: Exception) {}
    }

    private fun releaseFocus() { if (busy) return; focus?.let { try { am.abandonAudioFocusRequest(it) } catch (_: Exception) {} }; focus = null }

    fun destroy() { try { recognizer?.destroy() } catch (_: Exception) {}; recognizer = null; releaseFocus() }
}
