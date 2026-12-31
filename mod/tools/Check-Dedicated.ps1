param(
    [string]$Server = "$PSScriptRoot/../.gradle/dedicated",
    [string]$Jar
)
$ErrorActionPreference = 'Stop'
if (!$Jar) {
    $version = (Select-String -Path "$PSScriptRoot/../build.gradle" -Pattern "^version = '([^']+)'").Matches[0].Groups[1].Value
    $Jar = "$PSScriptRoot/../build/libs/skychorus-$version.jar"
}
$Jar = (Resolve-Path -LiteralPath $Jar).Path
# 只用 NeoForge 服务端的启动清单。不能引入 HMCL 客户端和 LWJGL。
$arguments = Get-Content -Encoding UTF8 -Raw -LiteralPath "$Server/data/win_args.txt"
$libraries = [regex]::Matches($arguments, 'libraries/[^; ]+?\.jar(?=;|\s|$)') | ForEach-Object {
    (Resolve-Path -LiteralPath (Join-Path $Server $_.Value)).Path
}
# 启动器会按版本在运行时加入服务端补丁、通用类和游戏类，独立检查需要显式列出。
$neo = "$Server/libraries/net/neoforged/neoforge/21.1.264/neoforge-21.1.264"
$mc = "$Server/libraries/net/minecraft/server/1.21.1-20240808.144430/server-1.21.1-20240808.144430-srg.jar"
$classpath = (@($Jar, "$neo-server.jar", "$neo-universal.jar", $mc) + $libraries) -join ';'
Push-Location "$PSScriptRoot/../build"
try {
    java '-Dfile.encoding=UTF-8' '-Dstdout.encoding=UTF-8' '-Xlog:class+load=info:file=dedicated-classes.log' --class-path "$classpath" "$PSScriptRoot/CheckDedicated.java" "$Jar"
    if ($LASTEXITCODE -ne 0) { throw "服务端类检查失败" }
    $client = Select-String -Path 'dedicated-classes.log' -Pattern '\[class,load\] (dev\.skychorus\.client|net\.minecraft\.client|org\.lwjgl|me\.cortex\.voxy|net\.irisshaders|net\.caffeinemc\.mods\.sodium)\.'
    if ($client) { throw "加载了客户端类 $($client.Line)" }
} finally { Pop-Location }
