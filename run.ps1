param(
    [switch]$Unload,
    [Alias('Pid')][int]$TargetPid = 0,
    [string]$Dll = (Join-Path $PSScriptRoot "build\Stage1.dll")
)

$ErrorActionPreference = 'Stop'

if (-not (Test-Path $Dll)) { throw "Stage1.dll not found: $Dll (run .\build.ps1)" }

$asm  = [Reflection.Assembly]::Load([IO.File]::ReadAllBytes((Resolve-Path $Dll)))
$type = $asm.GetType('Etherial.Stage1', $true)

if ($Unload) {
    $type.GetMethod('Unload').Invoke($null, @())
    return
}

if ($TargetPid -ne 0) {
    $type.GetMethod('RunWith').Invoke($null, (, [string[]]@("$TargetPid")))
} else {
    $type.GetMethod('Run').Invoke($null, @())
}
