package com.picsort.app

import android.net.Uri

/** 文件夹里的一张图片（同一棵 SAF 目录树下） */
data class ImageItem(
    val uri: Uri,
    val docId: String,
    val name: String,
    val size: Long,
    val mime: String?
)
