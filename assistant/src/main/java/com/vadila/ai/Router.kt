package com.vadila.ai

import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch

/**
 * Chooses which model answers, and quietly moves on to the next one when a free allowance runs out,
 * so the app keeps answering for as long as any configured service still has quota.
 */
object Router {
    private val cool = ConcurrentHashMap<String, Long>()
    private var loaded = false

    class Result(
        val text: String,
        val sources: List<Src>,
        val images: List<Pair<String, String>>,
        val brain: Brain?,
        val model: String,
        val opinions: List<Opinion> = emptyList(),
    )

    // ---- cool-downs ------------------------------------------------------------------------
    private fun load() {
        if (loaded) return
        loaded = true
        val m = J.obj(Prefs.get("cool", "{}"))
        val now = System.currentTimeMillis()
        for ((k, v) in m) {
            val t = (v as? Number)?.toLong() ?: continue
            if (t > now) cool[k] = t
        }
    }

    private fun save() {
        val now = System.currentTimeMillis()
        Prefs.set("cool", J.write(cool.filterValues { it > now }))
    }

    fun cooling(id: String): Boolean {
        load()
        return (cool[id] ?: 0) > System.currentTimeMillis()
    }

    fun coolUntil(id: String): Long {
        load()
        return cool[id] ?: 0
    }

    fun coolDown(id: String, e: ApiError) {
        load()
        val ms = when (e.kind) {
            Kind.QUOTA -> if (e.waitMs > 0) e.waitMs else 3_600_000L
            Kind.RATE -> (if (e.waitMs > 0) e.waitMs else 30_000L).coerceAtMost(15 * 60_000L)
            Kind.SERVER -> if (e.waitMs > 0) e.waitMs.coerceAtMost(120_000L) else 20_000L
            Kind.GONE -> if (e.waitMs > 0) e.waitMs else 3 * 86_400_000L
            Kind.AUTH -> 30 * 60_000L
            else -> 0L
        }
        if (ms <= 0) return
        cool[id] = System.currentTimeMillis() + ms
        save()
    }

    /** Forget cool-downs of a provider (its key or plan changed). */
    fun reset(providerId: String) {
        load()
        cool.keys.filter { it.startsWith("$providerId:") || it.startsWith("search:$providerId:") }.forEach { cool.remove(it) }
        save()
    }

    // ---- chains ----------------------------------------------------------------------------
    fun brainsOf(pid: String, max: Int): List<Brain> {
        val p = Catalog.byId(pid) ?: return emptyList()
        if (!Prefs.hasKey(pid)) return emptyList()
        if (pid == "custom" && Prefs.get("model_custom").isBlank() && Prefs.models("custom").isEmpty()) return emptyList()
        return Catalog.modelsFor(p, max).map { Brain(p, it) }
    }

    fun familyChain(fam: String): List<Brain> = when (fam) {
        "claude" -> brainsOf("anthropic", 3)
        "gpt" -> brainsOf("openai", 2) + brainsOf("github", 3) + brainsOf("pollinations", 1).filter { it.model.startsWith("openai") }
        "gemini" -> brainsOf("gemini", 7)
        else -> (brainsOf("groq", 2) + brainsOf("cerebras", 2) + brainsOf("mistral", 2) + brainsOf("deepseek", 1) + brainsOf("xai", 1) +
            brainsOf("openrouter", 3) + brainsOf("custom", 1) + brainsOf("pollinations", 2) + brainsOf("free", 1)).distinctBy { it.id }
    }

    /** Models usable without internet: only your own server on the home network. */
    fun offlineChain(): List<Brain> = brainsOf("custom", 1)

    fun autoChain(): List<Brain> {
        if (!OnDevice.online()) return offlineChain()
        val g = brainsOf("gemini", 7)
        val gTop = g.filter { !it.model.contains("lite") && !it.model.startsWith("gemma") }
        val gRest = g.filter { it !in gTop }
        val list = ArrayList<Brain>()
        if (Prefs.bool("custom_first")) list += brainsOf("custom", 1)
        list += brainsOf("anthropic", 2)
        list += brainsOf("openai", 2)
        list += gTop.take(1)
        list += brainsOf("github", 1)
        list += gTop.drop(1)
        list += brainsOf("groq", 1)
        list += brainsOf("cerebras", 1)
        list += brainsOf("mistral", 1)
        list += brainsOf("deepseek", 1)
        list += brainsOf("xai", 1)
        list += gRest
        list += brainsOf("openrouter", 3)
        list += brainsOf("github", 3).drop(1)
        list += brainsOf("groq", 3).drop(1)
        list += brainsOf("cerebras", 2).drop(1)
        list += brainsOf("custom", 1)
        list += brainsOf("pollinations", 2)
        list += brainsOf("free", 2)
        return list.distinctBy { it.id }
    }

