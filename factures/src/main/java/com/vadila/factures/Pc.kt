package com.vadila.factures

import android.content.Context
import android.net.ConnectivityManager
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Printing on the shop computer. The computer runs "VadilaReceiver", which drops the file in
 * Desktop\AutoPrintFactures (invoice -> HP Laser MFP 131, A5) or Desktop\ImprimerCarte
 * (lens card -> Gudecard GS200PRO), where the existing script prints it.
 *  - same Wi-Fi: straight to the computer (port 8787);
 *  - anywhere else: through the internet (ntfy.sh relay), encrypted with the computer's code,
 *    so nobody else can read the invoices.
 * The computer's code is learned automatically the first time the phone is on the shop Wi-Fi.
 */
object Pc {
    const val PORT = 8787
    private const val RELAY = "https://ntfy.sh/"

    class Found(val ip: String, val code: String)

    /** Returns the computer's code if a receiver answers at this address. */
    fun ping(ip: String, timeout: Int = 1500): Found? = try {
        val c = URL("http://$ip:$PORT/ping").openConnection() as HttpURLConnection
        c.connectTimeout = timeout
        c.readTimeout = timeout
        val txt = if (c.responseCode == 200) c.inputStream.bufferedReader().use { it.readText() } else ""
        c.disconnect()
        val p = txt.trim().split(Regex("\\s+"))
        if (p.isNotEmpty() && p[0] == "VADILA-OK") Found(ip, p.getOrElse(2) { "" }) else null
    } catch (e: Exception) { null }

    /** The phone's own Wi-Fi address, e.g. 192.168.100.23 */
    fun myIp(ctx: Context): String? {
        val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val lp = cm.getLinkProperties(cm.activeNetwork) ?: return null
        return lp.linkAddresses.map { it.address }.filterIsInstance<Inet4Address>()
            .firstOrNull { !it.isLoopbackAddress }?.hostAddress
    }

    /** Looks for the receiver on every address of the Wi-Fi network (x.x.x.1 - 254), in parallel. */
    fun find(ctx: Context): Found? {
        val me = myIp(ctx) ?: return null
        val base = me.substringBeforeLast('.')
        val found = AtomicReference<Found?>(null)
        val pool = Executors.newFixedThreadPool(48)
        for (i in 1..254) {
            val ip = "$base.$i"
            pool.execute { if (found.get() == null) ping(ip, 700)?.let { found.compareAndSet(null, it) } }
        }
        pool.shutdown()
        pool.awaitTermination(15, TimeUnit.SECONDS)
        pool.shutdownNow()
        return found.get()
    }

    // ------------------------------------------------ sending

    /**
     * type = "facture" or "carte". Tries the shop Wi-Fi first, then the internet.
     * Returns a short Arabic status for the screen.
     */
    fun send(ctx: Context, type: String, file: File, progress: (String) -> Unit): String {
        val prefs = ctx.getSharedPreferences("vadila", Context.MODE_PRIVATE)
        val ip = prefs.getString("pc", "") ?: ""
        var code = prefs.getString("pc_code", "") ?: ""
        if (ip.isNotBlank()) {
            val f = ping(ip, 1200)
            if (f != null) {
                if (f.code.isNotBlank() && f.code != code) { code = f.code; prefs.edit().putString("pc_code", code).apply() }
                sendLan(ip, type, file)
                return "wifi"
            }
        }
        // not on the shop Wi-Fi (or the address changed): look for it quickly when on a Wi-Fi
        if (myIp(ctx) != null && (ip.isBlank() || code.isBlank())) {
            progress("البحث عن الحاسوب في الشبكة…")
            find(ctx)?.let { f ->
                prefs.edit().putString("pc", f.ip).putString("pc_code", f.code).apply()
                sendLan(f.ip, type, file)
                return "wifi"
            }
        }
        if (code.isBlank()) throw Exception("الحاسوب غير مربوط بعد: افتح التطبيق مرة واحدة وأنت على شبكة Wi-Fi المحل، أو اكتب رمز الحاسوب في الإعدادات ⚙")
        progress("الإرسال عبر الإنترنت…")
        val since = System.currentTimeMillis() / 1000 - 2
        sendRelay(code, type, file)
        progress("أُرسل عبر الإنترنت، انتظار تأكيد الحاسوب…")
        return if (waitAck(code, file.name, since)) "internet" else "internet-noack"
    }

