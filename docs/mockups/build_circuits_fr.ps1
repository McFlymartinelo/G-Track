# Génère circuits_fr.js : tracés réels de circuits français (club) depuis
# Your Data Driven (https://www.yourdatadriven.com/track-maps/), lui-même issu d'OSM.
# Merci de citer Your Data Driven et de lier l'article original lors d'une réutilisation.
$ErrorActionPreference = "Stop"
$inv = [System.Globalization.CultureInfo]::InvariantCulture

$listUrl = "https://www.yourdatadriven.com/api/track-maps.json"
$list = (Invoke-WebRequest -Uri $listUrl -UseBasicParsing).Content | ConvertFrom-Json

# Noms exacts tels que dans le catalogue (voir track-maps.json)
$wanted = @(
  "Bugatti Circuit",
  "Dijon-Prenois",
  "Circuit de Clastres",
  "Circuit du Mas du Clos",
  ("L" + [char]0x00E9 + "denon Full Circuit"),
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

$W = 380.0; $H = 240.0; $PAD = 22.0
$lines = @()

foreach ($name in $wanted) {
  $tm = $list.trackMaps | Where-Object { $_.name -eq $name } | Select-Object -First 1
  if (-not $tm) { Write-Warning "Introuvable : $name"; continue }

  $svg = (Invoke-WebRequest -Uri $tm.mapImage -UseBasicParsing).Content
  # Le tracé centerline est le plus long chemin M/L/Z du SVG
  $matches2 = [regex]::Matches($svg, '<path[^>]*\sd="([^"]+)"') |
    Sort-Object { $_.Groups[1].Value.Length } -Descending
  if ($matches2.Count -eq 0) { Write-Warning "Aucun tracé : $name"; continue }
  $d0 = $matches2[0].Groups[1].Value

  # Coordonnées (paires x,y) — format M/L uniquement
  $nums = @([regex]::Matches($d0, '-?\d+(?:\.\d+)?') | ForEach-Object {
    [double]::Parse($_.Value, $inv)
  })
  $xs0 = @(); $ys0 = @()
  for ($i = 0; $i -lt $nums.Count - 1; $i += 2) { $xs0 += $nums[$i]; $ys0 += $nums[$i + 1] }
  if ($xs0.Count -lt 10) { Write-Warning "Tracé invalide : $name"; continue }

  # Décimation simple (les centre-lines OSM ont des milliers de points) :
  # on ne garde un point que s'il est à > 0.8 unité SVG du dernier gardé.
  $xs = @($xs0[0]); $ys = @($ys0[0])
  for ($i = 1; $i -lt $xs0.Count - 1; $i++) {
    $dx = $xs0[$i] - $xs[-1]; $dy = $ys0[$i] - $ys[-1]
    if (($dx * $dx + $dy * $dy) -gt 0.64) { $xs += $xs0[$i]; $ys += $ys0[$i] }
  }
  $xs += $xs0[-1]; $ys += $ys0[-1]

  $minX = ($xs | Measure-Object -Minimum).Minimum; $maxX = ($xs | Measure-Object -Maximum).Maximum
  $minY = ($ys | Measure-Object -Minimum).Minimum; $maxY = ($ys | Measure-Object -Maximum).Maximum
  $s = [math]::Min(($W - 2 * $PAD) / ($maxX - $minX), ($H - 2 * $PAD) / ($maxY - $minY))
  $cx = ($minX + $maxX) / 2.0; $cy = ($minY + $maxY) / 2.0

  $pts = for ($i = 0; $i -lt $xs.Count; $i++) {
    $x = $W / 2 + ($xs[$i] - $cx) * $s
    $y = $H / 2 + ($ys[$i] - $cy) * $s   # SVG : y croît vers le bas
    $x.ToString("F1", $inv) + " " + $y.ToString("F1", $inv)
  }
  $d = "M" + ($pts -join "L") + "Z"
  $km = ([double]$tm.lengthM / 1000.0).ToString("F2", $inv)
  $escaped = $name -replace "'", "\'"
  $lines += "  ['$escaped', $km, '$d'],"
}

$out = "// Traces Your Data Driven / OpenStreetMap (ODbL) - https://www.yourdatadriven.com/track-maps/`nconst CIRCUITS_FR = [`n" + ($lines -join "`n") + "`n];`n"
$path = Join-Path $PSScriptRoot "circuits_fr.js"
Set-Content -Path $path -Value $out -Encoding UTF8
Write-Host "Generated $path ($($lines.Count) circuits)"
