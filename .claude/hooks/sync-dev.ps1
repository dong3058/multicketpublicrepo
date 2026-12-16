$ErrorActionPreference = 'Stop'

# SessionStart 훅 — 세션이 시작될 때마다 현재 브랜치를 origin/dev로 자동 동기화한다.
# 여러 worktree를 오가며 작업하다 보면 세션을 열 때마다 dev보다 수백 커밋씩 뒤처져 있는 경우가 많아,
# 매번 수동으로 fetch+merge를 묻지 않도록 세션 시작 시점에 한 번 맞춘다.
# master·dev 자신, 커밋되지 않은 변경사항이 있는 경우, 이미 merge가 진행 중인 경우는 건드리지 않고
# 그냥 지나간다 — 자동 커밋이나 강제 처리는 하지 않고, 충돌이 나면 되돌린 뒤 메시지만 남긴다.

[Console]::In.ReadToEnd() | Out-Null

function Write-HookResult([string]$Message) {
    $utf8NoBom = New-Object System.Text.UTF8Encoding($false)
    $writer = New-Object System.IO.StreamWriter([Console]::OpenStandardOutput(), $utf8NoBom)
    $output = @{ systemMessage = $Message } | ConvertTo-Json -Compress -Depth 3
    $writer.Write($output)
    $writer.Flush()
}

try {
    $branch = git rev-parse --abbrev-ref HEAD 2>$null
    if (-not $branch -or $branch -eq 'HEAD' -or $branch -eq 'master' -or $branch -eq 'dev') { exit 0 }

    # merge가 이미 진행 중이거나 커밋되지 않은 변경사항이 있으면 손대지 않는다.
    git rev-parse -q --verify MERGE_HEAD *> $null
    if ($LASTEXITCODE -eq 0) { exit 0 }
    if (git status --porcelain) { exit 0 }

    git fetch origin dev --quiet 2>&1 | Out-Null
    if ($LASTEXITCODE -ne 0) { exit 0 }

    $behind = git rev-list --count HEAD..origin/dev 2>$null
    if (-not $behind -or [int]$behind -eq 0) { exit 0 }

    git merge origin/dev --no-edit --quiet 2>&1 | Out-Null
    if ($LASTEXITCODE -ne 0) {
        git merge --abort 2>&1 | Out-Null
        Write-HookResult "origin/dev 자동 병합 중 충돌이 발생해 중단했습니다 ($branch) - 수동으로 git merge origin/dev 를 실행해 해결하세요."
        exit 0
    }

    Write-HookResult "origin/dev에서 $behind 개 커밋을 $branch 브랜치에 병합했습니다."
}
catch {
    exit 0
}
exit 0
