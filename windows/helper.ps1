# ZORIVA PC control (part of ZORIVA AI for Windows; runs in the background while the app is open)
# Safety: only the actions listed below; only inside your user folder; nothing is ever deleted;
# moving a file, closing a browser and looking at the screen each ask you first.
param([int]$ParentId = 0)
$ErrorActionPreference = 'Stop'
[Net.ServicePointManager]::SecurityProtocol = [Net.SecurityProtocolType]::Tls12
Add-Type -AssemblyName System.Windows.Forms
$Api = 'https://zorivaai.com/wp-json/zoriva/v1'
$UserHome = [IO.Path]::GetFullPath($env:USERPROFILE)
$CfgFile = Join-Path (Join-Path $env:APPDATA 'ZORIVA') 'helper.json'
function Say([string]$m) { Write-Output ('[{0}] {1}' -f (Get-Date -Format 'HH:mm:ss'), $m) | Out-Host }
function Post-Json([string]$url, $obj, $headers) {
  $body = [Text.Encoding]::UTF8.GetBytes(($obj | ConvertTo-Json -Compress))
  return Invoke-RestMethod -Method Post -Uri $url -Headers $headers -ContentType 'application/json; charset=utf-8' -Body $body -TimeoutSec 60
}
try { $Token = (Get-Content -LiteralPath $CfgFile -Raw | ConvertFrom-Json).token } catch { $Token = $null }
if (-not $Token) { exit 41 }
$Headers = @{ 'X-ZV-Token' = $Token }

