@echo off
chcp 65001 >nul
rem El Vadila - installs the receiver for the phone app (run once; asks for administrator rights)
net session >nul 2>&1
if %errorlevel% neq 0 (
  powershell -NoProfile -Command "Start-Process -FilePath '%~f0' -Verb RunAs"
  exit /b
)
set "DEST=%LOCALAPPDATA%\Vadila"
if not exist "%DEST%" mkdir "%DEST%"
copy /Y "%~dp0VadilaReceiver.ps1" "%DEST%\VadilaReceiver.ps1" >nul

rem open port 8787 on the shop network (all profiles)
netsh advfirewall firewall delete rule name="Vadila Receiver" >nul 2>&1
netsh advfirewall firewall add rule name="Vadila Receiver" dir=in action=allow protocol=TCP localport=8787 profile=any >nul

rem start with Windows, hidden
set "STARTUP=%APPDATA%\Microsoft\Windows\Start Menu\Programs\Startup"
> "%STARTUP%\VadilaReceiver.vbs" echo CreateObject("WScript.Shell").Run "powershell -NoProfile -ExecutionPolicy Bypass -WindowStyle Hidden -File ""%DEST%\VadilaReceiver.ps1""", 0, False

rem start now
wscript "%STARTUP%\VadilaReceiver.vbs"

echo.
echo ===============================================
echo   Vadila Receiver installed and running.
echo   Port 8787 - phone and PC on the same Wi-Fi.
echo   Computer address(es):
for /f "tokens=2 delims=:" %%a in ('ipconfig ^| findstr /R /C:"IPv4"') do echo      %%a
echo ===============================================
pause
