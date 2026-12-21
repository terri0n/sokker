@echo off
setlocal
title Sokker Asistente - SQLite read-only diagnostic

if "%~1"=="" (
  echo Usage: %~nx0 "C:\path\asistente.db" ["C:\path\sqlite-jdbc-3.50.3.0.jar"]
  echo.
  set /p DB_PATH=Full path to asistente.db: 
) else (
  set "DB_PATH=%~1"
)

if not exist "%DB_PATH%" (
  echo ERROR: Database file not found: "%DB_PATH%"
  echo No database was created.
  pause
  exit /b 2
)

set "DRIVER_JAR=%~2"
if not defined DRIVER_JAR (
  for %%F in ("%~dp0sqlite-jdbc*.jar") do (
    if exist "%%~fF" set "DRIVER_JAR=%%~fF"
  )
)
if not defined DRIVER_JAR (
  for %%F in ("%~dp0WEB-INF\lib\sqlite-jdbc*.jar") do (
    if exist "%%~fF" set "DRIVER_JAR=%%~fF"
  )
)

if not defined DRIVER_JAR (
  echo.
  echo SQLite JDBC driver not found.
  echo Copy sqlite-jdbc-3.50.3.0.jar beside this BAT file,
  echo or pass its full path as the second argument.
  echo The project uses Xerial sqlite-jdbc 3.50.3.0.
  pause
  exit /b 3
)

if not exist "%DRIVER_JAR%" (
  echo ERROR: JDBC driver not found: "%DRIVER_JAR%"
  pause
  exit /b 3
)

where javac >nul 2>nul
if errorlevel 1 (
  echo ERROR: javac was not found. A JDK is required.
  pause
  exit /b 4
)

echo.
echo Database: "%DB_PATH%"
echo Driver:   "%DRIVER_JAR%"
echo.
echo The database will be opened in READ-ONLY mode.
echo No migration, repair, or write operation will be executed.
echo.

pushd "%~dp0"
javac -encoding UTF-8 -cp "%DRIVER_JAR%" SqliteReadOnlyDiagnostic.java
if errorlevel 1 (
  echo.
  echo ERROR: Could not compile the diagnostic utility.
  popd
  pause
  exit /b 5
)

java -cp ".;%DRIVER_JAR%" SqliteReadOnlyDiagnostic "%DB_PATH%"
set "RESULT=%ERRORLEVEL%"
echo.
echo Diagnostic finished with exit code %RESULT%.
echo Send the generated sqlite-diagnostic-*.txt report.
popd
pause
exit /b %RESULT%
