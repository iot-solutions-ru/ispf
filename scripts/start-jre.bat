@echo off
setlocal EnableExtensions
rem ISPF launcher using bundled jlink JRE 25 (portable-jre zip).
rem Profile: local,portable-hardened — embedded H2, no default admin/admin.

cd /d "%~dp0"
if not "%~1"=="" (
  set "JAR=%~1"
) else if exist "ispf-server.jar" (
  set "JAR=ispf-server.jar"
) else if exist "..\ispf-server.jar" (
  set "JAR=..\ispf-server.jar"
) else (
  echo Missing ispf-server.jar
  pause
  exit /b 1
)

set "JAVA_BIN="
if exist "jre\bin\java.exe" set "JAVA_BIN=%CD%\jre\bin\java.exe"
if not defined JAVA_BIN (
  echo Bundled JRE not found at %%CD%%\jre. Use start.bat with a host JDK 25, or rebuild with scripts\package-portable-jre.sh.
  pause
  exit /b 1
)

if not defined ISPF_DATA_DIR set "ISPF_DATA_DIR=./data"
set "ISPF_DATA_DIR=%ISPF_DATA_DIR:\=/%"
if not exist "%ISPF_DATA_DIR%" mkdir "%ISPF_DATA_DIR%"

if not defined ISPF_DRIVER_PACKS_DIR if exist "drivers\*" set "ISPF_DRIVER_PACKS_DIR=%CD%\drivers"
if not defined ISPF_DRIVER_PACKS_DIR for %%I in ("%JAR%") do set "JAR_DIR=%%~dpI"
if not defined ISPF_DRIVER_PACKS_DIR if exist "%JAR_DIR%drivers\*" set "ISPF_DRIVER_PACKS_DIR=%JAR_DIR%drivers"

echo Starting ISPF ^(local + portable-hardened, bundled JRE^)
echo   UI:       http://localhost:8080
echo   Login:    first-run setup required ^(no default admin/admin^)
echo             GET /api/v1/auth/config → setupRequired
echo             POST /api/v1/auth/setup {"username":"admin","password":"..."}
echo   Database: embedded H2 — %CD%\data\ispf-local.mv.db
if defined ISPF_DRIVER_PACKS_DIR echo   Drivers:  %ISPF_DRIVER_PACKS_DIR%
echo.
"%JAVA_BIN%" -jar "%JAR%" --spring.profiles.active=local,portable-hardened
set "EXIT_CODE=%ERRORLEVEL%"
if not "%EXIT_CODE%"=="0" (
  echo.
  echo ISPF exited with code %EXIT_CODE%
  pause
)
exit /b %EXIT_CODE%
