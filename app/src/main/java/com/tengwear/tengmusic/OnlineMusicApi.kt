package com.tengwear.tengmusic

import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/** 一条在线搜索结果 */
data class OnlineSong(
    val id: String,
    val title: String,
    val artist: String,
    val album: String,
    val durationMs: Long,
    /** 专辑封面地址（v1.78：酷我封面 / 网易云兼容接口 picUrl） */
    val coverUrl: String? = null,
) {
    val durationText: String
        get() {
            val s = durationMs / 1000
            return "%d:%02d".format(s / 60, s % 60)
        }
}

/** 下载音质选项（v1.82） */
enum class DownloadQuality(val label: String, val detail: String) {
    STANDARD("标准", "128K · MP3"),
    HIGH("高品", "320K · MP3"),
    LOSSLESS("无损", "FLAC"),
}

/**
 * 在线音源访问层（网易云接口兼容协议，HttpURLConnection 零依赖实现）。
 *
 * 搜索：  GET {base}/search?keywords=&type=1&limit=&page=
 * 取链接：GET {base}/song/url/v1?id=&level=standard，失败回退 {base}/song/url?id=
 * 响应解析宽松：兼容 result.songs / data(数组或对象) / songs / list 等常见结构。
 */
object OnlineMusicApi {

    private const val UA = "Mozilla/5.0 (Linux; Android 13; Wear OS) TENGMUSIC/1.35"

    /** 搜索歌曲；网络失败/解析失败抛 IOException */
    fun search(baseUrl: String, keyword: String, page: Int = 1, limit: Int = 30): List<OnlineSong> {
        val base = trimBase(baseUrl)
        val url = base + "/search?keywords=" + enc(keyword) +
            "&type=1&limit=" + limit + "&page=" + page +
            "&offset=" + (page - 1) * limit
        val text = httpText(url) ?: throw IOException("搜索请求失败（网络/音源不可达）")
        val songs = parseSongs(text)
        if (songs.isEmpty()) throw IOException("音源返回了无法解析的结果")
        return songs
    }

    /** 取歌曲播放直链；全部候选接口失败抛 IOException */
    fun playUrl(baseUrl: String, id: String): String {
        val base = trimBase(baseUrl)
        val candidates = listOf(
            base + "/song/url/v1?id=" + enc(id) + "&level=exhigh",
            base + "/song/url/v1?id=" + enc(id) + "&level=standard",
            base + "/song/url?id=" + enc(id),
            base + "/song/url/v1?id=" + enc(id),
        )
        for (u in candidates) {
            val text = httpText(u) ?: continue
            val link = parsePlayUrl(text)
            if (!link.isNullOrBlank() && link.startsWith("http")) return link
        }
        throw IOException("取播放链接失败（该音源可能不提供此歌曲）")
    }

