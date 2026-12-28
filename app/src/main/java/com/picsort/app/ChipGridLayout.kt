package com.picsort.app

import android.content.Context
import android.util.AttributeSet
import android.view.View
import android.view.ViewGroup

/** 固定每行 columns 个、等宽排列，超出自动换行的标签容器 */
class ChipGridLayout @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : ViewGroup(context, attrs, defStyleAttr) {

    private val columns = 4
    private val hGap = (6 * resources.displayMetrics.density).toInt()
    private val vGap = (6 * resources.displayMetrics.density).toInt()

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val parentWidth = MeasureSpec.getSize(widthMeasureSpec)
        val cell = cellWidth(parentWidth)
        val rows = if (childCount == 0) 0 else (childCount + columns - 1) / columns
        val rowHeights = IntArray(rows)

        for (i in 0 until childCount) {
            val child = getChildAt(i)
            if (child.visibility == View.GONE) continue
            child.measure(
                MeasureSpec.makeMeasureSpec(cell, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
            )
            val row = i / columns
            if (row < rows) rowHeights[row] = maxOf(rowHeights[row], child.measuredHeight)
        }

        var height = paddingTop + paddingBottom
        rowHeights.forEachIndexed { index, rowHeight ->
            height += rowHeight
            if (index < rows - 1) height += vGap
        }
        setMeasuredDimension(parentWidth, resolveSize(height, heightMeasureSpec))
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val cell = cellWidth(r - l)
        var y = paddingTop
        var rowHeight = 0

        for (i in 0 until childCount) {
            val child = getChildAt(i)
            if (child.visibility == View.GONE) continue
            val column = i % columns
            if (column == 0 && i > 0) {
                y += rowHeight + vGap
                rowHeight = 0
            }
            val x = paddingLeft + column * (cell + hGap)
            child.layout(x, y, x + cell, y + child.measuredHeight)
            rowHeight = maxOf(rowHeight, child.measuredHeight)
        }
    }

    private fun cellWidth(totalWidth: Int): Int {
        val available = (totalWidth - paddingLeft - paddingRight).coerceAtLeast(0)
        return ((available - hGap * (columns - 1)) / columns).coerceAtLeast(1)
    }

    override fun generateDefaultLayoutParams(): LayoutParams =
        LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT)
}
