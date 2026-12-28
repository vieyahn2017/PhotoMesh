package com.picsort.app

import android.content.Context
import org.json.JSONArray

/**
 * 分类配置。
 * 分类有三种来源，合并顺序即展示顺序：已有文件夹 > 默认分类 > 用户自建。
 */
class CategoryStore(context: Context) {

    private val prefs = context.getSharedPreferences("picsort", Context.MODE_PRIVATE)
    private val userAdded = mutableListOf<String>()
    private val hiddenDefaults = mutableSetOf<String>()

    init {
        userAdded.addAll(readArray(KEY_USER))
        hiddenDefaults.addAll(readArray(KEY_HIDDEN))
    }

    /** 按三种来源合并出当前可用分类 */
    fun build(folderCategories: List<String>): List<Category> {
        val result = ArrayList<Category>()
        val seen = HashSet<String>()

        folderCategories.forEach { name ->
            if (name.isNotBlank() && seen.add(name)) {
                result.add(Category(name, CategorySource.FOLDER))
            }
        }
        DEFAULTS.forEach { name ->
            if (name !in hiddenDefaults && seen.add(name)) {
                result.add(Category(name, CategorySource.DEFAULT))
            }
        }
        userAdded.forEach { name ->
            if (seen.add(name)) {
                result.add(Category(name, CategorySource.USER))
            }
        }
        return result
    }

    fun addUser(name: String) {
        if (userAdded.none { it == name }) {
            userAdded.add(name)
            writeArray(KEY_USER, userAdded)
        }
    }

    fun removeUser(name: String) {
        if (userAdded.remove(name)) {
            writeArray(KEY_USER, userAdded)
        }
    }

    fun hideDefault(name: String) {
        if (hiddenDefaults.add(name)) {
            writeArray(KEY_HIDDEN, hiddenDefaults.toList())
        }
    }

    private fun readArray(key: String): List<String> {
        val raw = prefs.getString(key, null) ?: return emptyList()
        val result = mutableListOf<String>()
        try {
            val array = JSONArray(raw)
            for (i in 0 until array.length()) {
                val value = array.optString(i).trim()
                if (value.isNotEmpty()) result.add(value)
            }
        } catch (e: Exception) {
            // 配置损坏时视为空
        }
        return result
    }

    private fun writeArray(key: String, values: List<String>) {
        prefs.edit().putString(key, JSONArray(values).toString()).apply()
    }

    companion object {
        private const val KEY_USER = "user_categories"
        private const val KEY_HIDDEN = "hidden_defaults"

        val DEFAULTS = listOf("音乐", "小说", "知乎", "抖音", "记事")
    }
}
