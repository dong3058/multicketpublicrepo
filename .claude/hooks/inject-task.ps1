$ErrorActionPreference = 'Continue'

# UserPromptSubmit 훅 — 요청이 시작될 때마다 프로젝트 루트의 task.md를 컨텍스트에 붙인다.
# CLAUDE.md에도 "task.md가 작업 목록"이라고 적어 두었지만, 긴 대화에서 놓치지 않도록 훅으로 매 요청마다 다시 강조한다.

# 0. 훅 입력(JSON)은 쓰지 않지만 stdin은 비워 둔다.
[Console]::In.ReadToEnd() | Out-Null

# 1. 프로젝트 루트 — 셸이 하위 폴더로 이동한 상태에서도 루트의 task.md를 읽는다.
$root = if ($env:CLAUDE_PROJECT_DIR) { $env:CLAUDE_PROJECT_DIR } else { git rev-parse --show-toplevel 2>$null }
if (-not $root) { exit 0 }
$taskFile = Join-Path $root 'task.md'
if (-not (Test-Path $taskFile)) { exit 0 }

# 2. UTF-8로 읽는다 — Windows PowerShell 5.1의 Get-Content 기본 인코딩(시스템 코드페이지)으로 읽으면 한글이 깨진다.
$task = [System.IO.File]::ReadAllText($taskFile, [System.Text.Encoding]::UTF8)
if ([string]::IsNullOrWhiteSpace($task)) { exit 0 }

$context = "[task.md — 이번 브랜치의 작업 목록. 이 목록을 기준으로 작업 범위를 정하고, 목록 밖의 변경은 먼저 확인할 것]`n`n" + $task.Trim()
$output = @{
    hookSpecificOutput = @{
        hookEventName     = 'UserPromptSubmit'
        additionalContext = $context
    }
} | ConvertTo-Json -Compress -Depth 3

# 3. stdout도 BOM 없는 UTF-8로 쓴다.
$utf8NoBom = New-Object System.Text.UTF8Encoding($false)
$writer = New-Object System.IO.StreamWriter([Console]::OpenStandardOutput(), $utf8NoBom)
$writer.Write($output)
$writer.Flush()
exit 0
