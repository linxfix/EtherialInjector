param(
    [Parameter(Mandatory=$true)][string]$Gradle,
    [string]$Jdk = $env:JAVA_HOME,
    [string[]]$TestClasses = @()
)
$ErrorActionPreference = 'Stop'
$repo = Split-Path $PSScriptRoot -Parent
$env:JAVA_HOME = $Jdk
Push-Location $repo
try {
    $init = Join-Path $repo 'build/runtime-test-classpath.init.gradle'
    New-Item -ItemType Directory -Force (Split-Path $init) | Out-Null
    @'
gradle.projectsEvaluated {
    rootProject.tasks.register('exportRuntimeTestClasspath') {
        def modules = [rootProject.project(':injector-agent'), rootProject.project(':mixin-bridge'), rootProject.project(':integration-tests')]
        dependsOn modules.collect { it.tasks.named('testClasses') }
        dependsOn ':injector-agent:jar'
        doLast {
            rootProject.file('build/runtime-test-classpath.txt').text = modules.collect { it.sourceSets.test.runtimeClasspath.asPath }.join(File.pathSeparator)
        }
    }
}
'@ | Set-Content -LiteralPath $init -Encoding utf8
    & $Gradle -I $init exportRuntimeTestClasspath --console=plain
    if ($LASTEXITCODE -ne 0) { throw 'Compilation/classpath export failed' }
    $classpath = (Get-Content -LiteralPath 'build/runtime-test-classpath.txt' -Raw).Trim()
    $runner = Join-Path $repo 'build/runtime-test-launcher'
    New-Item -ItemType Directory -Force $runner | Out-Null
    & (Join-Path $Jdk 'bin/javac.exe') -proc:none -cp $classpath -d $runner (Join-Path $PSScriptRoot 'RuntimeTestLauncher.java')
    if ($LASTEXITCODE -ne 0) { throw 'JUnit launcher compilation failed' }
    $agentJar = Join-Path $repo 'injector-agent/build/libs/injector-agent-0.1.0-agent.jar'
    & (Join-Path $Jdk 'bin/java.exe') "-Detherial.agent.jar=$agentJar" -cp "$runner;$classpath" RuntimeTestLauncher @TestClasses
    if ($LASTEXITCODE -ne 0) { throw 'JUnit tests failed; see summary above' }
} finally { Pop-Location }
