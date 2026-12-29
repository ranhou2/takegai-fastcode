@echo off
rem 一键构建专业版 release：在项目根目录执行，需要 JDK 17 与 Android SDK（ANDROID_HOME 或 local.properties）
cd /d "%~dp0"
if "%JAVA_HOME%"=="" (
    echo 请先设置 JAVA_HOME 指向 JDK 17
    pause
    exit /b 1
)
call gradlew.bat :app:assembleProRelease
echo.
echo ===== BUILD FINISHED, exit code %errorlevel% =====
pause
