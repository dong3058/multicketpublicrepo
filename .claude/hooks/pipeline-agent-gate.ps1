param(
    [Parameter(Mandatory = $true)][ValidateSet('pre', 'post')][string]$Phase
)
$ErrorActionPreference = 'Stop'

# 메인 세션의 Agent 도구 게이트 — agent-pipeline의 단계 순서와 루프 한도(리뷰 재작성 2회, 테스트 수정 2회)를
# 모델의 기억이 아니라 하네스에서 강제한다.
#   pre : 서브에이전트를 부르기 직전, 직전 단계·판정·횟수를 보고 허용/차단한다. 허용하면 상태를 갱신한다.
#   post: 서브에이전트가 끝난 뒤, 보고의 "판정:" 줄(통과/위반 있음/성공/실패 있음)을 상태에 기록한다.
# 상태는 워크트리별 git 디렉터리의 pipeline-state.json. 파이프라인 밖의 에이전트 호출은 건드리지 않는다.

[Console]::InputEncoding = [System.Text.Encoding]::UTF8
$payload = [Console]::In.ReadToEnd() | ConvertFrom-Json
$agent = [string]$payload.tool_input.subagent_type
$pipelineAgents = @('code-writer', 'architecture-reviewer', 'test-writer', 'docs-writer', 'committer')
if ($pipelineAgents -notcontains $agent) { exit 0 }

$gitDir = git rev-parse --absolute-git-dir
$baselineFile = Join-Path $gitDir 'pipeline-baseline.txt'
$stateFile = Join-Path $gitDir 'pipeline-state.json'
$utf8NoBom = New-Object System.Text.UTF8Encoding($false)

function Write-Deny([string]$reason) {
    $out = @{ hookSpecificOutput = @{
            hookEventName            = 'PreToolUse'
            permissionDecision       = 'deny'
            permissionDecisionReason = "[파이프라인 게이트] $reason"
        } } | ConvertTo-Json -Compress -Depth 4
    $writer = New-Object System.IO.StreamWriter([Console]::OpenStandardOutput(), $utf8NoBom)
    $writer.Write($out)
    $writer.Flush()
    exit 0
}

function Read-State {
    if (Test-Path $stateFile) { return ([System.IO.File]::ReadAllText($stateFile, [System.Text.Encoding]::UTF8) | ConvertFrom-Json) }
    return [pscustomobject]@{ last = ''; reviewFix = 0; testFix = 0; testStarted = $false; reviewVerdict = ''; testVerdict = '';
        fixVerify = ''; fixRole = ''; fixDetail = ''; revertUsed = $false }
}

function Set-Prop($obj, [string]$name, $value) {
    # 예전 형식의 상태 파일에 없는 필드도 쓸 수 있게 한다.
    $obj | Add-Member -NotePropertyName $name -NotePropertyValue $value -Force
}

function Get-FixRecord {
    $p = Join-Path $gitDir 'pipeline-fix\fix.json'
    if (Test-Path $p) { return ([System.IO.File]::ReadAllText($p, [System.Text.Encoding]::UTF8) | ConvertFrom-Json) }
    return $null
}

$fixScript = Join-Path $PSScriptRoot 'pipeline-fix.ps1'

function Save-State($s) {
    [System.IO.File]::WriteAllText($stateFile, ($s | ConvertTo-Json -Compress), $utf8NoBom)
}

function Get-AllStrings($node) {
    # tool_response 구조는 도구 버전에 따라 다를 수 있어, 안의 문자열을 전부 모아 "판정:" 줄을 찾는다.
    if ($null -eq $node) { return }
    if ($node -is [string]) { $node; return }
    if ($node -is [System.Collections.IEnumerable]) { foreach ($n in $node) { Get-AllStrings $n }; return }
    if ($node -is [pscustomobject]) { foreach ($p in $node.PSObject.Properties) { if ($p.Name -ne 'type') { Get-AllStrings $p.Value } } }
}

if (-not (Test-Path $baselineFile)) {
    if ($Phase -eq 'post') { exit 0 }
    Write-Deny "$agent 는 agent-pipeline 안에서만 부릅니다. 먼저 pipeline-files.ps1 -Mode baseline으로 시작하세요."
}

# 중단 기록이 남아 있으면 진행자가 사용자에게 "이어서/새로"를 받아 resume 또는 baseline을 하기 전까지 아무 단계도 못 부른다.
if ($Phase -eq 'pre' -and (Test-Path (Join-Path $gitDir 'pipeline-stopped.json'))) {
    Write-Deny "중단된 파이프라인 기록이 있습니다. pipeline-files.ps1 -Mode status로 확인하고 사용자에게 '이어서(resume) / 새로(baseline)'를 받은 뒤 진행하세요."
}

