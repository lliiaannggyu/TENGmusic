package com.tengwear.tengmusic

/**
 * 自定义在线音源（v1.74 起支持两类）：
 *
 * - [KIND_REST] 网易云接口兼容 API：
 *     搜索   GET {base}/search?keywords=关键词&type=1&limit=30&page=1
 *     取链接 GET {base}/song/url/v1?id=<id>&level=standard （回退 {base}/song/url?id=<id>）
 * - [KIND_LX] 洛雪音乐（lx-music）自定义源脚本（.js，如 https://xxx/script）：
 *     脚本只提供 musicUrl 解析；搜索由内置酷我公开接口完成（songmid 对应脚本 kw 渠道），
 *     直链由脚本在其聚合接口里解析（详见 [LxSource]）。
 */
data class MusicSource(
    /** 展示名（可留空，默认用域名） */
    val name: String,
    /** API 基址（REST）或脚本地址（LX） */
    val baseUrl: String,
    /** 音源类型：rest / lx */
    val kind: String = KIND_REST,
) {
    val displayName: String
        get() = name.ifBlank {
            baseUrl.removePrefix("https://").removePrefix("http://").substringBefore('/')
        }

    val isLxScript: Boolean get() = kind == KIND_LX

    companion object {
        const val KIND_REST = "rest"
        const val KIND_LX = "lx"

        /** 仅凭地址猜是否 LX 脚本（/script、.js 结尾）；其余在添加后按内容探测 */
        fun looksLikeLxUrl(url: String): Boolean {
            val path = url.substringBefore('?').substringBefore('#').trimEnd('/').lowercase()
            return path.endsWith("/script") || path.endsWith(".js")
        }
    }
}
