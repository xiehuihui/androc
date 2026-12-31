package com.a2heng.androc.ui

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import com.a2heng.androc.ui.data.AppModelStore
import com.a2heng.androc.ui.data.SessionAsset
import com.a2heng.androc.ui.data.SessionInfo
import com.a2heng.androc.ui.ui.PreviewPage
import com.a2heng.androc.ui.ui.StandalonePage

/**
 * 独立预览 Activity：文件页 / 媒体页点击文件或资产都进入这里。
 * 打开、退出和返回都由系统做 Activity 级转场，系统返回手势有预测性动画；
 * 底层列表 Activity 原样留在下面，返回后目录/滚动位置不变。
 */
class PreviewActivity : ComponentActivity() {
    companion object {
        private const val EXTRA_MODE = "mode"
        private const val EXTRA_PATH = "path"
        private const val EXTRA_SESSION_ID = "session_id"
        private const val EXTRA_SESSION_TITLE = "session_title"
        private const val EXTRA_SESSION_DIR = "session_dir"
        private const val EXTRA_ASSET_ID = "asset_id"
        private const val EXTRA_MESSAGE_ID = "message_id"
        private const val EXTRA_SOURCE = "source"
        private const val EXTRA_TYPE = "type"
        private const val EXTRA_MIME = "mime"
        private const val EXTRA_NAME = "name"
        private const val EXTRA_KEY = "key"
        private const val EXTRA_BLOB_ID = "blob_id"
        private const val EXTRA_ASSET_PATH = "asset_path"
        private const val EXTRA_BYTES = "bytes"
        private const val EXTRA_DURATION = "duration"
        private const val EXTRA_CREATED = "created"
        private const val EXTRA_TEXT = "text"

        fun startFile(context: Context, path: String) {
            val intent = Intent(context, PreviewActivity::class.java).apply {
                putExtra(EXTRA_MODE, "file")
                putExtra(EXTRA_PATH, path)
            }
            context.startActivity(intent)
        }

        /** 打开已下载到本机的文件（最近下载列表）：直接读本地副本，不经过服务器。 */
        fun startLocalFile(context: Context, path: String) {
            val intent = Intent(context, PreviewActivity::class.java).apply {
                putExtra(EXTRA_MODE, "local_file")
                putExtra(EXTRA_PATH, path)
            }
            context.startActivity(intent)
        }

        fun startAsset(context: Context, session: SessionInfo, asset: SessionAsset) {
            val intent = Intent(context, PreviewActivity::class.java).apply {
                putExtra(EXTRA_MODE, "asset")
                putExtra(EXTRA_SESSION_ID, session.id)
                putExtra(EXTRA_SESSION_TITLE, session.title)
                putExtra(EXTRA_SESSION_DIR, session.directory)
                putExtra(EXTRA_ASSET_ID, asset.id)
                putExtra(EXTRA_MESSAGE_ID, asset.messageID)
                putExtra(EXTRA_SOURCE, asset.source)
                putExtra(EXTRA_TYPE, asset.type)
                putExtra(EXTRA_MIME, asset.mime)
                putExtra(EXTRA_NAME, asset.name)
                putExtra(EXTRA_KEY, asset.key)
                asset.blobID?.let { putExtra(EXTRA_BLOB_ID, it) }
                asset.path?.let { putExtra(EXTRA_ASSET_PATH, it) }
                asset.bytes?.let { putExtra(EXTRA_BYTES, it) }
                asset.durationMs?.let { putExtra(EXTRA_DURATION, it) }
                putExtra(EXTRA_CREATED, asset.created)
                // 文本兜底：避免超出 Binder 事务上限；同进程通常直接查到列表里的完整资产。
                asset.text?.take(200_000)?.let { putExtra(EXTRA_TEXT, it) }
            }
            context.startActivity(intent)
        }
    }

    private var previewToken: String = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val model = AppModelStore.get(application)
        previewToken = java.util.UUID.randomUUID().toString()
        model.activePreviewToken = previewToken
        model.closeFile()
        when (intent.getStringExtra(EXTRA_MODE)) {
            "file" -> {
                model.openFile(intent.getStringExtra(EXTRA_PATH).orEmpty())
            }
            "local_file" -> {
                model.openLocalFile(intent.getStringExtra(EXTRA_PATH).orEmpty())
            }
            else -> {
                val session = SessionInfo(
                    id = intent.getStringExtra(EXTRA_SESSION_ID).orEmpty(),
                    title = intent.getStringExtra(EXTRA_SESSION_TITLE).orEmpty(),
                    directory = intent.getStringExtra(EXTRA_SESSION_DIR).orEmpty(),
                )
                val assetID = intent.getStringExtra(EXTRA_ASSET_ID).orEmpty()
                val asset = model.sessionAssets.firstOrNull { it.id == assetID }
                    ?: SessionAsset(
                        id = assetID,
                        sessionID = session.id,
                        messageID = intent.getStringExtra(EXTRA_MESSAGE_ID).orEmpty(),
                        source = intent.getStringExtra(EXTRA_SOURCE).orEmpty(),
                        type = intent.getStringExtra(EXTRA_TYPE).orEmpty(),
                        mime = intent.getStringExtra(EXTRA_MIME).orEmpty(),
                        name = intent.getStringExtra(EXTRA_NAME).orEmpty(),
                        key = intent.getStringExtra(EXTRA_KEY).orEmpty(),
                        blobID = intent.getStringExtra(EXTRA_BLOB_ID),
                        path = intent.getStringExtra(EXTRA_ASSET_PATH),
                        bytes = intent.getLongExtra(EXTRA_BYTES, 0L).takeIf { intent.hasExtra(EXTRA_BYTES) },
                        durationMs = intent.getLongExtra(EXTRA_DURATION, 0L).takeIf { intent.hasExtra(EXTRA_DURATION) },
                        text = intent.getStringExtra(EXTRA_TEXT),
                        created = intent.getLongExtra(EXTRA_CREATED, 0L),
                    )
                model.openSessionAsset(session, asset)
            }
        }
        setContent {
            StandalonePage(model) {
                PreviewPage(model, onBack = { onBackPressedDispatcher.onBackPressed() })
            }
        }
    }

    override fun onDestroy() {
        if (isFinishing) {
            val model = AppModelStore.get(application)
            // 同一位置连续/快速重开预览时，旧 Activity 的 onDestroy 可能晚于新 Activity 的 onCreate；
            // 只有仍归本 Activity 所有才清空，否则会把新预览的正在加载状态清成“未选择要预览的内容”。
            if (model.activePreviewToken == previewToken) {
                model.activePreviewToken = null
                model.closeFile()
            }
        }
        super.onDestroy()
    }
}
