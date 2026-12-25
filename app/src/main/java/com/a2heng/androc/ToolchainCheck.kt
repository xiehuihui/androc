package com.a2heng.androc

import android.content.Context

/**
 * 启动完成后自检 Android 编译环境：在 proot 沙箱里确认 java / gradle / aapt2 都能跑。
 * 结果逐行写进 [RuntimeStartProgress]，登录页的启动进度弹窗会实时显示。
 */
object ToolchainCheck {
    @JvmStatic
    fun verify(ctx: Context): Boolean {
        val app = ctx.applicationContext
        if (!PackManager.androidReady(app)) {
            RuntimeStartProgress.log("未安装 Android 编译环境，跳过自检（设置 → 本机组件 可按需安装）")
            return true
        }
        RuntimeStartProgress.stage("验证 Android 编译环境…", 92)
        RuntimeStartProgress.log("检查 java / gradle / aapt2 …")
        val cmd = """
            . /opt/androc/env.sh 2>/dev/null;
            echo "JAVA_HOME=${'$'}{JAVA_HOME:-<未设置>}";
            echo "ANDROID_HOME=${'$'}{ANDROID_HOME:-<未设置>}";
            if command -v java >/dev/null 2>&1; then java -version 2>&1 | head -1; echo JAVA_OK; else echo JAVA_FAIL; fi;
            if command -v aapt2 >/dev/null 2>&1; then aapt2 version 2>&1 | head -1; echo AAPT2_OK; else echo AAPT2_FAIL; fi;
            if command -v gradle >/dev/null 2>&1; then gradle --version 2>&1 | grep -E "Gradle |JVM" | head -2; echo GRADLE_OK; else echo GRADLE_FAIL; fi
        """.trimIndent()
        val out = LocalRuntime.runInSandbox(app, cmd, 45_000, 16_000)
        for (line in out.lines()) {
            if (line.isNotBlank()) {
                AppLog.line("toolchain", line)
                RuntimeStartProgress.log(line)
            }
        }
        val ok = out.contains("JAVA_OK") && out.contains("AAPT2_OK") && out.contains("GRADLE_OK")
        if (ok) {
            RuntimeStartProgress.stage("Android 编译环境可用", 100)
        } else {
            RuntimeStartProgress.log("Android 编译环境自检未全部通过（首次启动可能较慢），不影响 OpenCode 启动")
        }
        return ok
    }
}