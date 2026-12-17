package com.memo.notes.editor

import android.content.Context
import android.view.View
import android.widget.LinearLayout
import androidx.core.widget.NestedScrollView

/**
 * 编辑页滚动容器。
 *
 * 不用 NestedScrollView 的 fillViewport + weight：键盘弹出、可见高度变小时，
 * 那套逻辑会拿到过期的测量结果，把编辑框压得比正文还矮，结果编辑框在内部滚动、
 * 日期和标题被顶出去。这里每次可见高度变化都强制重新测量：
 * 正文不足一屏时编辑框撑满可见区域（点空白处光标落到末尾），超过一屏时按真实高度排版，只由外层滚动。
 */
class EditorScrollView(context: Context) : NestedScrollView(context) {
    private var lastAvail = -1

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val avail = MeasureSpec.getSize(heightMeasureSpec) - paddingTop - paddingBottom
        val column = getChildAt(0) as? EditorColumn
        if (column != null && avail != lastAvail) {
            lastAvail = avail
            column.viewport = avail
            column.forceLayout()
            for (i in 0 until column.childCount) column.getChildAt(i).forceLayout()
        }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }
}

/** 竖直排列：日期 + 编辑框。最后一个子 View（编辑框）补足到可见高度。 */
class EditorColumn(context: Context) : LinearLayout(context) {
    var viewport = 0

    init {
        orientation = VERTICAL
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        val extra = viewport - measuredHeight
        if (extra > 0 && childCount > 0) {
            val last: View = getChildAt(childCount - 1)
            last.measure(
                MeasureSpec.makeMeasureSpec(last.measuredWidth, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(last.measuredHeight + extra, MeasureSpec.EXACTLY),
            )
            setMeasuredDimension(measuredWidth, viewport)
        }
    }
}