$Known = @{
  'downloads' = (Join-Path $UserHome 'Downloads')
  'documents' = [Environment]::GetFolderPath('MyDocuments')
  'desktop'   = [Environment]::GetFolderPath('Desktop')
  'pictures'  = [Environment]::GetFolderPath('MyPictures')
  'music'     = [Environment]::GetFolderPath('MyMusic')
  'videos'    = [Environment]::GetFolderPath('MyVideos')
}
$Roots = @($Known['desktop'], $Known['documents'], $Known['downloads'], $Known['pictures'], $Known['videos'], $Known['music']) | Where-Object { $_ -and (Test-Path $_) }
$Sep = [string][IO.Path]::DirectorySeparatorChar
function Inside([string]$full) {
  foreach ($base in @($UserHome) + $Roots) { $b = $base.TrimEnd('\', '/'); if ($full -eq $b -or $full.StartsWith($b + $Sep, [StringComparison]::OrdinalIgnoreCase)) { return $true } }
  return $false
}
function Resolve-Safe([string]$p) {
  if (-not $p) { throw 'No folder or file name was given.' }
  $p = $p.Trim().Trim('"').Trim("'").Replace('/', $Sep).Replace('\', $Sep).TrimEnd([char]$Sep)
  if ($p.StartsWith('\\')) { throw 'For your safety, Zoriva does not open network locations.' }
  $parts = $p.Split([char[]]@([char]$Sep), 2); $first = $parts[0].ToLower()
  if ($Known.ContainsKey($first)) { $full = if ($parts.Count -gt 1 -and $parts[1]) { Join-Path $Known[$first] $parts[1] } else { $Known[$first] } }
  elseif ([IO.Path]::IsPathRooted($p)) { $full = $p }
  else { $full = Join-Path $UserHome $p }
  $full = [IO.Path]::GetFullPath($full)
  if (-not (Inside $full)) { throw "For your safety, Zoriva only works inside your user folder ($UserHome)." }
  return $full
}
function Search([string]$q, [bool]$dirs) {
  $q = $q.Trim().Trim('"')
  foreach ($r in $Roots) { Get-ChildItem -LiteralPath $r -Recurse -Depth 4 -Directory:$dirs -File:(-not $dirs) -Filter "*$q*" -ErrorAction SilentlyContinue }
}
function Find-Folder([string]$p) {
  $full = Resolve-Safe $p
  if (Test-Path -LiteralPath $full -PathType Container) { return $full }
  $hit = Search (Split-Path $p -Leaf) $true | Select-Object -First 1
  if ($hit) { return $hit.FullName }
  throw "I couldn't find a folder called $p."
}
function Find-Any([string]$p) {
  $full = Resolve-Safe $p
  if (Test-Path -LiteralPath $full) { return $full }
  $leaf = Split-Path $p -Leaf
  $hit = @(Search $leaf $false) + @(Search $leaf $true) | Select-Object -First 1
  if ($hit) { return $hit.FullName }
  throw "I couldn't find $p."
}
function Confirm-Owner([string]$text) {
  $owner = New-Object System.Windows.Forms.Form; $owner.TopMost = $true
  $a = [System.Windows.Forms.MessageBox]::Show($owner, $text, 'ZORIVA AI', 'YesNo', 'Question'); $owner.Dispose()
  return ($a -eq [System.Windows.Forms.DialogResult]::Yes)
}
$Apps = @{
  'chrome' = 'chrome.exe'; 'google chrome' = 'chrome.exe'; 'edge' = 'msedge.exe'; 'microsoft edge' = 'msedge.exe'; 'firefox' = 'firefox.exe'
  'notepad' = 'notepad.exe'; 'calculator' = 'calc.exe'; 'paint' = 'mspaint.exe'; 'explorer' = 'explorer.exe'; 'file explorer' = 'explorer.exe'
  'excel' = 'excel.exe'; 'word' = 'winword.exe'; 'powerpoint' = 'powerpnt.exe'; 'outlook' = 'outlook.exe'
  'settings' = 'ms-settings:'; 'whatsapp' = 'whatsapp:'; 'whatsapp desktop' = 'whatsapp:'; 'microsoft store' = 'ms-windows-store:'
  'camera' = 'microsoft.windows.camera:'; 'spotify' = 'spotify:'; 'youtube' = 'https://www.youtube.com/'; 'gmail' = 'https://mail.google.com/'
}
$Blocked = '.exe', '.bat', '.cmd', '.ps1', '.psm1', '.vbs', '.vbe', '.js', '.jse', '.wsf', '.wsh', '.msi', '.msix', '.scr', '.com', '.pif', '.reg', '.lnk', '.url', '.hta', '.cpl', '.jar', '.msc', '.appref-ms', '.iso', '.vhd'
function Open-App([string]$n) {
  $k = $n.Trim().ToLower(); if (-not $k) { throw 'No app name was given.' }
  if ($Apps.ContainsKey($k)) { Start-Process $Apps[$k]; return "Opened $n." }
  $menus = @("$env:ProgramData\Microsoft\Windows\Start Menu\Programs", "$env:APPDATA\Microsoft\Windows\Start Menu\Programs") | Where-Object { Test-Path $_ }
  $all = @(Get-ChildItem -LiteralPath $menus -Recurse -Filter *.lnk -ErrorAction SilentlyContinue)
  $lnk = @($all | Where-Object { $_.BaseName -eq $k }) + @($all | Where-Object { $_.BaseName.ToLower().Contains($k) -and $_.BaseName -notmatch 'uninstall' }) | Select-Object -First 1
  if ($lnk) { Start-Process -FilePath $lnk.FullName; return "Opened $($lnk.BaseName)." }
  throw "I couldn't find an app called $n on this PC."
}
function Run-Command($c) {
  $a = [string]$c.a; $b = [string]$c.b
  switch ([string]$c.action) {
    'open_app'    { return (Open-App $a) }
    'open_folder' { $p = Find-Folder $a; Start-Process explorer.exe -ArgumentList "`"$p`""; return "Opened the folder $p." }
    'open_file'   {
      $p = Find-Any $a
      if ($Blocked -contains [IO.Path]::GetExtension($p).ToLower()) { throw 'For safety, Zoriva does not open programs or scripts.' }
      Invoke-Item -LiteralPath $p; return "Opened $p."
    }
    'find_file'   {
      if (-not $a.Trim()) { throw 'Tell me part of the file name.' }
      $hits = @(Search $a $false | Select-Object -First 10)
      if (-not $hits.Count) { return "No files matching '$a' in Desktop, Documents, Downloads, Pictures, Music or Videos." }
      return ("Found {0}: {1}" -f $hits.Count, (($hits | ForEach-Object { $_.FullName.Replace($UserHome, '~') }) -join '; '))
    }
    'list_folder' {
      $p = Find-Folder $a; $all = @(Get-ChildItem -LiteralPath $p -ErrorAction SilentlyContinue)
      return ("{0} has {1} items, newest first: {2}" -f $p, $all.Count, (($all | Sort-Object LastWriteTime -Descending | Select-Object -First 20 | ForEach-Object { $_.Name }) -join '; '))
    }
    'create_folder' {
      $p = Resolve-Safe $a
      if (Test-Path -LiteralPath $p) { return "The folder $p already exists." }
      New-Item -ItemType Directory -Path $p | Out-Null; return "Created the folder $p."
    }
    'move' {
      $src = Find-Any $a; $dst = Find-Folder $b
      if ($src -eq $UserHome -or $Roots -contains $src) { throw 'For safety, Zoriva does not move your main folders.' }
      $to = Join-Path $dst (Split-Path $src -Leaf)
      if (Test-Path -LiteralPath $to) { throw "There is already something with that name in $dst, so nothing was moved." }
      if (-not (Confirm-Owner "Zoriva wants to move:`n$src`n`ninto:`n$dst`n`nAllow?")) { return 'You said No, so nothing was moved.' }
      Move-Item -LiteralPath $src -Destination $dst
      if (Test-Path -LiteralPath $to) { return "Moved it. It is now at $to." }
      throw 'The move did not finish.'
    }
    'open_url' {
      $u = $a.Trim(); if ($u -notmatch '^https?://') { $u = 'https://' + $u }
      if (-not [Uri]::IsWellFormedUriString($u, 'Absolute')) { throw 'That is not a web address.' }
      Start-Process $u; return "Opened $u in your browser."
    }
    'create_spreadsheet' {
      $name = ($a -replace '[\\/:*?"<>|]', '').Trim(); if (-not $name) { $name = 'ZORIVA sheet' }
      $name = [IO.Path]::GetFileNameWithoutExtension($name); $dir = $Known['documents']
      foreach ($x in 'xlsx', 'csv') { if (Test-Path -LiteralPath (Join-Path $dir "$name.$x")) { throw "$name.$x already exists in Documents. Choose another name." } }
      try {
        $xl = New-Object -ComObject Excel.Application; $path = Join-Path $dir "$name.xlsx"
        $wb = $xl.Workbooks.Add(); $wb.SaveAs($path); $wb.Close(); $xl.Quit(); [void][Runtime.InteropServices.Marshal]::ReleaseComObject($xl)
      } catch { $path = Join-Path $dir "$name.csv"; Set-Content -LiteralPath $path -Value '' -Encoding UTF8 }
      Invoke-Item -LiteralPath $path; return "Created and opened $path."
    }
    default { return (Run-More $c) }
  }
}

# ---------- more actions (test version) ----------
# Apps are asked to close politely, never forced, so unsaved work is safe. A screen picture is taken only after you press Yes.
Add-Type -AssemblyName System.Drawing
Add-Type -Namespace ZV -Name Win -MemberDefinition @'
[DllImport("user32.dll")] public static extern bool SetForegroundWindow(IntPtr h);
[DllImport("user32.dll")] public static extern bool ShowWindowAsync(IntPtr h, int c);
[DllImport("user32.dll")] public static extern bool IsIconic(IntPtr h);
[DllImport("user32.dll")] public static extern void keybd_event(byte k, byte s, uint f, UIntPtr e);
'@
$ProcNames = @{
  'google chrome' = 'chrome'; 'edge' = 'msedge'; 'microsoft edge' = 'msedge'; 'word' = 'winword'; 'powerpoint' = 'powerpnt'; 'paint' = 'mspaint'
  'calculator' = 'CalculatorApp'; 'file explorer' = 'explorer'; 'visual studio code' = 'code'; 'vs code' = 'code'; 'teams' = 'ms-teams'; 'whatsapp desktop' = 'whatsapp'
}
$Browsers = 'chrome', 'msedge', 'firefox', 'brave', 'opera'
function Get-Open { @(Get-Process | Where-Object { $_.MainWindowHandle -ne [IntPtr]::Zero -and $_.MainWindowTitle -and $_.Id -ne $PID -and $_.MainWindowTitle -ne 'ZORIVA AI' }) }
function Find-Open([string]$n) {
  $n = $n.Trim().ToLower(); if (-not $n) { throw 'No app name was given.' }
  $want = if ($ProcNames.ContainsKey($n)) { $ProcNames[$n] } else { $n -replace '\.exe$', '' }
  $all = Get-Open
  $hit = @($all | Where-Object { $_.ProcessName -eq $want })
  if (-not $hit.Count) { $hit = @($all | Where-Object { $_.ProcessName.ToLower().Contains($want.ToLower()) }) }
  if (-not $hit.Count) { $hit = @($all | Where-Object { $_.MainWindowTitle.ToLower().Contains($n) } | Select-Object -First 1) }
  if (-not $hit.Count) { throw "$n is not open." }
  return $hit
}
function Press-Key([int]$k, [int]$times = 1) { for ($i = 0; $i -lt $times; $i++) { [ZV.Win]::keybd_event([byte]$k, 0, 0, [UIntPtr]::Zero); [ZV.Win]::keybd_event([byte]$k, 0, 2, [UIntPtr]::Zero) } }
function Get-Status {
  $o = @()
  $bat = Get-CimInstance Win32_Battery -ErrorAction SilentlyContinue | Select-Object -First 1
  if ($bat) { $o += ('Battery {0}%{1}' -f $bat.EstimatedChargeRemaining, $(if ($bat.BatteryStatus -eq 1) { ', not charging' } else { ', plugged in' })) } else { $o += 'No battery (desktop PC)' }
  $os = Get-CimInstance Win32_OperatingSystem
  $o += ('Memory {0:N1} of {1:N1} GB in use' -f (($os.TotalVisibleMemorySize - $os.FreePhysicalMemory) / 1MB), ($os.TotalVisibleMemorySize / 1MB))
  foreach ($d in @(Get-CimInstance Win32_LogicalDisk -Filter 'DriveType=3')) { if ($d.Size) { $o += ('Drive {0} {1:N0} GB free of {2:N0} GB' -f $d.DeviceID, ($d.FreeSpace / 1GB), ($d.Size / 1GB)) } }
  $top = Get-Process | Group-Object ProcessName | ForEach-Object { [pscustomobject]@{ N = $_.Name; M = ($_.Group | Measure-Object WorkingSet64 -Sum).Sum } } | Sort-Object M -Descending | Select-Object -First 3
  $o += 'Using the most memory: ' + (($top | ForEach-Object { '{0} {1:N1} GB' -f $_.N, ($_.M / 1GB) }) -join ', ')
  return ($o -join '. ') + '.'
}
function Get-Shot {
  $b = [System.Windows.Forms.Screen]::PrimaryScreen.Bounds
  $full = New-Object System.Drawing.Bitmap $b.Width, $b.Height; $small = $null; $ms = New-Object IO.MemoryStream
  try {
    $g = [System.Drawing.Graphics]::FromImage($full); $g.CopyFromScreen($b.Location, [System.Drawing.Point]::Empty, $b.Size); $g.Dispose()
    $k = [Math]::Min(1.0, 1600 / [Math]::Max($b.Width, $b.Height))
    $small = New-Object System.Drawing.Bitmap $full, ([int]($b.Width * $k)), ([int]($b.Height * $k))
    $small.Save($ms, [System.Drawing.Imaging.ImageFormat]::Jpeg); return [Convert]::ToBase64String($ms.ToArray())
  } finally { $full.Dispose(); if ($small) { $small.Dispose() }; $ms.Dispose() }
}
$UndoFile = Join-Path (Join-Path $env:APPDATA 'ZORIVA') 'undo.json'
$Kinds = @{
  'Pictures' = '.jpg .jpeg .png .gif .webp .heic .bmp .tif .tiff .svg'; 'Documents' = '.pdf .doc .docx .txt .rtf .odt .md .epub'
  'Spreadsheets' = '.xls .xlsx .csv .ods'; 'Presentations' = '.ppt .pptx .key .odp'; 'Videos' = '.mp4 .mkv .mov .avi .webm .wmv'
  'Music' = '.mp3 .m4a .wav .flac .aac .ogg .wma'; 'Archives' = '.zip .rar .7z .tar .gz'; 'Installers' = '.exe .msi .msix'
}
function Get-Plan([string]$p) { # files directly in the folder only; unfinished downloads and unknown types stay
  foreach ($f in @(Get-ChildItem -LiteralPath $p -File -ErrorAction SilentlyContinue | Select-Object -First 1000)) {
    $e = $f.Extension.ToLower(); if (-not $e) { continue }
    foreach ($k in $Kinds.Keys) { if (($Kinds[$k] -split ' ') -contains $e) { [pscustomobject]@{ From = $f.FullName; Kind = $k }; break } }
  }
}
function Run-More($c) {
  $a = ([string]$c.a).Trim(); $b = [string]$c.b
  switch ([string]$c.action) {
    'close_app' {
      $hit = @(Find-Open $a); $n = $hit[0].ProcessName
      if ($n -eq 'explorer') { throw 'For safety, Zoriva does not close Windows File Explorer.' }
      if ($Browsers -contains $n -and -not (Confirm-Owner "Close $a and all its tabs?`n`nIf ZORIVA is open in it, ZORIVA closes too.")) { return 'You said No, so nothing was closed.' }
      $ids = @($hit | ForEach-Object { $_.Id }); $hosted = $n -eq 'ApplicationFrameHost'
      for ($i = 0; $i -lt $(if ($hosted) { 1 } else { 10 }); $i++) {
        $left = @(Get-Process -Id $ids -ErrorAction SilentlyContinue | Where-Object { $_.MainWindowHandle -ne [IntPtr]::Zero })
        if (-not $left.Count) { break }
        foreach ($p in $left) { [void]$p.CloseMainWindow() }
        Start-Sleep -Milliseconds 700
      }
      if ($hosted) { return "Asked $a to close." }
      $left = @(Get-Process -Id $ids -ErrorAction SilentlyContinue | Where-Object { $_.MainWindowHandle -ne [IntPtr]::Zero })
      if ($left.Count) { return "I asked $a to close, but it is still open. It may be waiting for you to save your work." }
      return "Closed $a."
    }
    'switch_app' {
      $p = @(Find-Open $a)[0]; $h = $p.MainWindowHandle
      if ([ZV.Win]::IsIconic($h)) { [void][ZV.Win]::ShowWindowAsync($h, 9) }
      Press-Key 0x12; $ok = [ZV.Win]::SetForegroundWindow($h)
      if (-not $ok) { throw "Windows did not let me bring $a to the front." }
      return "Switched to $($p.MainWindowTitle)."
    }
    'open_windows' {
      $w = @(Get-Open | Select-Object -First 15)
      if (-not $w.Count) { return 'No app windows are open.' }
      return 'Open now: ' + (($w | ForEach-Object { $_.MainWindowTitle }) -join '; ')
    }
    'play_music' {
      $f = Get-ChildItem -LiteralPath $Known['music'] -Recurse -File -ErrorAction SilentlyContinue | Where-Object { $_.Extension -match '^\.(mp3|m4a|wav|flac|wma|aac)$' -and (-not $a -or $_.BaseName.ToLower().Contains($a.ToLower())) } | Select-Object -First 1
      if (-not $f) { throw "I couldn't find '$a' in your Music folder." }
      Invoke-Item -LiteralPath $f.FullName; return "Playing $($f.BaseName)."
    }
    'play_youtube' {
      if (-not $a) { throw 'Tell me what to look for on YouTube.' }
      Start-Process ('https://www.youtube.com/results?search_query=' + [Uri]::EscapeDataString($a)); return "Opened YouTube results for $a. Choose the video to play it."
    }
    'media' {
      $keys = @{ 'play' = 0xB3; 'pause' = 0xB3; 'next' = 0xB0; 'previous' = 0xB1; 'stop' = 0xB2; 'volume up' = 0xAF; 'volume down' = 0xAE; 'mute' = 0xAD }
      $k = $a.ToLower(); if (-not $keys.ContainsKey($k)) { throw "I don't know the media control '$a'." }
      Press-Key $keys[$k] $(if ($k -like 'volume*') { 5 } else { 1 }); return "Pressed the $k control."
    }
    'pc_status' { return (Get-Status) }
    'organise_folder' {
      $p = Find-Folder $(if ($a) { $a } else { 'Downloads' })
      if ($p -eq $UserHome) { throw 'Choose one folder, such as Downloads.' }
      $plan = @(Get-Plan $p)
      if (-not $plan.Count) { return "There is nothing to tidy in $p." }
      $sum = ($plan | Group-Object Kind | Sort-Object Count -Descending | ForEach-Object { "$($_.Count) to $($_.Name)" }) -join "`n"
      if (-not (Confirm-Owner "Zoriva wants to tidy:`n$p`n`n$sum`n`nFiles move into folders inside it. Nothing is deleted, and you can say `"undo that`". Allow?")) { return 'You said No, so nothing was moved.' }
      $done = New-Object System.Collections.ArrayList; $skip = 0
      foreach ($x in $plan) {
        $dir = Join-Path $p $x.Kind; $to = Join-Path $dir (Split-Path $x.From -Leaf)
        try {
          if (-not (Test-Path -LiteralPath $dir)) { New-Item -ItemType Directory -Path $dir | Out-Null }
          if (Test-Path -LiteralPath $to) { $skip++; continue }
          Move-Item -LiteralPath $x.From -Destination $to; [void]$done.Add(@{ from = $x.From; to = $to })
        } catch { $skip++ }
      }
      ConvertTo-Json -InputObject @($done) -Depth 3 | Set-Content -LiteralPath $UndoFile -Encoding UTF8
      return "Tidied $($done.Count) files in $p." + $(if ($skip) { " $skip stayed where they were because they are in use or the name is already taken." } else { '' }) + ' Say undo that to put them back.'
    }
    'undo_organise' {
      if (-not (Test-Path -LiteralPath $UndoFile)) { return 'There is nothing to undo.' }
      $l = @(Get-Content -LiteralPath $UndoFile -Raw -Encoding UTF8 | ConvertFrom-Json | ForEach-Object { $_ }); $n = 0; $bad = 0
      foreach ($x in $l) {
        if ((Inside $x.from) -and (Inside $x.to) -and (Test-Path -LiteralPath $x.to) -and -not (Test-Path -LiteralPath $x.from)) { try { Move-Item -LiteralPath $x.to -Destination $x.from; $n++ } catch { $bad++ } } else { $bad++ }
      }
      Remove-Item -LiteralPath $UndoFile
      return "Put $n files back." + $(if ($bad) { " $bad had been changed or moved since, so I left them." } else { '' })
    }
    'rename' {
      $src = Find-Any $a; $new = ([string]$b -replace '[\\/:*?"<>|]', '').Trim()
      if (-not $new -or $new -match '^\.+$') { throw 'Tell me the new name.' }
      if ($src -eq $UserHome -or $Roots -contains $src) { throw 'For safety, Zoriva does not rename your main folders.' }
      if (-not [IO.Path]::GetExtension($new) -and (Test-Path -LiteralPath $src -PathType Leaf)) { $new += [IO.Path]::GetExtension($src) } # keep the file type
      $to = Join-Path (Split-Path $src -Parent) $new
      if (Test-Path -LiteralPath $to) { throw "Something called $new is already there, so nothing was renamed." }
      if (-not (Confirm-Owner "Zoriva wants to rename:`n$src`n`nto:`n$new`n`nAllow?")) { return 'You said No, so nothing was renamed.' }
      Rename-Item -LiteralPath $src -NewName $new
      if (Test-Path -LiteralPath $to) { return "Renamed it. It is now $to." }
      throw 'The rename did not finish.'
    }
    'copy' {
      $src = Find-Any $a; $dst = Find-Folder $b; $to = Join-Path $dst (Split-Path $src -Leaf)
      if (Test-Path -LiteralPath $to) { throw "There is already something with that name in $dst, so nothing was copied." }
      Copy-Item -LiteralPath $src -Destination $to -Recurse
      if (Test-Path -LiteralPath $to) { return "Copied it. The copy is at $to." }
      throw 'The copy did not finish.'
    }
    'create_document' {
      $name = ($a -replace '[\\/:*?"<>|]', '').Trim(); if (-not $name) { $name = 'ZORIVA document' }
      $name = [IO.Path]::GetFileNameWithoutExtension($name); $path = Join-Path $Known['documents'] "$name.docx"
      if (Test-Path -LiteralPath $path) { throw "$name.docx already exists in Documents. Choose another name." }
      Add-Type -AssemblyName System.IO.Compression, System.IO.Compression.FileSystem
      $esc = { param($t) [Security.SecurityElement]::Escape($t) }
      $paras = (@(([string]$b -replace "`r", '') -split "`n") | ForEach-Object { '<w:p><w:r><w:t xml:space="preserve">' + (& $esc $_) + '</w:t></w:r></w:p>' }) -join ''
      $parts = [ordered]@{
        '[Content_Types].xml' = '<?xml version="1.0" encoding="UTF-8" standalone="yes"?><Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types"><Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/><Default Extension="xml" ContentType="application/xml"/><Override PartName="/word/document.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/></Types>'
        '_rels/.rels' = '<?xml version="1.0" encoding="UTF-8" standalone="yes"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="word/document.xml"/></Relationships>'
        'word/document.xml' = '<?xml version="1.0" encoding="UTF-8" standalone="yes"?><w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"><w:body>' + $paras + '<w:sectPr/></w:body></w:document>'
      }
      $zip = [IO.Compression.ZipFile]::Open($path, 'Create')
      try { foreach ($k in $parts.Keys) { $w = New-Object IO.StreamWriter(($zip.CreateEntry($k)).Open(), (New-Object Text.UTF8Encoding($false))); $w.Write($parts[$k]); $w.Dispose() } } finally { $zip.Dispose() }
      Invoke-Item -LiteralPath $path; return "Created and opened $path."
    }
    'search_web' {
      if (-not $a.Trim()) { throw 'Tell me what to search for.' }
      $u = 'https://www.google.com/search?q=' + [Uri]::EscapeDataString($a.Trim()); Start-Process $u
      return "Opened a Google search for $a in your browser."
    }
    'look_screen' {
      if (-not (Confirm-Owner "Zoriva wants to look at your screen once:`n$a`n`nOne picture of everything visible is sent to the AI service for this answer. ZORIVA does not save it. Allow?")) { return 'You said No, so no picture was taken.' }
      Start-Sleep -Milliseconds 400
      return [string](Post-Json "$Api/pc/look" @{ image = (Get-Shot); question = $a } $Headers).reply
    }
    default { throw "Zoriva asked for '$($c.action)', which this helper does not do." }
  }
}
$script:DueAt = Get-Date
$Bell = New-Object System.Windows.Forms.NotifyIcon
$Bell.Icon = [System.Drawing.SystemIcons]::Information; $Bell.Text = 'ZORIVA AI'; $Bell.Visible = $true
function Show-Due {
  if ((Get-Date) -lt $script:DueAt) { return }
  $script:DueAt = (Get-Date).AddSeconds(30)
  try { foreach ($t in @((Post-Json "$Api/pc/due" @{ v = 2 } $Headers).due)) { if ($t) { Say "Reminder: $t"; $Bell.ShowBalloonTip(15000, 'ZORIVA reminder', [string]$t, 'Info'); [System.Media.SystemSounds]::Exclamation.Play() } } } catch {}
}

# ---------- wait for Zoriva's requests ----------
Say 'PC control is on.'
# ---------- Awareness (off until switched on in the ZORIVA icon's menu): only the title of the window in front ----------
Add-Type -Namespace ZV -Name Fg -MemberDefinition @'
[DllImport("user32.dll")] public static extern IntPtr GetForegroundWindow();
[DllImport("user32.dll")] public static extern uint GetWindowThreadProcessId(IntPtr h, out uint pid);
'@
$AwareFile = Join-Path (Join-Path $env:APPDATA 'ZORIVA') 'awareness.json'
$Private = 'inprivate|incognito|private browsing|1password|bitwarden|keepass|lastpass|dashlane|nordpass|password|zoriva'
function Get-Active {
  $h = [ZV.Fg]::GetForegroundWindow(); if ($h -eq [IntPtr]::Zero) { return '' }
  $procId = [uint32]0; [void][ZV.Fg]::GetWindowThreadProcessId($h, [ref]$procId)
  $p = Get-Process -Id $procId -ErrorAction SilentlyContinue; if (-not $p -or -not $p.MainWindowTitle) { return '' }
  $t = "$($p.ProcessName): $($p.MainWindowTitle)"
  if ($t -match $Private) { return '' } # private browsing, password managers and ZORIVA itself are never shared
  return $t.Substring(0, [Math]::Min(150, $t.Length))
}
function Aware-Headers {
  try { if ((Test-Path -LiteralPath $AwareFile) -and (Get-Content -LiteralPath $AwareFile -Raw | ConvertFrom-Json).on) { $w = Get-Active; if ($w) { $h = $Headers.Clone(); $h['X-ZV-Window'] = [Convert]::ToBase64String([Text.Encoding]::UTF8.GetBytes($w)); return $h } } } catch {}
  return $Headers
}
while ($true) {
  if ($ParentId -and -not (Get-Process -Id $ParentId -ErrorAction SilentlyContinue)) { $Bell.Dispose(); exit 0 } # the app was closed
  Show-Due
  try {
    $c = Invoke-RestMethod -Uri "$Api/pc/next" -Headers (Aware-Headers) -TimeoutSec 30
    if ($c -and $c.id) {
      Say ("Asked: {0}" -f $c.action)
      $ok = $true
      try { $msg = [string](Run-Command $c) } catch { $ok = $false; $msg = $_.Exception.Message }
      try { Post-Json "$Api/pc/result" @{ id = $c.id; ok = $ok; msg = $msg } $Headers | Out-Null } catch { Say ('Could not report the result: ' + $_.Exception.Message) }
      continue
    }
  } catch {
    $code = 0; try { $code = [int]$_.Exception.Response.StatusCode } catch {}
    if ($code -eq 401) { Remove-Item -LiteralPath $CfgFile -ErrorAction SilentlyContinue; $Bell.Dispose(); exit 41 }
    Say ('Waiting for the internet. ' + $_.Exception.Message); Start-Sleep -Seconds 5
  }
  Start-Sleep -Seconds 2
}