    /** Fast, cheap models first — for small helper jobs (titles, translating a drawing prompt). */
    fun quickChain(): List<Brain> {
        val g = brainsOf("gemini", 7)
        return (brainsOf("groq", 2) + brainsOf("cerebras", 1) + g.filter { it.model.contains("lite") } + g + brainsOf("mistral", 1) +
            brainsOf("github", 3).reversed() + brainsOf("openrouter", 2) + brainsOf("anthropic", 3).reversed() + brainsOf("openai", 2).reversed() +
            brainsOf("pollinations", 1) + brainsOf("free", 2)).distinctBy { it.id }
    }

    /** brain choice from the chips: auto | claude | gpt | gemini | council | <providerId:model> */
    fun chainFor(choice: String): List<Brain> = when (choice) {
        "auto", "council", "" -> autoChain()
        "claude", "gpt", "gemini" -> familyChain(choice)
        else -> {
            val pid = choice.substringBefore(':')
            val model = choice.substringAfter(':', "")
            val p = Catalog.byId(pid)
            if (p != null && model.isNotBlank() && Prefs.hasKey(pid)) listOf(Brain(p, model)) + autoChain() else autoChain()
        }
    }

    // ---- what the request needs ----------------------------------------------------------------
    private fun sortForInput(chain: List<Brain>, req: Req): List<Brain> {
        val atts = req.turns.flatMap { it.atts }
        if (atts.isEmpty()) return chain
        fun score(b: Brain): Int {
            var s = 0
            for (a in atts) {
                s += when {
                    a.isImage -> if (b.has(Catalog.VISION)) 0 else 100
                    a.isVideo -> if (b.has(Catalog.VIDEO)) 0 else if (b.has(Catalog.VISION)) 3 else 20
                    a.isAudio -> if (b.has(Catalog.AUDIO)) 0 else 5
                    a.isPdf -> if (b.has(Catalog.PDF)) 0 else if (b.has(Catalog.VISION)) 4 else 50
                    else -> 0
                }
            }
            return s
        }
        val hasImage = atts.any { it.isImage }
        return chain.filter { !hasImage || it.has(Catalog.VISION) }.sortedBy { score(it) }.ifEmpty { chain }
    }

    private fun prepare(b: Brain, req: Req, cancel: Cancel, status: (String) -> Unit) {
        for (t in req.turns) for (a in t.atts) {
            val needs = (a.isAudio && !b.has(Catalog.AUDIO)) || (a.isVideo && !b.has(Catalog.VIDEO))
            if (needs && a.text == null) {
                status("يحوّل الكلام في «${a.name}» إلى نص…")
                try {
                    a.text = Transcriber.transcribe(a, cancel)
                } catch (e: ApiError) {
                    if (e.kind == Kind.CANCELLED || a.isAudio) throw e
                    a.text = ""
                }
            }
        }
    }

    /** Keeps the newest messages that fit the model's input budget. */
    fun trim(req: Req, budget: Int): Req {
        fun size(t: Turn) = t.text.length + t.atts.sumOf { (it.text?.length ?: 0) + if (it.isImage || it.isPdf || it.isVideo) 2500 else 0 }
        val turns = req.turns
        if (turns.isEmpty()) return req
        val last = turns.last()
        var used = req.system.length + size(last)
        val kept = ArrayList<Turn>()
        for (k in turns.size - 2 downTo 0) {
            val s = size(turns[k])
            if (used + s > budget) break
            used += s
            kept.add(0, turns[k])
        }
        var lastTurn = last
        if (used > budget) {
            val docs = last.atts.filter { (it.text?.length ?: 0) > 0 }
            val over = used - budget
            val totalDoc = docs.sumOf { it.text!!.length }
            if (totalDoc > 0) {
                val keepRatio = ((totalDoc - over).coerceAtLeast(totalDoc / 10)).toDouble() / totalDoc
                val atts = last.atts.map { a ->
                    val t = a.text
                    if (t != null && t.isNotEmpty()) {
                        val n = (t.length * keepRatio).toInt().coerceAtLeast(500)
                        Att(a.id, a.name, a.mime, a.path, a.size, if (n < t.length) t.take(n) + "\n…[اقتُطع الباقي لأن الملف أكبر من حدّ هذا النموذج]" else t, a.gUri, a.gExp)
                    } else a
                }
                lastTurn = Turn(last.role, last.text, atts)
            }
        }
        // models must see a user message first
        while (kept.isNotEmpty() && kept.first().role != "user") kept.removeAt(0)
        return Req(kept + lastTurn, req.system, req.search, req.wantImage, req.think, req.deep)
    }

