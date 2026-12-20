package com.jondude.clearsight.link

import android.content.Context
import com.jondude.clearsight.BuildConfig
import com.jondude.clearsight.brain.Item
import com.jondude.clearsight.brain.ItemState
import com.jondude.clearsight.brain.Mode
import com.jondude.clearsight.brain.ModeEngine
import com.jondude.clearsight.brain.Outcome
import com.jondude.clearsight.brain.RuleKind
import com.jondude.clearsight.brain.Scorer
import com.jondude.clearsight.data.Store
import com.jondude.clearsight.service.CalendarReader
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.util.concurrent.Executors

/** What the glasses get for one item. */
@Serializable
data class HudItem(
    val id: String,
    val app: String,
    val who: String,
    val title: String,
    val text: String,
    val reason: String,
    val time: Long,
    val pinned: Boolean,
    val shown: Boolean,
)

@Serializable
data class HudNext(val title: String, val begin: Long, val end: Long, val location: String, val until: String)

/** Everything the glasses' home screen needs in one answer. */
@Serializable
data class HudState(
    val v: Int = 1,
    val now: Long,
    val mode: String,
    val modeLabel: String,
    val manual: Boolean,
    val next: HudNext?,
    val inMeeting: Boolean,
    val top: List<HudItem>,
    val heldCount: Int,
    val latest: HudItem?,
    val breakAt: Long,
    val appVersion: String,
)

/**
 * A tiny web server that only listens on this phone (127.0.0.1:8738). It serves the glasses app to the
 * Even app's web view and answers its questions. Nothing else on the network can reach it, and every
 * data request needs the token you approved when pairing.
 */
// Only the application context is kept, which lives as long as the app, so it cannot leak an activity.
@android.annotation.SuppressLint("StaticFieldLeak")
object LinkServer {
    const val PORT = 8738
    private const val MAX_BODY = 16 * 1024
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    @Volatile private var socket: ServerSocket? = null
    private val pool = Executors.newFixedThreadPool(4)
    private lateinit var app: Context

    @Synchronized
    fun start(ctx: Context) {
        app = ctx.applicationContext
        Store.init(app)
        if (socket?.isClosed == false) return
        val s = runCatching { ServerSocket(PORT, 16, InetAddress.getByName("127.0.0.1")) }.getOrNull() ?: return
        s.reuseAddress = true
        socket = s
        Thread({
            while (!s.isClosed) {
                val client = try { s.accept() } catch (e: SocketException) { break }
                pool.execute { handle(client) }
            }
        }, "clearsight-link").apply { isDaemon = true }.start()
    }

    val running get() = socket?.isClosed == false

    private class Req(val method: String, val path: String, val query: Map<String, String>, val headers: Map<String, String>, val body: String)

    private fun handle(client: Socket) {
        client.use { c ->
            c.soTimeout = 10_000
            val req = runCatching { read(BufferedInputStream(c.getInputStream())) }.getOrNull() ?: return
            val out = c.getOutputStream()
            val host = req.headers["host"].orEmpty().substringBefore(':')
            // A web page elsewhere can't trick the phone into reaching this server under another name.
            if (host != "127.0.0.1" && host != "localhost") return send(out, 403, "text/plain", "Forbidden".toByteArray())
            runCatching { route(req, out) }.onFailure { send(out, 500, "application/json", """{"error":"server"}""".toByteArray()) }
        }
    }

