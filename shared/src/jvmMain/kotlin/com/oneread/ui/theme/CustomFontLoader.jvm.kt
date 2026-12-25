package com.oneread.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.platform.Font
import com.oneread.database.FontFamilyChoice
import java.io.File

@Composable
actual fun rememberCustomFontFamily(fontChoice: FontFamilyChoice, customFontPath: String?): FontFamily {
    return remember(fontChoice, customFontPath) {
        if (fontChoice == FontFamilyChoice.CUSTOM_FILE && !customFontPath.isNullOrBlank()) {
            val file = File(customFontPath)
            if (file.exists() && file.isFile) {
                runCatching {
                    FontFamily(Font(file = file))
                }.getOrDefault(FontFamily.Serif)
            } else {
                FontFamily.Serif
            }
        } else {
            fontChoice.toComposeFontFamily()
        }
    }
}
