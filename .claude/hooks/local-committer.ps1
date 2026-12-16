param(
    [string[]]$Targets,
    [Parameter(Mandatory = $true)][string]$Trailer
)
$ErrorActionPreference = 'Stop'
[Console]::OutputEncoding = New-Object System.Text.UTF8Encoding($false)
. (Join-Path $PSScriptRoot 'local-agent-common.ps1')

# 커밋 메시지 "생성"은 로컬 Ollama LLM에게 맡기고, git add/commit은 이 스크립트가 코드 레벨로 직접 한다.
# 기존 committer 에이전트(클라우드 LLM, commit 스킬)를 대체하는 로컬 경로이며, 기존 것은 그대로 둔다.
# 출력은 JSON 한 줄(stdout) — 호출한 에이전트는 이 값을 그대로 전달하기만 한다.

function Main {
    $root = (git rev-parse --show-toplevel).Replace('\', '/')
    Push-Location $root
    try {
        function Get-DirtyFiles {
            $lines = git -c core.quotepath=off status --porcelain=v1 -uall
            foreach ($line in $lines) {
                if ($line.Length -lt 4) { continue }
                $status = $line.Substring(0, 2)
                $path = $line.Substring(3)
                if ($path -match ' -> ') { $path = ($path -split ' -> ')[-1] }
                [pscustomobject]@{ status = $status; path = $path.Trim('"') }
            }
        }

        $dirty = @(Get-DirtyFiles)
        if ($Targets -and $Targets.Count -gt 0) {
            $targetSet = @($Targets | ForEach-Object { $_.Replace('\', '/') })
            $dirty = @($dirty | Where-Object { $targetSet -contains $_.path })
        }
        if ($dirty.Count -eq 0) {
            return @{ commits = @(); skipped = @(); message = '커밋할 변경이 없습니다.' }
        }

        # --- 시크릿 의심 검사 (commit 스킬 BLOCKER와 동일한 취지) ---
        $riskyPattern = '\.ya?ml$|docker-compose\.yml$|\.env'
        $secretPattern = '(?i)\b(password|secret|token|credential)\b\s*[:=]\s*(.+)$'
        $suspects = New-Object System.Collections.Generic.List[string]
        foreach ($f in $dirty) {
            if ($f.path -notmatch $riskyPattern) { continue }
            $full = Join-Path $root $f.path
            $lines =
            if (-not (Test-Path -LiteralPath $full -PathType Leaf)) { @() }
            elseif ($f.status.Substring(0, 2) -eq '??') { Get-Content -LiteralPath $full -Encoding UTF8 }
            else { git diff -- $f.path | Where-Object { $_.StartsWith('+') -and -not $_.StartsWith('+++') } | ForEach-Object { $_.Substring(1) } }
            foreach ($line in $lines) {
                $m = [regex]::Match($line, $secretPattern)
                if (-not $m.Success) { continue }
                $value = $m.Groups[2].Value.Trim()
                if ($value.Length -lt 12) { continue }
                if ($value.StartsWith('${')) { continue }
                $suspects.Add($f.path + ': ' + $line.Trim())
            }
        }
        if ($suspects.Count -gt 0) {
            return @{ commits = @(); skipped = @(); blocked = $true; suspects = $suspects.ToArray(); message = '시크릿으로 보이는 값이 있어 스테이징을 멈췄습니다. 확인 후 다시 실행하세요.' }
        }

        # --- 구현 순서 버킷 분류: 기타(공통/설정) -> 포트 -> adapter -> 서비스 -> 컨트롤러 -> 테스트 -> 문서 ---
        $bucketOrder = @('기타', '포트', 'adapter', '서비스', '컨트롤러', '테스트', '문서')
        function Get-Bucket([string]$path) {
            if ($path -match '/src/test/' -or $path -match 'Test\.java$') { return '테스트' }
            if ($path -match '^docs/' -or $path -eq 'CHANGELOG.md') { return '문서' }
            if ($path -match '^domain/.*/port/') { return '포트' }
            if ($path -match '^infra/') { return 'adapter' }
            if ($path -match '^domain/' -and $path -match 'Service\.java$') { return '서비스' }
            if ($path -match '^app/' -and ($path -match 'Controller\.java$' -or $path -match '/batch/' -or $path -match '/scheduler/')) { return '컨트롤러' }
            if ($path -match '^domain/') { return '포트' }
            return '기타'
        }
        $buckets = [ordered]@{}
        foreach ($b in $bucketOrder) { $buckets[$b] = New-Object System.Collections.Generic.List[string] }
        foreach ($f in $dirty) { $buckets[(Get-Bucket $f.path)].Add($f.path) }

        $system = '당신은 mulTicket(공연 티켓팅 백엔드) 저장소의 커밋 메시지 생성기다. 주어진 git diff만 보고 한국어로 커밋 메시지 재료를 만든다.' +
        "`n규칙:" +
        "`n- 코드/변수명/클래스명/경로는 원래 표기 그대로 두고, 설명은 한국어로만 쓴다(한자 금지)." +
        "`n- type은 feat/fix/docs/style/refactor/test/chore 중 diff 성격에 맞는 하나." +
        "`n- summary는 한 줄 한국어 요약(따옴표·마침표 없이)." +
        "`n- what/how/why는 각각 한 문장." +
        "`n- 반드시 아래 JSON 하나만 출력한다. 다른 설명이나 코드펜스를 붙이지 않는다." +
        "`n{""type"":""..."",""summary"":""..."",""what"":""..."",""how"":""..."",""why"":""...""}"

        $allowedTypes = @('feat', 'fix', 'docs', 'style', 'refactor', 'test', 'chore')
        $commits = New-Object System.Collections.Generic.List[object]
        foreach ($bucket in $bucketOrder) {
            $files = $buckets[$bucket].ToArray()
            if ($files.Count -eq 0) { continue }

            $diffParts = foreach ($p in $files) {
                $full = Join-Path $root $p
                $d = (git diff -- $p) -join "`n"
                if ([string]::IsNullOrWhiteSpace($d) -and (Test-Path -LiteralPath $full -PathType Leaf)) {
                    $content = Get-Content -LiteralPath $full -Raw -Encoding UTF8
                    $d = '(새 파일) ' + $p + "`n" + $content
                }
                $d
            }
            $diffText = ($diffParts -join "`n---`n")
            if ($diffText.Length -gt 12000) { $diffText = $diffText.Substring(0, 12000) + "`n...(생략)" }
            $user = '대상 파일: ' + ($files -join ', ') + "`n`n" + $diffText

            $raw = Invoke-LocalAgent -System $system -User $user
            $parsed = ConvertFrom-LocalAgentJson -Text $raw
            $type = [string]$parsed.type
            if ($allowedTypes -notcontains $type) { $type = 'chore' }
            # 버킷이 이미 파일 성격을 확정하므로, 테스트/문서 버킷은 LLM 판단과 무관하게 type을 강제한다.
            if ($bucket -eq '테스트') { $type = 'test' }
            elseif ($bucket -eq '문서') { $type = 'docs' }
            $summary = [string]$parsed.summary
            if ([string]::IsNullOrWhiteSpace($summary)) { throw ('로컬 LLM이 summary를 만들지 못했습니다(버킷: ' + $bucket + '): ' + $raw) }

            $titleLine = $type + ': ' + $summary
            $bodyLines = @(
                $titleLine
                ''
                '- 무엇을: ' + [string]$parsed.what
                '- 어떻게: ' + [string]$parsed.how
                '- 왜: ' + [string]$parsed.why
                ''
                $Trailer
            )
            $msg = $bodyLines -join "`n"
            $tmp = [System.IO.Path]::GetTempFileName()
            [System.IO.File]::WriteAllText($tmp, $msg, (New-Object System.Text.UTF8Encoding($false)))
            try {
                git add -- $files
                if ($LASTEXITCODE -ne 0) { throw ('git add 실패: ' + ($files -join ', ')) }
                git commit -F $tmp | Out-Null
                if ($LASTEXITCODE -ne 0) { throw ('git commit 실패(버킷: ' + $bucket + ')') }
            }
            finally {
                Remove-Item -LiteralPath $tmp -Force -ErrorAction SilentlyContinue
            }
            $hash = (git rev-parse --short HEAD).Trim()
            $commits.Add(@{ hash = $hash; title = $titleLine; files = $files })
        }

        return @{ commits = $commits.ToArray(); skipped = @(); message = ($commits.Count.ToString() + '개 커밋 생성') }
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