    private fun read(input: InputStream): Req? {
        val head = ByteArrayOutputStream()
        var last4 = 0
        while (true) {
            val b = input.read()
            if (b < 0) return null
            head.write(b)
            last4 = (last4 shl 8) or b
            if (last4 == 0x0D0A0D0A) break
            if (head.size() > 16 * 1024) return null
        }
        val lines = head.toString(Charsets.UTF_8.name()).split("\r\n").filter { it.isNotEmpty() }
        val first = lines.firstOrNull()?.split(' ') ?: return null
        if (first.size < 2) return null
        val headers = lines.drop(1).mapNotNull { l ->
            val i = l.indexOf(':')
            if (i <= 0) null else l.substring(0, i).trim().lowercase() to l.substring(i + 1).trim()
        }.toMap()
        val len = headers["content-length"]?.toIntOrNull() ?: 0
        if (len > MAX_BODY) return null
        val body = ByteArray(len)
        var got = 0
        while (got < len) {
            val n = input.read(body, got, len - got)
            if (n < 0) break
            got += n
        }
        val target = first[1]
        val path = target.substringBefore('?')
        val query = target.substringAfter('?', "").split('&').filter { '=' in it }.associate {
            java.net.URLDecoder.decode(it.substringBefore('='), "UTF-8") to java.net.URLDecoder.decode(it.substringAfter('='), "UTF-8")
        }
        return Req(first[0].uppercase(), path, query, headers, String(body, 0, got, Charsets.UTF_8))
    }

    private fun send(out: OutputStream, code: Int, type: String, body: ByteArray) {
        val status = mapOf(200 to "OK", 204 to "No Content", 400 to "Bad Request", 401 to "Unauthorized", 403 to "Forbidden", 404 to "Not Found", 500 to "Server Error")[code] ?: "OK"
        val head = buildString {
            append("HTTP/1.1 $code $status\r\n")
            append("Content-Type: $type\r\n")
            append("Content-Length: ${body.size}\r\n")
            append("Cache-Control: no-store\r\n")
            append("Access-Control-Allow-Origin: *\r\n")
            append("Access-Control-Allow-Methods: GET, POST, OPTIONS\r\n")
            append("Access-Control-Allow-Headers: content-type, x-clearsight-token\r\n")
            // The packaged glasses app is served from elsewhere; this lets it reach the phone.
            append("Access-Control-Allow-Private-Network: true\r\n")
            append("Connection: close\r\n\r\n")
        }
        runCatching {
            out.write(head.toByteArray())
            out.write(body)
            out.flush()
        }
    }

    private fun sendJson(out: OutputStream, text: String, code: Int = 200) = send(out, code, "application/json; charset=utf-8", text.toByteArray())

    private fun route(req: Req, out: OutputStream) {
        if (req.method == "OPTIONS") return send(out, 204, "text/plain", ByteArray(0))
        if (!req.path.startsWith("/api/")) return serveAsset(req.path, out)

        when (req.path) {
            "/api/health" -> return sendJson(out, """{"ok":true,"app":"clearsight","version":"${BuildConfig.VERSION_NAME}"}""")
            "/api/pair" -> return pair(req, out)
        }
        if (!Store.isToken(req.headers["x-clearsight-token"])) return sendJson(out, """{"error":"pair"}""", 401)
        Store.glassesSeen()
        CalendarReader.refresh(app)
        Store.tickMode()

        when {
            req.path == "/api/state" -> sendJson(out, json.encodeToString(HudState.serializer(), state()))
            req.path == "/api/held" -> sendJson(out, json.encodeToString(kotlinx.serialization.builtins.ListSerializer(HudItem.serializer()),
                Scorer.held(Store.state.value.items, System.currentTimeMillis()).map { hud(it, 200) }))
            req.path.startsWith("/api/item/") -> {
                val it = Store.item(req.path.removePrefix("/api/item/")) ?: return sendJson(out, """{"error":"gone"}""", 404)
                sendJson(out, json.encodeToString(HudItem.serializer(), hud(it, 900)))
            }
            req.path == "/api/feedback" && req.method == "POST" -> {
                val body = runCatching { json.parseToJsonElement(req.body).jsonObject }.getOrNull() ?: return sendJson(out, """{"error":"body"}""", 400)
                feedback(body)
                sendJson(out, """{"ok":true}""")
            }
            req.path == "/api/mode" && req.method == "POST" -> {
                val body = runCatching { json.parseToJsonElement(req.body).jsonObject }.getOrNull() ?: return sendJson(out, """{"error":"body"}""", 400)
                when (val m = body["mode"]?.jsonPrimitive?.content) {
                    "CYCLE" -> Store.cycleMode()
                    "AUTO" -> Store.setManualMode(null)
                    else -> Store.setManualMode(Mode.entries.firstOrNull { it.name == m } ?: return sendJson(out, """{"error":"mode"}""", 400))
                }
                sendJson(out, json.encodeToString(HudState.serializer(), state()))
            }
            else -> sendJson(out, """{"error":"not found"}""", 404)
        }
    }

