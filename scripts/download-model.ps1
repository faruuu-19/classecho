param([ValidateSet('0.5B','1.5B')][string]$Size='0.5B')
$ErrorActionPreference='Stop'
$workspace=Split-Path -Parent $PSScriptRoot
$manifest=Get-Content -LiteralPath (Join-Path $workspace 'config/model-manifest.json') -Raw | ConvertFrom-Json
$entry=if($Size -eq '0.5B'){$manifest.notesModels[0]}else{$manifest.notesModels[1]}
$destination=Join-Path $workspace $entry.filename
$partial=$destination+'.partial'
Invoke-WebRequest -Uri $entry.url -OutFile $partial
if((Get-Item -LiteralPath $partial).Length -ne $entry.bytes -or (Get-FileHash -LiteralPath $partial -Algorithm SHA256).Hash.ToLowerInvariant() -ne $entry.sha256) {
    throw 'Model verification failed. The partial file was not activated.'
}
Move-Item -LiteralPath $partial -Destination $destination -Force
Write-Output "Verified model: $destination"
Write-Output 'Transfer this file to the phone, then use Models > Import Qwen model from Files.'
