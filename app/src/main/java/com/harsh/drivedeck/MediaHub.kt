package com.harsh.drivedeck

import android.content.ComponentName
import android.graphics.Bitmap
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState

/** Reads "now playing" from any music app (needs notification-listener access). */
object MediaHub {
    var access = false; private set
    var controller: MediaController? = null; private set
    private var sm: MediaSessionManager? = null
    private val listeners = mutableListOf<() -> Unit>()

    private val sessionsListener = MediaSessionManager.OnActiveSessionsChangedListener { list -> App.main.post { pick(list ?: emptyList()) } }
    private val cb = object : MediaController.Callback() {
        override fun onMetadataChanged(metadata: MediaMetadata?) = notifyListeners()
        override fun onPlaybackStateChanged(state: PlaybackState?) = notifyListeners()
        override fun onSessionDestroyed() { controller?.unregisterCallback(this); controller = null; notifyListeners() }
    }

    fun listen(l: () -> Unit) { listeners += l; start(); l() }
    fun unlisten(l: () -> Unit) { listeners -= l }
    private fun notifyListeners() = listeners.toList().forEach { it() }

    fun start() {
        if (access) return
        val m = App.instance.getSystemService(MediaSessionManager::class.java) ?: return
        sm = m
        try {
            val comp = ComponentName(App.instance, MediaListener::class.java)
            val list = m.getActiveSessions(comp)
            m.addOnActiveSessionsChangedListener(sessionsListener, comp)
            access = true
            pick(list)
        } catch (_: SecurityException) { access = false }
    }

    private fun pick(list: List<MediaController>) {
        val best = list.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING } ?: list.firstOrNull()
        if (best?.sessionToken == controller?.sessionToken) { notifyListeners(); return }
        controller?.unregisterCallback(cb)
        controller = best
        best?.registerCallback(cb, App.main)
        notifyListeners()
    }

    val playing get() = controller?.playbackState?.state == PlaybackState.STATE_PLAYING
    val title get() = controller?.metadata?.getString(MediaMetadata.METADATA_KEY_TITLE)
    val artist get() = controller?.metadata?.let { it.getString(MediaMetadata.METADATA_KEY_ARTIST) ?: it.getString(MediaMetadata.METADATA_KEY_ALBUM) }
    val art: Bitmap? get() = controller?.metadata?.let { it.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART) ?: it.getBitmap(MediaMetadata.METADATA_KEY_ART) }
    fun toggle() { controller?.let { if (playing) it.transportControls.pause() else it.transportControls.play() } }
    fun next() { controller?.transportControls?.skipToNext() }
    fun prev() { controller?.transportControls?.skipToPrevious() }
}
