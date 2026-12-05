package com.github.andreyasadchy.xtra.kick

import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.ProgressBar
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import com.github.andreyasadchy.xtra.R
import com.github.andreyasadchy.xtra.XtraApp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import retrofit2.HttpException

/** A self-contained player; it does not use the Twitch playback service. */
class KickPlayerActivity : AppCompatActivity() {
    private lateinit var playerView: PlayerView
    private lateinit var progress: ProgressBar
    private lateinit var message: TextView
    private lateinit var retry: Button
    private var player: ExoPlayer? = null
    private var loadJob: Job? = null
    private var slug: String? = null
    private var started = false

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
    }

    override fun onStart() {
        super.onStart()
        started = true
        if (slug == null) showMessage(R.string.kick_player_invalid_channel, false)
        else loadStream()
    }

    override fun onStop() {
        started = false
        loadJob?.cancel()
        loadJob = null
        releasePlayer()
        super.onStop()
    }

    private fun loadStream() {
        val channel = slug ?: return
        loadJob?.cancel()
        releasePlayer()
        showLoading()
        loadJob = lifecycleScope.launch {
            try {
                val stream = withContext(Dispatchers.IO) {
                    (application as XtraApp).xtraModule.kickRepository.getChannelStream(channel)
                }
                if (!started) return@launch
                val url = stream?.playbackUrl?.trim()
                when {
                    stream == null || !stream.isLive -> showMessage(R.string.kick_player_offline, true)
                    url.isNullOrEmpty() -> showMessage(R.string.kick_player_no_url, true)
                    else -> startPlayer(url)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: HttpException) {
                if (started) showMessage(if (e.code() == 404) R.string.kick_channel_not_found else R.string.kick_player_load_error, true)
            } catch (e: Exception) {
                if (started) showMessage(R.string.kick_player_load_error, true)
            }
        }
    }

    private fun startPlayer(url: String) {
        val exoPlayer = ExoPlayer.Builder(this).build()
        player = exoPlayer
        playerView.player = exoPlayer
        exoPlayer.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                if (player !== exoPlayer) return
                when (playbackState) {
                    Player.STATE_BUFFERING -> showLoading()
                    Player.STATE_READY -> showPlaying()
                    Player.STATE_ENDED -> showMessage(R.string.kick_player_ended, true)
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                if (player === exoPlayer) showMessage(R.string.kick_player_playback_error, true)
            }
        })
        val item = MediaItem.Builder().setUri(url).setMimeType(MimeTypes.APPLICATION_M3U8).build()
        exoPlayer.setMediaItem(item)
        exoPlayer.prepare()
        exoPlayer.playWhenReady = true
    }

    private fun releasePlayer() {
        playerView.player = null
        val oldPlayer = player
        player = null
        oldPlayer?.release()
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