    // ---- running --------------------------------------------------------------------------------
    private class Attempt(val b: Brain, val retry: Boolean, val cancel: Cancel) {
        lateinit var out: Out
        @Volatile
        var error: ApiError? = null
    }

    /**
     * How long the first model may stay silent before a second one is started alongside it (0 = never):
     * whichever starts writing first answers, the other is stopped. Big files are not sent twice.
     */
    private fun raceAfterMs(req: Req): Long {
        if (req.deep || !Prefs.bool("race", true)) return 0
        val bytes = req.turns.lastOrNull()?.atts?.sumOf { it.size } ?: 0L
        if (bytes > 2L * 1024 * 1024) return 0
        return if (req.think || req.search) 12_000 else 5_000
    }

    /**
     * Answers with the brains of [chain], best first. A model that fails hands over at once; a model that is slow to
     * start gets a second one racing it, so a busy or stuck server never keeps the person waiting.
     */
    fun run(chain0: List<Brain>, req: Req, cancel: Cancel, status: (String) -> Unit, onDelta: (Brain, Delta) -> Unit): Result {
        val chain = sortForInput(chain0, req)
        if (chain.isEmpty()) {
            if (!OnDevice.online()) throw ApiError(Kind.NETWORK, 0, "لا يوجد اتصال بالإنترنت.")
            throw ApiError(Kind.GONE, 0, "لا يوجد نموذج متاح — أضف مفتاحًا في الإعدادات.")
        }
        val coolKey = { b: Brain -> if (req.search) "search:" + b.id else b.id }
        var candidates = chain.filter { !cooling(it.id) && !cooling(coolKey(it)) }
        if (candidates.isEmpty()) candidates = chain.sortedBy { maxOf(coolUntil(it.id), coolUntil(coolKey(it))) }.take(2)
        val queue = ArrayDeque<Pair<Brain, Boolean>>()
        for (c in candidates) queue.addLast(c to false)
        val raceMs = raceAfterMs(req)
        val winner = java.util.concurrent.atomic.AtomicReference<Attempt?>(null)
        val live = java.util.concurrent.CopyOnWriteArrayList<Attempt>()
        val finished = java.util.concurrent.LinkedBlockingQueue<Attempt>()
        val lock = Any()
        var lastErr: ApiError? = null
        val failed = ArrayList<String>()
        var launched = 0
        var lastLaunch = 0L

        fun launch(): Boolean {
            val (b, retry) = queue.removeFirstOrNull() ?: return false
            val a = Attempt(b, retry, cancel.child())
            a.out = Out { d ->
                // only the first model that starts writing reaches the screen; the others are stopped
                if ((d.text.isNotEmpty() || d.images.isNotEmpty()) && winner.compareAndSet(null, a)) {
                    for (o in live) if (o !== a) o.cancel.stop()
                }
                val w = winner.get()
                if (w == null || w === a) synchronized(lock) {
                    d.status?.let { status("${b.label}: $it") }
                    onDelta(b, d)
                } else a.cancel.stop()
            }
            status(when {
                retry -> "${b.label}: يعيد المحاولة…"
                launched == 0 -> "${b.label} يكتب…"
                live.isNotEmpty() -> "${live.first().b.label} بطيء — يجرّب ${b.label} معه…"
                else -> "${failed.lastOrNull() ?: ""} — يتحوّل إلى ${b.label}…"
            })
            launched++
            lastLaunch = System.currentTimeMillis()
            live.add(a)
            Thread {
                try {
                    prepare(b, req, a.cancel, status)
                    Api.chat(b, trim(req, b.budget), a.out, a.cancel)
                    if (a.out.empty) throw ApiError(Kind.SERVER, 0, "رد فارغ")
                } catch (e: ApiError) {
                    a.error = e
                } catch (e: Throwable) {
                    a.error = ApiError(Kind.SERVER, 0, e.message ?: e.toString())
                }
                finished.put(a)
            }.apply { isDaemon = true }.start()
            return true
        }

        if (!launch()) throw ApiError(Kind.GONE, 0, "لا يوجد نموذج متاح")
        while (true) {
            if (cancel.stopped) {
                for (o in live) o.cancel.stop()
                throw ApiError(Kind.CANCELLED, 0, "أُوقف")
            }
            val racing = winner.get() == null && raceMs > 0 && live.size < 2 && queue.isNotEmpty()
            val a = finished.poll(if (racing) (lastLaunch + raceMs - System.currentTimeMillis()).coerceIn(50, raceMs) else 400,
                java.util.concurrent.TimeUnit.MILLISECONDS)
            if (a == null) {
                if (racing && System.currentTimeMillis() - lastLaunch >= raceMs) launch()
                continue
            }
            live.remove(a)
            val e = a.error
            if (winner.get() === a) {
                if (e == null) return Result(a.out.text.toString(), a.out.sources.values.toList(), a.out.images, a.b, a.out.model.ifBlank { a.b.model })
                if (e.kind == Kind.CANCELLED) throw e
                return Result(a.out.text.toString() + "\n\n_(انقطع الرد: ${Errors.friendly(e)})_", a.out.sources.values.toList(), a.out.images, a.b, a.b.model)
            }
            if (e != null && e.kind != Kind.CANCELLED) {
                // a busy server, an empty reply or a dropped connection usually works on a second try
                if (!a.retry && (e.kind == Kind.SERVER || e.kind == Kind.NETWORK) && OnDevice.online()) {
                    queue.addFirst(a.b to true)
                } else {
                    lastErr = e
                    if (req.search && (e.kind == Kind.BAD || e.kind == Kind.QUOTA || e.kind == Kind.GONE)) {
                        coolDown(coolKey(a.b), ApiError(Kind.QUOTA, e.http, e.message ?: "", if (e.waitMs > 0) e.waitMs else 86_400_000L))
                    } else coolDown(a.b.id, e)
                    failed.add(when (e.kind) {
                        Kind.QUOTA -> "انتهت حصة ${a.b.label}"
                        Kind.RATE -> "${a.b.label} مزدحم"
                        Kind.AUTH -> "مفتاح ${a.b.p.name} غير صالح"
                        else -> "تعذّر ${a.b.label} (${why(e)})"
                    })
                }
            }
            if (winner.get() == null && live.isEmpty()) {
                if (cancel.stopped) throw ApiError(Kind.CANCELLED, 0, "أُوقف")
                if (queue.firstOrNull()?.second == true) Thread.sleep(400)
                if (!launch()) throw lastErr ?: ApiError(Kind.GONE, 0, "لا يوجد نموذج متاح")
            }
        }
    }