$state = Read-State

if ($Phase -eq 'post') {
    $text = (@(Get-AllStrings $payload.tool_response) -join "`n")
    # 중단 후 재개할 때 code-writer에게 넘길 수 있게 마지막 리뷰·테스트 보고를 남긴다(길면 자름).
    $clip = if ($text.Length -gt 4000) { $text.Substring(0, 4000) + ' …(생략)' } else { $text }
    if ($agent -eq 'architecture-reviewer') { Set-Prop $state 'lastReviewReport' $clip }
    elseif ($agent -eq 'test-writer') { Set-Prop $state 'lastTestReport' $clip }
    if ($agent -eq 'architecture-reviewer') {
        $state.reviewVerdict = if ($text -match '판정:\s*위반 있음') { 'fail' } elseif ($text -match '판정:\s*통과') { 'pass' } else { 'unknown' }
        # 리뷰가 통과하면 이어서 고칠 위치가 없으므로 넘겨받을 위치도 버린다.
        if ($state.reviewVerdict -eq 'pass') { Set-Prop $state 'carryTargets' @() }
    }
    elseif ($agent -eq 'code-writer') {
        # 수정 모드 보고의 "못 고침 — ... (파일:줄)" 위치를 모아 둔다. 다음 pipeline-fix.ps1 set(code-writer)이
        # 리뷰어가 준 위치에 자동으로 더하므로, 리뷰어·진행자가 빠뜨려도 다음 회차 허용 범위에 들어간다.
        $carry = New-Object System.Collections.Generic.List[string]
        foreach ($line in ($text -split "`n")) {
            if ($line -notmatch '못 고침') { continue }
            foreach ($m in [regex]::Matches($line, '[A-Za-z0-9_./\\-]+\.[A-Za-z0-9]+:\d+(?:-\d+)?')) { $carry.Add($m.Value.Replace('\', '/')) }
        }
        if ($carry.Count -gt 0) {
            $prevCarry = @($state.carryTargets | Where-Object { $_ })
            Set-Prop $state 'carryTargets' @(@($prevCarry) + @($carry) | Select-Object -Unique)
        }
    }
    elseif ($agent -eq 'test-writer') {
        $state.testVerdict = if ($text -match '판정:\s*실패 있음') { 'fail' } elseif ($text -match '판정:\s*성공') { 'pass' } else { 'unknown' }
    }
    # 수정 모드가 끝났으면 지적된 메서드 밖이 바뀌었는지 검사한다. 통과면 수정 모드 기록을 지우고,
    # 실패면 기록을 남겨(가드가 계속 그 파일만 허용) 되돌리기 재호출 1회를 기다린다.
    $fix = Get-FixRecord
    if ($fix -and $fix.role -eq $agent) {
        $result = (& $fixScript -Mode verify) -join ' '
        if ($result -like 'PASS*') {
            Set-Prop $state 'fixVerify' ''; Set-Prop $state 'fixDetail' ''; Set-Prop $state 'revertUsed' $false
            & $fixScript -Mode clear | Out-Null
        }
        else {
            Set-Prop $state 'fixVerify' 'fail'; Set-Prop $state 'fixRole' $agent; Set-Prop $state 'fixDetail' $result
        }
    }
    Save-State $state
    exit 0
}

# ---- pre ----
$prompt = [string]$payload.tool_input.prompt
$mode = if ($prompt -match '^\s*수정 모드') { 'fix' } elseif ($prompt -match '^\s*재실행 모드') { 'rerun' } else { 'write' }
$prev = $state.last
$limitMsg = '한도를 넘었습니다. 더 진행하지 말고 agent-pipeline의 [중단] 절차대로 사용자에게 알리세요.'

# 범위 밖 변경이 남아 있으면 다음 단계로 못 간다 — 같은 에이전트의 "되돌리기" 수정 모드 재호출만 1회 허용(횟수에 안 셈).
# 처리 방식을 바꾸려면(예: 스크립트 자동 되돌리기) 이 블록만 고치면 된다.
if ($state.fixVerify -eq 'fail') {
    if ($agent -eq $state.fixRole -and $mode -eq 'fix' -and -not $state.revertUsed) {
        Set-Prop $state 'revertUsed' $true
        Save-State $state
        exit 0
    }
    if ($state.revertUsed) { Write-Deny "수정 범위 되돌리기 후에도 지적된 메서드 밖 변경이 남아 있습니다. $($state.fixDetail) — agent-pipeline의 [중단] 절차대로 사용자에게 알리세요." }
    Write-Deny "지적된 메서드 밖 변경이 있습니다. $($state.fixDetail) — $($state.fixRole)를 '수정 모드'로 다시 불러 이 변경만 되돌리게 하세요(1회, 횟수에 안 셈)."
}

if ($mode -eq 'fix' -and ($agent -eq 'code-writer' -or $agent -eq 'test-writer')) {
    $fix = Get-FixRecord
    if (-not $fix -or $fix.role -ne $agent) {
        Write-Deny "$agent 수정 모드 전에 수정 대상 위치를 지정하세요: pipeline-fix.ps1 -Mode set -Role $agent -Targets <파일:줄,...>"
    }
}

switch ($agent) {
    'code-writer' {
        if ($mode -eq 'write') {
            if ($prev -ne '') { Write-Deny 'code-writer 작성 모드는 파이프라인 첫 단계에서만 부릅니다. 이후에는 "수정 모드"로 시작하는 프롬프트만 허용됩니다.' }
        }
        elseif ($prev -eq 'architecture-reviewer') {
            if ($state.reviewVerdict -eq 'pass') { Write-Deny '리뷰가 통과했으므로 code-writer 수정 모드를 부를 수 없습니다. 다음은 test-writer입니다.' }
            if ($state.reviewFix -ge 2) { Write-Deny "리뷰 재작성 $limitMsg" }
            $state.reviewFix++
        }
        elseif ($prev -eq 'test-writer') {
            if ($state.testVerdict -eq 'pass') { Write-Deny '테스트가 성공했으므로 code-writer 수정 모드를 부를 수 없습니다. 다음은 docs-writer입니다.' }
            if ($state.testFix -ge 2) { Write-Deny "테스트 수정 $limitMsg" }
            $state.testFix++
        }
        else { Write-Deny "code-writer 수정 모드는 architecture-reviewer나 test-writer 다음에만 부릅니다(직전: '$prev')." }
    }
    'architecture-reviewer' {
        if ($prev -ne 'code-writer') { Write-Deny "architecture-reviewer는 code-writer 다음에만 부릅니다(직전: '$prev')." }
    }
    'test-writer' {
        if ($prev -eq 'architecture-reviewer') {
            if ($state.reviewVerdict -eq 'fail') { Write-Deny '리뷰에 BLOCKER 위반이 남아 있습니다. code-writer 수정 모드로 고치거나, 한도를 넘었으면 중단하세요.' }
            if (-not $state.testStarted) {
                if ($mode -ne 'write') { Write-Deny '첫 test-writer 호출은 작성 모드여야 합니다.' }
                $state.testStarted = $true
            }
            elseif ($mode -eq 'write') { Write-Deny '테스트는 이미 작성됐습니다. 프로덕션 수정 뒤에는 "재실행 모드" 또는 "수정 모드"로 부르세요.' }
        }
        elseif ($prev -eq 'test-writer') {
            if ($mode -ne 'fix') { Write-Deny 'test-writer 다음에 다시 부를 때는 "수정 모드"만 허용됩니다.' }
            if ($state.testVerdict -eq 'pass') { Write-Deny '테스트가 성공했으므로 수정할 것이 없습니다. 다음은 docs-writer입니다.' }
            if ($state.testFix -ge 2) { Write-Deny "테스트 수정 $limitMsg" }
            $state.testFix++
        }
        else { Write-Deny "test-writer는 architecture-reviewer 통과 뒤에만 부릅니다(직전: '$prev')." }
        $state.testVerdict = ''
    }
    'docs-writer' {
        if ($prev -ne 'test-writer') { Write-Deny "docs-writer는 test-writer 다음에만 부릅니다(직전: '$prev')." }
        if ($state.testVerdict -eq 'fail') { Write-Deny '실패한 테스트가 남아 있습니다. 수정 루프를 돌리거나, 한도를 넘었으면 중단하세요.' }
    }
    'committer' {
        if ($prev -ne 'docs-writer') { Write-Deny "committer는 docs-writer 다음에만 부릅니다(직전: '$prev')." }
    }
}

if ($agent -eq 'architecture-reviewer') { $state.reviewVerdict = '' }
$state.last = $agent
Save-State $state
exit 0
