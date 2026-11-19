# 저장소 루트의 .env 를 읽어 환경변수로 넘기고 local 프로필로 매매 엔진(모의 모드)을 띄운다.
# 값은 출력하지 않는다. 빈 값은 건너뛰어서 어댑터가 꺼진 상태로 기동한다.
$ErrorActionPreference = 'Stop'

$Root = Split-Path -Parent $PSScriptRoot
Set-Location $Root

$EnvFile = Join-Path $Root '.env'
if (-not (Test-Path $EnvFile)) {
    Write-Error ".env 파일이 없습니다. .env.example 을 .env 로 복사하고 값을 채우세요."
    exit 1
}

$loaded = 0
foreach ($raw in Get-Content -Path $EnvFile -Encoding UTF8) {
    $line = $raw.TrimEnd("`r")
    if ($line -eq '' -or $line.StartsWith('#')) { continue }
    $idx = $line.IndexOf('=')
    if ($idx -lt 1) { continue }
    $key = $line.Substring(0, $idx)
    $value = $line.Substring($idx + 1)
    if ($key -notmatch '^[A-Za-z_][A-Za-z0-9_]*$') { continue }
    if ($value.Length -ge 2 -and (
            ($value.StartsWith('"') -and $value.EndsWith('"')) -or
            ($value.StartsWith("'") -and $value.EndsWith("'")))) {
        $value = $value.Substring(1, $value.Length - 2)
    }
    if ($value -ne '') {
        [Environment]::SetEnvironmentVariable($key, $value, 'Process')
        $loaded++
    }
}

Write-Host ".env 에서 값이 있는 변수 ${loaded}개를 불러왔습니다 (값은 출력하지 않음)."
& "$Root\gradlew.bat" ':engine:bootRun' '--args=--spring.profiles.active=local'
exit $LASTEXITCODE
