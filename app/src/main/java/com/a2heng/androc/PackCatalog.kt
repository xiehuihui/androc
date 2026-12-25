package com.a2heng.androc

/**
 * 按需下载的扩展组件清单（由 build/packs-mirror 生成，勿手改）。
 *
 * 资产托管在 fork 的 GitHub Release [RELEASE_TAG]，按 SHA-256 校验完整性。
 * 更新扩展包时：上传新资产并递增 RELEASE_TAG，再重新生成本文件。
 */
internal object PackCatalog {
    const val RELEASE_TAG = "packs-1"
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
        description = "本机 opencode 服务、Alpine rootfs 与命令行工具层",
        unpackBytes = 860000000L,
        files = listOf(
            PackFile("opencode-2.6.7-arm64-musl.zst", "5fa32bedf00a712a5e94ceda5d87488e82045c08a24f4d37013da618a51ba041", 113224823L, Kind.OPENCODE_ZST),
            PackFile("runtime-rootfs-2-0.tar.zst", "7c0ab38eda2709a70dad737d880cfe4bb8b39ea3c59e79bdc8be383c25af4d7f", 48908996L, Kind.ROOTFS_TAR_ZST),
            PackFile("oc-tools-1.tar.zst", "1a7f3797ead50375d9b562dd72addf62df620da46f6d0ae5f3e614e0ab1fbbd2", 139455382L, Kind.TAR_ZST),
        ),
    )

    val ANDROID = Module(
        id = "android",
        title = "Android 编译环境",
        description = "JDK 21、Android SDK、Gradle 与离线缓存，可在手机内编译 APK",
        unpackBytes = 1085000000L,
        files = listOf(
            PackFile("android-pack-3-0.tar.zst", "5509c040b9db4c33d62553791ee23ff0240f683f1635d98223155141d8975471", 425472177L, Kind.TAR_ZST),
            PackFile("gradle-deps-1.tar.zst", "083f89a934d1a21b3a8c9415c8321fc2b0e2ffff70d5608dc1c9bbb9312355ea", 115056362L, Kind.TAR_ZST),
            PackFile("sdk-meta-1.tar.zst", "d6f623c756f4fde6380ca3f9cff174aec288660ceada0449401acd3b9befc0a7", 6760L, Kind.TAR_ZST),
        ),
    )

    val modules = listOf(OC, ANDROID)

    fun module(id: String): Module? = modules.firstOrNull { it.id == id }

    fun url(file: PackFile): String = "$BASE/${file.asset}"
}
