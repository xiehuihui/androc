package com.a2heng.androc

/**
 * 按需下载的扩展组件清单（由 scripts/gen-pack-catalog.py 生成，勿手改）。
 *
 * 资产托管在 fork 的 GitHub Release [RELEASE_TAG]，按 SHA-256 校验完整性。
 * 更新扩展包时：上传新资产并递增 RELEASE_TAG，再重新生成本文件。
 */
internal object PackCatalog {
    const val RELEASE_TAG = "packs-2"
    private const val BASE = "https://github.com/xiehuihui/androc/releases/download/$RELEASE_TAG"

    enum class Kind { OPENCODE_ZST, ROOTFS_TAR_ZST, TAR_ZST }

    data class PackFile(
        val asset: String,
        val sha256: String,
        val size: Long,
        val kind: Kind,
    )

    data class Module(
        val id: String,
        val title: String,
        val description: String,
        /** 解压后大约占用空间（字节，含余量），用于安装前存储检查。 */
        val unpackBytes: Long,
        val files: List<PackFile>,
    ) {
        val totalBytes: Long get() = files.sumOf { it.size }
    }

    val OC = Module(
        id = "oc",
        title = "OpenCode 运行时",
        description = "本机 opencode 服务、Alpine rootfs 与核心命令行工具层",
        unpackBytes = 660000000L,
        files = listOf(
            PackFile("opencode-2.6.7-arm64-musl.zst", "72d14b6ed50d26acd09f92c95c2a9cb8eea6d3bf71d6c7e260afc045429fac91", 101448429L, Kind.OPENCODE_ZST),
            PackFile("runtime-rootfs-2-0.tar.zst", "7c0ab38eda2709a70dad737d880cfe4bb8b39ea3c59e79bdc8be383c25af4d7f", 48908996L, Kind.ROOTFS_TAR_ZST),
            PackFile("oc-tools-2.tar.zst", "88d7b324ca663aec4dffe15b97b5998c5cdcfc4d432a857bd47c9a1e138b888a", 56427117L, Kind.TAR_ZST),
        ),
    )

    val OC_EXTRA = Module(
        id = "oc-extra",
        title = "OC 扩展工具",
        description = "可选命令行工具：shellcheck、yq、git-lfs、htop、tmux、lsof、perl",
        unpackBytes = 95000000L,
        files = listOf(
            PackFile("oc-extra-1.tar.zst", "c31a51b593e04fc0cac8fcf33e2a740fc02ebc24f52c3de38b75c01dea1eea66", 18790700L, Kind.TAR_ZST),
        ),
    )

    val ANDROID = Module(
        id = "android",
        title = "Android 编译环境",
        description = "JDK 21、Android SDK、Gradle 与离线缓存，复用 OC rootfs，可在手机内编译 APK",
        unpackBytes = 580000000L,
        files = listOf(
            PackFile("android-pack-4-0.tar.zst", "2be9c0dcb9707feb7fcd8926ee531d08178341f7497301dcb0d5c6ab7f1a72c1", 226904366L, Kind.TAR_ZST),
            PackFile("gradle-deps-1.tar.zst", "5fc3e38271f972281aac8d95ebd5fa3024b7656a714f5fa75c29e0b9ba7ef934", 113105105L, Kind.TAR_ZST),
            PackFile("sdk-meta-1.tar.zst", "d6f623c756f4fde6380ca3f9cff174aec288660ceada0449401acd3b9befc0a7", 6760L, Kind.TAR_ZST),
        ),
    )

    val modules = listOf(OC, OC_EXTRA, ANDROID)

    fun module(id: String): Module? = modules.firstOrNull { it.id == id }

    fun url(file: PackFile): String = "$BASE/${file.asset}"
}
