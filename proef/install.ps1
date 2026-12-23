# ServerDeck installeren of bijwerken op Windows (PowerShell, geen beheerder nodig):
#   irm https://raw.githubusercontent.com/Sjefke123/ServerDeck/main/install.ps1 | iex
# Verwijderen: Instellingen > Apps > ServerDeck
& {
    $ErrorActionPreference = 'Stop'
    $ProgressPreference = 'SilentlyContinue'   # maakt downloaden in Windows PowerShell 5 veel sneller
    [Net.ServicePointManager]::SecurityProtocol = [Net.ServicePointManager]::SecurityProtocol -bor [Net.SecurityProtocolType]::Tls12
    $page = 'https://github.com/Sjefke123/ServerDeck/releases'
    $base = if ($env:SERVERDECK_BASE) { $env:SERVERDECK_BASE } else { "$page/latest/download" }
    $name = 'ServerDeck-windows-x64.msi'
    if (-not [Environment]::Is64BitOperatingSystem) { throw 'Sorry, ServerDeck needs a 64-bit Windows.' }
    $log = Join-Path $env:TEMP 'ServerDeck-install.log'
    $msi = Join-Path $env:TEMP "ServerDeck-$([guid]::NewGuid()).msi"
    try {
        Write-Host 'Downloading ServerDeck ...'
        # drie pogingen: een verbinding kan halverwege wegvallen. 404 (het bestand bestaat niet) is een echt antwoord.
        $fetch = { param($file, $more)
            foreach ($i in 1..3) {
                try { return Invoke-WebRequest -UseBasicParsing -DisableKeepAlive -Uri "$base/$file" @more }
                catch { if ($i -eq 3 -or [int]$_.Exception.Response.StatusCode -eq 404) { throw }; Start-Sleep 2 }
            }
        }
        try { & $fetch $name @{ OutFile = $msi } }
        catch { throw "Download failed. Check your internet connection and try again, or see $page ($($_.Exception.Message))" }
        # Alleen uitgaven tot en met 1.11.1 hebben dit bestand niet (404). De inhoud komt binnen als bytes: die niet uit een try-blok laten
        # komen, want dan maakt PowerShell er losse getallen van.
        $sums = $null
        try { $sums = (& $fetch 'SHA256SUMS' @{}).Content }
        catch { if ([int]$_.Exception.Response.StatusCode -ne 404) { throw "Download failed. Check your internet connection and try again, or see $page ($($_.Exception.Message))" } }
        if ($sums -is [byte[]]) { $sums = [Text.Encoding]::UTF8.GetString($sums) }
        if ($sums) {
            $want = @($sums -split "`n" | Where-Object { $_ -like "*$name*" })[0] -replace '\s.*', ''
            if (-not $want -or (Get-FileHash $msi -Algorithm SHA256).Hash -ne $want) { throw 'The download is damaged, so nothing was installed. Please try again.' }
        }
        # een programma dat openstaat kan Windows niet vervangen
        if (Get-Process ServerDeck -ErrorAction SilentlyContinue) {
            Write-Host 'Closing ServerDeck, so it can be replaced ...'
            Get-Process ServerDeck -ErrorAction SilentlyContinue | ForEach-Object { [void]$_.CloseMainWindow() }
            Get-Process ServerDeck -ErrorAction SilentlyContinue | Wait-Process -Timeout 5 -ErrorAction SilentlyContinue
            Get-Process ServerDeck -ErrorAction SilentlyContinue | Stop-Process -Force -ErrorAction SilentlyContinue
        }
        Write-Host 'Installing ...'
        $msiexec = { param($what) (Start-Process msiexec.exe -ArgumentList "$what /passive /norestart /l*v `"$log`"" -Wait -PassThru).ExitCode }
        $code = & $msiexec "/i `"$msi`""
        # Windows zet precies dezelfde versie niet over zichzelf heen als het bestand toen anders heette of een andere keer gebouwd is.
        # Alleen in dat geval (het logboek noemt het nummer dat er al staat) eerst weghalen; je servers en instellingen staan in .serverdeck en blijven.
        if ($code -in 1603, 1638) {
            $id = Get-ItemProperty HKCU:\Software\Microsoft\Windows\CurrentVersion\Uninstall\*, HKLM:\Software\Microsoft\Windows\CurrentVersion\Uninstall\* -ErrorAction SilentlyContinue | Where-Object DisplayName -eq 'ServerDeck' | Select-Object -First 1 -ExpandProperty PSChildName
            Write-Host "DIAG id=[$id] code=$code"; Select-String -Path $log -SimpleMatch "$id" | Select-Object -First 25 | ForEach-Object { Write-Host "DIAG $($_.Line)" }; Select-String -Path $log -SimpleMatch 'ProductCode' | ForEach-Object { Write-Host "DIAG2 $($_.Line)" }
            if ($id -and (Select-String -Path $log -SimpleMatch "ProductCode = $id", "SOURCEDIR product ==> $id" -Quiet)) {
                Write-Host 'This version is already installed; replacing it ...'
                if ((& $msiexec "/x $id") -in 0, 3010) { $code = & $msiexec "/i `"$msi`"" }
            }
        }
        if ($code -notin 0, 3010) {
            # de regels vlak voor de eerste mislukte stap vertellen waarom
            Select-String -Path $log -Pattern 'Return value 3' -Context 12, 0 -ErrorAction SilentlyContinue | Select-Object -First 1 | ForEach-Object { $_.Context.PreContext + $_.Line } | Write-Host
            throw "Installation failed (msiexec code $code). Your servers and settings are safe. The full log is in $log. Please report this at $page"
        }
        Write-Host 'Done. Open ServerDeck from the Start menu.'
    } finally { Remove-Item $msi -Force -ErrorAction SilentlyContinue }
}
