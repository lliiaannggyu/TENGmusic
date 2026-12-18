package com.tengwear.tengmusic

import android.content.Context

/**
 * 播放器通用设置（歌词颜色等）的本地持久化。
 * 与 FavoritesRepository 类似，统一用 SharedPreferences 存储。
 */
object SettingsRepository {
    private const val PREF = "tengmusic_settings"

    /** 歌词颜色模式：0 = 跟随专辑封面主色，1 = 使用用户自定义色 */
    private const val KEY_LYRIC_COLOR_MODE = "lyric_color_mode"

    /** 自定义歌词颜色（0xAARRGGBB） */
    private const val KEY_LYRIC_CUSTOM_COLOR = "lyric_custom_color"

    /** 播放器 UI 主题：0 = 经典（白色半透明胶囊），1 = M3E（底部三瓣长胶囊） */
    private const val KEY_UI_THEME = "ui_theme"

    /** 进度环半径占屏幕短边比例（0.05 ~ 0.50；0.50 时圆环直径正好等于屏幕短边，即顶到圆屏边缘，为物理上限；0.05 可缩到很小） */
    private const val KEY_RING_RADIUS_FRAC = "ring_radius_frac"

    /** 进度环描边粗细（dp） */
    private const val KEY_RING_STROKE = "ring_stroke"

    /**
     * 进度条样式：0 = 圆环（默认，经典进度环），1 = 波浪圆环（M3E 官方
     * CircularWavyProgressIndicator 同款：轨道为平弧，进度为正弦波沿弧流动）。
     */
    private const val KEY_PROGRESS_STYLE = "progress_style"

    /** 进度条样式：圆环 */
    const val PROGRESS_STYLE_RING = 0

    /** 进度条样式：波浪（M3E 官方波浪形） */
    const val PROGRESS_STYLE_WAVY = 1

    /** 歌词切换动画（LyricTransition.ordinal） */
    private const val KEY_LYRIC_TRANSITION = "lyric_transition"

    /** 歌词字号（sp，12 ~ 22，默认 15） */
    private const val KEY_LYRIC_FONT_SIZE = "lyric_font_size"

    /**
     * 局域网传歌压缩阈值（MB）：待传文件体积超过它时先压缩再传输，
     * 对方收到后自动解压。默认 20MB。
     */
    private const val KEY_LAN_COMPRESS_MB = "lan_compress_threshold_mb"

    fun getLyricColorMode(context: Context): Int =
        context.getSharedPreferences("tengmusic_settings", Context.MODE_PRIVATE)
            .getInt(KEY_LYRIC_COLOR_MODE, 0)

    fun getUiTheme(context: Context): Int =
        context.getSharedPreferences("tengmusic_settings", Context.MODE_PRIVATE)
            .getInt(KEY_UI_THEME, 0)

    fun getRingRadiusFrac(context: Context): Float =
        context.getSharedPreferences("tengmusic_settings", Context.MODE_PRIVATE)
            .getFloat(KEY_RING_RADIUS_FRAC, 0.47f)
            // 读取时也钳制：旧版本可能存过超出可见范围的值，迁移时拉回可见范围
            .coerceIn(0.05f, 0.50f)

    fun getRingStroke(context: Context): Float =
        context.getSharedPreferences("tengmusic_settings", Context.MODE_PRIVATE)
            .getFloat(KEY_RING_STROKE, 5f)

    fun getLyricCustomColor(context: Context): Int =
        context.getSharedPreferences("tengmusic_settings", Context.MODE_PRIVATE)
            .getInt(KEY_LYRIC_CUSTOM_COLOR, 0xFFFFFFFF.toInt())

    fun setLyricColorMode(context: Context, mode: Int) {
        context.getSharedPreferences("tengmusic_settings", Context.MODE_PRIVATE)
            .edit()
            .putInt(KEY_LYRIC_COLOR_MODE, mode)
            .apply()
    }

