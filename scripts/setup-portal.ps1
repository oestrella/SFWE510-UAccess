# Add local identity settings without replacing existing database credentials
$ErrorActionPreference = 'Stop'


# Generate a random hex secret in Windows PowerShell 5.1 and PowerShell 7
function New-PortalSecret {
    param([int]$ByteCount = 24)

    $bytes = New-Object byte[] $ByteCount
    $random = [System.Security.Cryptography.RandomNumberGenerator]::Create()
    try {
        # Fill the byte array with secure random values, then convert them to hex
        $random.GetBytes($bytes)
        return [BitConverter]::ToString($bytes).Replace('-', '')
    }
    finally {
        $random.Dispose()
    }
}


$projectRoot = Split-Path -Parent $PSScriptRoot
$envPath = Join-Path $projectRoot '.env'

# Start with the example settings only when no local settings file exists
if (-not (Test-Path -LiteralPath $envPath)) {
    Copy-Item -LiteralPath (Join-Path $projectRoot '.env.example') -Destination $envPath
}
$settings = [System.IO.File]::ReadAllText($envPath)

# Generate separate random passwords and a secret for the portal sign-in client
$defaults = [ordered]@{
    COURSE_DB_USER = 'course_app'
    COURSE_DB_PASSWORD = (New-PortalSecret)
    ENROLLMENT_DB_USER = 'enrollment_app'
    ENROLLMENT_DB_PASSWORD = (New-PortalSecret)
    IDENTITY_DB_USER = 'identity_app'
    IDENTITY_DB_PASSWORD = (New-PortalSecret)
    KEYCLOAK_ADMIN_USER = 'project-admin'
    KEYCLOAK_ADMIN_PASSWORD = (New-PortalSecret)
    PORTAL_CLIENT_SECRET = (New-PortalSecret -ByteCount 32)
    PORTAL_ADMIN_EMAIL = 'admin@uaccess.example.test'
    PORTAL_ADMIN_PASSWORD = (New-PortalSecret)
}

# Keep existing values. Only fill in missing, empty, or example settings
foreach ($entry in $defaults.GetEnumerator()) {
    $pattern = '(?m)^' + [Regex]::Escape($entry.Key) + '=([^\r\n]*)'
    $match = [Regex]::Match($settings, $pattern)
    if (-not $match.Success) {
        $settings += "`n$($entry.Key)=$($entry.Value)`n"
    }
    elseif ([string]::IsNullOrWhiteSpace($match.Groups[1].Value) -or $match.Groups[1].Value.StartsWith('replace-with-')) {
        $settings = [Regex]::Replace($settings, $pattern, "$($entry.Key)=$($entry.Value)")
    }
}

# Save the local file without printing its passwords
[System.IO.File]::WriteAllText($envPath, $settings, [System.Text.UTF8Encoding]::new($false))
Write-Host 'Portal settings are ready in .env. Existing credentials were preserved.'
Write-Host 'Sign in using PORTAL_ADMIN_EMAIL and PORTAL_ADMIN_PASSWORD from that file.'
Write-Host 'Portal: http://localhost:8080   Local reset-email inbox: http://localhost:8025'
