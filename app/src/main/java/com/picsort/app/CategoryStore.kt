package com.picsort.app

import android.content.Context
import org.json.JSONArray

/** 分类配置，保存在 SharedPreferences 中 */
class CategoryStore(context: Context) {

    private val prefs = context.getSharedPreferences("picsort", Context.MODE_PRIVATE)

    val categories: MutableList<String> = read()

    fun add(name: String) {
        if (categories.none { it == name }) {
            categories.add(name)
            write()
        }
    }

    fun remove(name: String) {
        if (categories.remove(name)) write()
    }

    private fun read(): MutableList<String> {
        val raw = prefs.getString(KEY_CATEGORIES, null) ?: return DEFAULTS.toMutableList()
        val result = mutableListOf<String>()
        try {
            val array = JSONArray(raw)
            for (i in 0 until array.length()) {
                val name = array.optString(i).trim()
                if (name.isNotEmpty()) result.add(name)
            }
        } catch (e: Exception) {
            // 配置损坏时回退到默认分类
        }
        return if (result.isEmpty()) DEFAULTS.toMutableList() else result
    }

    private fun write() {
        prefs.edit().putString(KEY_CATEGORIES, JSONArray(categories).toString()).apply()
    }

    companion object {
        private const val KEY_CATEGORIES = "categories"
        private val DEFAULTS = listOf("音乐", "小说", "亲子", "知乎", "软件")
    }
}
