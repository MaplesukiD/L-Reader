# 拉取本地 TTS 的二进制依赖（不入库）
#
# 用法：
#   powershell -NoProfile -ExecutionPolicy Bypass -File .\fetch-assets.ps1
#
# 产物：
#   lib-tts-local/libs/sherpa-onnx.aar        sherpa-onnx v2.0.3 官方 AAR（含 4 个 ABI）
#   app/src/main/assets/tts/melo/*            MeloTTS zh_en int8 模型与词典
#
# 已经存在的文件会按大小跳过，可重复执行。

$ErrorActionPreference = "Continue"
$root = $PSScriptRoot
$aarOut = Join-Path $root "lib-tts-local\libs\sherpa-onnx.aar"
$modelDir = Join-Path $root "app\src\main\assets\tts\melo"

$aarVersion = "v2.0.3"
$aarUrl = "https://github.com/k2-fsa/sherpa-onnx/releases/download/$aarVersion/sherpa-onnx-2.0.3.aar"
$repo = "csukuangfj/vits-melo-tts-zh_en"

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

Write-Host "== sherpa-onnx AAR ($aarVersion) =="
Get-File $aarUrl $aarOut 40000000 | Out-Null

Write-Host "== MeloTTS model ($repo) =="
$tree = $null
foreach ($api in @("https://huggingface.co/api/models/$repo/tree/main?recursive=true",
                   "https://hf-mirror.com/api/models/$repo/tree/main?recursive=true")) {
    try {
        $tree = (Invoke-WebRequest -UseBasicParsing -Uri $api -TimeoutSec 60).Content | ConvertFrom-Json
        break
    } catch { Write-Host "tree fail $api" }
}
if (-not $tree) { Write-Host "无法获取文件列表"; exit 1 }

# 只下 int8 和配套文件：fp32 的 model.onnx 用不上，别浪费 170MB
$files = $tree | Where-Object {
    $_.type -eq "file" -and $_.size -gt 0 -and
    $_.path -notmatch '^(\.gitattributes|README\.md|LICENSE)$' -and
    $_.path -ne "model.onnx"
}

foreach ($f in $files) {
    $out = Join-Path $modelDir ($f.path -replace '/', '\')
    Get-File ("https://huggingface.co/$repo/resolve/main/" + $f.path) $out $f.size | Out-Null
}

Write-Host "== done =="
