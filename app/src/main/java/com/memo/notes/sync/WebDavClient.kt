package com.memo.notes.sync

import android.util.Xml
import okhttp3.Credentials
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.xmlpull.v1.XmlPullParser
import java.io.IOException
import java.io.StringReader
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.URI
import java.net.URLDecoder
import java.net.UnknownHostException
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLException

class WebDavException(val code: Int, val userMessage: String, cause: Throwable? = null) :
    IOException(userMessage, cause)

/** PROPFIND Depth:1 返回的远端目录项元数据 */
data class WebDavEntry(
    val name: String,
    val isDir: Boolean,
    val size: Long,
    val etag: String?,
    val lastModified: Long,
)

/**
 * 标准 RFC 4918 WebDAV 客户端（基于 OkHttp），兼容坚果云、Nextcloud、OwnCloud、Alist、群晖、飞牛等服务。
 * 支持 PROPFIND / MKCOL / GET / PUT / HEAD / DELETE 及友好中文错误诊断。
 */
class WebDavClient(private val config: WebDavConfig) {
    private val authHeader = Credentials.basic(config.username.trim(), config.password, Charsets.UTF_8)

    private fun req(url: String): Request.Builder = Request.Builder()
        .url(url)
        .header("Authorization", authHeader)
        .header("User-Agent", "MemoNotes-Android/1.6")

    private inline fun <T> execute(request: Request, handle: (Int, okhttp3.Response) -> T): T {
        val resp = try {
            sharedHttp.newCall(request).execute()
        } catch (e: UnknownHostException) {
            throw WebDavException(0, "无法解析服务器域名，请检查网络或服务器地址", e)
        } catch (e: SocketTimeoutException) {
            throw WebDavException(0, "连接服务器超时，请检查网络或地址是否可达", e)
        } catch (e: ConnectException) {
            throw WebDavException(0, "无法连接到服务器，请确认地址与端口正确", e)
        } catch (e: SSLException) {
            throw WebDavException(0, "HTTPS 安全连接失败，请检查服务器证书或系统时间", e)
        } catch (e: IllegalArgumentException) {
            throw WebDavException(0, "服务器地址格式不正确，请以 https:// 或 http:// 开头", e)
        } catch (e: IOException) {
            throw WebDavException(0, "网络请求失败：${e.message ?: "请稍后重试"}", e)
        }
        resp.use { return handle(it.code, it) }
    }

    private fun httpError(code: Int): WebDavException = WebDavException(
        code = code,
        userMessage = when (code) {
            401 -> "账号或应用密码错误（401），坚果云请填写第三方应用密码"
            403 -> "无访问权限（403），请检查账号权限或同步目录"
            404 -> "远端路径不存在（404），请检查服务器基础地址"
            405, 501 -> "服务器不支持该 WebDAV 操作（$code），请确认地址为 WebDAV 入口"
            409 -> "上级目录不存在（409），请确认基础地址指向有效目录"
            423 -> "远端文件被锁定（423），请稍后重试"
            507 -> "云盘剩余空间不足（507）"
            in 500..599 -> "服务器暂时不可用（$code），请稍后重试"
            else -> "WebDAV 请求失败（HTTP $code）"
        },
    )

    /** 校验服务器地址、认证凭据并准备同步目录 */
    fun testConnection() {
        val base = config.normalizedBaseUrl()
        if (base.isEmpty()) throw WebDavException(0, "请先填写服务器地址")
        val propReq = req(base)
            .method("PROPFIND", PROPFIND_MINIMAL.toRequestBody(XML_MEDIA))
            .header("Depth", "0")
            .build()
        val propOk = execute(propReq) { code, _ ->
            when (code) {
                200, 204, 207 -> true
                401, 403, 404, 507 -> throw httpError(code)
                else -> false
            }
        }
        if (!propOk) {
            // 部分精简 WebDAV 对根目录仅响应 OPTIONS
            val optReq = req(base).method("OPTIONS", null).build()
            execute(optReq) { code, _ ->
                if (code !in 200..299 && code != 207) throw httpError(code)
            }
        }
        if (config.mode == WebDavSyncMode.MARKDOWN) {
            ensureMarkdownLayout()
        } else {
            ensureSyncLayout()
        }
    }

