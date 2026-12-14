param(
 [Parameter(Mandatory)][ValidateRange(1,999999)][int]$ListId,
 [ValidatePattern('^[a-zA-Z0-9_.-]+$')][string]$Serial,
 [string]$Root=(Join-Path $HOME 'Download/ListArchiverExport')
)
$ErrorActionPreference='Stop'
$adb=if($env:ANDROID_HOME){Join-Path $env:ANDROID_HOME 'platform-tools/adb.exe'}else{(Get-Command adb.exe).Source}
$devices=@(& $adb devices -l | ForEach-Object {
 if($_ -match '^([a-zA-Z0-9_.-]+)\s+device\s+' -and $_ -notmatch '^emulator-'){($_ -split '\s+')[0]}
})
if(!$Serial -and $devices.Count -eq 1){$Serial=$devices[0]}
if(!$Serial -or $Serial -cnotin $devices){throw 'Select a connected device with -Serial'}
$base=[IO.Path]::GetFullPath($Root,(Get-Location).Path)
$dir=Join-Path $base ("list_"+$ListId+"_"+(Get-Date -Format 'yyyyMMdd_HHmmss_fff'))
New-Item -ItemType Directory -Path "$dir\covers"|Out-Null
$csv="$dir\items.csv"
$proc=[Diagnostics.Process]::new()
$proc.StartInfo.FileName=$adb
$proc.StartInfo.Arguments="-s $serial exec-out content read --user 0 --uri content://local.list.archiver.usb/collect/$ListId"
$proc.StartInfo.UseShellExecute=$false
$proc.StartInfo.RedirectStandardOutput=$true
$proc.StartInfo.CreateNoWindow=$true
[void]$proc.Start()
$timer=[Diagnostics.Stopwatch]::StartNew()
"Output $dir"
try{
 while($timer.Elapsed.TotalSeconds -lt 7200){
  $op=$proc.StandardOutput.ReadLineAsync()
  if(!$op.Wait(33000)){throw 'USB timeout'}
  $line=$op.Result
  if($null -eq $line){break}
  if($line -match '^(info|csv|\d{4,6}\.jpg) ([a-zA-Z0-9+/=]+)$'){
    $name=$Matches[1];$bytes=[Convert]::FromBase64String($Matches[2])
    if($name -eq 'info'){$msg=[Text.Encoding]::UTF8.GetString($bytes);$msg|Tee-Object -FilePath "$dir\status.txt" -Append}
    elseif($name -eq 'csv'){
     [IO.File]::WriteAllBytes("$csv.part",$bytes);[IO.File]::Move("$csv.part",$csv,$true)
    }else{
     if($bytes.Length -lt 100 -or $bytes[0] -ne 255 -or $bytes[1] -ne 216 -or $bytes[-1] -ne 217){throw 'JPEG invalid'}
     [IO.File]::WriteAllBytes("$dir\covers\$name",$bytes)
    }
  }elseif($line -match 'Exception|Error|usage|Unknown|permission|denied'){Write-Output $line.Substring(0,[Math]::Min(260,$line.Length))}
 }
}finally{if(!$proc.HasExited){$proc.Kill()};$proc.Dispose()}
if(!(Test-Path $csv)){throw "No records received. Check phone authorization, service and title."}
& "$PSScriptRoot/archive.ps1" -Root $base
