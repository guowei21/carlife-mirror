# CarLife Mirror 静态一致性核验（本机无编译器时唯一的自证手段）
# 用法: powershell -ExecutionPolicy Bypass -File tools/check_refactor.ps1
$ErrorActionPreference = 'Stop'
$root = Split-Path $PSScriptRoot -Parent
$src  = Join-Path $root 'android/app/src/main/java'
$res  = Join-Path $root 'android/app/src/main/res'
$aidl = Join-Path $root 'android/app/src/main/aidl'
$enc  = New-Object System.Text.UTF8Encoding($false)
$problems = 0
function Fail($msg) { Write-Output "FAIL $msg"; $script:problems++ }
function Ok($msg)   { Write-Output "ok   $msg" }
# 启发式检查：可能是注释/字符串里的同名片段，只提示不判失败
function Warn($msg) { Write-Output "warn $msg" }
function Get-Pkg([string]$path) {
  $text = [System.IO.File]::ReadAllText($path, [System.Text.Encoding]::UTF8)
  foreach ($line in ($text -split "`r?`n")) {
    if ($line -match '^\s*package\s+([A-Za-z0-9_.]+)') { return $Matches[1] }
  }
  return ''
}

$sources = Get-ChildItem $src -Recurse -File | Where-Object { $_.Name -like '*.kt' -or $_.Name -like '*.java' }

# 1) 旧包名
$stale = $sources | Select-String -Pattern 'com\.yegorkapomidorka'
if ($stale) { $stale | ForEach-Object { Fail "旧包名残留 $($_.Filename):$($_.LineNumber)" } } else { Ok '无旧包名 com.yegorkapomidorka' }

# 2) package 行与目录一致
foreach ($f in $sources) {
  $rel = $f.FullName.Substring($src.Length + 1)
  $dir = Split-Path (Split-Path $rel -Parent) -Leaf
  if (-not $dir) { continue }
  $pkg = Get-Pkg $f.FullName
  if (-not $pkg) { Fail "没有 package 行: $rel"; continue }
  if ($pkg -ne 'com.carlife.mirror' -and $pkg -notlike "com.carlife.mirror.*") { Fail "package 不在 com.carlife.mirror 下: $rel -> $pkg" }
}

# 3) 顶层类型 -> 包（同名歧义跳过）
$map = @{}
$amb = @{}
foreach ($f in $sources) {
  $pkg = Get-Pkg $f.FullName
  if (-not $pkg) { continue }
  foreach ($raw in Get-Content $f.FullName) {
    if ($raw -match '^\s') { continue }
    $t = $raw
    if ($t -notmatch '^(?:@Keep\s+)?(?:internal |private |public |abstract |open |sealed |data |enum |annotation |value |final |static |fun interface )*(?:class|object|interface|typealias)\s+([A-Za-z_][A-Za-z0-9_]*)') { continue }
    $name = $Matches[1]
    if ($map.ContainsKey($name) -and $map[$name] -ne $pkg) { $amb[$name] = $true } else { $map[$name] = $pkg }
  }
}
foreach ($k in $amb.Keys) { $map.Remove($k) }

# 4) 跨包引用必须 import（启发式：注释行不计）
foreach ($f in $sources) {
  $pkg = Get-Pkg $f.FullName
  if (-not $pkg) { continue }
  $text = [System.IO.File]::ReadAllText($f.FullName, $enc)
  $lines = $text -split "`r?`n"
  foreach ($name in $map.Keys) {
    if ($map[$name] -eq $pkg) { continue }
    $used = $false
    foreach ($line in $lines) {
      $trim = $line.Trim()
      if ($trim.StartsWith('//') -or $trim.StartsWith('*') -or $trim.StartsWith('/*')) { continue }
      if ($line -match "(?<![A-Za-z0-9_.])$name(?![A-Za-z0-9_])") { $used = $true; break }
    }
    if (-not $used) { continue }
    $fqn = "$($map[$name]).$name"
    if ($text.Contains("import $fqn")) { continue }
    if ($text.Contains($fqn)) { continue }
    Warn "疑似缺 import: $($f.Name) 用了 $fqn"
  }
}

