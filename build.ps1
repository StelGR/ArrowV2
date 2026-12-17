$ErrorActionPreference = 'Stop'

$mavenCommand = Get-Command mvn -ErrorAction SilentlyContinue
if ($mavenCommand) {
    $mavenExecutable = $mavenCommand.Source
} else {
    $jetBrainsRoot = Join-Path $env:ProgramFiles 'JetBrains'
    $bundledMaven = Get-ChildItem -Path $jetBrainsRoot -Filter 'mvn.cmd' -Recurse -ErrorAction SilentlyContinue |
        Where-Object { $_.FullName -match '\\plugins\\maven\\lib\\maven3\\bin\\mvn\.cmd$' } |
        Select-Object -First 1
    if (-not $bundledMaven) {
        throw 'Maven was not found on PATH or in an IntelliJ IDEA installation under Program Files.'
    }
    $mavenExecutable = $bundledMaven.FullName
}

$pluginYmlPath = Join-Path $PSScriptRoot 'src\main\resources\plugin.yml'
$jarPath = Join-Path $PSScriptRoot 'build-target\ArrowV2.jar'
$originalPluginYml = [System.IO.File]::ReadAllText($pluginYmlPath)
$versionMatch = [System.Text.RegularExpressions.Regex]::Match(
    $originalPluginYml,
    '(?m)^version:[ \t]*([a-z]{5})[ \t]*\r?$'
)

if (-not $versionMatch.Success) {
    throw 'plugin.yml must contain a five-letter lowercase version, for example: version: aaaaf'
}

$letters = $versionMatch.Groups[1].Value.ToCharArray()
$position = $letters.Length - 1
while ($position -ge 0 -and $letters[$position] -eq 'z') {
    $letters[$position] = 'a'
    $position--
}
if ($position -lt 0) {
    throw 'The five-letter build code space is exhausted.'
}
$letters[$position] = [char]([int]$letters[$position] + 1)
$nextVersion = -join $letters

$versionStart = $versionMatch.Groups[1].Index
$updatedPluginYml = $originalPluginYml.Substring(0, $versionStart) + $nextVersion +
    $originalPluginYml.Substring($versionStart + $versionMatch.Groups[1].Length)
$utf8NoBom = [System.Text.UTF8Encoding]::new($false)
$buildSucceeded = $false

try {
    [System.IO.File]::WriteAllText($pluginYmlPath, $updatedPluginYml, $utf8NoBom)

    & $mavenExecutable -f (Join-Path $PSScriptRoot 'pom.xml') package -DskipTests
    $mavenExitCode = $LASTEXITCODE
    if ($mavenExitCode -ne 0) {
        throw "Maven package failed with exit code $mavenExitCode. Restored the previous plugin.yml version."
    }
    if (-not (Test-Path -LiteralPath $jarPath)) {
        throw 'Maven completed without producing build-target/ArrowV2.jar. Restored the previous plugin.yml version.'
    }

    $buildSucceeded = $true
    Write-Host "Built build-target/ArrowV2.jar (version $nextVersion)"
} finally {
    if (-not $buildSucceeded) {
        [System.IO.File]::WriteAllText($pluginYmlPath, $originalPluginYml, $utf8NoBom)
    }
}