    private fun sendLan(ip: String, type: String, file: File) {
        val name = URLEncoder.encode(file.name, "UTF-8")
        val c = URL("http://$ip:$PORT/upload?type=$type&name=$name").openConnection() as HttpURLConnection
        c.requestMethod = "POST"
        c.connectTimeout = 4000
        c.readTimeout = 20000
        c.doOutput = true
        c.setFixedLengthStreamingMode(file.length())
        c.setRequestProperty("Content-Type", "application/octet-stream")
        c.outputStream.use { o -> file.inputStream().use { it.copyTo(o) } }
        val code = c.responseCode
        val txt = (if (code == 200) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText() } ?: ""
        c.disconnect()
        if (code != 200) throw Exception("ردّ الحاسوب: $code $txt")
    }

    private fun ByteArray.hex(): String = joinToString("") { String.format(java.util.Locale.US, "%02x", it.toInt() and 0xff) }
    private fun List<Byte>.hex(): String = toByteArray().hex()

    private fun sha(s: String): ByteArray = MessageDigest.getInstance("SHA-256").digest(s.toByteArray(Charsets.UTF_8))

    fun topic(code: String): String =
        "vadila_" + sha("topic:" + code.trim()).take(10).hex()

    /** VDL1 | type | name length | name | file, encrypted with AES-256-CBC (IV first). */
    private fun sendRelay(code: String, type: String, file: File) {
        val plain = ByteArrayOutputStream()
        val d = DataOutputStream(plain)
        val nm = file.name.toByteArray(Charsets.UTF_8)
        d.writeBytes("VDL1")
        d.writeByte(if (type == "carte") 2 else 1)
        d.writeShort(nm.size)
        d.write(nm)
        d.write(file.readBytes())
        val iv = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(sha("key:" + code.trim()), "AES"), IvParameterSpec(iv))
        val blob = iv + cipher.doFinal(plain.toByteArray())

        val c = URL(RELAY + topic(code)).openConnection() as HttpURLConnection
        c.requestMethod = "PUT"
        c.connectTimeout = 15000
        c.readTimeout = 60000
        c.doOutput = true
        c.setFixedLengthStreamingMode(blob.size)
        c.setRequestProperty("Filename", "v.bin")
        c.setRequestProperty("Content-Type", "application/octet-stream")
        c.outputStream.use { it.write(blob) }
        val rc = c.responseCode
        val txt = (if (rc in 200..299) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText() } ?: ""
        c.disconnect()
        if (rc !in 200..299) throw Exception("تعذّر الإرسال عبر الإنترنت ($rc) ${txt.take(120)}")
    }

    /** The computer answers on "<topic>_ok" with the file name once it is in the print folder. */
    private fun waitAck(code: String, name: String, since: Long): Boolean {
        val want = sha("ack:" + name).take(6).hex()
        repeat(6) {
            Thread.sleep(4000)
            try {
                val c = URL(RELAY + topic(code) + "_ok/json?poll=1&since=$since").openConnection() as HttpURLConnection
                c.connectTimeout = 8000; c.readTimeout = 10000
                val txt = c.inputStream.bufferedReader().use { it.readText() }
                c.disconnect()
                for (line in txt.lines()) {
                    if (line.isBlank()) continue
                    val m = try { JSONObject(line).optString("message") } catch (e: Exception) { "" }
                    if (m.contains(want)) return true
                }
            } catch (e: Exception) { }
        }
        return false
    }
}
