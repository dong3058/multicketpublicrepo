param(
    [Parameter(Mandatory = $true)][string]$Trailer,
    [string]$BaseBranch = 'dev'
)
$ErrorActionPreference = 'Stop'
[Console]::OutputEncoding = New-Object System.Text.UTF8Encoding($false)
. (Join-Path $PSScriptRoot 'local-agent-common.ps1')

# PR 본문 "생성"은 로컬 Ollama LLM에게 맡기고, push·gh pr 생성/갱신은 이 스크립트가 코드 레벨로 직접 한다.
# dev 모드(작업 브랜치 -> dev)만 지원한다 - master 릴리즈 PR은 CHANGELOG 버전 계산이 필요해 결정론적
# 로직이 더 맞으므로 기존 pr-writer 에이전트(클라우드 LLM)가 그대로 맡는다.
# 출력은 JSON 한 줄(stdout) - 호출한 에이전트는 이 값을 그대로 전달하기만 한다.

function Main {
    $root = git rev-parse --show-toplevel
    Push-Location $root
    try {
        $branch = (git rev-parse --abbrev-ref HEAD).Trim()
        if ($branch -eq $BaseBranch -or $branch -eq 'master') {
            return @{ error = ('현재 브랜치가 ' + $branch + ' 입니다. 작업 브랜치에서만 실행하세요.') }
        }
        $dirty = git status --porcelain
        if ($dirty) {
            return @{ error = '커밋되지 않은 변경이 있습니다. 먼저 커밋하세요(committer-local 또는 committer).' }
        }

        git fetch origin $BaseBranch | Out-Null
        if ($LASTEXITCODE -ne 0) { throw ('git fetch origin ' + $BaseBranch + ' 실패') }

        $commitLog = (git log ('origin/' + $BaseBranch + '..HEAD') --format='%s%n%b%n---') -join "`n"
        if ([string]::IsNullOrWhiteSpace($commitLog)) {
            return @{ error = ('origin/' + $BaseBranch + ' 대비 새 커밋이 없습니다.') }
        }
        $diffStat = (git diff ('origin/' + $BaseBranch + '...HEAD') --stat) -join "`n"
        $controllerDiff = (git diff ('origin/' + $BaseBranch + '...HEAD') -- '*Controller.java') -join "`n"
        if ($controllerDiff.Length -gt 8000) { $controllerDiff = $controllerDiff.Substring(0, 8000) + "`n...(생략)" }

        $taskMdPath = Join-Path $root 'task.md'
        $taskMd = if (Test-Path -LiteralPath $taskMdPath) { Get-Content -LiteralPath $taskMdPath -Raw -Encoding UTF8 } else { '(task.md 없음)' }
        $springdocPath = Join-Path $root '.claude/reference/libs/springdoc.md'
        $springdoc = if (Test-Path -LiteralPath $springdocPath) { Get-Content -LiteralPath $springdocPath -Raw -Encoding UTF8 } else { '(참고 자료 없음)' }

        $system = '당신은 mulTicket(공연 티켓팅 백엔드) 저장소의 PR 본문 생성기다. 작업 브랜치 -> dev PR 본문을 한국어로 만든다.' +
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

        $user = 'task.md:' + "`n" + $taskMd + "`n`n커밋 로그:`n" + $commitLog + "`n`n변경 통계:`n" + $diffStat + "`n`n컨트롤러 diff:`n" + $controllerDiff

        $raw = Invoke-LocalAgent -System $system -User $user
        $parsed = ConvertFrom-LocalAgentJson -Text $raw
        $title = [string]$parsed.title
        $body = [string]$parsed.body
        if ([string]::IsNullOrWhiteSpace($title) -or [string]::IsNullOrWhiteSpace($body)) {
            return @{ error = ('로컬 LLM이 title/body를 만들지 못했습니다: ' + $raw) }
        }
        if ($body -notmatch [regex]::Escape('## 내가 볼 것') -or $body -notmatch [regex]::Escape('## 클라이언트 개발자') -or $body -notmatch [regex]::Escape('## 기획자')) {
            return @{ error = ('PR 본문에 3개 섹션이 모두 없습니다(형식 위반). 원문: ' + $body) }
        }
        $fullBody = $body + "`n`n" + $Trailer

        $upstream = (git for-each-ref --format='%(upstream:short)' ('refs/heads/' + $branch)).Trim()
        if ([string]::IsNullOrWhiteSpace($upstream)) {
            git push -u origin $branch
            if ($LASTEXITCODE -ne 0) { throw 'git push -u 실패' }
        }
        else {
            $ahead = (git rev-list ($upstream + '..HEAD') --count).Trim()
            if ($ahead -ne '0') {
                git push origin $branch
                if ($LASTEXITCODE -ne 0) { throw 'git push 실패' }
            }
        }

        $tmp = [System.IO.Path]::GetTempFileName()
        [System.IO.File]::WriteAllText($tmp, $fullBody, (New-Object System.Text.UTF8Encoding($false)))
        try {
            $existingJson = gh pr list --head $branch --base $BaseBranch --json number,url --jq '.[0]' 2>$null
            $existing = if ($existingJson) { $existingJson | ConvertFrom-Json } else { $null }
            if ($existing -and $existing.number) {
                gh pr edit $existing.number --title $title --body-file $tmp | Out-Null
                if ($LASTEXITCODE -ne 0) { throw 'gh pr edit 실패' }
                $url = $existing.url
                $action = 'updated'
            }
            else {
                $url = (gh pr create --base $BaseBranch --head $branch --title $title --body-file $tmp).Trim()
                if ($LASTEXITCODE -ne 0) { throw 'gh pr create 실패' }
                $action = 'created'
            }
        }
        finally {
            Remove-Item -LiteralPath $tmp -Force -ErrorAction SilentlyContinue
        }

        return @{ url = $url; title = $title; action = $action }
    }
    finally {
        Pop-Location
    }
}

try {
    Main | ConvertTo-Json -Compress -Depth 6
}
catch {
    Write-LocalAgentError $_.Exception.Message
    exit 1
}
