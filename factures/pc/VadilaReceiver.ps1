# El Vadila - receives invoices and lens cards from the phone app (port 8787, shop Wi-Fi)
# and drops them where the existing print script picks them up:
#   facture -> Desktop\AutoPrintFactures  (HP Laser MFP 131, A5)
#   carte   -> Desktop\ImprimerCarte      (Gudecard GS200PRO)
$ErrorActionPreference = 'Continue'
$port = 8787
$desk = Join-Path $env:USERPROFILE 'Desktop'
if (-not (Test-Path (Join-Path $desk 'AutoPrintFactures'))) { $desk = [Environment]::GetFolderPath('Desktop') }
$dirs = @{ 'facture' = (Join-Path $desk 'AutoPrintFactures'); 'carte' = (Join-Path $desk 'ImprimerCarte') }
foreach ($d in $dirs.Values) { if (-not (Test-Path $d)) { New-Item -ItemType Directory -Path $d | Out-Null } }
$logDir = Join-Path $env:LOCALAPPDATA 'Vadila'
if (-not (Test-Path $logDir)) { New-Item -ItemType Directory -Path $logDir | Out-Null }
$log = Join-Path $logDir 'receiver.log'
$codeFile = Join-Path $logDir 'code.txt'
if (-not (Test-Path $codeFile)) {
    $chars = 'abcdefghjkmnpqrstuvwxyz23456789'.ToCharArray(); $r = New-Object System.Random
    $c = -join (1..12 | ForEach-Object { $chars[$r.Next($chars.Length)] })
    Set-Content -Path $codeFile -Value ($c.Substring(0,4) + '-' + $c.Substring(4,4) + '-' + $c.Substring(8,4)) -Encoding ASCII
}
$pcCode = (Get-Content $codeFile -Raw).Trim()
function Log($m) { Add-Content -Path $log -Value ("{0:yyyy-MM-dd HH:mm:ss}  {1}" -f (Get-Date), $m) }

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
function ReadLine($s) {
    $sb = New-Object System.Text.StringBuilder
    while ($true) {
        $b = $s.ReadByte()
        if ($b -lt 0 -or $b -eq 10) { break }
        if ($b -ne 13) { [void]$sb.Append([char]$b) }
        if ($sb.Length -gt 8192) { break }
    }
    return $sb.ToString()
}
function Reply($s, $code, $text) {
    $body = [Text.Encoding]::UTF8.GetBytes($text)
    $head = "HTTP/1.1 $code`r`nContent-Type: text/plain; charset=utf-8`r`nContent-Length: $($body.Length)`r`nConnection: close`r`n`r`n"
    $hb = [Text.Encoding]::ASCII.GetBytes($head)
    $s.Write($hb, 0, $hb.Length); $s.Write($body, 0, $body.Length); $s.Flush()
}

try {
    $listener = New-Object System.Net.Sockets.TcpListener([System.Net.IPAddress]::Any, $port)
    $listener.Start()
} catch {
    Log "port $port busy - receiver already running"
    exit
}
Log "receiver started on port $port, folders: $($dirs.facture) | $($dirs.carte)"

while ($true) {
    $client = $null
    try {
        $client = $listener.AcceptTcpClient()
        $client.ReceiveTimeout = 20000
        $s = $client.GetStream()
        $first = ReadLine $s
        $len = 0
        while ($true) {
            $h = ReadLine $s
            if ($h -eq '') { break }
            if ($h -match '^(?i)content-length:\s*(\d+)') { $len = [int64]$Matches[1] }
        }
        $parts = $first.Split(' ')
        if ($parts.Count -lt 2) { continue }
        $method = $parts[0]; $target = $parts[1]
        $path = $target.Split('?')[0]
        $q = @{}
        if ($target.Contains('?')) {
            foreach ($kv in $target.Split('?', 2)[1].Split('&')) {
                $p = $kv.Split('=', 2)
                if ($p.Count -eq 2) { $q[$p[0]] = [Uri]::UnescapeDataString($p[1].Replace('+', ' ')) }
            }
        }
        if ($path -eq '/ping') { Reply $s '200 OK' ("VADILA-OK " + $env:COMPUTERNAME + " " + $pcCode); continue }
        if ($method -ne 'POST' -or $path -ne '/upload') { Reply $s '404 Not Found' 'not found'; continue }
        $type = $q['type']
        if (-not $dirs.ContainsKey($type)) { Reply $s '400 Bad Request' 'bad type'; continue }
        if ($len -le 0 -or $len -gt 50MB) { Reply $s '400 Bad Request' 'bad size'; continue }
        $body = New-Object byte[] $len
        $off = 0
        while ($off -lt $len) {
            $n = $s.Read($body, $off, [int]($len - $off))
            if ($n -le 0) { break }
            $off += $n
        }
        if ($off -ne $len) { Reply $s '400 Bad Request' 'incomplete'; continue }
        $name = [IO.Path]::GetFileName([string]$q['name']) -replace '[^A-Za-z0-9_.\-]', '_'
        $ext = [IO.Path]::GetExtension($name).ToLower()
        if ($type -eq 'facture') {
            if ($ext -ne '.pdf') { Reply $s '400 Bad Request' 'pdf only'; continue }
            if (-not $name.StartsWith('Facture_')) { $name = 'Facture_' + $name }
        } elseif ($ext -ne '.png' -and $ext -ne '.pdf') { Reply $s '400 Bad Request' 'png only'; continue }
        $dir = $dirs[$type]
        $stem = [IO.Path]::GetFileNameWithoutExtension($name)
        $final = Join-Path $dir $name
        $i = 2
        while (Test-Path $final) { $final = Join-Path $dir ("{0}_{1}{2}" -f $stem, $i, $ext); $i++ }
        $tmp = $final + '.part'
        EnsureWatcher
        [IO.File]::WriteAllBytes($tmp, $body)
        Move-Item -LiteralPath $tmp -Destination $final -Force
        Log "$type  $([IO.Path]::GetFileName($final))  $len bytes"
        Reply $s '200 OK' ("OK " + [IO.Path]::GetFileName($final))
    } catch {
        Log ("error: " + $_.Exception.Message)
    } finally {
        if ($client) { $client.Close() }
    }
}
