# El Vadila - receives invoices and lens cards sent from the phone over the INTERNET
# (ntfy.sh relay, encrypted with this computer's code) and drops them in the print folders:
#   facture -> Desktop\AutoPrintFactures  (HP Laser MFP 131, A5)
#   carte   -> Desktop\ImprimerCarte      (Gudecard GS200PRO)
$ErrorActionPreference = 'Continue'
[Net.ServicePointManager]::SecurityProtocol = [Net.SecurityProtocolType]::Tls12
$desk = Join-Path $env:USERPROFILE 'Desktop'
if (-not (Test-Path (Join-Path $desk 'AutoPrintFactures'))) { $desk = [Environment]::GetFolderPath('Desktop') }
$dirs = @{ 1 = (Join-Path $desk 'AutoPrintFactures'); 2 = (Join-Path $desk 'ImprimerCarte') }
foreach ($d in $dirs.Values) { if (-not (Test-Path $d)) { New-Item -ItemType Directory -Path $d | Out-Null } }
$home2 = Join-Path $env:LOCALAPPDATA 'Vadila'
if (-not (Test-Path $home2)) { New-Item -ItemType Directory -Path $home2 | Out-Null }
$log = Join-Path $home2 'relay.log'
function Log($m) { Add-Content -Path $log -Value ("{0:yyyy-MM-dd HH:mm:ss}  {1}" -f (Get-Date), $m) }

# only one copy running
$mutex = New-Object System.Threading.Mutex($false, 'Local\VadilaRelay')
if (-not $mutex.WaitOne(0)) { exit }

$codeFile = Join-Path $home2 'code.txt'
while (-not (Test-Path $codeFile)) { Start-Sleep 5 }   # created by VadilaReceiver.ps1
$code = (Get-Content $codeFile -Raw).Trim()
$sha = [Security.Cryptography.SHA256]::Create()
function Sha($t) { return $sha.ComputeHash([Text.Encoding]::UTF8.GetBytes($t)) }
function Hex($b, $n) { return -join ($b[0..($n - 1)] | ForEach-Object { $_.ToString('x2') }) }
$topic = 'vadila_' + (Hex (Sha ('topic:' + $code)) 10)
$key = Sha ('key:' + $code)
$sinceFile = Join-Path $home2 'relay.since'
Log "relay started, topic $topic"

function EnsureWatcher {
    # the existing AutoPrintFactures.ps1 does the printing: start it if it is not running
    try {
        $run = Get-CimInstance Win32_Process -Filter "Name='powershell.exe'" | Where-Object { $_.CommandLine -like '*AutoPrintFactures.ps1*' }
        if (-not $run) {
            $ps1 = Join-Path $desk 'AutoPrintFactures\AutoPrintFactures.ps1'
            if (Test-Path $ps1) {
                Start-Process powershell -WindowStyle Hidden -ArgumentList ('-NoProfile -WindowStyle Hidden -ExecutionPolicy Bypass -File "' + $ps1 + '"')
                Start-Sleep -Seconds 4
            }
        }
    } catch { }
}
function Handle($blob) {
    $aes = [Security.Cryptography.Aes]::Create()
    $aes.Mode = 'CBC'; $aes.Padding = 'PKCS7'; $aes.Key = $key
    $aes.IV = [byte[]]($blob[0..15])
    $p = $aes.CreateDecryptor().TransformFinalBlock($blob, 16, $blob.Length - 16)
    if ([Text.Encoding]::ASCII.GetString($p, 0, 4) -ne 'VDL1') { throw 'bad data' }
    $type = [int]$p[4]
    $nlen = [int]$p[5] * 256 + [int]$p[6]
    $orig = [Text.Encoding]::UTF8.GetString($p, 7, $nlen)
    $start = 7 + $nlen
    $data = New-Object byte[] ($p.Length - $start)
    [Array]::Copy($p, $start, $data, 0, $data.Length)
    if (-not $dirs.ContainsKey($type)) { throw 'bad type' }
    $name = [IO.Path]::GetFileName($orig) -replace '[^A-Za-z0-9_.\-]', '_'
    $ext = [IO.Path]::GetExtension($name).ToLower()
    if ($type -eq 1) {
        if ($ext -ne '.pdf') { throw 'pdf only' }
        if (-not $name.StartsWith('Facture_')) { $name = 'Facture_' + $name }
    } elseif ($ext -ne '.png' -and $ext -ne '.pdf') { throw 'png only' }
    $dir = $dirs[$type]
    $stem = [IO.Path]::GetFileNameWithoutExtension($name)
    $final = Join-Path $dir $name
    $i = 2
    while (Test-Path $final) { $final = Join-Path $dir ("{0}_{1}{2}" -f $stem, $i, $ext); $i++ }
    $tmp = $final + '.part'
    EnsureWatcher
    [IO.File]::WriteAllBytes($tmp, $data)
    Move-Item -LiteralPath $tmp -Destination $final -Force
    Log "internet  $([IO.Path]::GetFileName($final))  $($data.Length) bytes"
    # tell the phone it arrived (only a short hash of the file name is sent)
    try {
        $wc = New-Object Net.WebClient
        [void]$wc.UploadString("https://ntfy.sh/${topic}_ok", 'ok ' + (Hex (Sha ('ack:' + $orig)) 6))
    } catch { Log ("ack failed: " + $_.Exception.Message) }
}

while ($true) {
    try {
        $since = if (Test-Path $sinceFile) { (Get-Content $sinceFile -Raw).Trim() } else { '' }
        if (-not $since) { $since = [string][DateTimeOffset]::UtcNow.ToUnixTimeSeconds() }
        $req = [Net.HttpWebRequest]::Create("https://ntfy.sh/$topic/json?since=$since")
        $req.Timeout = 30000
        $req.ReadWriteTimeout = 150000      # ntfy sends a keepalive about every 45 s
        $resp = $req.GetResponse()
        $rd = New-Object IO.StreamReader($resp.GetResponseStream())
        while ($null -ne ($line = $rd.ReadLine())) {
            if (-not $line.Trim()) { continue }
            $m = $line | ConvertFrom-Json
            if ($m.event -ne 'message') { continue }
            Set-Content -Path $sinceFile -Value $m.id -Encoding ASCII
            if (-not $m.attachment) { continue }
            $age = [DateTimeOffset]::UtcNow.ToUnixTimeSeconds() - [int64]$m.time
            if ($age -gt 7200) { Log "skipped old message ($age s)"; continue }   # never print hours later
            try {
                $blob = (New-Object Net.WebClient).DownloadData($m.attachment.url)
                Handle $blob
            } catch { Log ("message error: " + $_.Exception.Message) }
        }
        $rd.Close(); $resp.Close()
    } catch {
        Log ("connection: " + $_.Exception.Message)
    }
    Start-Sleep -Seconds 5
}
