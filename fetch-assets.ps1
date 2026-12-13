# 拉取本地 TTS 的二进制依赖（不入库）
#
# 用法：
#   powershell -NoProfile -ExecutionPolicy Bypass -File .\fetch-assets.ps1
#
# 产物：
#   lib-tts-local/libs/sherpa-onnx.aar     sherpa-onnx v2.0.3 官方 AAR（含 so）
#
# 语音模型不再内置进包：应用内按需从镜像下载到私有存储（TtsModelStorage），
# 这里只拉引擎 AAR。已存在的文件按大小跳过，可重复执行。

$ErrorActionPreference = "Continue"
$root = $PSScriptRoot
$aarOut = Join-Path $root "lib-tts-local\libs\sherpa-onnx.aar"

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

# ---------------- sherpa-onnx AAR ----------------
Write-Host "== sherpa-onnx AAR (v2.0.3) =="
Get-File "https://github.com/k2-fsa/sherpa-onnx/releases/download/v2.0.3/sherpa-onnx-2.0.3.aar" $aarOut 40000000 | Out-Null

Write-Host "== done =="
