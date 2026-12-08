param(
    [Parameter(Mandatory = $true)][string]$Out,
    [Parameter(Mandatory = $true)][string]$Mod,
    [Parameter(Mandatory = $true)][string]$Mem,
    [Parameter(Mandatory = $true)][string]$Handler,
    [Parameter(Mandatory = $true)][string]$Conn
)

function Esc($p) { return $p.Replace('\', '\\') }

$lines = @(
    ('101 RCDATA "' + (Esc $Mod) + '"'),
    ('102 RCDATA "' + (Esc $Mem) + '"'),
    ('103 RCDATA "' + (Esc $Handler) + '"'),
    ('104 RCDATA "' + (Esc $Conn) + '"')
)

[IO.File]::WriteAllText($Out, ($lines -join "`r`n") + "`r`n", [Text.Encoding]::ASCII)
