package com.a2heng.androc

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.util.regex.Pattern

/** 有没有 UI 都要跑的更新检查（Activity 和闹钟接收器共用）。
 *  不引入新依赖：HttpURLConnection + 系统的 org.json。 */
object UpdateCheck {
    /** 发布 launcher APK 的仓库（releases 带 .apk）。 */
    const val LAUNCHER_REPO = "xiehuihui/androc"

    /** opencode 二进制的仓库（和 Activity 用的一致）。 */
    const val OPENCODE_REPO = "anomalyco/opencode"

    private val VERSION = Pattern.compile("(\\d+\\.\\d+(?:\\.\\d+)?)")

    @JvmStatic
    fun fetchJson(url: String): String? = try {
        val c = URL(url).openConnection() as HttpURLConnection
        c.setRequestProperty("User-Agent", "androc")
        c.setRequestProperty("Accept", "application/vnd.github+json")
        c.connectTimeout = 10000
        c.readTimeout = 10000
        val sb = StringBuilder()
        BufferedReader(InputStreamReader(c.inputStream)).use { br ->
            var line = br.readLine()
            while (line != null) {
                sb.append(line)
                line = br.readLine()
            }
        }
        sb.toString()
    } catch (_: Exception) {
        null
    }

    /** 文本里第一个 "X.Y[.Z]"；没有就 null。 */
    @JvmStatic
    fun parseVer(s: String?): String? {
        if (s == null) return null
        val m = VERSION.matcher(s)
        return if (m.find()) m.group(1) else null
    }

    /** 比较版本：a 更大返回 >0，相等 0，更小 <0。 */
    @JvmStatic
    fun cmpVer(a: String, b: String): Int = try {
        val pa = a.split(".")
        val pb = b.split(".")
        var result = 0
        for (i in 0 until maxOf(pa.size, pb.size)) {
            val x = if (i < pa.size) pa[i].toInt() else 0
            val y = if (i < pb.size) pb[i].toInt() else 0
            if (x != y) {
                result = x - y
                break
            }
        }
        result
    } catch (_: Exception) {
        0
    }

    /** launcher 的 release 通道。Androc 用 v0.x.y 的 tag。 */
    internal fun launcherChannel(): String = "v0."

    /** 这个 App 用的 runtime opencode 大版本：v1 是 1.x，v2 是 2.x。 */
    internal fun runtimeMajor(): Int = if (BuildConfig.V2) 2 else 1

    /** 该大版本分支内最新的 runtime release。 */
    internal fun runtimeRelease(): JSONObject? {
        val j = fetchJson("https://api.github.com/repos/$OPENCODE_REPO/releases?per_page=100")
            ?: return null
        try {
            val list = JSONArray(j)
            for (i in 0 until list.length()) {
                val o = list.optJSONObject(i) ?: continue
                if (o.optBoolean("draft") || o.optBoolean("prerelease")) continue
                val tag = parseVer(o.optString("tag_name", "")) ?: continue
                if (tag.split(".")[0].toInt() != runtimeMajor()) continue
                return o
            }
        } catch (_: Exception) {
        }
        return null
    }

    data class RuntimeAsset(
        @JvmField val version: String,
        @JvmField val name: String,
        @JvmField val url: String,
        @JvmField val sha256: String,
        @JvmField val size: Long,
    )

    @JvmStatic
    fun opencodeRuntimeAsset(): RuntimeAsset? {
        val o = runtimeRelease() ?: return null
        try {
            val tag = parseVer(o.optString("tag_name", "")) ?: return null
            val assets = o.optJSONArray("assets") ?: return null
            for (i in 0 until assets.length()) {
                val a = assets.optJSONObject(i) ?: continue
                val name = a.optString("name", "")
                if (name != "opencode-linux-arm64-musl.tar.gz") continue
                val url = a.optString("browser_download_url", "")
                var digest = a.optString("digest", "")
                if (digest.startsWith("sha256:")) digest = digest.substring(7)
                val size = a.optLong("size", 0)
                if (url.isEmpty() || digest.isEmpty() || size <= 0) return null
                return RuntimeAsset(tag, name, url, digest, size)
            }
        } catch (_: Exception) {
            return null
        }
        return null
    }

    /** 该分支 opencode 二进制的最新 tag（"X.Y.Z" 或 null）。 */
    @JvmStatic
    fun latestOpencode(): String? {
        val o = runtimeRelease() ?: return null
        return try {
            parseVer(o.optString("tag_name", ""))
        } catch (_: Exception) {
            null
        }
    }

    /** 该通道的 launcher release：[tag, urlApk]，没有 .apk 就 null。 */
    @JvmStatic
    fun launcherRelease(): Array<String>? {
        val j = fetchJson("https://api.github.com/repos/$LAUNCHER_REPO/releases?per_page=30")
            ?: return null
        try {
            val list = JSONArray(j)
            for (i in 0 until list.length()) {
                val o = list.optJSONObject(i) ?: continue
                if (o.optBoolean("draft") || o.optBoolean("prerelease")) continue
                val rawTag = o.optString("tag_name", "")
                if (!rawTag.startsWith(launcherChannel())) continue
                val tag = parseVer(rawTag) ?: continue
                // 0.9.7 起是单一 APK：androc-<tag>.apk；旧版命名作为兜底。
                var apk: String? = null
                var fallback: String? = null
                val assets = o.optJSONArray("assets")
                if (assets != null) {
                    for (k in 0 until assets.length()) {
                        val a = assets.optJSONObject(k) ?: continue
                        val name = a.optString("name", "")
                        val url = a.optString("browser_download_url", "")
                        if (url.isEmpty() || !name.endsWith(".apk")) continue
                        if (name == "androc-$tag.apk" || name == "androc-${rawTag.removePrefix("v")}.apk") {
                            apk = url
                            break
                        }
                        if (fallback == null && !name.contains("-ui.apk") && !name.contains("-apk.apk")) {
                            fallback = url
                        }
                    }
                }
                if (apk == null) apk = fallback
                if (apk != null) return arrayOf(tag, apk)
            }
        } catch (_: Exception) {
            return null
        }
        return null
    }

    /** 这个 APK 的 versionName（读不到就是 ""）。 */
    @JvmStatic
    fun appVersion(ctx: Context): String = try {
        ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: ""
    } catch (_: Exception) {
        ""
    }

    @JvmStatic
    fun p(c: Context): SharedPreferences = c.getSharedPreferences("app", Context.MODE_PRIVATE)
}
