@echo off
rem One-click build: double-click me, wait for BUILD SUCCESSFUL, then tell WorkBuddy.
cd /d C:/Users/Lenovo/Documents/deepseek-harness/default-workspace/takegai-fastcode
set JAVA_HOME=E:/java
call gradlew.bat :app:assemblePro
echo.
echo ===== BUILD FINISHED, exit code %errorlevel% =====
pause
