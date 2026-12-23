# Génère circuits.js (tracés réels) depuis le jeu GeoJSON public bacinger/f1-circuits.
# Source : https://github.com/bacinger/f1-circuits  (licence du dépôt)
$ErrorActionPreference = "Stop"
$inv = [System.Globalization.CultureInfo]::InvariantCulture

$url = "https://raw.githubusercontent.com/bacinger/f1-circuits/master/f1-circuits.geojson"
$data = (Invoke-WebRequest -Uri $url -UseBasicParsing).Content | ConvertFrom-Json

$nurburgring = "N" + [char]0x00FC + "rburgring"  # évite les soucis d'encodage PS 5
$wanted = @(
  "Red Bull Ring",
  "Circuit de Spa-Francorchamps",
  "Circuit Paul Ricard",
  $nurburgring,
  "Silverstone Circuit",
  "Autodromo Nazionale Monza",
  "Suzuka International Racing Course"
)

$W = 380.0; $H = 240.0; $PAD = 22.0
$lines = @()

foreach ($name in $wanted) {
  $f = $data.features | Where-Object {
    ($_.properties.Name -eq $name) -or ($_.properties.name -eq $name)
  } | Select-Object -First 1
  if (-not $f) { continue }

  $c = $f.geometry.coordinates
  $lons = @($c | ForEach-Object { [double]$_[0] })
  $lats = @($c | ForEach-Object { [double]$_[1] })
  $minLon = ($lons | Measure-Object -Minimum).Minimum
  $maxLon = ($lons | Measure-Object -Maximum).Maximum
  $minLat = ($lats | Measure-Object -Minimum).Minimum
  $maxLat = ($lats | Measure-Object -Maximum).Maximum

  $cosLat = [math]::Cos((($minLat + $maxLat) / 2.0) * [math]::PI / 180.0)
  $spanX = ($maxLon - $minLon) * $cosLat
  $spanY = ($maxLat - $minLat)
  $s = [math]::Min(($W - 2 * $PAD) / $spanX, ($H - 2 * $PAD) / $spanY)
  $cx = ($minLon + $maxLon) / 2.0
  $cy = ($minLat + $maxLat) / 2.0

  $pts = foreach ($p in $c) {
    $x = $W / 2 + ([double]$p[0] - $cx) * $cosLat * $s
    $y = $H / 2 - ([double]$p[1] - $cy) * $s
    $x.ToString("F1", $inv) + " " + $y.ToString("F1", $inv)
  }
  $d = "M" + ($pts -join "L") + "Z"
  $km = ([double]$f.properties.length / 1000.0).ToString("F1", $inv)
  $escaped = $name -replace "'", "\'"
  $lines += "  ['$escaped', $km, '$d'],"
}

$out = "const CIRCUITS = [`n" + ($lines -join "`n") + "`n];`n"
$path = Join-Path $PSScriptRoot "circuits.js"
Set-Content -Path $path -Value $out -Encoding UTF8
Write-Host "Generated $path ($($lines.Count) circuits)"
