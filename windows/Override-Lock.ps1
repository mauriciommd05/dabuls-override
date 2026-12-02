<#
  DABUL's Override - Windows porn filter (run ONCE by the guardian, as Administrator)

  - Every network adapter uses CleanBrowsing's Adult Filter DNS (porn blocked in every browser,
    every app, normal AND incognito windows).
  - Chrome, Edge and Firefox are told to use the same filter for their own secure DNS.
  - A self-repair task (runs as SYSTEM every 10 minutes and at start-up) puts all of this back
    if anything is changed.
  - Undoing it needs the guardian's adult-filter password.
  Incognito / private windows, guest mode and profiles all stay available.
#>
param([switch]$Undo)
$ErrorActionPreference = "Stop"
function Say($t, $c = "Gray") { Write-Host $t -ForegroundColor $c }

$id = [Security.Principal.WindowsIdentity]::GetCurrent()
if (-not (New-Object Security.Principal.WindowsPrincipal $id).IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)) {
  Say "Right-click Override-Lock.bat and choose 'Run as administrator'." Red; Read-Host "Press Enter to close"; exit 1
}

$Dir      = "$env:ProgramData\DabulOverride"
$LockFile = "$Dir\lock.json"
$Repair   = "$Dir\repair.ps1"
$TaskName = "DABUL Override Self-Repair"

function Hash($pw, $saltB64) {
  $salt = if ($saltB64) { [Convert]::FromBase64String($saltB64) } else { $b = New-Object byte[] 16; [Security.Cryptography.RandomNumberGenerator]::Create().GetBytes($b); $b }
  $kdf = New-Object Security.Cryptography.Rfc2898DeriveBytes($pw, $salt, 200000, [Security.Cryptography.HashAlgorithmName]::SHA256)
  @{ salt = [Convert]::ToBase64String($salt); hash = [Convert]::ToBase64String($kdf.GetBytes(32)) }
}
function Plain($secure) { [Runtime.InteropServices.Marshal]::PtrToStringAuto([Runtime.InteropServices.Marshal]::SecureStringToBSTR($secure)) }

# The repair script: the same settings, re-applied silently by the scheduled task
$RepairCode = @'
$DNS = @("185.228.168.10","185.228.169.11","2a0d:2a00:1::1","2a0d:2a00:2::1")
$DOH = "https://doh.cleanbrowsing.org/doh/adult-filter/"
function P($path,$name,$value){ if(-not(Test-Path $path)){New-Item -Path $path -Force|Out-Null}
  if($value -is [int]){New-ItemProperty -Path $path -Name $name -Value $value -PropertyType DWord -Force|Out-Null}
  else{New-ItemProperty -Path $path -Name $name -Value $value -PropertyType String -Force|Out-Null} }
foreach($a in (Get-NetAdapter -Physical -ErrorAction SilentlyContinue | Where-Object { $_.Status -ne "Disabled" })){
  $cur = (Get-DnsClientServerAddress -InterfaceIndex $a.ifIndex -ErrorAction SilentlyContinue).ServerAddresses
  if((@($cur) -join ",") -ne ($DNS -join ",")){ try{ Set-DnsClientServerAddress -InterfaceIndex $a.ifIndex -ServerAddresses $DNS }catch{} }
}
foreach($ip in $DNS){ try{ Add-DnsClientDohServerAddress -ServerAddress $ip -DohTemplate $DOH -AllowFallbackToUdp $true -AutoUpgrade $true -ErrorAction Stop|Out-Null }catch{} }
P "HKLM:\SOFTWARE\Policies\Google\Chrome" "DnsOverHttpsMode" "secure"
P "HKLM:\SOFTWARE\Policies\Google\Chrome" "DnsOverHttpsTemplates" $DOH
P "HKLM:\SOFTWARE\Policies\Microsoft\Edge" "DnsOverHttpsMode" "secure"
P "HKLM:\SOFTWARE\Policies\Microsoft\Edge" "DnsOverHttpsTemplates" $DOH
P "HKLM:\SOFTWARE\Policies\Mozilla\Firefox\DNSOverHTTPS" "Enabled" 1
P "HKLM:\SOFTWARE\Policies\Mozilla\Firefox\DNSOverHTTPS" "ProviderURL" $DOH
P "HKLM:\SOFTWARE\Policies\Mozilla\Firefox\DNSOverHTTPS" "Locked" 1
'@

