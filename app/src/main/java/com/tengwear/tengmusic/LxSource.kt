package com.tengwear.tengmusic

import com.dokar.quickjs.QuickJs
import com.dokar.quickjs.binding.function
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.security.SecureRandom

/**
 * 洛雪音乐（lx-music）自定义源脚本运行器（v1.74）。
 *
 * 脚本是 JS，通过 `lx.on('request', handler)` 注册解析回调，handler 必须返回 Promise，
 * resolve 歌曲直链。脚本只有 musicUrl（没有搜索），搜索由 [OnlineMusicApi.searchKw]
 * 完成（songmid 与脚本 kw 渠道对应）。
 *
 * 运行时：quickjs-kt（QuickJS）。脚本里的 HTTP 通过同步垫片 `__nativeHttp` 走
 * HttpURLConnection（在 IO 线程阻塞执行）；Promise 微任务由 quickjs-kt 的
 * evaluate 内部自动抽干；setTimeout 由垫片排队、外层循环 `__runTimers()` 驱动。
 *
 * 同一脚本地址的运行时会缓存复用（首次初始化要解析 600KB 混淆脚本，数秒），
 * 换音源时自动关闭旧的并重建。
 */
object LxSource {

    private const val UA = "Mozilla/5.0 (Linux; Android 13; Wear OS) TENGMUSIC"

    private val mutex = Mutex()

    private class Runtime(
        val scriptUrl: String,
        val qjs: QuickJs,
    )

    private var rt: Runtime? = null

    /**
     * 用 LX 脚本解析歌曲直链（挂起函数，请在 IO 协程调用）。
     *
     * @param source 脚本渠道：kw（默认，和内置酷我搜索对应）/ wy / kg / tx / mg
     * @param quality 128k / 320k / flac / flac24bit
     */
    suspend fun musicUrl(
        scriptUrl: String,
        songmid: String,
        name: String,
        singer: String,
        source: String = "kw",
        quality: String = "128k",
    ): String = mutex.withLock {
        val runtime = ensureRuntime(scriptUrl)
        val q = runtime.qjs
        val infoJson = JSONObject().apply {
            put("songmid", songmid)
            put("name", name)
            put("singer", singer)
        }.toString()
        val aSource = JSONObject.quote(source)
        val aQuality = JSONObject.quote(quality)
        val aInfo = JSONObject.quote(infoJson)
        q.evaluate<Any?>("globalThis.__lxInvoke($aSource, $aQuality, $aInfo)")
        var done = false
        var i = 0
        while (!done && i < 120) {
            q.evaluate<Any?>("globalThis.__runTimers()")
            done = q.evaluate<Boolean>("globalThis.__lxDone === true")
            if (!done) delay(50)
            i++
        }
        if (!done) throw IOException("音源脚本解析超时")
        val raw = q.evaluate<String>("globalThis.__lxResult")
        val obj = try {
            JSONObject(raw)
        } catch (_: Throwable) {
            throw IOException("音源脚本返回异常")
        }
        if (obj.optBoolean("ok", false)) {
            val url = obj.optString("url", "")
            if (url.startsWith("http")) return@withLock url
            throw IOException("音源脚本未返回有效链接")
        }
        throw IOException("音源解析失败：" + obj.optString("err", "未知错误"))
    }

    /** 取（或重建）脚本运行时：同一地址复用，避免每首歌都重新初始化脚本 */
    private suspend fun ensureRuntime(scriptUrl: String): Runtime {
        rt?.let { if (it.scriptUrl == scriptUrl && !it.qjs.isClosed) return it }
        val script = OnlineMusicApi.fetchText(scriptUrl, 10000)
            ?: throw IOException("音源脚本下载失败（网络不可达）")
        val q = QuickJs.create(jobDispatcher = Dispatchers.IO)
        try {
            q.function("__nativeHttp") { args ->
                val method = args.getOrNull(0)?.toString() ?: "GET"
                val url = args.getOrNull(1)?.toString() ?: ""
                val headersJson = args.getOrNull(2)?.toString() ?: ""
                val body = args.getOrNull(3)?.toString() ?: ""
                rawHttp(method, url, headersJson, body)
            }
            q.function("__nativeMd5") { args -> md5(args.getOrNull(0)?.toString() ?: "") }
            q.function("__nativeRandomHex") { args ->
                val n = (args.getOrNull(0)?.toString()?.toIntOrNull() ?: 8).coerceIn(1, 64)
                val bytes = ByteArray(n)
                SecureRandom().nextBytes(bytes)
                bytes.joinToString("") { "%02x".format(it) }
            }
            q.evaluate<Any?>(PRELUDE)
            q.evaluate<Any?>(script, filename = "lx-source.js")
            val hasHandler = q.evaluate<Boolean>("globalThis.__lxState.hasHandler()")
            if (!hasHandler) throw IOException("脚本未注册请求处理（不是有效的洛雪音源？）")
        } catch (t: Throwable) {
            runCatching { q.close() }
            if (t is CancellationException) throw t
            throw IOException("音源脚本初始化失败：" + (t.message ?: t.javaClass.simpleName))
        }
        rt?.let { old -> runCatching { old.qjs.close() } }
        val r = Runtime(scriptUrl, q)
        rt = r
        return r
    }