    /** A few words saying why a model failed, shown in the status line. */
    private fun why(e: ApiError): String = when (e.kind) {
        Kind.SERVER -> if ((e.message ?: "").contains("فارغ")) "رد فارغ" else "الخدمة مشغولة"
        Kind.NETWORK -> "انقطع الاتصال"
        Kind.TOO_LARGE -> "الملف أكبر من حدّه"
        Kind.GONE -> "غير متاح لمفتاحك"
        Kind.BLOCKED -> "رفض الطلب"
        else -> (e.message ?: "").replace('\n', ' ').take(70)
    }

    /** Answers with web search: native search tools first, then a Wikipedia-based fallback. */
    fun runSearch(chain0: List<Brain>, req: Req, cancel: Cancel, status: (String) -> Unit, onDelta: (Brain, Delta) -> Unit): Result {
        if (!OnDevice.online()) {
            status("لا يوجد إنترنت — يجيب دون بحث")
            return run(offlineChain(), req, cancel, status, onDelta)
        }
        val searchers = ArrayList<Brain>()
        searchers += chain0.filter { it.p.id == "anthropic" }.take(1)
        searchers += chain0.filter { it.p.id == "gemini" }
        if (Prefs.hasKey("groq")) {
            val g = Catalog.byId("groq")!!
            searchers += Brain(g, "groq/compound")
            searchers += Brain(g, "groq/compound-mini")
        }
        val sreq = Req(req.turns, req.system + "\n\nابحث في الويب عن أحدث المعلومات واذكر المصادر.", true, false)
        if (searchers.any { !cooling("search:" + it.id) && !cooling(it.id) }) {
            try {
                return run(searchers.filter { !cooling("search:" + it.id) }, sreq, cancel, status, onDelta)
            } catch (e: ApiError) {
                if (e.kind == Kind.CANCELLED) throw e
            }
        }
        // free fallback: web search with no key + the normal chain
        status("يبحث في الويب…")
        val q = req.turns.lastOrNull()?.text ?: ""
        val ctx = Web.search(q, cancel)
        val last = req.turns.last()
        val extra = if (ctx.first.isNotBlank()) "\n\n[نتائج بحث حديثة في الويب — اعتمد عليها في المعلومات المتغيرة واذكر المصادر]\n${ctx.first.take(9000)}" else ""
        val turns = req.turns.dropLast(1) + Turn(last.role, last.text + extra, last.atts)
        val r = run(chain0, Req(turns, req.system, false, false), cancel, status, onDelta)
        return Result(r.text, r.sources + ctx.second, r.images, r.brain, r.model)
    }

