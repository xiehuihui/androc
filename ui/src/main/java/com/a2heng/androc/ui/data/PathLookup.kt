package com.a2heng.androc.ui.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 主线程维护按路径缓存。一次查询中每个父目录只列一次，只留候选项的结果。 */
internal class PathLookup(private val now: () -> Long = System::currentTimeMillis) {
    private data class Hit(val info: FsPathInfo?, val at: Long)
    private val cache = mutableMapOf<String, Hit>()
    private var generation = 0

    fun invalidate() {
        generation++
        cache.clear()
    }

    suspend fun lookup(
        queries: List<String>,
        resolve: (String) -> String?,
        list: suspend (String) -> List<FsEntry>,
    ): Map<String, FsPathInfo> {
        val start = generation
        val time = now()
        val found = mutableMapOf<String, FsPathInfo>()
        val groups = mutableMapOf<String, MutableMap<String, MutableList<String>>>()
        for (query in queries) {
            val normalized = resolve(query) ?: continue
            val path = normalized.trimEnd('/')
            if (normalized == "/" || drive.matches(path)) {
                found[query] = FsPathInfo("$path/", true)
                continue
            }
            val hit = cache[path]
            if (hit != null && time - hit.at in 0..(if (hit.info == null) 5_000L else 60_000L)) {
                if (hit.info != null) found[query] = hit.info
                continue
            }
            val name = path.substringAfterLast('/')
            if (name.isBlank()) continue
            val parent = path.substringBeforeLast('/', "").let {
                if (path.startsWith("/") && it.isEmpty() || drive.matches(it)) "$it/" else it
            }
            groups.getOrPut(parent) { mutableMapOf() }.getOrPut(name) { mutableListOf() }.add(query)
        }
        for ((parent, targets) in groups) {
            val matches = try {
                withContext(Dispatchers.IO) {
                    val foundTypes = mutableMapOf<String, Boolean>()
                    for (entry in list(parent)) {
                        val name = normPath(entry.path).trimEnd('/').substringAfterLast('/')
                        if (name in targets) foundTypes[name] = entry.isDir
                        if (foundTypes.size == targets.size) break
                    }
                    foundTypes
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // 列目录失败不代表文件不存在，不写负缓存。
                continue
            }
            if (generation != start) return emptyMap()
            val at = now()
            for ((name, aliases) in targets) {
                val path = if (parent.isEmpty() || parent.endsWith('/')) parent + name else "$parent/$name"
                val info = matches[name]?.let { FsPathInfo(path, it) }
                if (cache.size >= 512) cache.clear()
                cache[path] = Hit(info, at)
                if (info != null) for (alias in aliases) found[alias] = info
            }
        }
        return if (start == generation) found else emptyMap()
    }

    private companion object {
        val drive = Regex("^[A-Za-z]:$")
    }
}
