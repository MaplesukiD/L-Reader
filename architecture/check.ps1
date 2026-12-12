param(
    [string]$Root = (Resolve-Path "$PSScriptRoot\..").Path
)

$ErrorActionPreference = 'Stop'
$config = Get-Content (Join-Path $PSScriptRoot 'allowed-dependencies.json') -Raw | ConvertFrom-Json
$allowed = @{}
foreach ($p in $config.allowedProjectDependencies.PSObject.Properties) {
    $allowed[$p.Name] = @($p.Value)
}

$failures = New-Object System.Collections.Generic.List[string]

if (@($config.legacyModulesToDelete).Count -gt 0) {
    $failures.Add("legacy modules still declared: $($config.legacyModulesToDelete -join ', ')")
}
Get-ChildItem $Root -Directory -Filter 'lib-*' | ForEach-Object {
    $failures.Add("legacy module directory still exists: $($_.Name)")
}

# 1. Declared project dependencies must be in the allow-list.
foreach ($module in $config.productModules) {
    $relative = $module.TrimStart(':').Replace(':', '/')
    $buildFile = Join-Path $Root "$relative/build.gradle.kts"
    if (-not (Test-Path $buildFile)) {
        $buildFile = Join-Path $Root "$relative/build.gradle"
    }
    if (-not (Test-Path $buildFile)) {
        $failures.Add("missing build file: $module")
        continue
    }
    $text = Get-Content $buildFile -Raw
    $declared = [regex]::Matches($text, 'project\("(:[^"]+)"\)') |
        ForEach-Object { $_.Groups[1].Value } |
        Sort-Object -Unique
    $allowedForModule = @($allowed[$module])
    foreach ($dep in $declared) {
        if ($allowedForModule -notcontains $dep) {
            $failures.Add("dependency not allowed: $module -> $dep")
        }
    }
}

# 2. Pure modules must not import Android/Compose/Room/app/legacy.
$pure = @(
    'core/model', 'core/text', 'core/common', 'core/diagnostics',
    'core/data-api', 'core/audio-api', 'core/tts-api', 'core/update-api',
    'core/usecase', 'core/session'
)
foreach ($module in $pure) {
    $src = Join-Path $Root "$module/src"
    if (-not (Test-Path $src)) { continue }
    Get-ChildItem $src -Recurse -File -Include *.kt | ForEach-Object {
        $matches = Select-String -Path $_.FullName -Pattern '^import (android\.|androidx\.compose|androidx\.room)|^import com\.github\.maplesukid\.lreader\.(app|hearbook|feature)\.'
        foreach ($m in $matches) {
            $failures.Add("forbidden import: $($_.FullName):$($m.LineNumber): $($m.Line.Trim())")
        }
    }
}

# 3. Feature packages must not import other features, app or implementation packages.
Get-ChildItem (Join-Path $Root 'feature') -Directory | ForEach-Object {
    $featureName = $_.Name
    $src = Join-Path $_.FullName 'src'
    if (-not (Test-Path $src)) { return }
    Get-ChildItem $src -Recurse -File -Include *.kt | ForEach-Object {
        $pattern = '^import com\.github\.maplesukid\.lreader\.(app|core\.(data|audio|tts|update)\.(?!api))|^import com\.github\.maplesukid\.lreader\.feature\.(?!' + $featureName + ')'
        $matches = Select-String -Path $_.FullName -Pattern $pattern
        foreach ($m in $matches) {
            $failures.Add("forbidden feature import: $($_.FullName):$($m.LineNumber): $($m.Line.Trim())")
        }
    }
}

if ($failures.Count -gt 0) {
    $failures | ForEach-Object { Write-Host "FAIL $_" -ForegroundColor Red }
    exit 1
}

Write-Host "architecture check passed: $($config.productModules.Count) product modules" -ForegroundColor Green
