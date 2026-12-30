@echo off
chcp 65001 >nul
cd /d "%~dp0"
set "JDK=D:\Study\App\Netbean\jdk-25"
if not exist "%JDK%\bin\java.exe" set "JDK=%JAVA_HOME%"

echo [1/2] Dang bien dich Backend baron-coffee (JavaFX 25)...
if not exist "build\classes" mkdir "build\classes"
powershell -NoProfile -Command "$files = Get-ChildItem -Path 'Source Packages\BE' -Recurse -Filter '*.java' | ForEach-Object { '\"' + $_.FullName.Replace('\','/') + '\"' }; $files | Set-Content -Encoding ASCII 'build\sources.txt'"
"%JDK%\bin\javac.exe" -encoding UTF-8 -cp "lib\*;lib\javafx\*" -d "build\classes" @"build\sources.txt"
if errorlevel 1 (
    echo [LOI] Bien dich that bai!
    pause
    exit /b 1
)
if not exist "build\classes\coffeeshift\be\fx" mkdir "build\classes\coffeeshift\be\fx"
copy /Y "Source Packages\BE\coffeeshift\be\fx\ServerFxView.fxml" "build\classes\coffeeshift\be\fx\" >nul
copy /Y "Source Packages\BE\coffeeshift\be\fx\server-fx.css" "build\classes\coffeeshift\be\fx\" >nul
copy /Y "Source Packages\BE\coffeeshift\be\fx\latte_face.png" "build\classes\coffeeshift\be\fx\" >nul

echo [2/2] Dang mo baron-coffee — May chu Quan ly Ca truc (JavaFX 25)...
"%JDK%\bin\java.exe" -Djava.library.path=lib -cp "build\classes;lib\*;lib\javafx\*" coffeeshift.be.fx.ServerFxLauncher
