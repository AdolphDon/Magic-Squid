param(
    [Parameter(Mandatory = $true)][string]$SdkTools,
    [Parameter(Mandatory = $true)][string]$PlatformJar,
    [Parameter(Mandatory = $true)][string]$Java8,
    [Parameter(Mandatory = $true)][string]$Java17,
    [Parameter(Mandatory = $true)][string]$TagLibrary,
    [Parameter(Mandatory = $true)][string]$OutputApk
)

$ErrorActionPreference = 'Stop'
$project = $PSScriptRoot
$build = Join-Path $project 'build'
$classes = Join-Path $build 'classes'
$dex = Join-Path $build 'dex'
$env:JAVA_HOME = $Java17

function Run([string]$Program, [string[]]$ArgsList) {
    & $Program @ArgsList
    if ($LASTEXITCODE -ne 0) { throw "$Program exited with code $LASTEXITCODE" }
}

New-Item -ItemType Directory -Force -Path $build,$classes,$dex | Out-Null
foreach ($directory in @($classes, $dex)) {
    $resolved = (Resolve-Path -LiteralPath $directory).Path
    if (!$resolved.StartsWith("$build\", [StringComparison]::OrdinalIgnoreCase)) {
        throw "Unexpected compiler output path: $resolved"
    }
    Get-ChildItem -LiteralPath $resolved -Recurse -File | ForEach-Object {
        Remove-Item -LiteralPath $_.FullName
    }
}
$utf8 = [System.Text.UTF8Encoding]::new($false)
$main = Join-Path $project 'src\main'
Run "$SdkTools\aapt2.exe" @('compile','--dir',"$main\res",'-o',"$build\res.zip")
$unsigned = Join-Path $build 'unsigned.apk'
Run "$SdkTools\aapt2.exe" @('link','-I',$PlatformJar,'--manifest',"$main\AndroidManifest.xml",'-A',"$main\assets",
    '--java',$build,'-o',$unsigned,"$build\res.zip")
$resourceIds = Join-Path $build 'com\localmusic\importer\R.java'
$sources = @(Get-ChildItem -LiteralPath (Join-Path $main 'java') -Recurse -Filter '*.java' |
    Where-Object { $_.Name -notlike '*Check.java' } |
    ForEach-Object FullName)
Run "$Java8\bin\javac.exe" (@('-encoding','UTF-8','-source','8','-target','8','-classpath',"$PlatformJar;$TagLibrary",'-d',$classes,$resourceIds) + $sources)

$compiledClasses = Join-Path $build 'classes.jar'
Run "$Java8\bin\jar.exe" @('cf',$compiledClasses,'-C',$classes,'.')
Run "$SdkTools\d8.bat" @('--lib',$PlatformJar,'--min-api','29','--output',$dex,$compiledClasses,$TagLibrary)
Run "$Java8\bin\jar.exe" @('uf',$unsigned,'-C',$dex,'classes.dex')
$aligned = Join-Path $build 'aligned.apk'
Run "$SdkTools\zipalign.exe" @('-f','4',$unsigned,$aligned)

$keyStore = Join-Path $build 'local-signing.p12'
if (!(Test-Path -LiteralPath $keyStore)) {
    $secret = [Guid]::NewGuid().ToString('N')
    [IO.File]::WriteAllText((Join-Path $build 'local-signing.txt'), $secret, $utf8)
    Run "$Java17\bin\keytool.exe" @('-genkeypair','-keystore',$keyStore,'-storetype','PKCS12','-storepass',$secret,
        '-alias','music-import','-keyalg','RSA','-keysize','3072','-validity','10000','-dname','CN=Music Import Local Builds')
}
$passfile = Join-Path $build 'local-signing.txt'
Run "$SdkTools\apksigner.bat" @('sign','--v2-signing-enabled','true','--ks',$keyStore,'--ks-key-alias','music-import','--ks-pass',"file:$passfile",'--out',$OutputApk,$aligned)
Run "$SdkTools\apksigner.bat" @('verify','--verbose',$OutputApk)
