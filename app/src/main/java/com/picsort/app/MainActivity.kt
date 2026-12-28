package com.picsort.app

import android.content.Intent
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.provider.DocumentsContract
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.widget.BaseAdapter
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
import com.picsort.app.databinding.ItemCategoryOptionBinding
import com.picsort.app.databinding.ItemCategoryRowBinding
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
    private var categories: List<Category> = emptyList()

    /** 当前文件夹的名字，用于生成「文件夹名_分类」子文件夹 */
    private var folderDirName: String = ""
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
            categories = store.build(emptyList())
            updateFolderText()
            updateEmptyState()
            renderStats()
            updateFooter()
        }
    }

    private fun hasReadPermission(uri: Uri): Boolean =
        contentResolver.persistedUriPermissions.any { it.uri == uri && it.isReadPermission }

    private class Snapshot(
        val folderName: String,
        val images: List<ImageItem>,
        val dirNames: List<String>
    )

    private fun loadImages() {
        val uri = treeUri ?: return
        if (busy) return
        setBusy(true)
        lifecycleScope.launch {
            val snapshot = withContext(Dispatchers.IO) {
                try {
                    Snapshot(
                        folderName = SafRepo.folderDisplayName(contentResolver, uri),
                        images = SafRepo.listImages(contentResolver, uri),
                        dirNames = SafRepo.listSubDirs(contentResolver, uri)
                    )
                } catch (e: Exception) {
                    null
                }
            }
            setBusy(false)
            if (snapshot == null) {
                items = emptyList()
                adapter.submit(items)
                toast("读取文件夹失败，请重新选择文件夹")
                updateEmptyState()
                updateFooter()
                return@launch
            }

            folderDirName = snapshot.folderName
            items = snapshot.images
            categories = store.build(detectFolderCategories(snapshot.dirNames))

            // 分类被删除后，相关标记一并失效
            val valid = categories.mapTo(HashSet()) { it.name }
            val iterator = marked.entries.iterator()
            while (iterator.hasNext()) {
                if (iterator.next().value !in valid) iterator.remove()
            }

            adapter.submit(items)
            adapter.setMarks(marked)
            updateFolderText()
            updateEmptyState()
            updateFooter()
            renderStats()
        }
    }

    /** 识别「当前文件夹名_分类」形式的子文件夹 */
    private fun detectFolderCategories(dirNames: List<String>): List<String> {
        if (folderDirName.isBlank()) return emptyList()
        val prefix = "${folderDirName}_"
        return dirNames
            .filter { it.startsWith(prefix) && it.length > prefix.length }
            .map { it.removePrefix(prefix) }
            .distinct()
            .sorted()
    }

    /** 分类对应的子文件夹名：当前文件夹名_分类 */
    private fun dirNameOf(category: String): String =
        if (folderDirName.isBlank()) category else "${folderDirName}_$category"

    // ---------------- 标记 ----------------

    private fun showMarkDialog(item: ImageItem) {
        if (categories.isEmpty()) {
            showCategoryManager()
            return
        }
        val current = marked[item.docId]
        val optionAdapter = CategoryOptionAdapter(categories, current)

        val builder = AlertDialog.Builder(this)
            .setTitle("标记为分类")
            .setAdapter(optionAdapter) { _, which ->
                marked[item.docId] = categories[which].name
                refreshMarkState()
            }
            .setNegativeButton("关闭", null)

        if (current != null) {
            builder.setMessage("当前分类：$current")
            builder.setPositiveButton("取消标记") { _, _ ->
                marked.remove(item.docId)
                refreshMarkState()
            }
        }
        builder.show()
    }

    private fun refreshMarkState() {
        adapter.setMarks(marked)
        renderStats()
    }

    // ---------------- 单图移动 ----------------

    private fun showSingleMoveDialog(item: ImageItem) {
        if (categories.isEmpty()) {
            showCategoryManager()
            return
        }
        AlertDialog.Builder(this)
            .setTitle("移动到分类")
            .setMessage("图片会立即移动到目标分类文件夹")
            .setAdapter(CategoryOptionAdapter(categories, null)) { _, which ->
                moveSingle(item, categories[which].name)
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
                    val dirId = SafRepo.ensureCategoryDir(contentResolver, uri, dirNameOf(category))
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
                        SafRepo.ensureCategoryDir(contentResolver, uri, dirNameOf(category))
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
            categories.forEach { category ->
                val row = ItemCategoryRowBinding.inflate(layoutInflater, db.llCategories, false)
                row.vDot.backgroundTintList =
                    ColorStateList.valueOf(sourceColor(category.source))
                row.tvCategoryName.text = category.name
                row.tvCategorySource.text = sourceLabel(category.source)
                row.btnDeleteCategory.isVisible = category.source != CategorySource.FOLDER
                row.btnDeleteCategory.setOnClickListener {
                    when (category.source) {
                        CategorySource.DEFAULT -> store.hideDefault(category.name)
                        CategorySource.USER -> store.removeUser(category.name)
                        CategorySource.FOLDER -> return@setOnClickListener
                    }
                    marked.values.removeAll { it == category.name }
                    categories = store.build(
                        categories.filter { it.source == CategorySource.FOLDER }.map { it.name }
                    )
                    adapter.setMarks(marked)
                    renderStats()
                    renderList()
                }
                db.llCategories.addView(row.root)
            }
        }

        db.btnAddCategory.setOnClickListener {
            val name = db.etNewCategory.text.toString().trim()
            val error = when {
                name.isEmpty() -> "请输入分类名称"
                categories.any { it.name == name } -> "分类「$name」已存在"
                name.any { it in "/\\:*?\"<>|" } -> "名称不能包含 / \\ : * ? \" < > |"
                else -> null
            }
            if (error != null) {
                toast(error)
                return@setOnClickListener
            }
            store.addUser(name)
            categories = store.build(
                categories.filter { it.source == CategorySource.FOLDER }.map { it.name }
            )
            db.etNewCategory.setText("")
            (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager)
                .hideSoftInputFromWindow(db.etNewCategory.windowToken, 0)
            renderList()
            renderStats()
        }

        db.btnDone.setOnClickListener { dialog.dismiss() }

        renderList()
        dialog.show()
    }

    // ---------------- 分类来源的视觉标识 ----------------

    private fun sourceColor(source: CategorySource): Int = ContextCompat.getColor(
        this,
        when (source) {
            CategorySource.FOLDER -> R.color.source_folder
            CategorySource.DEFAULT -> R.color.primary
            CategorySource.USER -> R.color.source_user
        }
    )

    private fun sourceLabel(source: CategorySource): String = when (source) {
        CategorySource.FOLDER -> "文件夹"
        CategorySource.DEFAULT -> "默认"
        CategorySource.USER -> "自定义"
    }

    /** 分类选择列表：用圆点颜色 + 来源标签区分三种来源 */
    private inner class CategoryOptionAdapter(
        private val data: List<Category>,
        private val selectedName: String?
    ) : BaseAdapter() {

        override fun getCount(): Int = data.size

        override fun getItem(position: Int): Any = data[position]

        override fun getItemId(position: Int): Long = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
            val binding = if (convertView == null) {
                ItemCategoryOptionBinding.inflate(layoutInflater, parent, false)
            } else {
                ItemCategoryOptionBinding.bind(convertView)
            }
            val category = data[position]
            binding.vDot.backgroundTintList = ColorStateList.valueOf(sourceColor(category.source))
            binding.tvName.text = category.name
            binding.tvName.setTypeface(
                null,
                if (category.name == selectedName) Typeface.BOLD else Typeface.NORMAL
            )
            binding.tvSource.text = sourceLabel(category.source)
            binding.tvCheck.isVisible = category.name == selectedName
            return binding.root
        }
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
        b.gridStats.removeAllViews()
        val counts = LinkedHashMap<String, Int>()
        marked.values.forEach { counts[it] = (counts[it] ?: 0) + 1 }

        var empty = counts.isEmpty()
        if (empty) {
            b.gridStats.addView(makeStatChip("暂无标记", muted = true))
        } else {
            categories.forEach { category ->
                val count = counts[category.name] ?: return@forEach
                b.gridStats.addView(
                    makeStatChip("${category.name} $count 张", source = category.source)
                )
            }
            // 兜底：分类已不存在的历史标记
            counts.forEach { (name, count) ->
                if (categories.none { it.name == name }) {
                    b.gridStats.addView(makeStatChip("$name $count 张", muted = true))
                }
            }
        }

        b.tvMarkedSummary.text = "已标记 ${marked.size}/${items.size} 张"
        b.btnMove.text = "移动（${marked.size}）"
        val canMove = marked.isNotEmpty() && !busy
        b.btnMove.isEnabled = canMove
        b.btnMove.alpha = if (canMove) 1f else 0.4f
        b.btnClearMarks.isEnabled = marked.isNotEmpty() && !busy
        b.btnClearMarks.alpha = if (b.btnClearMarks.isEnabled) 1f else 0.4f
    }

    /** 每行固定 4 个，超出自动换行（由 ChipGridLayout 负责排版） */
    private fun makeStatChip(
        text: String,
        muted: Boolean = false,
        source: CategorySource? = null
    ): TextView {
        val chip = TextView(this)
        chip.text = text
        chip.textSize = 12f
        chip.maxLines = 1
        chip.ellipsize = TextUtils.TruncateAt.END
        chip.gravity = Gravity.CENTER
        chip.setPadding(dp(4), dp(5), dp(4), dp(5))

        if (muted) {
            chip.setTextColor(ContextCompat.getColor(this, R.color.text_tertiary))
            chip.background = ContextCompat.getDrawable(this, R.drawable.bg_chip_muted)
        } else {
            val s = source ?: CategorySource.DEFAULT
            chip.setTextColor(sourceColor(s))
            val bg = when (s) {
                CategorySource.FOLDER -> R.drawable.bg_chip_folder
                CategorySource.DEFAULT -> R.drawable.bg_chip
                CategorySource.USER -> R.drawable.bg_chip_user
            }
            chip.background = ContextCompat.getDrawable(this, bg)
        }

        return chip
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
