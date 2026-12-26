package com.a2heng.androc

import android.content.Context
import android.content.SharedPreferences
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.system.Os
import android.system.OsConstants
import android.util.Log
import org.json.JSONObject
import java.io.BufferedReader
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.FileWriter
import java.io.IOException
import java.io.InputStream
import java.io.InputStreamReader
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.InetAddress
import java.net.URL
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.SecureRandom
import java.util.Base64
import java.util.LinkedHashMap
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit

object LocalRuntime {
    private const val TAG = "OpenCodeLocal"
    private val LOCK = Any()
    private const val PREF = "app"
    private val SDCARD_LOCK = Any()

    @Volatile
    private var process: Process? = null

    @Volatile
    private var activeBinPath: String? = null

    /**
     * runtime 的 HOME 目录。解析成规范形式（/data/data/...），
     * 与服务端返回的路径一致；/data/user/0 和 /data/data 是同一处，
     * 但 UI 是按字符串比较的，不一致会丢掉会话。
     */
    @JvmStatic
    fun homeDir(ctx: Context): File {
        val home = File(ctx.filesDir, "home")
        return try {
            home.canonicalFile
        } catch (_: IOException) {
            home
        }
    }

    /** 项目根目录；服务端以它为 cwd 启动。 */
    @JvmStatic
    fun workspaceDir(ctx: Context): File {
        val w = File(homeDir(ctx), "workspace")
        try {
            mkdirs(w)
        } catch (_: IOException) {
        }
        return w
    }

    /**
     * 清理不是项目却意外变成 git 仓库的目录。
     * 真实案例：opencode 打开了全局项目（~/toolchain），把 366 MB 的 SDK/Gradle 版本化了。
     */
    private fun cleanManagedGit(ctx: Context) {
        val home = homeDir(ctx)
        deleteGit(File(home, "toolchain"))
        deleteGit(File(home.parentFile, "usr"))
        cleanAutoGit(File(home, "workspace"))
        cleanAutoGit(home)
        cleanAutoGit(File(home, "projects"))
        cleanAutoGit(File(home, ".config"))
        cleanAutoGit(File(home, ".local"))
    }

    /**
     * 启动时的安全清理：旧临时文件、Gradle 日志、下载的 .deb。
     * 不碰共享缓存，也不碰项目的构建产物。
     */
    private fun pruneTransientCaches(ctx: Context) {
        val home = homeDir(ctx)
        val cutoff = System.currentTimeMillis() - 7L * 24 * 3600 * 1000
        pruneOlder(File(home, ".cache/tmp"), cutoff)
        pruneOlder(File(home, ".local/share/opencode/log"), cutoff)
        pruneOlder(File(home, "toolchain/gradle-home/daemon"), cutoff)
        val archives = File(home.parentFile, "usr/var/cache/apt/archives")
        archives.listFiles()?.forEach { f ->
            if (f.isFile && f.name.endsWith(".deb")) f.delete()
        }
        deleteTree(File(home, "toolchain.tmp"))
    }

    private fun pruneOlder(dir: File, cutoff: Long) {
        val kids = dir.listFiles() ?: return
        for (f in kids) {
            if (f.isDirectory) {
                pruneOlder(f, cutoff)
                if (f.list()?.isEmpty() == true) f.delete()
            } else if (f.lastModified() < cutoff) {
                f.delete()
            }
        }
    }

    /**
     * 删除旧版本生成的软链 rootfs。opencode v2 服务端不列 symlink，
     * 那个目录只会显示成空根目录。只有所有子项都是链接时才删：
     * 用户往里放了真东西就保留。
     */
    private fun pruneGeneratedRootfs(ctx: Context) {
        val rf = File(homeDir(ctx), "rootfs")
        val kids = rf.listFiles()
        if (kids.isNullOrEmpty()) return
        for (kid in kids) {
            try {
                if (!OsConstants.S_ISLNK(Os.lstat(kid.absolutePath).st_mode)) return
            } catch (_: Exception) {
                return
            }
        }
        deleteTree(rf)
        Log.i(TAG, "rootfs de enlaces retirado: $rf")
    }

    private fun deleteGit(dir: File) {
        val git = File(dir, ".git")
        if (!git.isDirectory) return
        deleteTree(git)
        Log.i(TAG, "repo accidental retirado: $git")
    }

    /** 删除空的、或者我们自动提交留下的 .git。 */
    private fun cleanAutoGit(dir: File) {
        val git = File(dir, ".git")
        if (!git.isDirectory) return
        var auto = !hasGitCommit(dir)
        if (!auto) {
            try {
                val msg = String(
                    Files.readAllBytes(File(git, "COMMIT_EDITMSG").toPath()),
                    StandardCharsets.UTF_8,
                )
                auto = msg.startsWith("Androc project:")
            } catch (_: Exception) {
            }
        }
        if (auto) {
            deleteTree(git)
            Log.i(TAG, "repo automatico retirado: $git")
        }
    }

    private fun deleteTree(f: File) {
        f.listFiles()?.forEach { deleteTree(it) }
        f.delete()
    }

    private fun hasGitCommit(dir: File): Boolean {
        val refs = File(dir, ".git/refs/heads").listFiles()
        if (!refs.isNullOrEmpty()) return true
        val packed = File(dir, ".git/packed-refs")
        return packed.isFile && packed.length() > 0
    }

    /**
     * 把 /storage/emulated/0 以 bind mount 挂进 HOME 的 "sdcard"，
     * 项目选择器就能显示干净的 ~/sdcard/... 路径而不是带 ".." 的路径。
     * 必须是 bind mount 而不是软链：opencode 服务端不列 symlink。
     * 没有 root 时什么都不做；oc-early.js 有相对路径的兜底。
     */
    @JvmStatic
    fun ensureSdcardMount(ctx: Context) {
        synchronized(SDCARD_LOCK) {
            val dir = File(homeDir(ctx), "sdcard")
            val path = dir.absolutePath
            val q = "'" + path.replace("'", "'\\''") + "'"
            val cmd = "p=$q; " +
                "if grep -qF \" \$p \" /proc/mounts; then echo ok; exit 0; fi; " +
                "umount \"\$p\" 2>/dev/null; " +
                "if [ -L \"\$p\" ]; then rm -f \"\$p\"; fi; " +
                "if [ -d \"\$p\" ] && [ -n \"\$(ls -A \"\$p\" 2>/dev/null | head -n 1)\" ]; then " +
                "echo not-empty; exit 0; fi; " +
                "mkdir -p \"\$p\"; " +
                "mount --bind /storage/emulated/0 \"\$p\" && echo ok"
            val out = RootShell.run(ctx, cmd, 15000)
            if (out == null) {
                Log.i(TAG, "sdcard bind: sin root")
            } else {
                Log.i(TAG, "sdcard bind: " + if (out.isEmpty()) "ok" else out)
            }
        }
    }

