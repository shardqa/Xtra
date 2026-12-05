package com.github.andreyasadchy.xtra.kick

import android.Manifest
import android.content.ComponentName
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.ProgressBar
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import androidx.media3.ui.PlayerView
import com.github.andreyasadchy.xtra.R
import com.github.andreyasadchy.xtra.XtraApp
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import retrofit2.HttpException

class KickPlayerActivity : AppCompatActivity() {
    private lateinit var playerView: PlayerView
    private lateinit var progress: ProgressBar
    private lateinit var message: TextView
    private lateinit var retry: Button
    private var controllerFuture: ListenableFuture<MediaController>? = null
    private var controller: MediaController? = null
    private var loadJob: Job? = null
    private var slug: String? = null
    private val notificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }
    private val listener = object : Player.Listener {
        override fun onPlaybackStateChanged(playbackState: Int) {
            when (playbackState) {
                Player.STATE_BUFFERING -> showLoading()
                Player.STATE_READY -> showPlaying()
                Player.STATE_ENDED -> showMessage(R.string.kick_player_ended, true)
            }
        }
        override fun onPlayerError(error: PlaybackException) {
            showMessage(R.string.kick_player_playback_error, true)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_kick_player)
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        findViewById<View>(R.id.kick_back).setOnClickListener { finish() }
        playerView = findViewById(R.id.kick_player_view)
        progress = findViewById(R.id.kick_progress)
        message = findViewById(R.id.kick_message)
        retry = findViewById(R.id.kick_retry)
        slug = intent.getStringExtra("slug")?.trim()?.takeIf { it.isNotEmpty() }
        retry.setOnClickListener { loadStream() }
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (slug == null) {
            showMessage(R.string.kick_player_invalid_channel, false)
            return
        }
        val future = MediaController.Builder(this, SessionToken(this, ComponentName(this, KickPlaybackService::class.java))).buildAsync()
        controllerFuture = future
        future.addListener({
            if (isDestroyed) return@addListener
            try {
                val connected = future.get()
                controller = connected
                playerView.player = connected
                connected.addListener(listener)
                if (connected.currentMediaItem?.mediaId == slug && connected.playbackState != Player.STATE_IDLE) {
                    if (connected.playbackState == Player.STATE_READY) showPlaying() else showLoading()
                } else loadStream()
            } catch (e: Exception) {
                showMessage(R.string.kick_player_load_error, true)
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun loadStream() {
        val channel = slug ?: return
        val player = controller ?: return
        loadJob?.cancel()
        showLoading()
        loadJob = lifecycleScope.launch {
            try {
                val stream = withContext(Dispatchers.IO) {
                    (application as XtraApp).xtraModule.kickRepository.getChannelStream(channel)
                }
                val url = stream?.playbackUrl?.trim()
                when {
                    stream == null || !stream.isLive -> showMessage(R.string.kick_player_offline, true)
                    url.isNullOrEmpty() -> showMessage(R.string.kick_player_no_url, true)
                    else -> {
                        val metadata = MediaMetadata.Builder()
                            .setTitle(stream.title.ifBlank { stream.channelName })
                            .setArtist(stream.channelName)
                            .setArtworkUri(stream.thumbnailUrl?.takeIf { it.isNotBlank() }?.let(Uri::parse))
                            .build()
                        val item = MediaItem.Builder().setMediaId(channel).setUri(url)
                            .setMimeType(MimeTypes.APPLICATION_M3U8).setMediaMetadata(metadata).build()
                        player.setMediaItem(item)
                        player.prepare()
                        player.play()
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: HttpException) {
                showMessage(if (e.code() == 404) R.string.kick_channel_not_found else R.string.kick_player_load_error, true)
            } catch (e: Exception) {
                showMessage(R.string.kick_player_load_error, true)
            }
        }
    }

    override fun onDestroy() {
        loadJob?.cancel()
        playerView.player = null
        controller?.removeListener(listener)
        controllerFuture?.let(MediaController::releaseFuture)
        controller = null
        super.onDestroy()
    }

    private fun showLoading() {
        progress.visibility = View.VISIBLE
        message.visibility = View.GONE
        retry.visibility = View.GONE
    }

    private fun showPlaying() {
        progress.visibility = View.GONE
        message.visibility = View.GONE
        retry.visibility = View.GONE
    }

    private fun showMessage(text: Int, canRetry: Boolean) {
        progress.visibility = View.GONE
        message.setText(text)
        message.visibility = View.VISIBLE
        retry.visibility = if (canRetry) View.VISIBLE else View.GONE
    }
}
