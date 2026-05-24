$ErrorActionPreference = 'Stop'

$env:JAVA_HOME = 'C:\Program Files\Eclipse Adoptium\jdk-8.0.492.9-hotspot'
$env:ANT_HOME = 'C:\Tools\apache-ant'
$env:ANDROID_HOME = 'C:\Android\sdk-legacy'
$env:Path = "$env:JAVA_HOME\bin;$env:ANT_HOME\bin;$env:ANDROID_HOME\tools;$env:ANDROID_HOME\tools\bin;$env:ANDROID_HOME\platform-tools;$env:Path"

Set-Location $PSScriptRoot
ant debug
