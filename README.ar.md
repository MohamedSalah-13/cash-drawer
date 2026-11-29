<div dir="rtl">

# درج الكاشير - Cash Drawer

برنامج ويندوز صغير بجانب الساعة يفتح درج الكاشير من أي برنامج حسابات أو نقطة بيع، بطباعة إيصال أو بدونها.

![Java](https://img.shields.io/badge/Java-21-ED8B00?logo=openjdk&logoColor=white)
![Maven](https://img.shields.io/badge/Maven-3.9-C71A36?logo=apachemaven&logoColor=white)
![JNA](https://img.shields.io/badge/JNA-5.17-4B5563)
![jSerialComm](https://img.shields.io/badge/jSerialComm-2.11-4B5563)
![Windows](https://img.shields.io/badge/Windows-10%2B-0078D6)
![License](https://img.shields.io/badge/License-MIT-green)

[English](README.md) | **العربية**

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
- رقم سري اختياري يُطلب قبل الفتح اليدوي وقبل الإعدادات. المحاولة الخاطئة تُكتب في السجل.

## التقنيات

- Java 21، مع Swing وأيقونة النظام في AWT
- [JNA](https://github.com/java-native-access/jna) 5.17 لطابور الطباعة في ويندوز وللاختصار العام
- [jSerialComm](https://github.com/Fazecast/jSerialComm) 2.11 لمنافذ COM
- `jdk.httpserver` من JDK نفسها لعنوان HTTP المحلي
- JUnit 5 و Maven، و `jpackage` و Inno Setup 6 لملف التثبيت

وحدتان:

- `core` - المكتبة: أمر الفتح (`DrawerKick`) والطرق الثلاث (`SpoolerConnection`, `NetworkConnection`,
  `SerialConnection`). بلا نوافذ ولا ملف إعدادات، فتُستعمل من أي برنامج Java.
- `app` - برنامج الخلفية وسطر الأوامر والإعدادات والسجل.

## البدء

تحتاج ويندوز 10 أو أحدث، و JDK 21 أو أحدث، و Maven.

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

ملف التثبيت غير موقَّع رقميًا بعد، فسيحذّر منه Windows SmartScreen.

### استخدام المكتبة من Java

`core` غير منشورة في مستودع Maven بعد. نفّذ `mvn install` ثم أضف
`com.hamza.cashdrawer:cash-drawer-core:0.1.0-SNAPSHOT`:

<div dir="ltr">

```java
// A drawer on the Windows printer "XP-80C": pin 2, a 50 ms pulse.
new DrawerConfig(DrawerConfig.Type.PRINTER, "XP-80C", "", 0, "", 0, DrawerKick.standard()).open();
```

</div>

الدرج الذي لا يفتح يرمي `DrawerException`، و `reason()` فيها تقول السبب.

## الإعدادات

الإعدادات والسجل في `%APPDATA%\CashDrawer`، ولا يمسها تحديث ولا إزالة.

### الرقم السري

من الإعدادات: «الرقم السري للفتح اليدوي». عند تعيينه يُطلب قبل الفتح من القائمة أو الأيقونة أو الاختصار، وقبل فتح
الإعدادات. الفتح مع الطباعة وأمر `open` لا يطلبانه: الأول بيع، والثاني برنامج آخر. يُحفظ مجزأً (PBKDF2) لا نصًا.

هو ردع لا قفل: من يملك حساب ويندوز يستطيع حذفه من ملف الإعدادات
([#2](https://github.com/MohamedSalah-13/cash-drawer/issues/2)).

### عنوان HTTP لبرامج الويب

من الإعدادات: «استقبل أوامر الفتح من برامج الويب»، ثم «انسخ العنوان» والصقه في برنامج الويب. يعمل ما دامت الأيقونة
بجانب الساعة تعمل.

| الطلب | الرد |
|---|---|
| `GET` أو `POST /open?token=...` | `200 {"opened":true}`، أو `502 {"opened":false,"error":"PRINTER_REFUSED"}` |
| `GET /status` | `200 {"running":true}` - بلا رمز، ليعرف برنامج الويب أن البرنامج يعمل |

الرمز يُقبل أيضًا في الترويسة `X-Drawer-Token`. الرمز الخاطئ يُرد عليه بـ `403 TOKEN`.

<div dir="ltr">

```js
const r = await fetch("http://127.0.0.1:17354/open?token=...", { method: "POST" });
const { opened, error } = await r.json();
```

</div>

يستمع على `127.0.0.1` فقط، ويرفض أي طلب ترويسة `Host` فيه ليست هذا الجهاز، ولا يفتح شيئًا بلا الرمز. «رمز جديد»
يوقف العنوان القديم.

## خارطة الطريق

العمل المفتوح في [الـ issues](https://github.com/MohamedSalah-13/cash-drawer/issues)، ومراجعة كاملة للكود في
[docs/REVIEW.md](docs/REVIEW.md). الأول في الترتيب:

- التجربة على عتاد حقيقي ([#5](https://github.com/MohamedSalah-13/cash-drawer/issues/5)).
- الانتباه للطابعة المطفأة، بدل تسجيل فتح لم يحدث ([#18](https://github.com/MohamedSalah-13/cash-drawer/issues/18)).
- مراقب طباعة يتعافى وحده ([#19](https://github.com/MohamedSalah-13/cash-drawer/issues/19)).
- بناء واختبار آلي (CI) ([#4](https://github.com/MohamedSalah-13/cash-drawer/issues/4)).

## الترخيص

[MIT](LICENSE).

</div>
