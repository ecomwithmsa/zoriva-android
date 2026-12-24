# ZORIVA lock: asks Windows Hello (face, fingerprint or PIN) before ZORIVA opens. Windows does the check; ZORIVA never sees your face.
$ErrorActionPreference = 'Stop'
try {
  Add-Type -AssemblyName System.Runtime.WindowsRuntime
  $asTask = [System.WindowsRuntimeSystemExtensions].GetMethods() | Where-Object { $_.Name -eq 'AsTask' -and $_.GetParameters().Count -eq 1 -and $_.GetParameters()[0].ParameterType.Name -eq 'IAsyncOperation`1' } | Select-Object -First 1
  function Await($op, [Type]$t) { $task = $asTask.MakeGenericMethod($t).Invoke($null, @($op)); [void]$task.Wait(-1); return $task.Result }
  $V = [Windows.Security.Credentials.UI.UserConsentVerifier, Windows.Security.Credentials.UI, ContentType = WindowsRuntime]
  $avail = Await ($V::CheckAvailabilityAsync()) ([Windows.Security.Credentials.UI.UserConsentVerifierAvailability, Windows.Security.Credentials.UI, ContentType = WindowsRuntime])
  if ([string]$avail -ne 'Available') { "NOHELLO $avail"; exit 2 }
  $r = Await ($V::RequestVerificationAsync('Unlock ZORIVA AI')) ([Windows.Security.Credentials.UI.UserConsentVerificationResult, Windows.Security.Credentials.UI, ContentType = WindowsRuntime])
  if ([string]$r -eq 'Verified') { 'OK'; exit 0 }
  "NO $r"; exit 1
} catch { "NOHELLO $($_.Exception.Message)"; exit 2 }
