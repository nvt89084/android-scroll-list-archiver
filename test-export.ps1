$ErrorActionPreference='Stop'
$root=Join-Path $PSScriptRoot ('out/test-'+[guid]::NewGuid())
function Write-Sample([int]$part,[string[]]$titles){
 $dir=Join-Path $root "list_12_20000101_000000_00$part"
 New-Item -ItemType Directory $dir|Out-Null
 $n=0
 $titles|ForEach-Object{
  $n++
  [pscustomobject]@{序号=$n;列表=12;标题=$_;是否疑似截断='否';采集时间='T';封面相对路径=''}
 }|Export-Csv "$dir/items.csv" -Encoding utf8BOM
}
Write-Sample 1 @('A','B','C')
Write-Sample 2 @('B','C','<script>unsafe()</script>')
Write-Sample 3 @('=2','E')
& "$PSScriptRoot/archive.ps1" -Root $root
$j=Get-Content "$root/archive.json" -Raw|ConvertFrom-Json
if($j.count -ne 6 -or $j.warnings.Count -ne 1 -or $j.lists.'12'[3].order -ne 4){throw 'merge'}
if((Get-Content "$root/gallery.html" -Raw) -notmatch '&lt;script&gt;unsafe'){throw 'escaping'}
if((Import-Csv "$root/archive.csv")[4].title -ne "'=2"){throw 'formula'}
if(([IO.File]::ReadAllBytes("$root/archive.csv")[0..2] -join ',') -ne '239,187,191'){throw 'BOM'}
'PASS export, resume, warning, HTML escaping, formula and BOM'
