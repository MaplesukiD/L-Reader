# 拉取本地 TTS 的二进制依赖（不入库）
#
# 用法：
#   powershell -NoProfile -ExecutionPolicy Bypass -File .\fetch-assets.ps1
#
# 产物：
#   lib-tts-local/libs/sherpa-onnx.aar     sherpa-onnx v2.0.3 官方 AAR（含 4 个 ABI）
#   app/src/main/assets/tts/melo/*         MeloTTS zh_en int8（约 71MB）
#   app/src/main/assets/tts/kokoro/*       Kokoro multi-lang v1.0 int8（约 181MB）
#
# 已存在的文件按大小跳过，可重复执行。

$ErrorActionPreference = "Continue"
$root = $PSScriptRoot
$aarOut = Join-Path $root "lib-tts-local\libs\sherpa-onnx.aar"
$assets = Join-Path $root "app\src\main\assets\tts"
$cache = Join-Path $root ".cache"

function Get-File($url, $out, $minBytes) {
    if ((Test-Path $out) -and ((Get-Item $out).Length -ge $minBytes)) {
        Write-Host "skip  $out"
        return $true
    }
    New-Item -ItemType Directory -Force -Path (Split-Path $out) | Out-Null
    try {
        Invoke-WebRequest -UseBasicParsing -Uri $url -OutFile $out -TimeoutSec 1800
        if ((Get-Item $out).Length -ge $minBytes) { Write-Host "ok    $out"; return $true }
        Write-Host "short $out"
        return $false
    } catch {
        Write-Host "fail  $url : $($_.Exception.Message)"
        return $false
    }
}

# ---------------- 1. sherpa-onnx AAR ----------------
Write-Host "== sherpa-onnx AAR (v2.0.3) =="
Get-File "https://github.com/k2-fsa/sherpa-onnx/releases/download/v2.0.3/sherpa-onnx-2.0.3.aar" $aarOut 40000000 | Out-Null

# ---------------- 2. MeloTTS（按文件清单逐个下，跳过 fp32） ----------------
Write-Host "== MeloTTS zh_en int8 =="
$meloRepo = "csukuangfj/vits-melo-tts-zh_en"
$meloDir = Join-Path $assets "melo"
$tree = $null
foreach ($api in @("https://huggingface.co/api/models/$meloRepo/tree/main?recursive=true",
                   "https://hf-mirror.com/api/models/$meloRepo/tree/main?recursive=true")) {
    try {
        $tree = (Invoke-WebRequest -UseBasicParsing -Uri $api -TimeoutSec 60).Content | ConvertFrom-Json
        break
    } catch { Write-Host "tree fail $api" }
}
if ($tree) {
    $files = $tree | Where-Object {
        $_.type -eq "file" -and $_.size -gt 0 -and
        $_.path -notmatch '^(\.gitattributes|README\.md|LICENSE)$' -and
        $_.path -ne "model.onnx"
    }
    foreach ($f in $files) {
        $out = Join-Path $meloDir ($f.path -replace '/', '\')
        Get-File ("https://huggingface.co/$meloRepo/resolve/main/" + $f.path) $out $f.size | Out-Null
    }
} else {
    Write-Host "跳过 Melo：拿不到文件列表"
}

# ---------------- 3. Kokoro v1.0 int8（整包 tarball） ----------------
Write-Host "== Kokoro multi-lang v1.0 int8 =="
$kokoroDir = Join-Path $assets "kokoro"
$kokoroMarker = Join-Path $kokoroDir "model.int8.onnx"
if ((Test-Path $kokoroMarker) -and ((Get-Item $kokoroMarker).Length -gt 100000000)) {
    Write-Host "skip  $kokoroMarker"
} else {
    New-Item -ItemType Directory -Force -Path $cache | Out-Null
    $tar = Join-Path $cache "kokoro-v1_0.tar.bz2"
    Get-File "https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/kokoro-int8-multi-lang-v1_0.tar.bz2" $tar 120000000 | Out-Null
    if (Test-Path $tar) {
        $ext = Join-Path $cache "kokoro-extract"
        if (Test-Path $ext) { Remove-Item $ext -Recurse -Force }
        New-Item -ItemType Directory -Force -Path $ext | Out-Null
        & tar -xjf $tar -C $ext
        $inner = Get-ChildItem $ext -Directory | Select-Object -First 1
        if ($inner) {
            if (Test-Path $kokoroDir) { Remove-Item $kokoroDir -Recurse -Force }
            New-Item -ItemType Directory -Force -Path $kokoroDir | Out-Null
            Copy-Item (Join-Path $inner.FullName "*") $kokoroDir -Recurse -Force
            Write-Host "ok    $kokoroDir"
        }
        Remove-Item $ext -Recurse -Force -ErrorAction SilentlyContinue
        Remove-Item $tar -Force -ErrorAction SilentlyContinue
    }
}

Write-Host "== done =="
