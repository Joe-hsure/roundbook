param(
    [string]$H2Jar = "$env:USERPROFILE\.m2\repository\com\h2database\h2\2.3.232\h2-2.3.232.jar",
    [int]$CardPort = 18081,
    [int]$DeskPort = 18080,
    [switch]$Interactive
)
$ErrorActionPreference = 'Stop'
$root = Split-Path $PSScriptRoot -Parent
$launcher = (Get-Command java.exe -CommandType Application | Select-Object -First 1).Source
# Oracle's Windows PATH entry can start a separate JVM. Track the actual JVM so finally releases both JARs.
$javaSettings = & {
    $ErrorActionPreference = 'Continue'
    & $launcher -XshowSettings:properties -version 2>&1
}
$homeSetting = $javaSettings | Select-String '^\s*java\.home\s*=\s*(.+?)\s*$' | Select-Object -First 1
if (!$homeSetting) { throw 'Could not determine java.home from the selected Java launcher.' }
$java = (Resolve-Path -LiteralPath (Join-Path $homeSetting.Matches[0].Groups[1].Value 'bin\java.exe')).Path
$driver = (Resolve-Path -LiteralPath $H2Jar).Path
$cardJar = (Resolve-Path "$root\card-service\target\card-service.jar").Path
$deskJar = (Resolve-Path "$root\desk-service\target\desk-service.jar").Path
$logs = New-Item -ItemType Directory -Path (Join-Path ([IO.Path]::GetTempPath()) ("roundbook-" + [guid]::NewGuid()))
$card = $null
$desk = $null
$oldDeskPassword = $env:DESK_PASSWORD
$oldServicePassword = $env:CARD_SERVICE_PASSWORD
function Wait-Ready($proc, $url) {
    for ($attempt = 0; $attempt -lt 60; $attempt++) {
        if ($proc.HasExited) { throw "Java exited. See $logs" }
        try {
            if ((Invoke-RestMethod "$url/actuator/health/readiness" -TimeoutSec 2).status -eq 'UP') { return }
        } catch { Start-Sleep -Milliseconds 500 }
    }
    throw "Readiness timed out at $url. See $logs"
}
try {
    if ($Interactive -and !$env:DESK_PASSWORD) {
        $entered = Read-Host 'Choose a password for the local operator account' -AsSecureString
        $env:DESK_PASSWORD = [System.Net.NetworkCredential]::new('', $entered).Password
        if ([string]::IsNullOrWhiteSpace($env:DESK_PASSWORD)) { throw 'Enter a nonempty password.' }
    } elseif (!$env:DESK_PASSWORD) { $env:DESK_PASSWORD = [guid]::NewGuid().ToString('N') }
    $env:CARD_SERVICE_PASSWORD = [guid]::NewGuid().ToString('N')
    $listeners = @{}
    try {
        foreach ($item in @(@{Name='CardPort'; Port=$CardPort}, @{Name='DeskPort'; Port=$DeskPort})) {
            $listener = [Net.Sockets.TcpListener]::new([Net.IPAddress]::Loopback, $item.Port)
            try {
                $listener.Start()
            } catch [Net.Sockets.SocketException] {
                $listener.Stop()
                if ($PSBoundParameters.ContainsKey($item.Name)) { throw "Requested $($item.Name) $($item.Port) is unavailable." }
                $listener = [Net.Sockets.TcpListener]::new([Net.IPAddress]::Loopback, 0)
                $listener.Start()
            }
            $listeners[$item.Name] = $listener
        }
        $CardPort = $listeners.CardPort.LocalEndpoint.Port
        $DeskPort = $listeners.DeskPort.LocalEndpoint.Port
    } finally {
        foreach ($listener in $listeners.Values) { $listener.Stop() }
    }
    $cardUrl = "http://127.0.0.1:$CardPort"
    $deskUrl = "http://127.0.0.1:$DeskPort"
    $cardArgs = @("`"-Dloader.path=$driver`"", '-cp', "`"$cardJar`"",
        'org.springframework.boot.loader.launch.PropertiesLauncher', "--server.port=$CardPort",
        '--server.address=127.0.0.1', '--spring.datasource.url=jdbc:h2:mem:smoke;MODE=MySQL',
        '--spring.datasource.username=sa', '--spring.datasource.password=')
    $card = Start-Process $java -ArgumentList $cardArgs -WindowStyle Hidden -PassThru -RedirectStandardOutput "$logs/card.log" -RedirectStandardError "$logs/card.err"
    $deskArgs = @('-jar', "`"$deskJar`"", "--server.port=$DeskPort", '--server.address=127.0.0.1',
        "--card.base-url=$cardUrl", '--spring.data.redis.host=127.0.0.1', '--spring.data.redis.port=1')
    $desk = Start-Process $java -ArgumentList $deskArgs -WindowStyle Hidden -PassThru -RedirectStandardOutput "$logs/desk.log" -RedirectStandardError "$logs/desk.err"
    Wait-Ready $card $cardUrl
    Wait-Ready $desk $deskUrl
    foreach ($url in @($cardUrl, $deskUrl)) {
        if ((Invoke-RestMethod "$url/actuator/health/liveness").status -ne 'UP') { throw "Liveness failed at $url" }
    }
    $token = Invoke-RestMethod "$deskUrl/session/csrf" -SessionVariable browser
    $login = @{username='operator'; password=$env:DESK_PASSWORD; _csrf=$token.token}
    Invoke-WebRequest "$deskUrl/login" -UseBasicParsing -WebSession $browser -Method Post -Body $login | Out-Null
    $token = Invoke-RestMethod "$deskUrl/session/csrf" -WebSession $browser
    $headers = @{}
    $headers[$token.headerName] = $token.token
    $created = Invoke-RestMethod "$deskUrl/cards" -WebSession $browser -Headers $headers -Method Post -ContentType 'application/json' -Body '{"instruction":"Inspect disk latency"}'
    $result = Invoke-RestMethod "$deskUrl/lookup/$($created.id)" -WebSession $browser
    if (!$created.id -or $result.id -ne $created.id -or $result.instruction -ne 'Inspect disk latency' -or $result.source -ne 'card-service') {
        throw "Unexpected cross-service result. See $logs"
    }
    $result | ConvertTo-Json
    Invoke-WebRequest "$deskUrl/logout" -Method Post -Body @{_csrf=$token.token} -WebSession $browser -UseBasicParsing | Out-Null
    try {
        Invoke-RestMethod "$deskUrl/lookup/$($created.id)" -WebSession $browser | Out-Null
        throw 'Expected 401 after logout.'
    } catch {
        if ($null -eq $_.Exception.Response -or [int]$_.Exception.Response.StatusCode -ne 401) { throw }
    }
    Write-Output "PASS: login, create, lookup, logout, probes and Redis outage fallback. Logs: $logs"
    if ($Interactive) {
        Write-Host "Open $deskUrl/ in your browser. Account: operator"
        Read-Host 'Press Enter to stop both services' | Out-Null
    }
} finally {
    $env:DESK_PASSWORD = $oldDeskPassword
    $env:CARD_SERVICE_PASSWORD = $oldServicePassword
    foreach ($proc in @($desk, $card)) {
        if ($proc -and !$proc.HasExited) { $proc.Kill(); $proc.WaitForExit() }
    }
}
