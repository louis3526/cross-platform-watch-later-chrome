package com.louis.watchlater

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {

    private lateinit var etSyncCode: EditText
    private lateinit var spGroup: Spinner
    private lateinit var spSpeed: Spinner
    private lateinit var chkBgPlay: CheckBox
    private lateinit var tvStatus: TextView
    private lateinit var recyclerView: RecyclerView
    private lateinit var adapter: PlaylistAdapter

    private var state: CloudSyncState = CloudSyncState()
    private var activeGroupId: String = "all"
    private var selectedSpeed: Float = 1.0f

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.POST_NOTIFICATIONS), 101)
            }
        }

        state = CloudSyncRepository.loadLocalState(this)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#0F172A"))
            setPadding(24, 36, 24, 24)
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }

        val header = TextView(this).apply {
            text = "🎬 跨平台稍後觀看 (手機播放器)"
            textSize = 18f
            setTextColor(Color.WHITE)
            setPadding(0, 0, 0, 16)
        }

        // 同步列
        val syncRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        etSyncCode = EditText(this).apply {
            hint = "輸入電腦版雲端同步碼 (如 dl-xxxxxx)"
            setText(CloudSyncRepository.getSyncCode(this@MainActivity))
            setTextColor(Color.WHITE)
            setHintTextColor(Color.parseColor("#94A3B8"))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val btnSync = Button(this).apply {
            text = "☁️ 同步"
            setOnClickListener { syncFromCloud() }
        }
        syncRow.addView(etSyncCode)
        syncRow.addView(btnSync)

        // 群組 + 播放控制列
        val ctrlRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 12, 0, 12)
        }
        spGroup = Spinner(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        spSpeed = Spinner(this).apply {
            val speeds = listOf("1.0x", "1.25x", "1.5x", "2.0x", "2.5x")
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, speeds)
            onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(parent: AdapterView<*>?, view: View?, pos: Int, id: Long) {
                    selectedSpeed = speeds[pos].replace("x", "").toFloatOrNull() ?: 1.0f
                }
                override fun onNothingSelected(parent: AdapterView<*>?) {}
            }
        }
        ctrlRow.addView(spGroup)
        ctrlRow.addView(spSpeed)

        val playRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, 12)
        }
        val btnPlayAll = Button(this).apply {
            text = "▶ 從頭連播"
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            setOnClickListener { startPlayerAt(0) }
        }
        chkBgPlay = CheckBox(this).apply {
            text = "關螢幕背景續播"
            isChecked = true
            setTextColor(Color.parseColor("#CBD5E1"))
        }
        playRow.addView(btnPlayAll)
        playRow.addView(chkBgPlay)

        tvStatus = TextView(this).apply {
            text = "輸入同步碼後按「☁️ 同步」即可拉取電腦端群組與清單"
            textSize = 12f
            setTextColor(Color.parseColor("#38BDF8"))
            setPadding(0, 0, 0, 12)
        }

        recyclerView = RecyclerView(this).apply {
            layoutManager = LinearLayoutManager(this@MainActivity)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        }

        adapter = PlaylistAdapter(
            items = emptyList(),
            onPlayClick = { idx -> startPlayerAt(idx) },
            onDuplicateClick = { idx ->
                val list = activeList()
                if (idx in list.indices) {
                    val src = list[idx]
                    val copy = src.copy(id = "${src.id}_dup_${System.currentTimeMillis()}")
                    list.add(idx + 1, copy)
                    CloudSyncRepository.saveLocalState(this, state)
                    refreshUI()
                    pushToCloudSilent()
                }
            },
            onDeleteClick = { idx ->
                val list = activeList()
                if (idx in list.indices) {
                    list.removeAt(idx)
                    CloudSyncRepository.saveLocalState(this, state)
                    refreshUI()
                    pushToCloudSilent()
                }
            }
        )
        recyclerView.adapter = adapter

        root.addView(header)
        root.addView(syncRow)
        root.addView(ctrlRow)
        root.addView(playRow)
        root.addView(tvStatus)
        root.addView(recyclerView)
        setContentView(root)

        refreshGroupSpinner()
        refreshUI()

        if (CloudSyncRepository.getSyncCode(this).isNotEmpty()) {
            syncFromCloud()
        }
    }

    private fun activeList(): MutableList<VideoItem> {
        return if (activeGroupId == "all" || activeGroupId == "grp_default") {
            state.playlist
        } else {
            state.groupItems.getOrPut(activeGroupId) { mutableListOf() }
        }
    }

    private fun refreshGroupSpinner() {
        val options = mutableListOf("🌟 全部影片 (${state.playlist.size})")
        val ids = mutableListOf("all")
        for (g in state.groups) {
            val cnt = if (g.id == "grp_default") state.playlist.size else (state.groupItems[g.id]?.size ?: 0)
            options.add("${g.badge} ${g.name} ($cnt)")
            ids.add(g.id)
        }
        spGroup.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, options)
        val selIdx = ids.indexOf(activeGroupId).coerceAtLeast(0)
        spGroup.setSelection(selIdx, false)
        spGroup.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, pos: Int, id: Long) {
                activeGroupId = ids[pos]
                refreshUI()
            }
            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }
    }

    private fun refreshUI() {
        adapter.update(activeList().toList())
    }

    private fun syncFromCloud() {
        val code = etSyncCode.text.toString().trim()
        if (code.isEmpty()) {
            Toast.makeText(this, "請輸入電腦版雲端同步碼", Toast.LENGTH_SHORT).show()
            return
        }
        CloudSyncRepository.setSyncCode(this, code)
        tvStatus.text = "⏳ 正在從雲端同步..."
        lifecycleScope.launch {
            val res = CloudSyncRepository.downloadFromCloud(code)
            res.onSuccess { remote ->
                state = remote
                CloudSyncRepository.saveLocalState(this@MainActivity, state)
                refreshGroupSpinner()
                refreshUI()
                tvStatus.text = "✓ 已同步 ${state.playlist.size} 部影片與 ${state.groups.size} 個群組"
            }.onFailure { err ->
                tvStatus.text = "❌ ${err.message}"
            }
        }
    }

    private fun pushToCloudSilent() {
        val code = CloudSyncRepository.getSyncCode(this)
        if (code.isEmpty()) return
        lifecycleScope.launch {
            CloudSyncRepository.uploadToCloud(code, state)
        }
    }

    private fun startPlayerAt(index: Int) {
        val list = activeList()
        if (list.isEmpty()) {
            Toast.makeText(this, "目前清單沒有影片", Toast.LENGTH_SHORT).show()
            return
        }
        val intent = Intent(this, PlayerActivity::class.java).apply {
            putExtra(PlayerActivity.EXTRA_GROUP_ID, activeGroupId)
            putExtra(PlayerActivity.EXTRA_START_INDEX, index)
            putExtra(PlayerActivity.EXTRA_SPEED, selectedSpeed)
            putExtra(PlayerActivity.EXTRA_BG_MODE, chkBgPlay.isChecked)
        }
        startActivity(intent)
    }
}