    @JvmStatic
    fun activeVersion(ctx: Context): String {
        try {
            val sp: SharedPreferences = ctx.applicationContext
                .getSharedPreferences(PREF, Context.MODE_PRIVATE)
            val version = sp.getString("opencode_runtime_version", "") ?: ""
            val path = sp.getString("opencode_runtime_path", "") ?: ""
            if (version.isNotEmpty() && path.isNotEmpty() && File(path).isFile &&
                UpdateCheck.cmpVer(version, BuildConfig.OPENCODE_VERSION) > 0
            ) {
                return version
            }
        } catch (_: Exception) {
        }
        return BuildConfig.OPENCODE_VERSION
    }

    @JvmStatic
    fun runtimeBinary(ctx: Context): File? {
        try {
            val sp: SharedPreferences = ctx.applicationContext
                .getSharedPreferences(PREF, Context.MODE_PRIVATE)
            val version = sp.getString("opencode_runtime_version", "") ?: ""
            val path = sp.getString("opencode_runtime_path", "") ?: ""
            if (version.isNotEmpty() && path.isNotEmpty() &&
                UpdateCheck.cmpVer(version, BuildConfig.OPENCODE_VERSION) > 0
            ) {
                val f = File(path)
                if (f.isFile && f.length() > 10L * 1024 * 1024) return f
            }
        } catch (_: Exception) {
        }
        return null
    }

    /** 唯一 runtime（proot）需要的二进制。 */
    @JvmStatic
    fun prootAvailable(ctx: Context): Boolean {
        val nd = File(ctx.applicationInfo.nativeLibraryDir)
        return File(nd, "libld_musl.so").isFile &&
            File(nd, "libstdcxx.so").isFile &&
            File(nd, "libgcc_s.so").isFile &&
            File(nd, "libproot.so").isFile &&
            File(nd, "libproot_loader.so").isFile &&
            File(nd, "libtalloc.so").isFile &&
            File(nd, "libandroid-shmem.so").isFile
    }

    /** 兼容旧调用：只有 proot 一种 runtime。 */
    @JvmStatic
    fun available(ctx: Context): Boolean = prootAvailable(ctx)

    private fun readAll(c: HttpURLConnection): String {
        c.inputStream.use { input: InputStream ->
            val buf = ByteArray(8192)
            val out = StringBuilder()
            var n = input.read(buf)
            while (n > 0 && out.length < 65536) {
                out.append(String(buf, 0, n, StandardCharsets.UTF_8))
                n = input.read(buf)
            }
            return out.toString()
        }
    }

    /** 本机服务端使用的、每次安装稳定不变的 Basic 密码。 */
    @JvmStatic
    fun serverPassword(ctx: Context): String {
        val sp: SharedPreferences = ctx.applicationContext
            .getSharedPreferences(PREF, Context.MODE_PRIVATE)
        var p = sp.getString("local_server_password", null)
        if (p == null || p.length < 24) {
            val raw = ByteArray(32)
            SecureRandom().nextBytes(raw)
            p = Base64.getUrlEncoder().withoutPadding().encodeToString(raw)
            sp.edit().putString("local_server_password", p).apply()
        }
        return p
    }

    /**
     * v2：创建一次性配对码并返回 /auth/connect/<code> URL。
     * 在 WebView 里打开后服务端留下会话 cookie 并跳转到 UI。v1 返回 null。
     */
    @JvmStatic
    fun pairingUrl(ctx: Context): String? {
        var c: HttpURLConnection? = null
        try {
            val url = URL("http://127.0.0.1:" + BuildConfig.SERVER_PORT + "/api/pair")
            c = url.openConnection() as HttpURLConnection
            c.connectTimeout = 2000
            c.readTimeout = 3000
            c.useCaches = false
            c.requestMethod = "POST"
            c.doOutput = true
            c.setFixedLengthStreamingMode(0)
            val auth = Base64.getEncoder().encodeToString(
                ("opencode:" + serverPassword(ctx)).toByteArray(StandardCharsets.UTF_8),
            )
            c.setRequestProperty("Authorization", "Basic $auth")
            c.setRequestProperty("Accept", "application/json")
            c.outputStream.close()
            if (c.responseCode != 200) return null
            val o = JSONObject(readAll(c))
            val link = o.optString("url", "")
            if (link.startsWith("http://") || link.startsWith("https://")) return link
            val code = o.optString("code", "")
            if (code.isNotEmpty()) {
                return "http://127.0.0.1:" + BuildConfig.SERVER_PORT + "/auth/connect/" + code
            }
        } catch (e: Exception) {
            Log.w(TAG, "pairing v2 no disponible: $e")
        } finally {
            c?.disconnect()
        }
        return null
    }

    @JvmStatic
    fun running(): Boolean = synchronized(LOCK) { process?.isAlive == true }

    @JvmStatic
    @Throws(IOException::class)
    fun start(ctx: Context, port: Int): Boolean {
        synchronized(LOCK) {
            if (process?.isAlive == true) {
                RuntimeStartProgress.log("OpenCode 进程已在运行")
                return true
            }
            val app = ctx.applicationContext
            RuntimeStartProgress.stage("检查运行时文件…", 5)
            AppLog.init(app)
            cleanManagedGit(app)
            pruneTransientCaches(app)
            pruneGeneratedRootfs(app)
            // 项目根目录必须一直存在，proot 模式下也一样：
            // 会话选择器把它当作规范化的 "/"。
            workspaceDir(app)
            // 只有一条路：全部跑在 android 插件的 musl rootfs 里。
            // 没有 Termux/bionic，也没有兜底。
            if (!prootAvailable(app)) throw IOException("faltan binarios del runtime proot")
            if (MuslRootfs.dir(app) == null) throw IOException("Android 插件（musl rootfs）未安装")
            RuntimeStartProgress.log("proot 可用，rootfs 已就绪")
            val ok = startProot(app, port)
            if (ok) Log.i(TAG, "runtime proot iniciado en 127.0.0.1:$port")
            return ok
        }
    }

