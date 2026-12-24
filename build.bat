@echo off
chcp 936 >nul
rem ============================================================
rem  cycle-bell build script (dual versions)
rem  output:
rem    dist\CycleBell-Local-v<VER>.apk   basic version (no network)
rem    dist\CycleBell-AI-v<VER>.apk      AI API version
rem  version also lives in build.gradle ext
rem ============================================================
setlocal
set VER=0.18
if exist "%~dp0local.bat" call "%~dp0local.bat"
if not defined GRADLE set "GRADLE=gradle.bat"
if not defined GHOME set "GHOME=%USERPROFILE%\.gradle"
set PROJ=%~dp0
if "%PROJ:~-1%"=="\" set PROJ=%PROJ:~0,-1%

echo [1/2] compiling :app-local and :app-ai ...
call "%GRADLE%" -p "%PROJ%" --gradle-user-home "%GHOME%" assembleDebug --console=plain
if errorlevel 1 goto :fail

if not exist "%PROJ%\dist" mkdir "%PROJ%\dist" >nul

set OUT1=%PROJ%\dist\CycleBell-Local-v%VER%.apk
copy /y "%PROJ%\app-local\build\outputs\apk\debug\app-local-debug.apk" "%OUT1%" >nul
if errorlevel 1 goto :fail

set OUT2=%PROJ%\dist\CycleBell-AI-v%VER%.apk
copy /y "%PROJ%\app-ai\build\outputs\apk\debug\app-ai-debug.apk" "%OUT2%" >nul
if errorlevel 1 goto :fail

echo.
echo BUILD OK
echo   %OUT1%
echo   %OUT2%
goto :eof

:fail
echo.
echo BUILD FAILED
exit /b 1
