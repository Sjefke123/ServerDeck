# Proeft install.ps1 op een schone Windows, zoals een gebruiker het doet: installeren (over de vorige uitgave heen), starten,
# nog een keer terwijl de app openstaat, een kapotte download, geen internet en verwijderen.
# Gebruik: test-install.ps1 <map met installatiebestanden> <map voor schermfoto's> [adres van de vorige uitgave]
param([string]$Dist, [string]$Shots, [string]$Vorige)
$bad = 0; $want = (Get-Content "$Dist/version.txt").Trim(); $exe = Join-Path $env:LOCALAPPDATA 'ServerDeck\ServerDeck.exe'; $own = Join-Path $HOME '.serverdeck'; $msi = 'ServerDeck-windows-x64.msi'
New-Item -ItemType Directory -Force $Shots, "$Dist/web/kapot" | Out-Null; $Shots = (Resolve-Path $Shots).Path; $web = (Resolve-Path "$Dist/web").Path
Add-Type -AssemblyName System.Windows.Forms, System.Drawing
function Good($m) { Write-Host "[OK]   $m" }
function Bad($m) { Write-Host "[FOUT] $m"; $script:bad++ }
function Entry { Get-ItemProperty HKCU:\Software\Microsoft\Windows\CurrentVersion\Uninstall\*, HKLM:\Software\Microsoft\Windows\CurrentVersion\Uninstall\* -ErrorAction SilentlyContinue | Where-Object DisplayName -eq 'ServerDeck' }
function Version { (Entry).DisplayVersion -join '+' }
function Open { Get-Process ServerDeck -ErrorAction SilentlyContinue | Where-Object { $_.MainWindowHandle -ne 0 } }
# precies het commando uit de handleiding, in een nieuw venster
function Install($base, $shell = 'powershell.exe') {
    $env:SERVERDECK_BASE = $base
    $o = & $shell -NoProfile -ExecutionPolicy Bypass -Command 'irm http://127.0.0.1:8123/install.ps1 | iex' 2>&1 | Out-String
    Write-Host $o.Trim(); @{ Code = $LASTEXITCODE; Text = $o }
}
function Starts($name) {
    Start-Process $exe; foreach ($i in 1..45) { if (Open) { break }; Start-Sleep 1 }; Start-Sleep 8
    $b = [Windows.Forms.Screen]::PrimaryScreen.Bounds; $bmp = New-Object Drawing.Bitmap $b.Width, $b.Height; [Drawing.Graphics]::FromImage($bmp).CopyFromScreen($b.Location, [Drawing.Point]::Empty, $b.Size); $bmp.Save("$Shots/$name.png")
    [bool](Open)
}
function Quit { Get-Process ServerDeck -ErrorAction SilentlyContinue | Stop-Process -Force -ErrorAction SilentlyContinue; Start-Sleep 2 }

Copy-Item "$Dist/$msi", "$Dist/SHA256SUMS", install.ps1 $web; Copy-Item "$Dist/SHA256SUMS" "$web/kapot"
$in = [IO.File]::OpenRead("$web/$msi"); $part = New-Object byte[] 3000000; [void]$in.Read($part, 0, $part.Length); $in.Close(); [IO.File]::WriteAllBytes("$web/kapot/$msi", $part)
$server = Start-Process python -ArgumentList '-m', 'http.server', '8123', '--bind', '127.0.0.1', '--directory', "`"$web`"" -PassThru -WindowStyle Hidden; Start-Sleep 3
Write-Host "===== $((Get-CimInstance Win32_OperatingSystem).Caption) ====="
if ($Vorige) { $r = Install $Vorige; $old = Version; if ($r.Code -eq 0 -and $old) { Good "vorige uitgave staat erop: $old" } else { Bad "vorige uitgave installeren (code $($r.Code))" }; New-Item -ItemType Directory -Force $own | Out-Null; 'bewaard' | Set-Content "$own/proef.txt" }
$here = 'http://127.0.0.1:8123'
$r = Install $here; if ($r.Code -eq 0 -and (Version) -eq $want) { Good "installeren$(if ($old) { " over $old heen" }): $want" } else { Bad "installeren (code $($r.Code), versie $(Version), verwacht $want)" }
if ($Vorige) { if ((Get-Content "$own/proef.txt") -eq 'bewaard') { Good 'eigen gegevens zijn bewaard' } else { Bad 'eigen gegevens zijn weg' } }
if (Starts 'windows') { Good 'starten, venster open' } else { Bad 'het venster gaat niet open' }
foreach ($i in 1..90) { $fast = @(Get-ChildItem "$env:LOCALAPPDATA\ServerDeck\app\faststart-*.jsa" -ErrorAction SilentlyContinue); if ($fast.Count) { break }; Start-Sleep 2 }
if ($fast.Count) { Good "sneller opstarten klaargezet: $($fast[0].Name), $([int]($fast[0].Length / 1MB)) MB" } else { Bad 'sneller opstarten is niet klaargezet'; Get-Content "$own/serverdeck.log" -Tail 5 -ErrorAction SilentlyContinue }
$r = Install $here; if ($r.Code -eq 0 -and $r.Text -match 'Closing ServerDeck' -and (Version) -eq $want) { Good 'nog een keer installeren terwijl hij openstaat' } else { Bad "nog een keer installeren (code $($r.Code), versie $(Version))" }
if (Starts 'windows-opnieuw') { Good 'daarna weer starten' } else { Bad 'daarna start hij niet meer' }; Quit
$r = Install $here 'pwsh.exe'; if ($r.Code -eq 0 -and (Version) -eq $want) { Good 'installeren met PowerShell 7' } else { Bad "installeren met PowerShell 7 (code $($r.Code))" }
$r = Install "$here/kapot"; if ($r.Code -ne 0 -and $r.Text -match 'download is damaged' -and (Version) -eq $want) { Good 'kapotte download geweigerd, oude versie staat er nog' } else { Bad "kapotte download (code $($r.Code))" }
$r = Install 'http://127.0.0.1:9'; if ($r.Code -ne 0 -and $r.Text -match 'Check your internet connection') { Good 'geen verbinding: duidelijke uitleg' } else { Bad "geen verbinding (code $($r.Code))" }
$links = @(Get-ChildItem "$env:APPDATA\Microsoft\Windows\Start Menu\Programs" -Recurse -Filter 'ServerDeck*.lnk'); if ($links.Count -ge 1) { Good 'staat in het Startmenu' } else { Bad 'niet in het Startmenu' }
New-Item -ItemType Directory -Force $own | Out-Null; 'x' | Set-Content "$own/blijft.txt"
$code = (Start-Process msiexec.exe -ArgumentList "/x $((Entry).PSChildName) /passive /norestart" -Wait -PassThru).ExitCode; if ($code -eq 0 -and -not (Test-Path (Split-Path $exe)) -and -not (Version) -and (Test-Path "$own/blijft.txt")) { Good 'verwijderen, instellingen blijven' } else { Bad "verwijderen (code $code)" }
Stop-Process -Id $server.Id -ErrorAction SilentlyContinue
Write-Host "===== $bad fout ====="; exit $bad
