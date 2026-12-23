# Génère app/src/main/assets/circuits.json pour G-Track.
# Sources :
#  - France : https://tachwire.app/data/tracks/fr.json  (OSM, ODbL-1.0, lignes SF incluses)
#  - F1     : https://raw.githubusercontent.com/bacinger/f1-circuits/master/f1-circuits.geojson (OSM)
# Nécessite PowerShell 5+ et un accès réseau. Sortie compacte, coordonnées [lat, lon].
$ErrorActionPreference = "Stop"

$frUrl = "https://tachwire.app/data/tracks/fr.json"
$f1Url = "https://raw.githubusercontent.com/bacinger/f1-circuits/master/f1-circuits.geojson"
$ua = @{ "User-Agent" = "G-Track/1.0 (circuit catalog builder)" }

$fr = (Invoke-WebRequest -Uri $frUrl -Headers $ua -UseBasicParsing).Content | ConvertFrom-Json
$f1 = (Invoke-WebRequest -Uri $f1Url -Headers $ua -UseBasicParsing).Content | ConvertFrom-Json

$circuits = @()

# --- France : un circuit = un layout tachwire (contient de vraies coordonnees + event. line SF)
foreach ($venue in $fr.venues) {
  foreach ($layout in $venue.layouts) {
    if (-not $layout.outline) { continue }
    $pts = @()
    foreach ($seg in $layout.outline) { foreach ($p in $seg) { $pts += ,@([double]$p[0], [double]$p[1]) } }
    if ($pts.Count -lt 10) { continue }
    $entry = [ordered]@{
      id       = "fr-" + $venue.id + "-" + $layout.id
      name     = [string]$layout.name
      venue    = [string]$venue.name
      region   = "France"
      lengthM  = if ($null -ne $layout.lengthM) { [double]$layout.lengthM } else { $null }
      outline  = $pts
    }
    if ($layout.line) {
      $entry.line = [ordered]@{
        lat = [double]$layout.line.lat
        lon = [double]$layout.line.lon
        headingDeg = if ($null -ne $layout.line.headingDeg) { [double]$layout.line.headingDeg } else { $null }
        verified = [bool]$layout.line.verified
      }
    }
    $circuits += $entry
  }
}

# --- F1 : GeoJSON [lon, lat] -> [lat, lon]
foreach ($f in $f1.features) {
  $c = $f.geometry.coordinates
  if (-not $c -or $c.Count -lt 10) { continue }
  $pts = @()
  foreach ($p in $c) { $pts += ,@([double]$p[1], [double]$p[0]) }
  $props = $f.properties
  $nm = if ($props.Name) { [string]$props.Name } else { [string]$props.name }
  $loc = if ($props.Location) { [string]$props.Location } else { [string]$props.name }
  $len = if ($null -ne $props.length) { [double]$props.length } else { $null }
  $circuits += [ordered]@{
    id      = "intl-" + [string]$props.id
    name    = $nm
    venue   = $loc
    region  = "International"
    lengthM = $len
    outline = $pts
  }
}

$root = [ordered]@{
  schema = 1
  attribution = "Contains information from OpenStreetMap, (c) OpenStreetMap contributors, ODbL-1.0"
  sources = @("https://tachwire.app/data/tracks/fr.json", "https://github.com/bacinger/f1-circuits")
  circuits = $circuits
}
$json = $root | ConvertTo-Json -Depth 12 -Compress
$path = Join-Path (Split-Path $PSScriptRoot -Parent) "app\src\main\assets\circuits.json"
if (-not (Test-Path (Split-Path $path -Parent))) { New-Item -ItemType Directory -Path (Split-Path $path -Parent) -Force | Out-Null }
Set-Content -Path $path -Value $json -Encoding UTF8
Write-Host "Generated $path ($($circuits.Count) layouts, $($json.Length) chars)"
