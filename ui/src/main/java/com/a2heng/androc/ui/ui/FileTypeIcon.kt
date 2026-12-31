package com.a2heng.androc.ui.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import top.yukonga.miuix.kmp.squircle.squircleSurface
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Book
import top.yukonga.miuix.kmp.icon.symbol.Compress
import top.yukonga.miuix.kmp.icon.symbol.Data
import top.yukonga.miuix.kmp.icon.symbol.Document
import top.yukonga.miuix.kmp.icon.symbol.File
import top.yukonga.miuix.kmp.icon.symbol.Folder
import top.yukonga.miuix.kmp.icon.symbol.GeneratePdf
import top.yukonga.miuix.kmp.icon.symbol.HtmlViewer
import top.yukonga.miuix.kmp.icon.symbol.Image
import top.yukonga.miuix.kmp.icon.symbol.Install
import top.yukonga.miuix.kmp.icon.symbol.Music1
import top.yukonga.miuix.kmp.icon.symbol.Notes
import top.yukonga.miuix.kmp.icon.symbol.OpenWithOtherApp
import top.yukonga.miuix.kmp.icon.symbol.Ppt
import top.yukonga.miuix.kmp.icon.symbol.Translate
import top.yukonga.miuix.kmp.icon.symbol.Video
import top.yukonga.miuix.kmp.symbol.Symbol
import top.yukonga.miuix.kmp.symbol.VariableSymbol
import top.yukonga.miuix.kmp.theme.MiuixTheme

private enum class FileKind {
    Image, Audio, Video, Markdown, Pdf, Word, Sheet, Slides,
    Archive, Code, Html, Font, Apk, Text, File,
}

private data class FileVisual(
    val icon: VariableSymbol,
    val light: Color,
    val dark: Color,
)

// 固定彩色板（不随主题色变化）：浅色/深色各一套，全部为有明确色相的彩色，不含灰/近黑白。
private val VisualFolder = FileVisual(MiuixIcons.Symbol.Folder, Color(0xFFD97706), Color(0xFFFBBF24))
private val VisualImage = FileVisual(MiuixIcons.Symbol.Image, Color(0xFF16A34A), Color(0xFF4ADE80))
private val VisualAudio = FileVisual(MiuixIcons.Symbol.Music1, Color(0xFFDB2777), Color(0xFFF472B6))
private val VisualVideo = FileVisual(MiuixIcons.Symbol.Video, Color(0xFF7C3AED), Color(0xFFA78BFA))
private val VisualMarkdown = FileVisual(MiuixIcons.Symbol.Book, Color(0xFF4F46E5), Color(0xFF818CF8))
private val VisualPdf = FileVisual(MiuixIcons.Symbol.GeneratePdf, Color(0xFFDC2626), Color(0xFFF87171))
private val VisualWord = FileVisual(MiuixIcons.Symbol.Document, Color(0xFF2563EB), Color(0xFF60A5FA))
private val VisualSheet = FileVisual(MiuixIcons.Symbol.Data, Color(0xFF0D9488), Color(0xFF2DD4BF))
private val VisualSlides = FileVisual(MiuixIcons.Symbol.Ppt, Color(0xFFEA580C), Color(0xFFFB923C))
private val VisualArchive = FileVisual(MiuixIcons.Symbol.Compress, Color(0xFF9A3412), Color(0xFFFDBA74))
private val VisualCode = FileVisual(MiuixIcons.Symbol.Install, Color(0xFF0891B2), Color(0xFF22D3EE))
private val VisualHtml = FileVisual(MiuixIcons.Symbol.HtmlViewer, Color(0xFFE44D26), Color(0xFFFF8A65))
private val VisualFont = FileVisual(MiuixIcons.Symbol.Translate, Color(0xFF9333EA), Color(0xFFC084FC))
private val VisualApk = FileVisual(MiuixIcons.Symbol.OpenWithOtherApp, Color(0xFF65A30D), Color(0xFFA3E635))
private val VisualText = FileVisual(MiuixIcons.Symbol.Notes, Color(0xFF0284C7), Color(0xFF38BDF8))
private val VisualFile = FileVisual(MiuixIcons.Symbol.File, Color(0xFFC026D3), Color(0xFFE879F9))

private val ImageExts = setOf(
    "png", "jpg", "jpeg", "jfif", "gif", "webp", "bmp", "svg", "ico", "heic", "heif",
    "avif", "tif", "tiff", "psd", "raw", "dng", "cr2", "nef", "arw",
)
private val AudioExts = setOf(
    "mp3", "wav", "flac", "m4a", "aac", "ogg", "oga", "opus", "wma", "ape",
    "aiff", "aif", "alac", "mid", "midi", "amr", "mka",
)
private val VideoExts = setOf(
    "mp4", "mkv", "webm", "mov", "avi", "m4v", "3gp", "3g2", "ts", "m2ts",
    "mpg", "mpeg", "flv", "wmv", "ogv", "rmvb",
)
private val MarkdownExts = setOf("md", "markdown", "mdx", "mdown", "mkd")
private val PdfExts = setOf("pdf", "xps", "epub")
private val WordExts = setOf("doc", "docx", "odt", "rtf", "pages", "wps")
private val SheetExts = setOf("xls", "xlsx", "ods", "csv", "tsv", "numbers", "et")
private val SlidesExts = setOf("ppt", "pptx", "odp", "key", "dps")
private val ArchiveExts = setOf(
    "zip", "rar", "7z", "tar", "gz", "tgz", "bz2", "tbz2", "xz", "txz", "zst",
    "lz4", "cab", "iso", "jar", "war", "apkg",
)
private val HtmlExts = setOf("html", "htm", "xhtml", "xht")
private val CodeExts = setOf(
    "js", "mjs", "cjs", "jsx", "ts", "tsx", "json", "json5", "xml", "yaml", "yml",
    "toml", "ini", "cfg", "conf", "properties", "env", "py", "pyi", "rs", "kt", "kts",
    "java", "c", "h", "cc", "cpp", "cxx", "hpp", "hh", "cs", "go", "sh", "bash",
    "zsh", "fish", "ps1", "bat", "cmd", "sql", "css", "scss", "sass", "less",
    "vue", "svelte", "dart", "swift", "rb", "php", "lua", "r", "m", "mm",
    "gradle", "groovy", "pl", "asm", "s", "proto", "graphql", "gql", "cmake",
)
private val FontExts = setOf("ttf", "otf", "ttc", "woff", "woff2", "eot")
private val ApkExts = setOf("apk", "apks", "xapk", "aab")
private val TextExts = setOf("txt", "log", "nfo", "csv", "tsv", "readme", "license")

