$ErrorActionPreference = 'Stop'

$env:ANDROID_HOME = if ($env:ANDROID_HOME) { $env:ANDROID_HOME } else { 'C:\Android\sdk-legacy' }
$env:Path = "$env:ANDROID_HOME\platform-tools;$env:Path"

adb devices
adb logcat -c
adb shell monkey -p com.example.waclient -c android.intent.category.LAUNCHER 1
Start-Sleep -Seconds 3

for ($i = 0; $i -lt 12; $i++) {
    adb shell input keyevent 20
    adb shell input keyevent 20
    adb shell input keyevent 20
    Start-Sleep -Milliseconds 250
}

for ($i = 0; $i -lt 12; $i++) {
    adb shell input keyevent 19
    adb shell input keyevent 19
    adb shell input keyevent 19
    Start-Sleep -Milliseconds 250
}

Start-Sleep -Seconds 2
$errors = adb logcat -d -v time |
    Select-String -Pattern 'FATAL EXCEPTION|OutOfMemory|ClassCastException' -Context 1,5

if ($errors) {
    $errors
    exit 1
}

Write-Host 'Stress scroll completato senza crash rilevati.'
