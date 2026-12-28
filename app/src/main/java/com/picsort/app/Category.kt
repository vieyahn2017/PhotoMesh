package com.picsort.app

/** 分类来源 */
enum class CategorySource {
    /** 文件夹里已存在的「当前文件夹名_分类」子文件夹 */
    FOLDER,

    /** 内置默认分类 */
    DEFAULT,

    /** 用户自己新增的分类 */
    USER
}

data class Category(
    val name: String,
    val source: CategorySource
)