/** 文件列表第二行：体积 · 修改时间（类型由图标和文件名表达，不再重复）。 */
internal fun fsEntryInfo(entry: com.a2heng.androc.ui.data.FsEntry): String {
    if (entry.isDir) return "文件夹"
    val parts = mutableListOf<String>()
    entry.size?.let { parts += formatFsSize(it) }
    entry.mtime?.let { parts += formatFsTime(it) }
    // 文件先渲染色子行占位，避免元数据到达时整行突然长高/跳出
    return if (parts.isEmpty()) "…" else parts.joinToString(" · ")
}

private fun formatFsSize(bytes: Long): String {
    if (bytes < 1024) return "$bytes B"
    val kb = bytes / 1024.0
    if (kb < 1024) return formatFsUnit(kb, "KB")
    val mb = kb / 1024.0
    if (mb < 1024) return formatFsUnit(mb, "MB")
    return formatFsUnit(mb / 1024.0, "GB")
}

private fun formatFsUnit(value: Double, unit: String): String {
    val text = if (value >= 100 || kotlin.math.abs(value - value.toLong()) < 0.05) {
        String.format(java.util.Locale.US, "%.0f", value)
    } else {
        String.format(java.util.Locale.US, "%.1f", value)
    }
    return "$text $unit"
}

internal fun formatFsTime(ms: Long): String =
    java.time.Instant.ofEpochMilli(ms)
        .atZone(java.time.ZoneId.systemDefault())
        .format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))

private fun fileKindOf(path: String): FileKind {
    val name = path.trimEnd('/').substringAfterLast('/').lowercase()
    if (name.isBlank()) return FileKind.File
    val ext = if (name.contains('.')) name.substringAfterLast('.', "") else ""
    return when {
        ext in ImageExts -> FileKind.Image
        ext in AudioExts -> FileKind.Audio
        ext in VideoExts -> FileKind.Video
        ext in MarkdownExts -> FileKind.Markdown
        ext in PdfExts -> FileKind.Pdf
        ext in WordExts -> FileKind.Word
        ext in SheetExts -> FileKind.Sheet
        ext in SlidesExts -> FileKind.Slides
        ext in ArchiveExts -> FileKind.Archive
        ext in HtmlExts -> FileKind.Html
        ext in CodeExts -> FileKind.Code
        ext in FontExts -> FileKind.Font
        ext in ApkExts -> FileKind.Apk
        ext in TextExts -> FileKind.Text
        name.startsWith("readme") || name.startsWith("license") ||
            name.startsWith("changelog") || name.startsWith("agents") -> FileKind.Text
        else -> FileKind.File
    }
}

private fun fileVisual(path: String): FileVisual {
    val kind = fileKindOf(path)
    return when (kind) {
        FileKind.Image -> VisualImage
        FileKind.Audio -> VisualAudio
        FileKind.Video -> VisualVideo
        FileKind.Markdown -> VisualMarkdown
        FileKind.Pdf -> VisualPdf
        FileKind.Word -> VisualWord
        FileKind.Sheet -> VisualSheet
        FileKind.Slides -> VisualSlides
        FileKind.Archive -> VisualArchive
        FileKind.Code -> VisualCode
        FileKind.Html -> VisualHtml
        FileKind.Font -> VisualFont
        FileKind.Apk -> VisualApk
        FileKind.Text -> VisualText
        FileKind.File -> VisualFile
    }
}

/**
 * 文件列表图标：按扩展名选 Miuix 开源图标（图像/音频/视频/Markdown/PDF/Office/压缩包/代码/字体/APK…），
 * 放在同色浅底圆角块里；文件夹继续用主题色文件夹图标。
 */
@Composable
fun FileTypeIcon(
    path: String,
    isDir: Boolean,
    modifier: Modifier = Modifier,
    size: Dp = 32.dp,
) {
    val visual = if (isDir) VisualFolder else fileVisual(path)
    val dark = MiuixTheme.colorScheme.background.luminanceIsDark()
    val tint = if (dark) visual.dark else visual.light
    Box(
        modifier = modifier
            .size(size)
            .squircleSurface(
                color = tint.copy(alpha = if (dark) 0.20f else 0.14f),
                cornerRadius = 16.dp,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Symbol(
            visual.icon,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(size * 0.60f),
        )
    }
}