    /**
     * 脚本垫片里的同步 HTTP：返回 "状态码\n响应体"，或 "ERR 原因\n"。
     * 用首行协议避免在 JS 侧做 JSON 转义。
     */
    private fun rawHttp(method: String, url: String, headersJson: String, body: String): String {
        return try {
            val conn = URL(url).openConnection() as HttpURLConnection
            try {
                conn.connectTimeout = 8000
                conn.readTimeout = 12000
                conn.requestMethod = if (method.equals("POST", true)) "POST" else "GET"
                conn.instanceFollowRedirects = true
                conn.setRequestProperty("User-Agent", UA)
                if (headersJson.isNotBlank()) {
                    runCatching {
                        val h = JSONObject(headersJson)
                        for (key in h.keys()) {
                            val v = h.optString(key, "")
                            if (v.isNotEmpty() && !key.equals("User-Agent", true)) {
                                conn.setRequestProperty(key, v)
                            }
                        }
                    }
                }
                if (body.isNotEmpty() && conn.requestMethod == "POST") {
                    conn.doOutput = true
                    conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
                }
                val code = conn.responseCode
                val stream = if (code in 200..299) conn.inputStream else (conn.errorStream ?: conn.inputStream)
                val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
                "$code\n$text"
            } finally {
                conn.disconnect()
            }
        } catch (t: Throwable) {
            "ERR " + (t.message ?: t.javaClass.simpleName).replace("\n", " ") + "\n"
        }
    }

    private fun md5(s: String): String =
        MessageDigest.getInstance("MD5").digest(s.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

    /**
     * LX 运行时垫片：
     *  - globalThis.lx（EVENT_NAMES / env / version / currentScriptInfo / on / send / request / utils）
     *  - lx.request 走同步的 `__nativeHttp`
     *  - Promise 微任务交给 quickjs-kt 自动抽干；setTimeout 排队等待外层 `__runTimers()` 抽干
     *  - `__lxInvoke(...)` 调用注册的 request handler 并等待 Promise 落定，写入 `__lxResult`
     */
    private val PRELUDE = """
(function(){
  var __handler = null, __inited = null, __timers = [];
  globalThis.setTimeout = function(fn, ms){ __timers.push(fn); return __timers.length; };
  globalThis.clearTimeout = function(){};
  globalThis.__runTimers = function(){
    if (!__timers.length) return 0;
    var t = __timers; __timers = [];
    for (var i = 0; i < t.length; i++) { try { t[i](); } catch(e) {} }
    return t.length;
  };
  globalThis.__lxState = {
    hasHandler: function(){ return !!__handler; },
    inited: function(){ return __inited ? JSON.stringify(__inited) : 'null'; }
  };
  globalThis.__lxDone = false;
  globalThis.__lxResult = '';
  globalThis.lx = {
    EVENT_NAMES: { request: 'request', inited: 'inited', updateAlert: 'updateAlert' },
    env: 'desktop',
    version: '2.0.0',
    currentScriptInfo: { name: 'lx', description: '', version: '', author: '', homepage: '', rawScript: '' },
    on: function(name, h){ if (name === 'request') __handler = h; },
    send: function(name, data){ if (name === 'inited') __inited = data; },
    request: function(url, options, callback){
      try {
        options = options || {};
        var m = (options.method || 'GET').toUpperCase();
        var headers = '';
        try { headers = JSON.stringify(options.headers || {}); } catch(e) {}
        var body = options.body == null ? '' : (typeof options.body === 'string' ? options.body : JSON.stringify(options.body));
        var raw = __nativeHttp(m, String(url), headers, body);
        var i = raw.indexOf('\n');
        var head = raw.substring(0, i), rest = raw.substring(i + 1);
        if (head.indexOf('ERR') === 0) { callback(new Error(head.substring(4)), null, null); }
        else {
          var status = parseInt(head, 10) || 0;
          callback(null, { statusCode: status, status: status, headers: {}, body: rest }, rest);
        }
      } catch (e) { callback(e, null, null); }
      return function(){};
    },
    utils: {
      crypto: {
        md5: function(s){ return __nativeMd5(String(s)); },
        randomBytes: function(n){ return __nativeRandomHex(n); },
        aesEncrypt: function(){ return ''; },
        rsaEncrypt: function(){ return ''; }
      },
      buffer: { from: function(s){ return String(s); }, bufToString: function(b){ return String(b); } },
      zlib: { inflate: function(b){ return Promise.resolve(b); }, deflate: function(b){ return Promise.resolve(b); } }
    }
  };
  globalThis.__lxInvoke = function(source, quality, infoJson){
    globalThis.__lxDone = false;
    globalThis.__lxResult = '';
    try {
      if (!__handler) {
        globalThis.__lxResult = JSON.stringify({ ok: false, err: '脚本未注册请求处理' });
        globalThis.__lxDone = true;
        return true;
      }
      var p = __handler({ source: source, action: 'musicUrl', info: { type: quality, musicInfo: JSON.parse(infoJson) } });
      Promise.resolve(p).then(
        function(v){
          var u = (typeof v === 'string') ? v : ((v && v.url) || '');
          globalThis.__lxResult = JSON.stringify({ ok: true, url: String(u) });
          globalThis.__lxDone = true;
        },
        function(e){
          globalThis.__lxResult = JSON.stringify({ ok: false, err: String((e && e.message) || e) });
          globalThis.__lxDone = true;
        }
      );
    } catch (e) {
      globalThis.__lxResult = JSON.stringify({ ok: false, err: String((e && e.message) || e) });
      globalThis.__lxDone = true;
    }
    return true;
  };
})();
""".trimIndent()
}