    @Throws(IOException::class)
    private fun startProot(app: Context, port: Int): Boolean {
        val nd = File(app.applicationInfo.nativeLibraryDir)
        val home = homeDir(app)
        val config = File(home, ".config/opencode")
        val tmp = File(app.cacheDir, "tmp")
        val prootTmp = File(tmp, "proot")
        val lib = File(home, "lib")
        val etc = File(home, ".oc-etc")
        RuntimeStartProgress.stage("准备配置文件与工具层…", 10)
        mkdirs(home)
        mkdirs(config)
        mkdirs(tmp)
        mkdirs(prootTmp)
        mkdirs(lib)
        mkdirs(etc)
        writeConfig(config)
        writeGitConfig(home)
        installTools(app, config)
        // 服务端也跑在 proot 里。agent 的 shell 必须是前缀里的 bash；
        // 没有 oc-shell，也不再按命令分摊。
        val nativeConfigDir = File(home, ".config/opencode-android")
        mkdirs(nativeConfigDir)
        installSkills(app, nativeConfigDir)
        installGlobalAgents(app, nativeConfigDir)
        installGlobalAgents(app, File(home, ".config/opencode"))
        val agentShell = "/bin/bash"
        NativeRuntimeConfig.write(nativeConfigDir, config, agentShell)
        prepareNetworkOverrides(app, home, etc)

        RuntimeStartProgress.stage("查找 opencode 内核与 rootfs…", 20)
        val bin = runtimeBinary(app) ?: RuntimeAssets.binary(app)
            ?: throw IOException("OpenCode 运行时尚未安装，请先在应用内下载")
        val rootfs = MuslRootfs.dir(app) ?: throw IOException("OpenCode 运行时尚未安装，请先在应用内下载")
        RuntimeStartProgress.stage("准备 Linux 环境（rootfs）…", 30)
        prepareExtendedRootfs(app, rootfs, home)
        val proot = File(nd, "libproot.so")
        val loader = File(nd, "libproot_loader.so")

        RuntimeStartProgress.stage("组装 proot 运行环境…", 45)
        val env = buildEnv(app, home, tmp, etc, lib, nd, loader, prootTmp)
        env["PWD"] = home.absolutePath
        env["SHELL"] = agentShell
        env["OC_ENGINE"] = "proot"
        env["OPENCODE_CONFIG_DIR"] = nativeConfigDir.absolutePath
        val cmd = prootCmd(app, home, tmp, etc, rootfs, nd, bin, proot, env, home.absolutePath)
        cmd.add(muslBinPath(nd, bin))
        cmd.add("serve")
        cmd.add("--hostname")
        cmd.add("127.0.0.1")
        cmd.add("--port")
        cmd.add(port.toString())

        val pb = ProcessBuilder(cmd)
        pb.directory(home)
        pb.redirectErrorStream(true)
        pb.environment().clear()
        pb.environment().putAll(env)
        RuntimeStartProgress.stage("启动 OpenCode 服务…", 55)
        RuntimeStartProgress.log("启动 opencode serve --hostname 127.0.0.1 --port $port")
        spawn(pb, bin.absolutePath)
        return true
    }

    /**
     * 给内嵌前端的终端用：proot + prefix/bin/script（真 PTY + bash）。
     * 这样 Androc 的终端不依赖 opencode 的 PTY（bun-pty 在 Android 上是坏的）。
     *
     * 如果 toolbox 比 util-linux 旧，会先从自己的 APK 里解出这个包再启动；
     * 还是没有 "script" 就直接起无 PTY 的 bash（本地回显关掉，但能用），
     * 而不是返回一个立刻退出的进程。
     */
    @JvmStatic
    @Throws(IOException::class)
    fun localShell(ctx: Context): Process {
        val app = ctx.applicationContext
        if (!prootAvailable(app)) throw IOException("runtime proot no disponible")
        val rootfs = MuslRootfs.dir(app)
            ?: throw IOException("Android 插件（musl rootfs）未安装")
        val nd = File(app.applicationInfo.nativeLibraryDir)
        val home = homeDir(app)
        prepareExtendedRootfs(app, rootfs, home)
        val tmp = File(app.cacheDir, "tmp")
        val etc = File(home, ".oc-etc")
        val lib = File(home, "lib")
        val prootTmp = File(tmp, "proot")
        mkdirs(home)
        mkdirs(tmp)
        mkdirs(etc)
        mkdirs(lib)
        mkdirs(prootTmp)
        prepareNetworkOverrides(app, home, etc)
        val proot = File(nd, "libproot.so")
        val loader = File(nd, "libproot_loader.so")
        val env = buildEnv(app, home, tmp, etc, lib, nd, loader, prootTmp)
        env["SHELL"] = "/bin/bash"
        env["COLORTERM"] = "truecolor"
        val cmd = prootCmd(
            app, home, tmp, etc, rootfs, nd,
                runtimeBinary(app) ?: RuntimeAssets.binary(app) ?: File(nd, "libopencode2_bin.so"),
            proot, env, home.absolutePath,
        )
        // 用 script 分配真 PTY，bash 才能正确处理提示符、行编辑和折行。
        val script = File(rootfs, "usr/bin/script")
        if (script.isFile) {
            cmd.add(script.absolutePath)
            cmd.add("-q")
            cmd.add("-f")
            cmd.add("-c")
            // 打开终端就把统一环境带进来：不用再手输 source。
            cmd.add(
                ". /opt/androc/env.sh 2>/dev/null; " +
                    "PATH=\$(printf \"%s\" \"\$PATH\" | awk -v RS=: '!seen[\$0]++' | paste -sd:); " +
                    "export PATH; exec /bin/bash -i",
            )
            cmd.add("/dev/null")
        } else {
            cmd.add("/bin/sh")
            cmd.add("-c")
            cmd.add(
                ". /opt/androc/env.sh 2>/dev/null; " +
                    "PATH=\$(printf \"%s\" \"\$PATH\" | awk -v RS=: '!seen[\$0]++' | paste -sd:); " +
                    "export PATH; exec /bin/bash -i",
            )
        }
        return startShell(cmd, home, env)
    }

