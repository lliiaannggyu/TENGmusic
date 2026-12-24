package com.tengwear.tengmusic

import android.app.SearchManager
import android.content.Context
import android.content.Intent
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 外部语音口令播放协议（v1.79）：
 *
 * 调用方（如 TengBixby / 其他语音助手）通过以下任一方式请求播放：
 *  1) 显式 Intent：action = [ACTION_PLAY]，ComponentName = com.tengwear.tengmusic/.MainActivity
 *     额外参数：query（歌名 / 歌手 / 专辑关键词，可空 = 播放本地曲库）、
 *               mode（auto | local | online，默认 auto：本地优先，找不到再在线搜索）、
 *               request_id（调用方自定义，用于把结果广播对应回去）、
 *               caller_pkg（调用方包名，结果广播只发往该包）
 *  2) 标准语音播放 Intent：[ACTION_MEDIA_PLAY_FROM_SEARCH]（关键词在 SearchManager.QUERY）
 *  3) 深链：tengmusic://play?q=关键词&mode=auto
 *
 * 处理完成后本应用向 caller_pkg 发送结果广播 [ACTION_RESULT]，携带：
 *  request_id, query, stage（searching | playing | error）, ok, result_mode（local | online）,
 *  title, artist, message
 */
object VoicePlay {
    const val ACTION_PLAY = "com.tengwear.tengmusic.action.PLAY"
    const val ACTION_RESULT = "com.tengwear.tengmusic.PLAY_RESULT"
    const val ACTION_MEDIA_PLAY_FROM_SEARCH = "android.media.action.MEDIA_PLAY_FROM_SEARCH"
    const val SCHEME = "tengmusic"

    const val EXTRA_QUERY = "query"
    const val EXTRA_MODE = "mode"
    const val EXTRA_REQUEST_ID = "request_id"
    const val EXTRA_CALLER = "caller_pkg"
    const val EXTRA_STAGE = "stage"
    const val EXTRA_OK = "ok"
    const val EXTRA_RESULT_MODE = "result_mode"
    const val EXTRA_TITLE = "title"
    const val EXTRA_ARTIST = "artist"
    const val EXTRA_MESSAGE = "message"

    const val STAGE_SEARCHING = "searching"
    const val STAGE_PLAYING = "playing"
    const val STAGE_ERROR = "error"

    const val MODE_AUTO = "auto"
    const val MODE_LOCAL = "local"
    const val MODE_ONLINE = "online"

    data class Request(
        val query: String,
        val mode: String,
        val requestId: String,
        val caller: String,
        val receivedAt: Long = System.currentTimeMillis(),
    )

    private val _pending = MutableStateFlow<Request?>(null)

    /** 待处理的外部播放请求：MainActivity 解析 Intent 后提交，根界面消费后交给 ViewModel 处理 */
    val pending: StateFlow<Request?> = _pending.asStateFlow()

    fun submit(req: Request) {
        _pending.value = req
    }

    fun consume() {
        _pending.value = null
    }

    /** 从启动/新到达的 Intent 里解析播放请求；不是播放请求返回 null */
    fun parseIntent(intent: Intent?): Request? {
        if (intent == null) return null
        val action = intent.action ?: return null
        val query: String
        val mode: String
        when (action) {
            ACTION_PLAY -> {
                query = intent.getStringExtra(EXTRA_QUERY)
                    ?: intent.getStringExtra(SearchManager.QUERY)
                    ?: intent.getStringExtra(Intent.EXTRA_TEXT)
                    ?: ""
                mode = intent.getStringExtra(EXTRA_MODE) ?: MODE_AUTO
            }
            ACTION_MEDIA_PLAY_FROM_SEARCH -> {
                query = intent.getStringExtra(SearchManager.QUERY)
                    ?: intent.getStringExtra(EXTRA_QUERY)
                    ?: intent.getStringExtra(Intent.EXTRA_TEXT)
                    ?: ""
                mode = intent.getStringExtra(EXTRA_MODE) ?: MODE_AUTO
            }
            Intent.ACTION_VIEW -> {
                val data = intent.data ?: return null
                if (!SCHEME.equals(data.scheme, ignoreCase = true)) return null
                query = data.getQueryParameter("q")
                    ?: data.getQueryParameter("query")
                    ?: data.getQueryParameter("search_query")
                    ?: ""
                mode = data.getQueryParameter("mode") ?: MODE_AUTO
            }
            else -> return null
        }
        val caller = intent.getStringExtra(EXTRA_CALLER)
            ?: intent.`package`
            ?: ""
        val requestId = intent.getStringExtra(EXTRA_REQUEST_ID) ?: ""
        return Request(
            query = query.trim(),
            mode = normalizeMode(mode),
            requestId = requestId,
            caller = caller,
        )
    }

    fun normalizeMode(mode: String?): String {
        val m = mode?.trim()?.lowercase() ?: MODE_AUTO
        return if (m == MODE_LOCAL || m == MODE_ONLINE) m else MODE_AUTO
    }

    /** 把处理阶段的进展/结果发回调用方；未提供调用方包名时只静默丢弃，避免广播污染其他应用 */
    fun notifyResult(
        context: Context,
        req: Request,
        stage: String,
        ok: Boolean,
        mode: String = "",
        title: String = "",
        artist: String = "",
        message: String = "",
    ) {
        val caller = req.caller.trim()
        if (caller.isEmpty() || caller == context.packageName) return
        val i = Intent(ACTION_RESULT).apply {
            setPackage(caller)
            putExtra(EXTRA_QUERY, req.query)
            putExtra(EXTRA_REQUEST_ID, req.requestId)
            putExtra(EXTRA_STAGE, stage)
            putExtra(EXTRA_OK, ok)
            putExtra(EXTRA_RESULT_MODE, mode)
            putExtra(EXTRA_TITLE, title)
            putExtra(EXTRA_ARTIST, artist)
            putExtra(EXTRA_MESSAGE, message)
        }
        try {
            context.sendBroadcast(i)
        } catch (_: Throwable) {
        }
    }
}
