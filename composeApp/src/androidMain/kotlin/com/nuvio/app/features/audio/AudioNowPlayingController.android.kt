package com.nuvio.app.features.audio

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import com.nuvio.app.R
import com.nuvio.app.core.network.SharedOkHttpClient
import com.nuvio.app.features.player.NOW_PLAYING_CHANNEL_ID
import okhttp3.Request
import java.io.ByteArrayOutputStream
import java.lang.ref.WeakReference
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs

private const val AUDIO_NOW_PLAYING_TAG = "NuvioAudioNowPlaying"
internal const val EXTRA_OPEN_AUDIO_PLAYER = "com.nuvio.app.EXTRA_OPEN_AUDIO_PLAYER"
private const val MAX_ARTWORK_DOWNLOAD_BYTES = 12 * 1024 * 1024
private const val MAX_ARTWORK_EDGE_PX = 1_024

private const val ACTION_AUDIO_PLAY = "com.nuvio.app.audionowplaying.PLAY"
private const val ACTION_AUDIO_PAUSE = "com.nuvio.app.audionowplaying.PAUSE"
private const val ACTION_AUDIO_PREVIOUS = "com.nuvio.app.audionowplaying.PREVIOUS"
private const val ACTION_AUDIO_NEXT = "com.nuvio.app.audionowplaying.NEXT"
private const val ACTION_AUDIO_STOP = "com.nuvio.app.audionowplaying.STOP"

private data class AudioNowPlayingMetadata(
    val trackId: String,
    val title: String,
    val subtitle: String?,
    val artworkUrl: String?,
)

