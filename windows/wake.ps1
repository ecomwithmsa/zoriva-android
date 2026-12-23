# Listens for "Hey Zoriva" with the speech recognition built into Windows. The sound is checked on this PC and goes nowhere.
param([int]$ParentId = 0)
$ErrorActionPreference = 'Stop'
try {
  Add-Type -AssemblyName System.Speech
  $info = [System.Speech.Recognition.SpeechRecognitionEngine]::InstalledRecognizers() | Where-Object { $_.Culture.Name -like 'en-*' } | Select-Object -First 1
  if (-not $info) { [Console]::Out.WriteLine('NOSPEECH'); exit 42 }
  $e = New-Object System.Speech.Recognition.SpeechRecognitionEngine $info
  $say = New-Object System.Speech.Recognition.Choices
  $say.Add([string[]]@('hey zoriva', 'hey zo reeva', 'hello zoriva', 'okay zoriva'))
  $g = New-Object System.Speech.Recognition.GrammarBuilder; $g.Culture = $info.Culture; $g.Append($say)
  $e.LoadGrammar((New-Object System.Speech.Recognition.Grammar $g))
  $other = New-Object System.Speech.Recognition.DictationGrammar; $other.Name = 'other'; $other.Weight = 0.4; $e.LoadGrammar($other) # ordinary talk lands here instead of waking her
  $e.SetInputToDefaultAudioDevice()
} catch { [Console]::Out.WriteLine('NOMIC'); exit 43 }
[Console]::Out.WriteLine('READY')
while ($true) {
  if ($ParentId -and -not (Get-Process -Id $ParentId -ErrorAction SilentlyContinue)) { exit 0 }
  $r = $e.Recognize([TimeSpan]::FromSeconds(5))
  if ($r -and $r.Grammar.Name -ne 'other' -and $r.Confidence -ge 0.6) { [Console]::Out.WriteLine('WAKE'); exit 0 } # the app takes the microphone now and starts this again later
}
