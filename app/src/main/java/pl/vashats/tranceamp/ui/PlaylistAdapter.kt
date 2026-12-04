package pl.vashats.tranceamp.ui

import android.graphics.Color
import android.annotation.SuppressLint
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import pl.vashats.tranceamp.R
import pl.vashats.tranceamp.data.Track
import java.text.DateFormat
import java.util.Date

class PlaylistAdapter(
    private val onClick: (Track) -> Unit,
    private val onLongClick: (Track) -> Unit,
    private val styleLabel: (String) -> String,
    private val onStartDrag: (RecyclerView.ViewHolder) -> Unit = {},
) : RecyclerView.Adapter<PlaylistAdapter.VH>() {

    private var data: List<Track> = emptyList()
    var items: List<Track>
        get() = data
        set(v) { if (v != data) { data = v; notifyDataSetChanged() } }

    /** Live move while dragging (the list is persisted when the drag ends). */
    fun moveLive(from: Int, to: Int) {
        if (from !in items.indices || to !in items.indices) return
        val l = items.toMutableList(); l.add(to, l.removeAt(from))
        data = l
        notifyItemMoved(from, to)
    }

    /** Refreshes the row numbers after a drag. */
    fun renumber() = notifyItemRangeChanged(0, data.size)
    var currentId: String? = null
        set(v) { if (v != field) { field = v; notifyDataSetChanged() } }

    class VH(v: View) : RecyclerView.ViewHolder(v) {
        val num: TextView = v.findViewById(R.id.num)
        val title: TextView = v.findViewById(R.id.title)
        val sub: TextView = v.findViewById(R.id.sub)
        val dur: TextView = v.findViewById(R.id.dur)
        val handle: TextView = v.findViewById(R.id.handle)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
        VH(LayoutInflater.from(parent.context).inflate(R.layout.item_track, parent, false))

    override fun getItemCount() = items.size

    @SuppressLint("ClickableViewAccessibility")
    override fun onBindViewHolder(h: VH, position: Int) {
        val t = items[position]
        val ctx = h.itemView.context
        val current = t.id == currentId
        h.num.text = "${position + 1}."
        h.title.text = t.title
        h.dur.text = fmt(t.durationMs)
        h.sub.text = if (t.bundled) ctx.getString(R.string.sub_bundled, styleLabel(t.style))
        else ctx.getString(R.string.sub_generated, styleLabel(t.style), DateFormat.getDateInstance(DateFormat.SHORT).format(Date(t.createdAt)))
        val fg = if (current) Color.WHITE else ctx.getColor(R.color.lcd_green)
        h.num.setTextColor(fg); h.title.setTextColor(fg); h.dur.setTextColor(fg)
        if (current) h.itemView.setBackgroundResource(R.drawable.bg_row_current) else h.itemView.background = null
        h.itemView.setOnClickListener { onClick(t) }
        h.itemView.setOnLongClickListener { onLongClick(t); true }
        h.handle.setOnTouchListener { _, e ->
            if (e.actionMasked == MotionEvent.ACTION_DOWN) onStartDrag(h)
            false
        }
    }

    companion object {
        fun fmt(ms: Long): String {
            val s = (ms / 1000).coerceAtLeast(0)
            return "%d:%02d".format(s / 60, s % 60)
        }
    }
}
