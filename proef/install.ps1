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
        # Staat precies deze versie er al? Windows wil die niet over zichzelf heen zetten als het bestand toen anders heette of een andere keer
        # gebouwd is (codes 1603 en 1638). Dan eerst weghalen; je servers en instellingen staan in .serverdeck en blijven staan.
        $id = & {
            $windows = New-Object -ComObject WindowsInstaller.Installer
            $call = { param($on, $name, $kind, $with) $on.GetType().InvokeMember($name, $kind, $null, $on, $with) }
            $db = & $call $windows 'OpenDatabase' 'InvokeMethod' @($msi, 0)
            $view = & $call $db 'OpenView' 'InvokeMethod' @("SELECT Value FROM Property WHERE Property = 'ProductCode'")
            [void](& $call $view 'Execute' 'InvokeMethod' $null); $row = & $call $view 'Fetch' 'InvokeMethod' $null
            & $call $row 'StringData' 'GetProperty' @(1); [void](& $call $view 'Close' 'InvokeMethod' $null)
            foreach ($o in $row, $view, $db, $windows) { [void][Runtime.InteropServices.Marshal]::ReleaseComObject($o) }
        }
        if ($id -and (Test-Path "HKCU:\Software\Microsoft\Windows\CurrentVersion\Uninstall\$id")) {
            $code = & $msiexec "/x $id"
            if ($code -notin 0, 1605, 3010) { throw "The ServerDeck that is already installed could not be replaced (msiexec code $code). The full log is in $log. Please report this at $page" }
        }
        $code = & $msiexec "/i `"$msi`""
        if ($code -notin 0, 3010) {
            # de regels vlak voor de eerste mislukte stap vertellen waarom
            Select-String -Path $log -Pattern 'Return value 3' -Context 12, 0 -ErrorAction SilentlyContinue | Select-Object -First 1 | ForEach-Object { $_.Context.PreContext + $_.Line } | Write-Host
            throw "Installation failed (msiexec code $code). Your servers and settings are safe. The full log is in $log. Please report this at $page"
        }
        Write-Host 'Done. Open ServerDeck from the Start menu.'
    } finally { Remove-Item $msi -Force -ErrorAction SilentlyContinue }
}