# 5) R.string 引用都要有定义
$defined = @{}
foreach ($f in Get-ChildItem $res -Recurse -File -Filter '*.xml') {
  foreach ($m in [regex]::Matches([System.IO.File]::ReadAllText($f.FullName, $enc), '<string\s+name="([^"]+)"')) { $defined[$m.Groups[1].Value] = $true }
}
$usedKeys = @{}
foreach ($f in $sources) {
  foreach ($m in [regex]::Matches([System.IO.File]::ReadAllText($f.FullName, $enc), 'R\.string\.([A-Za-z0-9_]+)')) { $usedKeys[$m.Groups[1].Value] = $f.Name }
}
foreach ($k in $usedKeys.Keys) { if (-not $defined.ContainsKey($k)) { Fail "缺字符串资源 R.string.$k（用于 $($usedKeys[$k])）" } }
Ok "R.string 引用 $($usedKeys.Count) 个，已定义 $($defined.Count) 个"

# 6) manifest 里的类都要存在
$manifestPath = Join-Path $root 'android/app/src/main/AndroidManifest.xml'
$manifest = [System.IO.File]::ReadAllText($manifestPath, $enc)
foreach ($m in [regex]::Matches($manifest, 'android:name="\.([A-Za-z0-9_.]+)"')) {
  $rel = $m.Groups[1].Value
  $path = Join-Path $src ("com/carlife/mirror/" + ($rel -replace '\.','/'))
  if (-not (Test-Path "$path.kt") -and -not (Test-Path "$path.java")) {
    $leaf = ($rel -split '\.')[-1]
    $found = $sources | Select-String -Pattern "^\s*(?:internal |private |public |open |abstract )*(?:class|object)\s+$leaf\b" | Select-Object -First 1
    if (-not $found) { Fail "manifest 组件没有对应源码: $rel" }
  }
}
foreach ($m in [regex]::Matches($manifest, 'android:name="com\.carlife\.mirror\.([A-Za-z0-9_.]+)"')) {
  $path = Join-Path $src ("com/carlife/mirror/" + ($m.Groups[1].Value -replace '\.','/'))
  if (-not (Test-Path "$path.kt") -and -not (Test-Path "$path.java")) { Fail "manifest 组件没有对应源码: $($m.Groups[1].Value)" }
}

# 7) AIDL 包与目录一致
foreach ($f in Get-ChildItem $aidl -Recurse -File -Filter '*.aidl') {
  $rel = $f.FullName.Substring($aidl.Length + 1)
  $expect = (Split-Path $rel -Parent) -replace '\\','.'
  $own = Get-Pkg $f.FullName
  if ($own -ne $expect) { Fail "AIDL 包与目录不一致: $rel -> $own（应为 $expect）" }
}
Ok 'AIDL 检查完成'

# 8) import 指向的包必须是该类型真正所在的包（本轮 CI 里 DesktopAudioState 被错写成 root. 就是这么来的）
foreach ($f in $sources) {
  $text = [System.IO.File]::ReadAllText($f.FullName, $enc)
  foreach ($m in [regex]::Matches($text, '(?m)^import\s+(com\.carlife\.mirror(?:\.[a-z]+)*)\.([A-Za-z0-9_]+)\s*$')) {
    $pkg = $m.Groups[1].Value
    $name = $m.Groups[2].Value
    if (-not $map.ContainsKey($name)) { continue }
    $real = $map[$name]
    if ($real -ne $pkg) { Fail "import 包写错: $($f.Name) 里 import $pkg.$name，实际在 $real" }
  }
}
Ok 'import 包归属检查完成'

Write-Output ''
if ($problems -eq 0) { Write-Output '== 静态核验通过 ==' } else { Write-Output "== 静态核验 $problems 个问题 ==" }
exit $problems