    @Throws(IOException::class)
    private fun startShell(cmd: List<String>, home: File, env: Map<String, String>): Process {
        val pb = ProcessBuilder(cmd)
        pb.directory(home)
        pb.redirectErrorStream(true)
        pb.environment().clear()
        pb.environment().putAll(env)
        return pb.start()
    }

    /**
     * 在 agent 所在的同一个沙箱（proot）里执行命令并返回输出。
     * 工具服务用它检查环境，也给 "pkg" shim 用。
     */
    @JvmStatic
    fun runInSandbox(ctx: Context, command: String, timeoutMs: Int): String =
        runInSandbox(ctx, command, timeoutMs, 20000)

    /** 同上，但可以放宽输出上限（本机 Git 要读 diff）。 */
    @JvmStatic
    fun runInSandbox(ctx: Context, command: String, timeoutMs: Int, maxChars: Int): String {
        try {
            val app = ctx.applicationContext
            val nd = File(app.applicationInfo.nativeLibraryDir)
            if (!prootAvailable(app)) return "no hay runtime proot"
            val rootfs = MuslRootfs.dir(app) ?: return "Android 插件（musl rootfs）未安装"
            val home = homeDir(app)
            prepareExtendedRootfs(app, rootfs, home)
            val tmp = File(app.cacheDir, "tmp")
            val prootTmp = File(tmp, "proot")
            val lib = File(home, "lib")
            val etc = File(home, ".oc-etc")
            mkdirs(home)
            mkdirs(tmp)
            mkdirs(prootTmp)
            mkdirs(lib)
            mkdirs(etc)
            prepareNetworkOverrides(app, home, etc)
            val proot = File(nd, "libproot.so")
            val loader = File(nd, "libproot_loader.so")
            val env = buildEnv(app, home, tmp, etc, lib, nd, loader, prootTmp)
            env["PWD"] = home.absolutePath
            val cmd = prootCmd(
                app, home, tmp, etc, rootfs, nd,
                    runtimeBinary(app) ?: RuntimeAssets.binary(app) ?: File(nd, "libopencode2_bin.so"),
            proot, env, home.absolutePath,
            )
            cmd.add("/bin/sh")
            cmd.add("-c")
            cmd.add(
                "if [ -f /usr/local/lib/fixexec.so ] && [ -d /system ]; then " +
                    "export LD_PRELOAD=/usr/local/lib/fixexec.so; fi; " + command,
            )
            val pb = ProcessBuilder(cmd)
            pb.directory(home)
            pb.redirectErrorStream(true)
            pb.environment().clear()
            pb.environment().putAll(env)
            val p = pb.start()
            val out = StringBuffer()
            val t = Thread({
                try {
                    BufferedReader(InputStreamReader(p.inputStream)).use { r ->
                        var line = r.readLine()
                        while (line != null && out.length < maxChars) {
                            out.append(line).append('\n')
                            line = r.readLine()
                        }
                    }
                } catch (_: IOException) {
                }
            }, "sandbox-cmd")
            t.isDaemon = true
            t.start()
            val done = p.waitFor(timeoutMs.toLong(), TimeUnit.MILLISECONDS)
            if (!done) p.destroyForcibly()
            // 进程退出时最后几行可能还在管道中。子进程继承管道时也不能无限等待。
            t.join(500)
            return out.toString() + if (done) "" else "[timeout]\n"
        } catch (e: Exception) {
            return "error: $e"
        }
    }

    @Throws(IOException::class)
    private fun spawn(pb: ProcessBuilder, binPath: String): Process {
        val p = pb.start()
        process = p
        activeBinPath = binPath
        val log = Thread({
            try {
                BufferedReader(InputStreamReader(p.inputStream)).use { r ->
                    var line = r.readLine()
                    while (line != null) {
                        Log.i(TAG, line)
                        AppLog.line("opencode", line)
                        if (RuntimeStartProgress.isCapturing()) RuntimeStartProgress.log(line)
                        line = r.readLine()
                    }
                }
            } catch (_: IOException) {
            }
        }, "local-runtime-log")
        log.isDaemon = true
        log.start()
        return p
    }

    @Throws(IOException::class)
    private fun buildEnv(
        app: Context,
        home: File,
        tmp: File,
        etc: File,
        lib: File,
        nd: File,
        loader: File,
        prootTmp: File,
    ): MutableMap<String, String> {
        val env = LinkedHashMap<String, String>()
        // proot 里的 musl DNS 不可靠：HTTP(S) 统一交给 LocalNetworkProxy，
        // 由 App 进程用 Android netd 解析域名。模型域名虽然被 hosts 钉死，
        // 但 webfetch / curl / git 访问任意域名时没有这层就会解析失败。
        val proxy = "http://127.0.0.1:" + LocalNetworkProxy.start()
        env["HTTP_PROXY"] = proxy
        env["HTTPS_PROXY"] = proxy
        env["ALL_PROXY"] = proxy
        env["http_proxy"] = proxy
        env["https_proxy"] = proxy
        env["all_proxy"] = proxy
        env["NO_PROXY"] = "127.0.0.1,localhost,::1"
        env["no_proxy"] = "127.0.0.1,localhost,::1"
        env["HOME"] = home.absolutePath
        env["TMPDIR"] = tmp.absolutePath
        env["XDG_CONFIG_HOME"] = File(home, ".config").absolutePath
        env["XDG_DATA_HOME"] = File(home, ".local/share").absolutePath
        env["XDG_CACHE_HOME"] = File(home, ".cache").absolutePath
        env["XDG_STATE_HOME"] = File(home, ".local/state").absolutePath
        env["XDG_RUNTIME_DIR"] = File(home, ".run").absolutePath
        env["ANDROID_ROOT"] = "/system"
        env["ANDROID_DATA"] = "/data"
        val toolsPath = "/opt/androc/bin"
        val basePath = "/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin"
        val androidTools = PackManager.androidReady(app)
        env["PATH"] = if (androidTools) {
            toolsPath + ":/opt/android-sdk/build-tools/36.0.0:" +
                "/opt/android-sdk/platform-tools:/opt/platform-tools:" +
                "/opt/gradle/gradle-9.9.1/bin:" +
                "/usr/lib/jvm/java-21-openjdk/bin:" + basePath
        } else {
            toolsPath + ":" + basePath
        }
        env["SHELL"] = "/bin/bash"
        env["LANG"] = "C.UTF-8"
        env["LC_ALL"] = "C.UTF-8"
        env["TERM"] = "xterm-256color"
        // 与 /etc/passwd 里补的 guest 用户名一致，避免 whoami/ssh 又出现 uid。
        env["USER"] = "androc"
        env["LOGNAME"] = "androc"
        env["NO_COLOR"] = "1"
        env["CI"] = "1"
        // Android 工具链只在按需安装 Android 编译环境后存在。
        if (androidTools) {
            env["JAVA_HOME"] = "/usr/lib/jvm/java-21-openjdk"
            env["ANDROID_HOME"] = "/opt/android-sdk"
            env["ANDROID_SDK_ROOT"] = "/opt/android-sdk"
        }
        env["OPENCODE_DISABLE_AUTOUPDATE"] = "1"
        // fff（Rust 文件索引库）在这台手机上初始化会死锁：首个 /api/location 触发它加载后
        // 整个 opencode 服务不再响应任何请求，App 停在「正在启动本机 OpenCode」。
        // 关掉后文件搜索退回普通实现，其余功能正常。
        env["OPENCODE_DISABLE_FFF"] = "1"
        env["OPENCODE_RUNTIME"] = "proot"
        env["OC_ENGINE"] = "proot"
        env["OPENCODE_NATIVE_LIB_DIR"] = "/opt/androc/lib"
        env["OPENCODE_SERVER_PASSWORD"] = serverPassword(app)
        env["OPENCODE_SERVER_USERNAME"] = "opencode"
        env["OPENCODE_PASSWORD"] = serverPassword(app)
        // proot 本身跑在宿主上，需要 native lib 目录里的 libtalloc/libstdc++；
        // guest 也需要 /opt/androc/lib。
        env["LD_LIBRARY_PATH"] = nd.absolutePath + ":/opt/androc/lib"
        // LD_PRELOAD=fixexec.so 只给 guest 的 JVM；设在宿主上会弄坏 proot/sh，
        // 因为 /usr/local/lib/fixexec.so 在 rootfs 里面。
        env["PROOT_LOADER"] = loader.absolutePath
        env["PROOT_TMP_DIR"] = prootTmp.absolutePath
        mkdirs(File(home, ".local/share"))
        mkdirs(File(home, ".cache"))
        mkdirs(File(home, ".local/state"))
        mkdirs(File(home, ".run"))
        return env
    }

