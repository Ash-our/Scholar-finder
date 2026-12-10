# دليل التشغيل

نفّذ الأوامر من جذر المشروع. المتطلبات على Windows: Node.js 24 وPowerShell 7 واتصال إنترنت للإعداد الأول. يوفّر الإعداد JDK Java 21 وsbt لبناء Scala 2.13.16 وSpark 4.0.3، ويستخدم `build.sbt` و`frontend/package-lock.json` للاعتماديات. الخادم والجمع وSpark وCLI تعمل على JVM؛ الواجهة تبقى React/TypeScript. لا يحتاج التشغيل الافتراضي Python.

## التشغيل المحلي

```powershell
.\scripts\Setup-Project.ps1
.\scripts\Start-Project.ps1
```

الإعداد يبني Scala والواجهة وينزّل الخدمات المحمولة داخل `.runtime`. بدء المشروع يتحقق من MongoDB وKafka وينشئ الفهارس والمواضيع، ثم يشغّل عمال JVM للمعالجة والجمع والتحليل وAPI في الخلفية. يعيد استخدام عمليات Scala التابعة للمشروع، ويتحقق من `implementation: Scala` في فحص الصحة. الموقع: [127.0.0.1:8000](http://127.0.0.1:8000/). السجلات تحت `.runtime/logs/` ومعرّفات العمليات في `.runtime/app-processes.json` و`.runtime/services.json`.

احتوت قاعدة البيانات الحالية على 361 سجلًا عند بدء الترحيل في 29 نوفمبر 2026. لا يتطلب الترحيل استيرادها من جديد. يستخدم Scala مجموعات Mongo نفسها، مع نقاط استئناف منفصلة تحت `data/checkpoints/scala/live/`؛ تبقى البيانات والنقاط القديمة محفوظة. إذا كان خادم النسخة السابقة يشغل المنفذ 8000، أوقفه قبل التبديل؛ لا تستبدل عملية مجهولة على المنفذ.

العمليات التي بدأت يدويًا أثناء التطوير قد تكتب سجلاتها مباشرة تحت `.runtime`. للاطلاع على البيانات الفعلية:

```powershell
.\scripts\Invoke-Scala.ps1 stats
Invoke-RestMethod http://127.0.0.1:8000/api/health
```

لا تشغّل عمليتي streaming على نقطة الاستئناف نفسها. للإيقاف ثم إعادة التشغيل:

```powershell
.\scripts\Stop-Project.ps1
.\scripts\Start-Project.ps1
```

الإيقاف لا يحذف بيانات Mongo أوKafka أوcheckpoints. لا تنقل نقاط الاستئناف بين مواضيع Kafka أو بين التشغيل الحي والعرض.

## أوامر يدوية

```powershell
# إنشاء الفهارس والمواضيع، بعد تشغيل الخدمات
.\scripts\Invoke-Scala.ps1 init

# جمع حقيقي واحد -> Kafka، مع حفظ لقطة من النتائج
.\scripts\Invoke-Scala.ps1 collect --snapshot .runtime/new-snapshot.jsonl

# إعادة قراءة الصفحات الرسمية المعروفة دون إعادة جمع كل صفحات الفهرس
.\scripts\Invoke-Scala.ps1 verify

# معالجة كل الأحداث المتاحة ثم الخروج، فقط عند إيقاف المعالج المستمر
.\scripts\Invoke-Scala.ps1 stream --available-now

# تحليل Spark SQL وMinHash واحد
.\scripts\Invoke-Scala.ps1 batch

# تقييم جديد يحافظ على ملف التقييم الأصلي
.\scripts\Invoke-Scala.ps1 benchmark --snapshot benchmarks/snapshots/initial-50-records.jsonl --output benchmarks/results/new-scala-minhash-results.json
```

الجمع يعالج المحتوى المتغيّر فقط وينتظر إقرار Kafka قبل تسجيل نجاح نشر النسخة. حدود المصدر الافتراضية: Finder400، وIEFA80، وScholarPal150، والبرامج الرسمية30، وScholars4dev20، وAmideast10. تشمل الدورة كذلك ثماني صفحات رسمية، ويُقرأ إعلان واحد من كل صفحة. يمكن تجاوزها صراحةً باستخدام `--limit` حتى500. تمت فهرسة صفحات Finder الحالية الاثنتي عشرة؛ بقية المواقع تظل محدودة التغطية. المجموع في النوافذ هو **ملاحظات مصدر** وقد يتضمن تكرار الرسالة؛ عداد الأحداث الفريدة والكتالوج لا يتضخمان بسبب إعادة الرسالة نفسها.

يبدأ الجامع عند تشغيل المشروع، ثم كل 6 ساعات أثناء بقاء الجهاز والخدمات شغّالة. يظهر آخر جمع والموعد التالي في نشاط المصادر والبث المباشر. الجدولة لها heartbeat مستقل؛ لا يُعرض الموعد كجدول متصل إذا غابت الإشارة الحديثة. Spark يستمع باستمرار للأحداث ولا ينتظر موعد الجمع التالي لمعالجة ما وصل. وقت الإضافة الأولى من Mongo مستقل عن وقت جلب المصدر، والتحديثات لا تغيّره.

## رابط HTTPS المؤقت

بعد تشغيل المشروع، نفّذ `.\scripts\Start-SharePreview.ps1` وخذ رابط Pinggy الذي يطبعه. الرابط المجاني يعمل 60 دقيقة، ثم أعد الأمر لإنشاء رابط جديد. أول زيارة تعرض صفحة المزود وزر `Enter site`. الخيار `-Provider localhost.run` متاح بديلًا لكنه بطيء في هذا الفحص وقد يغير عنوانه أثناء التشغيل. `.\scripts\Stop-PublicPreview.ps1` يوقف النفق وحده، و`Stop-Project.ps1` يوقفه مع خدمات المشروع. راجع [public-preview.md](public-preview.md) للحدود والتشخيص.

## عرض Replay منفصل

في نافذة PowerShell أولى:

```powershell
.\scripts\Invoke-Scala.ps1 stream --demo
```

في نافذة ثانية:

```powershell
.\scripts\Invoke-Scala.ps1 replay --rate 10 --run-id classroom-01
```

الإعادة ترسل إلى `scholarships.raw.demo`، ويحفظ المعالج إلى `scholarshipmap_demo` ونقاط استئناف Scala الخاصة بالعرض، المنفصلة عن الحي. نفس `run-id` مع نفس الملف والسرعة يعيد هويات الأحداث نفسها؛ يُرفض استخدامه مع ملف أو سرعة مختلفين. لا يستبدل الكتالوج الحي ولا يحدّث وقت الدليل الرسمي داخل السجل.

لعرض قاعدة الإعادة في موقع ثانٍ:

```powershell
$env:SM_MONGO_DATABASE='scholarshipmap_demo'
.\scripts\Invoke-Scala.ps1 serve --port 8001
# عند إيقاف الخادم باستخدام Ctrl+C:
Remove-Item Env:SM_MONGO_DATABASE
```

يعرض الموقع شارة بيانات الإعادة. العرض الافتراضي يستعرض الإعلانات الحالية والمحتملة، مع تمييز الحالة. قد لا تظهر كل السجلات في فلتر «مفتوحة»؛ اختر «كل الحالات» لإضافة المغلقة التاريخية.

اختبار التكرار والتأخر المتكامل ينشئ موضوعًا وقاعدة فريدين للاختبار، ويترك تقريرًا قابلًا للفحص:

```powershell
.\scripts\Invoke-Scala.ps1 integration-test
```

تقرير السيناريو الجديد تحت `.runtime/scenarios/scala-*/report.json` ولا يستبدل ملفات النتائج التاريخية في `benchmarks/results/`.

## البناء والاختبارات

```powershell
.\scripts\Build-Scala.ps1
.\scripts\Build-Scala.ps1 -Tasks @('test')
# اختبارات Mongo الحقيقية تستخدم قاعدة اختبار معزولة وتتطلب خدمة Mongo متاحة
$env:SM_TEST_SERVICES='1'
.\scripts\Build-Scala.ps1 -Tasks @('test')
Remove-Item Env:SM_TEST_SERVICES
```

بعد تعديل Scala أعد البناء وأعد تشغيل العمال المعنيين. `Invoke-Scala.ps1` يشغّل الأصناف المترجمة باستخدام Java argument file لتجاوز حد طول أوامر Windows؛ لا يجري ترجمة كل تعديل تلقائيًا إذا كان classpath موجودًا. `Start-Project.ps1` يتحقق من حداثة المصادر قبل بدء العمال ما لم تستخدم `-SkipBuild`.

## تطوير الواجهة

```powershell
cd frontend
npm ci --ignore-scripts
npm run dev -- --host 127.0.0.1
```

خادم Vite على 5173 يمرّر `/api` إلى 8000. بعد التعديل نفّذ `npm test` و`npm run build` ليُحدّث الموقع الذي يخدمه Scala API. يخدم JDK HttpServer ملفات `frontend/dist/` وملف `/data/countries.geojson` مع التحقق من حدود مسارات الملفات. تحتفظ طلبات JSON في الواجهة بترويسة `X-Pinggy-No-Screen` لتعمل عبر النفق التجريبي.

## Docker Compose

```powershell
docker compose up --build -d
docker compose logs -f streaming collectors batch
docker compose --profile demo up -d streaming-demo
docker compose --profile tools run --rm replay
docker compose --profile tools run --rm benchmark
docker compose stop
```

لا تحتاج `.env` المحلية داخل الحاويات؛ إعدادات الاتصال الداخلية محددة في Compose. الواجهة على 8080، وKafka الخارجي على19092 وMongo الخارجي على27018. المجلدات المسماة تحتفظ بالبيانات. ملف Docker أُعدّ، لكن بناءه وتشغيله لم يُختبرا هنا لغياب المحرّك.

## تشخيص مختصر

| العارض | الإجراء |
| --- | --- |
| API يعيد503 | افحص `api/health` وسجل Mongo، ثم شغّل الخدمات |
| لا تظهر منح | أزل فلاتر البلد/المرحلة/الخريطة؛ الافتراضي يعرض الحالية والمحتملة ويستبعد المغلقة |
| لا أحداث جديدة بعد جمع ثانٍ | المحتوى غير المتغير يُتجاوز؛ هذا سلوك مقصود |
| فشل Java أو عامل Spark | استعمل JDK21 الكامل وScala2.13 وSpark4.0.3 المثبتة في `build.sbt`؛ راجع `Scala-Environment.ps1` و`infra/jvm.options` و`SparkRuntime.scala` |
| `failOnDataLoss` من Kafka | بيانات الموضوع المطلوبة حُذفت بسياسة الاحتفاظ؛ افحص السجلات، ولا تمسح checkpoints دون تحديد نقطة بدء جديدة صراحةً |
| عدم ظهور التحليلات | انتظر اكتمال `batch`؛ راجع سجلها، وتاريخ آخر تحليل في الصفحة |
| بلاطات خريطة فارغة | افحص الإنترنت والوصول إلى OpenStreetMap؛ القائمة تبقى متاحة |
| مصدر متعطل | سجل المصدر يبين الخطأ؛ فشل الجمع لا يحذف المنح ولا يثبت انتهاءها |

يفشل بعض تنظيف مجلدات Spark المؤقتة على Windows برسائل عن ملفات JAR قيد الاستخدام عند الإغلاق؛ تحقق من رمز الخروج وتقرير النتيجة قبل تشخيص فشل المعالجة. لا يُعطّل المشروع TLS ولا يتجاوز تسجيل دخول أو منع وصول من المصدر.
