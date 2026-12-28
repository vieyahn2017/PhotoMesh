package com.picsort.app

import android.graphics.Rect
import android.view.View
import androidx.recyclerview.widget.RecyclerView

/**
 * 严格按「屏宽 - 左右留白 - 2 个间隙」/ 3 计算出的单元格宽度来定位，
 * 保证每行 3 张、左右留白与列间距都精确一致。
 */
class GridSpacing(
    private val side: Int,
    private val gap: Int,
    private val cell: Int,
    private val totalWidth: Int
) : RecyclerView.ItemDecoration() {

    override fun getItemOffsets(
        outRect: Rect,
        view: View,
        parent: RecyclerView,
        state: RecyclerView.State
    ) {
        val position = parent.getChildAdapterPosition(view)
        if (position == RecyclerView.NO_POSITION) return
        val column = position % COLUMNS
        val width = if (parent.width > 0) parent.width else totalWidth
        val span = width / COLUMNS
        outRect.left = if (column == 0) side else side + column * (cell + gap) - column * span
        outRect.top = gap
        outRect.right = 0
        outRect.bottom = 0
    }

    companion object {
        const val COLUMNS = 3
    }
}
