param(
    [string]$SdkRoot = "D:\Applications\Code\Android\Sdk",
    [string]$BuildTools = "",
    [string]$Jdk = ""
)

$ErrorActionPreference = 'Continue'
$root = Split-Path -Parent $MyInvocation.MyCommand.Path
[xml]$manifestXml = Get-Content -Raw (Join-Path $root 'AndroidManifest.xml')
$versionName = [string]$manifestXml.manifest.versionName
$versionCode = [string]$manifestXml.manifest.versionCode
$modulePropPath = Join-Path $root 'magisk-module\module.prop'
$moduleProp = Get-Content -Raw $modulePropPath
if ($moduleProp -notmatch "(?m)^version=$([regex]::Escape($versionName))$" -or
    $moduleProp -notmatch "(?m)^versionCode=$([regex]::Escape($versionCode))$") {
    throw "version mismatch: manifest=$versionName/$versionCode module.prop mismatch"
}
$buildInfoPath = Join-Path $root 'src\com\ustb\v6free\BuildInfo.java'
$buildInfo = Get-Content -Raw $buildInfoPath
if ($buildInfo -notmatch ('VERSION\s*=\s*"' + [regex]::Escape($versionName) + '"')) {
    throw "version mismatch: BuildInfo.java != $versionName"
}
if ($BuildTools -eq "") { $BuildTools = Join-Path $SdkRoot 'build-tools\34.0.0' }
if ($Jdk -eq "") {
    $defaultJdk = 'D:\Applications\Code\Java\Java21'
    if (Test-Path -LiteralPath $defaultJdk) { $Jdk = $defaultJdk }
}
if ($Jdk -ne "") {
    $javaExe = Join-Path $Jdk 'bin\java.exe'
    $javacExe = Join-Path $Jdk 'bin\javac.exe'
    $keytoolExe = Join-Path $Jdk 'bin\keytool.exe'
    $jarExe = Join-Path $Jdk 'bin\jar.exe'
} else {
    $javaExe = (Get-Command java).Source
    $javacExe = (Get-Command javac).Source
    $keytoolExe = (Get-Command keytool).Source
    $jarExe = (Get-Command jar).Source
}
$platform = Join-Path $SdkRoot 'platforms\android-34\android.jar'
$bt = Join-Path $BuildTools 'aapt2.exe'
if (-not (Test-Path $bt)) { throw "aapt2 not found: $bt" }
if (-not (Test-Path $javaExe)) { throw "java not found: $javaExe" }

$build = Join-Path $root 'build'
$dist = Join-Path $root 'dist'
$outApk = Join-Path $dist "USTB-V6-$versionName.apk"
$outZip = Join-Path $dist "USTBV6-HotspotKeepalive-v$versionName.zip"
Remove-Item -Recurse -Force $build, $dist -ErrorAction SilentlyContinue
New-Item -ItemType Directory -Force -Path $dist | Out-Null

Write-Host '== javac =='
$srcFiles = Get-ChildItem -Recurse -Filter *.java -Path (Join-Path $root 'src') | ForEach-Object { $_.FullName }
$classes = Join-Path $build 'classes'
New-Item -ItemType Directory -Force -Path $classes | Out-Null
& $javacExe -encoding UTF-8 -Xlint:-options -source 8 -target 8 -classpath $platform -d $classes $srcFiles 2>&1 | Out-Null
if ($LASTEXITCODE -ne 0) { throw 'javac failed' }

Write-Host '== dex =='
$dexDir = Join-Path $build 'dex'
New-Item -ItemType Directory -Force -Path $dexDir | Out-Null
$d8Jar = Join-Path $BuildTools 'lib\d8.jar'
& $javaExe -Xmx1g -cp $d8Jar com.android.tools.r8.D8 --release --lib $platform --output $dexDir (Get-ChildItem -Recurse -Filter *.class -Path $classes | ForEach-Object { $_.FullName }) 2>&1 | Out-Null
if ($LASTEXITCODE -ne 0) { throw 'd8 failed' }
Copy-Item (Join-Path $dexDir 'classes.dex') (Join-Path $build 'classes.dex') -Force

Write-Host '== resources =='
& $bt compile --dir (Join-Path $root 'res') -o (Join-Path $build 'resources.zip') 2>&1 | Out-Null
if ($LASTEXITCODE -ne 0) { throw 'aapt2 compile failed' }
& $bt link -o (Join-Path $build 'base.apk') -I $platform --manifest (Join-Path $root 'AndroidManifest.xml') --min-sdk-version 26 --target-sdk-version 34 --auto-add-overlay -R (Join-Path $build 'resources.zip') 2>&1 | Out-Null
if ($LASTEXITCODE -ne 0) { throw 'aapt2 link failed' }

Write-Host '== add dex =='
Add-Type -AssemblyName System.IO.Compression
Add-Type -AssemblyName System.IO.Compression.FileSystem
$zipPath = Join-Path $build 'base.apk'
$archive = [System.IO.Compression.ZipFile]::Open($zipPath, [System.IO.Compression.ZipArchiveMode]::Update)
$entry = $archive.CreateEntry('classes.dex', [System.IO.Compression.CompressionLevel]::Optimal)
$entryStream = $entry.Open()
$fileStream = [System.IO.File]::OpenRead((Join-Path $build 'classes.dex'))
$fileStream.CopyTo($entryStream)
$fileStream.Dispose()
$entryStream.Dispose()
$archive.Dispose()

