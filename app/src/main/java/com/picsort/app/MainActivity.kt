package com.picsort.app

import android.content.Intent
import android.content.res.Configuration
import android.net.Uri
import android.os.Bundle
import android.provider.DocumentsContract
import android.view.inputmethod.InputMethodManager
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.GridLayoutManager
import com.picsort.app.databinding.ActivityMainBinding
import com.picsort.app.databinding.DialogCategoriesBinding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

class MainActivity : AppCompatActivity() {

    private lateinit var b: ActivityMainBinding
    private lateinit var store: CategoryStore
    private lateinit var adapter: ImageAdapter

    /** docId -> 分类名 */
    private val marked = LinkedHashMap<String, String>()
    private var items: List<ImageItem> = emptyList()
    private var treeUri: Uri? = null
    private var cellSize = 0
    private var busy = false

    private val prefs by lazy { getSharedPreferences("picsort", MODE_PRIVATE) }

    private val pickFolderLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
            if (uri == null) return@registerForActivityResult
            try {
                contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
            } catch (e: Exception) {
                toast("无法保存文件夹访问权限，移动可能失败")
            }
            treeUri = uri
            prefs.edit().putString(KEY_TREE, uri.toString()).apply()
            marked.clear()
            loadImages()
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityMainBinding.inflate(layoutInflater)
        setContentView(b.root)

        store = CategoryStore(this)
        cellSize = computeCellSize()
        adapter = ImageAdapter(ThumbnailLoader(contentResolver), lifecycleScope).apply {
            this.cellSize = this@MainActivity.cellSize
            onMarkClick = { showMarkDialog(it) }
            onMoveClick = { showSingleMoveDialog(it) }
        }

        b.rvImages.layoutManager = GridLayoutManager(this, GridSpacing.COLUMNS)
        b.rvImages.adapter = adapter
        b.rvImages.addItemDecoration(
            GridSpacing(dp(12), dp(8), cellSize, resources.displayMetrics.widthPixels)
        )
        b.rvImages.setPadding(0, 0, 0, dp(12))
        b.rvImages.clipToPadding = false
        b.rvImages.itemAnimator = null

        b.btnPickFolder.setOnClickListener { pickFolderLauncher.launch(treeUri) }
        b.btnCategories.setOnClickListener { showCategoryManager() }
        b.btnMove.setOnClickListener { moveMarked() }
        b.btnClearMarks.setOnClickListener {
            marked.clear()
            adapter.setMarks(marked)
            renderStats()
        }