    /** 逐级确保 `<remoteDir>/` 存在 */
    fun ensureRootDir() {
        val base = config.normalizedBaseUrl()
        if (base.isEmpty()) throw WebDavException(0, "请先填写服务器地址")
        var current = base
        for (seg in config.remoteDirSegments()) {
            current += WebDavConfig.encodePathSegment(seg) + "/"
            mkcolIfMissing(current)
        }
    }

    /** 逐级确保 `<remoteDir>/`、`<remoteDir>/notes/`、`<remoteDir>/attachments/` 存在（原生无损模式） */
    fun ensureSyncLayout() {
        ensureRootDir()
        mkcolIfMissing(config.childUrl("notes", trailingSlash = true))
        mkcolIfMissing(config.childUrl("attachments", trailingSlash = true))
    }

    /** 逐级确保 `<remoteDir>/` 与 `<remoteDir>/assets/` 存在（开放 Markdown 互通模式） */
    fun ensureMarkdownLayout() {
        ensureRootDir()
        mkcolIfMissing(config.childUrl("assets", trailingSlash = true))
    }

    /** 逐级确保 `<remoteDir>/<relativeDir>/` 存在，并借助缓存避免重复 MKCOL */
    fun ensureRelativeDir(relativeDir: String, ensuredCache: MutableSet<String>) {
        val segments = relativeDir.split('/').filter { it.isNotEmpty() && it != "." && it != ".." }
        if (segments.isEmpty()) return
        val built = StringBuilder()
        var current = config.rootCollectionUrl()
        for (seg in segments) {
            if (built.isNotEmpty()) built.append('/')
            built.append(seg)
            val key = built.toString()
            current += WebDavConfig.encodePathSegment(seg) + "/"
            if (ensuredCache.add(key)) {
                mkcolIfMissing(current)
            }
        }
    }

    private fun mkcolIfMissing(dirUrl: String) {
        val request = req(dirUrl).method("MKCOL", EMPTY_BODY).build()
        execute(request) { code, _ ->
            when (code) {
                // 201 创建成功；405/301/302/200/204 表示目录已存在（坚果云/Nextcloud/Alist 各有返回习惯）
                200, 201, 204, 301, 302, 405 -> Unit
                // 部分服务器（如特定配置的 Nginx/Alist）对已存在目录返回 409 或 403，再用 PROPFIND 核实一次
                409, 403 -> {
                    val exists = dirExists(dirUrl)
                    if (!exists) throw httpError(code)
                }
                else -> throw httpError(code)
            }
        }
    }

    private fun dirExists(dirUrl: String): Boolean {
        val probe = req(dirUrl)
            .method("PROPFIND", PROPFIND_MINIMAL.toRequestBody(XML_MEDIA))
            .header("Depth", "0")
            .build()
        return execute(probe) { code, _ -> code == 200 || code == 207 }
    }

    /** 读取远端文件字节；文件不存在（404）返回 null */
    fun getBytes(url: String): ByteArray? {
        val request = req(url).get().build()
        return execute(request) { code, resp ->
            when (code) {
                200 -> resp.body?.bytes() ?: ByteArray(0)
                404 -> null
                else -> throw httpError(code)
            }
        }
    }

    /** 上传或覆盖远端文件，返回服务器响应中的 ETag（若有） */
    fun putBytesWithEtag(url: String, bytes: ByteArray, contentType: String = "application/octet-stream"): String? {
        val request = req(url)
            .put(bytes.toRequestBody(contentType.toMediaType()))
            .build()
        return execute(request) { code, resp ->
            if (code !in 200..299) throw httpError(code)
            normalizeEtag(resp.header("ETag"))
        }
    }

    /** 上传或覆盖远端文件 */
    fun putBytes(url: String, bytes: ByteArray, contentType: String = "application/octet-stream") {
        putBytesWithEtag(url, bytes, contentType)
    }

