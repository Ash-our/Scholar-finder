# مراجعة جمع بيانات المنح وجودتها — 9 ديسمبر 2026

راجعتُ 17 إعلانًا من صفحات الجامعات أو البرنامج الذي تديره الجامعة، وقارنتُها بسجلات Finder وIEFA في المشروع. تغطي العيّنة إعلانات بمواعيد محددة وأخرى بمواعيد سنوية أو متعددة، وبرامج دراسة حضورية ومختلطة. غيّرت التصحيحات 15 سجلًا من أصل 17 عند إعادة معالجة العيّنة. واختُبر تحسين جامع Finder على صفحات اختبار منفصلة.

## البيانات الناقصة قبل التحسين وبعده

كل عدد هو **عدد الإعلانات من الـ17** التي ينقصها الحقل. «قبل» هو ناتج معالجة العينة بإصدار `3b95245`، بما فيه تصحيحاته السابقة. «بعد» هو ناتج معالجة السجلات نفسها على فرع `karim` باستخدام نسخة ذاكرة المواقع نفسها. اعتُبرت القيمة الفارغة أو القائمة الفارغة أو `unknown` نقصًا. تُحسب القيمة الصريحة «كل التخصصات» كبيان معروف.

| الحقل | قبل | بعد | ماذا تغيّر؟ |
|---|---:|---:|---|
| التخصصات | 8 | 3 | أضيفت مجالات خمسة إعلانات، منها الدراسات التركية والسياسات العامة. |
| الدرجة الدراسية | 4 | 2 | حُدّد الماجستير لفرصتي Loyola. |
| نوع التمويل | 8 | 3 | وُثّق التمويل في Rutgers وHarvard وفرصتي Loyola وLuiss. |
| رابط الإعلان الرسمي | 3 | 0 | أضيف رابط الجامعة لإعلانات IEFA الثلاثة. |
| دورة الدراسة أو التقديم | 3 | 2 | عُرفت دفعة Luiss التاريخية. |
| تاريخ إغلاق موحّد بسنة | 7 | 7 | استُعيد تاريخ Luiss الكامل، وأزيل التاريخ الموحّد من Harvard لاختلافه حسب فئة المتقدّم. |
| بلد الدراسة | 0 | 0 | صُحّحت وجهة Coverdell من الولايات المتحدة إلى إيطاليا. عدد القيم الفارغة وحده لا يكشف هذا الخطأ. |
| **مجموع الخانات الفارغة في الحقول السبعة** | **33** | **17** | **انخفاض قدره 16 خانة ضمن 119 خانة مفحوصة.** |

من الحالات المتبقية، تقبل Saskatchewan الطلبات طوال السنة، وتحدّد Loyola موعدًا سنويًا بدون سنة لمسار Rule of Law. وفي Harvard، تختلف المواعيد حسب الجنسية والزمالة مهنية. إبقاء هذه الحقول فارغة أو شرحها نصيًا يحافظ على معنى البيانات.

## سجل مراجعة الإعلانات

