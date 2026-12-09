package ir.jarvis.assistant

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper

/** اعلان کنترل موسیقی (قبلی، مکث/پخش، بعدی، توقف) و کنترل از قفل صفحه و هدفون. */
object MusicNotifier {
    private const val CH = "music"
    private const val ID = 21
    private var session: MediaSession? = null

    private fun pi(ctx: Context, action: String, code: Int): PendingIntent =
        PendingIntent.getBroadcast(
            ctx, code, Intent(ctx, MusicControlReceiver::class.java).setAction(action),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

    @Synchronized fun update(ctx: Context, t: Music.Track?, playing: Boolean) {
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
        if (t == null) {
            nm.cancel(ID)
            try { session?.release() } catch (e: Exception) { }
            session = null
            return
        }
        try {
            nm.createNotificationChannel(NotificationChannel(CH, "کنترل موسیقی", NotificationManager.IMPORTANCE_LOW))
            val s = session ?: MediaSession(ctx, "dastyar-music").also { ms ->
                ms.setCallback(object : MediaSession.Callback() {
                    override fun onPlay() { Music.resume() }
                    override fun onPause() { Music.pause() }
                    override fun onSkipToNext() { Music.next() }
                    override fun onSkipToPrevious() { Music.prev() }
                    override fun onStop() { Music.stop() }
                }, Handler(Looper.getMainLooper()))
                session = ms
            }
            s.setPlaybackState(
                PlaybackState.Builder()
                    .setActions(
                        PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE or
                            PlaybackState.ACTION_SKIP_TO_NEXT or PlaybackState.ACTION_SKIP_TO_PREVIOUS or PlaybackState.ACTION_STOP
                    )
                    .setState(if (playing) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED, PlaybackState.PLAYBACK_POSITION_UNKNOWN, 1f)
                    .build()
            )
            s.isActive = true
            fun act(icon: Int, title: String, a: String, code: Int) =
                Notification.Action.Builder(Icon.createWithResource(ctx, icon), title, pi(ctx, a, code)).build()
            val n = Notification.Builder(ctx, CH)
                .setSmallIcon(android.R.drawable.ic_media_play)
                .setContentTitle(t.title)
                .setContentText(if (t.artist.isBlank()) "دستیار گوشی" else t.artist)
                .setOngoing(playing)
                .setOnlyAlertOnce(true)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .addAction(act(android.R.drawable.ic_media_previous, "قبلی", "prev", 1))
                .addAction(act(if (playing) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play, if (playing) "مکث" else "پخش", "toggle", 2))
                .addAction(act(android.R.drawable.ic_media_next, "بعدی", "next", 3))
                .addAction(act(android.R.drawable.ic_menu_close_clear_cancel, "توقف", "stop", 4))
                .setStyle(Notification.MediaStyle().setMediaSession(s.sessionToken).setShowActionsInCompactView(0, 1, 2))
                .build()
            nm.notify(ID, n)
        } catch (e: Exception) { }
    }
}

class MusicControlReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, i: Intent) {
        when (i.action) {
            "prev" -> Music.prev()
            "toggle" -> Music.toggle()
            "next" -> Music.next()
            "stop" -> Music.stop()
        }
    }
}
