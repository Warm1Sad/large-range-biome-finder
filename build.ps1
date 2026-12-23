param(
    [string]$JavaHome = "",
    [string]$Toolchain = ""
)

$ErrorActionPreference = "Stop"
$root = Split-Path -Parent $MyInvocation.MyCommand.Path
$build = Join-Path $root "build"
$classes = Join-Path $build "classes"
$nativeOut = Join-Path $build "native"
$cubiomes = Join-Path $root "third_party\cubiomes"
$dist = Join-Path $root "dist"
$jarName = "大范围群系查找器-1.4.0.jar"

if ($JavaHome) {
    $javac = Join-Path $JavaHome "bin\javac.exe"
    $jar = Join-Path $JavaHome "bin\jar.exe"
    if (-not (Test-Path -LiteralPath $javac)) { throw "javac.exe not found under -JavaHome: $JavaHome" }
} else {
    $javac = (Get-Command javac.exe -ErrorAction Stop).Source
    $jar = (Get-Command jar.exe -ErrorAction Stop).Source
}
if ($Toolchain) {
    $env:PATH = "$Toolchain;$env:PATH"
}
$gcc = (Get-Command gcc.exe -ErrorAction Stop).Source
$gpp = (Get-Command g++.exe -ErrorAction Stop).Source

New-Item -ItemType Directory -Force -Path $classes, $nativeOut, $dist | Out-Null

function Invoke-Native {
    param([string]$Exe, [string[]]$Arguments)
    & $Exe @Arguments
    if ($LASTEXITCODE -ne 0) { throw "Command failed ($LASTEXITCODE): $Exe $($Arguments -join ' ')" }
}

# Keep the third_party C translation units on the baseline x86-64 codegen path;
# this preserves the exact floating-point behavior of the pinned Cubiomes code.
$cFlags = @("-std=c11", "-O3", "-fwrapv", "-DNDEBUG", "-D_WIN32", "-DBHF_263_ONLY", "-I$cubiomes")
$cSources = @("generator.c", "layers.c", "biomenoise.c", "biomes.c", "noise.c", "terrainnoise.c", "util.c", "sin.c", "xrms.c")
$objects = @()
foreach ($name in $cSources) {
    $obj = Join-Path $nativeOut ($name -replace '\.c$', '.o')
    Invoke-Native $gcc ($cFlags + @("-c", (Join-Path $cubiomes $name), "-o", $obj))
    $objects += $obj
}
foreach ($name in @("BiomeFastNN.c", "BiomeHintedFast.c")) {
    $obj = Join-Path $nativeOut ($name -replace '\.c$', '.o')
    Invoke-Native $gcc ($cFlags + @("-c", (Join-Path $root "native\$name"), "-o", $obj))
    $objects += $obj
}
$wrapperObj = Join-Path $nativeOut "FinderNative.o"
Invoke-Native $gpp (@("-std=c++17", "-O3", "-fwrapv", "-march=native", "-DNDEBUG", "-D_WIN32", "-I$cubiomes",
    "-c", (Join-Path $root "native\FinderNative.cpp"), "-o", $wrapperObj))
$objects += $wrapperObj

$dll = Join-Path $nativeOut "biome_finder_native.dll"
Invoke-Native $gpp (@("-shared", "-static-libgcc", "-static-libstdc++", "-march=native", "-o", $dll) + $objects + @("-lwinpthread"))

$javaFiles = @(Get-ChildItem -LiteralPath (Join-Path $root "src\biomefinder") -Filter "*.java" | ForEach-Object { $_.FullName })
Invoke-Native $javac (@("-encoding", "UTF-8", "-d", $classes) + $javaFiles)
New-Item -ItemType Directory -Force -Path (Join-Path $classes "native"), (Join-Path $classes "META-INF") | Out-Null
Copy-Item -LiteralPath $dll -Destination (Join-Path $classes "native\biome_finder_native.dll") -Force
Copy-Item -Path (Join-Path $root "packaging\META-INF\*") -Destination (Join-Path $classes "META-INF") -Force

$outJar = Join-Path $dist $jarName
if (Test-Path -LiteralPath $outJar) { Remove-Item -LiteralPath $outJar -Force }
Invoke-Native $jar @("cfm", $outJar, (Join-Path $root "packaging\MANIFEST.MF"), "-C", $classes, ".")
Write-Host "Built: $outJar"
Get-FileHash -LiteralPath $outJar -Algorithm SHA256
