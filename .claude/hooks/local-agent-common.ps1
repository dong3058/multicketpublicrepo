# 로컬 Ollama LLM 호출 공통 함수. "생성"만 여기서 맡는다 — git·gh 호출은 호출 스크립트가 코드 레벨로 직접 한다
# (로컬 LLM 자체는 git을 호출하거나 커밋·PR을 만들 수 없음).
$ErrorActionPreference = 'Stop'

$script:OllamaUrl = if ($env:LOCAL_AGENT_OLLAMA_URL) { $env:LOCAL_AGENT_OLLAMA_URL } else { 'http://localhost:11434' }
$script:OllamaModel = if ($env:LOCAL_AGENT_MODEL) { $env:LOCAL_AGENT_MODEL } else { 'hf.co/dong3058/qwen3.5_9b_coder_commiterAndPr_v1:latest' }
# Ollama는 요청에 num_ctx를 안 주면 서버의 OLLAMA_CONTEXT_LENGTH(지금 떠 있는 프로세스 기준 값, 재시작
# 전까지는 setx로 바꾼 값이 반영 안 됨)를 쓰는데 그마저 기본은 4096이라 diff를 담기엔 금방 넘치는 걸
# 실측으로 확인했다 — 사용자가 맞춰 둔 서버 기본값(OLLAMA_CONTEXT_LENGTH=65536)과 동일하게 맞춘다.
# 필요하면 LOCAL_AGENT_NUM_CTX로 더 키울 수 있다.
$script:OllamaNumCtx = if ($env:LOCAL_AGENT_NUM_CTX) { [int]$env:LOCAL_AGENT_NUM_CTX } else { 65536 }
# 커밋·PR 생성처럼 diff가 큰 호출은 180초로도 종종 타임아웃이 나는 것을 실측으로 확인해 늘렸다.
$script:OllamaTimeoutSec = if ($env:LOCAL_AGENT_TIMEOUT_SEC) { [int]$env:LOCAL_AGENT_TIMEOUT_SEC } else { 300 }

function Invoke-LocalAgent {
    param(
        [Parameter(Mandatory = $true)][string]$System,
        [Parameter(Mandatory = $true)][string]$User
    )
    $payload = @{
        model    = $script:OllamaModel
        messages = @(
            @{ role = 'system'; content = $System }
            @{ role = 'user'; content = $User }
        )
        stream   = $false
        think    = $false
        options  = @{ temperature = 0.2; num_ctx = $script:OllamaNumCtx }
    } | ConvertTo-Json -Depth 10 -Compress
    # Windows PowerShell 5.1의 Invoke-RestMethod는 문자열 Body를 시스템 기본 인코딩(한글을 못 담음)으로
    # 바이트 변환해 한글이 '?'로 깨지는 것을 실측으로 확인함 — UTF-8 바이트로 직접 변환해 보낸다.
    $bodyBytes = [System.Text.Encoding]::UTF8.GetBytes($payload)

    try {
        # think:false 없이는 추론형 모델이 긴 사고 과정을 먼저 생성해 타임아웃이 나는 것도 실측으로 확인함.
        $resp = Invoke-RestMethod -Uri ($script:OllamaUrl + '/api/chat') -Method Post -Body $bodyBytes -ContentType 'application/json; charset=utf-8' -TimeoutSec $script:OllamaTimeoutSec
    }
    catch {
        $detail = if ($_.ErrorDetails -and $_.ErrorDetails.Message) { $_.ErrorDetails.Message } else { $_.Exception.Message }
        throw ('로컬 LLM(Ollama, ' + $script:OllamaUrl + ') 호출 실패: ' + $detail)
    }
    if (-not $resp.message -or -not $resp.message.content) {
        throw ('로컬 LLM 응답이 비어 있습니다: ' + ($resp | ConvertTo-Json -Compress -Depth 5))
    }
    return [string]$resp.message.content
}

function ConvertFrom-LocalAgentJson {
    # 로컬 모델이 코드펜스나 설명을 덧붙여도 첫 '{'~마지막 '}' 구간만 잘라 파싱한다.
    param([Parameter(Mandatory = $true)][string]$Text)
    $s = $Text.IndexOf('{')
    $e = $Text.LastIndexOf('}')
    if ($s -lt 0 -or $e -le $s) { throw ('로컬 LLM 응답에서 JSON을 찾지 못했습니다: ' + $Text) }
    $json = $Text.Substring($s, $e - $s + 1)
    try { return $json | ConvertFrom-Json }
    catch { throw ('로컬 LLM 응답 JSON 파싱 실패: ' + $_.Exception.Message + ' - 원문: ' + $json) }
}

function Write-LocalAgentError([string]$Message) {
    @{ error = $Message } | ConvertTo-Json -Compress
}
