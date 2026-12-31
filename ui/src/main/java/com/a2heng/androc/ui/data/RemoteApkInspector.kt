package com.a2heng.androc.ui.data

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.zip.Inflater

/**
 * APK 元信息读取：只通过 HTTP Range 读 ZIP 尾部的中央目录、本地文件头、
 * AndroidManifest.xml，不下载整个 APK。
 */
internal object RemoteApkInspector {
    suspend fun inspectPath(client: OcClient, path: String): ApkInfo =
        inspect { start, end -> client.readFileRange(path, start, end) }

    suspend fun inspectBlob(client: OcClient, blobId: String): ApkInfo =
        inspect { start, end -> client.blobContentRange(blobId, start, end) }

    /** 已下载到本地的 APK：直接按范围读取本地文件，不需要服务器连接。 */
    suspend fun inspectLocal(file: java.io.File): ApkInfo {
        if (!file.isFile) throw IOException("文件不存在")
        val total = file.length()
        return inspect { start, end ->
            if (total == 0L && start == 0L && end == 0L) {
                return@inspect RemoteRangeChunk("", ByteArray(0), 0L)
            }
            if (start < 0L || end < start || end >= total) throw IOException("读取范围无效")
            val len = end - start + 1L
            if (len > 32L * 1024 * 1024) throw IOException("读取范围过大")
            val buf = ByteArray(len.toInt())
            java.io.RandomAccessFile(file, "r").use { raf ->
                raf.seek(start)
                raf.readFully(buf)
            }
            RemoteRangeChunk("", buf, total)
        }
    }

    private data class CentralEntry(
        val name: String,
        val method: Int,
        val compressedSize: Long,
        val localOffset: Long,
    )

    private suspend fun inspect(read: suspend (Long, Long) -> RemoteRangeChunk): ApkInfo {
        val probe = read(0, 0)
        val totalSize = probe.totalSize
        if (totalSize < 22L) throw IOException("不是有效的 APK 文件")

        val tailLen = minOf(totalSize, 22L + 65_535L + 64L)
        val tailStart = totalSize - tailLen
        val tail = if (tailLen <= 1L) probe.bytes else read(tailStart, totalSize - 1).bytes
        var eocd = -1
        for (i in tail.size - 22 downTo 0) {
            if (le32(tail, i) == 0x06054b50L) {
                eocd = i
                break
            }
        }
        if (eocd < 0) throw IOException("APK 中央目录缺失")
        val entriesTotal = le16(tail, eocd + 10)
        val cdSize = le32(tail, eocd + 12)
        val cdOffset = le32(tail, eocd + 16)
        if (cdSize <= 0L || cdSize > 32L * 1024 * 1024 || cdOffset < 0L || cdOffset + cdSize > totalSize) {
            throw IOException("APK 中央目录无效")
        }

        val cdBytes: ByteArray = if (cdOffset >= tailStart) {
            val from = (cdOffset - tailStart).toInt()
            val to = (from + cdSize).toInt().coerceAtMost(tail.size)
            tail.copyOfRange(from, to)
        } else {
            read(cdOffset, cdOffset + cdSize - 1).bytes
        }

        var manifest: CentralEntry? = null
        var count = 0
        var p = 0
        while (p + 46 <= cdBytes.size && count < entriesTotal) {
            if (le32(cdBytes, p) != 0x02014b50L) break
            val method = le16(cdBytes, p + 10)
            val compressed = le32(cdBytes, p + 20)
            val nameLen = le16(cdBytes, p + 28)
            val extraLen = le16(cdBytes, p + 30)
            val commentLen = le16(cdBytes, p + 32)
            val localOffset = le32(cdBytes, p + 42)
            val end = p + 46 + nameLen + extraLen + commentLen
            if (end > cdBytes.size) break
            val name = String(cdBytes, p + 46, nameLen, Charsets.UTF_8)
            if (name == "AndroidManifest.xml") {
                manifest = CentralEntry(name, method, compressed, localOffset)
            }
            p = end
            count++
        }

        val parsed = manifest?.let { entry ->
            if (entry.compressedSize < 0L || entry.compressedSize > 8L * 1024 * 1024) {
                throw IOException("APK 清单过大")
            }
            val localHeader = read(entry.localOffset, entry.localOffset + 29).bytes
            if (localHeader.size < 30 || le32(localHeader, 0) != 0x04034b50L) {
                throw IOException("APK 清单头无效")
            }
            val localNameLen = le16(localHeader, 26)
            val localExtraLen = le16(localHeader, 28)
            val dataStart = entry.localOffset + 30L + localNameLen + localExtraLen
            val compressed = if (entry.compressedSize == 0L) {
                ByteArray(0)
            } else {
                read(dataStart, dataStart + entry.compressedSize - 1).bytes
            }
            when (entry.method) {
                0 -> compressed
                8 -> inflateRaw(compressed)
                else -> throw IOException("不支持的 APK 清单压缩方式")
            }
        }?.let(::parseBinaryManifest) ?: ParsedManifest()

        val label = parsed.label.trim()
        val pkg = parsed.packageName.trim()
        return ApkInfo(
            label = label.ifBlank { pkg.substringAfterLast('.').replaceFirstChar { it.uppercase() } },
            packageName = pkg,
            versionName = parsed.versionName.trim(),
            versionCode = parsed.versionCode,
            minSdk = parsed.minSdk,
            targetSdk = parsed.targetSdk,
            permissions = parsed.permissions,
            sizeBytes = totalSize,
            entryCount = count,
        )
    }