    fun setLyricCustomColor(context: Context, color: Int) {
        context.getSharedPreferences("tengmusic_settings", Context.MODE_PRIVATE)
            .edit()
            .putInt(KEY_LYRIC_CUSTOM_COLOR, color)
            .apply()
    }

    fun setUiTheme(context: Context, theme: Int) {
        context.getSharedPreferences("tengmusic_settings", Context.MODE_PRIVATE)
            .edit()
            .putInt(KEY_UI_THEME, theme)
            .apply()
    }

    fun setRingRadiusFrac(context: Context, frac: Float) {
        context.getSharedPreferences("tengmusic_settings", Context.MODE_PRIVATE)
            .edit()
            .putFloat(KEY_RING_RADIUS_FRAC, frac.coerceIn(0.05f, 0.50f))
            .apply()
    }

    fun setRingStroke(context: Context, dp: Float) {
        context.getSharedPreferences("tengmusic_settings", Context.MODE_PRIVATE)
            .edit()
            .putFloat(KEY_RING_STROKE, dp.coerceIn(2f, 12f))
            .apply()
    }

    /** 进度条样式（0 = 圆环，1 = 波浪），默认圆环 */
    fun getProgressStyle(context: Context): Int =
        context.getSharedPreferences("tengmusic_settings", Context.MODE_PRIVATE)
            .getInt(KEY_PROGRESS_STYLE, PROGRESS_STYLE_RING)

    fun setProgressStyle(context: Context, style: Int) {
        val v = if (style == PROGRESS_STYLE_WAVY) PROGRESS_STYLE_WAVY else PROGRESS_STYLE_RING
        context.getSharedPreferences("tengmusic_settings", Context.MODE_PRIVATE)
            .edit()
            .putInt(KEY_PROGRESS_STYLE, v)
            .apply()
    }

    fun getLyricTransition(context: Context): Int =
        context.getSharedPreferences("tengmusic_settings", Context.MODE_PRIVATE)
            .getInt(KEY_LYRIC_TRANSITION, 0)

    fun setLyricTransition(context: Context, id: Int) {
        context.getSharedPreferences("tengmusic_settings", Context.MODE_PRIVATE)
            .edit()
            .putInt(KEY_LYRIC_TRANSITION, id)
            .apply()
    }

    /** 歌词字号（sp），读取时钳制在手表可读范围 12 ~ 22 */
    fun getLyricFontSize(context: Context): Float =
        context.getSharedPreferences("tengmusic_settings", Context.MODE_PRIVATE)
            .getFloat(KEY_LYRIC_FONT_SIZE, 15f)
            .coerceIn(12f, 22f)

    fun setLyricFontSize(context: Context, sp: Float) {
        context.getSharedPreferences("tengmusic_settings", Context.MODE_PRIVATE)
            .edit()
            .putFloat(KEY_LYRIC_FONT_SIZE, sp.coerceIn(12f, 22f))
            .apply()
    }

    /** 局域网传歌压缩阈值（MB），读取时钳制在 1 ~ 100 */
    fun getLanCompressThresholdMb(context: Context): Int =
        context.getSharedPreferences("tengmusic_settings", Context.MODE_PRIVATE)
            .getInt(KEY_LAN_COMPRESS_MB, 20)
            .coerceIn(1, 100)

    fun setLanCompressThresholdMb(context: Context, mb: Int) {
        context.getSharedPreferences("tengmusic_settings", Context.MODE_PRIVATE)
            .edit()
            .putInt(KEY_LAN_COMPRESS_MB, mb.coerceIn(1, 100))
            .apply()
    }

    // ---------------- 专辑流表冠手感（滚动速度 / 惯性） ----------------

    private const val KEY_CROWN_SCROLL_SENS = "crown_scroll_sens"
    private const val KEY_CROWN_FLING = "crown_fling"

