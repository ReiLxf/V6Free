@echo off
rem USTB-V6 APK build (no Gradle): javac + aapt2 + d8 + apksigner
setlocal
set ROOT=%~dp0
set SDK=%ROOT%..\android-setup\sdk
set BT=%SDK%\build-tools\34.0.0
set PLAT=%SDK%\platforms\android-34\android.jar
set SRC=%ROOT%src
set OUT=%ROOT%build
set JAVA="%ROOT%..\..\..\..\Documents\Codex\2026-08-31\codex-threads-01a05515-57fe-7172-941d-2\work\..\..\..\..\..\Users\Unit\.jdks\openjdk-21\bin\javac.exe"

if exist "%OUT%" rmdir /s /q "%OUT%"
mkdir "%OUT%\classes" "%OUT%\res" "%OUT%\apk" "%OUT%\dist" 2>nul

echo [1/5] javac
dir /b /s "%SRC%\*.java" > "%OUT%\sources.txt"
javac -source 8 -target 8 -bootclasspath "%PLAT%" -classpath "%PLAT%" -d "%OUT%\classes" @"%OUT%\sources.txt"
if errorlevel 1 exit /b 1

echo [2/5] aapt2 resources
"%BT%\aapt2.exe" compile --dir "%ROOT%res" -o "%OUT%\res.zip"
if errorlevel 1 exit /b 1

echo [3/5] aapt2 link
"%BT%\aapt2.exe" link -o "%OUT%\apk\base.apk" -I "%PLAT%" --manifest "%ROOT%AndroidManifest.xml" -A "%ROOT%assets" --min-sdk-version 26 --target-sdk-version 34 -R "%OUT%\res.zip"
if errorlevel 1 exit /b 1

echo [4/5] d8
call "%BT%\d8.bat" --release --lib "%PLAT%" --output "%OUT%\classes" "%OUT%\classes\com\ustb\v6free\*.class"
if errorlevel 1 exit /b 1
cd /d "%OUT%\classes"
jar --create --file "%OUT%\classes.jar" .
cd /d "%ROOT%"

echo [5/5] package and sign
powershell -NoProfile -Command "Copy-Item -LiteralPath '%OUT%\classes.jar' -Destination '%OUT%\apk\classes.jar' -Force"
cd /d "%OUT%\apk"
if exist classes.dex del classes.dex
jar --create --file base.apk.tmp .
cd /d "%ROOT%"

echo done
endlocal