    /** 删除远端文件（404 视为已删除） */
    fun delete(url: String) {
        val request = req(url).delete().build()
        execute(request) { code, _ ->
            if (code !in 200..299 && code != 404) throw httpError(code)
        }
    }

    /** 检查远端单个文件是否存在（作为 listFiles 不可用时的兜底） */
    fun exists(url: String): Boolean {
        val head = req(url).head().build()
        return execute(head) { code, _ ->
            when (code) {
                in 200..299 -> true
                404 -> false
                405 -> {
                    val prop = req(url)
                        .method("PROPFIND", PROPFIND_MINIMAL.toRequestBody(XML_MEDIA))
                        .header("Depth", "0")
                        .build()
                    execute(prop) { pCode, _ -> pCode == 200 || pCode == 207 }
                }
                else -> throw httpError(code)
            }
        }
    }

    /** 列出远端目录下的直接子项（包含目录与文件的大小、ETag、最后修改时间） */
    fun listEntries(dirUrl: String): List<WebDavEntry>? {
        val request = req(dirUrl)
            .method("PROPFIND", PROPFIND_ENTRIES.toRequestBody(XML_MEDIA))
            .header("Depth", "1")
            .build()
        return execute(request) { code, resp ->
            when (code) {
                207, 200 -> {
                    val xml = resp.body?.string().orEmpty()
                    parsePropfindEntries(dirUrl, xml)
                }
                404 -> emptyList()
                401, 403 -> throw httpError(code)
                else -> null
            }
        }
    }

    /** 列出远端目录下的直接子文件名（单次 PROPFIND Depth:1，避免逐张附件发 HEAD） */
    fun listFileNames(dirUrl: String): Set<String>? {
        val entries = listEntries(dirUrl) ?: return null
        return entries.filterNot { it.isDir }.mapTo(HashSet()) { it.name }
    }

