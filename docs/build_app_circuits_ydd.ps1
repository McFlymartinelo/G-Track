# Complète app/src/main/assets/circuits.json avec les circuits français absents de tachwire.
# Méthode : tracé SVG Your Data Driven (OSM) + centre géographique Nominatim + longueur connue
#           => centre-line géoréférencée [lat, lon] utilisable pour le chrono.
# À lancer APRÈS build_app_circuits.ps1.
$ErrorActionPreference = "Stop"
$inv = [System.Globalization.CultureInfo]::InvariantCulture
$ua = @{ "User-Agent" = "G-Track/1.0 (circuit catalog builder)" }

$list = (Invoke-WebRequest -Uri "https://www.yourdatadriven.com/api/track-maps.json" -Headers $ua -UseBasicParsing).Content | ConvertFrom-Json
$asset = Join-Path (Split-Path $PSScriptRoot -Parent) "app\src\main\assets\circuits.json"
$root = Get-Content $asset -Raw -Encoding UTF8 | ConvertFrom-Json
$circuits = @($root.circuits)

$wanted = @(
  "Dijon-Prenois",
  "Circuit de Clastres",
  "Circuit du Mas du Clos",
  "Charade",
  "Circuit du Val de Vienne Main",
  "Circuit d'Albi",
  "Croix-en-Ternois",
  "Nevers Magny-Cours Grand Prix",
  "Circuit des 24 Heures du Mans",
  "Circuit Pau-Arnos",
  "Circuit de Chambley",
  "Ecuyers",
  "Circuit Carole"
)

$added = 0
foreach ($name in $wanted) {
  $tm = $list.trackMaps | Where-Object { $_.name -eq $name } | Select-Object -First 1
  if (-not $tm) { Write-Warning "Introuvable dans YDD : $name"; continue }

  $svg = (Invoke-WebRequest -Uri $tm.mapImage -Headers $ua -UseBasicParsing).Content
  $m = [regex]::Matches($svg, '<path[^>]*\sd="([^"]+)"') | Sort-Object { $_.Groups[1].Value.Length } -Descending | Select-Object -First 1
  if (-not $m) { Write-Warning "Pas de tracé : $name"; continue }
  $d0 = $m.Groups[1].Value
  $nums = @([regex]::Matches($d0, '-?\d+(?:\.\d+)?') | ForEach-Object { [double]::Parse($_.Value, $inv) })
  $xs0 = @(); $ys0 = @()
  for ($i = 0; $i -lt $nums.Count - 1; $i += 2) { $xs0 += $nums[$i]; $ys0 += $nums[$i + 1] }
  if ($xs0.Count -lt 10) { Write-Warning "Tracé invalide : $name"; continue }

  # Longueur du tracé en unités SVG -> mètres par unité
  $svgLen = 0.0
  for ($i = 1; $i -lt $xs0.Count; $i++) {
    $dx = $xs0[$i] - $xs0[$i - 1]; $dy = $ys0[$i] - $ys0[$i - 1]
    $svgLen += [math]::Sqrt($dx * $dx + $dy * $dy)
  }
  if ($svgLen -le 0) { continue }
  $mPerUnit = [double]$tm.lengthM / $svgLen

  # Décimation (0.8 unité SVG)
  $xs = @($xs0[0]); $ys = @($ys0[0])
  for ($i = 1; $i -lt $xs0.Count - 1; $i++) {
    $dx = $xs0[$i] - $xs[-1]; $dy = $ys0[$i] - $ys[-1]
    if (($dx * $dx + $dy * $dy) -gt 0.64) { $xs += $xs0[$i]; $ys += $ys0[$i] }
  }
  $xs += $xs0[-1]; $ys += $ys0[-1]
  $cxSvg = ($xs | Measure-Object -Average).Average
  $cySvg = ($ys | Measure-Object -Average).Average

  # Centre géographique (Nominatim)
  $q = [uri]::EscapeDataString($tm.venue + " France")
  $nr = Invoke-WebRequest -Uri ("https://nominatim.openstreetmap.org/search?q=" + $q + "&format=jsonv2&limit=1") -Headers $ua -UseBasicParsing
  $hits = $nr.Content | ConvertFrom-Json
  if ($hits.Count -eq 0) { Write-Warning "Centre introuvable : $name"; continue }
  $lat0 = [double]$hits[0].lat; $lon0 = [double]$hits[0].lon
  $mLatPerDeg = 111320.0
  $mLonPerDeg = 111320.0 * [math]::Cos($lat0 * [math]::PI / 180.0)

  $pts = @()
  for ($i = 0; $i -lt $xs.Count; $i++) {
    $dxM = ($xs[$i] - $cxSvg) * $mPerUnit
    $dyM = -($ys[$i] - $cySvg) * $mPerUnit  # SVG y croît vers le bas
    $lat = $lat0 + $dyM / $mLatPerDeg
    $lon = $lon0 + $dxM / $mLonPerDeg
    $pts += ,@([math]::Round($lat, 6), [math]::Round($lon, 6))
  }

  $circuits += [ordered]@{
    id      = "fr-ydd-" + $tm.slug
    name    = [string]$tm.name
    venue   = [string]$tm.venue
    region  = "France"
    lengthM = [double]$tm.lengthM
    outline = $pts
    approx  = $true
  }
  $added++
  Write-Host "Ajouté : $name"
}

$root.circuits = $circuits
$json = $root | ConvertTo-Json -Depth 12 -Compress
Set-Content -Path $asset -Value $json -Encoding UTF8
Write-Host "circuits.json mis à jour : $($circuits.Count) circuits au total (+$added)"