    /** Asks Claude, ChatGPT and Gemini (whichever are set up) in parallel, then merges their answers. */
    fun runCouncil(req: Req, cancel: Cancel, status: (String) -> Unit, onDelta: (Brain, Delta) -> Unit): Result {
        if (!OnDevice.online()) return run(offlineChain(), req, cancel, status, onDelta)
        val members = ArrayList<Pair<String, List<Brain>>>()
        for ((fam, name) in listOf("claude" to "Claude", "gpt" to "ChatGPT", "gemini" to "Gemini")) {
            val c = familyChain(fam)
            if (c.isNotEmpty()) members.add(name to c)
        }
        if (members.size < 3) {
            for (pid in listOf("groq", "mistral", "cerebras", "deepseek", "xai", "openrouter", "custom", "pollinations", "free")) {
                if (members.size >= 3) break
                val c = brainsOf(pid, 2)
                if (c.isNotEmpty()) members.add(Catalog.byId(pid)!!.name to c)
            }
        }
        if (members.size < 2) return run(autoChain(), req, cancel, status, onDelta)
        val results = arrayOfNulls<Result>(members.size)
        val errors = arrayOfNulls<String>(members.size)
        val done = CountDownLatch(members.size)
        val names = members.map { it.first }
        val state = Array(members.size) { "…" }
        fun report() = status("المجلس: " + names.indices.joinToString("  ") { "${names[it]} ${state[it]}" })
        report()
        for ((k, m) in members.withIndex()) {
            Thread {
                try {
                    results[k] = run(m.second, req, cancel, {}, { _, _ -> })
                    state[k] = "✓"
                } catch (e: Exception) {
                    errors[k] = if (e is ApiError) Errors.friendly(e) else (e.message ?: "خطأ")
                    state[k] = "✗"
                } finally {
                    synchronized(state) { report() }
                    done.countDown()
                }
            }.start()
        }
        done.await()
        cancel.check()
        val opinions = members.indices.map { k ->
            val r = results[k]
            Opinion(names[k] + (r?.brain?.let { " — ${it.label}" } ?: ""), r?.text ?: ("تعذّر: " + (errors[k] ?: "")), r != null)
        }
        val ok = members.indices.filter { results[it] != null }
        if (ok.isEmpty()) throw ApiError(Kind.GONE, 0, "لم يُجب أي نموذج: " + errors.filterNotNull().joinToString("؛ "))
        if (ok.size == 1) {
            val r = results[ok[0]]!!
            onDelta(r.brain!!, Delta().also { it.text = r.text })
            return Result(r.text, r.sources, r.images, r.brain, r.model, opinions)
        }
        status("يجمع الإجابات في جواب واحد…")
        val sb = StringBuilder()
        for (k in ok) sb.append("\n\n### إجابة ").append(names[k]).append("\n").append(results[k]!!.text)
        val last = req.turns.last()
        val judge = last.text + "\n\n---\nسأل المستخدم السؤال أعلاه، وهذه إجابات عدة نماذج ذكاء اصطناعي عنه:" + sb +
            "\n---\nاكتب الآن الإجابة النهائية الأدق والأكمل للمستخدم مباشرةً: اجمع أفضل ما في الإجابات، وصحّح أي خطأ، " +
            "وإن اختلفت الإجابات في معلومة مهمة فاذكر ذلك باختصار ورجّح الأصح مع السبب. لا تذكر أنك تجمع إجابات إلا عند الاختلاف."
        val jreq = Req(req.turns.dropLast(1) + Turn("user", judge, last.atts), req.system, false, false)
        val judgeChain = familyChain("claude") + autoChain()
        val r = run(judgeChain.distinctBy { it.id }, jreq, cancel, status, onDelta)
        val srcs = LinkedHashMap<String, Src>()
        for (k in ok) for (s in results[k]!!.sources) srcs[s.url] = s
        for (s in r.sources) srcs[s.url] = s
        return Result(r.text, srcs.values.toList(), r.images, r.brain, r.model, opinions)
    }

