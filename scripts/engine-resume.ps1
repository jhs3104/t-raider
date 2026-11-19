# 비상 정지 파일을 지운다. DB의 정지 상태(화면에서 건 것)는 따로 풀어야 한다.
# 전체 정지(HALT)에서 풀리면 엔진은 첫 순환에서 빠진 보호 주문부터 다시 건다.
$ErrorActionPreference = 'Stop'

if ($env:TRADING_STOP_FILE) { $StopFile = $env:TRADING_STOP_FILE } else { $StopFile = Join-Path $HOME '.t-raider/STOP' }
if (Test-Path $StopFile) {
    Remove-Item -Force $StopFile
    Write-Host "RESUMED: stop file removed ($StopFile)"
} else {
    Write-Host "RUNNING: no stop file ($StopFile)"
}
Write-Host "화면의 비상 정지가 켜져 있으면 엔진은 계속 정지 상태입니다(DB 상태는 화면에서 해제)."
