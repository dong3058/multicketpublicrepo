# Sentry 루프 웹훅 수신기(+필요하면 터널)를 띄운다.
# 사용: powershell -ExecutionPolicy Bypass -File sentry-loop\start-webhook.ps1
# 설정은 저장소 밖 $env:SENTRY_LOOP_HOME\.env (기본 C:\Users\dong3\mulTicket-sentry-loop\.env)에 둔다.
# perf-loop와 터널을 공유해 쓴다면(같은 cloudflared/ngrok 프로세스에 경로만 추가) SENTRY_LOOP_TUNNEL=none으로 두고
# 이 스크립트는 수신기만 띄운다 — 터널 쪽 라우팅(Payload URL → 이 포트)은 별도로 맞춰 둬야 한다.

$ErrorActionPreference = 'Stop'
$home_ = if ($env:SENTRY_LOOP_HOME) { $env:SENTRY_LOOP_HOME } else { 'C:\Users\dong3\mulTicket-sentry-loop' }
$envFile = Join-Path $home_ '.env'
if (-not (Test-Path $envFile)) { throw ".env가 없습니다: $envFile" }

foreach ($line in [System.IO.File]::ReadAllLines($envFile, [System.Text.Encoding]::UTF8)) {
    $t = $line.Trim()
    if ($t -and -not $t.StartsWith('#') -and $t.Contains('=')) {
        $k, $v = $t.Split('=', 2)
        $v = $v -replace '\s+#.*$', ''  # "값  # 설명" 형태의 줄 끝 인라인 주석 제거
        [Environment]::SetEnvironmentVariable($k.Trim(), $v.Trim().Trim('"').Trim("'"), 'Process')
    }
}
$port = if ($env:SENTRY_LOOP_PORT) { $env:SENTRY_LOOP_PORT } else { '8788' }
$webhookPath = if ($env:SENTRY_LOOP_WEBHOOK_PATH) { $env:SENTRY_LOOP_WEBHOOK_PATH } else { '/sentry' }
$scriptDir = Split-Path -Parent $MyInvocation.MyCommand.Path

function Find-Ngrok {
    if ($env:NGROK_PATH -and (Test-Path $env:NGROK_PATH)) { return $env:NGROK_PATH }
    $cmd = Get-Command ngrok -ErrorAction SilentlyContinue
    if ($cmd) { return $cmd.Source }
    $local = Join-Path $home_ 'bin\ngrok.exe'
    if (Test-Path $local) { return $local }
    throw "ngrok.exe를 찾지 못했습니다 — .env에 NGROK_PATH=<ngrok.exe 전체 경로>를 넣거나 $local 에 두세요."
}

$server = $null
$tunnel = $null
try {
    $server = Start-Process python -ArgumentList @('-I', (Join-Path $scriptDir 'webhook_server.py')) -PassThru -NoNewWindow
    Start-Sleep -Seconds 2
    if ($server.HasExited) { throw "수신기가 바로 종료됐습니다 — $home_\webhook.log 확인" }

    switch ($env:SENTRY_LOOP_TUNNEL) {
        'cloudflared' {
            $tunnel = Start-Process cloudflared -ArgumentList @('tunnel', 'run', '--token', $env:CLOUDFLARED_TUNNEL_TOKEN) -PassThru -WindowStyle Hidden
        }
        'ngrok' {
            if (-not $env:NGROK_AUTHTOKEN) { throw 'NGROK_AUTHTOKEN이 비어 있습니다' }
            if (-not $env:NGROK_DOMAIN) { throw 'NGROK_DOMAIN이 비어 있습니다' }
            $ngrok = Find-Ngrok
            $domain = ($env:NGROK_DOMAIN -replace '^https?://', '').Split('/')[0]
            & $ngrok config add-authtoken $env:NGROK_AUTHTOKEN | Out-Null
            $ngrokLog = Join-Path $home_ 'ngrok.log'
            $tunnel = Start-Process $ngrok -ArgumentList @('http', "--url=$domain", $port, '--log', $ngrokLog) -PassThru -WindowStyle Hidden
            $url = $null
            for ($n = 0; $n -lt 15 -and -not $url; $n++) {
                Start-Sleep -Seconds 1
                if ($tunnel.HasExited) { break }
                try { $url = (Invoke-RestMethod http://127.0.0.1:4040/api/tunnels -TimeoutSec 2).tunnels | Select-Object -First 1 -ExpandProperty public_url } catch {}
            }
            if (-not $url) { throw "ngrok 터널이 열리지 않았습니다 — $ngrokLog 확인" }
            Write-Host "터널 열림: $url"
            Write-Host "Sentry Webhook URL: https://$domain$webhookPath"
        }
        default { Write-Host "터널 없음(SENTRY_LOOP_TUNNEL=none) — Payload URL이 이미 http://127.0.0.1:$port$webhookPath 로 연결되어 있는지 확인하세요" }
    }

    Write-Host "수신기 pid=$($server.Id) 터널 pid=$($tunnel.Id) — 종료하려면 Ctrl+C 또는 창 닫기"
    Wait-Process -Id $server.Id
}
finally {
    if ($tunnel -and -not $tunnel.HasExited) { Stop-Process -Id $tunnel.Id -Force }
    if ($server -and -not $server.HasExited) { Stop-Process -Id $server.Id -Force }
}