    /** 专辑流表冠滚动速度倍率（0.5 ~ 3.0，默认 1 = 官方默认手感） */
    fun getCrownScrollSens(context: Context): Float =
        context.getSharedPreferences("tengmusic_settings", Context.MODE_PRIVATE)
            .getFloat(KEY_CROWN_SCROLL_SENS, 1f)
            .coerceIn(0.5f, 3f)

    fun setCrownScrollSens(context: Context, v: Float) {
        context.getSharedPreferences("tengmusic_settings", Context.MODE_PRIVATE)
            .edit()
            .putFloat(KEY_CROWN_SCROLL_SENS, v.coerceIn(0.5f, 3f))
            .apply()
    }

    /** 专辑流表冠惯性倍率（0.5 ~ 3.0，默认 1 = 官方默认惯性） */
    fun getCrownFling(context: Context): Float =
        context.getSharedPreferences("tengmusic_settings", Context.MODE_PRIVATE)
            .getFloat(KEY_CROWN_FLING, 1f)
            .coerceIn(0.5f, 3f)

    fun setCrownFling(context: Context, v: Float) {
        context.getSharedPreferences("tengmusic_settings", Context.MODE_PRIVATE)
            .edit()
            .putFloat(KEY_CROWN_FLING, v.coerceIn(0.5f, 3f))
            .apply()
    }

    // ---------------- 专辑流翻页震动（时长 / 强度） ----------------

    private const val KEY_FLOW_BUZZ_MS = "flow_buzz_ms"
    private const val KEY_FLOW_BUZZ_AMP = "flow_buzz_amp"

    /** 专辑流每翻一张专辑的震动时长（ms，5 ~ 40，默认 12） */
    fun getFlowBuzzDuration(context: Context): Int =
        context.getSharedPreferences("tengmusic_settings", Context.MODE_PRIVATE)
            .getInt(KEY_FLOW_BUZZ_MS, 12)
            .coerceIn(5, 40)

    fun setFlowBuzzDuration(context: Context, ms: Int) {
        context.getSharedPreferences("tengmusic_settings", Context.MODE_PRIVATE)
            .edit()
            .putInt(KEY_FLOW_BUZZ_MS, ms.coerceIn(5, 40))
            .apply()
    }

    /** 专辑流翻页震动强度（%，10 ~ 100，默认 100 = 系统默认强度） */
    fun getFlowBuzzStrength(context: Context): Int =
        context.getSharedPreferences("tengmusic_settings", Context.MODE_PRIVATE)
            .getInt(KEY_FLOW_BUZZ_AMP, 100)
            .coerceIn(10, 100)

    fun setFlowBuzzStrength(context: Context, pct: Int) {
        context.getSharedPreferences("tengmusic_settings", Context.MODE_PRIVATE)
            .edit()
            .putInt(KEY_FLOW_BUZZ_AMP, pct.coerceIn(10, 100))
            .apply()
    }

    // ---------------- 专辑流展开动画开关（v1.74） ----------------

    private const val KEY_FLOW_ANIM = "flow_anim_enabled"

    /** 专辑流打开时的「从中间向两边」展开动画开关（默认开启） */
    fun getFlowAnimEnabled(context: Context): Boolean =
        context.getSharedPreferences("tengmusic_settings", Context.MODE_PRIVATE)
            .getBoolean(KEY_FLOW_ANIM, true)

    fun setFlowAnimEnabled(context: Context, on: Boolean) {
        context.getSharedPreferences("tengmusic_settings", Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_FLOW_ANIM, on)
            .apply()
    }

    // ---------------- 自定义在线音源（网易云接口兼容 / LX 脚本） ----------------

    private const val KEY_MUSIC_SOURCES = "music_sources"

