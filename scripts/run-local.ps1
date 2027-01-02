# Windows PowerShell 5.1 or PowerShell 7 on Windows.
[CmdletBinding()]
param()

Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$file = Join-Path $root '.env'

function Stop-LocalLaunch([string]$Message) {
    [Console]::Error.WriteLine("LinkForge: $Message")
    exit 1
}

function Assert-LocalJava {
    if ($env:JAVA_HOME) {
        $java = Join-Path $env:JAVA_HOME 'bin\java.exe'
    } else {
        $java = (Get-Command java.exe -CommandType Application -ErrorAction Stop | Select-Object -First 1).Source
    }
    $check = New-Object System.Diagnostics.ProcessStartInfo
    $check.FileName = $java
    $check.Arguments = '-version'
    $check.UseShellExecute = $false
    $check.RedirectStandardError = $true
    $process = [Diagnostics.Process]::Start($check)
    try {
        $version = $process.StandardError.ReadToEnd()
        $process.WaitForExit()
        if ($process.ExitCode -ne 0 -or $version -notmatch '(?m)^(?:openjdk|java) version "(?:21|25)(?:[.+-]|")') {
            Stop-LocalLaunch 'Java 21 or 25 is required. Check JAVA_HOME and PATH.'
        }
    } finally {
        $process.Dispose()
    }
}

# Only these application settings can enter the child from the file.
$allowed = @(
    'APP_BASE_URL', 'DB_URL', 'DB_USERNAME', 'DB_PASSWORD',
    'JWT_ACCESS_TOKEN_TTL_SECONDS', 'JWT_AUDIENCE', 'JWT_ISSUER', 'JWT_SECRET_BASE64',
    'REDIS_HOST', 'REDIS_PORT', 'REDIS_DATABASE', 'REDIS_PASSWORD', 'REDIS_CONNECT_TIMEOUT',
    'REDIS_TIMEOUT', 'REDIS_CACHE_ENABLED', 'REDIS_CACHE_TTL_SECONDS',
    'RATE_LIMIT_ENABLED', 'RATE_LIMIT_WINDOW_SECONDS', 'RATE_LIMIT_REGISTER_MAX_REQUESTS',
    'RATE_LIMIT_LOGIN_MAX_REQUESTS', 'RATE_LIMIT_CREATE_MAX_REQUESTS', 'RATE_LIMIT_DELETE_MAX_REQUESTS',
    'RATE_LIMIT_DETAILS_MAX_REQUESTS', 'RATE_LIMIT_LIST_MAX_REQUESTS', 'RATE_LIMIT_REDIRECT_MAX_REQUESTS',
    'RATE_LIMIT_ANALYTICS_MAX_REQUESTS', 'ANALYTICS_ENABLED', 'ANALYTICS_MAX_RANGE_DAYS',
    'ANALYTICS_ASYNC_CORE_POOL_SIZE', 'ANALYTICS_ASYNC_MAX_POOL_SIZE', 'ANALYTICS_ASYNC_QUEUE_CAPACITY',
    'API_DOCS_ENABLED', 'LOGGING_LEVEL_COM_LINKFORGE_ANALYTICS', 'LOGGING_LEVEL_COM_LINKFORGE_CACHE',
    'LOGGING_LEVEL_COM_LINKFORGE_SERVICE'
)
$testOnly = @('TEST_DB_URL', 'TEST_DB_USERNAME', 'TEST_DB_PASSWORD', 'TEST_JWT_SECRET_BASE64', 'TEST_REDIS_PORT')

