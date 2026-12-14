# Cash Drawer

A small Windows tray program that opens a cash drawer from any point-of-sale or accounting program, with or without printing a receipt.

![Java](https://img.shields.io/badge/Java-25-ED8B00?logo=openjdk&logoColor=white)
![JavaFX](https://img.shields.io/badge/JavaFX-27-2E7DAF?logo=openjdk&logoColor=white)
![AtlantaFX](https://img.shields.io/badge/AtlantaFX-3.0-0969DA)
![Maven](https://img.shields.io/badge/Maven-3.9-C71A36?logo=apachemaven&logoColor=white)
![Windows](https://img.shields.io/badge/Windows-10%2B-0078D6)
![License](https://img.shields.io/badge/License-MIT-green)

**English** | [العربية](README.ar.md)

<img src="docs/screenshots/en/01-settings.png" alt="The settings window" width="640">

> **Status: experimental.** The automated tests pass, but the program has not yet been tried on a real receipt
> printer or drawer ([#5](https://github.com/MohamedSalah-13/cash-drawer/issues/5)). Try it on your own hardware
> before relying on it, and please report what you find.

## About

Many accounting and point-of-sale programs cannot open the cash drawer, or only open it through a printer driver
option that the driver does not have. Cash Drawer sits beside the clock and opens the drawer for them: it sends the
standard ESC/POS pulse command (`ESC p`) straight to the printer, under the driver.

It is for shop owners and the technicians who set up their tills, and for developers who want the same thing from
their own Java or web program. The windows are in Arabic or English, as the settings say; the command line is in
English.

## Features

**Three ways to reach the drawer**

| Way | When |
|---|---|
| A printer installed in Windows | The drawer is plugged into the receipt printer's RJ11 port. The command is written raw to the printer's queue, so the driver needs no "cash drawer" option. |
| A network printer | The command is sent to the printer's IP on port 9100. |
| A COM port | A USB drawer or a trigger box, with no printer: opened by the command's bytes, or by a pulse of the DTR or RTS line. |

The command is ESC/POS (`ESC p`), Star line mode (`BEL`, `SUB`), or the bytes a printer's manual names, in hex.

**Five ways to open it**

- **A global hotkey** (`CTRL+F12` by default) that works from any window.
- **The command line**: `cash-drawer open`, for any program that can run a command after it saves a sale.
- **The tray menu**, or a double-click on the icon.
- **With every print** (optional): the receipt printer's queue is watched, and each job any program adds opens the
  drawer. The drawer's own job is recognised by name and never opens it again, and jobs within two seconds of each
  other count as one receipt. Patterns such as `Receipt*; Invoice*` keep it to receipts; `watch` shows the names.
- **A local HTTP address**, for a point of sale that runs in the browser. Opened in a browser, its root is a page with
  code to copy and a button to try it.

**Oversight**

- Every opening is appended to a CSV log that opens in Excel: the time, the reason, the Windows user and the result.
  "سجل الفتح" in the tray menu opens a copy made at that moment, so Excel never holds the log itself; an opening made
  while someone has the log open in Excel waits beside it and is written in order once Excel lets go.
- Each line carries what it was for: the print's document name, the web program's `reason`, or the text after `open`.
- The day's report (tray menu, or `report`) counts openings with and without a sale, who opened by hand, and how many
  openings by the web address or the `open` command gave no invoice number. A limit of openings without a sale a day
  warns when it is passed; it counts openings by hand only, since the other ways are another program's.
- Each cashier may have a secret number of their own, and the log names whoever opened by hand.
- With a network printer or a COM port that answers (ESC/POS `DLE EOT`), the log says when the drawer was closed, and a
  warning is shown when it is left open.
- An optional secret number is asked before a manual opening and before the settings. A wrong attempt is logged.

**Updates**

- An installed copy looks for a new release on GitHub shortly after it starts and every six hours, and offers to
  download and install it. "Check for updates" is in the tray menu and the settings.

## What's New

### 0.3.0

- **The log says what each opening was for:** the print's document name, or the invoice number a program sends.
- **Receipts only:** patterns for document names choose which prints open the drawer.
- **The day's report,** and a warning when openings without a sale pass a limit.
- **A number for each cashier,** which opens the drawer and nothing else.
- **The drawer's state:** when it was closed, and a warning when it is left open.
- **Other commands:** Star line mode, custom bytes, and a pulse of a COM port's DTR or RTS line.
- **For whoever links a program:** a page at the local web address, and `diagnose` for a support report.
- **The windows in English.** The settings from before stay as they are, and in Arabic.
- None of it was tried on a real printer, drawer or trigger yet.

### 0.2.1

- **The data folder is safe from whoever made it first:** in 0.2.0, a cashier who had made `%ProgramData%\CashDrawer`
  before the install, or put a link there, could change the settings or the log afterwards. The installer replaces such
  a folder, and an update repairs what 0.2.0 left.
- **0.1.0's settings come over** when the administrator who installs is not the one who used the program.
- **Setup says it** when the folder could not be protected or earlier settings could not be carried over, in an update
  from inside the program too.

### 0.2.0

- **The printer that is off:** an opening through a printer counts only once the printer has taken the command. A
  printer that is off, out of paper or paused is reported, and the command is taken out of its queue so the drawer
  does not open later on its own.
- **The cashier cannot rewrite the settings or the log:** with a standard Windows account, the cashier reads the
  settings and adds to the log, nothing more; saving the settings asks Windows for an administrator.
- **One folder for the whole computer:** the settings and the log move to `%ProgramData%\CashDrawer`, so every
  Windows user of the till shares them.
- **Nothing lost while Excel has the log open:** openings made meanwhile wait and are written in order; the tray's
  "opening log" opens a copy.
- **The print watch recovers by itself** and the tray icon shows when it, the hotkey or the web address stopped.
- Smaller: the COM port command is no longer cut short, the settings are saved in one step, the hotkey no longer
  wakes the processor every 40 ms, `CashDrawerCli open` is about 100 ms faster, and the installer packs a fixed Java
  (Eclipse Adoptium 25.0.5).

### 0.1.0

- The first release: JavaFX windows with AtlantaFX and Material Design icons, updates from GitHub Releases, the icon
  written by app-icons, open source under the MIT License.

## Screenshots

| | |
|---|---|
| <img src="docs/screenshots/en/08-drawer-state.png" alt="Protection settings for a network printer" width="400"> | <img src="docs/screenshots/en/03-secret-number.png" alt="The secret number prompt" width="220"> |
| Protection, on a network printer | The secret number, asked before a manual opening |

## Tech Stack

- Java 25 and JavaFX 27 for the windows, with the AWT system tray (JavaFX has none)
- [AtlantaFX](https://github.com/mkpaz/atlantafx) 3.0 for the theme, [Ikonli](https://github.com/kordamp/ikonli)
  12.4 with Material Design 2 icons
- [desktop-updater](https://github.com/MohamedSalah-13/desktop-updater) for updates and
  [app-icons](https://github.com/MohamedSalah-13/app-icons) for the icon files
- [JNA](https://github.com/java-native-access/jna) 5.17 for the Windows spooler and the global hotkey
- [jSerialComm](https://github.com/Fazecast/jSerialComm) 2.11 for serial ports
- The JDK's own `jdk.httpserver` for the local HTTP address
- JUnit 5, Maven, `jpackage` and Inno Setup 6 for the installer

Two modules:

- `core` - the library: the drawer's command (`DrawerKick`) and the three connections (`SpoolerConnection`,
  `NetworkConnection`, `SerialConnection`). No windows and no settings file, so any Java program can use it.
- `app` - the tray program, the command line, the settings and the log.

## Getting Started

You need Windows 10 or later, a JDK 25 or later, and Maven. desktop-updater and app-icons come from
[JitPack](https://jitpack.io), so the first build needs the internet.

```
mvn clean package
java -jar app/target/cash-drawer.jar            # the tray icon beside the clock
java -jar app/target/cash-drawer.jar open       # open the drawer now
java -jar app/target/cash-drawer.jar printers   # list this computer's printers
java -jar app/target/cash-drawer.jar ports      # list its COM ports
java -jar app/target/cash-drawer.jar watch      # show each job added to the watched printer, opening nothing
java -jar app/target/cash-drawer.jar where      # print the folder holding the settings and the log
java -jar app/target/cash-drawer.jar report     # count today's openings, or another day's: report 2026-11-30
java -jar app/target/cash-drawer.jar diagnose   # a support report with no secret in it; diagnose report.txt writes a file
```

Exit code: 0 opened, 1 failed, 2 unknown command.

On first run the settings window opens: choose the connection, press "جرّب الفتح" (try it), then save.

### The installer

```
packaging\build-installer.ps1
```

This builds the jar, then a program that carries its own Java runtime (`jpackage`), then
`packaging\out\CashDrawer-Setup-x.y.z.exe` (Inno Setup 6 must be installed). The customer's computer needs no Java.
It installs to `Program Files\CashDrawer`, can start with Windows, and contains:

- `CashDrawer.exe` - the tray icon.
- `CashDrawerCli.exe open` - for accounting programs that run a command after saving. Give it the invoice's number -
  `CashDrawerCli open INV-1234` - and the log can be matched with the sales.

The installer is not code-signed yet, so Windows SmartScreen will warn about it. It installs for the whole computer,
so installing an update asks for an administrator.

### Publishing a release

Installed copies are offered the newest GitHub release that carries a `CashDrawer-Setup-<version>.exe`. The release
script builds the installer and publishes it under that name; it needs a clone of
[desktop-updater](https://github.com/MohamedSalah-13/desktop-updater) beside this repository.

```
packaging\release.ps1 -DryRun       # builds and names the installer, publishes nothing
packaging\release.ps1 -CreateTag    # tags v<version> and publishes
packaging\release.ps1 -VerifyOnly   # which release an installed copy is offered now, and why
```

What customers see as "What's new" is `docs\release-notes\v<version>.md`.

### Screenshots

The pictures in this README are taken from made-up settings, not from the computer they are taken on:

```
mvn package
java -cp "app/target/cash-drawer.jar;app/target/test-classes" com.hamza.cashdrawer.app.Screenshots docs/screenshots/ar
java -cp "app/target/cash-drawer.jar;app/target/test-classes" com.hamza.cashdrawer.app.Screenshots docs/screenshots/en en
```

### The icon

The icon is drawn in code (`AppIcon`). After changing the drawing, write the windows' PNGs again; a test fails until
they match:

```
java -cp app/target/cash-drawer.jar com.hamza.cashdrawer.app.AppIcon --window app
```

### Using the library from Java

`core` is not published to a Maven repository yet. Run `mvn install`, then depend on
`com.hamza.cashdrawer:cash-drawer-core:0.3.0`:

```java
// A drawer on the Windows printer "XP-80C": pin 2, a 50 ms pulse.
new DrawerConfig(DrawerConfig.Type.PRINTER, "XP-80C", "", 0, "", 0, DrawerKick.standard()).open();
```

A drawer that does not open throws a `DrawerException` whose `reason()` says why.

## Configuration

The settings and the log live in `%ProgramData%\CashDrawer`: one folder for the whole computer, so every Windows
user of the till shares one drawer, one set of settings and one log. Neither an upgrade nor an uninstall touches it.
Version 0.1.0 kept them in each user's `%APPDATA%\CashDrawer`; the installer copies the installing user's
files over. Since 0.2.1, where that user has none, it copies those of the user who used the program last.

Windows lets any user make a folder in `%ProgramData%`. A folder that a user other than an administrator made there
first, or one that others may write to, is not used by the installer: it is renamed `CashDrawer.old-...`, nothing in
it lost, and its settings and log are copied to the new one. If a program has a file in it open, Setup says that the
folder could not be protected: close that program and run Setup again. If earlier settings or an earlier log cannot be
copied - a file that cannot be read, or a link - Setup says that too: check the settings and the secret number before
the program is used. An update from inside the program shows both messages as well.

### The secret number

In the settings: "الرقم السري للفتح اليدوي". Once set, it is asked before an opening from the menu, the icon or the
hotkey, and before the settings open. Opening with a print job and the `open` command do not ask for it: the first is
a sale, the second is another program. It is stored hashed (PBKDF2), never as text.

The installer protects it with Windows' own permissions. A cashier who uses a standard Windows account can read the
settings but not change them: pressing «حفظ» asks Windows for an administrator, and the program writes the
settings as that administrator. The same cashier can add lines to the opening log but not edit, empty or delete it.
This holds only for a standard account: a cashier who signs in as a Windows administrator can change anything, so
give the till's cashier a standard account. Opening with a print job, the `open` command and the HTTP address still
ask for no secret number - they are other programs - but each opening is logged, and what the log holds the cashier
cannot change. The log is not proof that there was no other opening, though: while it cannot be written - Excel has it
open - lines wait in a file beside it that is not protected the same way. The tray icon turns red while any line
waits, and the tray program, while it runs, writes its own lines again if they go from that file.

**A number for each cashier** is added beside it, once the owner's is set. A cashier's number opens the drawer and nothing
else: the settings and the day's report ask for the owner's, so it cannot be removed while a cashier
has one. No two people may have the same number.

### The HTTP address for web programs

In the settings: tick "استقبل أوامر الفتح من برامج الويب", then "انسخ العنوان" and paste the address into the web
program. It works while the tray icon is running.

| Request | Answer |
|---|---|
| `GET /` | A page for whoever links a program: code to copy, and a button to try it |
| `GET` or `POST /open?token=...` | `200 {"opened":true}`, or `502 {"opened":false,"error":"PRINTER_REFUSED"}` |
| `GET /status` | `200 {"running":true}` - needs no token, so a web program can tell the tray program is running |

The token is also accepted in the `X-Drawer-Token` header. A wrong token answers `403 TOKEN`. An optional `reason` (or
`ref`), the invoice's number, is written in the log, cut at 80 characters.

An opening through a printer installed in Windows is answered once the printer has taken the command. A printer
that does not take it - off, out of paper, paused - is answered within six seconds with
`502 {"opened":false,"error":"PRINTER_NOT_READY"}`, and the command is taken out of the printer's queue, so the drawer
does not open later on its own when the printer comes back. Six seconds when the command is first in the printer's
queue: behind a receipt the printer has not printed, it waits up to 30.

The tray program opens the drawer one request at a time, whichever way it was asked for. A request that waits more than five
seconds for an earlier one is not tried, and is answered `502 {"opened":false,"error":"BUSY"}`: opened that late, the
drawer would surprise whoever asked. It is logged as a failed opening. A cashier who presses the key again while an
opening is being tried is told so, and asks for no second one.

```js
const r = await fetch("http://127.0.0.1:17354/open?token=...", { method: "POST" });
const { opened, error } = await r.json();
```

It listens on `127.0.0.1` only, refuses any request whose `Host` header is not this computer, and opens nothing
without the token. "رمز جديد" (new token) retires the old address.

## Roadmap

The open work is in the [issues](https://github.com/MohamedSalah-13/cash-drawer/issues), and the state of the project is
in [docs/STATUS.md](docs/STATUS.md) (Arabic). First in line:

- Try it on a real printer and drawer ([#5](https://github.com/MohamedSalah-13/cash-drawer/issues/5)).
- Try what is new on hardware: the drawer's state ([#13](https://github.com/MohamedSalah-13/cash-drawer/issues/13)), Star
  and custom commands ([#25](https://github.com/MohamedSalah-13/cash-drawer/issues/25)), and a pulse of DTR or RTS
  ([#26](https://github.com/MohamedSalah-13/cash-drawer/issues/26)).

## License

Cash Drawer's own code is under the [MIT License](LICENSE). It also uses desktop-updater and app-icons, which are
not open source: they are used here with their author's permission and stay under their own terms, so
redistributing them outside Cash Drawer needs that permission too. See [NOTICE](NOTICE).
