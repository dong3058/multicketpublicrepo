param(
    [int]$Days = 7,
    [string]$OutDir,
    [string]$BaseBranch = 'dev'
)
$ErrorActionPreference = 'Stop'
[Console]::OutputEncoding = New-Object System.Text.UTF8Encoding($false)

# local-committer.ps1 / local-pr-writer.ps1가 실제 추론 때 쓰는 system/user 프롬프트와 똑같은 모양으로
# (diff -> 커밋 JSON), (커밋로그/diff/task.md -> PR 본문 JSON) 학습 데이터를 만든다.
# 이 저장소의 git/gh 기록만 읽는다 — 수정하거나 커밋하지 않는다. 파인튜닝 자체는 이 스크립트의 범위 밖이다.
$utf8NoBom = New-Object System.Text.UTF8Encoding($false)

function Write-JsonLine([string]$Path, [hashtable]$Record) {
    $line = $Record | ConvertTo-Json -Compress -Depth 10
    [System.IO.File]::AppendAllText($Path, $line + "`n", $utf8NoBom)
}

function Get-DiffText([string[]]$GitArgs, [int]$MaxLen = 6000) {
    $d = (git -c core.quotepath=off @GitArgs -- . ':!**/generated/**' ':!**/build/**' ':!*.lock' 2>$null) -join "`n"
    if ($d.Length -gt $MaxLen) { $d = $d.Substring(0, $MaxLen) + "`n...(생략)" }
    return $d
}

