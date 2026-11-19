# 예비 기계(Windows)용. 로그온할 때 app(과 engine)을 띄우는 예약 작업을 등록한다. 실패하면 1분 뒤 다시 시도한다.
# 이 스크립트는 Windows에서 시험하지 못했다. 처음 쓸 때 작업 스케줄러에서 결과를 확인한다.
# 사용: powershell -ExecutionPolicy Bypass -File .\scripts\windows\install-services.ps1  (제거는 -Uninstall)
param([switch]$Uninstall)
$ErrorActionPreference = 'Stop'

$Root = Split-Path -Parent (Split-Path -Parent $PSScriptRoot)
$Tasks = @(
    @{ Name = 'T-Raider App';    Script = 'scripts\run-local.ps1' },
    @{ Name = 'T-Raider Engine'; Script = 'scripts\run-engine.ps1' }
)

foreach ($t in $Tasks) {
    if ($Uninstall) {
        Unregister-ScheduledTask -TaskName $t.Name -Confirm:$false -ErrorAction SilentlyContinue
        Write-Host "[$($t.Name)] 제거했습니다."
        continue
    }
    $script = Join-Path $Root $t.Script
    if (-not (Test-Path $script)) {
        Write-Host "[$($t.Name)] $($t.Script) 가 아직 없어서 건너뜁니다."
        continue
    }
    $action = New-ScheduledTaskAction -Execute 'powershell.exe' `
        -Argument "-NoProfile -ExecutionPolicy Bypass -File `"$script`"" -WorkingDirectory $Root
    $trigger = New-ScheduledTaskTrigger -AtLogOn -User $env:USERNAME
    $settings = New-ScheduledTaskSettingsSet -RestartCount 999 -RestartInterval (New-TimeSpan -Minutes 1) `
        -ExecutionTimeLimit ([TimeSpan]::Zero) -AllowStartIfOnBatteries -DontStopIfGoingOnBatteries `
        -StartWhenAvailable -MultipleInstances IgnoreNew
    Register-ScheduledTask -TaskName $t.Name -Action $action -Trigger $trigger -Settings $settings `
        -Description 'T-Raider (예약 작업, 로그온 시 시작)' -Force | Out-Null
    Write-Host "[$($t.Name)] 등록했습니다. 지금 시작하려면: Start-ScheduledTask -TaskName '$($t.Name)'"
}
