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
 * alive in the background and provides lock-screen / notification media controls.
 */
class MediaPlaybackService : Service() {

    private lateinit var mediaSession: MediaSessionCompat
    private var currentTitle: String = "VibeTube"
    private var currentChannel: String = "YouTube"
    private var isPlaying: Boolean = false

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
            })
            isActive = true
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_TOGGLE_PLAY -> {
                sendControlBroadcast(if (isPlaying) ACTION_PAUSE else ACTION_PLAY)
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
                currentTitle = intent.getStringExtra(EXTRA_TITLE) ?: currentTitle
                currentChannel = intent.getStringExtra(EXTRA_CHANNEL) ?: currentChannel
                isPlaying = intent.getBooleanExtra(EXTRA_IS_PLAYING, false)
                updateSessionAndNotification()
            }
        }
        return START_STICKY
    }

    private fun updateSessionAndNotification() {
        val state = if (isPlaying) PlaybackStateCompat.STATE_PLAYING else PlaybackStateCompat.STATE_PAUSED
        val actions = PlaybackStateCompat.ACTION_PLAY or
            PlaybackStateCompat.ACTION_PAUSE or
            PlaybackStateCompat.ACTION_PLAY_PAUSE or
            PlaybackStateCompat.ACTION_REWIND or
            PlaybackStateCompat.ACTION_FAST_FORWARD

        mediaSession.setPlaybackState(
            PlaybackStateCompat.Builder()
                .setActions(actions)
                .setState(state, PlaybackStateCompat.PLAYBACK_POSITION_UNKNOWN, 1.0f)
                .build()
        )
        mediaSession.setMetadata(
            MediaMetadataCompat.Builder()
                .putString(MediaMetadataCompat.METADATA_KEY_TITLE, currentTitle)
                .putString(MediaMetadataCompat.METADATA_KEY_ARTIST, currentChannel)
                .build()
        )

        val notification = buildNotification()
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

        val playPauseIcon = if (isPlaying) R.drawable.ic_pause else R.drawable.ic_play
        val playPauseLabel = if (isPlaying) getString(R.string.action_pause) else getString(R.string.action_play)

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_pip)
            .setContentTitle(currentTitle)
            .setContentText(currentChannel)
            .setContentIntent(contentPending)
            .setOngoing(isPlaying)
            .setOnlyAlertOnce(true)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .addAction(R.drawable.ic_rewind_10, getString(R.string.action_rewind), rewindPending)
            .addAction(playPauseIcon, playPauseLabel, togglePending)
            .addAction(R.drawable.ic_forward_10, getString(R.string.action_forward), forwardPending)
            .setStyle(
                MediaStyle()
                    .setMediaSession(mediaSession.sessionToken)
                    .setShowActionsInCompactView(0, 1, 2)
            )
            .build()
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

        const val ACTION_UPDATE_STATE = "com.vibecode.vibetube.UPDATE_STATE"
        const val ACTION_STOP = "com.vibecode.vibetube.STOP"
        const val ACTION_TOGGLE_PLAY = "com.vibecode.vibetube.TOGGLE_PLAY"
        const val ACTION_PLAY = "com.vibecode.vibetube.PLAY"
        const val ACTION_PAUSE = "com.vibecode.vibetube.PAUSE"
        const val ACTION_REWIND = "com.vibecode.vibetube.REWIND"
        const val ACTION_FORWARD = "com.vibecode.vibetube.FORWARD"

        const val EXTRA_TITLE = "title"
        const val EXTRA_CHANNEL = "channel"
        const val EXTRA_IS_PLAYING = "is_playing"
    }
}