    /** 读取全部自定义音源（存为 JSON 数组；解析失败视为空） */
    fun getMusicSources(context: Context): List<MusicSource> {
        return try {
            val raw = context.getSharedPreferences("tengmusic_settings", Context.MODE_PRIVATE)
                .getString(KEY_MUSIC_SOURCES, null) ?: return emptyList()
            val arr = org.json.JSONArray(raw)
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val url = o.optString("baseUrl", "").trim()
                if (url.isBlank()) null else MusicSource(
                    o.optString("name", "").trim(),
                    url,
                    // v1.75：旧版本保存的音源没有 kind 字段（默认 rest），或用户升级前已添加过 /script 地址，
                    // 这里按地址强制纠偏为 LX，避免把 LX 脚本当 REST 接口搜索导致「返回格式无法解析」
                    if (o.optString("kind", "").trim() == MusicSource.KIND_LX ||
                        MusicSource.looksLikeLxUrl(url)
                    ) MusicSource.KIND_LX else MusicSource.KIND_REST,
                )
            }
        } catch (_: Throwable) {
            emptyList()
        }
    }

    /** 追加一个音源（自动去重：同基址不重复加） */
    fun addMusicSource(context: Context, source: MusicSource) {
        val cur = getMusicSources(context)
        if (cur.any { it.baseUrl == source.baseUrl.trim() }) return
        saveMusicSources(context, cur + source.copy(baseUrl = source.baseUrl.trim()))
    }

    /** 更新某音源的类型（如后台探测到其实是 LX 脚本后回写） */
    fun updateMusicSourceKind(context: Context, baseUrl: String, kind: String) {
        val cur = getMusicSources(context)
        val idx = cur.indexOfFirst { it.baseUrl == baseUrl.trim() }
        if (idx < 0 || cur[idx].kind == kind) return
        val copy = cur.toMutableList()
        copy[idx] = copy[idx].copy(kind = kind)
        saveMusicSources(context, copy)
    }

    /** 按下标删除音源 */
    fun removeMusicSource(context: Context, index: Int) {
        val cur = getMusicSources(context).toMutableList()
        if (index !in cur.indices) return
        cur.removeAt(index)
        saveMusicSources(context, cur)
    }

    private fun saveMusicSources(context: Context, list: List<MusicSource>) {
        val arr = org.json.JSONArray()
        list.forEach {
            arr.put(org.json.JSONObject().apply {
                put("name", it.name)
                put("baseUrl", it.baseUrl)
                put("kind", it.kind)
            })
        }
        context.getSharedPreferences("tengmusic_settings", Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_MUSIC_SOURCES, arr.toString())
            .apply()
    }
}

// ---------------- 专辑排序 / 文件管理器记忆目录（v1.47）----------------

private const val KEY_ALBUM_ORDER = "album_order"
private const val KEY_PICKER_LAST_DIR = "picker_last_dir"

/**
 * 专辑流 / 专辑列表的自定义排序（键序列，越靠前越靠左）。
 * 键格式：普通专辑 "id:<albumId>"、自定义专辑 "custom:<id>"。
 * 列表里没有的专辑按名称排在已排序项之后。
 */
fun getAlbumOrder(context: Context): List<String> =
    context.getSharedPreferences("tengmusic_settings", Context.MODE_PRIVATE)
        .getString(KEY_ALBUM_ORDER, "")?.split("|")?.filter { it.isNotBlank() } ?: emptyList()

fun setAlbumOrder(context: Context, order: List<String>) {
    context.getSharedPreferences("tengmusic_settings", Context.MODE_PRIVATE)
        .edit().putString(KEY_ALBUM_ORDER, order.joinToString("|")).apply()
}

/** 内置文件管理器上次打开的目录（专辑封面选择等场景，每次打开接着上次的位置） */
fun getPickerLastDir(context: Context): String =
    context.getSharedPreferences("tengmusic_settings", Context.MODE_PRIVATE)
        .getString(KEY_PICKER_LAST_DIR, "") ?: ""

fun setPickerLastDir(context: Context, path: String) {
    context.getSharedPreferences("tengmusic_settings", Context.MODE_PRIVATE)
        .edit().putString(KEY_PICKER_LAST_DIR, path).apply()
}
