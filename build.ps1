$ErrorActionPreference="Stop"
Set-Location $PSScriptRoot
if(!$env:JAVA_HOME -or !$env:ANDROID_HOME){throw 'Set JAVA_HOME and ANDROID_HOME'}
$j=Join-Path $env:JAVA_HOME 'bin'
$b=Join-Path $env:ANDROID_HOME 'build-tools/36.0.0'
$a=Join-Path $env:ANDROID_HOME 'platforms/android-34/android.jar'
function Invoke-BuildStep($tool, [string[]]$arguments){
    & $tool @arguments
    if($LASTEXITCODE -ne 0){throw "Failed $tool"}
}
$dir="out\build-"+[Guid]::NewGuid().ToString("N").Substring(0,8)
New-Item -ItemType Directory -Force "$dir\classes","$dir\test"|Out-Null
Invoke-BuildStep "$j\javac.exe" @('-encoding','UTF-8','-Xlint:-options','--release','8','-d',"$dir\test",'src/Batch.java','TestBatch.java')
Invoke-BuildStep "$j\java.exe" @('-ea','-cp',"$dir\test",'local.list.archiver.TestBatch')
Invoke-BuildStep "$j\javac.exe" @('-encoding','UTF-8','-Xlint:-options','--release','8','-classpath',$a,'-d',"$dir\classes",'src/Main.java','src/Reader.java','src/Batch.java','src/Screen.java','src/Usb.java','src/Covers.java')
Invoke-BuildStep "$j\jar.exe" @('cf',"$dir\app.jar",'-C',"$dir\classes",'.')
Invoke-BuildStep "$j\java.exe" @('-cp',"$b\lib\d8.jar",'com.android.tools.r8.D8','--lib',$a,'--min-api','26','--output',$dir,"$dir\app.jar")
Invoke-BuildStep "$b\aapt.exe" @('package','-f','-M','AndroidManifest.xml','-S','res','-I',$a,'-F',"$dir\app.apk")
Push-Location $dir
try{Invoke-BuildStep "$b\aapt.exe" @('add','app.apk','classes.dex')}finally{Pop-Location}
Invoke-BuildStep "$b\zipalign.exe" @('-f','4',"$dir\app.apk","$dir\aligned.apk")
$keyDir=Join-Path $PSScriptRoot 'out\signing'
New-Item -ItemType Directory -Force $keyDir|Out-Null
$ks=Join-Path $keyDir 'sign.p12'
$secret=Join-Path $keyDir 'key.dpapi'
if(Test-Path $ks){
  $sec=Get-Content $secret -Raw|ForEach-Object {ConvertTo-SecureString $_.Trim()}
  $env:LOCAL_APK_KEY=([Net.NetworkCredential]::new('reader',$sec)).Password
}else{
  $env:LOCAL_APK_KEY=[guid]::NewGuid().ToString("N")
  ConvertTo-SecureString $env:LOCAL_APK_KEY -AsPlainText -Force|ConvertFrom-SecureString|Set-Content -Encoding Ascii $secret
}
try{
 if(!(Test-Path $ks)){
  Invoke-BuildStep "$j\keytool.exe" @('-genkeypair','-keystore',$ks,'-storepass:env','LOCAL_APK_KEY','-alias','reader','-keyalg','RSA','-keysize','2048','-validity','3650','-dname','CN=Local List Archiver')
 }
 Invoke-BuildStep "$j\java.exe" @('-jar',"$b\lib\apksigner.jar",'sign','--ks',$ks,'--ks-pass','env:LOCAL_APK_KEY','--out',"$dir\reader.apk","$dir\aligned.apk")
}finally{$env:LOCAL_APK_KEY=$null}
$apk="$dir\reader.apk"
Invoke-BuildStep "$j\java.exe" @('-jar',"$b\lib\apksigner.jar",'verify','--verbose','--print-certs',$apk)
$permissions=Invoke-BuildStep "$b\aapt.exe" @('dump','permissions',$apk)
$permissions
if($permissions -match 'uses-permission|android.permission.INTERNET'){throw 'Permission check failed'}
$manifest=Invoke-BuildStep "$b\aapt.exe" @('dump','xmltree',$apk,'AndroidManifest.xml')
if($manifest -match 'uses-permission|android.permission.INTERNET'){throw 'Unsafe manifest'}
$xml=Invoke-BuildStep "$b\aapt.exe" @('dump','xmltree',$apk,'res/xml/service.xml')
$xml
foreach($att in 'canPerformGestures','canRetrieveWindowContent','canTakeScreenshot'){
 if(!($xml -match "$att.*0xffffffff")){throw "$att missing"}
}
if(!($xml -match 'local.list.archiver')){throw 'Package filter missing'}
if(Get-ChildItem src -Filter *.java | Select-String 'performAction\s*\(|performGlobalAction\s*\(|ACTION_CLICK|java\.net\.|takeScreenshot\s*\('){throw 'Prohibited capability in source'}
Copy-Item $apk out/list-archiver.apk -Force
Get-FileHash out/list-archiver.apk|Format-List