    private fun parsePropfindEntries(dirUrl: String, xml: String): List<WebDavEntry> {
        val out = ArrayList<WebDavEntry>()
        val basePathDecoded = decodeNormalizedPath(extractPath(dirUrl))
        runCatching {
            val parser = Xml.newPullParser()
            parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, true)
            parser.setInput(StringReader(xml))
            var event = parser.eventType

            var inResponse = false
            var inPropstat = false
            var inResourceType = false

            var respHref: String? = null
            var respIsDir = false
            var respSize = -1L
            var respEtag: String? = null
            var respMtime = 0L

            var psStatus = ""
            var psIsDir = false
            var psSize = -1L
            var psEtag: String? = null
            var psMtime = 0L

            while (event != XmlPullParser.END_DOCUMENT) {
                when (event) {
                    XmlPullParser.START_TAG -> {
                        val tag = parser.name.lowercase(Locale.US)
                        when {
                            tag == "response" -> {
                                inResponse = true
                                respHref = null
                                respIsDir = false
                                respSize = -1L
                                respEtag = null
                                respMtime = 0L
                            }
                            inResponse && tag == "href" -> {
                                respHref = parser.nextText().trim()
                            }
                            inResponse && tag == "propstat" -> {
                                inPropstat = true
                                psStatus = ""
                                psIsDir = false
                                psSize = -1L
                                psEtag = null
                                psMtime = 0L
                            }
                            inPropstat && tag == "resourcetype" -> {
                                inResourceType = true
                            }
                            inResourceType && tag == "collection" -> {
                                psIsDir = true
                            }
                            inPropstat && tag == "getcontentlength" -> {
                                psSize = parser.nextText().trim().toLongOrNull() ?: -1L
                            }
                            inPropstat && tag == "getetag" -> {
                                psEtag = normalizeEtag(parser.nextText())
                            }
                            inPropstat && tag == "getlastmodified" -> {
                                psMtime = parseHttpDate(parser.nextText())
                            }
                            inPropstat && tag == "status" -> {
                                psStatus = parser.nextText().trim()
                            }
                        }
                    }
                    XmlPullParser.END_TAG -> {
                        val tag = parser.name.lowercase(Locale.US)
                        when {
                            tag == "resourcetype" -> inResourceType = false
                            tag == "propstat" && inPropstat -> {
                                inPropstat = false
                                if (psStatus.isEmpty() || psStatus.contains(" 200 ")) {
                                    if (psIsDir) respIsDir = true
                                    if (psSize >= 0L) respSize = psSize
                                    if (psEtag != null) respEtag = psEtag
                                    if (psMtime > 0L) respMtime = psMtime
                                }
                            }
                            tag == "response" && inResponse -> {
                                inResponse = false
                                val rawHref = respHref.orEmpty()
                                if (rawHref.isNotEmpty()) {
                                    val hrefPathDecoded = decodeNormalizedPath(extractPath(rawHref))
                                    if (hrefPathDecoded.isNotEmpty() && hrefPathDecoded != basePathDecoded) {
                                        val name = hrefPathDecoded.substringAfterLast('/')
                                        if (name.isNotEmpty()) {
                                            out += WebDavEntry(
                                                name = name,
                                                isDir = respIsDir || rawHref.endsWith("/"),
                                                size = respSize,
                                                etag = respEtag,
                                                lastModified = respMtime,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                event = parser.next()
            }
        }
        return out
    }

    private fun extractPath(rawUrlOrPath: String): String = runCatching {
        if (rawUrlOrPath.startsWith("http://", true) || rawUrlOrPath.startsWith("https://", true)) {
            URI(rawUrlOrPath).rawPath
        } else {
            rawUrlOrPath.substringBefore('?')
        }
    }.getOrDefault(rawUrlOrPath)

    private fun decodeNormalizedPath(rawPath: String): String {
        val trimmed = rawPath.trim().trimEnd('/')
        if (trimmed.isEmpty()) return ""
        return trimmed.split('/').joinToString("/") { seg ->
            if (seg.isEmpty()) "" else runCatching {
                URLDecoder.decode(seg.replace("+", "%2B"), Charsets.UTF_8.name())
            }.getOrDefault(seg)
        }
    }

    private fun normalizeEtag(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        val cleaned = raw.trim().removePrefix("W/").removePrefix("w/").trim().trim('"')
        return cleaned.ifEmpty { null }
    }

    private fun parseHttpDate(raw: String?): Long {
        if (raw.isNullOrBlank()) return 0L
        val text = raw.trim()
        val formats = arrayOf(
            "EEE, dd MMM yyyy HH:mm:ss zzz",
            "EEE, dd-MMM-yy HH:mm:ss zzz",
            "EEE MMM d HH:mm:ss yyyy",
            "yyyy-MM-dd'T'HH:mm:ss'Z'",
            "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'",
            "yyyy-MM-dd'T'HH:mm:ssXXX",
        )
        for (pattern in formats) {
            val parsed = runCatching {
                SimpleDateFormat(pattern, Locale.US).apply {
                    timeZone = TimeZone.getTimeZone("GMT")
                }.parse(text)?.time
            }.getOrNull()
            if (parsed != null && parsed > 0L) return parsed
        }
        return 0L
    }

    companion object {
        private val XML_MEDIA = "application/xml; charset=utf-8".toMediaType()
        private val EMPTY_BODY = ByteArray(0).toRequestBody(null)
        private const val PROPFIND_MINIMAL =
            """<?xml version="1.0" encoding="utf-8"?><d:propfind xmlns:d="DAV:"><d:prop><d:resourcetype/></d:prop></d:propfind>"""
        private const val PROPFIND_ENTRIES =
            """<?xml version="1.0" encoding="utf-8"?><d:propfind xmlns:d="DAV:"><d:prop><d:resourcetype/><d:getcontentlength/><d:getetag/><d:getlastmodified/></d:prop></d:propfind>"""

        private val sharedHttp: OkHttpClient by lazy {
            OkHttpClient.Builder()
                .connectTimeout(15, TimeUnit.SECONDS)
                .readTimeout(45, TimeUnit.SECONDS)
                .writeTimeout(45, TimeUnit.SECONDS)
                .followRedirects(true)
                .followSslRedirects(true)
                .build()
        }
    }
}
