param(
    [Parameter(Mandatory = $true)][ValidateSet('set', 'verify', 'clear', 'ranges')][string]$Mode,
    [ValidateSet('code-writer', 'test-writer')][string]$Role,
    [string[]]$Targets,
    [string]$File
)
$ErrorActionPreference = 'Stop'

# 수정 모드의 "지적된 메서드만 고친다"를 강제한다.
#   set    : 수정 대상 위치(파일:줄 또는 파일:시작-끝)를 받아, 그 줄이 속한 메서드 전체를 허용 범위로 계산하고
#            파일 사본을 남긴다. 가드 훅은 이 기록의 파일 목록으로 편집을 막고, 게이트 훅은 끝난 뒤 verify를 부른다.
#   verify : 사본과 현재 파일을 비교해 허용 범위 밖에서 바뀐 덩어리를 찾는다. 줄 번호는 사본 기준이라
#            수정 도중 줄이 밀려도 지적 위치와 그대로 맞는다.
#   ranges : (점검용) -File의 멤버 구간을 출력한다.
$root = (git rev-parse --show-toplevel).Replace('\', '/').TrimEnd('/')
$gitDir = git rev-parse --absolute-git-dir
$fixDir = Join-Path $gitDir 'pipeline-fix'
$fixFile = Join-Path $fixDir 'fix.json'
$utf8NoBom = New-Object System.Text.UTF8Encoding($false)

function Get-LineOf([int[]]$lineStarts, [int]$idx) {
    $lo = 0; $hi = $lineStarts.Count - 1
    while ($lo -lt $hi) { $mid = [int][Math]::Ceiling(($lo + $hi) / 2); if ($lineStarts[$mid] -le $idx) { $lo = $mid } else { $hi = $mid - 1 } }
    return $lo + 1
}

function Get-JavaLayout([string]$text) {
    # 문자열·문자·주석을 건너뛰며 중괄호 블록을 따라가, 클래스 본문 바로 아래의 멤버(메서드·생성자·필드·초기화 블록)
    # 구간을 모은다. 메서드 안의 람다·익명 클래스·지역 클래스는 바깥 메서드 구간에 포함된다.
    $lineStarts = New-Object System.Collections.Generic.List[int]
    $lineStarts.Add(0)
    for ($k = 0; $k -lt $text.Length; $k++) { if ($text[$k] -eq "`n") { $lineStarts.Add($k + 1) } }
    $ls = $lineStarts.ToArray()

    $segments = New-Object System.Collections.Generic.List[object]
    $stack = New-Object System.Collections.Generic.List[object]
    $top = @{ hdr = 0; segStart = $null }
    $headerEnd = 0
    $typeRegex = '(^|[\s;{}])(class|interface|enum|record|@interface)\s+[A-Za-z_]\w*'
    $n = $text.Length
    $i = 0
    while ($i -lt $n) {
        $c = $text[$i]
        $cur = if ($stack.Count -gt 0) { $stack[$stack.Count - 1] } else { $null }
        $atMemberLevel = ($null -ne $cur) -and $cur.kind -eq 'class' -and -not $cur.inMember

        if ($c -eq '/' -and $i + 1 -lt $n -and ($text[$i + 1] -eq '/' -or $text[$i + 1] -eq '*')) {
            if ($atMemberLevel -and $null -eq $cur.segStart) { $cur.segStart = Get-LineOf $ls $i }
            if ($null -eq $cur -and $null -eq $top.segStart) { $top.segStart = Get-LineOf $ls $i }
            if ($text[$i + 1] -eq '/') { $j = $text.IndexOf("`n", $i); $i = if ($j -lt 0) { $n } else { $j } }
            else { $j = $text.IndexOf('*/', $i + 2); $i = if ($j -lt 0) { $n } else { $j + 2 } }
            continue
        }
        if ([char]::IsWhiteSpace($c)) { $i++; continue }
        if ($atMemberLevel -and $null -eq $cur.segStart) { $cur.segStart = Get-LineOf $ls $i }
        if ($null -eq $cur -and $null -eq $top.segStart) { $top.segStart = Get-LineOf $ls $i }

        if ($c -eq '"') {
            if ($i + 2 -lt $n -and $text[$i + 1] -eq '"' -and $text[$i + 2] -eq '"') {
                $j = $text.IndexOf('"""', $i + 3); $i = if ($j -lt 0) { $n } else { $j + 3 }; continue
            }
            $i++
            while ($i -lt $n -and $text[$i] -ne '"' -and $text[$i] -ne "`n") { if ($text[$i] -eq '\') { $i++ }; $i++ }
            $i++; continue
        }
        if ($c -eq "'") {
            $i++
            while ($i -lt $n -and $text[$i] -ne "'" -and $text[$i] -ne "`n") { if ($text[$i] -eq '\') { $i++ }; $i++ }
            $i++; continue
        }
        if ($c -eq '{') {
            $hdrFrom = if ($null -ne $cur) { $cur.hdr } else { $top.hdr }
            $header = $text.Substring($hdrFrom, $i - $hdrFrom)
            $header = [regex]::Replace($header, '/\*.*?\*/', ' ', 'Singleline')
            $header = [regex]::Replace($header, '//[^\n]*', ' ')
            $isType = $header -match $typeRegex
            if ($null -eq $cur) {
                $kind = if ($isType) { 'class' } else { 'other' }
                if ($isType -and $headerEnd -eq 0) {
                    $startLine = if ($null -ne $top.segStart) { $top.segStart } else { Get-LineOf $ls $i }
                    $headerEnd = $startLine - 1
                }
                $inMember = $false
            }
            elseif ($atMemberLevel) {
                $kind = if ($isType) { 'class' } else { 'member' }
                $inMember = ($kind -eq 'member')
            }
            else {
                $kind = if ($isType) { 'class' } else { 'other' }
                $inMember = $cur.inMember
            }
            $stack.Add(@{ kind = $kind; inMember = $inMember; hdr = $i + 1; segStart = $null })
            $i++; continue
        }
        if ($c -eq '}') {
            if ($stack.Count -gt 0) {
                $closed = $stack[$stack.Count - 1]
                $stack.RemoveAt($stack.Count - 1)
                $parent = if ($stack.Count -gt 0) { $stack[$stack.Count - 1] } else { $null }
                if ($null -ne $parent) {
                    if ($parent.kind -eq 'class' -and -not $parent.inMember -and $closed.kind -eq 'member') {
                        $s = if ($null -ne $parent.segStart) { $parent.segStart } else { Get-LineOf $ls $i }
                        $segments.Add(@{ s = $s; e = (Get-LineOf $ls $i) })
                    }
                    if ($parent.kind -eq 'class' -and -not $parent.inMember) { $parent.segStart = $null }
                    $parent.hdr = $i + 1
                }
                else { $top.hdr = $i + 1; $top.segStart = $null }
            }
            $i++; continue
        }
        if ($c -eq ';') {
            if ($atMemberLevel) {
                $s = if ($null -ne $cur.segStart) { $cur.segStart } else { Get-LineOf $ls $i }
                $segments.Add(@{ s = $s; e = (Get-LineOf $ls $i) })
                $cur.segStart = $null
            }
            if ($null -ne $cur) { $cur.hdr = $i + 1 } else { $top.hdr = $i + 1; $top.segStart = $null }
            $i++; continue
        }
        $i++
    }
    return @{ segments = $segments; headerEnd = $headerEnd; lineCount = $ls.Count }
}

function Get-AllowedRanges([string]$path, [string]$text, [object[]]$spans) {
    # 지적 줄이 속한 멤버 전체 + (자바면) package·import 영역. 멤버 밖(클래스 선언 줄 등)은 그 줄만.
    $ranges = New-Object System.Collections.Generic.List[object]
    if ($path -like '*.java') {
        $layout = Get-JavaLayout $text
        if ($layout.headerEnd -gt 0) { $ranges.Add(@{ s = 1; e = $layout.headerEnd; why = 'package·import' }) }
        foreach ($sp in $spans) {
            $ranges.Add(@{ s = $sp.s; e = $sp.e; why = '지적 위치' })
            foreach ($ln in @($sp.s, $sp.e)) {
                foreach ($seg in $layout.segments) {
                    if ($seg.s -le $ln -and $ln -le $seg.e) { $ranges.Add(@{ s = $seg.s; e = $seg.e; why = "지적 줄 $ln 이 속한 멤버" }) }
                }
            }
        }
    }
    else {
        foreach ($sp in $spans) { $ranges.Add(@{ s = [Math]::Max(1, $sp.s - 5); e = $sp.e + 5; why = '지적 위치 ±5줄(자바 외 파일)' }) }
    }
    return , $ranges.ToArray()
}

function Read-Utf8([string]$p) { return [System.IO.File]::ReadAllText($p, [System.Text.Encoding]::UTF8) }

switch ($Mode) {
    'set' {
        if (-not $Role) { Write-Error '-Role(code-writer|test-writer)이 필요합니다.' }
        $items = @($Targets | ForEach-Object { $_ -split '[,\s]+' } | Where-Object { $_ })
        # code-writer 수정이면, 직전 수정 보고의 "못 고침" 위치(게이트가 상태에 모아 둔 것)를 자동으로 더하고 비운다.
        $stateFile = Join-Path $gitDir 'pipeline-state.json'
        if ($Role -eq 'code-writer' -and (Test-Path $stateFile)) {
            $st = Read-Utf8 $stateFile | ConvertFrom-Json
            $carry = @($st.carryTargets | Where-Object { $_ })
            if ($carry.Count -gt 0) {
                foreach ($c in $carry) {
                    $cp = ($c -replace ':\d+(-\d+)?$', '')
                    if (Test-Path -LiteralPath (Join-Path $root $cp) -PathType Leaf) { $items += $c; Write-Output "못 고침 위치 자동 추가: $c" }
                    else { Write-Output "못 고침 위치 무시(파일 없음): $c" }
                }
                $st | Add-Member -NotePropertyName carryTargets -NotePropertyValue @() -Force
                [System.IO.File]::WriteAllText($stateFile, ($st | ConvertTo-Json -Compress), $utf8NoBom)
            }
        }
        $items = @($items | Select-Object -Unique)
        if ($items.Count -eq 0) { Write-Error '수정 대상 위치(파일:줄)가 하나 이상 필요합니다.' }
        $byFile = [ordered]@{}
        foreach ($t in $items) {
            $m = [regex]::Match($t.Replace('\', '/'), '^(?<p>.+?):(?<s>\d+)(?:-(?<e>\d+))?$')
            if (-not $m.Success) { Write-Error "위치 형식이 아닙니다: $t (파일:줄 또는 파일:시작-끝)" }
            $p = $m.Groups['p'].Value
            if ($p.StartsWith($root + '/', [System.StringComparison]::OrdinalIgnoreCase)) { $p = $p.Substring($root.Length + 1) }
            $s = [int]$m.Groups['s'].Value
            $e = if ($m.Groups['e'].Success) { [int]$m.Groups['e'].Value } else { $s }
            if (-not $byFile.Contains($p)) { $byFile[$p] = New-Object System.Collections.Generic.List[object] }
            $byFile[$p].Add(@{ s = $s; e = $e })
        }
        if (Test-Path $fixDir) { Remove-Item -LiteralPath $fixDir -Recurse -Force -Confirm:$false }
        New-Item -ItemType Directory -Path $fixDir | Out-Null
        $files = @()
        $idx = 0
        foreach ($p in $byFile.Keys) {
            $full = Join-Path $root $p
            if (-not (Test-Path -LiteralPath $full -PathType Leaf)) { Write-Error "파일이 없습니다: $p" }
            $idx++
            $snap = Join-Path $fixDir "$idx.snap"
            Copy-Item -LiteralPath $full -Destination $snap
            $ranges = Get-AllowedRanges $p (Read-Utf8 $full) $byFile[$p].ToArray()
            $files += @{ path = $p; snap = $snap; ranges = $ranges }
        }
        [System.IO.File]::WriteAllText($fixFile, (@{ role = $Role; files = $files } | ConvertTo-Json -Depth 6), $utf8NoBom)
        foreach ($f in $files) {
            Write-Output ("수정 허용 [{0}] {1}: {2}" -f $Role, $f.path, (($f.ranges | ForEach-Object { "$($_.s)-$($_.e)" }) -join ', '))
        }
    }
    'verify' {
        if (-not (Test-Path $fixFile)) { Write-Output 'PASS'; exit 0 }
        $fix = Read-Utf8 $fixFile | ConvertFrom-Json
        $problems = New-Object System.Collections.Generic.List[string]
        foreach ($f in $fix.files) {
            $full = Join-Path $root $f.path
            if (-not (Test-Path -LiteralPath $full -PathType Leaf)) { $problems.Add("$($f.path): 파일이 삭제됨"); continue }
            $diff = git -c core.quotepath=off diff --no-index -U0 --no-color -- $f.snap $full
            foreach ($line in $diff) {
                $m = [regex]::Match($line, '^@@ -(?<a>\d+)(?:,(?<b>\d+))? \+(?<c>\d+)(?:,(?<d>\d+))? @@')
                if (-not $m.Success) { continue }
                $a = [int]$m.Groups['a'].Value
                $b = if ($m.Groups['b'].Success) { [int]$m.Groups['b'].Value } else { 1 }
                $c = [int]$m.Groups['c'].Value
                $d = if ($m.Groups['d'].Success) { [int]$m.Groups['d'].Value } else { 1 }
                $inRange = { param($ln) foreach ($r in $f.ranges) { if ($r.s -le $ln -and $ln -le $r.e) { return $true } }; return $false }
                if ($b -eq 0) {
                    # 순수 추가: 사본의 a번 줄 뒤에 끼워 넣음 — 앞뒤 줄 중 하나가 허용 범위면 통과.
                    $ok = (& $inRange $a) -or (& $inRange ($a + 1))
                }
                else {
                    $ok = $true
                    for ($ln = $a; $ln -lt $a + $b; $ln++) { if (-not (& $inRange $ln)) { $ok = $false; break } }
                }
                if (-not $ok) {
                    $old = if ($b -eq 0) { "$a 줄 뒤에 추가" } else { "원래 $a-$($a + $b - 1)줄" }
                    $new = if ($d -eq 0) { '삭제됨' } else { "현재 $c-$($c + $d - 1)줄" }
                    $problems.Add("$($f.path): $old ($new)")
                }
            }
        }
        if ($problems.Count -eq 0) { Write-Output 'PASS'; exit 0 }
        $allowed = ($fix.files | ForEach-Object { "$($_.path) [" + (($_.ranges | ForEach-Object { "$($_.s)-$($_.e)" }) -join ', ') + ']' }) -join '; '
        Write-Output ('FAIL 허용 범위(원래 줄 번호) 밖 변경: ' + ($problems -join ' / ') + " — 허용 범위: $allowed")
    }
    'clear' {
        if (Test-Path $fixDir) { Remove-Item -LiteralPath $fixDir -Recurse -Force -Confirm:$false }
        Write-Output '수정 모드 기록 삭제'
    }
    'ranges' {
        $layout = Get-JavaLayout (Read-Utf8 (Join-Path $root $File))
        Write-Output "package·import: 1-$($layout.headerEnd)"
        foreach ($s in $layout.segments) { Write-Output "멤버: $($s.s)-$($s.e)" }
    }
}