        restoreFolder()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        cellSize = computeCellSize()
        adapter.cellSize = cellSize
        while (b.rvImages.itemDecorationCount > 0) {
            b.rvImages.removeItemDecorationAt(0)
        }
        b.rvImages.addItemDecoration(
            GridSpacing(dp(12), dp(8), cellSize, resources.displayMetrics.widthPixels)
        )
        adapter.notifyDataSetChanged()
        updateFooter()
    }

    // ---------------- 文件夹与列表 ----------------

    private fun restoreFolder() {
        val saved = prefs.getString(KEY_TREE, null)
        val uri = saved?.let { Uri.parse(it) }
        if (uri != null && hasReadPermission(uri)) {
            treeUri = uri
            loadImages()
        } else {
            if (saved != null) prefs.edit().remove(KEY_TREE).apply()
            updateFolderText()
            updateEmptyState()
            renderStats()
            updateFooter()
        }
    }

    private fun hasReadPermission(uri: Uri): Boolean =
        contentResolver.persistedUriPermissions.any { it.uri == uri && it.isReadPermission }

    private fun loadImages() {
        val uri = treeUri ?: return
        if (busy) return
        setBusy(true)
        lifecycleScope.launch {
            val list = withContext(Dispatchers.IO) {
                try {
                    SafRepo.listImages(contentResolver, uri)
                } catch (e: Exception) {
                    null
                }
            }
            setBusy(false)
            if (list == null) {
                items = emptyList()
                adapter.submit(items)
                toast("读取文件夹失败，请重新选择文件夹")
                updateEmptyState()
                updateFooter()
                return@launch
            }
            items = list
            marked.keys.retainAll(list.mapTo(HashSet()) { it.docId })
            adapter.submit(list)
            adapter.setMarks(marked)
            updateFolderText()
            updateEmptyState()
            updateFooter()
            renderStats()
        }
    }

    // ---------------- 标记 ----------------

    private fun showMarkDialog(item: ImageItem) {
        val categories = store.categories
        if (categories.isEmpty()) {
            showCategoryManager()
            return
        }
        val current = marked[item.docId]
        val options = ArrayList<String>(categories)
        if (current != null) options.add("取消标记")

        val builder = AlertDialog.Builder(this)
            .setTitle("标记为分类")
            .setItems(options.toTypedArray()) { _, which ->
                if (which < categories.size) {
                    marked[item.docId] = categories[which]
                } else {
                    marked.remove(item.docId)
                }
                adapter.setMarks(marked)
                renderStats()
            }
            .setNegativeButton("取消", null)
        if (current != null) builder.setMessage("当前分类：$current")
        builder.show()
    }

    // ---------------- 单图移动 ----------------

    private fun showSingleMoveDialog(item: ImageItem) {
        val categories = store.categories
        if (categories.isEmpty()) {
            showCategoryManager()
            return
        }
        AlertDialog.Builder(this)
            .setTitle("移动到分类")
            .setMessage("图片会立即移动到目标分类文件夹")
            .setItems(categories.toTypedArray()) { _, which ->
                moveSingle(item, categories[which])
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun moveSingle(item: ImageItem, category: String) {
        val uri = treeUri ?: return
        if (busy) return
        setBusy(true)
        lifecycleScope.launch {
            val ok = withContext(Dispatchers.IO) {
                try {
                    val dirId = SafRepo.ensureCategoryDir(contentResolver, uri, category)
                    SafRepo.moveImage(contentResolver, uri, item, dirId)
                } catch (e: Exception) {
                    false
                }
            }
            setBusy(false)
            if (ok) {
                marked.remove(item.docId)
                toast("已移动到「$category」")
            } else {
                toast("移动失败：${item.name}")
            }
            loadImages()
        }
    }

    // ---------------- 批量移动 ----------------

    private fun moveMarked() {
        val uri = treeUri ?: return
        if (marked.isEmpty() || busy) return

        val plan = marked.entries.groupBy({ it.value }, { it.key })
        val itemById = items.associateBy { it.docId }
        setBusy(true)
        lifecycleScope.launch {
            val summary = withContext(Dispatchers.IO) {
                val movedIds = ArrayList<String>()
                val detail = LinkedHashMap<String, Int>()
                var failed = 0

                for ((category, ids) in plan) {
                    val dirId = try {
                        SafRepo.ensureCategoryDir(contentResolver, uri, category)
                    } catch (e: Exception) {
                        null
                    }
                    if (dirId == null) {
                        failed += ids.size
                        continue
                    }
                    for (id in ids) {
                        val item = itemById[id] ?: continue
                        if (SafRepo.moveImage(contentResolver, uri, item, dirId)) {
                            movedIds.add(id)
                            detail[category] = (detail[category] ?: 0) + 1
                        } else {
                            failed++
                        }
                    }
                }
                MoveSummary(movedIds, failed, detail)
            }

            setBusy(false)
            summary.movedIds.forEach { marked.remove(it) }
            adapter.setMarks(marked)
            renderStats()

            val moved = summary.movedIds.size
            val detailText = summary.detail.entries.joinToString("、") { "${it.key} ${it.value}张" }
            when {
                moved == 0 -> toast("移动失败，请检查文件夹读写权限")
                summary.failed == 0 -> toast("已移动 $moved 张：$detailText")
                else -> toast("已移动 $moved 张（$detailText），失败 ${summary.failed} 张")
            }
            loadImages()
        }
    }

    private class MoveSummary(
        val movedIds: List<String>,
        val failed: Int,
        val detail: LinkedHashMap<String, Int>
    )

    // ---------------- 分类管理 ----------------

    private fun showCategoryManager() {
        val db = DialogCategoriesBinding.inflate(layoutInflater)
        val dialog = AlertDialog.Builder(this).setView(db.root).create()

        fun renderList() {
            db.llCategories.removeAllViews()
            store.categories.forEach { category ->
                val row = layoutInflater.inflate(R.layout.item_category_row, db.llCategories, false)
                row.findViewById<TextView>(R.id.tvCategoryName).text = category
                row.findViewById<TextView>(R.id.btnDeleteCategory).setOnClickListener {
                    if (store.categories.size <= 1) {
                        toast("至少保留一个分类")
                        return@setOnClickListener
                    }
                    store.remove(category)
                    marked.values.removeAll { it == category }
                    adapter.setMarks(marked)
                    renderStats()
                    renderList()
                }
                db.llCategories.addView(row)
            }
        }

        db.btnAddCategory.setOnClickListener {
            val name = db.etNewCategory.text.toString().trim()
            val error = when {
                name.isEmpty() -> "请输入分类名称"
                store.categories.any { it == name } -> "分类「$name」已存在"
                name.any { it in "/\\:*?\"<>|" } -> "名称不能包含 / \\ : * ? \" < > |"
                else -> null
            }
            if (error != null) {
                toast(error)
                return@setOnClickListener
            }
            store.add(name)
            db.etNewCategory.setText("")
            (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager)
                .hideSoftInputFromWindow(db.etNewCategory.windowToken, 0)
            renderList()
        }

        db.btnDone.setOnClickListener { dialog.dismiss() }

        renderList()
        dialog.show()
    }

    // ---------------- 界面状态 ----------------

    private fun setBusy(value: Boolean) {
        busy = value
        b.progress.isVisible = value
        if (value) {
            b.btnMove.isEnabled = false
            b.btnMove.alpha = 0.4f
        } else {
            renderStats()
        }
    }

    private fun renderStats() {
        b.llStats.removeAllViews()
        val counts = LinkedHashMap<String, Int>()
        for (category in marked.values) {
            counts[category] = (counts[category] ?: 0) + 1
        }
        if (counts.isEmpty()) {
            b.llStats.addView(makeStatChip("暂无标记", muted = true))
        } else {
            // 按分类配置顺序展示，未在配置中的分类排在后面
            val ordered = ArrayList<String>(store.categories.filter { counts.containsKey(it) })
            ordered.addAll(counts.keys.filter { it !in ordered })
            ordered.forEach { category ->
                b.llStats.addView(makeStatChip("$category ${counts[category]} 张"))
            }
        }

        b.tvMarkedSummary.text = "已标记 ${marked.size} 张"
        b.btnMove.text = "移动（${marked.size}）"
        val canMove = marked.isNotEmpty() && !busy
        b.btnMove.isEnabled = canMove
        b.btnMove.alpha = if (canMove) 1f else 0.4f
        b.btnClearMarks.isEnabled = marked.isNotEmpty() && !busy
        b.btnClearMarks.alpha = if (b.btnClearMarks.isEnabled) 1f else 0.4f
    }

    private fun makeStatChip(text: String, muted: Boolean = false): TextView {
        return TextView(this).apply {
            this.text = text
            textSize = 12f
            setTextColor(
                ContextCompat.getColor(
                    this@MainActivity,
                    if (muted) R.color.text_tertiary else R.color.primary_dark
                )
            )
            background = ContextCompat.getDrawable(
                this@MainActivity,
                if (muted) R.drawable.bg_chip_muted else R.drawable.bg_chip
            )
            setPadding(dp(10), dp(4), dp(10), dp(4))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { marginEnd = dp(6) }
        }
    }

    private fun updateFolderText() {
        val uri = treeUri
        b.tvFolderPath.text = if (uri == null) "未选择文件夹" else "当前：${folderLabel(uri)}"
    }

    private fun folderLabel(uri: Uri): String {
        val id = try {
            DocumentsContract.getTreeDocumentId(uri)
        } catch (e: Exception) {
            return uri.toString()
        }
        return when {
            id.startsWith("primary:") -> "/" + id.removePrefix("primary:")
            ":" in id -> id.replaceFirst(":", " / ")
            else -> id
        }
    }

    private fun updateEmptyState() {
        b.emptyState.isVisible = items.isEmpty()
        b.tvEmpty.text = if (treeUri == null) {
            "还没有选择图片文件夹\n点击右上角「选择文件夹」开始"
        } else {
            "这个文件夹里没有图片"
        }
    }

    private fun updateFooter() {
        val cellDp = (cellSize / resources.displayMetrics.density).roundToInt()
        b.tvFooter.text = "每行 3 张 · 单张 ${cellDp}dp · 共 ${items.size} 张图片"
    }

    private fun computeCellSize(): Int {
        val width = resources.displayMetrics.widthPixels
        val side = dp(12)
        val gap = dp(8)
        return ((width - 2 * side - 2 * gap) / GridSpacing.COLUMNS).coerceAtLeast(dp(60))
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).roundToInt()

    private fun toast(text: String) {
        Toast.makeText(this, text, Toast.LENGTH_SHORT).show()
    }

    companion object {
        private const val KEY_TREE = "tree_uri"
    }
}
