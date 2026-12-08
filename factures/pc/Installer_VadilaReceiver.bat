@echo off
chcp 65001 >nul
rem El Vadila - installs the phone receivers (Wi-Fi + internet). Run once; asks for administrator rights.
net session >nul 2>&1
if %errorlevel% neq 0 (
  powershell -NoProfile -Command "Start-Process -FilePath '%~f0' -Verb RunAs"
  exit /b
)
set "DEST=%LOCALAPPDATA%\Vadila"
if not exist "%DEST%" mkdir "%DEST%"
copy /Y "%~dp0VadilaReceiver.ps1" "%DEST%\VadilaReceiver.ps1" >nul
copy /Y "%~dp0VadilaRelay.ps1" "%DEST%\VadilaRelay.ps1" >nul

rem Wi-Fi: open port 8787 on the shop network
netsh advfirewall firewall delete rule name="Vadila Receiver" >nul 2>&1
netsh advfirewall firewall add rule name="Vadila Receiver" dir=in action=allow protocol=TCP localport=8787 profile=any >nul

rem start both with Windows, hidden
set "STARTUP=%APPDATA%\Microsoft\Windows\Start Menu\Programs\Startup"
> "%STARTUP%\VadilaReceiver.vbs" echo Set s = CreateObject("WScript.Shell")
>> "%STARTUP%\VadilaReceiver.vbs" echo s.Run "powershell -NoProfile -ExecutionPolicy Bypass -WindowStyle Hidden -File ""%DEST%\VadilaReceiver.ps1""", 0, False
>> "%STARTUP%\VadilaReceiver.vbs" echo s.Run "powershell -NoProfile -ExecutionPolicy Bypass -WindowStyle Hidden -File ""%DEST%\VadilaRelay.ps1""", 0, False

rem stop old copies, then start now
powershell -NoProfile -Command "Get-CimInstance Win32_Process | Where-Object { $_.Name -eq 'powershell.exe' -and $_.CommandLine -match 'Vadila(Receiver|Relay)' -and $_.ProcessId -ne $PID } | ForEach-Object { Stop-Process -Id $_.ProcessId -Force }"
wscript "%STARTUP%\VadilaReceiver.vbs"
timeout /t 4 >nul

echo.
echo ===============================================
echo   El Vadila receivers installed and running.
echo   Computer code (for the phone app, settings):
type "%DEST%\code.txt"
echo.
echo   Computer address(es):
for /f "tokens=2 delims=:" %%a in ('ipconfig ^| findstr /R /C:"IPv4"') do echo      %%a
echo ===============================================
pause
