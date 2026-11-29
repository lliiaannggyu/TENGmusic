package com.tengwear.tengmusic

import android.content.Context
import android.content.Intent
import android.net.Uri

/**
 * TENC 商店深链（v1.73：授权/登录逻辑已整体移除，仅保留跳转）。
 *
 *  - 检查更新 → 商店里本应用的更新/下载页
 *  - 反馈     → 商店里本应用的反馈页
 */
object StoreAuth {

    /** 商店包名（用于检测是否安装） */
    const val STORE_PKG = "com.tengwear.tengstore"

    private const val SCHEME = "tencstore"

    /** 本应用在商店的仓库标识（owner~~repo，~~ 代替路由斜杠） */
    const val REPO = "lliiaannggyu~~TENGmusic"

    /** 跳商店里本 App 的更新/下载页 */
    fun openUpdate(context: Context) = open(context, "$SCHEME://app/update/$REPO")

    /** 跳商店里本 App 的反馈页 */
    fun openFeedback(context: Context) = open(context, "$SCHEME://app/feedback/$REPO")

    private fun open(context: Context, uri: String) {
        try {
            context.startActivity(
                Intent(Intent.ACTION_VIEW, Uri.parse(uri)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        } catch (_: Exception) {
            // 商店未安装等：调用方用 Toast 提示
        }
    }
}
