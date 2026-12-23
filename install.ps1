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
    $msi = Join-Path $env:TEMP "ServerDeck-$([guid]::NewGuid()).msi"
    try {
        Write-Host 'Downloading ServerDeck ...'
        try { Invoke-WebRequest -UseBasicParsing -Uri "$base/$name" -OutFile $msi }
        catch { throw "Download failed. Check your internet connection and try again, or see $page ($($_.Exception.Message))" }
        # Alleen uitgaven tot en met 1.11.1 hebben dit bestand niet (404). De inhoud komt binnen als bytes: die niet uit een try-blok laten
        # komen, want dan maakt PowerShell er losse getallen van.
        $sums = $null
        try { $sums = (Invoke-WebRequest -UseBasicParsing -Uri "$base/SHA256SUMS").Content }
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
        $install = { param($extra) (Start-Process msiexec.exe -ArgumentList "/i `"$msi`" /passive /norestart $extra" -Wait -PassThru).ExitCode }
        $code = & $install ''
        # 1638: dezelfde versie staat er al, maar is een andere keer gebouwd
        if ($code -eq 1638) { $code = & $install 'REINSTALL=ALL REINSTALLMODE=vomus' }
        if ($code -notin 0, 3010) { throw "Installation failed (msiexec code $code). Nothing was changed. Please report this at $page" }
        Write-Host 'Done. Open ServerDeck from the Start menu.'
    } finally { Remove-Item $msi -Force -ErrorAction SilentlyContinue }
}