    /** A short one-off answer from a fast model (no streaming). */
    fun quick(prompt: String, system: String, cancel: Cancel = Cancel()): String =
        run(quickChain(), Req(listOf(Turn("user", prompt, emptyList())), system), cancel, {}, { _, _ -> }).text.trim()
}

/** Reading the web without a search key. */
object Web {
    private val URL = Regex("""https?://[^\s<>"'()\[\]]+""")
    private const val UA = "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Mobile Safari/537.36"

    /** Runs the jobs at the same time (each with its own cancel) and returns their results in order; a failed job gives null. */
    private fun <T> parallel(cancel: Cancel, jobs: List<(Cancel) -> T>): List<T?> {
        if (jobs.isEmpty()) return emptyList()
        val pool = java.util.concurrent.Executors.newFixedThreadPool(jobs.size)
        try {
            val fs = jobs.map { j -> val c = cancel.child(); pool.submit(java.util.concurrent.Callable { j(c) }) }
            return fs.map { f ->
                try {
                    f.get()
                } catch (e: java.util.concurrent.ExecutionException) {
                    val c = e.cause
                    if (c is ApiError && c.kind == Kind.CANCELLED && cancel.stopped) throw c
                    null
                }
            }
        } finally {
            pool.shutdownNow()
        }
    }

    /**
     * Free web search with no key: DuckDuckGo results and Wikipedia at the same time, plus the text of the
     * top two pages, so even the free model answers from real, current sources. Returns (text for the model, sources).
     */
    fun search(query: String, cancel: Cancel): Pair<String, List<Src>> {
        val q = query.take(250)
        val (ddg, wiki) = parallel(cancel, listOf<(Cancel) -> Pair<String, List<Src>>>({ c -> duck(q, c) }, { c -> wikipedia(q, c) }))
            .let { (it[0] ?: ("" to emptyList())) to (it[1] ?: ("" to emptyList())) }
        val top = ddg.second.filter { !it.url.contains("wikipedia.org") }.take(2)
        val pages = parallel(cancel, top.map { s -> { c: Cancel -> readOne(s.url, c) } })
        val sb = StringBuilder(ddg.first)
        for ((k, s) in top.withIndex()) {
            val t = pages[k]?.trim().orEmpty()
            if (t.length > 200) sb.append("\n[نص الصفحة ").append(s.url).append("]\n").append(t.take(2500)).append('\n')
        }
        if (wiki.first.isNotBlank()) sb.append("\n").append(wiki.first)
        return sb.toString() to (ddg.second + wiki.second).distinctBy { it.url }
    }

    /** DuckDuckGo's plain HTML results (no key, no account). */
    fun duck(q: String, cancel: Cancel): Pair<String, List<Src>> {
        val html = Net.text(Net.get("https://html.duckduckgo.com/html/?q=" + URLEncoder.encode(q, "UTF-8"),
            mapOf("User-Agent" to UA, "Accept-Language" to "ar,fr;q=0.8,en;q=0.7")), "web", cancel, Net.web)
        val links = Regex("""class="result__a"[^>]*href="([^"]+)"[^>]*>([\s\S]*?)</a>""").findAll(html).toList()
        val snips = Regex("""class="result__snippet"[^>]*>([\s\S]*?)</a>""").findAll(html).map { it.groupValues[1] }.toList()
        val sb = StringBuilder()
        val srcs = ArrayList<Src>()
        for ((k, m) in links.withIndex()) {
            var u = m.groupValues[1].replace("&amp;", "&")
            if (u.contains("uddg=")) u = java.net.URLDecoder.decode(u.substringAfter("uddg=").substringBefore('&'), "UTF-8")
            if (u.startsWith("//")) u = "https:$u"
            if (!u.startsWith("http") || u.contains("duckduckgo.com")) continue
            val title = Docs.htmlToText(m.groupValues[2]).trim()
            val snip = Docs.htmlToText(snips.getOrNull(k) ?: "").trim()
            sb.append("• ").append(title).append(" (").append(u).append("): ").append(snip).append('\n')
            srcs.add(Src(title.ifBlank { u }, u))
            if (srcs.size >= 6) break
        }
        return sb.toString() to srcs
    }

