# 用 javac 直接编译 Fabric 1.20.1 版本（绕开 loom 的 artifact hash 缓存问题）
# 依赖：缓存里现成的 Mojang 映射 MC jar + fabric-api 子模块 + fabric-loader + gson
$ErrorActionPreference = 'Stop'
$env:JAVA_HOME = 'C:\gradle-home\jdk21'
$JAVAC = 'C:\gradle-home\jdk21\bin\javac.exe'
$JAR = 'C:\gradle-home\jdk21\bin\jar.exe'
$ROOT = 'F:\vibe coding工程\gugubot-qq-ws'
$FAB = "$ROOT\fabric-1.20.1"
$CACHE = 'C:\gradle-home\caches'
$OUT = "$FAB\build\classes\java\main"
$RES = "$FAB\build\resources\main"

Remove-Item $OUT -Recurse -Force -ErrorAction SilentlyContinue
New-Item $OUT -ItemType Directory -Force | Out-Null
Remove-Item $RES -Recurse -Force -ErrorAction SilentlyContinue
New-Item $RES -ItemType Directory -Force | Out-Null

# 1) 收集依赖 jar
$cp = @()
# Mojang 映射的 MC jar（layered）
$mc = Get-ChildItem "$CACHE\fabric-loom\minecraftMaven\net\minecraft\minecraft-merged" -Recurse -Filter 'minecraft-merged-1.20.1-*40359-v2.jar' | Where-Object {$_.Name -notlike '*sources*'} | Select-Object -First 1
$cp += $mc.FullName
# fabric-loader
$cp += (Get-ChildItem "$CACHE\modules-2\files-2.1\net.fabricmc\fabric-loader" -Recurse -Filter 'fabric-loader-*.jar' | Where-Object {$_.Name -notlike '*sources*'} | Select-Object -First 1).FullName
# fabric-api 所有子模块 jar（remapped 版本用 intermediary 名，但我们只需要事件接口名，类名一致）
Get-ChildItem 'C:\gradle-home\caches\modules-2\files-2.1\net.fabricmc.fabric-api' -Recurse -Filter '*.jar' | Where-Object {$_.Name -notlike '*sources*'} | ForEach-Object { $cp += $_.FullName }
# gson（MC jar 已内含 gson，但显式加避免遗漏）
$gson = Get-ChildItem "$CACHE\modules-2\files-2.1\com.google.code.gson\gson" -Recurse -Filter 'gson-*.jar' | Where-Object {$_.Name -notlike '*sources*'} | Select-Object -First 1
if ($gson) { $cp += $gson.FullName }
# slf4j
$slf = Get-ChildItem "$CACHE\modules-2\files-2.1\org.slf4j\slf4j-api" -Recurse -Filter 'slf4j-api-*.jar' | Where-Object {$_.Name -notlike '*sources*'} | Select-Object -First 1
if ($slf) { $cp += $slf.FullName }

Write-Output "classpath jars: $($cp.Count)"
$cpArg = ($cp -join ';')

# 2) 收集源码：common + fabric 入口
$src = @()
Get-ChildItem "$ROOT\common\src\main\java" -Recurse -Filter '*.java' | ForEach-Object { $src += $_.FullName }
Get-ChildItem "$ROOT\menu\src\main\java" -Recurse -Filter '*.java' | ForEach-Object { $src += $_.FullName }
Get-ChildItem "$ROOT\menu\legacy" -Recurse -Filter '*.java' | ForEach-Object { $src += $_.FullName }
Get-ChildItem "$ROOT\menu\classic" -Recurse -Filter '*.java' | ForEach-Object { $src += $_.FullName }
Get-ChildItem "$FAB\src\main\java" -Recurse -Filter '*.java' | ForEach-Object { $src += $_.FullName }
Write-Output "source files: $($src.Count)"

# 3) 编译
$srcFile = "$FAB\build\sources.txt"
($src | ForEach-Object { '"' + ($_ -replace '\\', '/') + '"' }) | Set-Content $srcFile -Encoding UTF8
& $JAVAC --release 17 -encoding UTF-8 -cp $cpArg -d $OUT "@$srcFile" 2>&1 | Select-Object -First 60
if ($LASTEXITCODE -ne 0) { Write-Output "COMPILE FAILED"; exit 1 }
Write-Output "COMPILE OK: $((Get-ChildItem $OUT -Recurse -Filter '*.class').Count) classes"

# 4) 复制资源（common + fabric，排除 neoforge.mods.toml）
Copy-Item -Recurse -Force "$ROOT\common\src\main\resources\*" $RES
Copy-Item -Recurse -Force "$FAB\src\main\resources\*" $RES
Remove-Item "$RES\META-INF\neoforge.mods.toml" -Force -ErrorAction SilentlyContinue

# 5) 打 jar
$jarPath = "$FAB\build\libs\keleserverlink-fabric-1.20.1-1.0.3.jar"
New-Item (Split-Path $jarPath) -ItemType Directory -Force | Out-Null
Remove-Item $jarPath -Force -ErrorAction SilentlyContinue
Push-Location $OUT
& $JAR cf $jarPath . | Out-Null
Pop-Location
Push-Location $RES
& $JAR uf $jarPath . | Out-Null
Pop-Location
Write-Output "JAR: $jarPath ($((Get-Item $jarPath).Length) bytes)"
