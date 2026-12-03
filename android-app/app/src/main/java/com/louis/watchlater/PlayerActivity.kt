package com.louis.watchlater

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat

class PlayerActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_GROUP_ID = "group_id"
        const val EXTRA_START_INDEX = "start_index"
        const val EXTRA_SPEED = "speed"
        const val EXTRA_BG_MODE = "bg_mode"
    }

    private lateinit var webView: BackgroundWebView
    private lateinit var titleText: TextView
    private lateinit var countText: TextView
    private lateinit var speedBtn: Button

    private var queue: List<VideoItem> = emptyList()
    private var currentIndex: Int = 0
    private var speed: Float = 1.0f
    private var bgMode: Boolean = true

    private val controlReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                PlaybackService.ACTION_NEXT -> playAt(currentIndex + 1)
                PlaybackService.ACTION_PREV -> playAt(currentIndex - 1)
                PlaybackService.ACTION_STOP -> finish()
            }
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val groupId = intent.getStringExtra(EXTRA_GROUP_ID) ?: "all"
        currentIndex = intent.getIntExtra(EXTRA_START_INDEX, 0)
        speed = intent.getFloatExtra(EXTRA_SPEED, 1.0f)
        bgMode = intent.getBooleanExtra(EXTRA_BG_MODE, true)

        val state = CloudSyncRepository.loadLocalState(this)
        queue = if (groupId == "all" || groupId == "grp_default") {
            state.playlist
        } else {
            state.groupItems[groupId] ?: emptyList()
        }

        if (queue.isEmpty()) {
            Toast.makeText(this, "此群組目前沒有影片", Toast.LENGTH_SHORT).show()
            finish()
            return
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#0F172A"))
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }

        // 頂部控制列
        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.parseColor("#1E293B"))
            setPadding(24, 20, 24, 20)
        }

        countText = TextView(this).apply {
            setTextColor(Color.parseColor("#38BDF8"))
            textSize = 13f
            setPadding(0, 0, 16, 0)
        }

        titleText = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 14f
            maxLines = 1
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }

        speedBtn = Button(this).apply {
            text = "${speed}x"
            textSize = 12f
            setOnClickListener {
                speed = when (speed) {
                    1.0f -> 1.25f
                    1.25f -> 1.5f
                    1.5f -> 2.0f
                    2.0f -> 2.5f
                    else -> 1.0f
                }
                text = "${speed}x"
                injectPlayerController()
            }
        }

        val btnPrev = Button(this).apply {
            text = "⏮"
            setOnClickListener { playAt(currentIndex - 1) }
        }
        val btnNext = Button(this).apply {
            text = "⏭"
            setOnClickListener { playAt(currentIndex + 1) }
        }
        val btnClose = Button(this).apply {
            text = "⏹"
            setOnClickListener {
                stopService(Intent(this@PlayerActivity, PlaybackService::class.java))
                finish()
            }
        }

        topBar.addView(countText)
        topBar.addView(titleText)
        topBar.addView(speedBtn)
        topBar.addView(btnPrev)
        topBar.addView(btnNext)
        topBar.addView(btnClose)

        webView = BackgroundWebView(this).apply {
            keepPlayingInBackground = bgMode
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.mediaPlaybackRequiresUserGesture = false
            settings.mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
            settings.userAgentString =
                "Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"
            addJavascriptInterface(PlayerJsBridge(), "AndroidPlayerBridge")
            webChromeClient = WebChromeClient()
            webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView?, url: String?) {
                    super.onPageFinished(view, url)
                    injectPlayerController()
                }
            }
        }

        root.addView(topBar)
        root.addView(webView)
        setContentView(root)

        val filter = IntentFilter().apply {
            addAction(PlaybackService.ACTION_NEXT)
            addAction(PlaybackService.ACTION_PREV)
            addAction(PlaybackService.ACTION_STOP)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(controlReceiver, filter, RECEIVER_NOT_EXPORTED)
        } else {
            registerReceiver(controlReceiver, filter)
        }

        playAt(currentIndex)
    }

    private fun playAt(index: Int) {
        if (queue.isEmpty()) return
        currentIndex = ((index % queue.size) + queue.size) % queue.size
        val item = queue[currentIndex]

        countText.text = "${currentIndex + 1}/${queue.size}"
        titleText.text = item.title

        val svcIntent = Intent(this, PlaybackService::class.java).apply {
            putExtra(PlaybackService.EXTRA_TITLE, item.title)
            putExtra(PlaybackService.EXTRA_SUBTITLE, "第 ${currentIndex + 1} / ${queue.size} 部 (${speed}x)")
        }
        ContextCompat.startForegroundService(this, svcIntent)

        val targetUrl = if (item.platform == "youtube" && item.videoId.isNotEmpty()) {
            "https://m.youtube.com/watch?v=${item.videoId}"
        } else {
            item.url
        }
        webView.loadUrl(targetUrl)
    }

    private fun injectPlayerController() {
        val js = """
            (function() {
              if (window.__wlWatcher) clearInterval(window.__wlWatcher);
              var endedTriggered = false;
              window.__wlWatcher = setInterval(function() {
                var skip = document.querySelector('.ytp-skip-ad-button, .ytp-ad-skip-button, .ytp-ad-skip-button-modern');
                if (skip) skip.click();
                var v = document.querySelector('video');
                if (!v) return;
                var mp = document.getElementById('movie_player');
                if (mp && mp.classList.contains('ad-showing')) {
                  v.muted = true;
                  if (isFinite(v.duration) && v.duration > 0 && v.currentTime < v.duration - 0.4) {
                    v.currentTime = v.duration - 0.1;
                  }
                  return;
                }
                if (v.muted) v.muted = false;
                if (Math.abs(v.playbackRate - $speed) > 0.05) v.playbackRate = $speed;
                if (v.paused && !v.ended && v.currentTime < 1) {
                  v.play().catch(function(){});
                }
                if (!v.dataset.wlBound) {
                  v.dataset.wlBound = '1';
                  v.addEventListener('ended', function() {
                    if (endedTriggered) return;
                    endedTriggered = true;
                    AndroidPlayerBridge.onVideoEnded();
                  });
                }
              }, 500);
            })();
        """.trimIndent()
        webView.post { webView.evaluateJavascript(js, null) }
    }

    inner class PlayerJsBridge {
        @JavascriptInterface
        fun onVideoEnded() {
            runOnUiThread {
                playAt(currentIndex + 1)
            }
        }
    }

    override fun onDestroy() {
        try {
            unregisterReceiver(controlReceiver)
        } catch (_: Exception) {}
        webView.destroy()
        stopService(Intent(this, PlaybackService::class.java))
        super.onDestroy()
    }
}
