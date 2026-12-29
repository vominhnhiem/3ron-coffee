@echo off
chcp 65001 >nul
cd /d "%~dp0"
set "JDK=D:\Study\App\Netbean\jdk-25"
if not exist "%JDK%\bin\java.exe" set "JDK=%JAVA_HOME%"

echo [1/2] Dang bien dich Backend ServerJFrame (JDK 25)...
if not exist "build\classes" mkdir "build\classes"
powershell -NoProfile -Command "$files = Get-ChildItem -Path 'Source Packages\BE' -Recurse -Filter '*.java' | ForEach-Object { '\"' + $_.FullName.Replace('\','/') + '\"' }; $files | Set-Content -Encoding ASCII 'build\sources.txt'"
"%JDK%\bin\javac.exe" -encoding UTF-8 -cp "lib\*" -d "build\classes" @"build\sources.txt"
if errorlevel 1 (
    echo [LOI] Bien dich that bai!
    pause
    exit /b 1
)

echo [2/2] Dang mo Saigon Brew Coffee V2 — Backend Server (NetBeans JFrame)...
"%JDK%\bin\java.exe" -Djava.library.path=lib -cp "build\classes;lib\*" coffeeshift.be.ui.ServerJFrame