    private fun inflateRaw(data: ByteArray): ByteArray {
        val inflater = Inflater(true)
        try {
            val out = ByteArrayOutputStream()
            val buf = ByteArray(16 * 1024)
            inflater.setInput(data)
            while (!inflater.finished()) {
                val n = inflater.inflate(buf)
                if (n > 0) {
                    out.write(buf, 0, n)
                    if (out.size() > 8 * 1024 * 1024) throw IOException("APK 清单解压后过大")
                } else if (inflater.needsInput() || inflater.needsDictionary()) {
                    break
                }
            }
            return out.toByteArray()
        } finally {
            inflater.end()
        }
    }

    private data class ParsedManifest(
        val label: String = "",
        val packageName: String = "",
        val versionName: String = "",
        val versionCode: Long = 0L,
        val minSdk: Int = 0,
        val targetSdk: Int = 0,
        val permissions: List<String> = emptyList(),
    )

    private data class Attr(val string: String?, val number: Long?)

    private fun parseBinaryManifest(data: ByteArray): ParsedManifest {
        var label = ""
        var packageName = ""
        var versionName = ""
        var versionCode = 0L
        var minSdk = 0
        var targetSdk = 0
        val permissions = LinkedHashSet<String>()
        val strings = ArrayList<String>()
        var p = u16(data, 2)
        while (p + 8 <= data.size) {
            val type = u16(data, p)
            val headerSize = u16(data, p + 2)
            val size = u32(data, p + 4).toInt()
            if (size <= 0 || p + size > data.size) break
            when (type) {
                0x0001 -> parseStringPool(data, p, headerSize, strings)
                0x0102 -> {
                    if (p + 36 <= data.size) {
                        val elemName = stringAt(strings, u32(data, p + 20).toInt())
                        val attrStart = u16(data, p + 24)
                        val attrSize = u16(data, p + 26).coerceAtLeast(20)
                        val attrCount = u16(data, p + 28)
                        val attrs = HashMap<String, Attr>()
                        val attrsBase = p + 16 + attrStart
                        for (i in 0 until attrCount) {
                            val a = attrsBase + i * attrSize
                            if (a + 20 > data.size) break
                            val name = stringAt(strings, u32(data, a + 4).toInt())
                            val rawValue = u32(data, a + 8)
                            val dataType = data[a + 15].toInt() and 0xFF
                            val dataValue = u32(data, a + 16)
                            val str = when {
                                rawValue != 0xFFFFFFFFL && rawValue <= Int.MAX_VALUE ->
                                    stringAt(strings, rawValue.toInt())
                                dataType == 0x03 && dataValue <= Int.MAX_VALUE ->
                                    stringAt(strings, dataValue.toInt())
                                else -> null
                            }
                            val num = when (dataType) {
                                0x10, 0x11, 0x12 -> dataValue
                                else -> null
                            }
                            attrs[name] = Attr(str, num)
                        }
                        fun str(name: String): String? = attrs[name]?.string ?: attrs[name]?.number?.toString()
                        fun int(name: String): Int = (attrs[name]?.number ?: attrs[name]?.string?.toLongOrNull() ?: 0L).toInt()
                        when (elemName) {
                            "manifest" -> {
                                packageName = str("package").orEmpty()
                                versionName = str("versionName").orEmpty()
                                versionCode = attrs["versionCode"]?.number
                                    ?: attrs["versionCode"]?.string?.toLongOrNull() ?: 0L
                            }
                            "uses-sdk" -> {
                                minSdk = int("minSdkVersion")
                                targetSdk = int("targetSdkVersion")
                            }
                            "application" -> label = str("label").orEmpty()
                            "uses-permission", "uses-permission-sdk-23" -> {
                                str("name")?.takeIf { it.isNotBlank() }?.let(permissions::add)
                            }
                        }
                    }
                }
            }
            p += size
        }
        return ParsedManifest(
            label = label,
            packageName = packageName,
            versionName = versionName,
            versionCode = versionCode,
            minSdk = minSdk,
            targetSdk = targetSdk,
            permissions = permissions.toList(),
        )
    }