    /**
     * 下载音频到输出流；[onProgress] 回调已下载字节。
     * 音源直链可能是 302 重定向，HttpURLConnection 默认会跟随同协议跳转。
     */
    fun download(audioUrl: String, out: OutputStream, onProgress: (Long) -> Unit) {
        val conn = URL(audioUrl).openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 15000
            conn.readTimeout = 30000
            conn.instanceFollowRedirects = true
            conn.setRequestProperty("User-Agent", UA)
            if (conn.responseCode !in 200..299) throw IOException("下载 HTTP " + conn.responseCode)
            conn.inputStream.use { input ->
                val buf = ByteArray(64 * 1024)
                var got = 0L
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    got += n
                    onProgress(got)
                }
                out.flush()
            }
        } finally {
            conn.disconnect()
        }
    }

    /**
     * 酷我搜索（v1.74）：LX 脚本音源（只有 musicUrl、没有搜索）的内置搜索后端。
     * 走酷我公开 r.s 明文 JSON 接口；返回 id = 酷我 songmid（脚本 kw 渠道所需）。
     */
    fun searchKw(keyword: String, page: Int = 1, limit: Int = 30): List<OnlineSong> {
        val url = "https://search.kuwo.cn/r.s?client=kt&all=" + enc(keyword) +
            "&pn=" + (page - 1) + "&rn=" + limit +
            "&uid=794762570&ver=kwplayer_ar_9.2.2.1&vipver=1&show_copyright_off=1&newver=1" +
            "&ft=music&cluster=0&strategy=2012&encoding=utf8&rformat=json&vermerge=1&mobi=1&issubtitle=1"
        val text = httpText(url) ?: throw IOException("搜索请求失败（网络/音源不可达）")
        val arr = try {
            JSONObject(text).optJSONArray("abslist")
        } catch (_: Throwable) {
            null
        } ?: throw IOException("音源返回了无法解析的结果")
        val list = mutableListOf<OnlineSong>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val id = o.optString("MUSICRID", "").removePrefix("MUSIC_").trim()
            val title = cleanKwText(o.optString("SONGNAME", ""))
            if (id.isBlank() || title.isBlank()) continue
            val dur = o.optString("DURATION", "").trim().toLongOrNull() ?: 0L
            list.add(
                OnlineSong(
                    id = id,
                    title = title,
                    artist = cleanKwText(o.optString("ARTIST", "")),
                    album = cleanKwText(o.optString("ALBUM", "")),
                    durationMs = dur * 1000L,
                    coverUrl = kwCoverUrl(o.optString("web_albumpic_short", "")),
                )
            )
        }
        if (list.isEmpty()) throw IOException("音源返回了无法解析的结果")
        return list
    }

    /**
     * 酷我按音质取直链（v1.82 泛化自 v1.78 的 320k 逻辑）：
     *  - 标准：128k MP3
     *  - 高品：320k MP3
     *  - 无损：FLAC（2000kflac）
     * 校验：返回码 200、格式匹配、码率达到下限，且时长不能明显短于歌曲时长（挡掉试听片段）。
     * 音源不提供该音质时返回 null。
     */
    fun kwQualityUrl(rid: String, quality: DownloadQuality, expectedDurationMs: Long = 0L): String? {
        if (rid.isBlank()) return null
        val brParam: String
        val minBitrate: Int
        val wantFormat: String
        when (quality) {
            DownloadQuality.STANDARD -> { brParam = "128kmp3"; minBitrate = 96; wantFormat = "mp3" }
            DownloadQuality.HIGH -> { brParam = "320kmp3"; minBitrate = 320; wantFormat = "mp3" }
            DownloadQuality.LOSSLESS -> { brParam = "2000kflac"; minBitrate = 500; wantFormat = "flac" }
        }
        val url = "https://nmobi.kuwo.cn/mobi.s?f=web&type=convert_url_with_sign&br=" + brParam +
            "&rid=" + enc(rid) + "&source=kwplayercar_ar_6.0.0.9_B_jiakong_vh.apk&user=7e09dbb97053f47e"
        val text = httpText(url, 8000) ?: return null
        return try {
            val root = JSONObject(text)
            if (root.optInt("code", 0) != 200) return null
            val data = root.optJSONObject("data") ?: return null
            val link = data.optString("url", "")
            if (!link.startsWith("http")) return null
            val dur = data.optInt("duration", 0)
            if (expectedDurationMs > 5000 && dur > 0 && dur * 1000L < expectedDurationMs * 4 / 5) return null
            if (data.optInt("bitrate", 0) < minBitrate) return null
            val fmt = data.optString("format", "")
            if (fmt.isNotEmpty() && !fmt.equals(wantFormat, true)) return null
            link
        } catch (_: Throwable) {
            null
        }
    }

    /** 酷我 320k MP3 直链（v1.78 保留供在线播放默认高音质使用） */
    fun kwHighQualityUrl(rid: String, expectedDurationMs: Long = 0L): String? =
        kwQualityUrl(rid, DownloadQuality.HIGH, expectedDurationMs)

    /**
     * REST（网易云兼容）音源按音质取直链（v1.82）：
     *  - 标准：level=standard / br=128000
     *  - 高品：level=exhigh / br=320000
     *  - 无损：level=lossless / br=999000
     * 音源不提供该音质返回 null。
     */
    fun restQualityUrl(baseUrl: String, id: String, quality: DownloadQuality): String? {
        val base = trimBase(baseUrl)
        val level: String
        val br: String
        when (quality) {
            DownloadQuality.STANDARD -> { level = "standard"; br = "128000" }
            DownloadQuality.HIGH -> { level = "exhigh"; br = "320000" }
            DownloadQuality.LOSSLESS -> { level = "lossless"; br = "999000" }
        }
        val candidates = listOf(
            base + "/song/url/v1?id=" + enc(id) + "&level=" + level,
            base + "/song/url?id=" + enc(id) + "&br=" + br,
        )
        for (u in candidates) {
            val text = httpText(u, 8000) ?: continue
            val link = parsePlayUrl(text)
            if (!link.isNullOrBlank() && link.startsWith("http")) return link
        }
        return null
    }

    /** 探测某首歌在指定音源下是否有目标音质（供下载页选项可用性展示） */
    fun probeQuality(song: OnlineSong, isLx: Boolean, baseUrl: String, quality: DownloadQuality): Boolean {
        return try {
            if (isLx) kwQualityUrl(song.id, quality, song.durationMs) != null
            else restQualityUrl(baseUrl, song.id, quality) != null
        } catch (_: Throwable) {
            false
        }
    }

    /** 酷我搜索结果的相对封面路径（如 120/s4s11/...jpg）→ 500 尺寸封面地址 */
    private fun kwCoverUrl(short: String): String? {
        val s = short.trim()
        if (s.isEmpty()) return null
        val path = s.replaceFirst(Regex("^\\d+/"), "500/")
        val full = if (path.startsWith("http")) path else "https://img4.kuwo.cn/star/albumcover/$path"
        return full
    }

    /**
     * 取歌词原文（LRC 文本）：
     *  1. 音源自带接口：LX 走酷我 songinfoandlrc，REST 走 /lyric?id=
     *  2. v1.83 兜底：酷我歌词接口开始返回「音乐查询失败」后，改用网易云公开搜索
     *     + /api/song/lyric 按歌名/歌手/时长挑最匹配的一首取词
     *  3. 再兜底：LRCLIB 公开歌词库 lrclib.net/api/search
     * 全部失败返回 null。
     */
    fun fetchLyricsText(song: OnlineSong, isLx: Boolean, baseUrl: String): String? {
        val own = try {
            if (isLx) {
                httpText("https://m.kuwo.cn/newh5/singles/songinfoandlrc?musicId=" + enc(song.id), 6000)
                    ?.let { parseKwLrcJson(it) }
            } else {
                httpText(trimBase(baseUrl) + "/lyric?id=" + enc(song.id), 6000)
                    ?.let { JSONObject(it).optJSONObject("lrc")?.optString("lyric", "")?.ifBlank { null } }
            }
        } catch (_: Throwable) {
            null
        }
        if (!own.isNullOrBlank()) return own
        // 网易云候选（按歌名+歌手+时长打分，已按可信度降序）
        val neCands = try {
            neteaseSearchCandidates(song)
        } catch (_: Throwable) {
            emptyList()
        }
        // 先试高可信候选（歌名/歌手都对得上，或歌名+时长都对得上）
        if (neCands.isNotEmpty()) {
            fetchNeteaseLyric(neCands.filter { it.first >= 70 }.map { it.second }, 3)?.let { return it }
        }
        // 再试 LRCLIB（曲库完整、带同步时间轴）
        try {
            lrclibLyric(song)?.let { return it }
        } catch (_: Throwable) {
        }
        // 最后对网易云放宽到同名/包含歌名的候选（翻唱版通常与原版歌词一致）
        return try {
            fetchNeteaseLyric(neCands.map { it.second }, 5)
        } catch (_: Throwable) {
            null
        }
    }

    // ---------------- 歌词兜底（v1.83） ----------------

    /** 归一化匹配键：去空白/标点/括号并转小写 */
    private fun normKey(s: String): String = s.lowercase()
        .replace(Regex("[\\s·・,，.。!！?？、\\-—_~:：;；'\"“”‘’()（）\\[\\]【】《》<>/\\\\]+"), "")

    /** 去掉歌名里的版本括号（「(Live)」「（深情版）」等），保留歌名主体 */
    private fun stripSongVersion(s: String): String {
        val t = s.replace(Regex("[（(\\[【].*?[)）\\]】]"), " ").trim()
        return t.ifBlank { s.trim() }
    }

    /** 歌手名拆分（多歌手用 / 、 , & feat/ft 分隔） */
    private fun artistTokens(artist: String): List<String> =
        artist.split(Regex("[/、,，&]|feat\\.?|ft\\.?", RegexOption.IGNORE_CASE))
            .map { normKey(it) }.filter { it.length >= 2 }

    /** 网易云搜索请求头：实测带上 Referer 与客户端 Cookie 可避开 301/-462 风控 */
    private val NETEASE_HEADERS = mapOf(
        "User-Agent" to "Mozilla/5.0 (iPhone; CPU iPhone OS 16_0 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Mobile/15E148",
        "Referer" to "https://music.163.com/",
        "Cookie" to "os=ios; appver=8.9.0",
    )

    /**
     * 网易云公开搜索：按「歌名 + 歌手」与「歌名」各查一次，
     * 返回 (可信度分数, songId) 列表（已按分数降序、去重）。
     */
    private fun neteaseSearchCandidates(song: OnlineSong): List<Pair<Int, String>> {
        val title = stripSongVersion(song.title)
        val artist = stripSongVersion(song.artist)
        if (title.isBlank()) return emptyList()
        val queries = LinkedHashSet<String>()
        if (artist.isNotBlank()) queries.add("$title $artist")
        queries.add(title)
        val out = LinkedHashMap<String, Int>()
        for (q in queries) {
            val text = httpText(
                "https://music.163.com/api/cloudsearch/pc?s=" + enc(q) + "&type=1&limit=10",
                7000,
                NETEASE_HEADERS,
            ) ?: continue
            val songs = try {
                JSONObject(text).optJSONObject("result")?.optJSONArray("songs")
            } catch (_: Throwable) {
                null
            } ?: continue
            for ((score, id) in pickNeteaseSongs(songs, title, artist, song.durationMs)) {
                val old = out[id]
                if (old == null || score > old) out[id] = score
            }
            if (out.isNotEmpty()) break
        }
        return out.entries.map { it.value to it.key }.sortedByDescending { it.first }
    }

    /** 逐个候选取歌词，返回第一个带时间戳的非空 LRC；最多尝试 [maxTry] 个 */
    private fun fetchNeteaseLyric(ids: List<String>, maxTry: Int): String? {
        var tried = 0
        for (id in ids) {
            if (tried >= maxTry) break
            tried++
            val ly = httpText(
                "https://music.163.com/api/song/lyric?id=$id&lv=1&kv=1&tv=-1", 7000, NETEASE_HEADERS
            ) ?: continue
            val lrc = try {
                JSONObject(ly).optJSONObject("lrc")?.optString("lyric", "")
            } catch (_: Throwable) {
                null
            }
            if (!lrc.isNullOrBlank() && lrc.contains("[")) return lrc
        }
        return null
    }

    /** 在网易云搜索结果里按可信度打分（歌名必须相关），返回 (分数, songId) 列表 */
    private fun pickNeteaseSongs(songs: JSONArray, title: String, artist: String, durMs: Long): List<Pair<Int, String>> {
        val nt = normKey(title)
        val na = normKey(artist)
        val tokens = artistTokens(artist)
        val scored = mutableListOf<Pair<Int, String>>()
        for (i in 0 until songs.length()) {
            val o = songs.optJSONObject(i) ?: continue
            val id = o.optString("id", "")
            if (id.isBlank()) continue
            val name = normKey(stripSongVersion(o.optString("name", "")))
            val ar = o.optJSONArray("ar")
            val singers = buildString {
                if (ar != null) for (j in 0 until ar.length()) {
                    val n = ar.optJSONObject(j)?.optString("name", "") ?: ""
                    if (n.isNotEmpty()) {
                        append(n)
                        append(' ')
                    }
                }
            }
            val sa = normKey(singers)
            // 歌名必须相关（同歌名 / 包含），否则可能拿到同歌手的别的歌 → 错配歌词
            val nameScore = when {
                name.isEmpty() || nt.isEmpty() -> 0
                name == nt -> 50
                name.contains(nt) || nt.contains(name) -> 30
                else -> 0
            }
            if (nameScore == 0) continue
            var score = nameScore
            if (sa.isNotEmpty()) {
                score += when {
                    na.isNotEmpty() && (sa.contains(na) || na.contains(sa)) -> 40
                    tokens.any { sa.contains(it) } -> 40
                    else -> 0
                }
            }
            val d = o.optLong("dt", 0L)
            if (durMs > 5000 && d > 0) {
                val diff = kotlin.math.abs(d - durMs)
                score += when {
                    diff < 2500 -> 35
                    diff < 8000 -> 15
                    else -> 0
                }
            }
            scored.add(score to id)
        }
        return scored.sortedByDescending { it.first }
    }

    /** LRCLIB 公开歌词库兜底：优先同步歌词；只有纯文本时按行均分时间轴 */
    private fun lrclibLyric(song: OnlineSong): String? {
        val title = stripSongVersion(song.title)
        val artist = stripSongVersion(song.artist)
        if (title.isBlank()) return null
        val q = (title + " " + artist).trim()
        val text = httpText("https://lrclib.net/api/search?q=" + enc(q), 8000) ?: return null
        val arr = try {
            JSONArray(text)
        } catch (_: Throwable) {
            null
        } ?: return null
        val nt = normKey(title)
        val na = normKey(artist)
        val tokens = artistTokens(artist)
        var bestScore = 0
        var bestSynced: String? = null
        var bestPlain: String? = null
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val synced = o.optString("syncedLyrics", "")
            val plain = o.optString("plainLyrics", "")
            if (synced.isBlank() && plain.isBlank()) continue
            val tn = normKey(stripSongVersion(o.optString("trackName", "")))
            val an = normKey(o.optString("artistName", ""))
            val dur = (o.optDouble("duration", 0.0) * 1000).toLong()
            var score = 0
            if (tn.isNotEmpty() && nt.isNotEmpty()) {
                score += when {
                    tn == nt -> 50
                    tn.contains(nt) || nt.contains(tn) -> 30
                    else -> 0
                }
            }
            if (score == 0) continue
            if (an.isNotEmpty()) {
                score += when {
                    na.isNotEmpty() && (an.contains(na) || na.contains(an)) -> 40
                    tokens.any { an.contains(it) } -> 40
                    else -> 0
                }
            }
            if (song.durationMs > 5000 && dur > 5000) {
                val diff = kotlin.math.abs(dur - song.durationMs)
                score += when {
                    diff < 2500 -> 35
                    diff < 8000 -> 15
                    else -> 0
                }
            }
            score += if (synced.isNotBlank()) 10 else 4
            if (score > bestScore) {
                bestScore = score
                bestSynced = synced.ifBlank { null }
                bestPlain = plain.ifBlank { null }
            }
        }
        if (bestScore < 35) return null
        return bestSynced ?: bestPlain?.let { plainToLrc(it, song.durationMs) }
    }

    /** 纯文本歌词 → 按行均分时间轴的 LRC（避免 LrcParser 全部落到 0 秒） */
    private fun plainToLrc(plain: String, durMs: Long): String? {
        val lines = plain.lines().map { it.trim() }.filter { it.isNotEmpty() }
        if (lines.isEmpty()) return null
        val total = if (durMs > 5000) durMs else lines.size * 4000L
        val step = total / (lines.size + 1)
        return buildString {
            lines.forEachIndexed { idx, l ->
                val ms = step * (idx + 1)
                append(
                    String.format(
                        java.util.Locale.US, "[%02d:%02d.%02d]%s",
                        ms / 60000, ms / 1000 % 60, ms % 1000 / 10, l,
                    )
                ).append('\n')
            }
        }.ifBlank { null }
    }

    /** 酷我 lrclist JSON → 标准 LRC 文本 */
    private fun parseKwLrcJson(text: String): String? {
        val arr = try {
            JSONObject(text).optJSONObject("data")?.optJSONArray("lrclist")
        } catch (_: Throwable) {
            null
        } ?: return null
        val sb = StringBuilder()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val sec = o.optString("time", "").toDoubleOrNull() ?: continue
            val lyric = cleanKwText(o.optString("lineLyric", ""))
            val totalMs = (sec * 1000).toLong().coerceAtLeast(0L)
            val mm = totalMs / 60000
            val ss = totalMs / 1000 % 60
            val xx = totalMs % 1000 / 10
            sb.append(String.format(java.util.Locale.US, "[%02d:%02d.%02d]%s", mm, ss, xx, lyric)).append('\n')
        }
        return sb.toString().ifBlank { null }
    }

    /** 下载任意 URL 的字节（封面图片等）；失败返回 null */
    fun fetchBytes(url: String, timeoutMs: Int = 10000): ByteArray? = try {
        val conn = URL(url).openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = timeoutMs
            conn.readTimeout = timeoutMs
            conn.instanceFollowRedirects = true
            conn.setRequestProperty("User-Agent", UA)
            if (conn.responseCode in 200..299) {
                conn.inputStream.use { it.readBytes() }
            } else null
        } finally {
            conn.disconnect()
        }
    } catch (_: Throwable) {
        null
    }

    private fun cleanKwText(s: String): String = s
        .replace("&nbsp;", " ")
        .replace("&amp;", "&")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&quot;", "\"")
        .replace("&apos;", "'")
        .replace("&#039;", "'")
        .replace("&#39;", "'")
        .trim()

    /** 抓取任意文本内容（导入音源时探测是否为 LX 脚本用）；失败返回 null */
    fun fetchText(url: String, timeoutMs: Int = 8000): String? = httpText(url, timeoutMs)

    /** 内容是否像洛雪音乐（LX）自定义源脚本 */
    fun looksLikeLxScript(text: String): Boolean {
        if (text.length < 32) return false
        val sample = text.take(8192)
        if (text.contains("globalThis.lx") || text.contains("lx.on(") || text.contains("lx.send(")) return true
        return sample.contains("@name") && (text.contains("lx.request") || text.contains("EVENT_NAMES"))
    }

    // ---------------- 内部：HTTP 与 JSON 宽松解析 ----------------

    private fun httpText(
        url: String,
        timeoutMs: Int = 12000,
        headers: Map<String, String>? = null,
    ): String? = try {
        val conn = URL(url).openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = timeoutMs
            conn.readTimeout = timeoutMs
            conn.instanceFollowRedirects = true
            conn.setRequestProperty("User-Agent", UA)
            headers?.forEach { (k, v) -> conn.setRequestProperty(k, v) }
            if (conn.responseCode in 200..299) {
                conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            } else null
        } finally {
            conn.disconnect()
        }
    } catch (_: Throwable) {
        null
    }

    /** 从文本里解析歌曲数组；找不到任何可识别结构时抛 IOException */
    internal fun parseSongs(text: String): List<OnlineSong> {
        val root = try {
            JSONObject(text)
        } catch (_: Throwable) {
            // 有些音源直接返回数组
            try {
                return JSONArray(text).let { collectSongs(it) }
            } catch (_: Throwable) {
                throw IOException("音源返回格式无法解析")
            }
        }
        val arr = root.optJSONObject("result")?.optJSONArray("songs")
            ?: root.optJSONObject("result")?.optJSONArray("list")
            ?: root.optJSONObject("data")?.optJSONArray("songs")
            ?: root.optJSONObject("data")?.optJSONArray("list")
            ?: root.optJSONArray("data")
            ?: root.optJSONArray("songs")
            ?: root.optJSONArray("list")
            ?: root.optJSONArray("result")
        return if (arr != null) collectSongs(arr) else emptyList()
    }

    private fun collectSongs(arr: JSONArray): List<OnlineSong> {
        val list = mutableListOf<OnlineSong>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val id = o.optString("id", "").ifBlank {
                o.optString("songId", "").ifBlank {
                    val l = o.optLong("id", -1L)
                    if (l > 0) l.toString() else ""
                }
            }
            if (id.isBlank()) continue
            val title = o.optString("name", "").ifBlank { o.optString("title", "") }
            if (title.isBlank()) continue
            list.add(
                OnlineSong(
                    id = id,
                    title = title,
                    artist = artistOf(o),
                    album = albumOf(o),
                    durationMs = o.optLong("duration", 0L).takeIf { it > 0 }
                        ?: o.optLong("durationMs", 0L).takeIf { it > 0 }
                        ?: o.optLong("dt", 0L),
                    coverUrl = coverOf(o),
                )
            )
        }
        return list
    }

    private fun artistOf(o: JSONObject): String {
        // artists: [{name},...]（网易云）
        val arr = o.optJSONArray("artists")
        if (arr != null && arr.length() > 0) {
            val names = (0 until arr.length()).mapNotNull { arr.optJSONObject(it)?.optString("name") }
                .filter { it.isNotBlank() }
            if (names.isNotEmpty()) return names.joinToString("/")
        }
        return o.optString("artist", "")
            .ifBlank { o.optString("artistName", "") }
            .ifBlank { o.optString("singer", "") }
    }

    private fun albumOf(o: JSONObject): String {
        val albumObj = o.optJSONObject("album")
        if (albumObj != null) {
            val n = albumObj.optString("name", "")
            if (n.isNotBlank()) return n
        }
        return o.optString("album", "").ifBlank { o.optString("albumName", "") }
    }

    /** 网易云兼容结构的封面：al.picUrl / album.picUrl / picUrl / cover */
    private fun coverOf(o: JSONObject): String? {
        fun pick(u: String?) = u?.trim()?.takeIf { it.startsWith("http") }
        pick(o.optJSONObject("al")?.optString("picUrl"))?.let { return it }
        pick(o.optJSONObject("album")?.optString("picUrl"))?.let { return it }
        pick(o.optString("picUrl"))?.let { return it }
        pick(o.optString("cover"))?.let { return it }
        pick(o.optString("coverUrl"))?.let { return it }
        return null
    }

    private fun parsePlayUrl(text: String): String? = try {
        val root = JSONObject(text)
        val data = root.optJSONArray("data")?.optJSONObject(0)
            ?: root.optJSONObject("data")
        data?.optString("url", "")?.ifBlank { null }
            ?: root.optString("url", "").ifBlank { null }
    } catch (_: Throwable) {
        null
    }

    private fun trimBase(b: String): String = b.trim().trimEnd('/')

    private fun enc(s: String): String = URLEncoder.encode(s, "UTF-8")
}
