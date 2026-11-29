param([ValidateSet('base','small')][string]$Model='base')
$ErrorActionPreference='Stop'
$workspace=Split-Path -Parent $PSScriptRoot
$folder=Join-Path $workspace 'build/bilingual-benchmark'
$file=Join-Path $folder "ggml-$Model.bin"
$partial=$file+'.partial'
$revision='5359861c739e955e79d9a303bcbc70fb988958b1'
$expected=if($Model -eq 'base'){'60ed5bc3dd14eea856493d334349b405782ddcaf0028d4b5df4088345fba2efe'}else{'1be3a9b2063867b937e64e2ec7483364a79917e157fa98c5d94b5c1fffea987b'}
if(Test-Path -LiteralPath $file) {
    if((Get-FileHash -LiteralPath $file -Algorithm SHA256).Hash.ToLowerInvariant() -eq $expected) { Write-Output "Verified existing $Model model"; exit 0 }
    throw 'Existing model has an unexpected checksum'
}
curl.exe --location --silent --show-error --retry 3 --continue-at - --output $partial "https://huggingface.co/ggerganov/whisper.cpp/resolve/$revision/ggml-$Model.bin"
if($LASTEXITCODE -ne 0){throw 'Model download failed'}
if((Get-FileHash -LiteralPath $partial -Algorithm SHA256).Hash.ToLowerInvariant() -ne $expected){throw 'Model checksum mismatch'}
Move-Item -LiteralPath $partial -Destination $file
Write-Output "Downloaded and verified standard multilingual Whisper $Model"
