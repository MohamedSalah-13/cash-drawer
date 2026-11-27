@echo off
rem A developer's launcher: runs the built jar on the JDK JAVA_HOME names (the java on the PATH may be an older one).
rem A customer gets the Setup that packaging\build-installer.ps1 makes, which carries its own Java.
setlocal
set "JAR=%~dp0app\target\cash-drawer.jar"
if not exist "%JAR%" (
    echo The jar is not built yet. Run: mvn clean package
    exit /b 1
)
set "JAVA_BIN="
if exist "%JAVA_HOME%\bin\java.exe" set "JAVA_BIN=%JAVA_HOME%\bin\"

if "%~1"=="" (
    rem No argument: the tray program, with no console window left open. It runs from a copy, so the next
    rem "mvn clean package" is not stopped by a jar this program holds open.
    if not exist "%TEMP%\cash-drawer-dev" mkdir "%TEMP%\cash-drawer-dev"
    copy /y "%JAR%" "%TEMP%\cash-drawer-dev\cash-drawer.jar" >nul
    start "" "%JAVA_BIN%javaw.exe" --enable-native-access=ALL-UNNAMED -jar "%TEMP%\cash-drawer-dev\cash-drawer.jar"
    exit /b 0
)
"%JAVA_BIN%java.exe" --enable-native-access=ALL-UNNAMED -jar "%JAR%" %*
exit /b %ERRORLEVEL%
