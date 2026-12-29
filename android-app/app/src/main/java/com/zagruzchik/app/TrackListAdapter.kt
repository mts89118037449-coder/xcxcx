package com.zagruzchik.app

import android.app.Activity
import android.content.res.ColorStateList
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import androidx.core.view.isVisible
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView

/** Элементы виртуализированного списка вкладки «Песни» в Медиатеке. */
sealed class LibRowItem {
    data class Header(val id: String, val buildView: () -> View) : LibRowItem()
    data class Song(
        val key: String,
        val index: Int,
        val item: Playback.QItem,
        val status: String?,
        val playingNow: Boolean,
        val liked: Boolean,
    ) : LibRowItem()
}

/**
 * Адаптер RecyclerView + DiffUtil для вкладки «Песни»:
 * переиспользует строки (`item_search`), мгновенно обновляет состояние играющего трека
 * и поддерживает тысячи песен без фризов 120 Гц прокрутки.
 */
class TrackListAdapter(
    private val act: Activity,
    private val snack: (String) -> Unit,
    private val likedHeartColor: Int,
    private val onPlay: (index: Int) -> Unit,
) : ListAdapter<LibRowItem, RecyclerView.ViewHolder>(DIFF) {

    override fun getItemViewType(position: Int): Int = when (getItem(position)) {
        is LibRowItem.Header -> VIEW_HEADER
        is LibRowItem.Song -> VIEW_SONG
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        if (viewType == VIEW_HEADER) {
            val host = FrameLayout(act).apply {
                layoutParams = RecyclerView.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                )
            }
            return HeaderVH(host)
        }
        val row = LayoutInflater.from(act).inflate(R.layout.item_search, parent, false)
        return SongVH(row)
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        when (val entry = getItem(position)) {
            is LibRowItem.Header -> {
                val host = (holder as HeaderVH).host
                if (host.tag == entry.id && host.childCount > 0) return
                host.tag = entry.id
                host.removeAllViews()
                val child = entry.buildView()
                (child.parent as? ViewGroup)?.removeView(child)
                host.addView(child)
            }
            is LibRowItem.Song -> {
                val row = (holder as SongVH).itemView
                val q = entry.item
                val t = q.track
                row.setTag(R.id.srTitle, t)
                if (q.local == null && q.pageUrl == null && q.directUrl == null) {
                    row.setTag(R.id.libContent, t)
                } else {
                    row.setTag(R.id.libContent, null)
                }
                Images.intoTrack(row.findViewById(R.id.srCover), t, R.drawable.ph_cover, localUri = q.local?.uri)
                row.findViewById<TextView>(R.id.srTitle).text = t.title + if (t.explicit) "  🅴" else ""
                row.findViewById<TextView>(R.id.srNumber).isVisible = false
                val dur = if (t.durationSec > 0) "%d:%02d".format(t.durationSec / 60, t.durationSec % 60) else null
                row.findViewById<TextView>(R.id.srSub).text = listOfNotNull(t.artist.ifBlank { null }, dur, entry.status).joinToString(" · ")
                row.findViewById<ImageView?>(R.id.srLiked)?.apply {
                    imageTintList = ColorStateList.valueOf(likedHeartColor)
                    isVisible = entry.liked
                }
                row.setOnClickListener { onPlay(entry.index) }
                row.setOnLongClickListener {
                    TrackActions.showQuick(act, t, snack, pageUrl = q.pageUrl, directUrl = q.directUrl, local = q.local)
                    true
                }
                row.findViewById<View?>(R.id.srMore)?.setOnClickListener {
                    TrackActions.show(act, t, snack, pageUrl = q.pageUrl, directUrl = q.directUrl, local = q.local)
                }
                Rows.updateRowLiveState(act, row)
            }
        }
    }

    private class HeaderVH(val host: FrameLayout) : RecyclerView.ViewHolder(host)
    private class SongVH(itemView: View) : RecyclerView.ViewHolder(itemView)

    companion object {
        private const val VIEW_SONG = 0
        private const val VIEW_HEADER = 1

        private val DIFF = object : DiffUtil.ItemCallback<LibRowItem>() {
            override fun areItemsTheSame(oldItem: LibRowItem, newItem: LibRowItem): Boolean = when {
                oldItem is LibRowItem.Header && newItem is LibRowItem.Header -> oldItem.id == newItem.id
                oldItem is LibRowItem.Song && newItem is LibRowItem.Song -> oldItem.key == newItem.key
                else -> false
            }

            override fun areContentsTheSame(oldItem: LibRowItem, newItem: LibRowItem): Boolean = when {
                oldItem is LibRowItem.Header && newItem is LibRowItem.Header -> oldItem.id == newItem.id
                oldItem is LibRowItem.Song && newItem is LibRowItem.Song ->
                    oldItem.index == newItem.index &&
                        oldItem.item.track.title == newItem.item.track.title &&
                        oldItem.item.track.artist == newItem.item.track.artist &&
                        oldItem.item.track.cover == newItem.item.track.cover &&
                        oldItem.item.local?.uri == newItem.item.local?.uri &&
                        oldItem.status == newItem.status &&
                        oldItem.playingNow == newItem.playingNow &&
                        oldItem.liked == newItem.liked
                else -> false
            }
        }
    }
}
