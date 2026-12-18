param([string]$Repo,[string]$Runner,[string]$Jdk="D:/Android Studio/jbr")
$ErrorActionPreference='Stop'
$env:JAVA_HOME=$Jdk
if((Get-FileHash $Runner).Hash -ne 'A1DE557821293CE903C213C694165FFF532CF92081BAC4238B9E05B35F04F43F'){throw 'Expected JUnit Platform Console Standalone 1.10.2'}
if(!(Test-Path lab/app/build.gradle.kts)){throw 'Run build.ps1 first in a private directory'}
$test='app/src/test/java/com/pickupcode/app/extractor'
git -C $Repo archive -o "$pwd/tests.zip" 04a9b0dcf0f4b222d2fa7af5ca571a93840a16f4 "$test/AddressExtractorTest.kt" "$test/MultiCodeAddressTest.kt" "$test/SavedAddressMatcherTest.kt" "$test/OcrCorrectionsTest.kt"
if($LASTEXITCODE){throw 'test archive'}
Expand-Archive tests.zip lab -Force
Copy-Item $Runner lab/app/junit.jar
$f='lab/app/build.gradle.kts'
$t=(Get-Content $f -Raw).Replace('it.useJUnit()','it.useJUnitPlatform()') -replace '(?m)^    testImplementation\(files\(gradle.*','    testImplementation(files("junit.jar"))'
Set-Content $f $t -Encoding utf8NoBOM
Push-Location lab
try { .\gradlew.bat --offline "-Pkotlin.incremental.useClasspathSnapshot=false" :app:testDebugUnitTest --console=plain; if($LASTEXITCODE){throw 'tests failed'} } finally { Pop-Location }
