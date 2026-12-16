param(
    [Parameter(Mandatory = $true)][ValidateSet('code-writer', 'architecture-reviewer', 'test-writer', 'docs-writer', 'committer')][string]$Role
)
$ErrorActionPreference = 'Stop'

# 서브에이전트 PreToolUse 가드 — 파이프라인 2단계부터는 "시작 이후 바뀐 파일"(pipeline-files.ps1 list)과
# 역할별 산출물 경로만 읽고 쓰게 한다. 위반이면 permissionDecision=deny로 사유를 돌려준다.

[Console]::InputEncoding = [System.Text.Encoding]::UTF8
$payload = [Console]::In.ReadToEnd() | ConvertFrom-Json
$tool = $payload.tool_name
$inputObj = $payload.tool_input

function Write-Deny([string]$reason) {
    $out = @{ hookSpecificOutput = @{
            hookEventName            = 'PreToolUse'
            permissionDecision       = 'deny'
            permissionDecisionReason = $reason
        } } | ConvertTo-Json -Compress -Depth 4
    $utf8NoBom = New-Object System.Text.UTF8Encoding($false)
    $writer = New-Object System.IO.StreamWriter([Console]::OpenStandardOutput(), $utf8NoBom)
    $writer.Write($out)
    $writer.Flush()
    exit 0
}

$root = (git rev-parse --show-toplevel).Replace('\', '/').TrimEnd('/')
$gitDir = git rev-parse --absolute-git-dir

function ConvertTo-RepoPath([string]$path) {
    if ([string]::IsNullOrWhiteSpace($path)) { return $null }
    $p = $path.Replace('\', '/')
    if ($p -match '^[A-Za-z]:/' -or $p.StartsWith('/')) {
        if (-not $p.StartsWith($root + '/', [System.StringComparison]::OrdinalIgnoreCase)) { return $null }
        $p = $p.Substring($root.Length + 1)
    }
    while ($p.StartsWith('./')) { $p = $p.Substring(2) }
    return $p
}

# 수정 모드(pipeline-fix.ps1 set이 남긴 fix.json, role이 이 에이전트) 동안에는 지적된 파일만, Edit로만 고치게 한다.
# 줄 범위(지적 줄이 속한 메서드)는 끝난 뒤 게이트 훅의 verify가 검사한다.
$fixJson = Join-Path $gitDir 'pipeline-fix\fix.json'
$fix = $null
if (Test-Path $fixJson) { $fix = [System.IO.File]::ReadAllText($fixJson, [System.Text.Encoding]::UTF8) | ConvertFrom-Json }
if ($fix -and $fix.role -eq $Role -and $tool -match '^(Edit|Write|MultiEdit|NotebookEdit)$') {
    $fixFiles = @($fix.files | ForEach-Object { $_.path })
    $raw = if ($inputObj.file_path) { $inputObj.file_path } else { $inputObj.notebook_path }
    $target = ConvertTo-RepoPath $raw
    if (-not ($target -and ($fixFiles -contains $target))) {
        Write-Deny "수정 모드 차단: $raw 는 지적된 파일이 아닙니다. 편집 허용 파일: $($fixFiles -join ', ')."
    }
    if ($tool -ne 'Edit' -and $tool -ne 'MultiEdit') {
        Write-Deny "수정 모드 차단: $tool 로 파일을 통째로 다시 쓰지 마세요. Edit로 지적된 메서드 안만 고치세요."
    }
    exit 0
}

# code-writer: 작성 모드는 저장소 전체가 필요하므로 제한하지 않는다.
if ($Role -eq 'code-writer') { exit 0 }

if (-not (Test-Path (Join-Path $gitDir 'pipeline-baseline.txt'))) {
    Write-Deny "파이프라인 baseline이 없습니다. $Role 은 agent-pipeline 안에서만 실행합니다(시작 시 pipeline-files.ps1 baseline)."
}

$changed = @(& (Join-Path $PSScriptRoot 'pipeline-files.ps1') -Mode list)

# 모든 역할: 바뀐 파일, 규칙 문서. 역할별: 자기 산출물 경로.
$allowedPrefixes = @('.claude/', 'CLAUDE.md')
switch ($Role) {
    'test-writer' { $allowedPrefixes += @('app/src/test/', 'app/src/main/resources/application-test.yaml') }
    'docs-writer' { $allowedPrefixes += @('docs/', 'CHANGELOG.md') }
}

function Test-Allowed([string]$path) {
    $p = ConvertTo-RepoPath $path
    if (-not $p) { return $false }
    if ($changed -contains $p) { return $true }
    foreach ($prefix in $allowedPrefixes) {
        if ($p.StartsWith($prefix, [System.StringComparison]::OrdinalIgnoreCase)) { return $true }
    }
    return $false
}

$scopeHint = "허용 범위: 이번 파이프라인에서 바뀐 파일($($changed.Count)개) + $($allowedPrefixes -join ', ')"

switch -Regex ($tool) {
    '^(Read|Edit|Write|MultiEdit|NotebookEdit)$' {
        $path = if ($inputObj.file_path) { $inputObj.file_path } else { $inputObj.notebook_path }
        if (-not (Test-Allowed $path)) { Write-Deny "$tool 차단: $path 는 이번 작업 범위 밖입니다. $scopeHint" }
    }
    '^Grep$' {
        if (-not (Test-Allowed $inputObj.path)) { Write-Deny "Grep 차단: path를 범위 안 파일·폴더로 지정하세요(전체 검색 금지). $scopeHint" }
    }
    '^(Bash|PowerShell)$' {
        # 셸로 범위 밖 파일 내용을 읽는 우회를 막는다. git·gradle·포트 확인 같은 명령은 통과한다.
        $readers = '(^|[\s|;&(])(cat|head|tail|less|more|sed|awk|grep|rg|findstr|type|gc|Get-Content|Select-String)(\s|$)'
        if ($inputObj.command -match $readers) { Write-Deny "$tool 차단: 셸로 파일 내용을 읽지 마세요. Read 도구를 쓰세요(범위 검사 대상). $scopeHint" }
    }
}
exit 0