| السجل | الإعلان | نتيجة مقارنة السجل بالصفحة الرسمية | الدليل |
|---|---|---|---|
| `finder-1148` | Kochi SSP | حُدّد معنى 9 أبريل 2027 في نص الموعد. هو الموعد الأول لالتحاق أبريل 2028، ويوجد موعد ثانٍ لنفس الدفعة. | [جدول القبول](https://www.kochi-tech.ac.jp/english/admission/ssp/application-guideline.html) |
| `finder-1841` | University of Twente Scholarship | أضيفت الساعة 16:00 والتسمية CET كما نشرتها الجامعة ليوم 1 أبريل 2027. حُفظ النص كما هو لتفادي افتراض إزاحة صيفية مختلفة. | [شروط UTS وموعدها](https://www.utwente.nl/en/education/scholarship-finder/university-of-twente-scholarship/) |
| `finder-2708` | Stanford Shorenstein | الجامعة تصرّح بإغلاق دورة 2027–28. حُدّثت حالة المصدر من مجهولة إلى مغلقة. | [إعلان APARC](https://aparc.fsi.stanford.edu/education/fellowship-and-training-opportunities/shorenstein-postdoctoral-fellowship) |
| `finder-2910` | EMAI | تؤكّد UPF أن ليوبليانا شريك، وكان تصحيح سلوفينيا موجودًا قبل هذه المراجعة. تاريخ 2 فبراير 2027 يخص طلبة إعفاء الرسوم؛ السجل التاريخي يشير إلى أهلية منحة Erasmus Mundus. بقي الموعد مجهولًا إلى حين مطابقة المسار. | [شركاء البرنامج](https://www.upf.edu/web/emai/about-this-master) · [مواعيد كل مسار](https://www.upf.edu/en/web/emai/access-admission) |
| `finder-3091` | Vienna – Andreas Tietze | صُنّفت الدراسات التركية ضمن الإنسانيات، التي يحمل رمزها في المشروع اسم `arts`. تصف الجامعة مشاريع في التاريخ والتراث والإنسانيات الرقمية. | [الزمالة](https://orientalistik.univie.ac.at/fachrichtungen/turkologie/kooperationen/andreas-tietze-memorial-fellowship-in-turkish-studies) |
| `finder-3764` | Notre Dame – Sustainable Development | حدّدت صفحة البرنامج إغلاق القبول لخريف 2027. صُحّحت حالة المصدر إلى مغلقة. | [إعلان الدكتوراه](https://keough.nd.edu/academics/phd-program/ph-d-in-sustainable-development/) |
| `finder-3997` | Dartmouth – Neukom | فُصل موعد الطلب في 1 ديسمبر 2026 عن موعد التوصيات في 8 ديسمبر. بقي 1 ديسمبر هو التاريخ المستخدم للفرز. تُسمّي الجامعة المقابل راتبًا ولم يُحوّل إلى تصنيف تمويل آخر. | [تفاصيل الزمالة](https://neukom.dartmouth.edu/funding/faculty/postdoctoral-fellows) |
| `finder-4016` | UNC – Public Policy PhD | أُضيف تصنيف العلوم الاجتماعية للسياسات العامة. تسرد الجامعة مسارات منها السياسات الاجتماعية والتنمية الدولية، وتؤكد موعد 1 ديسمبر 2026. | [أسئلة القبول ومجالات السياسة](https://publicpolicy.unc.edu/ph-d/ph-d-faqs/) |
| `finder-4064` | Saskatchewan – Toxicology | الجامعة تؤكد MSc وPhD والقبول طوال السنة. بقي تاريخ الإغلاق فارغًا ونصه Rolling. | [برنامج السموم](https://grad.usask.ca/programs/toxicology.php) |
| `finder-4578` | Calgary – Alberta Innovates | أضيفت التقنية والعلوم الطبيعية والهندسة. الموعد تحدده مسابقة GAC، فبقي تاريخ السجل مجهولًا. | [شروط البحث والتمويل](https://grad.ucalgary.ca/awards-and-funding/award-opportunities/alberta-innovates) |
| `finder-4621` | ETSU – Creative Arts | تؤكد الجامعة أن جميع التخصصات مؤهلة، مع شروط مشاركة فنية تختلف بين البرامج. صُحّح حقل التخصص إلى «الكل». | [شروط المنحة](https://www.etsu.edu/cas/creative-arts-scholarship/) |
| `finder-5367` | Durham – Transformative Humanities | حُفظ الإغلاق عند ظهر 15 يناير 2027 بتوقيت بريطانيا، وأُضيفت الإنسانيات والعلوم الاجتماعية. ستُغلق الفرصة عند الظهر في حساب الحالة. | [إعلان الكلية](https://www.durham.ac.uk/departments/academic/arts-humanities/study/postgraduate-funding/phd-studentships-in-transformative-humanities/) |
| `finder-5372` | Harvard – Nieman | حُفظ 1 ديسمبر للمسار الدولي و31 يناير للمواطنين الأمريكيين بالنص، وأُزيل الموعد الموحّد الذي يغلق الإعلان على الفئتين. أُضيف نوع التمويل `stipend`. | [المواعيد](https://nieman.harvard.edu/fellowships/how-to-apply/) · [المخصص المالي](https://nieman.harvard.edu/fellowships/allowances/) |
| `finder-5409` | Rutgers–Newark – Global Urban Studies | تعلن الجامعة تمويلًا كاملًا للمقبولين، فأضيف نوع التمويل. موقع البرنامج Newark، وما زال السجل يحتاج هوية ROR مطابقة لإضافة نقطة مدينة. | [صفحة البرنامج](https://sasn.rutgers.edu/gus-applying-gus) |
| `iefa-3659` | Loyola – Rule of Law Scholarship | وُثّقت درجة الماجستير والقانون ومنحة الرسوم والرابط. صُحّح آخر الموعد السنوي من 31 يوليو إلى 1 أغسطس، مع فتح النافذة في 1 نوفمبر واشتراط القبول. | [التمويل والمواعيد](https://www.luc.edu/law/academics/centersinstitutesandprograms/ruleoflawfordevelopmentprogram/admission/financialsupport/) |
| `iefa-3660` | Loyola – Paul D. Coverdell | المسار لدارسي الماجستير في القانون من متطوعي Peace Corps العائدين، ويغطي 30% من الرسوم. حُدّدت الدرجة والمجال والتمويل الجزئي والرابط، وصُحّح بلد الجزء الحضوري إلى إيطاليا. | [شروط الزمالة](https://www.luc.edu/law/academics/centersinstitutesandprograms/ruleoflawfordevelopmentprogram/admission/financialsupport/) · [تقويم البرنامج في روما](https://www.luc.edu/law/academics/centersinstitutesandprograms/ruleoflawfordevelopmentprogram/academics/academiccalendar/) |
| `iefa-3702` | Luiss Amsterdam – Space Executive Masters | إعلان الجامعة يربط ست منح بخصم 50% من الرسوم بأول دفعة في نوفمبر 2023. حُفظ 15 سبتمبر 2023 كتاريخ إغلاق، وحُدّثت الدورة والتمويل والرابط والحالة. تشترط قاعدة التصحيح مطابقة وصف النسخة التاريخية. | [إعلان Luiss الأصلي](https://businessschool.luiss.it/en/news-en/two-new-space-executive-masters-degrees-in-amsterdam/) |

## الجامعات غير المحسومة على الخريطة

- **Coverdell:** يُظهر التقويم فصلًا عبر الإنترنت وفصلًا حضوريًا في روما. في إعادة المعالجة تغيّر بلد الوجهة إلى إيطاليا. ويختبر الكود أيضًا حالة سجل سبق حفظ علامة الولايات المتحدة عليه، فتُزال العلامة القديمة وتبقى علامة إيطاليا على مستوى البلد. [تقويم Loyola](https://www.luc.edu/law/academics/centersinstitutesandprograms/ruleoflawfordevelopmentprogram/academics/academiccalendar/)
- **IED Barcelona:** كان سجلّا `iefa-3313` و`iefa-3657` يستشهدان بموقع LCI Barcelona لتحديد حرم IED. استُبدل المرجع في السجلّين بصفحة IED الرسمية. سجل LCI له مرجعه المستقل. حسم ذلك جهة الدليل والمدينة، وتبقى نقطة الخريطة بانتظار تطابق ROR صالح. هذان فحصا مواقع إضافيان خارج مقام الـ17 إعلانًا. [حرم IED الرسمي](https://www.ied.edu/barcelona)
- **Rutgers وLuiss:** تؤكد الصفحتان Newark وAmsterdam على الترتيب. لم تنتج معاينة ROR دون اتصال إحداثيات مؤهلة للحرمين، فاحتفظت الخريطة بمستوى البلد. ظهر أيضًا اسم Keough ككلية فرعية، بينما جامعة Notre Dame الأم ممثلة أصلًا. سجلّت المعاينة حالة غير مكتملة لهذه الأسباب. [Rutgers](https://sasn.rutgers.edu/gus-applying-gus) · [Luiss](https://businessschool.luiss.it/en/news-en/two-new-space-executive-masters-degrees-in-amsterdam/)

## تحسين الجمع وطريقة التحقق

يقرأ جامع Finder حقلي الموعد والتخصص من قائمة الإعلان وصفحة تفاصيله. يستعمل موعد التفاصيل إذا كان التاريخ غائبًا في القائمة، ويحفظ نص الموعد والمنطقة الزمنية المعروضة. إذا اختلف التاريخان يحتفظ بالنصين للمراجعة. وإذا اختلفت دورة التفاصيل عن دورة القائمة يتجاهل تلك التفاصيل. كلمة `Any` تحت حقل التخصص تعني أن المجال غير مقيّد؛ أما `Not specified` فتعني أن المجال مجهول. حُسب جدول العيّنة بإعادة تطبيق **قواعد التصحيح** على لقطة السجلات، واختُبر **تغيير الجامع** باستدعاء محلّل HTML. القياس محلي ولا يمثّل تحديث قاعدة البيانات الحية.

لإعادة القياس، استخدم الأسطر التي تحمل المعرّفات الـ17 أعلاه من `data/sample.jsonl` بنفس ترتيبها الأصلي، وشغّل الأمر التالي لكل إصدار باستخدام نفس نسخة ذاكرة ROR المحلية، مع تغيير مجلد الناتج بين التشغيلين. بصمة SHA-256 لملف الإدخال الكامل هي `30bb7832677c737e7ab1abced34117477a2d90b042c7d65254efbae5fb56d058`. تقارن القيم من ملفَي `enriched-all.jsonl` على مفتاح `id`. يكتب الأمر النتائج وملف `report.json` قبل إرجاع حالة غير مكتملة عند وجود مواقع معلّقة.

```powershell
$ids = (Select-String -Path docs/quality-review-2026-12-09.md -Pattern '^\| `((?:finder|iefa)-\d+)`').Matches |
    ForEach-Object { $_.Groups[1].Value }
$rows = Get-Content -Encoding utf8 data/sample.jsonl | Where-Object { ($_ | ConvertFrom-Json).id -in $ids }
$inputFile = Join-Path (Get-Location) '.runtime/quality-17.jsonl'
[System.IO.Directory]::CreateDirectory((Split-Path $inputFile)) | Out-Null
[System.IO.File]::WriteAllLines($inputFile, [string[]]$rows, [System.Text.UTF8Encoding]::new($false))
.\scripts\Invoke-Scala.ps1 enrich --input $inputFile --cache-only --output .runtime/quality-after
```

احفظ ملف الإدخال قبل الانتقال إلى الإصدار السابق، واحتفظ بناتج كل إصدار في مجلد منفصل. للاختبارات، يغطي `CollectorsSuite` استخلاص التخصص والموعد، وتعارض تاريخين، والموعد بلا سنة، وتغيّر الدورة، وموعد المستندات. ويغطي `EnrichmentSuite` تصحيح علامة البلد القديمة، وثبات النتيجة بعد الإعادة، وحماية السجلات الأخرى عند اختلاف هوية البرنامج أو الموعد.
