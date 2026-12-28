package com.picsort.app

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.recyclerview.widget.RecyclerView
import com.picsort.app.databinding.ItemImageBinding
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

class ImageAdapter(
    private val loader: ThumbnailLoader,
    private val scope: CoroutineScope
) : RecyclerView.Adapter<ImageAdapter.Holder>() {

    var cellSize: Int = 0
    var onMarkClick: ((ImageItem) -> Unit)? = null
    var onMoveClick: ((ImageItem) -> Unit)? = null

    private var items: List<ImageItem> = emptyList()
    private val marks = HashMap<String, String>()

    fun submit(list: List<ImageItem>) {
        items = list
        notifyDataSetChanged()
    }

    fun setMarks(map: Map<String, String>) {
        marks.clear()
        marks.putAll(map)
        notifyDataSetChanged()
    }

    override fun getItemCount(): Int = items.size

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val binding = ItemImageBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return Holder(binding)
    }

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val item = items[position]
        val b = holder.b

        val lp = b.root.layoutParams
        if (lp.width != cellSize || lp.height != cellSize) {
            lp.width = cellSize
            lp.height = cellSize
            b.root.layoutParams = lp
        }

        val mark = marks[item.docId]
        b.tvBadge.text = mark ?: ""
        b.tvBadge.visibility = if (mark == null) View.GONE else View.VISIBLE
        b.root.foreground = if (mark == null) {
            null
        } else {
            ContextCompat.getDrawable(b.root.context, R.drawable.bg_cell_marked)
        }
        // 未标记的图片不显示「移动」，只保留「标记」
        b.btnMove.isVisible = mark != null
        b.vActionDivider.isVisible = mark != null

        holder.job?.cancel()
        b.ivThumb.setImageDrawable(null)
        b.ivThumb.tag = item.docId
        val target = cellSize
        holder.job = scope.launch {
            val bitmap = loader.load(item.uri, target)
            if (b.ivThumb.tag == item.docId) {
                b.ivThumb.setImageBitmap(bitmap)
            }
        }

        b.btnMark.setOnClickListener { onMarkClick?.invoke(item) }
        b.btnMove.setOnClickListener { onMoveClick?.invoke(item) }
        b.root.setOnClickListener { onMarkClick?.invoke(item) }
        b.root.setOnLongClickListener {
            onMoveClick?.invoke(item)
            true
        }
    }

    override fun onViewRecycled(holder: Holder) {
        holder.job?.cancel()
        holder.job = null
        holder.b.ivThumb.setImageDrawable(null)
        super.onViewRecycled(holder)
    }

    class Holder(val b: ItemImageBinding) : RecyclerView.ViewHolder(b.root) {
        var job: Job? = null
    }
}