try {
    if ($env:CI -eq 'true' -or $env:GITHUB_ACTIONS -eq 'true') {
        Stop-LocalLaunch 'Local startup is disabled in CI. Run the Maven Wrapper directly.'
    }
    if (-not (Test-Path -LiteralPath $file -PathType Leaf)) {
        Stop-LocalLaunch 'Missing project .env. Copy .env.example and configure local credentials.'
    }
    if (-not (Test-Path -LiteralPath (Join-Path $root 'mvnw.cmd') -PathType Leaf)) {
        Stop-LocalLaunch 'Missing mvnw.cmd beside pom.xml.'
    }

    $start = New-Object System.Diagnostics.ProcessStartInfo
    $start.WorkingDirectory = $root
    $start.FileName = Join-Path ([Environment]::SystemDirectory) 'cmd.exe'
    # No configuration data is interpolated into this fixed command.
    $start.Arguments = '/d /v:off /s /c ".\mvnw.cmd -B spring-boot:run 2>&1"'
    $start.UseShellExecute = $false
    $start.RedirectStandardOutput = $true
    $child = $start.EnvironmentVariables
    foreach ($key in $testOnly) { $child.Remove($key) }

    $seen = @{}
    $number = 0
    $utf8 = [Text.UTF8Encoding]::new($false, $true)
    foreach ($line in [IO.File]::ReadAllLines($file, $utf8)) {
        $number++
        if ($line -match '^\s*(#|$)') { continue }
        $split = $line.IndexOf('=')
        if ($split -lt 1 -or $line.Contains([char]0)) {
            Stop-LocalLaunch "Malformed .env line $number."
        }
        $key = $line.Substring(0, $split)
        if ($key -cnotmatch '^[A-Z][A-Z0-9_]*$' -or ($key -cnotin $allowed -and $key -cnotin $testOnly)) {
            Stop-LocalLaunch "Unsupported or malformed key on .env line $number."
        }
        if ($seen.ContainsKey($key)) { Stop-LocalLaunch "Duplicate key on .env line $number." }
        $seen[$key] = $true
        if ($key -cin $allowed -and -not $child.ContainsKey($key)) {
            $child[$key] = $line.Substring($split + 1)
        }
    }

    $missing = foreach ($key in 'DB_USERNAME', 'DB_PASSWORD', 'JWT_SECRET_BASE64') {
        if ([string]::IsNullOrWhiteSpace($child[$key])) { $key }
    }
    if ($missing) { Stop-LocalLaunch ("Missing or blank required settings: " + ($missing -join ', ')) }

    # Java's basic Base64 decoder also accepts omitted final padding.
    $jwt = $child['JWT_SECRET_BASE64']
    $invalidKey = 'JWT_SECRET_BASE64 must be standard Base64 encoding at least 32 random bytes.'
    if ($jwt -cnotmatch '\A[A-Za-z0-9+/]+={0,2}\z' -or ($jwt.Contains('=') -and $jwt.Length % 4)) {
        Stop-LocalLaunch $invalidKey
    }
    try {
        $bytes = [Convert]::FromBase64String($jwt.PadRight($jwt.Length + (4 - $jwt.Length % 4) % 4, '='))
    } catch { Stop-LocalLaunch $invalidKey }
    [Array]::Clear($bytes, 0, $bytes.Length)
    if ($bytes.Length -lt 32) { Stop-LocalLaunch $invalidKey }

    try { Assert-LocalJava } catch { Stop-LocalLaunch 'Cannot run Java 21 or 25. Check JAVA_HOME and PATH.' }

    $privateValues = foreach ($key in 'JWT_SECRET_BASE64','DB_URL','DB_PASSWORD','REDIS_PASSWORD') {
        if ($child[$key]) { $child[$key] }
    }
    $process = [Diagnostics.Process]::Start($start)
    try {
        while ($null -ne ($message = $process.StandardOutput.ReadLine())) {
            if ($message -match 'jdbc:postgresql:') { continue }
            foreach ($value in $privateValues) { $message = $message.Replace($value, '[redacted]') }
            [Console]::WriteLine($message)
        }
        $process.WaitForExit()
        $result = $process.ExitCode
    } finally {
        $process.Dispose()
    }
} catch {
    # PowerShell exceptions can include the source line or values. Never echo them.
    Stop-LocalLaunch 'Local launch failed. Check file encoding, permissions, Java (21 or 25) and the Maven Wrapper.'
}
exit $result
