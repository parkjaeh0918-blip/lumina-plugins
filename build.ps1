# Builds one jar per plugin into out/ using only the JDK (javac + jar).
#
# Usage:  .\build.ps1 [-Libs <folder>] [-Only <PluginName>]
#   -Libs  folder with the Paper API jars (copy a Paper server's "libraries" folder here after its first start)
#          and, for some plugins, the jars of the plugins they use (floodgate). Default: libs
#   -Only  build just one plugin, e.g. -Only LuminaWeather
# Needs JDK 25 or newer on PATH (javac, jar); the Paper 26.1 API jars are Java 25 class files. Output runs on Java 21+.
param([string]$Libs = "libs", [string]$Only = "")
$ErrorActionPreference = "Continue"
$root = $PSScriptRoot
if (-not [IO.Path]::IsPathRooted($Libs)) { $Libs = Join-Path $root $Libs }
if (-not (Test-Path $Libs)) { Write-Host "libs folder not found: $Libs (see README)"; exit 1 }
$cp = (Get-ChildItem $Libs -Recurse -Filter *.jar | ForEach-Object { $_.FullName }) -join [IO.Path]::PathSeparator
$out = Join-Path $root "out"; New-Item -ItemType Directory -Force $out | Out-Null
$tmp = Join-Path $root "out\.classes"
$ok = @(); $bad = @()
foreach ($dir in Get-ChildItem (Join-Path $root "plugins") -Directory) {
    $name = $dir.Name
    if ($Only -and $name -ne $Only) { continue }
    $srcDirs = @(Join-Path $dir.FullName "src")
    $req = Join-Path $dir.FullName "requires.txt"
    if (Test-Path $req) { foreach ($r in Get-Content $req) { if ($r.Trim()) { $srcDirs += (Join-Path $root "plugins\$($r.Trim())\src") } } }
    $files = foreach ($s in $srcDirs) { Get-ChildItem $s -Recurse -Filter *.java | ForEach-Object { '"' + ($_.FullName -replace '\\', '/') + '"' } }
    $cls = Join-Path $tmp $name
    if (Test-Path $cls) { Remove-Item -Recurse -Force $cls }
    New-Item -ItemType Directory -Force $cls | Out-Null
    $argFile = Join-Path $tmp "$name.args"
    @("-encoding", "UTF-8", "--release", "21", "-nowarn", "-proc:none", "-cp", ('"' + ($cp -replace '\\', '/') + '"'), "-d", ('"' + ($cls -replace '\\', '/') + '"')) + $files | Set-Content -Encoding ascii $argFile
    cmd /c "javac `"@$argFile`" > `"$(Join-Path $tmp "$name.log")`" 2>&1"
    if ($LASTEXITCODE -ne 0) { $bad += $name; Write-Host "FAIL  $name  (see out\.classes\$name.log)"; continue }
    Copy-Item -Path (Join-Path $dir.FullName "resources\*") -Destination $cls -Recurse -Force
    $ver = "dev"
    $yml = Join-Path $dir.FullName "resources\plugin.yml"
    if (Test-Path $yml) { $m = Select-String -Path $yml -Pattern '^version:\s*["'']?([^"''\s]+)' | Select-Object -First 1; if ($m) { $ver = $m.Matches[0].Groups[1].Value } }
    $jarPath = Join-Path $out "$name-$ver.jar"
    & jar --create --file $jarPath -C $cls .
    if ($LASTEXITCODE -ne 0) { $bad += $name; Write-Host "FAIL  $name  (jar)"; continue }
    $ok += $name; Write-Host "OK    $name -> out\$name-$ver.jar"
}
Write-Host ""
Write-Host ("built: {0}  failed: {1}" -f $ok.Count, $bad.Count)
if ($bad.Count) { Write-Host ("failed: " + ($bad -join ", ")); exit 1 }
