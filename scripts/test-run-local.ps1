# Standalone checks for Windows. No Pester module, database or Redis required.
param([ValidateSet('21','25')][string]$ExpectedJava)
$ErrorActionPreference = 'Stop'
Set-StrictMode -Version Latest
$workspace = Join-Path ([IO.Path]::GetTempPath()) ('lf-launch-' + [guid]::NewGuid().ToString('N'))
$folder = Join-Path $workspace 'scripts'
$fixture = Join-Path $workspace '.env'
$launcher = Join-Path $folder 'run-local.ps1'
$passed = 0

# The wrapper double checks the actual child environment and returns distinct failures.
$wrapper = @'
@echo off
if not "%~1"=="-B" exit /b 41
if not "%~2"=="spring-boot:run" exit /b 42
if defined TEST_DB_URL exit /b 43
if defined TEST_DB_USERNAME exit /b 44
if defined TEST_DB_PASSWORD exit /b 45
if defined TEST_REDIS_PORT exit /b 46
if defined TEST_JWT_SECRET_BASE64 exit /b 47
if not "%API_DOCS_ENABLED%"=="%EXPECT_DOCS%" exit /b 48
if not "%DB_USERNAME%"=="fixture" exit /b 49
if not exist ".env" exit /b 50
if defined FORCE_FAILURE exit /b 37
powershell.exe -NoProfile -NonInteractive -Command "if ($env:DB_PASSWORD -cne $env:EXPECT_PASS -or $env:JWT_SECRET_BASE64 -cne $env:EXPECT_KEY) {exit 51};[Console]::WriteLine($env:DB_PASSWORD);[Console]::Error.WriteLine($env:JWT_SECRET_BASE64);[Console]::WriteLine($env:DB_URL)"
exit /b %ERRORLEVEL%
'@

function Assert-Launch([string]$Title, [string]$Data, [int]$Code, [string]$Match = '') {
    if ($Data) { [IO.File]::WriteAllText($fixture, $Data) }
    $output = New-Object IO.StringWriter
    $out = [Console]::Out
    $err = [Console]::Error
    $before = [Environment]::GetEnvironmentVariables()
    try {
        [Console]::SetOut($output)
        [Console]::SetError($output)
        & $launcher
        $actual = $LASTEXITCODE
    } finally {
        [Console]::SetOut($out)
        [Console]::SetError($err)
    }
    $text = $output.ToString()
    foreach ($secret in @($env:EXPECT_PASS, $env:EXPECT_KEY, 'fixture-private', 'jdbc:postgresql:')) {
        if ($text.Contains($secret)) { throw "FAIL $Title (redaction)" }
    }
    if ($actual -ne $Code -or $text -notmatch $Match) {
        throw "FAIL $Title (exit $actual, expected $Code or missing expected diagnostic)"
    }
    foreach ($key in $script:keys) {
        if ($before[$key] -cne [Environment]::GetEnvironmentVariable($key)) {
            throw "FAIL $Title (parent environment changed)"
        }
    }
    $script:passed++
    Write-Output "PASS $Title"
}

$keys = @('DB_PASSWORD','DB_USERNAME','DB_URL','JWT_SECRET_BASE64','API_DOCS_ENABLED','CI','GITHUB_ACTIONS',
          'TEST_DB_URL','TEST_DB_USERNAME','TEST_DB_PASSWORD','TEST_REDIS_PORT','TEST_JWT_SECRET_BASE64',
          'EXPECT_PASS','EXPECT_KEY','EXPECT_DOCS','FORCE_FAILURE','JAVA_HOME')
