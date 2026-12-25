package com.oneread.ui.components

import android.graphics.BitmapFactory
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import java.io.File

@Composable
actual fun rememberLocalImageBitmap(path: String?): ImageBitmap? {
    return remember(path) {
        if (path.isNullOrBlank()) return@remember null
        val f = File(path)
        if (!f.exists() || !f.isFile) return@remember null
        runCatching { BitmapFactory.decodeFile(f.absolutePath)?.asImageBitmap() }.getOrNull()
    }
}
