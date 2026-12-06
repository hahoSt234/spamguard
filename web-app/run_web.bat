@echo off
REM Web app (SpamGuard). Uses ..\weka.jar and ..\spam_smo.model
cd /d "%~dp0"
if not exist ..\weka.jar (
  echo weka.jar not found in the spamApp folder.
  pause
  exit /b
)
javac -encoding UTF-8 -cp ..\weka.jar SpamServer.java
if errorlevel 1 (
  echo Compile failed.
  pause
  exit /b
)
echo Starting SpamGuard... your browser will open automatically.
java -cp "..\weka.jar;." SpamServer
pause
