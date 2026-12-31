param(
    [string]$Libraries = (Join-Path $PSScriptRoot '..\..\HMCL\.minecraft\libraries')
)

$ErrorActionPreference = 'Stop'

# 只读取现有 Windows 版依赖，逐一核对路径，避免混入其他游戏版本的库。
$jars = foreach ($component in @('lwjgl', 'lwjgl-opengl', 'lwjgl-glfw')) {
    foreach ($suffix in @('', '-natives-windows')) {
        $relativePath = "org\lwjgl\$component\3.3.3\$component-3.3.3$suffix.jar"
        (Get-Item -LiteralPath (Join-Path $Libraries $relativePath) -ErrorAction Stop).FullName
    }
}

# 由 JDK 直接启动单文件测试，工程里不会生成 class 文件，也不启动 Minecraft。
$classPath = $jars -join [System.IO.Path]::PathSeparator
$sourcePath = Join-Path $PSScriptRoot 'SkyDepthProbe.java'
java '-Dfile.encoding=UTF-8' '-Dstdout.encoding=UTF-8' '-Dstderr.encoding=UTF-8' --class-path $classPath $sourcePath
if ($LASTEXITCODE -ne 0) { throw "天空深度测试未通过，Java 退出码 $LASTEXITCODE" }
