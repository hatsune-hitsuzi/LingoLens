@echo off
setlocal EnableExtensions DisableDelayedExpansion

rem Usage:
rem   upload-images.cmd
rem   upload-images.cmd http://localhost:8080/lingolens/oss/image/upload
rem
rem Put this script in the same folder as the images. It scans that folder,
rem uploads jpg/jpeg/png/webp/gif files, and prints: fileName -> publicUrl

set "UPLOAD_URL=%~1"
if not defined UPLOAD_URL set "UPLOAD_URL=http://localhost:8080/lingolens/oss/image/upload"
set "IMAGE_DIR=%~dp0"

echo Upload URL: %UPLOAD_URL%
echo Image Dir : %IMAGE_DIR%
echo.

powershell -NoProfile -ExecutionPolicy Bypass -Command "$ErrorActionPreference='Stop'; $uploadUrl=$env:UPLOAD_URL; $imageDir=$env:IMAGE_DIR; $mime=@{'.jpg'='image/jpeg'; '.jpeg'='image/jpeg'; '.png'='image/png'; '.webp'='image/webp'; '.gif'='image/gif'}; $files=Get-ChildItem -LiteralPath $imageDir -File | Where-Object { $mime.ContainsKey($_.Extension.ToLowerInvariant()) } | Sort-Object Name; if (-not $files) { Write-Host ('No image files found in: ' + $imageDir); exit 0 }; $failed=0; foreach ($file in $files) { try { $contentType=$mime[$file.Extension.ToLowerInvariant()]; $base64=[Convert]::ToBase64String([IO.File]::ReadAllBytes($file.FullName)); $body=[ordered]@{ fileBase64=('data:' + $contentType + ';base64,' + $base64); fileName=$file.Name; contentType=$contentType } | ConvertTo-Json -Compress; $response=Invoke-RestMethod -Uri $uploadUrl -Method Post -ContentType 'application/json; charset=utf-8' -Body $body; if ($response.result.rCode -eq '0' -and $response.url) { Write-Host ($file.Name + ' -> ' + $response.url) } else { $failed++; $message=if ($response.result.msg) { $response.result.msg } else { 'upload failed' }; Write-Host ($file.Name + ' -> FAILED: ' + $message) -ForegroundColor Red } } catch { $failed++; Write-Host ($file.Name + ' -> FAILED: ' + $_.Exception.Message) -ForegroundColor Red } }; if ($failed -gt 0) { exit 1 }"

exit /b %ERRORLEVEL%
