param(
    [Parameter(Mandatory = $true)][ValidateSet('baseline', 'list', 'clear', 'status', 'stop', 'resume')][string]$Mode,
    [string]$Reason
)
$ErrorActionPreference = 'Stop'

# 에이전트 파이프라인이 "이번에 작업한 파일"만 다루도록, 시작 시점의 작업 트리 상태를 기록하고 비교한다.
# 기록은 워크트리별 git 디렉터리 안에 둬서 커밋되거나 다른 워크트리와 섞이지 않는다.
#   baseline : 새로 시작 — 시작 시점 기록, 이전 실행 기록 전부 삭제
#   list     : 시작 이후 바뀐 파일
#   stop     : 중단 — 시작 시점 기록은 남기고(재개 시 이전 실패 코드도 목록에 들어가게), 사유·마지막 상태를 보관
#   status   : NONE(진행 중인 파이프라인 없음) / STOPPED(중단됨) / LEFTOVER(끝맺지 못한 기록이 남음)
#   resume   : 이어서 — 시작 시점 기록은 그대로 두고 단계·횟수·수정 모드·중단 기록만 지움(1단계부터 다시)
#   clear    : 정상 종료 — 전부 삭제
# 수정 모드 기록(pipeline-fix/)은 pipeline-fix.ps1이 다루고, 여기서는 함께 지우기만 한다.
$root = git rev-parse --show-toplevel
$gitDir = git rev-parse --absolute-git-dir
$baselineFile = Join-Path $gitDir 'pipeline-baseline.txt'
$fixDir = Join-Path $gitDir 'pipeline-fix'
$stateFile = Join-Path $gitDir 'pipeline-state.json'     # pipeline-agent-gate.ps1의 단계·횟수 상태
$stoppedFile = Join-Path $gitDir 'pipeline-stopped.json' # 중단 사유와 중단 시점의 상태
$utf8NoBom = New-Object System.Text.UTF8Encoding($false)

function Remove-RunRecords([switch]$KeepStopped) {
    $targets = @($stateFile, $fixDir, (Join-Path $gitDir 'pipeline-fixmode.txt'))
    if (-not $KeepStopped) { $targets += $stoppedFile }
    foreach ($f in $targets) {
        if (Test-Path $f) { Remove-Item -LiteralPath $f -Recurse -Force -Confirm:$false }
    }
}

function Get-DirtyFiles {
    # 이름 변경(R)은 새 경로만 쓴다. -uall로 새 폴더 안의 파일도 하나씩 나열한다.
    $lines = git -c core.quotepath=off status --porcelain=v1 -uall
    foreach ($line in $lines) {
        if ($line.Length -lt 4) { continue }
        $path = $line.Substring(3)
        if ($path -match ' -> ') { $path = ($path -split ' -> ')[-1] }
        $path.Trim('"')
    }
}

function Get-Fingerprints([string[]]$paths) {
    # 시작 전에 이미 바뀌어 있던 파일을 파이프라인이 또 고쳤는지 알기 위해 내용 해시를 함께 남긴다.
    # 가드 훅이 도구 호출마다 부르므로 git hash-object는 한 번에 묶어 호출한다.
    $result = @{}
    $existing = @($paths | Where-Object { Test-Path -LiteralPath (Join-Path $root $_) -PathType Leaf })
    foreach ($p in $paths) { $result[$p] = 'deleted' }
    if ($existing.Count -gt 0) {
        Push-Location $root
        try { $hashes = @(git hash-object -- $existing) } finally { Pop-Location }
        for ($i = 0; $i -lt $existing.Count; $i++) { $result[$existing[$i]] = $hashes[$i] }
    }
    return $result
}

