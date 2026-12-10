# 重试下载资源（不内联到 PowerShell 字符串）
$ErrorActionPreference = 'Continue'
$env:JAVA_HOME = 'C:\gradle-home\jdk21'
$env:GRADLE_USER_HOME = 'C:\gradle-home'
$env:GRADLE_OPTS = '-Dhttps.proxyHost=127.0.0.1 -Dhttps.proxyPort=65532 -Dhttp.proxyHost=127.0.0.1 -Dhttp.proxyPort=65532 "-Dhttp.nonProxyHosts=localhost|127.0.0.1"'
$g = 'C:\gradle-home\wrapper\dists\gradle-8.11-bin\c4te04g51qsyw1bxcb929u7br\gradle-8.11\bin\gradle.bat'
Set-Location 'F:\vibe coding工程\gugubot-qq-ws'
for ($i = 1; $i -le 4; $i++) {
  $o = & $g --no-daemon -p mod downloadAssets 2>&1
  if ($LASTEXITCODE -eq 0) {
    Write-Output "assets ok (try $i)"
    break
  } else {
    Write-Output "retry $i failed"
    Start-Sleep -Seconds 5
  }
}
