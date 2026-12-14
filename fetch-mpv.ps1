$ErrorActionPreference='Stop'
$dir=Join-Path $PSScriptRoot 'build/libmpv'
New-Item -ItemType Directory -Path $dir -Force | Out-Null
$archive=Join-Path $dir 'mpv-dev.7z'
$hash='9f7cb0c52e4e1297aa5ab2e33fe59273b81646a8d93b9361042d8d4c875d3af5'
if (!(Test-Path $archive) -or (Get-FileHash $archive).Hash -ne $hash) {
    curl.exe -fL --retry 2 --silent --show-error 'https://github.com/shinchiro/mpv-winbuild-cmake/releases/download/20261210/mpv-dev-x86_64-20261210-git-afd386480c.7z' -o $archive
    if ($LASTEXITCODE -ne 0 -or (Get-FileHash $archive).Hash -ne $hash) {throw 'libmpv download or checksum failed'}
}
tar.exe -xf $archive -C $dir
if ($LASTEXITCODE -ne 0) { throw 'Unable to extract libmpv' }
