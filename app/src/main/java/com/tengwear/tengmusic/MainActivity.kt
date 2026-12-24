package com.tengwear.tengmusic

import android.Manifest
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.viewmodel.compose.viewModel
import com.tengwear.tengmusic.lan.LanManager
import com.tengwear.tengmusic.ui.AgreementScreen
import com.tengwear.tengmusic.ui.WearMusicApp

class MainActivity : ComponentActivity() {

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { /* 授权失败则媒体库为空 / 旧系统无法落盘接收歌曲，可后续提示 */ }

    // 使用协议同意状态（持久化，同意后不再弹出）
    private var eulaAgreed by mutableStateOf(false)

    /** 启动阶段：0 协议 1 主界面（v1.73 起移除登录授权环节） */
    private var stage by mutableStateOf(0)

    /** 尚未同意协议时先暂存的外部语音播放请求（同意后立即提交，不至于丢请求） */
    private var pendingVoice: VoicePlay.Request? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val prefs = getSharedPreferences("user_prefs", MODE_PRIVATE)
        eulaAgreed = prefs.getBoolean("eula_agreed", false)

        stage = if (eulaAgreed) 1 else 0
        if (stage == 1) startAppServices()

        // 外部语音口令启动（v1.79）：先解析 Intent；已同意协议则直接提交，否则暂存到同意后
        pendingVoice = VoicePlay.parseIntent(intent)
        if (stage == 1) flushPendingVoice()

        setContent {
            when (stage) {
                0 -> AgreementScreen(
                    onAgree = {
                        prefs.edit().putBoolean("eula_agreed", true).apply()
                        eulaAgreed = true
                        stage = 1
                        startAppServices()
                        flushPendingVoice()
                    },
                    onDecline = { finishAffinity() },
                )
                else -> WearMusicApp(viewModel())
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        // 应用已在运行时再次收到语音播放请求（singleTop）：交给根界面切换/开始播放
        val req = VoicePlay.parseIntent(intent) ?: return
        if (stage == 1) VoicePlay.submit(req) else pendingVoice = req
    }

    private fun flushPendingVoice() {
        val req = pendingVoice ?: return
        pendingVoice = null
        VoicePlay.submit(req)
    }

    /** 权限申请 + 局域网服务：仅在使用协议同意后执行 */
    private fun startAppServices() {
        // 运行时申请本地音乐读取权限（按系统版本区分）；
        // API 28 及以下还需写权限才能把「传歌」收到的文件落进公共音乐目录
        val perms = when {
            Build.VERSION.SDK_INT >= 33 ->
                arrayOf(Manifest.permission.READ_MEDIA_AUDIO)
            Build.VERSION.SDK_INT <= 28 ->
                arrayOf(
                    Manifest.permission.READ_EXTERNAL_STORAGE,
                    Manifest.permission.WRITE_EXTERNAL_STORAGE,
                )
            else ->
                arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
        }
        permissionLauncher.launch(perms)

        // 局域网：开 UDP 发现 + TCP 传输服务，并清掉上次异常退出的缓存残留
        LanManager.start(applicationContext)
    }

    override fun onDestroy() {
        // 发 bye 让对端立刻知道我们下线，并关闭 socket
        LanManager.stop()
        super.onDestroy()
    }
}
