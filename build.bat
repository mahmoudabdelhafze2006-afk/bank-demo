@echo off
rem Builds the backend jar: backend\target\bank-demo-1.0.0.jar
cd /d "%~dp0"
call mvn -B -f backend\pom.xml -DskipTests package
if errorlevel 1 goto :fail
echo.
echo Built: backend\target\bank-demo-1.0.0.jar
echo Run it with run.bat (MySQL) or copy the jar next to windows\run.bat for the H2 mode.
pause
exit /b 0
:fail
echo Build failed - see the Maven output above.
pause
exit /b 1
