# Runs the logic checks, then builds and signs the APK. No Gradle and no network needed.
# -Tools must contain: jdk\ (JDK 17), bt\ (build-tools 34), platform\ (android-35: android.jar, framework.aidl)
param([Parameter(Mandatory)][string]$Tools)
$ErrorActionPreference = 'Stop'
Set-Location $PSScriptRoot
$versionCode = 3
$versionName = '1.1'

function Invoke-Tool([string]$Exe) {
    & $Exe @args
    if ($LASTEXITCODE -ne 0) { throw "$(Split-Path $Exe -Leaf) failed with exit code $LASTEXITCODE" }
}

$java = "$Tools\jdk\bin\java.exe"
$javac = "$Tools\jdk\bin\javac.exe"
$jar = "$Tools\jdk\bin\jar.exe"
$androidJar = "$Tools\platform\android.jar"
$pkg = 'com\chargelimit\app'
$libs = Get-ChildItem libs\*.jar | ForEach-Object FullName

# Work in the temp folder: class files here could exceed the Windows path length limit.
$out = "$env:TEMP\charge-limit-build"
if (Test-Path $out) { Remove-Item $out -Recurse -Force }
'gen', 'classes', 'test', 'dex' | ForEach-Object { New-Item -ItemType Directory "$out\$_" | Out-Null }

Invoke-Tool $javac -encoding UTF-8 -d "$out\test" "src\$pkg\ChargePolicy.java" "src\$pkg\BatteryInfo.java" "src\$pkg\ChargeController.java" "test\$pkg\ChargeTest.java"
Invoke-Tool $java -cp "$out\test" com.chargelimit.app.ChargeTest

Invoke-Tool "$Tools\bt\aapt2.exe" compile --dir res -o "$out\res.zip"
Invoke-Tool "$Tools\bt\aapt2.exe" link -I $androidJar --manifest AndroidManifest.xml --java "$out\gen" --min-sdk-version 29 --target-sdk-version 35 --version-code $versionCode --version-name $versionName -o "$out\app.apk" "$out\res.zip"
Invoke-Tool "$Tools\bt\aidl.exe" "-p$Tools\platform\framework.aidl" -Iaidl "-o$out\gen" "aidl\$pkg\IChargeControl.aidl"

$sources = Get-ChildItem src, "$out\gen" -Recurse -Filter *.java | ForEach-Object FullName
Invoke-Tool $javac -encoding UTF-8 -source 17 -target 17 '-Xlint:-options' -classpath (@($androidJar) + $libs -join ';') -d "$out\classes" $sources
Invoke-Tool $jar cf "$out\classes.jar" -C "$out\classes" .
Invoke-Tool $java -cp "$Tools\bt\lib\d8.jar" com.android.tools.r8.D8 --release --min-api 29 --lib $androidJar --output "$out\dex" "$out\classes.jar" $libs
Invoke-Tool $jar ufM "$out\app.apk" -C "$out\dex" classes.dex
Invoke-Tool "$Tools\bt\zipalign.exe" -f 4 "$out\app.apk" "$out\aligned.apk"

# Keep this key: Android only accepts an update that is signed with the same one.
if (-not (Test-Path signing.keystore)) {
    Invoke-Tool "$Tools\jdk\bin\keytool.exe" -genkeypair -keystore signing.keystore -storepass android -keypass android -alias app -keyalg RSA -keysize 2048 -validity 10000 -dname 'CN=Charge Limit' -noprompt
}
Invoke-Tool $java -jar "$Tools\bt\lib\apksigner.jar" sign --ks signing.keystore --ks-pass pass:android --out charge-limit.apk "$out\aligned.apk"
Remove-Item charge-limit.apk.idsig -ErrorAction SilentlyContinue
Invoke-Tool $java -jar "$Tools\bt\lib\apksigner.jar" verify --print-certs charge-limit.apk
Get-Item charge-limit.apk | Select-Object Name, Length