$root = git rev-parse --show-toplevel
Push-Location $root
try {
    if (-not $OutDir) { $OutDir = Join-Path $root '..\training-data' }
    New-Item -ItemType Directory -Force -Path $OutDir | Out-Null
    $commitsPath = Join-Path $OutDir 'commits.jsonl'
    $prsPath = Join-Path $OutDir 'prs.jsonl'
    if (Test-Path $commitsPath) { Remove-Item $commitsPath -Force }
    if (Test-Path $prsPath) { Remove-Item $prsPath -Force }

    $commitSystem = '당신은 mulTicket(공연 티켓팅 백엔드) 저장소의 커밋 메시지 생성기다. 주어진 git diff만 보고 한국어로 커밋 메시지 재료를 만든다.' +
    "`n규칙:" +
    "`n- 코드/변수명/클래스명/경로는 원래 표기 그대로 두고, 설명은 한국어로만 쓴다(한자 금지)." +
    "`n- type은 feat/fix/docs/style/refactor/test/chore 중 diff 성격에 맞는 하나." +
    "`n- summary는 한 줄 한국어 요약(따옴표·마침표 없이)." +
    "`n- what/how/why는 각각 한 문장." +
    "`n- 반드시 아래 JSON 하나만 출력한다. 다른 설명이나 코드펜스를 붙이지 않는다." +
    "`n{""type"":""..."",""summary"":""..."",""what"":""..."",""how"":""..."",""why"":""...""}"

    # --- 1. 커밋 -> (diff, 커밋메시지 JSON) ---
    $shas = @(git log $BaseBranch --since="$Days days ago" --no-merges --format='%H')
    $commitCount = 0
    foreach ($sha in $shas) {
        $body = (git log -1 --format='%B' $sha) -join "`n"
        $firstLine = ($body -split "`n")[0]
        $m = [regex]::Match($firstLine, '^(?<type>[a-z]+):\s*(?<summary>.+)$')
        if (-not $m.Success) { continue }
        # 불릿 설명이 길면 다음 줄로 들여쓰기해 이어 쓰는 경우가 실제로 있어(예: 819609e), 다음
        # 불릿(또는 트레일러·본문 끝) 전까지 여러 줄을 전부 잡고 공백 하나로 합친다.
        $what = [regex]::Match($body, '(?ms)^- 무엇을:\s*(.*?)(?=\n- 어떻게:|\n- 왜:|\nCo-Authored-By:|\z)')
        $how = [regex]::Match($body, '(?ms)^- 어떻게:\s*(.*?)(?=\n- 왜:|\nCo-Authored-By:|\z)')
        $why = [regex]::Match($body, '(?ms)^- 왜:\s*(.*?)(?=\nCo-Authored-By:|\z)')
        if (-not ($what.Success -and $how.Success -and $why.Success)) { continue }

        $files = @(git show $sha --format='' --name-only -- . ':!**/generated/**' ':!**/build/**' ':!*.lock')
        if ($files.Count -eq 0) { continue }
        $diffText = Get-DiffText @('show', $sha, '--format=')
        if ([string]::IsNullOrWhiteSpace($diffText)) { continue }

        $assistant = @{
            type    = $m.Groups['type'].Value
            summary = $m.Groups['summary'].Value.Trim()
            what    = [regex]::Replace($what.Groups[1].Value, '\s+', ' ').Trim()
            how     = [regex]::Replace($how.Groups[1].Value, '\s+', ' ').Trim()
            why     = [regex]::Replace($why.Groups[1].Value, '\s+', ' ').Trim()
        } | ConvertTo-Json -Compress

        $user = '대상 파일: ' + ($files -join ', ') + "`n`n" + $diffText
        Write-JsonLine $commitsPath @{
            messages = @(
                @{ role = 'system'; content = $commitSystem }
                @{ role = 'user'; content = $user }
                @{ role = 'assistant'; content = $assistant }
            )
        }
        $commitCount++
    }

    # --- 2. dev PR -> (커밋로그/diff/task.md, PR본문 JSON) ---
    $springdocPath = Join-Path $root '.claude/reference/libs/springdoc.md'
    $springdoc = if (Test-Path $springdocPath) { Get-Content -LiteralPath $springdocPath -Raw -Encoding UTF8 } else { '(참고 자료 없음)' }
    $prSystem = '당신은 mulTicket(공연 티켓팅 백엔드) 저장소의 PR 본문 생성기다. 작업 브랜치 -> dev PR 본문을 한국어로 만든다.' +
    "`n본문은 정확히 아래 3개 섹션이어야 한다(제목 텍스트 그대로 사용):" +
    "`n" +
    "`n## 내가 볼 것" +
    "`n### 요약" +
    "`n(task.md 항목 번호 기준 요약)" +
    "`n### 동작 변경" +
    "`n### 테스트" +
    "`n(테스트 결과를 알 수 없으면 ""테스트 결과 전달 없음""이라고 쓴다)" +
    "`n### 리뷰 포인트" +
    "`n" +
    "`n## 클라이언트 개발자" +
    "`n변경된 API 경로만 담는다. 아래 참고 자료의 경로 계산 규칙을 따른다." +
    "`n### 추가" +
    "`n### 수정" +
    "`n### 삭제" +
    "`n(해당 없으면 ""API 변경 없음"" 한 줄)" +
    "`n" +
    "`n## 기획자" +
    "`n사용자(관객·창작자·관리자)가 겪는 변화로 설명한다. 클래스·메서드명을 쓰지 않는다." +
    "`n### 새로 생긴 동작" +
    "`n### 바뀐 동작" +
    "`n### 없어진 동작" +
    "`n(해당 없는 소제목은 ""없음"")" +
    "`n" +
    "`nAPI 경로 참고 자료:" +
    "`n" + $springdoc +
    "`n" +
    "`n제목은 ""type: 한글 요약"" 형식(type은 feat/fix/docs/style/refactor/test/chore 중 하나)." +
    "`n반드시 아래 JSON 하나만 출력한다. 다른 설명이나 코드펜스를 붙이지 않는다. body 안의 줄바꿈은 JSON 문자열 규칙대로 \n으로 이스케이프한다." +
    "`n{""title"":""..."",""body"":""...""}"

    $sinceIso = (Get-Date).AddDays(-$Days).ToString('yyyy-MM-dd')
    $prsRaw = gh pr list --state merged --base $BaseBranch --search ("merged:>=" + $sinceIso) --json number,title,body,mergeCommit,baseRefName --limit 100
    $prs = $prsRaw | ConvertFrom-Json
    $prCount = 0
    foreach ($pr in $prs) {
      try {
        if (-not $pr.mergeCommit -or -not $pr.mergeCommit.oid) { continue }
        $mergeSha = $pr.mergeCommit.oid
        # 머지 커밋의 두 번째 부모가 PR 브랜치 쪽이다(일반 병합 커밋 기준).
        $parents = @(git log -1 --format='%P' $mergeSha) -split ' '
        if ($parents.Count -lt 2) { continue }
        $baseSha = $parents[0]
        $headSha = $parents[1]

        $commitLog = (git log ($baseSha + '..' + $headSha) --format='%s%n%b%n---') -join "`n"
        if ([string]::IsNullOrWhiteSpace($commitLog)) { continue }
        $diffStat = (git diff ($baseSha + '...' + $headSha) --stat) -join "`n"
        $controllerDiff = Get-DiffText @('diff', ($baseSha + '...' + $headSha)) 8000
        # git show <sha>:task.md 가 그 커밋에 task.md가 없으면 stderr로 fatal을 찍는데, $ErrorActionPreference
        # ='Stop'과 겹치면 2>$null로도 못 막고 스크립트가 끝나는 걸 실측으로 확인해 존재 여부를 먼저 따로 검사한다.
        $ErrorActionPreference = 'Continue'
        git cat-file -e ($headSha + ':task.md') 2>$null
        $taskExists = ($LASTEXITCODE -eq 0)
        $ErrorActionPreference = 'Stop'
        $taskMd = if ($taskExists) { (git show ($headSha + ':task.md')) -join "`n" } else { '' }
        if ([string]::IsNullOrWhiteSpace($taskMd)) { $taskMd = '(task.md 없음)' }

        $bodyText = [string]$pr.body
        # 귀속 트레일러는 실제 호출 때 스크립트가 따로 붙이는 부분이라 학습 대상(assistant 출력)에서는 뗀다.
        $bodyText = [regex]::Replace($bodyText, '(?s)\r?\nCo-Authored-By:.*$', '')
        $bodyText = [regex]::Replace($bodyText, '(?s)\r?\n🤖 Generated with.*$', '')
        $bodyText = $bodyText.Trim()
        if ($bodyText -notmatch [regex]::Escape('## 내가 볼 것') -or $bodyText -notmatch [regex]::Escape('## 클라이언트 개발자') -or $bodyText -notmatch [regex]::Escape('## 기획자')) { continue }

        $assistant = @{ title = [string]$pr.title; body = $bodyText } | ConvertTo-Json -Compress
        $user = 'task.md:' + "`n" + $taskMd + "`n`n커밋 로그:`n" + $commitLog + "`n`n변경 통계:`n" + $diffStat + "`n`n컨트롤러 diff:`n" + $controllerDiff
        Write-JsonLine $prsPath @{
            messages = @(
                @{ role = 'system'; content = $prSystem }
                @{ role = 'user'; content = $user }
                @{ role = 'assistant'; content = $assistant }
            )
        }
        $prCount++
      }
      catch {
          Write-Output ('PR #' + $pr.number + ' 건너뜀: ' + $_.Exception.Message)
      }
    }

    Write-Output ('커밋 예시 ' + $commitCount + '개 -> ' + $commitsPath)
    Write-Output ('PR 예시 ' + $prCount + '개 -> ' + $prsPath)
}
finally {
    Pop-Location
}