function Get-ChangedFiles {
    $before = @{}
    foreach ($line in [System.IO.File]::ReadAllLines($baselineFile, [System.Text.Encoding]::UTF8)) {
        if ($line -eq '') { continue }
        $parts = $line -split "`t"
        $before[$parts[0]] = $parts[1]
    }
    $dirty = @(Get-DirtyFiles)
    $fp = Get-Fingerprints $dirty
    foreach ($p in $dirty) {
        if (-not $before.ContainsKey($p) -or $before[$p] -ne $fp[$p]) { $p }
    }
}

switch ($Mode) {
    'baseline' {
        Remove-RunRecords
        $dirty = @(Get-DirtyFiles)
        $fp = Get-Fingerprints $dirty
        $entries = foreach ($p in $dirty) { "$p`t$($fp[$p])" }
        [System.IO.File]::WriteAllLines($baselineFile, [string[]]@($entries), $utf8NoBom)
        Write-Output "baseline 기록: $(@($entries).Count)개 파일 -> $baselineFile"
    }
    'list' {
        if (-not (Test-Path $baselineFile)) { Write-Error 'baseline이 없습니다. 파이프라인 시작 시 baseline을 먼저 기록하세요.' }
        Get-ChangedFiles
    }
    'stop' {
        if (-not (Test-Path $baselineFile)) { Write-Error '진행 중인 파이프라인이 없습니다.' }
        $state = if (Test-Path $stateFile) { [System.IO.File]::ReadAllText($stateFile, [System.Text.Encoding]::UTF8) | ConvertFrom-Json } else { $null }
        $record = [ordered]@{
            reason    = $Reason
            stoppedAt = (Get-Date).ToString('yyyy-MM-dd HH:mm:ss')
            state     = $state
            changed   = @(Get-ChangedFiles)
        }
        [System.IO.File]::WriteAllText($stoppedFile, ($record | ConvertTo-Json -Depth 6), $utf8NoBom)
        Remove-RunRecords -KeepStopped
        Write-Output "중단 기록: $stoppedFile (시작 시점 기록은 유지)"
    }
    'status' {
        if (-not (Test-Path $baselineFile)) { Write-Output 'NONE'; break }
        $changed = @(Get-ChangedFiles)
        if (Test-Path $stoppedFile) {
            $rec = [System.IO.File]::ReadAllText($stoppedFile, [System.Text.Encoding]::UTF8) | ConvertFrom-Json
            Write-Output "STOPPED"
            Write-Output "중단 시각: $($rec.stoppedAt)"
            Write-Output "중단 사유: $($rec.reason)"
            if ($rec.state) {
                Write-Output "재작성 $($rec.state.reviewFix)회 / 테스트 수정 $($rec.state.testFix)회, 마지막 단계: $($rec.state.last)"
                if ($rec.state.lastReviewReport) { Write-Output "--- 마지막 리뷰 보고 ---"; Write-Output $rec.state.lastReviewReport }
                if ($rec.state.lastTestReport) { Write-Output "--- 마지막 테스트 보고 ---"; Write-Output $rec.state.lastTestReport }
                if ($rec.state.fixDetail) { Write-Output "--- 남은 범위 밖 변경 ---"; Write-Output $rec.state.fixDetail }
            }
        }
        else { Write-Output 'LEFTOVER' }
        Write-Output "--- 시작 이후 바뀐 파일 $($changed.Count)개 ---"
        $changed
    }
    'resume' {
        if (-not (Test-Path $baselineFile)) { Write-Error '이어서 진행할 파이프라인 기록이 없습니다.' }
        Remove-RunRecords
        Write-Output "재개 준비: 시작 시점 기록 유지, 단계·횟수·중단 기록 초기화 — 바뀐 파일 $(@(Get-ChangedFiles).Count)개를 이어서 다룸"
    }
    'clear' {
        if (Test-Path $baselineFile) { Remove-Item -LiteralPath $baselineFile -Force -Confirm:$false }
        Remove-RunRecords
        Write-Output 'baseline·수정 모드·게이트 상태·중단 기록 삭제'
    }
}
