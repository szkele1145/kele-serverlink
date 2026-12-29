$env:GRADLE_USER_HOME='C:\gradle-home'
$init=(Resolve-Path "$PSScriptRoot/feature-matrix.init.gradle").Path
$failed=@()
foreach($m in 'fabric-1.20.1','mod','fabric-26.1','fabric-26.2','fabric-26.3','fabric-26.4','forge-1.20.1'){
 if($m -like 'fabric-26*'){$env:JAVA_HOME='C:\gradle-home\jdk25\jdk-25.0.5.1+2';$g='C:\gradle-home\gradle-9.9.0\gradle-9.9.0\bin\gradle.bat'}else{$env:JAVA_HOME='C:\gradle-home\jdk21';$g='C:\gradle-home\wrapper\dists\gradle-9.2.1-bin\2t0n5ozlw9xmuyvbp7dnzaxug\gradle-9.2.1\bin\gradle.bat';if($m -eq 'forge-1.20.1'){$g='C:\gradle-home\wrapper\dists\gradle-8.11-bin\gradle-8.11\bin\gradle.bat'}}
 Write-Host $m; $log= & $g -p "$PSScriptRoot/../$m" -I $init build featureMatrix --offline -x test --max-workers=1 --quiet 2>&1; $rc=$LASTEXITCODE; $log | Set-Content "$PSScriptRoot/$m-matrix.log"; if($rc){$failed+=$m;$log | Select-Object -First 16}else{Write-Host "PASS $(@($log -match '^PASS ').Count) checks"}
}
if($failed.Count){Write-Host "FAILED $failed";exit 1}
