# 성능 루프 웹훅 수신기 + 터널을 함께 띄운다.
# 사용: powershell -ExecutionPolicy Bypass -File k6\perf-loop\start-webhook.ps1
# 설정은 저장소 밖 $env:PERF_LOOP_HOME\.env (기본 C:\Users\dong3\mulTicket-perf-loop\.env)에 둔다 — 비밀값을 커밋하지 않기 위해서다.

$ErrorActionPreference = 'Stop'
$home_ = if ($env:PERF_LOOP_HOME) { $env:PERF_LOOP_HOME } else { 'C:\Users\dong3\mulTicket-perf-loop' }
$envFile = Join-Path $home_ '.env'
if (-not (Test-Path $envFile)) { throw ".env가 없습니다: $envFile (.env.example 참고)" }

# .env를 현재 프로세스 환경변수로 읽는다(자식 프로세스인 수신기·터널이 물려받는다).
foreach ($line in [System.IO.File]::ReadAllLines($envFile, [System.Text.Encoding]::UTF8)) {
    $t = $line.Trim()
    if ($t -and -not $t.StartsWith('#') -and $t.Contains('=')) {
        $k, $v = $t.Split('=', 2)
        [Environment]::SetEnvironmentVariable($k.Trim(), $v.Trim().Trim('"').Trim("'"), 'Process')
    }
}
$port = if ($env:PERF_LOOP_PORT) { $env:PERF_LOOP_PORT } else { '8787' }
$scriptDir = Split-Path -Parent $MyInvocation.MyCommand.Path

# ngrok 실행 파일: NGROK_PATH → PATH → PERF_LOOP_HOME\bin\ngrok.exe 순으로 찾는다.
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
    # 1. 수신기
    $server = Start-Process python -ArgumentList @('-I', (Join-Path $scriptDir 'webhook_server.py')) -PassThru -NoNewWindow
    Start-Sleep -Seconds 2
    if ($server.HasExited) { throw "수신기가 바로 종료됐습니다 — $home_\webhook.log 확인" }

    # 2. 터널 — PERF_LOOP_TUNNEL = cloudflared | ngrok | none
    switch ($env:PERF_LOOP_TUNNEL) {
        'cloudflared' {
            # 고정 주소가 필요하므로 이름 있는 터널(토큰)을 쓴다. 공개 호스트명 → http://localhost:<port> 연결은 Cloudflare 대시보드에서 설정.
            $tunnel = Start-Process cloudflared -ArgumentList @('tunnel', 'run', '--token', $env:CLOUDFLARED_TUNNEL_TOKEN) -PassThru -WindowStyle Hidden
        }
        'ngrok' {
            if (-not $env:NGROK_AUTHTOKEN) { throw 'NGROK_AUTHTOKEN이 비어 있습니다 (dashboard.ngrok.com → Your Authtoken)' }
            if (-not $env:NGROK_DOMAIN) { throw 'NGROK_DOMAIN이 비어 있습니다 (dashboard.ngrok.com → Domains)' }
            $ngrok = Find-Ngrok
            # 도메인만 쓴다 — https:// 나 /github 를 붙여 넣었어도 떼어 낸다.
            $domain = ($env:NGROK_DOMAIN -replace '^https?://', '').Split('/')[0]
            & $ngrok config add-authtoken $env:NGROK_AUTHTOKEN | Out-Null
            # ngrok 화면(TUI)이 수신기 로그를 덮지 않도록 숨겨서 띄우고, 로그는 파일로 남긴다.
            $ngrokLog = Join-Path $home_ 'ngrok.log'
            $tunnel = Start-Process $ngrok -ArgumentList @('http', "--url=$domain", $port, '--log', $ngrokLog) -PassThru -WindowStyle Hidden
            # 터널이 실제로 열렸는지 ngrok 로컬 API로 확인한다(도메인 중복 사용·토큰 오류는 여기서 드러난다).
            $url = $null
            for ($n = 0; $n -lt 15 -and -not $url; $n++) {
                Start-Sleep -Seconds 1
                if ($tunnel.HasExited) { break }
                try { $url = (Invoke-RestMethod http://127.0.0.1:4040/api/tunnels -TimeoutSec 2).tunnels | Select-Object -First 1 -ExpandProperty public_url } catch {}
            }
            if (-not $url) { throw "ngrok 터널이 열리지 않았습니다 — $ngrokLog 확인 (같은 도메인을 다른 ngrok이 쓰고 있으면 taskkill /IM ngrok.exe /F)" }
            Write-Host "터널 열림: $url"
            Write-Host "GitHub 웹훅 Payload URL: https://$domain/github"
        }
        default { Write-Host '터널 없음(PERF_LOOP_TUNNEL=none) — 로컬 테스트용' }
    }

    Write-Host "수신기 pid=$($server.Id) 터널 pid=$($tunnel.Id) — 종료하려면 Ctrl+C 또는 창 닫기"
    Wait-Process -Id $server.Id
}
finally {
    # 중간에 실패해도 먼저 띄운 수신기·터널을 남기지 않는다.
    if ($tunnel -and -not $tunnel.HasExited) { Stop-Process -Id $tunnel.Id -Force }
    if ($server -and -not $server.HasExited) { Stop-Process -Id $server.Id -Force }
}