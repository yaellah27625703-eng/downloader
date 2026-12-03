package com.vadila.ai

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.DownloadManager
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.util.Base64
import android.view.Gravity
import android.view.View
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.PermissionRequest
import android.webkit.URLUtil
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ProgressBar
import java.io.File

/**
 * Free AI with no key and no API: the official sites open inside the app — Duck.ai (ChatGPT and Claude models free,
 * with no account), ChatGPT, Claude and Gemini. Each site stays loaded, so switching between them is instant.
 */
class WebActivity : Activity() {
    private class Site(val id: String, val label: String, val url: String, val note: String, val outside: Boolean = false)

    companion object {
        private const val FILE_REQ = 51
        private const val PERM_REQ = 52
        private val SITES = listOf(
            Site("duck", "Duck.ai", "https://duck.ai/", "نماذج ChatGPT وClaude مجانًا دون حساب (بحدّ يومي)"),
            Site("chatgpt", "ChatGPT", "https://chatgpt.com/", "يعمل دون حساب، أو سجّل الدخول بالبريد الإلكتروني"),
            Site("claude", "Claude", "https://claude.ai/new", "سجّل الدخول بالبريد الإلكتروني (حساب مجاني)"),
            Site("gemini", "Gemini", "https://gemini.google.com/app", "يفتح في Chrome بحساب Google الذي في هاتفك", outside = true),
        )
        private val TRUSTED = listOf("duck.ai", "duckduckgo.com", "chatgpt.com", "openai.com", "claude.ai", "anthropic.com", "google.com")

        fun open(ctx: Context) = ctx.startActivity(Intent(ctx, WebActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
    }

    private val views = HashMap<String, WebView>()
    private lateinit var frame: FrameLayout
    private lateinit var bar: ProgressBar
    private lateinit var chips: LinearLayout
    private var current = ""
    private var fileCallback: ValueCallback<Array<Uri>>? = null
    private var pendingPermission: PermissionRequest? = null

    private fun dp(v: Int) = Ui.dp(this, v)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Ui.apply(this)
        build()
        val last = Prefs.get("web_site", "duck")
        show(if (SITES.any { it.id == last && !it.outside }) last else "duck")
    }

    private fun build() {
        val p = Ui.p
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(p.bg)
            layoutDirection = Lang.dir
        }
        val top = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(p.surface)
            setPadding(dp(4), dp(4), dp(4), dp(4))
        }
        top.addView(Ui.iconButton(this, R.drawable.ic_forward, p.text, "المحادثة الذكية") { finish() })
        chips = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        top.addView(HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(chips) }, Ui.lp(0, Ui.WRAP, 1f))
        top.addView(Ui.iconButton(this, R.drawable.ic_more, p.text, "أدوات") { tools() })
        top.addView(Ui.iconButton(this, R.drawable.ic_refresh, p.text, "إعادة تحميل") { views[current]?.reload() })
        root.addView(top)
        bar = Ui.progress(this, horizontal = true).apply { max = 100; visibility = View.GONE }
        root.addView(bar, Ui.lp(Ui.MATCH, dp(3)))
        frame = FrameLayout(this)
        root.addView(frame, Ui.lp(Ui.MATCH, 0, 1f))
        setContentView(root)
    }

    private fun renderChips() {
        chips.removeAllViews()
        for (s in SITES) {
            chips.addView(Ui.chip(this, s.label, s.id == current, if (s.id == "duck") R.drawable.ic_sparkle else null) { show(s.id) },
                Ui.lp(Ui.WRAP, Ui.WRAP).apply { marginEnd = dp(6) })
        }
    }

    private fun show(id: String) {
        val s = SITES.firstOrNull { it.id == id } ?: return
        if (s.outside) return openOutside(s.url)
        current = id
        Prefs.set("web_site", id)
        val wv = views.getOrPut(id) {
            newWebView().also {
                frame.addView(it, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
                it.loadUrl(s.url)
            }
        }
        for (v in views.values) v.visibility = if (v === wv) View.VISIBLE else View.GONE
        bar.visibility = if (wv.progress < 100) View.VISIBLE else View.GONE
        renderChips()
        if (Prefs.bool("web_tip_$id", true)) {
            Prefs.setBool("web_tip_$id", false)
            Ui.toast(this, "${s.label}: ${s.note}")
        }
    }

    /** Opens a site as a Chrome tab over the app, with the Google account already signed in on the phone. */
    private fun openOutside(url: String) {
        val i = Intent(Intent.ACTION_VIEW, Uri.parse(url))
        i.putExtras(Bundle().apply { putBinder("android.support.customtabs.extra.SESSION", null) })
        i.putExtra("android.support.customtabs.extra.TOOLBAR_COLOR", Ui.p.surface)
        try {
            startActivity(i)
        } catch (e: Exception) {
            Ui.toast(this, "لا يوجد متصفح لفتح الرابط")
        }
    }

    private fun trusted(url: String?): Boolean {
        val host = try {
            Uri.parse(url ?: return false).host ?: return false
        } catch (e: Exception) {
            return false
        }
        return TRUSTED.any { host == it || host.endsWith(".$it") }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun newWebView(): WebView = WebView(this).apply {
        val wv = this
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        settings.mediaPlaybackRequiresUserGesture = false
        settings.loadWithOverviewMode = true
        settings.useWideViewPort = true
        settings.builtInZoomControls = false
        settings.allowFileAccess = false
        settings.javaScriptCanOpenWindowsAutomatically = true
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(wv, true)
        overScrollMode = View.OVER_SCROLL_NEVER
        setBackgroundColor(Ui.p.bg)
        addJavascriptInterface(Saver(), "VadilaSave")
        webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val u = request.url
                val scheme = u.scheme ?: ""
                if (scheme != "http" && scheme != "https") {
                    try {
                        startActivity(Intent.parseUri(u.toString(), Intent.URI_INTENT_SCHEME).addCategory(Intent.CATEGORY_BROWSABLE))
                    } catch (e: Exception) {
                    }
                    return true
                }
                if (u.host == "accounts.google.com") {
                    Ui.toast(this@WebActivity, "Google لا يسمح بتسجيل الدخول داخل التطبيقات؛ سجّل الدخول هنا بالبريد الإلكتروني.")
                    return true
                }
                return false
            }
        }
        webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView, newProgress: Int) {
                if (view === views[current]) {
                    bar.progress = newProgress
                    bar.visibility = if (newProgress < 100) View.VISIBLE else View.GONE
                }
            }

            override fun onShowFileChooser(view: WebView, callback: ValueCallback<Array<Uri>>, params: FileChooserParams): Boolean {
                fileCallback?.onReceiveValue(null)
                fileCallback = callback
                val pick = Intent(Intent.ACTION_GET_CONTENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
                    .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, params.mode == FileChooserParams.MODE_OPEN_MULTIPLE)
                return try {
                    startActivityForResult(Intent.createChooser(pick, "اختر ملفًا"), FILE_REQ)
                    true
                } catch (e: Exception) {
                    fileCallback = null
                    false
                }
            }

            override fun onPermissionRequest(request: PermissionRequest) {
                runOnUiThread { askPermission(request) }
            }
        }
        setDownloadListener { url, ua, disposition, mime, _ -> download(wv, url, ua, disposition, mime) }
    }

    // ---- microphone / camera for voice chat ------------------------------------------------------
    private fun askPermission(r: PermissionRequest) {
        if (!trusted(r.origin.toString())) return r.deny()
        val needed = ArrayList<String>()
        if (r.resources.contains(PermissionRequest.RESOURCE_AUDIO_CAPTURE) &&
            checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) needed += Manifest.permission.RECORD_AUDIO
        if (r.resources.contains(PermissionRequest.RESOURCE_VIDEO_CAPTURE) &&
            checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) needed += Manifest.permission.CAMERA
        if (needed.isEmpty()) return grant(r)
        pendingPermission?.deny()
        pendingPermission = r
        requestPermissions(needed.toTypedArray(), PERM_REQ)
    }

    private fun grant(r: PermissionRequest) {
        val ok = r.resources.filter {
            (it == PermissionRequest.RESOURCE_AUDIO_CAPTURE && checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) ||
                (it == PermissionRequest.RESOURCE_VIDEO_CAPTURE && checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)
        }
        if (ok.isEmpty()) r.deny() else r.grant(ok.toTypedArray())
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != PERM_REQ) return
        pendingPermission?.let { grant(it) }
        pendingPermission = null
    }

    // ---- attaching files ---------------------------------------------------------------------------
    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != FILE_REQ) return
        val cb = fileCallback ?: return
        fileCallback = null
        val uris = ArrayList<Uri>()
        if (resultCode == RESULT_OK && data != null) {
            data.clipData?.let { c -> for (i in 0 until c.itemCount) uris.add(c.getItemAt(i).uri) }
            if (uris.isEmpty()) data.data?.let { uris.add(it) }
        }
        cb.onReceiveValue(if (uris.isEmpty()) null else uris.toTypedArray())
    }

    // ---- files the sites make -----------------------------------------------------------------------
    private fun download(wv: WebView, url: String, ua: String?, disposition: String?, mime: String?) {
        val name = URLUtil.guessFileName(url, disposition, mime).replace(Regex("""[\\/:*?"<>|]"""), "_")
        if (url.startsWith("blob:") || url.startsWith("data:")) {
            // a file the page made itself: read it through the page and save it here
            val js = "(function(){fetch('" + url.replace("'", "\\'") + "').then(function(r){return r.blob()}).then(function(b){" +
                "var f=new FileReader();f.onloadend=function(){VadilaSave.save(f.result,b.type||'','" + name.replace("'", "") + "')};" +
                "f.readAsDataURL(b)}).catch(function(e){VadilaSave.fail(String(e))})})()"
            wv.evaluateJavascript(js, null)
            return
        }
        try {
            val req = DownloadManager.Request(Uri.parse(url))
                .setMimeType(mime)
                .addRequestHeader("Cookie", CookieManager.getInstance().getCookie(url) ?: "")
                .addRequestHeader("User-Agent", ua ?: "")
                .setTitle(name)
                .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, "Vadila AI/$name")
            (getSystemService(DOWNLOAD_SERVICE) as DownloadManager).enqueue(req)
            Ui.toast(this, "يُنزَّل في التنزيلات/Vadila AI: $name")
        } catch (e: Exception) {
            Ui.toast(this, "تعذّر التنزيل")
        }
    }

    inner class Saver {
        @JavascriptInterface
        fun save(dataUrl: String, mime: String, name: String) = runOnUiThread {
            if (trusted(views[current]?.url)) saveDataUrl(dataUrl, mime, name)
        }

        @JavascriptInterface
        fun fail(msg: String) = runOnUiThread { Ui.toast(this@WebActivity, "تعذّر حفظ الملف") }
    }

    private fun saveDataUrl(dataUrl: String, mime0: String, name0: String) {
        try {
            val comma = dataUrl.indexOf(',')
            val meta = dataUrl.substring(5, comma)
            val bytes = if (meta.endsWith(";base64")) Base64.decode(dataUrl.substring(comma + 1), Base64.DEFAULT)
            else Uri.decode(dataUrl.substring(comma + 1)).toByteArray()
            val mime = mime0.ifBlank { meta.substringBefore(';') }.ifBlank { "application/octet-stream" }
            val name = name0.replace(Regex("""[\\/:*?"<>|]"""), "_").take(120).ifBlank { "file_${System.currentTimeMillis()}" }
            val tmp = File(cacheDir, name)
            tmp.writeBytes(bytes)
            val uri = Media.saveToDownloads(this, tmp, mime, name)
            Ui.toast(this, if (uri != null) "حُفظ في التنزيلات/Vadila AI/$name" else "تعذّر الحفظ")
        } catch (e: Exception) {
            Ui.toast(this, "تعذّر حفظ الملف")
        }
    }

    private fun tools() {
        Ui.pick(this, "أدوات", listOf("تحويل الملفات (PDF وWord وExcel والصور)", "رسم صورة بالوصف (مجاني)", "استوديو الصور (تعديل الصور)",
            "تحويل الإجابة المنسوخة إلى ملف")) { k ->
            when (k) {
                0 -> ConvertActivity.open(this)
                1 -> draw()
                2 -> startActivity(Intent(this, ImageActivity::class.java))
                else -> exportCopied()
            }
        }
    }

    /** Draws a picture from a description (free), then opens it in the photo studio to edit or save. */
    private fun draw() {
        Ui.ask(this, "رسم صورة", "صِف الصورة: مثال «قطة ترتدي نظارة شمسية على شاطئ، أسلوب واقعي»", multiLine = true) { prompt ->
            if (prompt.isBlank()) return@ask
            bar.isIndeterminate = true
            bar.visibility = View.VISIBLE
            Ui.toast(this, "يرسم…")
            Thread {
                val path = try {
                    val img = Imaging.create(prompt, Prefs.get("image_aspect", "1:1"), null, null, Cancel()) { }
                    val f = File(cacheDir, "draw_${System.currentTimeMillis()}.${if (img.mime.contains("png")) "png" else "jpg"}")
                    f.writeBytes(img.bytes)
                    f.path
                } catch (e: Exception) {
                    runOnUiThread { Ui.toast(this, if (e is ApiError) Errors.friendly(e) else "تعذّر الرسم") }
                    null
                }
                runOnUiThread {
                    bar.isIndeterminate = false
                    bar.visibility = View.GONE
                    if (path != null) startActivity(Intent(this, ImageActivity::class.java).putExtra("path", path))
                }
            }.start()
        }
    }

    /** Copy an answer with the site's own copy button, then this turns it into a Word, PDF or Excel file. */
    private fun exportCopied() {
        val cm = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
        val text = cm.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(this)?.toString().orEmpty()
        if (text.isBlank()) return Ui.toast(this, "انسخ الإجابة أولًا بزر النسخ في الموقع، ثم اضغط هنا")
        Ui.pick(this, "حوّل الإجابة المنسوخة إلى", Export.LABELS) { k -> Export.saveAndOpen(this, Export.KINDS[k], text) }
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        val wv = views[current]
        if (wv != null && wv.canGoBack()) wv.goBack() else super.onBackPressed()
    }

    override fun onPause() {
        super.onPause()
        CookieManager.getInstance().flush()
    }

    override fun onDestroy() {
        for (v in views.values) {
            (v.parent as? FrameLayout)?.removeView(v)
            v.destroy()
        }
        views.clear()
        super.onDestroy()
    }
}
