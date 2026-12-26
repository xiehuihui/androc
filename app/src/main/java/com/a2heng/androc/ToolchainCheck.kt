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
            check_version() {
                tool=$1
                pattern=$2
                shift 2
                # 先等命令退出，再筛选版本行，避免管道掩盖失败。
                if output=$("$@" 2>&1) && version=$(printf '%s\n' "${'$'}output" | grep -m1 -E "${'$'}pattern"); then
                    echo "${'$'}version"
                else
                    echo "${'$'}tool 版本检查失败"
                    printf '%s\n' "${'$'}output" | head -3
                    failed=1
                fi
            }
            failed=0
            check_version java '^(openjdk|java) version "[0-9]' java -version
            check_version aapt2 'Android Asset Packaging Tool.*[0-9]' aapt2 version
            check_version gradle '^Gradle [0-9]' gradle --version
            echo "ANDROC_TOOLCHAIN_FAILED=${'$'}failed"
        """.trimIndent()
        val out = LocalRuntime.runInSandbox(app, cmd, 45_000, 16_000)
        val ok = out.trimEnd().endsWith("\nANDROC_TOOLCHAIN_FAILED=0")
        for (line in out.lineSequence()) {
            if (line.startsWith("ANDROC_TOOLCHAIN_FAILED=")) continue
            if (line.isNotBlank()) {
                AppLog.line("toolchain", line)
                RuntimeStartProgress.log(line)
            }
        }
        if (ok) {
            RuntimeStartProgress.stage("Android 编译环境可用", 100)
        } else {
            RuntimeStartProgress.log("Android 编译环境自检未全部通过（首次启动可能较慢），不影响 OpenCode 启动")
        }
        return ok
    }
}