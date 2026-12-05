param(
    [string]$DbHost = $(if ($env:LINGOLENS_DB_HOST) { $env:LINGOLENS_DB_HOST } else { "hitsuzi.japaneast.cloudapp.azure.com" }),
    [string]$DbPort = $(if ($env:LINGOLENS_DB_PORT) { $env:LINGOLENS_DB_PORT } else { "5432" }),
    [string]$DbName = $(if ($env:LINGOLENS_DB_NAME) { $env:LINGOLENS_DB_NAME } else { "lingolens" }),
    [string]$DbUser = $(if ($env:LINGOLENS_DB_USER) { $env:LINGOLENS_DB_USER } else { "postgres" })
)

$ErrorActionPreference = "Stop"

if (-not $env:LINGOLENS_DB_PASSWORD) {
    throw "Please set LINGOLENS_DB_PASSWORD before running this script."
}

$scriptDir = Split-Path -Parent $MyInvocation.MyCommand.Path
$projectDir = Split-Path -Parent $scriptDir
$sqlFile = Join-Path $projectDir "sql/20260624_repair_dirty_word_asset_payloads.sql"

$env:PGPASSWORD = $env:LINGOLENS_DB_PASSWORD
psql `
    -h $DbHost `
    -p $DbPort `
    -U $DbUser `
    -d $DbName `
    -v ON_ERROR_STOP=1 `
    -f $sqlFile

Write-Host "dirty word assets repaired"
