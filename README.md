# Cash Drawer

A small Windows tray program that opens a cash drawer from any point-of-sale or accounting program, with or without printing a receipt.

![Java](https://img.shields.io/badge/Java-21-ED8B00?logo=openjdk&logoColor=white)
![Maven](https://img.shields.io/badge/Maven-3.9-C71A36?logo=apachemaven&logoColor=white)
![JNA](https://img.shields.io/badge/JNA-5.17-4B5563)
![jSerialComm](https://img.shields.io/badge/jSerialComm-2.11-4B5563)
![Windows](https://img.shields.io/badge/Windows-10%2B-0078D6)
![License](https://img.shields.io/badge/License-MIT-green)

**English** | [العربية](README.ar.md)

> **Status: experimental.** The automated tests pass, but the program has not yet been tried on a real receipt
> printer or drawer ([#5](https://github.com/MohamedSalah-13/cash-drawer/issues/5)). Try it on your own hardware
> before relying on it, and please report what you find.

## About

Many accounting and point-of-sale programs cannot open the cash drawer, or only open it through a printer driver
option that the driver does not have. Cash Drawer sits beside the clock and opens the drawer for them: it sends the
standard ESC/POS pulse command (`ESC p`) straight to the printer, under the driver.

It is for shop owners and the technicians who set up their tills, and for developers who want the same thing from
their own Java or web program. The windows are in Arabic; the command line is in English.

## Features

**Three ways to reach the drawer**

| Way | When |
|---|---|
| A printer installed in Windows | The drawer is plugged into the receipt printer's RJ11 port. The command is written raw to the printer's queue, so the driver needs no "cash drawer" option. |
| A network printer | The command is sent to the printer's IP on port 9100. |
| A COM port | A USB drawer or a trigger box, with no printer. |

**Five ways to open it**

- **A global hotkey** (`CTRL+F12` by default) that works from any window.
- **The command line**: `cash-drawer open`, for any program that can run a command after it saves a sale.
- **The tray menu**, or a double-click on the icon.
- **With every print** (optional): the receipt printer's queue is watched, and each job any program adds opens the
  drawer. The drawer's own job is recognised by name and never opens it again, and jobs within two seconds of each
  other count as one receipt.
- **A local HTTP address**, for a point of sale that runs in the browser.

**Oversight**

- Every opening is appended to a CSV log that opens in Excel: the time, the reason, the Windows user and the result.
- An optional secret number is asked before a manual opening and before the settings. A wrong attempt is logged.

## Tech Stack

- Java 21, Swing and the AWT system tray
- [JNA](https://github.com/java-native-access/jna) 5.17 for the Windows spooler and the global hotkey
- [jSerialComm](https://github.com/Fazecast/jSerialComm) 2.11 for serial ports
- The JDK's own `jdk.httpserver` for the local HTTP address
- JUnit 5, Maven, `jpackage` and Inno Setup 6 for the installer

Two modules:

- `core` - the library: the drawer's command (`DrawerKick`) and the three connections (`SpoolerConnection`,
  `NetworkConnection`, `SerialConnection`). No windows and no settings file, so any Java program can use it.
- `app` - the tray program, the command line, the settings and the log.

## Getting Started

You need Windows 10 or later, a JDK 21 or later, and Maven.

```
mvn clean package
java -jar app/target/cash-drawer.jar            # the tray icon beside the clock
java -jar app/target/cash-drawer.jar open       # open the drawer now
java -jar app/target/cash-drawer.jar printers   # list this computer's printers
java -jar app/target/cash-drawer.jar ports      # list its COM ports
java -jar app/target/cash-drawer.jar watch      # show each job added to the watched printer, opening nothing
java -jar app/target/cash-drawer.jar where      # print the folder holding the settings and the log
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
- `CashDrawerCli.exe open` - for accounting programs that run a command after saving.

The installer is not code-signed yet, so Windows SmartScreen will warn about it.

### Using the library from Java

`core` is not published to a Maven repository yet. Run `mvn install`, then depend on
`com.hamza.cashdrawer:cash-drawer-core:0.1.0-SNAPSHOT`:

```java
// A drawer on the Windows printer "XP-80C": pin 2, a 50 ms pulse.
new DrawerConfig(DrawerConfig.Type.PRINTER, "XP-80C", "", 0, "", 0, DrawerKick.standard()).open();
```

A drawer that does not open throws a `DrawerException` whose `reason()` says why.

## Configuration

The settings and the log live in `%APPDATA%\CashDrawer`; neither an upgrade nor an uninstall touches them.

### The secret number

In the settings: "الرقم السري للفتح اليدوي". Once set, it is asked before an opening from the menu, the icon or the
hotkey, and before the settings open. Opening with a print job and the `open` command do not ask for it: the first is
a sale, the second is another program. It is stored hashed (PBKDF2), never as text.

It is a deterrent, not a lock: someone with access to the Windows account can remove it from the settings file
([#2](https://github.com/MohamedSalah-13/cash-drawer/issues/2)).

### The HTTP address for web programs

In the settings: tick "استقبل أوامر الفتح من برامج الويب", then "انسخ العنوان" and paste the address into the web
program. It works while the tray icon is running.

| Request | Answer |
|---|---|
| `GET` or `POST /open?token=...` | `200 {"opened":true}`, or `502 {"opened":false,"error":"PRINTER_REFUSED"}` |
| `GET /status` | `200 {"running":true}` - needs no token, so a web program can tell the tray program is running |

The token is also accepted in the `X-Drawer-Token` header. A wrong token answers `403 TOKEN`.

```js
const r = await fetch("http://127.0.0.1:17354/open?token=...", { method: "POST" });
const { opened, error } = await r.json();
```

It listens on `127.0.0.1` only, refuses any request whose `Host` header is not this computer, and opens nothing
without the token. "رمز جديد" (new token) retires the old address.

## Roadmap

The open work is in the [issues](https://github.com/MohamedSalah-13/cash-drawer/issues), and a full review of the
code is in [docs/REVIEW.md](docs/REVIEW.md) (Arabic). First in line:

- Try it on real hardware ([#5](https://github.com/MohamedSalah-13/cash-drawer/issues/5)).
- Notice a printer that is off, instead of logging an opening that never happened
  ([#18](https://github.com/MohamedSalah-13/cash-drawer/issues/18)).
- Make the print watcher recover by itself ([#19](https://github.com/MohamedSalah-13/cash-drawer/issues/19)).
- Continuous integration ([#4](https://github.com/MohamedSalah-13/cash-drawer/issues/4)).

## License

[MIT](LICENSE).