$original = [Environment]::GetEnvironmentVariables()
try {
    [void][IO.Directory]::CreateDirectory($folder)
    Copy-Item -LiteralPath (Join-Path $PSScriptRoot 'run-local.ps1') -Destination $launcher
    [IO.File]::WriteAllText((Join-Path $workspace 'mvnw.cmd'), $wrapper, [Text.Encoding]::ASCII)
    foreach ($key in $keys) {
        if ($key -ne 'JAVA_HOME') { [Environment]::SetEnvironmentVariable($key, $null) }
    }
    $env:EXPECT_PASS = 'fixture-private=a=b #$x%PATH%!&|^()<>;"''\$(exit 3)'
    $env:EXPECT_KEY = [Convert]::ToBase64String([Text.Encoding]::ASCII.GetBytes([guid]::NewGuid().ToString('N')))
    $env:EXPECT_DOCS = 'false'
    $required = "DB_USERNAME=fixture`nDB_PASSWORD=$env:EXPECT_PASS`nJWT_SECRET_BASE64=$env:EXPECT_KEY"
    $valid = "$required`nAPI_DOCS_ENABLED=false`nDB_URL=jdbc:postgresql://localhost/fixture"
    Assert-Launch 'missing file' '' 1 'Missing project'
    Assert-Launch 'comments, blank lines, special characters, equals and padded key' "  # heading`r`n`r`n$valid" 0 'redacted'
    Assert-Launch 'Swagger disabled and wrapper output redacted' $valid 0 'redacted'
    $env:EXPECT_DOCS = 'true'
    Assert-Launch 'Swagger enabled in file' ($valid.Replace('false','true')) 0
    $env:API_DOCS_ENABLED = 'true'
    $env:DB_PASSWORD = $env:EXPECT_PASS
    $env:JWT_SECRET_BASE64 = $env:EXPECT_KEY
    Assert-Launch 'explicit overrides including both secrets' "DB_USERNAME=fixture`nDB_PASSWORD=`nJWT_SECRET_BASE64=invalid`nAPI_DOCS_ENABLED=false" 0
    $env:API_DOCS_ENABLED = $null
    $env:DB_PASSWORD = $null
    $env:JWT_SECRET_BASE64 = $null
    $env:EXPECT_DOCS = 'false'
    Assert-Launch 'empty password' ($valid.Replace($env:EXPECT_PASS,'  ')) 1 'DB_PASSWORD'
    Assert-Launch 'empty JWT' ($valid.Replace($env:EXPECT_KEY,'')) 1 'JWT_SECRET_BASE64'
    Assert-Launch 'missing JWT' "DB_USERNAME=fixture`nDB_PASSWORD=fixture-private" 1 'JWT_SECRET_BASE64'
    Assert-Launch 'missing username' ($valid.Replace('DB_USERNAME=fixture','')) 1 'DB_USERNAME'
    Assert-Launch 'missing password' ($valid.Replace("DB_PASSWORD=$env:EXPECT_PASS",'')) 1 'DB_PASSWORD'
    Assert-Launch 'short signing key' ($valid.Replace($env:EXPECT_KEY,'YQ==')) 1 'Base64'
    Assert-Launch 'malformed signing key' ($valid.Replace($env:EXPECT_KEY,'fixture-private')) 1 'Base64'
    Assert-Launch 'malformed line' "$valid`nfixture-private" 1 'Malformed'
    Assert-Launch 'duplicate entry' "$valid`nDB_PASSWORD=fixture-private" 1 'Duplicate'
    Assert-Launch 'executable variables blocked' "$valid`nJAVA_TOOL_OPTIONS=fixture-private" 1 'Unsupported'
    $env:TEST_DB_PASSWORD = 'fixture-private'
    Assert-Launch 'test settings isolated in child and parent restored' "$valid`nTEST_REDIS_PORT=6380`nTEST_DB_URL=fixture-private`nTEST_DB_USERNAME=fixture`nTEST_JWT_SECRET_BASE64=fixture-private" 0
    $env:FORCE_FAILURE = '1'
    Assert-Launch 'wrapper failure code and parent restoration' $valid 37
    $env:FORCE_FAILURE = $null
    if ($ExpectedJava) {
        # Exercise both resolution paths with the real JDK selected for this run.
        $java = (Get-Command java.exe -CommandType Application -ErrorAction Stop | Select-Object -First 1).Source
        $env:JAVA_HOME = Split-Path -Parent (Split-Path -Parent $java)
        $release = Get-Content -LiteralPath (Join-Path $env:JAVA_HOME 'release')
        if (!($release -match ('^JAVA_VERSION="' + $ExpectedJava + '(?:[.+-]|")'))) {
            throw "Select Java $ExpectedJava first on PATH."
        }
        Assert-Launch "Java $ExpectedJava via JAVA_HOME" $valid 0 'redacted'
        $env:JAVA_HOME = $null
        Assert-Launch "Java $ExpectedJava via PATH" $valid 0 'redacted'
    }
    $env:JAVA_HOME = $workspace
    Assert-Launch 'invalid Java home' $valid 1 'Java 21'
    $env:CI = 'true'
    Assert-Launch 'CI refuses local startup' $valid 1 'CI'
    Write-Output "$passed launcher tests passed"
} finally {
    foreach ($key in $keys) { [Environment]::SetEnvironmentVariable($key, $original[$key]) }
    foreach ($path in @($fixture, $launcher, (Join-Path $workspace 'mvnw.cmd'), $folder, $workspace)) {
        if (Test-Path -LiteralPath $path) { Remove-Item -LiteralPath $path }
    }
}
# The final negative case deliberately leaves LASTEXITCODE set to 1.
exit 0
