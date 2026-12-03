package com.louis.watchlater

import android.graphics.Color
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView

class PlaylistAdapter(
    private var items: List<VideoItem>,
    private val onPlayClick: (Int) -> Unit,
    private val onDuplicateClick: (Int) -> Unit,
    private val onDeleteClick: (Int) -> Unit
) : RecyclerView.Adapter<PlaylistAdapter.VH>() {

    class VH(val root: LinearLayout, val badge: TextView, val title: TextView, val sub: TextView, val btnPlay: Button, val btnDup: Button, val btnDel: Button) :
        RecyclerView.ViewHolder(root)

    fun update(next: List<VideoItem>) {
        items = next
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val ctx = parent.context
        val card = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.parseColor("#1E293B"))
            setPadding(24, 20, 16, 20)
            layoutParams = RecyclerView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                setMargins(0, 0, 0, 16)
            }
        }

        val info = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }

        val badge = TextView(ctx).apply {
            textSize = 11f
            setTextColor(Color.parseColor("#38BDF8"))
        }
        val title = TextView(ctx).apply {
            textSize = 14f
            setTextColor(Color.WHITE)
            maxLines = 2
        }
        val sub = TextView(ctx).apply {
            textSize = 11f
            setTextColor(Color.parseColor("#94A3B8"))
        }
        info.addView(badge)
        info.addView(title)
        info.addView(sub)

        val btnPlay = Button(ctx).apply {
            text = "▶"
            layoutParams = LinearLayout.LayoutParams(120, 110)
        }
        val btnDup = Button(ctx).apply {
            text = "📋"
            layoutParams = LinearLayout.LayoutParams(120, 110)
        }
        val btnDel = Button(ctx).apply {
            text = "✕"
            layoutParams = LinearLayout.LayoutParams(120, 110)
        }

        card.addView(info)
        card.addView(btnPlay)
        card.addView(btnDup)
        card.addView(btnDel)
        return VH(card, badge, title, sub, btnPlay, btnDup, btnDel)
    }

    override fun getItemCount(): Int = items.size

    override fun onBindViewHolder(holder: VH, position: Int) {
        val item = items[position]
        holder.badge.text = "#${position + 1} · ${item.platform.uppercase()}"
        holder.title.text = item.title
        holder.sub.text = if (item.duration.isNotEmpty()) "片長 ${item.duration}" else item.url
        holder.btnPlay.setOnClickListener { onPlayClick(position) }
        holder.btnDup.setOnClickListener { onDuplicateClick(position) }
        holder.btnDel.setOnClickListener { onDeleteClick(position) }
    }
}