internal class AudioNowPlayingController(
    context: Context,
    private val controls: PlaybackControls,
) {
    internal data class PlaybackControls(
        val play: () -> Unit,
        val pause: () -> Unit,
        val next: () -> Unit,
        val previous: () -> Unit,
        val stop: () -> Unit,
        val seekTo: (Long) -> Unit,
    )

    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val artworkExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "NuvioAudioArtwork").apply { isDaemon = true }
    }
    private val artworkGeneration = AtomicInteger(0)
    private val mediaSession = MediaSession(appContext, AUDIO_NOW_PLAYING_TAG).apply {
        setFlags(
            MediaSession.FLAG_HANDLES_MEDIA_BUTTONS or
                MediaSession.FLAG_HANDLES_TRANSPORT_CONTROLS,
        )
        setCallback(
            object : MediaSession.Callback() {
                override fun onPlay() = controls.play()

                override fun onPause() = controls.pause()

                override fun onSkipToNext() = controls.next()

                override fun onSkipToPrevious() = controls.previous()

                override fun onStop() = controls.stop()

                override fun onSeekTo(pos: Long) = controls.seekTo(pos.coerceAtLeast(0L))
            },
            mainHandler,
        )
        buildContentIntent(appContext)?.let(::setSessionActivity)
    }

    private var metadata: AudioNowPlayingMetadata? = null
    private var isPlaying = false
    private var isBuffering = false
    private var positionMs = 0L
    private var durationMs = 0L
    private var playbackSpeed = 1.0f

    private var artworkArt: Bitmap? = null
    private var artworkAlbumArt: Bitmap? = null
    private var artworkDisplayIcon: Bitmap? = null
    private var artworkNotificationIcon: Bitmap? = null
    private var released = false

    private var lastPublishedPositionMs = Long.MIN_VALUE
    private var lastPublishedDurationMs = Long.MIN_VALUE
    private var lastPublishedPlaying: Boolean? = null
    private var lastPublishedBuffering: Boolean? = null
    private var lastPublishedSpeed = Float.NaN

    init {
        createNotificationChannel(appContext)
        AudioNowPlayingActionDispatcher.register(this)
    }

    fun updateTrack(
        track: AudioTrackInfo,
        playing: Boolean,
        buffering: Boolean,
        positionMs: Long,
        durationMs: Long,
        playbackSpeed: Float,
    ) {
        runOnMain {
            if (released) return@runOnMain
            val nextMeta = AudioNowPlayingMetadata(
                trackId = track.id,
                title = track.title.trim().ifEmpty { "Playing audio" },
                subtitle = track.subtitle.trim().takeIf { it.isNotEmpty() },
                artworkUrl = track.artworkUrl?.trim()?.takeIf { it.isNotEmpty() },
            )
            val artworkChanged = metadata?.artworkUrl != nextMeta.artworkUrl
            val trackChanged = metadata?.trackId != nextMeta.trackId ||
                metadata?.title != nextMeta.title ||
                metadata?.subtitle != nextMeta.subtitle
            val durationChanged = this.durationMs != durationMs
            val playingChanged = this.isPlaying != playing
            val bufferingChanged = this.isBuffering != buffering

            metadata = nextMeta
            this.isPlaying = playing
            this.isBuffering = buffering
            this.positionMs = positionMs
            this.durationMs = durationMs
            this.playbackSpeed = playbackSpeed
            mediaSession.isActive = true

            if (artworkChanged) {
                artworkArt = null
                artworkAlbumArt = null
                artworkDisplayIcon = null
                artworkNotificationIcon = null
                loadArtwork(nextMeta.artworkUrl)
            }

            if (trackChanged || durationChanged || artworkChanged) {
                publishMetadata()
            }
            publishPlaybackState(force = trackChanged)
            if (trackChanged || playingChanged || bufferingChanged) {
                publishNotification()
            }
        }
    }

    fun clear() {
        runOnMain {
            if (released) return@runOnMain
            clearInternal()
        }
    }

    fun release() {
        runOnMain {
            if (released) return@runOnMain
            released = true
            clearInternal()
            AudioNowPlayingActionDispatcher.unregister(this)
            mediaSession.release()
            artworkExecutor.shutdownNow()
        }
    }

    internal fun handleAction(action: String?) {
        if (released) return
        when (action) {
            ACTION_AUDIO_PLAY -> controls.play()
            ACTION_AUDIO_PAUSE -> controls.pause()
            ACTION_AUDIO_NEXT -> controls.next()
            ACTION_AUDIO_PREVIOUS -> controls.previous()
            ACTION_AUDIO_STOP -> controls.stop()
        }
    }

    private fun clearInternal() {
        artworkGeneration.incrementAndGet()
        metadata = null
        isPlaying = false
        isBuffering = false
        positionMs = 0L
        durationMs = 0L
        artworkArt = null
        artworkAlbumArt = null
        artworkDisplayIcon = null
        artworkNotificationIcon = null
        resetPublishedPlaybackState()
        runCatching { mediaSession.setMetadata(null) }
        runCatching {
            mediaSession.setPlaybackState(
                PlaybackState.Builder()
                    .setState(PlaybackState.STATE_NONE, 0L, 0f)
                    .build(),
            )
            mediaSession.isActive = false
        }
        hideNotification()
    }

    private fun publishMetadata() {
        val current = metadata ?: return
        val builder = MediaMetadata.Builder()
            .putString(MediaMetadata.METADATA_KEY_TITLE, current.title)
            .putString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE, current.title)

        current.subtitle?.let { subtitle ->
            builder.putString(MediaMetadata.METADATA_KEY_ARTIST, subtitle)
            builder.putString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE, subtitle)
        }
        durationMs.takeIf { it > 0L }?.let { dur ->
            builder.putLong(MediaMetadata.METADATA_KEY_DURATION, dur)
        }

        val base = builder.build()
        val withArtwork = artworkArt?.takeIf { !it.isRecycled }?.let { art ->
            MediaMetadata.Builder(base)
                .putBitmap(MediaMetadata.METADATA_KEY_ART, art)
                .apply {
                    artworkAlbumArt?.takeIf { !it.isRecycled }
                        ?.let { putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, it) }
                    artworkDisplayIcon?.takeIf { !it.isRecycled }
                        ?.let { putBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON, it) }
                }
                .build()
        }

        if (withArtwork == null || runCatching { mediaSession.setMetadata(withArtwork) }.isFailure) {
            runCatching { mediaSession.setMetadata(base) }
        }
    }

    private fun publishPlaybackState(force: Boolean) {
        val positionChanged = lastPublishedPositionMs == Long.MIN_VALUE ||
            abs(positionMs - lastPublishedPositionMs) >= 1_000L
        val durationChanged = lastPublishedDurationMs != durationMs
        val playingChanged = lastPublishedPlaying != isPlaying
        val bufferingChanged = lastPublishedBuffering != isBuffering
        val speedChanged = lastPublishedSpeed.isNaN() || lastPublishedSpeed != playbackSpeed

        if (!force && !positionChanged && !durationChanged && !playingChanged && !bufferingChanged && !speedChanged) {
            return
        }

        val state = when {
            isBuffering && !isPlaying -> PlaybackState.STATE_BUFFERING
            isPlaying -> PlaybackState.STATE_PLAYING
            else -> PlaybackState.STATE_PAUSED
        }
        val effectiveSpeed = if (isPlaying) playbackSpeed.coerceAtLeast(0.1f) else 0f
        val actions = PlaybackState.ACTION_PLAY or
            PlaybackState.ACTION_PAUSE or
            PlaybackState.ACTION_PLAY_PAUSE or
            PlaybackState.ACTION_SKIP_TO_NEXT or
            PlaybackState.ACTION_SKIP_TO_PREVIOUS or
            PlaybackState.ACTION_SEEK_TO or
            PlaybackState.ACTION_STOP

        mediaSession.setPlaybackState(
            PlaybackState.Builder()
                .setActions(actions)
                .setState(
                    state,
                    positionMs.coerceAtLeast(0L),
                    effectiveSpeed,
                    SystemClock.elapsedRealtime(),
                )
                .build(),
        )

        lastPublishedPositionMs = positionMs
        lastPublishedDurationMs = durationMs
        lastPublishedPlaying = isPlaying
        lastPublishedBuffering = isBuffering
        lastPublishedSpeed = playbackSpeed
    }

    private fun publishNotification() {
        val current = metadata ?: return
        val notification = buildNotification(
            context = appContext,
            sessionToken = mediaSession.sessionToken,
            metadata = current,
            isPlaying = isPlaying,
            artwork = artworkNotificationIcon?.takeIf { !it.isRecycled },
        )
        AudioPlaybackService.publish(
            context = appContext,
            notification = notification,
            isPlaying = isPlaying,
            keepForeground = isPlaying || isBuffering,
        )
    }

    private fun hideNotification() {
        AudioPlaybackService.hide(appContext)
    }

    private fun loadArtwork(urlString: String?) {
        val generation = artworkGeneration.incrementAndGet()
        if (urlString.isNullOrBlank()) return

        artworkExecutor.execute {
            val bitmap = runCatching { downloadArtwork(urlString) }
                .onFailure { error -> Log.w(AUDIO_NOW_PLAYING_TAG, "Failed to load audio artwork", error) }
                .getOrNull()

            mainHandler.post {
                if (released || generation != artworkGeneration.get() || metadata?.artworkUrl != urlString) {
                    return@post
                }
                artworkArt = bitmap
                artworkAlbumArt = bitmap?.let(::copyArtwork)
                artworkDisplayIcon = bitmap?.let(::copyArtwork)
                artworkNotificationIcon = bitmap?.let(::copyArtwork)
                publishMetadata()
                publishNotification()
            }
        }
    }

    private fun resetPublishedPlaybackState() {
        lastPublishedPositionMs = Long.MIN_VALUE
        lastPublishedDurationMs = Long.MIN_VALUE
        lastPublishedPlaying = null
        lastPublishedBuffering = null
        lastPublishedSpeed = Float.NaN
    }

    private fun runOnMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            block()
        } else {
            mainHandler.post(block)
        }
    }
}

class AudioNowPlayingActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        AudioNowPlayingActionDispatcher.dispatch(intent.action)
    }
}

private object AudioNowPlayingActionDispatcher {
    @Volatile
    private var controllerRef: WeakReference<AudioNowPlayingController>? = null

    fun register(controller: AudioNowPlayingController) {
        controllerRef = WeakReference(controller)
    }

    fun unregister(controller: AudioNowPlayingController) {
        if (controllerRef?.get() === controller) controllerRef = null
    }

    fun dispatch(action: String?) {
        controllerRef?.get()?.handleAction(action)
    }
}

private fun createNotificationChannel(context: Context) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
    val manager = context.getSystemService(NotificationManager::class.java) ?: return
    val channel = NotificationChannel(
        NOW_PLAYING_CHANNEL_ID,
        "Playback",
        NotificationManager.IMPORTANCE_LOW,
    ).apply {
        description = "Media playback controls"
        setSound(null, null)
        enableVibration(false)
        setShowBadge(false)
        lockscreenVisibility = Notification.VISIBILITY_PUBLIC
    }
    manager.createNotificationChannel(channel)
}

private fun buildNotification(
    context: Context,
    sessionToken: MediaSession.Token,
    metadata: AudioNowPlayingMetadata,
    isPlaying: Boolean,
    artwork: Bitmap?,
): Notification {
    val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        Notification.Builder(context, NOW_PLAYING_CHANNEL_ID)
    } else {
        @Suppress("DEPRECATION")
        Notification.Builder(context)
    }

    val playPauseAction = if (isPlaying) {
        Notification.Action.Builder(
            android.R.drawable.ic_media_pause,
            "Pause",
            buildActionIntent(context, ACTION_AUDIO_PAUSE, 2),
        ).build()
    } else {
        Notification.Action.Builder(
            android.R.drawable.ic_media_play,
            "Play",
            buildActionIntent(context, ACTION_AUDIO_PLAY, 2),
        ).build()
    }

    return builder
        .setSmallIcon(R.drawable.ic_notification_small)
        .setContentTitle(metadata.title)
        .setContentText(metadata.subtitle)
        .setLargeIcon(artwork)
        .setContentIntent(buildContentIntent(context))
        .setDeleteIntent(buildActionIntent(context, ACTION_AUDIO_STOP, 4))
        .setCategory(Notification.CATEGORY_TRANSPORT)
        .setVisibility(Notification.VISIBILITY_PUBLIC)
        .setOnlyAlertOnce(true)
        .setOngoing(isPlaying)
        .setShowWhen(false)
        .addAction(
            Notification.Action.Builder(
                android.R.drawable.ic_media_previous,
                "Previous",
                buildActionIntent(context, ACTION_AUDIO_PREVIOUS, 1),
            ).build(),
        )
        .addAction(playPauseAction)
        .addAction(
            Notification.Action.Builder(
                android.R.drawable.ic_media_next,
                "Next",
                buildActionIntent(context, ACTION_AUDIO_NEXT, 3),
            ).build(),
        )
        .addAction(
            Notification.Action.Builder(
                android.R.drawable.ic_menu_close_clear_cancel,
                "Stop",
                buildActionIntent(context, ACTION_AUDIO_STOP, 4),
            ).build(),
        )
        .setStyle(
            Notification.MediaStyle()
                .setMediaSession(sessionToken)
                .setShowActionsInCompactView(0, 1, 2),
        )
        .build()
}

