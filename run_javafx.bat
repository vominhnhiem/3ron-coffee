@echo off
chcp 65001 >nul
cd /d "%~dp0"
set JAVA_EXE=java
if exist "D:\Study\App\Netbean\jdk-25\bin\java.exe" set JAVA_EXE=D:\Study\App\Netbean\jdk-25\bin\java.exe
if exist "C:\Program Files\Java\jdk-25.0.5.1\bin\java.exe" set JAVA_EXE=C:\Program Files\Java\jdk-25.0.5.1\bin\java.exe
if not exist "dist\CoffeeShiftRealtime.jar" (
    echo Khong tim thay dist\CoffeeShiftRealtime.jar. Hay Build project tren NetBeans truoc!
    pause
    exit /b 1
)
"%JAVA_EXE%" -Djava.library.path=lib --enable-native-access=ALL-UNNAMED -cp "dist\CoffeeShiftRealtime.jar;lib\*;lib\javafx\*" coffeeshift.fe.fx.FxLauncher
