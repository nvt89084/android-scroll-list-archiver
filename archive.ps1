param([string]$Root=(Join-Path $HOME 'Download/ListArchiverExport'))
$ErrorActionPreference='Stop'
$sets=@{}
$notes=[Collections.Generic.List[string]]::new()
$cards=[Text.StringBuilder]::new()
$flat=[Collections.Generic.List[object]]::new()
function Encode-Html([string]$s){[Net.WebUtility]::HtmlEncode($s)}
function Protect-Cell([string]$s){
 if($s -match '^\s*[=+@-]'){return "'"+$s}
 return $s
}
function Find-Overlap($old,$part){
 # Only a continuous suffix/prefix with two named anchors can establish a seam.
 for($m=[Math]::Min($old.Count,$part.Count);$m -ge 2;$m--){
  $anchors=0
  for($u=0;$u -lt $m;$u++){
   $a=$old[$old.Count-$m+$u];$b=$part[$u]
   if($a.title -cne $b.title){break}
   if($a.title){$anchors++}
  }
  if($u -eq $m -and $anchors -ge 2){return $m}
 }
 return 0
}
$dirs=Get-ChildItem -LiteralPath $Root -Directory -Filter 'list_*' | Sort-Object Name
foreach($dir in $dirs){
 if($dir.Name -notmatch '^list_([1-9]\d{0,5})_\d{8}_\d{6}_\d{3}$'){continue}
 $id=$Matches[1]
 $path=Join-Path $dir.FullName 'items.csv'
 if(!(Test-Path -LiteralPath $path)){continue}
 $part=[Collections.Generic.List[object]]::new()
 foreach($r in Import-Csv -LiteralPath $path -Encoding utf8){
  if($r.列表 -cne $id -or $r.序号 -notmatch '^\d+$'){throw "Invalid input in $($dir.Name)"}
  $p=$r.封面相对路径
  $cover=''
  if($p -cmatch '^covers/[0-9]{4,6}\.jpg$' -and (Test-Path -LiteralPath (Join-Path $dir.FullName $p) -PathType Leaf)){
   $cover=$dir.Name+'/'+$p
  }
  if(!$r.标题 -and !$cover){$notes.Add("$($dir.Name) #$($r.序号) 无标题及图片");continue}
  $part.Add([pscustomobject]@{list=$id;order=0;title=$r.标题;cover=$cover;truncated=($r.是否疑似截断 -eq '是');time=$r.采集时间;source=$dir.Name})
 }
 if(!$part.Count){continue}
 if(!$sets.ContainsKey($id)){$sets[$id]=[Collections.Generic.List[object]]::new()}
 $old=$sets[$id]
 $overlap=Find-Overlap $old $part
 if($old.Count -and !$overlap){$notes.Add("$($dir.Name) 无可靠连续重叠，已原样追加，请核对重复及遗漏")}
 $start=$old.Count-$overlap
 for($i=0;$i -lt $part.Count;$i++){
  $row=$part[$i]
  if($i -lt $overlap){
   $existing=$old[$start+$i]
   if(!$existing.cover -and $row.cover){$existing.cover=$row.cover}
  }else{
   $row.order=$old.Count+1
   $old.Add($row)
  }
 }
}
$report=@('# 本地列表归档','', '列表 | 条目 | 有图 | 疑似截断','---|---:|---:|---:')
foreach($id in ($sets.Keys|Sort-Object {[int]$_})){
 $pics=0;$cuts=0
 foreach($r in $sets[$id]){
  $flat.Add($r)
  $label=if($r.title){Encode-Html $r.title}else{'仅封面'}
  $img=if($r.cover){$pics++;'<img loading="lazy" alt="封面" data-src="'+(Encode-Html $r.cover)+'">'}else{'<span>暂无封面</span>'}
  if($r.truncated){$cuts++}
  [void]$cards.AppendLine(('<article data-f="'+$id+'" data-m="'+[int](!$r.title)+'" data-t="'+[int]$r.truncated+'" data-p="'+[int](!$r.cover)+'"><button>'+$img+'<b>'+$id+' / '+$r.order+'</b></button><h2>'+$label+'</h2></article>'))
 }
 $report+="|$id|$($sets[$id].Count)|$pics|$cuts|"
}
if(!$flat.Count){throw 'No usable records'}
$flat|Select-Object list,order,@{n='title';e={Protect-Cell $_.title}},cover,truncated,@{n='time';e={Protect-Cell $_.time}},source|Export-Csv "$Root/archive.csv" -Encoding utf8BOM
[ordered]@{count=$flat.Count;lists=$sets;warnings=$notes}|ConvertTo-Json -Depth 6|Set-Content "$Root/archive.json" -Encoding utf8
$template=Get-Content -LiteralPath "$PSScriptRoot/gallery.html.in" -Raw
$template.Replace('CARDS_HERE',$cards.ToString())|Set-Content "$Root/gallery.html" -Encoding utf8
$report+=@('','按可见文字合并，未验证平台唯一标识或全量完整性。')+$notes.ToArray()
$report|Set-Content "$Root/audit_report.md" -Encoding utf8
"Records=$($flat.Count) warnings=$($notes.Count)"
