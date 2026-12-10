# 手动解压游戏资源到 run/assets（替代 downloadAssets）
$ErrorActionPreference = 'Stop'
$zip = 'F:\vibe coding工程\gugubot-qq-ws\mod\build\moddev\artifacts\neoforge-21.1.248-client-extra-aka-minecraft-resources.jar'
$dest = 'F:\vibe coding工程\gugubot-qq-ws\mod\run'
Add-Type -AssemblyName System.IO.Compression.FileSystem
$a = [System.IO.Compression.ZipFile]::OpenRead($zip)
Write-Output ("entries: " + $a.Entries.Count)
foreach ($e in $a.Entries) {
  if ($e.FullName -like 'assets/*' -or $e.FullName -like 'pack.mcmeta*') {
    $target = Join-Path $dest ($e.FullName -replace '/', '\')
    if ($e.FullName.EndsWith('/')) { New-Item -ItemType Directory -Force -Path $target | Out-Null; continue }
    $dir = Split-Path $target -Parent
    if (-not (Test-Path $dir)) { New-Item -ItemType Directory -Force -Path $dir | Out-Null }
    [System.IO.Compression.ZipFileExtensions]::ExtractToFile($e, $target, $true)
  }
}
$a.Dispose()
Write-Output "extracted to $dest"