    /** Returns (text for the model, sources). */
    fun wikipedia(query: String, cancel: Cancel): Pair<String, List<Src>> {
        val q = query.take(200)
        val arabic = q.any { it in '؀'..'ۿ' }
        val langs = if (arabic) listOf("ar", "en") else listOf("en")
        val ua = mapOf("User-Agent" to "VadilaAI/1.0")
        for (lang in langs) {
            try {
                val url = "https://$lang.wikipedia.org/w/rest.php/v1/search/page?limit=3&q=" + URLEncoder.encode(q, "UTF-8")
                val pages = J.parse(Net.text(Net.get(url, ua), "wiki", cancel, Net.web)).list("pages").take(3).filter { it.str("key") != null }
                // the page summaries all at once, not one after another
                val sums = parallel(cancel, pages.map { p -> { c: Cancel ->
                    J.parse(Net.text(Net.get("https://$lang.wikipedia.org/api/rest_v1/page/summary/" + URLEncoder.encode(p.str("key")!!, "UTF-8"), ua),
                        "wiki", c, Net.web)).str("extract") ?: ""
                } })
                val sb = StringBuilder()
                val srcs = ArrayList<Src>()
                for ((k, p) in pages.withIndex()) {
                    val key = p.str("key")!!
                    val title = p.str("title") ?: key
                    val sum = sums[k]?.ifBlank { null } ?: Docs.htmlToText(p.str("excerpt") ?: "")
                    if (sum.isBlank()) continue
                    val link = "https://$lang.wikipedia.org/wiki/" + URLEncoder.encode(key, "UTF-8")
                    sb.append("• ").append(title).append(" (").append(link).append("): ").append(sum).append('\n')
                    srcs.add(Src("ويكيبيديا: $title", link))
                }
                if (sb.isNotEmpty()) return sb.toString() to srcs
            } catch (e: ApiError) {
                if (e.kind == Kind.CANCELLED) throw e
            }
        }
        return "" to emptyList()
    }

    /** Contents of the web pages linked in [text] (at most 3), for the model to read. */
    fun readLinks(text: String, skipYouTube: Boolean, cancel: Cancel, status: (String) -> Unit): String {
        val urls = URL.findAll(text).map { it.value.trimEnd('.', ',', '،', '؛', '!', '?', '؟') }.distinct()
            .filter { !(skipYouTube && GeminiApi.YT.matches(it)) }.take(3).toList()
        if (urls.isEmpty()) return ""
        status(if (urls.size == 1) "يقرأ الرابط ${urls[0].take(60)}…" else "يقرأ ${urls.size} روابط معًا…")
        // all links at once, not one after another
        val contents = parallel(cancel, urls.map { u -> { c: Cancel -> readOne(u, c) } })
        val sb = StringBuilder()
        for ((k, u) in urls.withIndex()) {
            val content = contents[k].orEmpty()
            if (content.isBlank()) continue
            sb.append("\n\n[محتوى الرابط ").append(u).append("]\n").append(content.take(40_000))
        }
        return sb.toString()
    }

    private fun readOne(u: String, cancel: Cancel): String {
        cancel.check()
        return try {
            Net.text(Net.get("https://r.jina.ai/$u", mapOf("Accept" to "text/plain", "X-Return-Format" to "markdown")), "jina", cancel, Net.web)
        } catch (e: ApiError) {
            if (e.kind == Kind.CANCELLED) throw e
            try {
                val raw = Net.text(Net.get(u, mapOf("User-Agent" to UA)), "web", cancel, Net.web)
                if (raw.trimStart().startsWith("<")) Docs.htmlToText(raw) else raw
            } catch (e2: ApiError) {
                if (e2.kind == Kind.CANCELLED) throw e2
                ""
            }
        }
    }
}
