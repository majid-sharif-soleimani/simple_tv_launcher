package se.majid.tvlauncher

import android.app.Activity
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.ui.PlayerView

/**
 * Full-screen IPTV player. Reads the channel row from [Store] and starts at
 * the index passed in the intent, so channel up/down follows the row order.
 * Up/right and Channel + go to the next channel, down/left and Channel -
 * to the previous one, wrapping around at both ends. Typing a number on
 * the remote jumps to that channel in the row (1 = first), waiting briefly
 * for more digits so 11 can be typed. Back returns to the launcher,
 * OK pauses/resumes (or confirms a typed number).
 */
class PlayerActivity : Activity() {

    private lateinit var store: Store
    private lateinit var playerView: PlayerView
    private lateinit var overlay: TextView
    private lateinit var spinner: ProgressBar
    private var player: ExoPlayer? = null
    private var channels: List<Channel> = emptyList()
    private var index: Int = 0

    private val handler = Handler(Looper.getMainLooper())
    private val hideOverlay = Runnable { overlay.visibility = View.GONE }

    /** Digits typed on the remote, waiting to see if more follow (e.g. 11). */
    private var digitBuffer = ""
    private val commitDigits = Runnable { commitDigitEntry() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        store = Store(this)
        channels = store.channels
        index = intent.getIntExtra(EXTRA_INDEX, 0).coerceIn(0, maxOf(0, channels.size - 1))

        val root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        playerView = PlayerView(this).apply {
            useController = false
            setShutterBackgroundColor(Color.BLACK)
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }
        overlay = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 24f
            setShadowLayer(6f, 0f, 2f, Color.BLACK)
            setPadding(dp(40), dp(28), dp(40), dp(28))
            visibility = View.GONE
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP
            )
        }
        spinner = ProgressBar(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER
            )
        }
        root.addView(playerView)
        root.addView(spinner)
        root.addView(overlay)
        setContentView(root)
        hideSystemBars()

        if (channels.isEmpty()) {
            finish()
            return
        }
        initPlayer()
        play(index)
    }

    override fun onPause() {
        super.onPause()
        player?.pause()
    }

    override fun onResume() {
        super.onResume()
        hideSystemBars()
        if (player != null && channels.isNotEmpty()) player?.play()
    }

    override fun onDestroy() {
        handler.removeCallbacks(hideOverlay)
        handler.removeCallbacks(commitDigits)
        playerView.player = null
        player?.release()
        player = null
        super.onDestroy()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN) {
            digitFor(event.keyCode)?.let { digit ->
                onDigit(digit); return true
            }
            when (event.keyCode) {
                KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_RIGHT,
                KeyEvent.KEYCODE_CHANNEL_UP, KeyEvent.KEYCODE_MEDIA_NEXT -> {
                    switchTo(index + 1); return true
                }
                KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_LEFT,
                KeyEvent.KEYCODE_CHANNEL_DOWN, KeyEvent.KEYCODE_MEDIA_PREVIOUS -> {
                    switchTo(index - 1); return true
                }
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER,
                KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> {
                    if (digitBuffer.isNotEmpty()) commitDigitEntry() else togglePause()
                    return true
                }
                KeyEvent.KEYCODE_MEDIA_PLAY -> {
                    player?.play(); showOverlay(currentName()); return true
                }
                KeyEvent.KEYCODE_MEDIA_PAUSE -> {
                    player?.pause(); showOverlay(currentName() + "  ⏸", sticky = true); return true
                }
                KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE -> {
                    if (digitBuffer.isNotEmpty()) cancelDigitEntry() else finish()
                    return true
                }
            }
        }
        return super.dispatchKeyEvent(event)
    }

    // ---------------------------------------------------------------- player

    private fun initPlayer() {
        // Prefer normal Swedish audio over SVT's spoken-subtitles rendition.
        val trackSelector = DefaultTrackSelector(this).apply {
            setParameters(
                buildUponParameters()
                    .setPreferredAudioLanguage("sv")
                    .setPreferredTextLanguage("sv")
            )
        }
        val exo = ExoPlayer.Builder(this).setTrackSelector(trackSelector).build()
        exo.addListener(object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                spinner.visibility = View.GONE
                showOverlay(
                    getString(R.string.channel_failed, currentName()),
                    sticky = true
                )
            }

            override fun onPlaybackStateChanged(state: Int) {
                spinner.visibility =
                    if (state == Player.STATE_BUFFERING) View.VISIBLE else View.GONE
                if (state == Player.STATE_READY) {
                    // Keep a sticky error/pause overlay; otherwise fade the name out.
                    if (player?.playWhenReady == true) scheduleHide()
                }
            }
        })
        player = exo
        playerView.player = exo
    }

    private fun play(i: Int) {
        val channel = channels.getOrNull(i) ?: return
        index = i
        store.lastSelection = "iptv:${channel.url}"
        spinner.visibility = View.VISIBLE
        showOverlay(displayName())

        val httpFactory = DefaultHttpDataSource.Factory()
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(10_000)
            .setReadTimeoutMs(20_000)
        if (channel.userAgent.isNotBlank()) httpFactory.setUserAgent(channel.userAgent)
        if (channel.referrer.isNotBlank()) {
            httpFactory.setDefaultRequestProperties(mapOf("Referer" to channel.referrer))
        }
        val mediaItem = MediaItem.Builder()
            .setUri(channel.url)
            .setMimeType(mimeTypeFor(channel.url))
            .build()
        val source = DefaultMediaSourceFactory(httpFactory).createMediaSource(mediaItem)
        player?.apply {
            setMediaSource(source)
            prepare()
            playWhenReady = true
        }
    }

    private fun switchTo(i: Int) {
        if (channels.isEmpty()) return
        digitBuffer = ""
        handler.removeCallbacks(commitDigits)
        play((i % channels.size + channels.size) % channels.size)
    }

    private fun togglePause() {
        val p = player ?: return
        if (p.isPlaying) {
            p.pause()
            showOverlay(currentName() + "  ⏸", sticky = true)
        } else {
            p.play()
            showOverlay(currentName())
        }
    }

    private fun currentName(): String = channels.getOrNull(index)?.name ?: ""

    /** "3 · IRIB 3" — the number is the one typed on the remote. */
    private fun displayName(): String = "${index + 1} · ${currentName()}"

    // ------------------------------------------------------------- digits

    private fun digitFor(keyCode: Int): Int? = when (keyCode) {
        in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9 -> keyCode - KeyEvent.KEYCODE_0
        in KeyEvent.KEYCODE_NUMPAD_0..KeyEvent.KEYCODE_NUMPAD_9 ->
            keyCode - KeyEvent.KEYCODE_NUMPAD_0
        else -> null
    }

    private fun onDigit(digit: Int) {
        if (digitBuffer.length >= 4) return
        digitBuffer += digit
        showOverlay(digitBuffer, sticky = true)
        handler.removeCallbacks(commitDigits)
        val value = digitBuffer.toInt()
        // Jump at once when no longer number can still be valid
        // (e.g. 2 with 15 channels, or 11); otherwise wait for more digits.
        if (value * 10 > channels.size) {
            commitDigitEntry()
        } else {
            handler.postDelayed(commitDigits, DIGIT_WAIT_MS)
        }
    }

    private fun commitDigitEntry() {
        handler.removeCallbacks(commitDigits)
        val value = digitBuffer.toIntOrNull()
        digitBuffer = ""
        if (value != null && value in 1..channels.size) {
            switchTo(value - 1)
        } else if (value != null) {
            showOverlay(getString(R.string.channel_not_found, value))
        }
    }

    private fun cancelDigitEntry() {
        handler.removeCallbacks(commitDigits)
        digitBuffer = ""
        showOverlay(displayName())
    }

    /**
     * Most IPTV streams are HLS, including URLs without a file extension,
     * so only clearly progressive/DASH URLs get their own type.
     */
    private fun mimeTypeFor(url: String): String? {
        val path = url.substringBefore('?').lowercase()
        return when {
            path.endsWith(".mpd") -> MimeTypes.APPLICATION_MPD
            path.endsWith(".mp4") || path.endsWith(".mkv") || path.endsWith(".webm") ||
                path.endsWith(".ts") || path.endsWith(".mov") -> null
            else -> MimeTypes.APPLICATION_M3U8
        }
    }

    // ---------------------------------------------------------------- overlay

    private fun showOverlay(text: String, sticky: Boolean = false) {
        overlay.text = text
        overlay.visibility = View.VISIBLE
        handler.removeCallbacks(hideOverlay)
        if (!sticky) scheduleHide()
    }

    private fun scheduleHide() {
        handler.removeCallbacks(hideOverlay)
        handler.postDelayed(hideOverlay, 3_000)
    }

    @Suppress("DEPRECATION")
    private fun hideSystemBars() {
        window.decorView.systemUiVisibility =
            View.SYSTEM_UI_FLAG_FULLSCREEN or
                View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or
                View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    companion object {
        const val EXTRA_INDEX = "index"
        private const val DIGIT_WAIT_MS = 1_500L
    }
}
