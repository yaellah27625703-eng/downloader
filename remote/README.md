# ريموت الفضيلة — Vadila Remote

ريموت تحكم بالأشعة تحت الحمراء لأندرويد، مثل «Mi Remote» في هواتف شاومي، ويعمل دون إنترنت.

## القدرات
- **قاعدة مدمجة فيها نحو 9000 ريموت لنحو 1750 علامة تجارية:** تلفزيونات ومكيفات ورسيفرات وتي في بوكس ومراوح وبروجكتورات وساوندبار وأمبليفاير وDVD وإضاءة LED ومدافئ ومنقيات هواء وغيرها.
- **مطابقة سهلة:** تختار النوع والعلامة، ثم تضغط زرًا وتجيب «هل استجاب الجهاز؟». تأتي الأكواد الأكثر انتشارًا أولًا، ويمكن الاختبار بزر الصوت أو الكتم بدل زر التشغيل، وفيه بحث تلقائي.
- **مكيفات بتحكم كامل:** درجة الحرارة والوضع وسرعة المروحة والتأرجح لنحو 140 علامة عبر 408 جداول من SmartIR، منها Samsung وDaikin وHaier وTCL وHisense وTornado وUnionaire وCarrier. ولـ Gree وMidea وCoolix (Midea R51) وLG بروتوكولات مبنية في التطبيق، طابقناها مع تسجيلات حقيقية من ريموتات أصلية ومع جداول SmartIR.
- **ريموت تلفاز كامل:** تشغيل، مصدر، صوت، قنوات، أسهم، OK، الأرقام، أزرار التشغيل والألوان، وكل الأزرار الإضافية في الموديل.
- **أزرار الصوت في الهاتف** تتحكم في صوت التلفاز أو حرارة المكيف، والضغط المطوّل يكرر الإشارة.
- **أوامر سريعة:** زر واحد يشغّل عدة أجهزة بالترتيب، مثل التلفاز ثم الرسيفر.
- **استيراد** ملفات Flipper Zero ‏(‎.ir‎) وأكواد Pronto.
- **نسخ احتياطي واستعادة**، ومظهر داكن أو فاتح.

## المتطلبات
هاتف فيه منفذ أشعة تحت الحمراء (IR blaster)، مثل شاومي وريدمي وبوكو، وكثير من هواتف هونر وهواوي وتكنو وإنفينكس. يعمل على أندرويد 6 فما فوق.

## البناء
مشروع Gradle مستقل بلغة Java، دون أي مكتبات خارجية: `./gradlew -p remote assembleRelease`.
- الواجهة في `src/main/assets/www` ‏(`ir.js` يحوي مولّد الإشارات، و`app.js` يحوي التطبيق).
- يُبنى سير العمل `.github/workflows/remote.yml` عند كل تعديل في هذا المجلد. يولّد قاعدة الأكواد من [Flipper-IRDB](https://github.com/Lucaslhm/Flipper-IRDB) ‏(CC0) عبر `tools/build_db.py`، ومن [SmartIR](https://github.com/smartHomeHub/SmartIR) ‏(MIT) عبر `tools/build_smartir.py`، ثم ينشر `VadilaRemote.apk` في إصدار باسم `remote-N`.

## التراخيص
- Flipper-IRDB: ‏CC0.
- SmartIR: ‏MIT، حقوق Vassilis Panos والمساهمين.
- يضم قسم `_Converted_/CSV` من Flipper-IRDB أكوادًا محوّلة من [irdb](https://github.com/probonopd/irdb). يطلب ترخيص irdb عرض العبارة التالية (وهي معروضة في «حول التطبيق»)، وإبلاغ مشروع irdb بالتطبيق بفتح «issue» في مستودعه:
  `Contains/accesses irdb by Simon Peter and contributors, used under permission. For licensing details and for information on how to contribute to the database, see https://github.com/probonopd/irdb`
