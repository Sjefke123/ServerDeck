$f = "$env:USERPROFILE\ServerDeck-windows-x64.msi"
$app = "$env:LOCALAPPDATA\ServerDeck\ServerDeck.exe"
Start-Transcript -Path "$env:USERPROFILE\up.log" -Force | Out-Null
Get-Process -Name ServerDeck -ErrorAction SilentlyContinue | Wait-Process -Timeout 30 -ErrorAction SilentlyContinue
$r = Start-Process msiexec.exe -ArgumentList ('/i "' + $f + '" /passive /norestart') -Wait -PassThru
"msiexec code $($r.ExitCode)"
if ($r.ExitCode -in 0, 3010) { Remove-Item -LiteralPath $f -Force -ErrorAction SilentlyContinue; 'update-ok' } else { 'update-failed' }
Start-Process -FilePath $app
Stop-Transcript | Out-Null