    @Throws(IOException::class)
    private fun prootCmd(
        app: Context,
        home: File,
        tmp: File,
        etc: File,
        rootfs: File,
        nd: File,
        bin: File,
        proot: File,
        env: Map<String, String>,
        sandboxCwd: String?,
    ): MutableList<String> {
        val script = StringBuilder()
        for ((k, v) in env) {
            script.append("export ").append(k).append('=')
                .append(quote(v)).append("; ")
        }
        script.append("exec \"\$@\"")
        val cmd = ArrayList<String>()
        cmd.add("/system/bin/sh")
        cmd.add("-c")
        cmd.add(script.toString())
        cmd.add("opencode")
        cmd.add(proot.absolutePath)
        cmd.add("--kill-on-exit")
        cmd.add("-r")
        cmd.add(rootfs.absolutePath)
        // proot 要求 guest 端的 bind 目标存在；在 rootfs 里建好 App home 路径，
        // 绝对路径才能保持一致。
        File(rootfs.absolutePath + home.absolutePath).mkdirs()
        File(rootfs.absolutePath + "/opt/androc/lib").mkdirs()
        File(rootfs.absolutePath + "/opt/androc/bin").mkdirs()
        bindPath(cmd, home.absolutePath, home.absolutePath)
        bindPath(cmd, nd.absolutePath, "/opt/androc/lib")
        val binDir = bin.parentFile
        if (binDir != null && binDir != nd) {
            bindPath(cmd, binDir.absolutePath, "/opt/androc/bin")
        }
        bindPath(cmd, "/dev", "/dev")
        bindPath(cmd, "/proc", "/proc")
        bindPath(cmd, "/sys", "/sys")
        bindPath(cmd, "/system", "/system")
        bindPath(cmd, File(etc, "hosts").absolutePath, "/etc/hosts")
        bindPath(cmd, File(etc, "resolv.conf").absolutePath, "/etc/resolv.conf")
        AndroidAssets.appendOverlayBinds(app, rootfs, cmd)
        cmd.add("-w")
        cmd.add(sandboxCwd ?: home.absolutePath)
        return cmd
    }

    private fun bindPath(cmd: MutableList<String>, host: String, guest: String) {
        cmd.add("-b")
        cmd.add("$host:$guest")
    }

    private fun muslBinPath(nd: File, bin: File): String {
        val inNd = bin.parentFile != null && bin.parentFile == nd
        return if (inNd) "/opt/androc/lib/" + bin.name else "/opt/androc/bin/" + bin.name
    }

    @JvmStatic
    fun stop() {
        val p: Process?
        val binPath: String?
        synchronized(LOCK) {
            p = process
            process = null
            binPath = activeBinPath
            activeBinPath = null
        }
        p?.destroy()
        killMatching(
            "-TERM",
            "libopencode2_bin.so serve --hostname 127.0.0.1 --port " + BuildConfig.SERVER_PORT,
        )
        if (binPath != null && !binPath.endsWith("libopencode2_bin.so")) {
            killMatching(
                "-TERM",
                "$binPath serve --hostname 127.0.0.1 --port " + BuildConfig.SERVER_PORT,
            )
        }
        if (p != null) {
            try {
                if (!p.waitFor(4, TimeUnit.SECONDS)) p.destroyForcibly()
            } catch (_: InterruptedException) {
                p.destroyForcibly()
                Thread.currentThread().interrupt()
            }
        }
        killMatching(
            "-KILL",
            "libopencode2_bin.so serve --hostname 127.0.0.1 --port " + BuildConfig.SERVER_PORT,
        )
        if (binPath != null && !binPath.endsWith("libopencode2_bin.so")) {
            killMatching(
                "-KILL",
                "$binPath serve --hostname 127.0.0.1 --port " + BuildConfig.SERVER_PORT,
            )
        }
        LocalNetworkProxy.stop()
    }

    private fun killMatching(signal: String, pattern: String) {
        try {
            val k = ProcessBuilder("/system/bin/pkill", signal, "-f", pattern)
                .redirectErrorStream(true).start()
            k.waitFor(2, TimeUnit.SECONDS)
        } catch (_: Exception) {
        }
    }