if ($Undo) {
  if (-not (Test-Path $LockFile)) { Say "Nothing to undo." Yellow; Read-Host "Press Enter"; exit 0 }
  $lock = Get-Content $LockFile -Raw | ConvertFrom-Json
  $pw = Plain (Read-Host "Adult-filter password (guardian)" -AsSecureString)
  if ((Hash $pw $lock.salt).hash -ne $lock.hash) { Start-Sleep -Seconds 3; Say "Wrong password." Red; Read-Host "Press Enter"; exit 1 }
  Unregister-ScheduledTask -TaskName $TaskName -Confirm:$false -ErrorAction SilentlyContinue
  foreach ($a in (Get-NetAdapter -Physical -ErrorAction SilentlyContinue)) { Set-DnsClientServerAddress -InterfaceIndex $a.ifIndex -ResetServerAddresses }
  foreach ($k in "DnsOverHttpsMode","DnsOverHttpsTemplates") {
    Remove-ItemProperty "HKLM:\SOFTWARE\Policies\Google\Chrome" $k -ErrorAction SilentlyContinue
    Remove-ItemProperty "HKLM:\SOFTWARE\Policies\Microsoft\Edge" $k -ErrorAction SilentlyContinue }
  Remove-Item "HKLM:\SOFTWARE\Policies\Mozilla\Firefox\DNSOverHTTPS" -Recurse -ErrorAction SilentlyContinue
  Remove-Item $Dir -Recurse -Force -ErrorAction SilentlyContinue
  ipconfig /flushdns | Out-Null
  Say "Filter removed." Green; Read-Host "Press Enter to close"; exit 0
}

Say ""; Say "  DABUL's Override - Windows porn filter" Green
Say "  This is for the GUARDIAN to type. Mauricio should look away now."; Say ""

# 1. guardian password
$p1 = Plain (Read-Host "Choose the adult-filter password" -AsSecureString)
$p2 = Plain (Read-Host "Type it again" -AsSecureString)
if ($p1 -ne $p2 -or $p1.Length -lt 8) { Say "Passwords don't match or are shorter than 8 characters. Run again." Red; Read-Host "Press Enter"; exit 1 }
New-Item -ItemType Directory -Path $Dir -Force | Out-Null
(Hash $p1 $null) | ConvertTo-Json | Set-Content $LockFile -Encoding ASCII
Set-Content -Path $Repair -Value $RepairCode -Encoding ASCII
# only SYSTEM and Administrators may touch the folder
icacls $Dir /inheritance:r /grant:r "*S-1-5-18:(OI)(CI)F" "*S-1-5-32-544:(OI)(CI)F" | Out-Null

# 2. apply now
Say "Applying filtered DNS and browser settings..." Cyan
& powershell -NoProfile -ExecutionPolicy Bypass -File $Repair
ipconfig /flushdns | Out-Null

# 3. self-repair task
$action  = New-ScheduledTaskAction -Execute "powershell.exe" -Argument "-NoProfile -WindowStyle Hidden -ExecutionPolicy Bypass -File `"$Repair`""
$t1 = New-ScheduledTaskTrigger -AtStartup
$t2 = New-ScheduledTaskTrigger -Once -At (Get-Date).AddMinutes(1) -RepetitionInterval (New-TimeSpan -Minutes 10) -RepetitionDuration (New-TimeSpan -Days 3650)
$set = New-ScheduledTaskSettingsSet -AllowStartIfOnBatteries -DontStopIfGoingOnBatteries -StartWhenAvailable -ExecutionTimeLimit (New-TimeSpan -Minutes 5)
Register-ScheduledTask -TaskName $TaskName -Action $action -Trigger @($t1, $t2) -Settings $set -User "SYSTEM" -RunLevel Highest -Force | Out-Null

Say ""; Say "Done. Porn sites are now blocked in every browser and app, incognito included." Green
Say "To undo later: run Override-Lock.bat as administrator, type U, and the guardian types the password."
Read-Host "Press Enter to close"
