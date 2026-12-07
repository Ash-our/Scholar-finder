# مراجعة حالات مواقع الجامعات غير المحسومة — 6 ديسمبر 2026

## النطاق

راجعت **35 مسألة موقع موزعة على 31 سجل منحة** في `data/unresolved-institution-locations.json` بالرجوع إلى صفحات الجامعات والبرامج والجهات المضيفة الرسمية. حُولت التصحيحات المؤكدة إلى قواعد مطابقة محروسة في `data/curation.json` وقرارات مواقع موثقة في `data/institution-locations.json`؛ أما الحالات التي تحتاج قرارًا على مستوى البرنامج أو سياسة الخريطة فبقيت معلّقة كما هو موضح أدناه. لم تُعدّل لقطة `data/sample.jsonl` أو قاعدة البيانات الحية.

## تصحيحات وجهة واضحة من صفحات البرامج

| السجل | ما تثبته الصفحة الرسمية | المقترح |
|---|---|---|
| `finder-2805` MultiDiverse | الشركاء الرئيسيون هم كونستانس في ألمانيا، أرسطو في اليونان، وياجيلونيان في بولندا؛ صفحة البرنامج الحالية تسرد اليونان وبولندا فقط. [الشركاء](https://www.multidiverse.eu/partners) | إضافة `DE` إلى بلدان الدراسة. كونستانس شريك دراسة رئيسي، وليس مجرد شريك تدريب. |
| `finder-2885` MIPDaL | قائمة الجامعات الست الرسمية تتضمن Exeter وQueen Mary University of London إلى جانب شركاء ألمانيا وإستونيا وإسبانيا وفرنسا. [شركاء البرنامج](https://mipdal.eu/partner-unis/) | إضافة `GB` إلى البلدان؛ وإبقاء الجامعتين البريطانيتين ضمن المضيفين. |
| `finder-2903` GREENANO | مخطط التنقل يذكر فرنسا ثم إيطاليا وسلوفينيا، ويؤكد شراكة Jožef Stefan. [التنقل](https://www.greenanomaster.eu/overview-and-mobility-scheme) | إضافة `SI` إلى البلدان. |
| `finder-2910` EMAI | صفحة البرنامج الرسمية تسرد الجامعات الأربع: UPF، Sapienza، Radboud، وجامعة ليوبليانا في سلوفينيا. [عن البرنامج](https://www.upf.edu/web/emai/about-this-master) | إضافة `SI` وتثبيت اسم ليوبليانا في قائمة المضيفين. |
| `finder-5001` CCD-STeDe | شبكة البرنامج تشمل جامعة في الإكوادور وجامعة Joseph Ki-Zerbo في بوركينا فاسو، إضافة إلى إيطاليا والبرتغال وجنوب أفريقيا. [البرنامج والشركاء](https://ccd-stede.eu/) | إضافة `EC` و`BF`. المسار الفعلي يختلف بحسب تنقل الطالب، فلا تختزل الشبكة إلى حرم واحد. |
| `finder-4925` PARC | الزمالة تموّل بحثًا ميدانيًا في فلسطين أو الأردن أو مصر أو لبنان؛ PARC جهة راعية وليست جامعة الدراسة. [دعوة PARC](https://www.parc-us-pal.org/fellowships-for-palestinians/) | إضافة `LB` إلى نطاق البحث إذا كانت خريطة البلدان تعني مواقع النشاط. لا تسجّل PARC كمضيف جامعي. |
| `finder-5409` Rutgers GUS | صفحة القبول تسمي البرنامج صراحةً ضمن Rutgers SAS–Newark. [التقديم إلى GUS](https://sasn.rutgers.edu/gus-applying-gus) | إضافة `US`، واعتماد Newark كمدينة البرنامج عند السماح بموقع حرم يدوي؛ لا تستخدم موقع Rutgers الرئيسي في New Brunswick. |
| `scholarpal-1d075bd8213e46ad0655825b` Griffith | صفحة المنح الدولية تخص Griffith University في أستراليا، بينما للمؤسسة عدة أحرم في جنوب شرق كوينزلاند ولا يحدد سجل المنحة حرمًا بعينه. [المنح الدولية](https://www.griffith.edu.au/international/scholarships-finance) · [الأحرم](https://www.griffith.edu.au/about-griffith/campuses-facilities) | تصحيح بلد الوجهة من `US` إلى `AU`، وعدم تعيين مدينة أو حرم قبل تحديد البرنامج المقصود. |

## الموقع معروف، لكن يحتاج استثناء حرم أو اسمًا بديلًا مُراجعًا

- **`finder-2164` NIAS Safe Haven:** الزمالة حضورية في أمستردام؛ المدينة مؤكدة من [صفحة الزمالة](https://nias.knaw.nl/fellowships/safe-haven-fellowship-for-scholars-at-risk) وصفحات NIAS الرسمية. التعارض المتبقي هو نقطة الإحداثيات/قاعدة مطابقة ROR، لا هوية المدينة. يمكن إغلاقه باستثناء مدينة موثق إذا كانت الخريطة تدعم ذلك.
- **`finder-4756` DAAD Heilbronn AI:** دعوة البرنامج تسمي مؤسسات تعمل في موقع هايلبرون، منها TUM Campus Heilbronn وDHBW Heilbronn؛ [وثيقة البرنامج](https://cs.cit.tum.de/fileadmin/w00cfj/seai/_my_direct_uploads/DAAD_Heilbronn_AI_Fellowships.pdf). اسم **Fraunhofer HNFIZ** لا يطابق بوضوح مؤسسة مستقلة قابلة للمطابقة؛ لا تنشئ له سجل ROR بالتخمين. يمكن تثبيت المدينة للمؤسسات التي تملك حرمًا موثقًا هناك، مع استثناء موقع يدوي.
- **`finder-2948` FUSION-EP / INSTN:** صفحة الاتحاد تسمي INSTN شريكًا فرنسيًا، وصفحة INSTN الرسمية تعرض وحدات تعليم في Saclay وCadarache وMarcoule وCherbourg وGrenoble. [اتحاد FUSION-EP](https://em-master-fusion.org/index.php/consortium) · [مواقع INSTN](https://instn.cea.fr/qui-sommes-nous/contacts/) | يمكن إزالة التباس هوية البلد إلى فرنسا، لكن لا تختَر Saclay أو غيره كموقع وحيد من دون مسار الطالب/الحرم المشارك.
- **`finder-5822` VIVES Hotel Management:** الموقع المحدد هو VIVES Campus Bruges، لا مقر VIVES العام. [البرنامج والموقع](https://www.vives.be/en/commercial-sciences-business-management/bachelor-hotel-management-hospitality-management-bruges) | المدينة Bruges، بلجيكا؛ يحتاج اسم حرم مُراجعًا.
- **`finder-5823` Thomas More Applied Computer Science:** خريطة/دليل المؤسسة يضع البرنامج في حرم Geel. [دليل الحرم الرسمي](https://thomasmore.be/en/media/13295#page=5) | المدينة Geel، بلجيكا؛ يحتاج استثناء حرم بدل إحداثيات المؤسسة الأم إن اختلفت.
- **`iefa-3313` و`iefa-3657` IED:** السجلان يشيران إلى IED Barcelona نفسها. موقع المدرسة الرسمي يذكر عنوان الحرم في برشلونة. [التواصل والعنوان](https://barcelona.lcieducation.com/en/contact-us) | دمج الاسمَين كاسمين بديلين مُراجعين، والمدينة Barcelona، إسبانيا.
- **`iefa-3717` LCI Barcelona:** اسم المدرسة والعنوان الرسمي يحددان حرم برشلونة. [LCI Barcelona](https://barcelona.lcieducation.com/en/contact-us) | المدينة Barcelona، إسبانيا؛ يحتاج اسمًا بديلًا مُراجعًا إن لم يوجد كيان مطابق في ROR.
- **`iefa-3659` PROLAW:** تقويم البرنامج الرسمي يجعل مقر الدراسة الحضورية في فصل الربيع في مركز Loyola بروما، والدراسة في فصل الخريف عبر الإنترنت. [التقويم الأكاديمي](https://www.luc.edu/law/academics/centersinstitutesandprograms/ruleoflawfordevelopmentprogram/academics/academiccalendar/) | البلد إيطاليا والمدينة Rome للفصل الحضوري، مع حفظ نمط الدراسة المختلط.
- **`iefa-3660` Loyola Chicago School of Law:** كلية القانون في Philip H. Corboy Law Center في شيكاغو، ضمن Water Tower Campus. [موقع الكلية](https://www.luc.edu/law/currentstudents/registrar/recordsandforms/) · [خريطة الحرم](https://www.luc.edu/media/lucedu/pdfs-campusmaps/2024-wtc-8.5x11.pdf) | Chicago، الولايات المتحدة؛ ربطها بالحرم الصحيح بدل مقر الجامعة العام.
- **`iefa-3702` Luiss Space Executive Masters:** إعلان المنحة التاريخي يحدد Amsterdam Hub، والموقع الرسمي يؤكد عنوان المركز. [إعلان البرامج](https://businessschool.luiss.it/en/news-en/two-new-space-executive-masters-degrees-in-amsterdam/) · [Amsterdam Hub](https://businessschool.luiss.it/en/sede-amsterdam/) | مكان البرنامج المعلن أمستردام، لكن الإعلان يعود إلى 2023؛ راجع صلاحية المنحة قبل عرضها كفرصة نشطة.
- **`iefa-3712` ZNRF University of Management Sciences:** الجامعة نفسها مؤكدة من موقعها الرسمي، وعنوانها في Middle Badda، Dhaka. [الموقع الرسمي](https://zums.edu.bd/) | البلد Bangladesh والمدينة Dhaka. التعارض المتبقي هو غياب الاسم/المعرّف المطابق في بيانات المؤسسة؛ استخدم اسمًا بديلًا مُراجعًا أو استثناءً يدويًا، لا اسم مؤسسة مشابهة.
- **Cyprus International University (`finder-5976`):** الجامعة تحدد موقعها في Haspolat، Nicosia، North Cyprus. [موقع الجامعة وعنوانها](https://ciu.edu.tr/university-hackathon/location) | الموقع المادي واضح، لكن سجل المنحة يسجل `TR`، بينما تسمية الجامعة نفسها هي North Cyprus. لا تحوّل ذلك تلقائيًا إلى رمز دولة آخر قبل اعتماد قاعدة المشروع للتعامل مع رموز البلدان في هذه المنطقة؛ احتفظ بالتسمية الأصلية إلى حين القرار.

## لا يوجد مضيف جامعي واحد ينبغي وضعه على الخريطة

- **`finder-3635` George Washington Presidential Library:** الزمالة البحثية في مكتبة جورج واشنطن بماونت فيرنون، فرجينيا، على بُعد نحو 15 ميلًا من واشنطن العاصمة؛ ليست في George Washington University. [الزمالة الرسمية](https://www.mountvernon.org/library/fellowships/fellows-program) سجّلها كجهة بحثية غير جامعية/موقع Mount Vernon إذا كان النموذج يسمح.
- **`finder-4237` LawAI US Summer Fellowship:** موضع البرنامج المعتاد واشنطن العاصمة مع احتمال العمل عن بعد بحسب المسار/الحالة. [الزمالة الأمريكية](https://law-ai.org/summer-fellowship-us/) الجهة ليست جامعة؛ لا تُنشئ مضيفًا جامعيًا.
- **`finder-933` Unicaf Scholarship Programme:** الصفحة العامة تغطي الدراسة عبر الإنترنت وجامعات شريكة وخيارات حضور تختلف بحسب البرنامج. [الأسئلة الشائعة](https://www.unicaf.org/discover/support/faqs/) لا تعيّن جامعة أو حرمًا من دون تحديد البرنامج والجامعة التي اختارها الطالب.
- **`iefa-3552` Lite Regal Medical Internship:** الجهة ترتب تدريبًا أو مرافقة مع مستشفى/عيادة وطبيب في لندن؛ الشريك السريري يختلف ولا تعلنه صفحة المنتج كجامعة ثابتة. [البرنامج](https://www.literegal.co.uk/product/medical-internship/) سجّل لندن ونوع المضيف السريري فقط إن كان النموذج يدعم ذلك.
- **`iefa-3708` و`iefa-3709` Lite Regal summer courses:** الدورات تستخدم مرافق كليات/جامعات في لندن أو كامبريدج، لكن Lite Regal يصرح بأنه لا يرتبط رسميًا بجامعتي Cambridge أو London وأن الكليات المتعاقد معها قد تختلف. [بيان الجهة](https://www.literegal.co.uk/contact/) | احتفظ بمدن البرنامج؛ لا تُسنِد جامعة كامبريدج أو جامعة لندن كمضيف دائم.
- **`iefa-3673` Building Biology Institute:** المنحة المذكورة لتدريب SYB، والدورة متاحة عبر الإنترنت بالكامل. [صفحة المنحة الرسمية](https://buildingbiologyinstitute.org/free-articles/the-dr-martin-blank-syb-scholarship/) لا تربطها بموقع المكتب أو بمضيف جامعي.
- **`iefa-3738` Global Centre for Advanced Studies:** التعليم غالبًا عبر ندوات حية على الإنترنت؛ جدول 2026–2027 يذكر أن بعض أنشطة مايو والتخرج حضورية في فلورنسا. [الأسئلة الشائعة](https://gcas.ie/faqs/) · [الجدول الحالي](https://gcas.ie/course-schedule/) صنّفها عبر الإنترنت/إقامة قصيرة مرتبطة بالسنة، ولا تعيّن مدينة دائمة.
- **`finder-4925` PARC field research:** هذا نشاط بحث ميداني موزع على أكثر من بلد (انظر التصحيح أعلاه)، وليس تسجيلًا في جامعة مضيفة.

## سجلات تبقى معلّقة إلى أن يُحسم المصدر أو مسار البرنامج

- **`iefa-3720` LUISS Fashion/Food/Business:** وجود Amsterdam Hub مؤكد، لكن عنوان الفرصة لا يحدد اسم البرنامج الدقيق أو إن كان المسار في أمستردام أو ميلانو أو متعدد المراكز. قائمة البرامج الرسمية تعرض مسارات موزعة بين أكثر من مركز. [البرامج حسب الموقع](https://businessschool.luiss.it/en/programs/master/?location%5B%5D=amsterdam&search=) يلزم تحديد البرنامج قبل تعيين المدينة.
- **`scholarpal-22b11a29ca8639c211d245ec` University of Hertfordshire:** صفحة الجامعة تثبت وجود منح دولية في المملكة المتحدة، لكن عنوان سجل ScholarPal يجمع عبارات ومزايا متعددة، والبلد المخزن هو الولايات المتحدة. [صفحة منح Hertfordshire](https://www.herts.ac.uk/international/scholarships-and-fees) لا تثبت أن كل هذا العنوان يشير إلى فرصة واحدة؛ أصلح هوية السجل/مصدره أولًا، ثم يمكن تقرير `GB` بثقة.
- **`finder-2948` INSTN:** ثبتت فرنسا كبلد الشريك، لكن الموقع الفعلي يتوقف على الوحدة/مسار الطالب؛ انظر قسم الموقع المعروف.
- **`finder-5976` CIU:** المدينة مؤكدة، لكن معيار الرمز الجغرافي يحتاج قرارًا على مستوى المشروع؛ انظر أعلاه.

## ما نُفذ وما بقي معلّقًا

- أضيفت تصحيحات البلدان المؤكدة إلى `data/curation.json` بحراس تطابق دقيقة، ومنها الدول الأوروبية المضيفة، ولبنان في نطاق PARC، والولايات المتحدة في Rutgers وGW، وأستراليا في Griffith.
- أضيفت أدلة المواقع إلى `data/institution-locations.json` لـVIVES Bruges وThomas More Geel وIED/LCI Barcelona وLoyola Chicago وPROLAW Rome وZNRF Dhaka وغيرها. تبقى إحداثيات المدن مشروطة بتطابق ROR والمدينة؛ لم تُخترع نقاط لمواقع لا يثبتها سجل ROR الحالي، ومنها NIAS وTUM/DHBW وRutgers Newark.
- مُثلت الحالات التي لا ينبغي وضعها كنقطة جامعة واحدة بأنواع قرارات مراجعة صريحة، مثل البحث الميداني، والمنح غير الجامعية، والتدريب السريري المتغير، والدراسة الإلكترونية أو ذات الإقامة القصيرة.
- ما زالت CIU وLUISS `iefa-3720` وHertfordshire وFUSION-EP معلقة. لم تُغيّر قاعدة البلد للمناطق المتنازع عليها، ولم يُحسم تضارب أو نقص هوية البرنامج.


## تحديث معاينة location-proposal — 6 ديسمبر 2026

- بحثت 14 إشارة `cache_miss` ضمن 13 سجلًا، باستخدام 12 عبارة ROR فريدة. استُخدم 27 من 30 طلب API محسوبًا. النتائج في [تقرير ROR](../.runtime/location-proposal-2026-12-06/ror-search-results.json)، وملف الإدخال المؤقت في [cache-miss-records.json](../.runtime/location-proposal-2026-12-06/cache-miss-records.json).
- اجتاز `finder-5823` وحده شروط الهوية والمدينة والدليل: Thomas More University of Applied Sciences، ROR `04e7kpf57`، في Geel. دليل البرنامج الرسمي يضع Bachelor of Applied Computer Science في Geel, Campus Geel؛ أضيفت نقطة مدينة واحدة بحارس تطابق provider وtitle إلى `data/institution-locations.json`.
- لم تُضف نقطة لـVIVES (Kortrijk في ROR مقابل Bruges في البرنامج)، أو Madeira (المصدر لا يحدد مدينة/مسارًا)، أو Loyola PROLAW/Coverdell (الدراسة تجمع الإنترنت وRome، لا Chicago)، أو Griffith (لا حرم رئيسي محدد). لم يظهر اسم ROR مطابق لـGerman university وCGIAR++ Center وIED وLuiss Business School وLCI Barcelona وAFRP وAMIDEAST Hope Fund. ظلت هذه الحالات بلا نقطة مدينة.
- أُعيد تشغيل معاينة `cache-only` على `data/sample.jsonl` بلا طلبات API. تغيرت الأسباب الأربعة المطلوبة كما يلي: `cache_miss` من 14 إلى 9، `no_exact_ror_name_or_reviewed_alias` بقي 25، `no_compatible_city_coordinates` بقي 3، و`ambiguous_ror_identity` بقي 1. ارتفعت `programme_campus_requires_review` من 1 إلى 3. زادت مواضع المؤسسات 7 (من 355 إلى 362)، منها نقطة Geel لهذا البحث؛ وتقرير المعاينة ما زال `incomplete: true` مع أسباب أخرى معلقة. [تقرير المعاينة](../.runtime/location-proposal-2026-12-06/preview-after/report.json).
- بصمة `data/sample.jsonl` لم تتغير (`30bb7832677c737e7ab1abced34117477a2d90b042c7d65254efbae5fb56d058`). لم تُحدّث قاعدة البيانات الحية ولم تُستورد اللقطة أو تُنشر تغييرات. نجحت مجموعتا `CollectorsSuite` و`EnrichmentSuite` بعد تحديث جامع Amideast: 39 اختبارًا بلا إخفاق. انتهى أمر المعاينة برمز غير صفري لأن التقرير بقي غير مكتمل؛ وقد كُتب التقرير بنجاح.