    @Throws(IOException::class)
    private fun mkdirs(dir: File) {
        if (!dir.isDirectory && !dir.mkdirs() && !dir.isDirectory) {
            throw IOException("no se pudo crear $dir")
        }
    }

    /** OC 工具层（jq/rg/fd/gcc/make/cmake/zip/rsync 等）+ guest uid 条目。 */
    private fun prepareExtendedRootfs(app: Context, rootfs: File?, home: File) {
        if (rootfs == null) return
        try {
            // APK = UI + OC + Runtime + Android 工具链：OC 工具层也叠到 Android pack 上。
            RuntimeAssets.ensureTools(app, rootfs)
        } catch (e: Exception) {
            Log.w(TAG, "tools layer: " + e.message)
        }
        // oc-tools 里的 env.sh 只有基础 PATH；Android 覆盖层挂载后要恢复 Android/JDK/Gradle 环境。
        if (AndroidAssets.overlayRootfs(app) != null) {
            AndroidAssets.prepareOverlay(app, rootfs)
        } else if (AndroidAssets.legacyRootfs(app)?.absolutePath == rootfs.absolutePath) {
            // 旧格式整包 Android rootfs：仍直接写进它自己的 rootfs。
            AndroidAssets.ensureEnv(rootfs)
        }
        ensureGuestUser(rootfs, home)
        ensureToolsPath(rootfs)
        installBuiltinTools(app, rootfs)
    }

    /** 内置的 Android 友好工具（assets/tools 目录下的脚本）覆盖同名的不可用 busybox 版本。 */
    private fun installBuiltinTools(app: Context, rootfs: File) {
        try {
            val dir = File(rootfs, "opt/androc/bin")
            if (!dir.isDirectory && !dir.mkdirs() && !dir.isDirectory) return
            val names = app.assets.list("tools") ?: return
            for (name in names) {
                app.assets.open("tools/$name").use { input ->
                    FileOutputStream(File(dir, name)).use { out ->
                        val buf = ByteArray(8192)
                        var n = input.read(buf)
                        while (n > 0) {
                            out.write(buf, 0, n)
                            n = input.read(buf)
                        }
                    }
                }
                val tool = File(dir, name)
                tool.setExecutable(true, false)
                tool.setReadable(true, false)
            }
        } catch (e: Exception) {
            Log.w(TAG, "builtin tools: " + e.message)
        }
    }

    /** 保证 /opt/androc/bin 存在，并排进 /opt/androc/env.sh 的 PATH 最前面。 */
    private fun ensureToolsPath(rootfs: File) {
        try {
            val dir = File(rootfs, "opt/androc/bin")
            if (!dir.isDirectory && !dir.mkdirs() && !dir.isDirectory) return
            val env = File(rootfs, "opt/androc/env.sh")
            var body = if (env.isFile) String(Files.readAllBytes(env.toPath()), StandardCharsets.UTF_8) else ""
            if (body.contains("/opt/androc/bin")) return
            body = when {
                body.isEmpty() ->
                    "# Androc 扩展工具目录在最前面\n" +
                        "export PATH=/opt/androc/bin:/usr/local/sbin:/usr/local/bin:" +
                        "/usr/sbin:/usr/bin:/sbin:/bin\n" +
                        "export PAGER=less\n"
                body.contains("export PATH=\"/") ->
                    body.replace("export PATH=\"/", "export PATH=\"/opt/androc/bin:")
                else -> body.replace("export PATH=/", "export PATH=/opt/androc/bin:/")
            }
            FileWriter(env, false).use { w -> w.write(body) }
        } catch (e: Exception) {
            Log.w(TAG, "tools path: " + e.message)
        }
    }

    /**
     * proot 里没有 Android 的 uid 条目时，ssh / pip / getpwuid 会报
     * "No user exists for uid ..."。补一条与 App uid 对齐的 guest 用户。
     */
    private fun ensureGuestUser(rootfs: File, home: File) {
        val uid = android.os.Process.myUid()
        appendIfMissing(
            File(rootfs, "etc/passwd"),
            "androc:x:$uid:$uid:Androc:${home.absolutePath}:/bin/bash",
        )
        appendIfMissing(File(rootfs, "etc/group"), "androc:x:$uid:")
    }

