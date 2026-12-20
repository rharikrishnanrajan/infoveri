#requires -Version 5.1
<#
.SYNOPSIS
  Create or update the Kubernetes Secret `infoveri-secrets` in namespace
  `webapps` from the repository-root .env file.

.DESCRIPTION
  Reads ONLY an explicit allow-list of secret key names from .env. Never
  reads the whole file into the Secret, never prints or logs values. Values
  are passed to kubectl through a temporary file that is deleted immediately.
  Requires kubectl configured for the target EKS cluster.

  Run from anywhere:  .\deploy\scripts\create-secrets.ps1
#>
$ErrorActionPreference = "Stop"
Set-StrictMode -Version Latest

$root = Resolve-Path (Join-Path $PSScriptRoot "..\..")
$envFile = Join-Path $root ".env"

$namespace = if ($env:K8S_NAMESPACE) { $env:K8S_NAMESPACE } else { "webapps" }
$secretName = if ($env:SECRET_NAME) { $env:SECRET_NAME } else { "infoveri-secrets" }

# Explicit allow-list. ONLY these names are ever read from .env.
# Add FILE_ENCRYPTION_KEY_<ID> here when you add or rotate encryption keys.
$allowList = @(
  "DB_URL",
  "DB_USERNAME",
  "DB_PASSWORD",
  "SUPABASE_SECRET_KEY",
  "JWT_SECRET",
  "FILE_ENCRYPTION_KEY_K1",
  "SMTP_HOST",
  "SMTP_PORT",
  "SMTP_USERNAME",
  "SMTP_PASSWORD"
)

$required = @(
  "DB_URL",
  "DB_USERNAME",
  "DB_PASSWORD",
  "SUPABASE_SECRET_KEY",
  "JWT_SECRET",
  "FILE_ENCRYPTION_KEY_K1"
)

if (-not (Test-Path -LiteralPath $envFile)) {
  Write-Error "Repository-root .env not found: $envFile"
}

# Parse .env without echoing anything; keep only allow-listed keys.
$values = @{}
foreach ($line in Get-Content -LiteralPath $envFile) {
  $trimmed = $line.Trim()
  if ([string]::IsNullOrEmpty($trimmed) -or $trimmed.StartsWith("#")) { continue }
  $idx = $trimmed.IndexOf("=")
  if ($idx -lt 1) { continue }
  $key = $trimmed.Substring(0, $idx).Trim()
  if ($allowList -notcontains $key) { continue }
  $val = $trimmed.Substring($idx + 1)
  if ($val.Length -ge 2) {
    $first = $val.Substring(0, 1)
    $last = $val.Substring($val.Length - 1, 1)
    if (($first -eq '"' -and $last -eq '"') -or ($first -eq "'" -and $last -eq "'")) {
      $val = $val.Substring(1, $val.Length - 2)
    }
  }
  $values[$key] = $val
}

# Report missing required keys by NAME only (never values).
$missing = @($required | Where-Object {
  (-not $values.ContainsKey($_)) -or [string]::IsNullOrEmpty($values[$_])
})
if ($missing.Count -gt 0) {
  Write-Warning ("Missing or empty required keys in .env: " + ($missing -join ", "))
}

$lines = New-Object System.Collections.Generic.List[string]
foreach ($key in $allowList) {
  if ($values.ContainsKey($key) -and -not [string]::IsNullOrEmpty($values[$key])) {
    $lines.Add("$key=$($values[$key])")
  }
}
if ($lines.Count -eq 0) {
  Write-Error "No non-empty allow-listed secret keys found in .env."
}

$tmp = [System.IO.Path]::GetTempFileName()
try {
  # UTF-8 without BOM so kubectl --from-env-file parses the first key correctly.
  $utf8NoBom = New-Object System.Text.UTF8Encoding($false)
  [System.IO.File]::WriteAllLines($tmp, $lines, $utf8NoBom)

  $yaml = & kubectl create secret generic $secretName `
    --namespace $namespace `
    --from-env-file=$tmp `
    --dry-run=client -o yaml 2>$null
  if ($LASTEXITCODE -ne 0) {
    Write-Error "kubectl create secret failed (exit $LASTEXITCODE). Check kubectl connectivity."
  }

  $yaml | & kubectl apply -f -
  if ($LASTEXITCODE -ne 0) {
    Write-Error "kubectl apply failed (exit $LASTEXITCODE)."
  }
}
finally {
  Remove-Item -LiteralPath $tmp -Force -ErrorAction SilentlyContinue
}

Write-Host "Secret '$secretName' applied in namespace '$namespace'."
