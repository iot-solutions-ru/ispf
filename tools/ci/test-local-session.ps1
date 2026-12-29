# Exercise the walkthrough without making network requests or creating devices.
$ErrorActionPreference = "Stop"
$fixtureStatus = 200

function Invoke-RestMethod {
    param($Uri, $Method, $Body, $Headers, $ContentType)
    switch -Wildcard ($Uri) {
        "*/auth/config" { return @{ mode = "local" } }
        "*/auth/login" { return @{ token = "fixture-token" } }
        "*/info" { return @{ version = "test" } }
        "*/health" { return @{ status = "UP" } }
        "*/drivers" { return @{ id = "virtual" } }
        "*/runtime/start?*" {
            if ($fixtureStatus -eq 200) {
                return @{ driverId = "virtual"; status = "STARTED"; connected = $true }
            }
            $failure = [Exception]::new("HTTP $fixtureStatus")
            $failure | Add-Member -NotePropertyName Response -NotePropertyValue @{ StatusCode = $fixtureStatus }
            throw $failure
        }
        default { throw "Unexpected request" }
    }
}

$session = Join-Path $PSScriptRoot "../../docs/http/local-session.ps1"
$output = (& $session) -join " "
if ($output -notmatch "driver=virtual" -or $output -match "fixture-token") {
    throw "Unexpected walkthrough output"
}
foreach ($case in @(
    @{ status = 404; path = "root.platform.devices.demo-sensor-01"; message = "ISPF_BOOTSTRAP_FIXTURES_ENABLED=true" }
    @{ status = 404; path = "root.other"; message = "HTTP 404" }
    @{ status = 403; path = "root.platform.devices.demo-sensor-01"; message = "HTTP 403" }
)) {
    $fixtureStatus = $case.status
    $message = ""
    try { & $session -DevicePath $case.path | Out-Null } catch { $message = $_.Exception.Message }
    if (-not $message.Contains($case.message)) { throw "Unexpected error for $($case.path): $message" }
}
Write-Output "Local session tests passed"