    private fun parseStringPool(
        data: ByteArray,
        p: Int,
        headerSize: Int,
        out: MutableList<String>,
    ) {
        if (p + headerSize > data.size) return
        val count = u32(data, p + 8).toInt().coerceAtLeast(0)
        val flags = u32(data, p + 16).toInt()
        val stringsStart = u32(data, p + 20).toInt()
        val utf8 = (flags and (1 shl 8)) != 0
        val offsets = p + headerSize
        val base = p + stringsStart
        for (i in 0 until count) {
            val offPos = offsets + i * 4
            if (offPos + 4 > data.size) break
            var q = base + u32(data, offPos).toInt()
            if (q < 0 || q >= data.size) {
                out.add("")
                continue
            }
            if (utf8) {
                var r = readUtf8Len(data, q)
                q = r.second
                r = readUtf8Len(data, q)
                q = r.second
                val n = r.first.coerceAtLeast(0)
                out.add(if (q + n <= data.size) String(data, q, n, Charsets.UTF_8) else "")
            } else {
                var n = u16(data, q)
                q += 2
                if ((n and 0x8000) != 0) {
                    n = ((n and 0x7FFF) shl 16) or u16(data, q)
                    q += 2
                }
                val bytes = n * 2
                out.add(if (q >= 0 && q + bytes <= data.size) String(data, q, bytes, Charsets.UTF_16LE) else "")
            }
        }
    }

    private fun readUtf8Len(data: ByteArray, pos: Int): Pair<Int, Int> {
        if (pos >= data.size) return 0 to pos
        val b = data[pos].toInt() and 0xFF
        return if ((b and 0x80) == 0) {
            b to pos + 1
        } else if (pos + 1 < data.size) {
            (((b and 0x7F) shl 8) or (data[pos + 1].toInt() and 0xFF)) to pos + 2
        } else {
            0 to pos + 1
        }
    }

    private fun stringAt(strings: List<String>, index: Int): String =
        if (index in strings.indices) strings[index] else ""

    private fun u16(data: ByteArray, off: Int): Int {
        if (off < 0 || off + 2 > data.size) return 0
        return (data[off].toInt() and 0xFF) or ((data[off + 1].toInt() and 0xFF) shl 8)
    }

    private fun u32(data: ByteArray, off: Int): Long {
        if (off < 0 || off + 4 > data.size) return 0L
        return (data[off].toLong() and 0xFF) or
            ((data[off + 1].toLong() and 0xFF) shl 8) or
            ((data[off + 2].toLong() and 0xFF) shl 16) or
            ((data[off + 3].toLong() and 0xFF) shl 24)
    }

    private fun le16(data: ByteArray, off: Int): Int = u16(data, off)
    private fun le32(data: ByteArray, off: Int): Long = u32(data, off)
}