    private fun pair(req: Req, out: OutputStream) {
        if (req.method == "POST") {
            val id = Pairing.request(app)
            return sendJson(out, """{"id":"$id"}""")
        }
        val id = req.query["id"].orEmpty()
        val answer = when (val r = Pairing.result(id)) {
            null -> """{"status":"pending"}"""
            "" -> """{"status":"denied"}"""
            else -> """{"status":"approved","token":"$r"}"""
        }
        sendJson(out, answer)
    }

    private fun feedback(body: JsonObject) {
        val id = body["id"]?.jsonPrimitive?.content ?: return
        when (body["action"]?.jsonPrimitive?.content) {
            "open" -> Store.react(id, Outcome.OPENED)
            "hold" -> Store.react(id, Outcome.HELD)
            "ignore" -> Store.react(id, Outcome.IGNORED)
            "more" -> Store.tune(id, more = true)
            "less" -> Store.tune(id, more = false)
            "always" -> Store.addRuleFor(id, RuleKind.ALWAYS)
            "pin" -> Store.addRuleFor(id, RuleKind.PIN)
            "wait" -> Store.addRuleFor(id, RuleKind.HOLD, wholeApp = true)
            "after6" -> Store.addRuleFor(id, RuleKind.AFTER_6PM, wholeApp = true)
            "notdriving" -> Store.addRuleFor(id, RuleKind.NOT_DRIVING, wholeApp = true)
            "never" -> Store.addRuleFor(id, RuleKind.NEVER, wholeApp = true)
        }
    }

    fun state(now: Long = System.currentTimeMillis()): HudState {
        val s = Store.state.value
        val mode = Store.mode(now)
        val events = Store.events.value
        val next = ModeEngine.next(now, events)?.let { HudNext(it.title, it.begin, it.end, it.location, ModeEngine.until(now, it.begin)) }
        val latest = s.items.lastOrNull { it.shown && !it.hidden && it.state == ItemState.NEW && now - it.time < 2 * 60_000 }
        return HudState(
            now = now,
            mode = mode.name,
            modeLabel = mode.label,
            manual = s.manualMode != null,
            next = next,
            inMeeting = ModeEngine.meetingNow(now, events) != null,
            top = Scorer.top(s.items, now).map { hud(it, 160) },
            heldCount = Scorer.held(s.items, now).size,
            latest = latest?.let { hud(it, 900) },
            breakAt = s.breakAt,
            appVersion = BuildConfig.VERSION_NAME,
        )
    }

    private fun hud(it: Item, maxText: Int) = HudItem(
        id = it.id,
        app = it.appLabel,
        who = it.sender,
        title = it.title,
        text = it.text.take(maxText),
        reason = it.reason,
        time = it.time,
        pinned = it.pinned,
        shown = it.shown,
    )

    private fun serveAsset(path: String, out: OutputStream) {
        val clean = path.trimStart('/').ifEmpty { "index.html" }
        if (".." in clean) return send(out, 400, "text/plain", "Bad path".toByteArray())
        val bytes = runCatching { app.assets.open("glasses/$clean").use { it.readBytes() } }.getOrNull()
            ?: if (clean == "index.html") MISSING.toByteArray() else return send(out, 404, "text/plain", "Not found".toByteArray())
        val type = when (clean.substringAfterLast('.')) {
            "html" -> "text/html; charset=utf-8"
            "js" -> "text/javascript; charset=utf-8"
            "css" -> "text/css; charset=utf-8"
            "json" -> "application/json"
            "png" -> "image/png"
            "svg" -> "image/svg+xml"
            else -> "application/octet-stream"
        }
        send(out, 200, type, bytes)
    }

    private const val MISSING = "<!doctype html><title>ClearSight</title><p>This build of ClearSight has no glasses app inside. Update ClearSight on your phone.</p>"
}
