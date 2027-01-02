# 用 javac 直接编译 Forge 1.20.1 版本（Mojang 映射，源码零改）
$ErrorActionPreference = 'Stop'
$env:JAVA_HOME = 'C:\gradle-home\jdk21'
$JAVAC = 'C:\gradle-home\jdk21\bin\javac.exe'
$JAR = 'C:\gradle-home\jdk21\bin\jar.exe'
$ROOT = 'F:\vibe coding工程\gugubot-qq-ws'
$FORGE = "$ROOT\forge-1.20.1"
$CACHE = 'C:\gradle-home\caches'
$OUT = "$FORGE\build\classes\java\main"
$RES = "$FORGE\build\resources\main"

Remove-Item $OUT -Recurse -Force -ErrorAction SilentlyContinue
New-Item $OUT -ItemType Directory -Force | Out-Null
Remove-Item $RES -Recurse -Force -ErrorAction SilentlyContinue
New-Item $RES -ItemType Directory -Force | Out-Null

# 依赖：Forge 补丁的 MC merged jar（Mojang 映射）+ forge universal + eventbus + gson
$cp = @()
$mc = Get-ChildItem "$CACHE\fabric-loom\minecraftMaven\net\minecraft\forge-1.20.1-47.3.0-minecraft-merged" -Recurse -Filter '*forge-1.20.1-47.3.0.jar' | Where-Object {$_.Name -notlike '*sources*'} | Select-Object -First 1
$cp += $mc.FullName
$cp += (Get-ChildItem "$CACHE\modules-2\files-2.1\net.minecraftforge\forge\1.20.1-47.3.0" -Recurse -Filter '*universal.jar' | Select-Object -First 1).FullName
# eventbus
$eb = Get-ChildItem "$CACHE\modules-2\files-2.1\net.minecraftforge\eventbus" -Recurse -Filter '*.jar' | Where-Object {$_.Name -notlike '*sources*'} | Select-Object -First 1
if ($eb) { $cp += $eb.FullName }
# fmlcore（@Mod 注解）
$fml = Get-ChildItem "$CACHE\modules-2\files-2.1\net.minecraftforge\fmlcore" -Recurse -Filter '*.jar' | Where-Object {$_.Name -notlike '*sources*'} | Select-Object -First 1
if ($fml) { $cp += $fml.FullName }
$lang = Get-ChildItem "$CACHE\modules-2\files-2.1\net.minecraftforge\javafmllanguage" -Recurse -Filter '*.jar' | Where-Object {$_.Name -notlike '*sources*'} | Select-Object -First 1
if ($lang) { $cp += $lang.FullName }
# gson / slf4j
$gson = Get-ChildItem "$CACHE\modules-2\files-2.1\com.google.code.gson\gson" -Recurse -Filter 'gson-*.jar' | Where-Object {$_.Name -notlike '*sources*'} | Select-Object -First 1
if ($gson) { $cp += $gson.FullName }
$slf = Get-ChildItem "$CACHE\modules-2\files-2.1\org.slf4j\slf4j-api" -Recurse -Filter 'slf4j-api-*.jar' | Where-Object {$_.Name -notlike '*sources*'} | Select-Object -First 1
if ($slf) { $cp += $slf.FullName }
# brigadier（命令）、authlib（GameProfile）、guava 等 MC 运行依赖
foreach ($pat in @('brigadier-*.jar', 'authlib-*.jar')) {
    $f = Get-ChildItem "$CACHE\modules-2\files-2.1" -Recurse -Filter $pat | Where-Object {$_.Name -notlike '*sources*'} | Select-Object -First 1
    if ($f) { $cp += $f.FullName; Write-Output "  + $pat -> $($f.Name)" }
}

Write-Output "classpath jars: $($cp.Count)"
$cpArg = ($cp -join ';')

# 源码：common + forge 入口
$src = @()
Get-ChildItem "$ROOT\common\src\main\java" -Recurse -Filter '*.java' | ForEach-Object { $src += $_.FullName }
Get-ChildItem "$ROOT\menu\src\main\java" -Recurse -Filter '*.java' | ForEach-Object { $src += $_.FullName }
Get-ChildItem "$ROOT\menu\legacy" -Recurse -Filter '*.java' | ForEach-Object { $src += $_.FullName }
Get-ChildItem "$ROOT\menu\classic" -Recurse -Filter '*.java' | ForEach-Object { $src += $_.FullName }
Get-ChildItem "$FORGE\src\main\java" -Recurse -Filter '*.java' | ForEach-Object { $src += $_.FullName }
Write-Output "source files: $($src.Count)"

$srcFile = "$FORGE\build\sources.txt"
($src | ForEach-Object { '"' + ($_ -replace '\\', '/') + '"' }) | Set-Content $srcFile -Encoding UTF8
& $JAVAC --release 17 -encoding UTF-8 -cp $cpArg -d $OUT "@$srcFile" 2>&1 | Select-Object -First 60
if ($LASTEXITCODE -ne 0) { Write-Output "COMPILE FAILED"; exit 1 }
Write-Output "COMPILE OK: $((Get-ChildItem $OUT -Recurse -Filter '*.class').Count) classes"

# 资源：common + forge，排除 neoforge.mods.toml
Copy-Item -Recurse -Force "$ROOT\common\src\main\resources\*" $RES
Copy-Item -Recurse -Force "$FORGE\src\main\resources\*" $RES
Remove-Item "$RES\META-INF\neoforge.mods.toml" -Force -ErrorAction SilentlyContinue
Remove-Item "$RES\fabric.mod.json" -Force -ErrorAction SilentlyContinue
# 展开 mods.toml 版本
$modsToml = "$RES\META-INF\mods.toml"
(Get-Content $modsToml -Raw) -replace '\$\{file\.jarVersion\}', '1.0.3' | Set-Content $modsToml -Encoding UTF8

# 打 jar（带 manifest，供 mods.toml 的 file.jarVersion 用）
$jarPath = "$FORGE\build\libs\keleserverlink-forge-1.20.1-1.0.3.jar"
New-Item (Split-Path $jarPath) -ItemType Directory -Force | Out-Null
Remove-Item $jarPath -Force -ErrorAction SilentlyContinue
$manifest = "$FORGE\build\MANIFEST.MF"
@("Manifest-Version: 1.0", "Implementation-Version: 1.0.3", "") | Set-Content $manifest -Encoding ASCII
Push-Location $OUT
& $JAR cfm $jarPath $manifest . | Out-Null
Pop-Location
Push-Location $RES
& $JAR uf $jarPath . | Out-Null
Pop-Location
Write-Output "JAR: $jarPath ($((Get-Item $jarPath).Length) bytes)"
