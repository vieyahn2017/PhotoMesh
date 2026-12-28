package com.picsort.app

import android.net.Uri
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.math.roundToInt

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class MainActivityTest {

    @Test
    fun activity_启动并渲染主界面() {
        val activity = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        val recycler = activity.findViewById<RecyclerView>(R.id.rvImages)
        val manager = recycler.layoutManager as GridLayoutManager

        assertEquals(3, manager.spanCount)
        assertEquals("未选择文件夹", activity.findViewById<TextView>(R.id.tvFolderPath).text.toString())
        assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.emptyState).visibility)
        assertEquals("已标记 0/0 张", activity.findViewById<TextView>(R.id.tvMarkedSummary).text.toString())
    }

    @Test
    fun 单元格宽度等于屏宽扣除留白后三等分() {
        val activity = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        val recycler = activity.findViewById<RecyclerView>(R.id.rvImages)
        val adapter = recycler.adapter as ImageAdapter
        val density = activity.resources.displayMetrics.density
        val screenWidth = activity.resources.displayMetrics.widthPixels
        val side = (12 * density).roundToInt()
        val gap = (8 * density).roundToInt()
        val expected = (screenWidth - 2 * side - 2 * gap) / 3

        assertEquals(expected, adapter.cellSize)
    }

    @Test
    fun 默认分类为内置的五个() {
        val store = CategoryStore(RuntimeEnvironment.getApplication())
        val categories = store.build(emptyList())

        assertEquals(listOf("音乐", "小说", "知乎", "抖音", "记事"), categories.map { it.name })
        assertTrue(categories.all { it.source == CategorySource.DEFAULT })
    }

    @Test
    fun 已有文件夹分类优先且不与默认分类重复() {
        val store = CategoryStore(RuntimeEnvironment.getApplication())
        val categories = store.build(listOf("抖音", "旅行"))

        assertEquals(
            listOf("抖音", "旅行", "音乐", "小说", "知乎", "记事"),
            categories.map { it.name }
        )
        assertEquals(CategorySource.FOLDER, categories.first { it.name == "抖音" }.source)
        assertEquals(CategorySource.FOLDER, categories.first { it.name == "旅行" }.source)
        assertEquals(CategorySource.DEFAULT, categories.first { it.name == "音乐" }.source)
    }

    @Test
    fun 用户自建分类排在最后() {
        val store = CategoryStore(RuntimeEnvironment.getApplication())
        store.addUser("临时")

        val categories = store.build(emptyList())
        assertEquals("临时", categories.last().name)
        assertEquals(CategorySource.USER, categories.last().source)
    }

    @Test
    fun 未标记图片不显示移动按钮_标记后才显示() {
        val activity = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        val adapter = ImageAdapter(
            ThumbnailLoader(activity.contentResolver),
            CoroutineScope(Dispatchers.Unconfined)
        )
        adapter.cellSize = 300
        val parent = FrameLayout(activity)
        val holder = adapter.onCreateViewHolder(parent, 0)
        val item = ImageItem(Uri.parse("content://demo/1"), "1", "a.jpg", 10L, "image/jpeg")
        adapter.submit(listOf(item))

        adapter.onBindViewHolder(holder, 0)
        assertEquals(View.GONE, holder.b.btnMove.visibility)
        assertEquals(View.GONE, holder.b.vActionDivider.visibility)

        adapter.setMarks(mapOf("1" to "音乐"))
        adapter.onBindViewHolder(holder, 0)
        assertEquals(View.VISIBLE, holder.b.btnMove.visibility)
        assertEquals(View.VISIBLE, holder.b.vActionDivider.visibility)
    }
}
