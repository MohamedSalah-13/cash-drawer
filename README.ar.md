<div dir="rtl">

# درج الكاشير - Cash Drawer

برنامج ويندوز صغير بجانب الساعة يفتح درج الكاشير من أي برنامج حسابات أو نقطة بيع، بطباعة إيصال أو بدونها.

![Java](https://img.shields.io/badge/Java-25-ED8B00?logo=openjdk&logoColor=white)
![JavaFX](https://img.shields.io/badge/JavaFX-27-2E7DAF?logo=openjdk&logoColor=white)
![AtlantaFX](https://img.shields.io/badge/AtlantaFX-3.0-0969DA)
![Maven](https://img.shields.io/badge/Maven-3.9-C71A36?logo=apachemaven&logoColor=white)
![Windows](https://img.shields.io/badge/Windows-10%2B-0078D6)
![License](https://img.shields.io/badge/License-MIT-green)

[English](README.md) | **العربية**

<img src="docs/screenshots/ar/01-settings.png" alt="نافذة الإعدادات" width="800">

> **الحالة: تجريبي.** الاختبارات الآلية ناجحة، لكن البرنامج لم يُجرَّب بعد على طابعة إيصالات أو درج حقيقي
> ([#5](https://github.com/MohamedSalah-13/cash-drawer/issues/5)). جرّبه على أجهزتك قبل الاعتماد عليه، وأخبرنا بما
> تجد.

## عن المشروع

كثير من برامج الحسابات ونقاط البيع لا تفتح درج الكاشير، أو تفتحه بخيار في تعريف الطابعة غير موجود في التعريف.
«درج الكاشير» يجلس بجانب الساعة ويفتح الدرج بدلًا منها: يرسل أمر النبضة القياسي في ESC/POS (`ESC p`) إلى الطابعة
مباشرة، من تحت التعريف.

هو لأصحاب المحلات والفنيين الذين يجهّزون نقاط البيع، وللمطوّرين الذين يريدون الشيء نفسه من برنامج Java أو برنامج
ويب. النوافذ بالعربية، وسطر الأوامر بالإنجليزية.

## الميزات

**ثلاث طرق للتوصيل**

| الطريقة | متى |
|---|---|
| طابعة مثبتة على ويندوز | الدرج موصول بمنفذ RJ11 في طابعة الإيصالات. الأمر يُكتب في طابور الطابعة خامًا، فلا يحتاج خيار «درج» في التعريف. |
| طابعة شبكة | الأمر يُرسل إلى IP الطابعة على المنفذ 9100. |
| منفذ COM | درج USB أو قطعة Trigger، بلا طابعة. |

**خمس طرق للفتح**

- **اختصار لوحة مفاتيح عام** (الافتراضي `CTRL+F12`) يعمل من أي نافذة.
- **سطر الأوامر**: `cash-drawer open`، لأي برنامج يشغّل أمرًا بعد حفظ البيع.
- **قائمة الأيقونة** بجانب الساعة، أو نقرة مزدوجة عليها.
- **مع كل طباعة** (اختياري): يُراقَب طابور طابعة الإيصالات، وكل مهمة يضيفها أي برنامج تفتح الدرج. مهمة الدرج نفسه
  تُعرف باسمها فلا تفتحه مرة ثانية، والمهام المتتالية خلال ثانيتين تُعد إيصالًا واحدًا.
- **عنوان HTTP محلي**، لنقطة بيع تعمل في المتصفح.

**الرقابة**

- كل فتح يُكتب في سجل CSV يُفتح في Excel: الوقت، السبب، مستخدم ويندوز، والنتيجة.
  «سجل الفتح» في قائمة الأيقونة يفتح نسخة تُصنع لحظتها، فلا يمسك Excel السجل نفسه أبدًا. والفتح الذي يحدث والسجل مفتوح في
  Excel ينتظر بجانبه، ويُكتب بترتيبه حين يتركه Excel.
- رقم سري اختياري يُطلب قبل الفتح اليدوي وقبل الإعدادات. المحاولة الخاطئة تُكتب في السجل.

**التحديثات**

- النسخة المثبتة تبحث عن إصدار جديد على GitHub بعد تشغيلها بقليل ثم كل ست ساعات، وتعرض تنزيله وتثبيته. «ابحث عن
  تحديث» في قائمة الأيقونة وفي الإعدادات.

## الجديد

### 0.2.1

- **مجلد البيانات محمي ممن أنشأه أولًا:** في 0.2.0 كان كاشير أنشأ `%ProgramData%\CashDrawer` قبل التثبيت، أو وضع رابطًا
  هناك، يستطيع تغيير الإعدادات أو السجل بعده. ملف التثبيت يستبدل مجلدًا كهذا، والتحديث يصلح ما تركه 0.2.0.
- **إعدادات 0.1.0 تنتقل** حين يكون المدير الذي يثبّت غير من كان يستخدم البرنامج.
- **ملف التثبيت يقولها** حين لا تكتمل حماية المجلد أو يتعذّر نقل إعدادات سابقة، حتى في التحديث من داخل البرنامج.

### 0.2.0

- **الطابعة المطفأة:** الفتح عبر طابعة لا يُحسب إلا بعد أن تأخذ الطابعة الأمر. الطابعة المطفأة أو التي بلا ورق أو
  المتوقفة يُبلَّغ عنها، ويُلغى الأمر من طابورها حتى لا يفتح الدرج وحده لاحقًا.
- **الكاشير لا يغيّر الإعدادات ولا السجل:** بحساب ويندوز عادي يقرأ الكاشير الإعدادات ويضيف إلى السجل فقط، وحفظ
  الإعدادات يطلب من ويندوز مدير الجهاز.
- **مجلد واحد للجهاز كله:** الإعدادات والسجل انتقلا إلى `%ProgramData%\CashDrawer`، فيشترك فيهما كل مستخدمي ويندوز على
  الكاشير.
- **لا يضيع شيء والسجل مفتوح في Excel:** الفتح الذي يحدث أثناءها ينتظر ويُكتب بترتيبه، و«سجل الفتح» يفتح نسخة.
- **مراقبة الطباعة تتعافى وحدها**، وأيقونة الساعة تُظهر متى توقفت هي أو الاختصار أو عنوان الويب.
- أصغر من ذلك: أمر منفذ COM لم يعد يُقطع، والإعدادات تُحفظ في خطوة واحدة، والاختصار لم يعد يوقظ المعالج كل 40 مللي
  ثانية، و `CashDrawerCli open` أسرع بنحو 100 مللي ثانية، وملف التثبيت يحمل Java ثابتة (Eclipse Adoptium 25.0.5).

### 0.1.0

- أول إصدار: نوافذ JavaFX بثيم AtlantaFX وأيقونات Material Design، والتحديث من GitHub Releases، والأيقونة بمكتبة
  app-icons، ومفتوح المصدر برخصة MIT.

## صور

| | |
|---|---|
| <img src="docs/screenshots/ar/02-settings-network.png" alt="الإعدادات لطابعة شبكة" width="400"> | <img src="docs/screenshots/ar/03-secret-number.png" alt="طلب الرقم السري" width="220"> |
| درج على طابعة شبكة | الرقم السري قبل الفتح اليدوي |

## التقنيات

- Java 25 و JavaFX 27 للنوافذ، مع أيقونة النظام في AWT (لا أيقونة نظام في JavaFX)
- [AtlantaFX](https://github.com/mkpaz/atlantafx) 3.0 للثيم، و [Ikonli](https://github.com/kordamp/ikonli) 12.4
  بأيقونات Material Design 2
- [desktop-updater](https://github.com/MohamedSalah-13/desktop-updater) للتحديثات، و
  [app-icons](https://github.com/MohamedSalah-13/app-icons) لملفات الأيقونة
- [JNA](https://github.com/java-native-access/jna) 5.17 لطابور الطباعة في ويندوز وللاختصار العام
- [jSerialComm](https://github.com/Fazecast/jSerialComm) 2.11 لمنافذ COM
- `jdk.httpserver` من JDK نفسها لعنوان HTTP المحلي
- JUnit 5 و Maven، و `jpackage` و Inno Setup 6 لملف التثبيت

وحدتان:

- `core` - المكتبة: أمر الفتح (`DrawerKick`) والطرق الثلاث (`SpoolerConnection`, `NetworkConnection`,
  `SerialConnection`). بلا نوافذ ولا ملف إعدادات، فتُستعمل من أي برنامج Java.
- `app` - برنامج الخلفية وسطر الأوامر والإعدادات والسجل.

## البدء

تحتاج ويندوز 10 أو أحدث، و JDK 25 أو أحدث، و Maven. مكتبتا desktop-updater و app-icons تأتيان من
[JitPack](https://jitpack.io)، فأول بناء يحتاج الإنترنت.

<div dir="ltr">

```
mvn clean package
java -jar app/target/cash-drawer.jar            # the tray icon beside the clock
java -jar app/target/cash-drawer.jar open       # open the drawer now
java -jar app/target/cash-drawer.jar printers   # list this computer's printers
java -jar app/target/cash-drawer.jar ports      # list its COM ports
java -jar app/target/cash-drawer.jar watch      # show each job added to the watched printer, opening nothing
java -jar app/target/cash-drawer.jar where      # print the folder holding the settings and the log
```

</div>

رمز الخروج: 0 فُتح، 1 فشل، 2 أمر غير معروف.

عند أول تشغيل تُفتح نافذة الإعدادات: اختر طريقة التوصيل، اضغط «جرّب الفتح»، ثم احفظ.

### ملف التثبيت

<div dir="ltr">

```
packaging\build-installer.ps1
```

</div>

يبني الـ jar، ثم برنامجًا يحمل Java خاصته (`jpackage`)، ثم `packaging\out\CashDrawer-Setup-x.y.z.exe` (يلزم تثبيت
Inno Setup 6). جهاز العميل لا يحتاج Java. يُثبَّت في `Program Files\CashDrawer`، ويمكن تشغيله مع بدء ويندوز، وفيه:

- `CashDrawer.exe` - الأيقونة بجانب الساعة.
- `CashDrawerCli.exe open` - لبرامج الحسابات التي تشغّل أمرًا بعد الحفظ.

ملف التثبيت غير موقَّع رقميًا بعد، فسيحذّر منه Windows SmartScreen. وهو يثبّت البرنامج للجهاز كله، فتثبيت أي تحديث
يطلب صلاحية المدير.

### نشر إصدار

تُعرض على النسخ المثبتة أحدث نسخة على GitHub Releases فيها ملف `CashDrawer-Setup-<version>.exe`. سكربت النشر يبني ملف
التثبيت وينشره بهذا الاسم، ويحتاج نسخة من [desktop-updater](https://github.com/MohamedSalah-13/desktop-updater) بجانب
هذا المستودع.

<div dir="ltr">

```
packaging\release.ps1 -DryRun       # builds and names the installer, publishes nothing
packaging\release.ps1 -CreateTag    # tags v<version> and publishes
packaging\release.ps1 -VerifyOnly   # which release an installed copy is offered now, and why
```

</div>

ما يراه العميل تحت «ما الجديد» هو `docs\release-notes\v<version>.md`.

### الصور

صور هذا الملف تُؤخذ من إعدادات وطابعات مصطنعة، لا من الجهاز الذي تُؤخذ عليه:

<div dir="ltr">

```
mvn package
java -cp "app/target/cash-drawer.jar;app/target/test-classes" com.hamza.cashdrawer.app.Screenshots docs/screenshots/ar
```

</div>

### الأيقونة

الأيقونة مرسومة بالكود (`AppIcon`). بعد تعديل الرسم اكتب صور النوافذ من جديد؛ أحد الاختبارات يفشل حتى تطابقه:

<div dir="ltr">

```
java -cp app/target/cash-drawer.jar com.hamza.cashdrawer.app.AppIcon --window app
```

</div>

### استخدام المكتبة من Java

`core` غير منشورة في مستودع Maven بعد. نفّذ `mvn install` ثم أضف
`com.hamza.cashdrawer:cash-drawer-core:0.2.1`:

<div dir="ltr">

```java
// A drawer on the Windows printer "XP-80C": pin 2, a 50 ms pulse.
new DrawerConfig(DrawerConfig.Type.PRINTER, "XP-80C", "", 0, "", 0, DrawerKick.standard()).open();
```

</div>

الدرج الذي لا يفتح يرمي `DrawerException`، و `reason()` فيها تقول السبب.

## الإعدادات

الإعدادات والسجل في `%ProgramData%\CashDrawer`: مجلد واحد للجهاز كله، فكل مستخدمي ويندوز على الكاشير يشتركون في درج
واحد وإعدادات واحدة وسجل واحد. لا يمسه تحديث ولا إزالة. الإصدار 0.1.0 كان يحفظها في `%APPDATA%\CashDrawer` لكل مستخدم،
وملف التثبيت ينسخ ملفات المستخدم الذي يثبّته. ومنذ 0.2.1، إن لم تكن له ملفات، ينسخ ملفات آخر من استخدم البرنامج.

ويندوز يسمح لأي مستخدم بإنشاء مجلد داخل `%ProgramData%`. المجلد الذي أنشأه هناك مسبقًا مستخدم غير المدير، أو الذي يستطيع
غير المدير الكتابة فيه، لا يستعمله ملف التثبيت: يغيّر اسمه إلى `CashDrawer.old-...` دون أن يُفقد منه شيء، وينسخ إعداداته
وسجله إلى المجلد الجديد. وإن كان برنامج يفتح ملفًا منه قال ملف التثبيت إن حماية المجلد لم تكتمل: أغلق ذلك البرنامج وأعد
تشغيل ملف التثبيت. وإن تعذّر نسخ إعدادات سابقة أو سجل سابق - ملف لا يمكن قراءته، أو رابط - قال ذلك أيضًا: راجع
الإعدادات والرقم السري قبل استعمال البرنامج. والتحديث من داخل البرنامج يعرض الرسالتين كذلك.

### الرقم السري

من الإعدادات: «الرقم السري للفتح اليدوي». عند تعيينه يُطلب قبل الفتح من القائمة أو الأيقونة أو الاختصار، وقبل فتح
الإعدادات. الفتح مع الطباعة وأمر `open` لا يطلبانه: الأول بيع، والثاني برنامج آخر. يُحفظ مجزأً (PBKDF2) لا نصًا.

ويحميه ملف التثبيت بصلاحيات ويندوز نفسها: الكاشير الذي يعمل بحساب ويندوز عادي يقرأ الإعدادات ولا يغيّرها، فالضغط على
«حفظ» يطلب من ويندوز مدير الجهاز، ويكتب البرنامج الإعدادات بصلاحيته. والكاشير نفسه يضيف أسطرًا إلى سجل الفتح ولا يستطيع
تعديله ولا تفريغه ولا حذفه. هذا يصح للحساب العادي فقط: الكاشير الذي يدخل بحساب مدير يغيّر كل شيء، فاجعل حساب الكاشير على
الجهاز حسابًا عاديًا. الفتح مع الطباعة وأمر `open` وعنوان HTTP ما زالت لا تطلب الرقم السري - فهي برامج أخرى - لكن كل
فتح يُكتب في السجل، والكاشير لا يستطيع تغييره.

### عنوان HTTP لبرامج الويب

من الإعدادات: «استقبل أوامر الفتح من برامج الويب»، ثم «انسخ العنوان» والصقه في برنامج الويب. يعمل ما دامت الأيقونة
بجانب الساعة تعمل.

| الطلب | الرد |
|---|---|
| `GET` أو `POST /open?token=...` | `200 {"opened":true}`، أو `502 {"opened":false,"error":"PRINTER_REFUSED"}` |
| `GET /status` | `200 {"running":true}` - بلا رمز، ليعرف برنامج الويب أن البرنامج يعمل |

الرمز يُقبل أيضًا في الترويسة `X-Drawer-Token`. الرمز الخاطئ يُرد عليه بـ `403 TOKEN`.

الفتح عبر طابعة مثبتة على ويندوز يُرد عليه بعد أن تأخذ الطابعة الأمر. الطابعة التي لا تأخذه - مطفأة، أو بلا ورق، أو
متوقفة - يُرد عليها خلال ست ثوانٍ بـ `502 {"opened":false,"error":"PRINTER_NOT_READY"}`، ويُلغى الأمر من طابور الطابعة
حتى لا يفتح الدرج وحده حين تعود.

<div dir="ltr">

```js
const r = await fetch("http://127.0.0.1:17354/open?token=...", { method: "POST" });
const { opened, error } = await r.json();
```

</div>

يستمع على `127.0.0.1` فقط، ويرفض أي طلب ترويسة `Host` فيه ليست هذا الجهاز، ولا يفتح شيئًا بلا الرمز. «رمز جديد»
يوقف العنوان القديم.

## خارطة الطريق

العمل المفتوح في [الـ issues](https://github.com/MohamedSalah-13/cash-drawer/issues)، وحالة المشروع في
[docs/STATUS.md](docs/STATUS.md). الأول في الترتيب:

- التجربة على طابعة ودرج حقيقيين ([#5](https://github.com/MohamedSalah-13/cash-drawer/issues/5)).
- رقم الفاتورة في سجل الفتح ([#23](https://github.com/MohamedSalah-13/cash-drawer/issues/23)).
- مراقبة إيصالات برنامج بعينه باسم المستند ([#12](https://github.com/MohamedSalah-13/cash-drawer/issues/12)).

## الترخيص

كود «درج الكاشير» نفسه برخصة [MIT](LICENSE). ويستخدم مكتبتي desktop-updater و app-icons، وهما ليستا مفتوحتي المصدر:
تُستخدمان هنا بإذن صاحبهما وتبقيان على شروطهما، فإعادة توزيعهما خارج «درج الكاشير» تحتاج هذا الإذن أيضًا. انظر
[NOTICE](NOTICE).

</div>
