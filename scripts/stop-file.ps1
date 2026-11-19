# engine-stop.ps1과 engine-resume.ps1이 dot-source해서 쓴다. 정지 파일 경로를 엔진과 같은 방식으로 정한다.
# 순서: ~/.t-raider/.env, 저장소 .env의 TRADING_STOP_FILE, 둘 다 비면 ~/.t-raider/STOP. 셸 환경변수는 보지 않는다.
function Resolve-StopFile {
    $root = Split-Path -Parent $PSScriptRoot
    $value = ''
    foreach ($candidate in @((Join-Path $HOME '.t-raider/.env'), (Join-Path $root '.env'))) {
        if (-not (Test-Path $candidate)) { continue }
        $line = Get-Content -Path $candidate -Encoding UTF8 | Where-Object { $_ -match '^TRADING_STOP_FILE=' } | Select-Object -Last 1
        if (-not $line) { continue }
        $v = $line.Substring('TRADING_STOP_FILE='.Length).TrimEnd("`r").Trim('"').Trim("'")
        if ($v) { $value = $v; break }
    }
    if (-not $value) { $value = Join-Path $HOME '.t-raider/STOP' }
    if ($value -eq '~') { $value = $HOME } elseif ($value.StartsWith('~/') -or $value.StartsWith('~\')) { $value = Join-Path $HOME $value.Substring(2) }
    return $value
}
