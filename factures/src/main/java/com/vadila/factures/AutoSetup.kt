package com.vadila.factures

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.text.InputType
import android.view.View
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

/** Settings screen of the automatic WhatsApp replies: the contact's number and the 5 phone permissions. */
object AutoSetup {
    fun show(a: Activity) {
        val p = Auto.prefs(a)
        val d = a.resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()
        val l = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(10), dp(20), dp(4)); layoutDirection = View.LAYOUT_DIRECTION_RTL }
        fun label(s: String) = TextView(a).apply { text = s; textSize = 14f; setPadding(0, dp(10), 0, dp(4)) }
        val on = CheckBox(a).apply { text = "تشغيل الرد التلقائي"; isChecked = Auto.on(a); textSize = 16f }
        l.addView(on)
        l.addView(label("رقم واتساب صديقك (مع رمز الدولة، مثل 22246123456):"))
        val num = EditText(a).apply { setText(p.getString("auto_num", "")); inputType = InputType.TYPE_CLASS_PHONE; textDirection = View.TEXT_DIRECTION_LTR }
        l.addView(num)
        l.addView(label("اسمه كما هو محفوظ في جهات الاتصال (يُملأ تلقائياً إن وُجد):"))
        val name = EditText(a).apply { setText(Auto.contactName(a) ?: p.getString("auto_name", "")); isSingleLine = true }
        l.addView(name)

        val st = TextView(a).apply { textSize = 13f; setPadding(0, dp(8), 0, dp(4)) }
        fun state(): String {
            val listener = (Settings.Secure.getString(a.contentResolver, "enabled_notification_listeners") ?: "").contains(a.packageName)
            val access = (Settings.Secure.getString(a.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: "").contains(a.packageName)
            val photos = a.checkSelfPermission(if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_IMAGES else Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
            val contacts = a.checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED
            val overlay = Settings.canDrawOverlays(a)
            val battery = a.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(a.packageName)
            val key = (p.getString("key", "") ?: "").isNotBlank() || (p.getString("vkey", "") ?: "").isNotBlank()
            fun m(b: Boolean) = if (b) "✅" else "❌"
            return "${m(key)} القراءة (خادم الفضيلة أو مفتاح Gemini)\n${m(listener)} قراءة الإشعارات\n${m(access)} زر الإرسال (إمكانية الوصول)\n${m(photos)} الصور\n${m(contacts)} جهات الاتصال\n${m(overlay)} الظهور فوق التطبيقات\n${m(battery)} العمل في الخلفية دون قيود البطارية"
        }
        st.text = state(); l.addView(st)
        fun btn(t: String, f: () -> Unit) = l.addView(Button(a).apply { text = t; isAllCaps = false; setOnClickListener { f() } })
        btn("1) السماح بقراءة الإشعارات") { a.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
        btn("2) تفعيل «فواتير الفضيلة» في إمكانية الوصول") { a.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        btn("3) السماح بالصور وجهات الاتصال") {
            a.requestPermissions(arrayOf(if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_IMAGES else Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.READ_CONTACTS), 7)
        }
        btn("4) السماح بالظهور فوق التطبيقات") { a.startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + a.packageName))) }
        btn("5) العمل في الخلفية (البطارية)") {
            try { a.startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:" + a.packageName))) }
            catch (e: Exception) { a.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
        }
        btn("🔄 تحديث الحالة") { st.text = state() }
        l.addView(label("في واتساب: الإعدادات ← التخزين والبيانات ← التنزيل التلقائي ← الصور (Wi-Fi والبيانات). وفي Honor: الإعدادات ← البطارية ← تشغيل التطبيقات ← فواتير الفضيلة ← إدارة يدوية مع تفعيل الخيارات الثلاثة."))
        l.addView(label("آخر الأحداث:"))
        l.addView(TextView(a).apply { text = p.getString("auto_log", "") ?: "—"; textSize = 12f; textDirection = View.TEXT_DIRECTION_RTL })

        AlertDialog.Builder(a).setTitle("الرد التلقائي على واتساب")
            .setView(ScrollView(a).apply { addView(l) })
            .setPositiveButton("حفظ") { _, _ ->
                p.edit().putBoolean("auto_on", on.isChecked).putString("auto_num", num.text.toString().filter { it.isDigit() })
                    .putString("auto_name", name.text.toString().trim()).apply()
                // make Android rebind the notification listener after a change
                try { android.service.notification.NotificationListenerService.requestRebind(ComponentName(a, WaListener::class.java)) } catch (_: Exception) {}
                Toast.makeText(a, if (on.isChecked) "الرد التلقائي يعمل" else "الرد التلقائي متوقف", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("إغلاق", null).show()
    }
}
