package com.vibecode.vibetube.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.support.v4.media.MediaMetadataCompat
import android.support.v4.media.session.MediaSessionCompat
import android.support.v4.media.session.PlaybackStateCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.media.app.NotificationCompat.MediaStyle
import com.vibecode.vibetube.MainActivity
import com.vibecode.vibetube.R

/**
 * Lightweight Android 14 (mediaPlayback) Foreground Service that keeps audio playback
 * alive in the background and renders full Android 14 Media Controls (Rewind -10s,
 * Play/Pause, Forward +10s, and live interactive Seekbar) in Notification Shade & Lock Screen.
 */
class MediaPlaybackService : Service() {

    private lateinit var mediaSession: MediaSessionCompat
    private var currentTitle: String = "VibeTube"
    private var currentChannel: String = "YouTube"
    private var isPlaying: Boolean = false
    private var positionMs: Long = 0L
    private var durationMs: Long = 0L
    private var isForegroundStarted: Boolean = false

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        mediaSession = MediaSessionCompat(this, "VibeTubeSession").apply {
            setCallback(object : MediaSessionCompat.Callback() {
                override fun onPlay() {
                    sendControlBroadcast(ACTION_PLAY)
                }

                override fun onPause() {
                    sendControlBroadcast(ACTION_PAUSE)
                }

                override fun onRewind() {
                    sendControlBroadcast(ACTION_REWIND)
                }

                override fun onFastForward() {
                    sendControlBroadcast(ACTION_FORWARD)
                }

                override fun onSkipToPrevious() {
                    sendControlBroadcast(ACTION_REWIND)
                }

                override fun onSkipToNext() {
                    sendControlBroadcast(ACTION_FORWARD)
                }

                override fun onSeekTo(pos: Long) {
                    sendSeekBroadcast(pos)
                }

                override fun onCustomAction(action: String?, extras: android.os.Bundle?) {
                    when (action) {
                        ACTION_REWIND -> sendControlBroadcast(ACTION_REWIND)
                        ACTION_FORWARD -> sendControlBroadcast(ACTION_FORWARD)
                        ACTION_CLOSE_APP -> closeBackgroundApp()
                    }
                }
            })
            isActive = true
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                isForegroundStarted = false
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_CLOSE_APP -> {
                closeBackgroundApp()
                return START_NOT_STICKY
            }
            ACTION_TOGGLE_PLAY -> {
                sendControlBroadcast(if (isPlaying) ACTION_PAUSE else ACTION_PLAY)
                return START_STICKY
            }
            ACTION_PLAY -> {
                sendControlBroadcast(ACTION_PLAY)
                return START_STICKY
            }
            ACTION_PAUSE -> {
                sendControlBroadcast(ACTION_PAUSE)
                return START_STICKY
            }
            ACTION_REWIND -> {
                sendControlBroadcast(ACTION_REWIND)
                return START_STICKY
            }
            ACTION_FORWARD -> {
                sendControlBroadcast(ACTION_FORWARD)
                return START_STICKY
            }
            ACTION_UPDATE_STATE -> {
                currentTitle = intent.getStringExtra(EXTRA_TITLE)?.takeIf { it.isNotBlank() } ?: currentTitle
                currentChannel = intent.getStringExtra(EXTRA_CHANNEL)?.takeIf { it.isNotBlank() } ?: currentChannel
                isPlaying = intent.getBooleanExtra(EXTRA_IS_PLAYING, isPlaying)
                val pos = intent.getLongExtra(EXTRA_POSITION_MS, -1L)
                val dur = intent.getLongExtra(EXTRA_DURATION_MS, -1L)
                if (pos >= 0L) positionMs = pos
                if (dur >= 0L) durationMs = dur
                updateSessionAndNotification()
            }
        }
        return START_STICKY
    }

    private fun updateSessionAndNotification() {
        val state = if (isPlaying) PlaybackStateCompat.STATE_PLAYING else PlaybackStateCompat.STATE_PAUSED
        val speed = if (isPlaying) 1.0f else 0.0f
        val actions = PlaybackStateCompat.ACTION_PLAY or
            PlaybackStateCompat.ACTION_PAUSE or
            PlaybackStateCompat.ACTION_PLAY_PAUSE or
            PlaybackStateCompat.ACTION_SKIP_TO_PREVIOUS or
            PlaybackStateCompat.ACTION_SKIP_TO_NEXT or
            PlaybackStateCompat.ACTION_REWIND or
            PlaybackStateCompat.ACTION_FAST_FORWARD or
            PlaybackStateCompat.ACTION_SEEK_TO

        val stateBuilder = PlaybackStateCompat.Builder()
            .setActions(actions)
            .setState(state, positionMs, speed)
            .addCustomAction(
                PlaybackStateCompat.CustomAction.Builder(
                    ACTION_CLOSE_APP,
                    getString(R.string.action_stop_bg),
                    R.drawable.ic_close
                ).build()
            )
            .addCustomAction(
                PlaybackStateCompat.CustomAction.Builder(
                    ACTION_FORWARD,
                    getString(R.string.action_forward),
                    R.drawable.ic_forward_10
                ).build()
            )

        mediaSession.setPlaybackState(stateBuilder.build())

        val metaBuilder = MediaMetadataCompat.Builder()
            .putString(MediaMetadataCompat.METADATA_KEY_TITLE, currentTitle)
            .putString(MediaMetadataCompat.METADATA_KEY_ARTIST, currentChannel)
        if (durationMs > 0L) {
            metaBuilder.putLong(MediaMetadataCompat.METADATA_KEY_DURATION, durationMs)
        }
        mediaSession.setMetadata(metaBuilder.build())

        val notification = buildNotification()
        if (!isForegroundStarted || isPlaying) {
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    ServiceCompat.startForeground(
                        this,
                        NOTIFICATION_ID,
                        notification,
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
                    )
                } else {
                    startForeground(NOTIFICATION_ID, notification)
                }
                isForegroundStarted = true
            } catch (_: Exception) {
                val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                nm.notify(NOTIFICATION_ID, notification)
            }
        } else {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.notify(NOTIFICATION_ID, notification)
        }
    }

    private fun buildNotification(): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val contentPending = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val rewindPending = serviceActionPendingIntent(ACTION_REWIND, 1)
        val togglePending = serviceActionPendingIntent(ACTION_TOGGLE_PLAY, 2)
        val forwardPending = serviceActionPendingIntent(ACTION_FORWARD, 3)
        val closePending = serviceActionPendingIntent(ACTION_CLOSE_APP, 4)

        val playPauseIcon = if (isPlaying) R.drawable.ic_pause else R.drawable.ic_play
        val playPauseLabel = if (isPlaying) getString(R.string.action_pause) else getString(R.string.action_play)

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_pip)
            .setContentTitle(currentTitle)
            .setContentText(currentChannel)
            .setContentIntent(contentPending)
            .setDeleteIntent(closePending)
            .setOngoing(isPlaying)
            .setOnlyAlertOnce(true)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .addAction(R.drawable.ic_rewind_10, getString(R.string.action_rewind), rewindPending)
            .addAction(playPauseIcon, playPauseLabel, togglePending)
            .addAction(R.drawable.ic_forward_10, getString(R.string.action_forward), forwardPending)
            .addAction(R.drawable.ic_close, getString(R.string.action_stop_bg), closePending)
            .setStyle(
                MediaStyle()
                    .setMediaSession(mediaSession.sessionToken)
                    .setShowActionsInCompactView(0, 1, 3)
                    .setShowCancelButton(true)
                    .setCancelButtonIntent(closePending)
            )
            .build()
    }

    private fun closeBackgroundApp() {
        sendControlBroadcast(ACTION_CLOSE_APP)
        isForegroundStarted = false
        mediaSession.isActive = false
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun serviceActionPendingIntent(action: String, reqCode: Int): PendingIntent {
        val intent = Intent(this, MediaPlaybackService::class.java).apply {
            this.action = action
        }
        return PendingIntent.getService(
            this,
            reqCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun sendControlBroadcast(controlAction: String) {
        val intent = Intent(BROADCAST_MEDIA_CONTROL).apply {
            setPackage(packageName)
            putExtra(EXTRA_CONTROL_ACTION, controlAction)
        }
        sendBroadcast(intent)
    }

    private fun sendSeekBroadcast(positionMs: Long) {
        val intent = Intent(BROADCAST_MEDIA_CONTROL).apply {
            setPackage(packageName)
            putExtra(EXTRA_CONTROL_ACTION, ACTION_SEEK_TO)
            putExtra(EXTRA_SEEK_POS_MS, positionMs)
        }
        sendBroadcast(intent)
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.notification_channel_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = getString(R.string.notification_channel_desc)
                setShowBadge(false)
            }
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.createNotificationChannel(channel)
        }
    }

    override fun onDestroy() {
        isForegroundStarted = false
        mediaSession.isActive = false
        mediaSession.release()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val CHANNEL_ID = "vibetube_playback_channel"
        const val NOTIFICATION_ID = 1001

        const val BROADCAST_MEDIA_CONTROL = "com.vibecode.vibetube.MEDIA_CONTROL"
        const val EXTRA_CONTROL_ACTION = "control_action"
        const val EXTRA_SEEK_POS_MS = "seek_pos_ms"

        const val ACTION_UPDATE_STATE = "com.vibecode.vibetube.UPDATE_STATE"
        const val ACTION_STOP = "com.vibecode.vibetube.STOP"
        const val ACTION_CLOSE_APP = "com.vibecode.vibetube.CLOSE_APP"
        const val ACTION_TOGGLE_PLAY = "com.vibecode.vibetube.TOGGLE_PLAY"
        const val ACTION_PLAY = "com.vibecode.vibetube.PLAY"
        const val ACTION_PAUSE = "com.vibecode.vibetube.PAUSE"
        const val ACTION_REWIND = "com.vibecode.vibetube.REWIND"
        const val ACTION_FORWARD = "com.vibecode.vibetube.FORWARD"
        const val ACTION_SEEK_TO = "com.vibecode.vibetube.SEEK_TO"

        const val EXTRA_TITLE = "title"
        const val EXTRA_CHANNEL = "channel"
        const val EXTRA_IS_PLAYING = "is_playing"
        const val EXTRA_POSITION_MS = "position_ms"
        const val EXTRA_DURATION_MS = "duration_ms"
    }
}
