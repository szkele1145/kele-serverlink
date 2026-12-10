# 起服务器（跳过资源下载：客户端资源对 mod 逻辑无影响）
$env:JAVA_HOME = 'C:\gradle-home\jdk21'
$env:GRADLE_USER_HOME = 'C:\gradle-home'
$env:GRADLE_OPTS = '-Dhttps.proxyHost=127.0.0.1 -Dhttps.proxyPort=65532 -Dhttp.proxyHost=127.0.0.1 -Dhttp.proxyPort=65532 "-Dhttp.nonProxyHosts=localhost|127.0.0.1"'
$g = 'C:\gradle-home\wrapper\dists\gradle-8.11-bin\c4te04g51qsyw1bxcb929u7br\gradle-8.11\bin\gradle.bat'
Set-Location 'F:\vibe coding工程\gugubot-qq-ws'
& $g --no-daemon -p mod runServer -x downloadAssets 2>&1 | Out-File -Encoding utf8 test_run.log
