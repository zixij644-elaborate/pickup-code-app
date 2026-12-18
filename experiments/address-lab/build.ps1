param([string]$Repo,[string]$Jdk="D:/Android Studio/jbr")
$ErrorActionPreference="Stop"
$env:JAVA_HOME=$Jdk
$env:JAVA_TOOL_OPTIONS="-Djdk.net.unixdomain.tmpdir=$env:TEMP"
$root=Join-Path $pwd "lab"
$rev="04a9b0dcf0f4b222d2fa7af5ca571a93840a16f4"
$b='app/src/main/java/com/pickupcode/app'
$parts=@('ocr','learner','preferences/SecretCipher.kt','util/ImageUtils.kt')+(@('AddressExtractor','BrandResolver','CodeExtractor','CodeValidator','CouponDetector','ExpiryExtractor','OcrCorrections','SavedAddressMatcher','RecognitionDebugStore')|ForEach-Object {"extractor/$_.kt"})
git -C $Repo archive -o "$pwd/sources.zip" $rev gradle gradlew.bat gradle.properties build.gradle.kts settings.gradle.kts app/build.gradle.kts ($parts|ForEach-Object {"$b/$_"})
if($LASTEXITCODE){throw 'git archive'}
Expand-Archive sources.zip $root -Force
Copy-Item "$Repo/local.properties" $root
Copy-Item "$PSScriptRoot/Batch.kt","$PSScriptRoot/AddressRanker.kt","$PSScriptRoot/StationEvidence.kt","$PSScriptRoot/CardRepair.kt" "$root/$b"
New-Item -Force -ItemType Directory "$root/app/src/test/java" | Out-Null
Copy-Item "$PSScriptRoot/RankTest.kt" "$root/app/src/test/java"
Copy-Item "$PSScriptRoot/AndroidManifest.xml" "$root/app/src/main"
$f="$root/app/build.gradle.kts"
$t=(Get-Content $f -Raw).Replace('applicationIdSuffix = ".debug"','applicationIdSuffix = ".addresslab"').Replace('isEnable = true','isEnable = false')
$t=$t.Substring(0,$t.IndexOf('dependencies {'))+"dependencies {`n"+(($t -split "`n"|Where-Object {$_ -match '^    implementation\("(com.google.mlkit|com.google.zxing|androidx.exifinterface|org.jetbrains.kotlinx:kotlinx-coroutines|androidx.core:core-ktx)'}) -join "`n")+"`n}"
$t=$t -replace '(?m)^    id\("(org.jetbrains.kotlin.plugin.compose|com.google.devtools.ksp)"\).*','' -replace '(?s)ksp \{.*?\}', '' -replace 'compose = true','compose = false'
$t=$t.Replace('dependencies {','dependencies {
    testImplementation(files(gradle.gradleHomeDir!!.resolve("lib/junit-4.13.2.jar"), gradle.gradleHomeDir!!.resolve("lib/hamcrest-core-1.3.jar")))').Replace('it.useJUnitPlatform()', 'it.useJUnit()')
Set-Content $f $t -Encoding utf8NoBOM
Push-Location $root
try { .\gradlew.bat --offline "-Pkotlin.incremental.useClasspathSnapshot=false" :app:testDebugUnitTest :app:assembleDebug --console=plain; if($LASTEXITCODE){throw 'build failed'} } finally { Pop-Location }
