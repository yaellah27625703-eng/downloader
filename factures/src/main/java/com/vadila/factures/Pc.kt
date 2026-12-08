package com.vadila.factures

import android.content.Context
import android.net.ConnectivityManager
import java.io.File
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * The computer in the shop runs "VadilaReceiver" (port 8787). The phone sends it the file over
 * the shop Wi-Fi; the receiver drops it in Desktop\AutoPrintFactures (invoice -> HP Laser MFP 131, A5)
 * or Desktop\ImprimerCarte (lens card -> Gudecard GS200PRO), where the existing script prints it.
 */
object Pc {
    const val PORT = 8787

    fun ping(ip: String, timeout: Int = 1500): Boolean = try {
        val c = URL("http://$ip:$PORT/ping").openConnection() as HttpURLConnection
        c.connectTimeout = timeout
        c.readTimeout = timeout
        val ok = c.responseCode == 200 && c.inputStream.bufferedReader().use { it.readText() }.startsWith("VADILA")
        c.disconnect()
        ok
    } catch (e: Exception) { false }

    /** type = "facture" or "carte". Returns the receiver's answer. */
    fun send(ip: String, type: String, file: File): String {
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
        return txt
    }

    /** The phone's own Wi-Fi address, e.g. 192.168.100.23 */
    fun myIp(ctx: Context): String? {
        val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val lp = cm.getLinkProperties(cm.activeNetwork) ?: return null
        return lp.linkAddresses.map { it.address }.filterIsInstance<Inet4Address>()
            .firstOrNull { !it.isLoopbackAddress }?.hostAddress
    }

    /** Looks for the receiver on every address of the Wi-Fi network (x.x.x.1 - 254), in parallel. */
    fun find(ctx: Context): String? {
        val me = myIp(ctx) ?: return null
        val base = me.substringBeforeLast('.')
        val found = AtomicReference<String?>(null)
        val pool = Executors.newFixedThreadPool(48)
        for (i in 1..254) {
            val ip = "$base.$i"
            pool.execute { if (found.get() == null && ping(ip, 700)) found.compareAndSet(null, ip) }
        }
        pool.shutdown()
        pool.awaitTermination(15, TimeUnit.SECONDS)
        pool.shutdownNow()
        return found.get()
    }
}
