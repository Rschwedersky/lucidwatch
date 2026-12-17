@echo off
setlocal
set DIR=%~dp0
set WRAPPER_JAR=%DIR%gradle\wrapper\gradle-wrapper.jar
set WRAPPER_URL=https://services.gradle.org/distributions/gradle-9.3.1-bin.zip
set WRAPPER_HOME=%USERPROFILE%\.gradle\wrapper\dists\gradle-9.3.1-bin\lucidwatch
set GRADLE_HOME=%WRAPPER_HOME%\gradle-9.3.1
set GRADLE_BIN=%GRADLE_HOME%\bin\gradle.bat

if not defined JAVA_HOME (
    for /d %%D in ("%LOCALAPPDATA%\Programs\Temurin\jdk-21\*") do if exist "%%D\bin\java.exe" set "JAVA_HOME=%%D"
)
if not defined JAVA_HOME if exist "%LOCALAPPDATA%\Programs\AndroidStudio\android-studio\jbr\bin\java.exe" set "JAVA_HOME=%LOCALAPPDATA%\Programs\AndroidStudio\android-studio\jbr"
if not defined JAVA_HOME if exist "%ProgramFiles%\Android\Android Studio\jbr\bin\java.exe" set "JAVA_HOME=%ProgramFiles%\Android\Android Studio\jbr"
if not defined JAVA_HOME (
    echo A JDK is required. Install JDK 17 or newer, or install Android Studio first.
    exit /b 1
)
set "PATH=%JAVA_HOME%\bin;%PATH%"

if not exist "%GRADLE_BIN%" (
    echo Downloading Gradle 9.3.1...
    powershell -NoProfile -ExecutionPolicy Bypass -Command "$ErrorActionPreference='Stop'; $url='%WRAPPER_URL%'; $archive=Join-Path $env:TEMP 'lucidwatch-gradle-9.3.1-bin.zip'; $parent='%WRAPPER_HOME%'; New-Item -ItemType Directory -Force -Path $parent | Out-Null; Invoke-WebRequest -Uri $url -OutFile $archive; Expand-Archive -Path $archive -DestinationPath $parent -Force; Remove-Item $archive"
    if errorlevel 1 exit /b 1
)

call "%GRADLE_BIN%" %*
exit /b %ERRORLEVEL%