private fun buildActionIntent(context: Context, action: String, requestCode: Int): PendingIntent =
    PendingIntent.getBroadcast(
        context,
        requestCode,
        Intent(context, AudioNowPlayingActionReceiver::class.java).setAction(action),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

private fun buildContentIntent(context: Context): PendingIntent? {
    val launchIntent = context.packageManager.getLaunchIntentForPackage(context.packageName)
        ?.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        ?.putExtra(EXTRA_OPEN_AUDIO_PLAYER, true)
        ?: return null
    return PendingIntent.getActivity(
        context,
        0,
        launchIntent,
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )
}

private fun downloadArtwork(urlString: String): Bitmap? {
    val request = Request.Builder()
        .url(urlString)
        .header("Accept", "image/*")
        .build()
    return artworkHttpClient.newCall(request).execute().use { response ->
        if (response.code !in 200..299) return null
        val bytes = response.body?.byteStream()?.use { input ->
            val output = ByteArrayOutputStream()
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            var total = 0
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                total += read
                if (total > MAX_ARTWORK_DOWNLOAD_BYTES) return null
                output.write(buffer, 0, read)
            }
            output.toByteArray()
        } ?: return null
        decodeSampledBitmap(bytes, MAX_ARTWORK_EDGE_PX)
    }
}

private val artworkHttpClient by lazy {
    SharedOkHttpClient.base.newBuilder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()
}

private fun copyArtwork(bitmap: Bitmap): Bitmap? =
    if (bitmap.isRecycled) null else runCatching { bitmap.copy(bitmap.config ?: Bitmap.Config.ARGB_8888, false) }.getOrNull()

private fun decodeSampledBitmap(bytes: ByteArray, maxEdgePx: Int): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

    var sampleSize = 1
    while (bounds.outWidth / sampleSize > maxEdgePx || bounds.outHeight / sampleSize > maxEdgePx) {
        sampleSize *= 2
    }

    val options = BitmapFactory.Options().apply {
        inSampleSize = sampleSize
        inPreferredConfig = Bitmap.Config.ARGB_8888
    }
    return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
}