Write-Host '== align & sign =='
$keystore = Join-Path $root 'debug.keystore'
if (-not (Test-Path $keystore)) {
    & $keytoolExe -genkeypair -keystore $keystore -storepass v6free123 -keypass v6free123 -alias v6free -keyalg RSA -keysize 2048 -validity 10000 -dname 'CN=V6Free,O=V6Free,C=CN' 2>&1 | Out-Null
}
$zipalign = Join-Path $BuildTools 'zipalign.exe'
& $zipalign -f 4 $zipPath (Join-Path $build 'aligned.apk') 2>&1 | Out-Null
$apksignerJar = Join-Path $BuildTools 'lib\apksigner.jar'
& $javaExe -jar $apksignerJar sign --ks $keystore --ks-pass pass:v6free123 --key-pass pass:v6free123 --out $outApk (Join-Path $build 'aligned.apk') 2>&1 | Out-Null
if (-not (Test-Path $outApk)) { throw 'apk signing failed' }

Write-Host '== hotspot helper =='
$helperBuild = Join-Path $build 'hotspot-helper'
$helperClasses = Join-Path $helperBuild 'classes'
$helperDex = Join-Path $helperBuild 'dex'
$helperJar = Join-Path $helperBuild 'hotspot_helper.jar'
New-Item -ItemType Directory -Force -Path $helperClasses, $helperDex | Out-Null
$helperSources = Get-ChildItem -Recurse -Filter *.java -Path (Join-Path $root 'magisk-module\src') |
    ForEach-Object { $_.FullName }
& $javacExe -encoding UTF-8 -Xlint:-options -source 8 -target 8 -classpath $platform -d $helperClasses $helperSources 2>&1 | Out-Null
if ($LASTEXITCODE -ne 0) { throw 'hotspot helper javac failed' }
& $javaExe -Xmx1g -cp $d8Jar com.android.tools.r8.D8 --release --output $helperDex `
    (Get-ChildItem -Recurse -Filter *.class -Path $helperClasses | ForEach-Object { $_.FullName }) 2>&1 | Out-Null
if ($LASTEXITCODE -ne 0) { throw 'hotspot helper d8 failed' }
& $jarExe cfM $helperJar -C $helperDex .
if ($LASTEXITCODE -ne 0) { throw 'hotspot helper jar failed' }

Write-Host '== magisk module zip =='
$moduleSrc = Join-Path $root 'magisk-module'
$moduleTmp = Join-Path $build 'module'
New-Item -ItemType Directory -Force -Path (Join-Path $moduleTmp 'bin') | Out-Null
$rulesOut = Join-Path $moduleTmp 'etc\rules'
New-Item -ItemType Directory -Force -Path $rulesOut | Out-Null
$ruleAssets = @(
    'geoip-cn.srs',
    'geosite-cn.srs',
    'geosite-category-ads-all.srs',
    'adblockfilters.srs',
    'anti-ad.srs'
)
foreach ($ruleAsset in $ruleAssets) {
    $rulePath = Join-Path $root "assets\$ruleAsset"
    if (-not (Test-Path -LiteralPath $rulePath)) {
        throw "missing rule asset: $rulePath"
    }
}
Copy-Item -Path (Join-Path $moduleSrc '*') -Destination $moduleTmp -Recurse -Force
Copy-Item (Join-Path $root 'assets\geoip-cn.srs') (Join-Path $rulesOut 'geoip-cn.srs') -Force
Copy-Item (Join-Path $root 'assets\geosite-cn.srs') (Join-Path $rulesOut 'geosite-cn.srs') -Force
Copy-Item (Join-Path $root 'assets\geosite-category-ads-all.srs') (Join-Path $rulesOut 'geosite-category-ads-all.srs') -Force
Copy-Item (Join-Path $root 'assets\adblockfilters.srs') (Join-Path $rulesOut 'adblockfilters.srs') -Force
Copy-Item (Join-Path $root 'assets\anti-ad.srs') (Join-Path $rulesOut 'anti-ad.srs') -Force
Copy-Item (Join-Path $root 'RULES-SOURCES.md') (Join-Path $rulesOut 'SOURCES.md') -Force
Copy-Item $helperJar (Join-Path $moduleTmp 'bin\hotspot_helper.jar') -Force
Push-Location $moduleTmp
if (Test-Path $outZip) { Remove-Item $outZip -Force }
# NOTE: PowerShell's Compress-Archive uses backslash separators inside the zip, which
# Magisk's Linux unzip treats as a literal file name (e.g. "bin\helper.jar") instead of a
# "bin/" directory.  Use the Java jar tool instead so entries use forward slashes.
& $jarExe cfM $outZip -C $moduleTmp .
if ($LASTEXITCODE -ne 0) { throw 'module zip failed' }
Pop-Location
Write-Host "APK: $outApk"
Write-Host "ZIP: $outZip"
Write-Host 'BUILD OK'
