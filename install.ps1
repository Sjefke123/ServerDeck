# ServerDeck installeren of bijwerken op Windows (PowerShell, geen beheerder nodig):
#   irm https://raw.githubusercontent.com/Sjefke123/ServerDeck/main/install.ps1 | iex
& {
    $ErrorActionPreference = 'Stop'
    $ProgressPreference = 'SilentlyContinue'   # maakt downloaden in Windows PowerShell 5 veel sneller
    [Net.ServicePointManager]::SecurityProtocol = [Net.ServicePointManager]::SecurityProtocol -bor [Net.SecurityProtocolType]::Tls12
    $msi = Join-Path $env:TEMP "ServerDeck-$([guid]::NewGuid()).msi"
    try {
        Write-Host 'Downloading ServerDeck ...'
        try { Invoke-WebRequest -UseBasicParsing -Uri 'https://github.com/Sjefke123/ServerDeck/releases/latest/download/ServerDeck-windows-x64.msi' -OutFile $msi }
        catch { throw "Download failed. A new version may still be building: try again in 15 minutes, or see https://github.com/Sjefke123/ServerDeck/releases ($($_.Exception.Message))" }
        Write-Host 'Installing ...'
        $p = Start-Process msiexec.exe -ArgumentList "/i `"$msi`" /passive /norestart" -Wait -PassThru
        if ($p.ExitCode -notin 0, 3010) { throw "Installation failed (msiexec code $($p.ExitCode))." }
        Write-Host 'Done. Open ServerDeck from the Start menu.'
    } finally { Remove-Item $msi -Force -ErrorAction SilentlyContinue }
}
