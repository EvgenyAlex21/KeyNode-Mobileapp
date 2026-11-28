@echo off
setlocal
set VERSION=8.14.8
set SHA256=94da89692fc3ca6d2d0ce6bb48548762ea0f1897ba444286f5c7f3759c7af651
set DIST=gradle-%VERSION%-bin.zip
set URL=https://services.gradle.org/distributions/%DIST%
if "%GRADLE_USER_HOME%"=="" set GRADLE_USER_HOME=%USERPROFILE%\.gradle
set BASE=%GRADLE_USER_HOME%\wrapper\dists\keynode-%VERSION%
set INSTALL=%BASE%\gradle-%VERSION%
if exist "%INSTALL%\bin\gradle.bat" goto run
if not exist "%BASE%" mkdir "%BASE%"
if not exist "%BASE%\%DIST%" powershell -NoProfile -Command "Invoke-WebRequest -Uri '%URL%' -OutFile '%BASE%\%DIST%'"
for /f %%H in ('powershell -NoProfile -Command "(Get-FileHash -Algorithm SHA256 '%BASE%\%DIST%').Hash.ToLower()"') do set ACTUAL=%%H
if not "%ACTUAL%"=="%SHA256%" (
  del "%BASE%\%DIST%"
  echo Gradle checksum mismatch; archive removed.
  exit /b 1
)
powershell -NoProfile -Command "Expand-Archive -Path '%BASE%\%DIST%' -DestinationPath '%BASE%' -Force"
:run
call "%INSTALL%\bin\gradle.bat" %*
exit /b %ERRORLEVEL%