    private fun appendIfMissing(file: File, line: String) {
        try {
            val existing = if (file.isFile) {
                String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8)
            } else {
                ""
            }
            val parts = line.split(":", limit = -1)
            if (parts.size > 2 && existing.contains(parts[0] + ":x:" + parts[2] + ":")) return
            file.parentFile?.let { mkdirs(it) }
            FileWriter(file, true).use { w ->
                if (existing.isNotEmpty() && !existing.endsWith("\n")) w.write("\n")
                w.write("$line\n")
            }
        } catch (e: Exception) {
            Log.w(TAG, "guest user: " + e.message)
        }
    }

    @Throws(IOException::class)
    private fun prepareNetworkOverrides(app: Context, home: File, etc: File) {
        migrateNetworkOverrides(home)
        writeNetworkOverrides(app, etc)
    }

    /**
     * 旧安装把 hosts/resolv.conf 放在 home/etc（用户项目目录）里。
     * 只有内容与我们生成的一模一样才删；用户改过的一律保留。
     */
    private fun migrateNetworkOverrides(home: File) {
        val old = File(home, "etc")
        val hosts = File(old, "hosts")
        if (hosts.isFile && isOurHosts(hosts)) {
            if (hosts.delete()) Log.i(TAG, "hosts antiguo retirado de etc")
        }
        val resolv = File(old, "resolv.conf")
        if (resolv.isFile && isOurResolv(resolv)) {
            if (resolv.delete()) Log.i(TAG, "resolv.conf antiguo retirado de etc")
        }
    }

    private fun isOurHosts(file: File): Boolean {
        return try {
            val lines = ArrayList<String>()
            BufferedReader(InputStreamReader(FileInputStream(file), StandardCharsets.UTF_8)).use { r ->
                var line = r.readLine()
                while (line != null) {
                    if (line.trim().isNotEmpty()) lines.add(line.trim())
                    line = r.readLine()
                }
            }
            if (lines.size != 3) return false
            if (lines[0] != "127.0.0.1 localhost") return false
            var opencode = false
            var models = false
            for (i in 1 until lines.size) {
                val parts = lines[i].split(Regex("\\s+"))
                if (parts.size != 2) return false
                when (parts[1]) {
                    "opencode.ai" -> opencode = true
                    "models.opencode.ai" -> models = true
                    else -> return false
                }
            }
            opencode && models
        } catch (_: Exception) {
            false
        }
    }

    private fun isOurResolv(file: File): Boolean {
        return try {
            val lines = ArrayList<String>()
            BufferedReader(InputStreamReader(FileInputStream(file), StandardCharsets.UTF_8)).use { r ->
                var line = r.readLine()
                while (line != null) {
                    if (line.trim().isNotEmpty()) lines.add(line.trim())
                    line = r.readLine()
                }
            }
            if (lines.size != 2) return false
            val old = lines[0] == "nameserver 1.1.1.1" && lines[1] == "nameserver 8.8.8.8"
            val current = lines[0] == "nameserver 223.5.5.5" && lines[1] == "nameserver 119.29.29.29"
            old || current
        } catch (_: Exception) {
            false
        }
    }

    @Throws(IOException::class)
    private fun writeNetworkOverrides(app: Context, etc: File) {
        val hosts = listOf(
            "opencode.ai" to "172.65.90.20",
            "models.opencode.ai" to "172.66.173.149",
        )
        val body = StringBuilder("127.0.0.1 localhost\n")
        for ((host, fallback) in hosts) {
            val ip = resolveHostIp(app, host)
            body.append(ip ?: fallback).append(' ').append(host).append('\n')
        }
        FileWriter(File(etc, "hosts"), false).use { w -> w.write(body.toString()) }

        var servers = ArrayList<String>()
        try {
            val cm = app.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            val network: Network? = cm.activeNetwork
            val lp: LinkProperties? = if (network == null) null else cm.getLinkProperties(network)
            if (lp != null) {
                for (address in lp.dnsServers) {
                    if (address is Inet4Address) {
                        val ip = address.hostAddress ?: continue
                        if (!servers.contains(ip)) servers.add(ip)
                    }
                }
            }
        } catch (_: Exception) {
        }
        // 本地/当前网络 DNS 优先；再用国内公共 DNS 兜底。musl 最多读 3 个。
        if (servers.size > 2) servers = ArrayList(servers.subList(0, 2))
        for (fallback in arrayOf("223.5.5.5", "119.29.29.29")) {
            if (!servers.contains(fallback) && servers.size < 3) servers.add(fallback)
        }
        val resolv = StringBuilder()
        for (server in servers) resolv.append("nameserver ").append(server).append('\n')
        // 本地 DNS 失败时 1 秒就切下一个，避免卡住
        resolv.append("options timeout:1 attempts:1\n")
        FileWriter(File(etc, "resolv.conf"), false).use { w -> w.write(resolv.toString()) }
    }

    /**
     * 解析 hosts 固定项。每次启动都同步 getAllByName 在弱网/离线时会卡好几秒
     * （就挡在 opencode 启动之前）；这里先吃 24 小时内的缓存，过期时最多等 800ms，
     * 超时就先用旧值/兜底静态 IP，下次启动再刷新。
     */
    private fun resolveHostIp(app: Context, host: String): String? {
        val sp = app.getSharedPreferences("androc_net_hosts", Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        val cached = sp.getString(host, null)
        val at = sp.getLong("$host.at", 0L)
        if (!cached.isNullOrEmpty() && now - at in 0..HOST_IP_TTL_MS) return cached
        val task = FutureTask<String?> {
            try {
                for (address in InetAddress.getAllByName(host)) {
                    if (address is Inet4Address) return@FutureTask address.hostAddress
                }
            } catch (_: Exception) {
            }
            null
        }
        Thread(task, "dns-$host").apply { isDaemon = true }.start()
        val resolved = try {
            task.get(800, TimeUnit.MILLISECONDS)
        } catch (_: Exception) {
            null
        }
        if (resolved != null) {
            sp.edit().putString(host, resolved).putLong("$host.at", now).apply()
            return resolved
        }
        return cached
    }

    private const val HOST_IP_TTL_MS = 24L * 3600 * 1000

    /**
     * 安装替代 grep/glob 的工具。它们在全局配置目录里，调用随包带的
     * bionic rg（linker64），因此不需要 root，也不用下载服务端的 glibc rg。
     * 用户已有同名文件时不覆盖。
     */
    private fun installTools(app: Context, config: File) {
        try {
            val dir = File(config, "tools")
            mkdirs(dir)
            installTool(app, dir, "grep.ts")
            installTool(app, dir, "glob.ts")
            // 自己的 skills（端侧构建 APK）。每次启动都复制，
            // 让 APK 的更新也能到达 agent 的配置。
            installSkills(app, config)
        } catch (e: Exception) {
            Log.w(TAG, "no se pudieron instalar los tools grep/glob: $e")
        }
    }

    /** 写入手机场景的全局 AGENTS.md；用标记块做幂等更新，保留用户自己的内容。 */
    private fun installGlobalAgents(app: Context, config: File) {
        try {
            if (!config.isDirectory && !config.mkdirs()) return
            val body = readAssetText(app, "agents/AGENTS.md")
            if (body.isNullOrBlank()) return
            val startMark = "<!-- androc-mobile:start -->"
            val endMark = "<!-- androc-mobile:end -->"
            val block = "$startMark\n${body.trim()}\n$endMark\n"
            val dest = File(config, "AGENTS.md")
            val old = if (dest.isFile) readText(dest) else ""
            val start = old.indexOf(startMark)
            val end = old.indexOf(endMark)
            val next = when {
                start >= 0 && end > start ->
                    old.substring(0, start) + block + old.substring(end + endMark.length)
                old.trim().isEmpty() -> block
                else -> old.trim() + "\n\n" + block
            }
            if (next != old) {
                FileWriter(dest, false).use { w -> w.write(next) }
            }
        } catch (e: Exception) {
            Log.w(TAG, "no se pudo escribir AGENTS.md: $e")
        }
    }

    @Throws(IOException::class)
    private fun readText(file: File): String {
        BufferedReader(InputStreamReader(FileInputStream(file), StandardCharsets.UTF_8)).use { r ->
            val sb = StringBuilder()
            var line = r.readLine()
            while (line != null) {
                sb.append(line).append('\n')
                line = r.readLine()
            }
            return sb.toString()
        }
    }

    @Throws(IOException::class)
    private fun readAssetText(app: Context, path: String): String {
        app.assets.open(path).use { input ->
            val out = java.io.ByteArrayOutputStream()
            val buf = ByteArray(8192)
            var n = input.read(buf)
            while (n > 0) {
                out.write(buf, 0, n)
                n = input.read(buf)
            }
            return out.toString("UTF-8")
        }
    }

    /**
     * 递归复制 assets/skills 到 <config>/skills。
     * OpenCode 会发现该路径下每个 SKILL.md。
     */
    private fun installSkills(app: Context, config: File) {
        try {
            val dest = File(config, "skills")
            val children = app.assets.list("skills") ?: return
            for (child in children) {
                copyAssetDir(app, "skills/$child", File(dest, child))
            }
        } catch (e: Exception) {
            Log.w(TAG, "no se pudieron instalar las skills: $e")
        }
    }

    /** 重新安装随包的 skills 和 helper；CapabilityManager 使用。 */
    @JvmStatic
    fun installBundledSkills(ctx: Context) {
        val app = ctx.applicationContext
        val home = homeDir(app)
        installTools(app, File(home, ".config/opencode"))
        installTools(app, File(home, ".config/opencode-android"))
    }

    /** 只删 skills/helpers；不碰项目、会话和 kernel。 */
    @JvmStatic
    fun removeBundledSkills(ctx: Context) {
        val home = homeDir(ctx.applicationContext)
        deleteTree(File(home, ".config/opencode/skills"))
        deleteTree(File(home, ".config/opencode-android/skills"))
        deleteTree(File(home, ".config/opencode/tools"))
        deleteTree(File(home, ".config/opencode-android/tools"))
    }

    /** 删除某个插件的 skills。 */
    @JvmStatic
    fun removePluginSkills(ctx: Context, skills: List<String>) {
        val home = homeDir(ctx.applicationContext)
        for (skill in skills) {
            // 只接受纯目录名，防止 ".." 之类把配置目录整个删掉。
            if (skill.isEmpty() || skill.contains("/") || skill.contains("..")) continue
            deleteTree(File(home, ".config/opencode/skills/$skill"))
            deleteTree(File(home, ".config/opencode-android/skills/$skill"))
        }
    }

    @Throws(IOException::class)
    private fun copyAssetDir(app: Context, assetPath: String, dest: File) {
        val children = app.assets.list(assetPath)
        if (children.isNullOrEmpty()) {
            copyAssetFile(app, assetPath, dest)
            return
        }
        if (!dest.isDirectory && !dest.mkdirs() && !dest.isDirectory) {
            throw IOException("no se pudo crear $dest")
        }
        for (child in children) {
            copyAssetDir(app, "$assetPath/$child", File(dest, child))
        }
    }

    @Throws(IOException::class)
    private fun copyAssetFile(app: Context, assetPath: String, dest: File) {
        dest.parentFile?.let { mkdirs(it) }
        val tmp = File(dest.absolutePath + ".tmp")
        app.assets.open(assetPath).use { input ->
            FileOutputStream(tmp).use { out ->
                val buf = ByteArray(8192)
                var n = input.read(buf)
                while (n > 0) {
                    out.write(buf, 0, n)
                    n = input.read(buf)
                }
            }
        }
        if (!tmp.renameTo(dest)) {
            Files.copy(tmp.toPath(), dest.toPath(), StandardCopyOption.REPLACE_EXISTING)
            tmp.delete()
        }
        dest.setReadable(true, false)
        if (dest.name.endsWith(".sh")) {
            dest.setExecutable(true, true)
        }
    }

    @Throws(IOException::class)
    private fun installTool(app: Context, dir: File, name: String) {
        val dest = File(dir, name)
        if (dest.isFile && !isOurTool(dest)) {
            Log.i(TAG, "se conserva el tool de usuario $dest")
            return
        }
        val tmp = File(dir, name + ".tmp")
        app.assets.open("tools/$name").use { input ->
            FileOutputStream(tmp).use { out ->
                val buf = ByteArray(8192)
                var n = input.read(buf)
                while (n > 0) {
                    out.write(buf, 0, n)
                    n = input.read(buf)
                }
            }
        }
        if (!tmp.renameTo(dest)) {
            FileInputStream(tmp).use { input ->
                FileOutputStream(dest).use { out ->
                    val buf = ByteArray(8192)
                    var n = input.read(buf)
                    while (n > 0) {
                        out.write(buf, 0, n)
                        n = input.read(buf)
                    }
                }
            }
            tmp.delete()
        }
        Log.i(TAG, "tool instalado $dest")
    }

    private fun isOurTool(file: File): Boolean {
        return try {
            FileInputStream(file).use { input ->
                val buf = ByteArray(2048)
                val n = input.read(buf)
                n > 0 &&
                    String(buf, 0, n, StandardCharsets.UTF_8).contains("OPENCODE_ANDROID_TOOL")
            }
        } catch (_: Exception) {
            false
        }
    }

    @Throws(IOException::class)
    private fun writeConfig(dir: File) {
        val f = File(dir, "opencode.jsonc")
        if (f.isFile) return
        FileWriter(f, false).use { w ->
            w.write("{\n  \"\$schema\": \"https://opencode.ai/config.json\",\n")
            w.write("  \"autoupdate\": false\n}\n")
        }
    }

    /**
     * /sdcard 的 FUSE 把文件显示成 media_rw 而不是 App 的 uid。
     * Git 会把它当作 "dubious ownership" 并拒绝工作，
     * 外部项目最后就变成 worktree "/"。
     * 给所有仓库标记 safe.directory：App 沙箱本身是隔离的，项目由用户自己选。
     */
    private fun writeGitConfig(home: File) {
        val f = File(home, ".gitconfig")
        try {
            val body = if (f.isFile) String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8) else ""
            if (body.contains("[safe]")) return
            val sb = StringBuilder(body)
            if (sb.isNotEmpty() && sb[sb.length - 1] != '\n') sb.append('\n')
            sb.append("[safe]\n\tdirectory = *\n")
            FileOutputStream(f, false).use { fos ->
                fos.write(sb.toString().toByteArray(StandardCharsets.UTF_8))
            }
        } catch (e: Exception) {
            Log.w(TAG, "no se pudo escribir .gitconfig: " + e.message)
        }
    }

    private fun quote(value: String): String = "'" + value.replace("'", "'\\''") + "'"
}
