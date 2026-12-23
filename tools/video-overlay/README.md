# G-Track Overlay

Outil desktop/scripting pour **incruster la télémétrie G-Track dans une vidéo
embarquée** : vitesse, régime, rapport, températures, chrono, secteurs, delta et
mini-tracé circuit. Il lit les logs `gtrack_*.jsonl` produits par l'application
Android (RaceBox + OBD Alpine/Renault Sport), avec repli CSV DashWare/RaceBox.

Le rendu de prévisualisation et le rendu final utilisent **le même moteur
Pillow** : ce que l'on voit dans l'interface est exactement ce qui est encodé.

![Exemple d'overlay](docs/demo.jpg)

*Exemple généré par `python -m gtrack_overlay demo` (session et vidéo
synthétiques, preset par défaut).*

---

## 1. Stack recommandée (et pourquoi)

| Brique | Choix | Rôle |
|---|---|---|
| Langage | **Python 3.10+** | scriptable, lisible, zéro compilation |
| Dessin overlay | **Pillow** | texte, jauges, panneaux, carte ; très stable, installation immédiate |
| Calcul / interpolation | **NumPy** | `interp`, profils de distance, tableaux GNSS |
| Décodage / encodage / compositing | **FFmpeg** (CLI) | lit MP4/MOV, applique l'overlay, encode en H.264 avec accélération GPU |
| Prévisualisation | **HTTP local + navigateur** | `<video>` + PNG transparent superposé ; pas d'Electron, pas de Qt |
| Config | **JSON** (YAML accepté) | lisible, éditable à la main, versionnable |

Pourquoi pas les alternatives :

- **After Effects / Premiere / Resolve** : puissants mais lourds, pas scriptables
  simplement pour un preset maison, et l'import des logs demande un plugin.
- **Electron / Tauri** : l'interface web est agréable, mais embarquer tout un
  runtime pour superposer une image n'apporte rien ici. Un petit serveur HTTP
  local suffit, et le rendu reste côté Python.
- **OpenCV `VideoWriter`** : simple, mais moins bon contrôle du codec, de
  l'audio et de l'accélération matérielle que FFmpeg.
- **Composition via filtre `drawtext` FFmpeg seul** : pénible dès qu'on veut des
  jauges, une carte et des seuils dynamiques ; Pillow reste plus lisible.
- **Skia / Cairo** : plus rapide sur des scènes très chargées, mais installation
  plus fragile (surtout Windows). Pillow tient 94 fps en 1080p sur la scène par
  défaut, largement suffisant.

Le pipeline est volontairement **découplé** :

```
JSONL/CSV ──► TelemetrySession ──► Timeline ──► FrameData ──► Renderer (Pillow)
                                     │                            │
vidéo ──► ffprobe ───────────────────┘                            ▼
                                                     pipe RGBA ──► FFmpeg
                                                                  (overlay + H.264)
```

---

## 2. Installation

Prérequis : **Python 3.10+** et **FFmpeg** dans le `PATH`.

```powershell
# Windows
winget install Gyan.FFmpeg
cd tools/video-overlay
python -m pip install -r requirements.txt
```

```bash
# macOS / Linux
brew install ffmpeg          # ou apt install ffmpeg
cd tools/video-overlay
python3 -m pip install -r requirements.txt
```

Vérification :

```bash
python -m gtrack_overlay --version
ffmpeg -version
```

Le paquet peut aussi être installé en mode éditable :

```bash
python -m pip install -e .
gtrack-overlay --help
```

---

## 3. Démarrage rapide (démo autonome)

Génère une session synthétique (3 tours sur Croix-en-Ternois), une vidéo 720p
avec timecode et flash « clap » à 5 s, puis un preset synchronisé :

```bash
python -m gtrack_overlay demo --out demo_out --duration 150
```

Puis :

```bash
# Résumé du log + contrôle de synchro
python -m gtrack_overlay info -t demo_out/gtrack_demo.jsonl -v demo_out/gtrack_demo.mp4

# Une image avec overlay
python -m gtrack_overlay still -t demo_out/gtrack_demo.jsonl -v demo_out/gtrack_demo.mp4 `
  -c demo_out/preset_demo.json --at 75 --out demo_out/still_75.png --debug

# Un extrait rapide (moitié résolution, 12 s)
python -m gtrack_overlay preview -t demo_out/gtrack_demo.jsonl -v demo_out/gtrack_demo.mp4 `
  -c demo_out/preset_demo.json --start 60 --duration 12 --out demo_out/preview.mp4

# Rendu final
python -m gtrack_overlay export -t demo_out/gtrack_demo.jsonl -v demo_out/gtrack_demo.mp4 `
  -c demo_out/preset_demo.json --out demo_out/final.mp4
```

Sous PowerShell, remplacer `` ` `` par une seule ligne ou utiliser `\` dans un
shell POSIX.

---

## 4. Utilisation sur une vraie session

Les fichiers sont dans `Documents/G-Track/` sur le téléphone :

- `gtrack_20261122_101500.jsonl` — source principale ;
- `gtrack_20261122_101500_summary.json` — résumé (facultatif) ;
- `gtrack_20261122_101500.csv` — repli DashWare.

```bash
# 1) Vérifier les marqueurs et l'alignement disponible
python -m gtrack_overlay markers -t session.jsonl

# 2) Trouver l'image du clap dans la vidéo (ouvrir la vidéo, noter le temps)
#    puis lancer le réglage visuel :
python -m gtrack_overlay ui -t session.jsonl -v camera.mp4 -c presets/circuit_day.json

# 3) Une fois la synchro validée, enregistrer le preset depuis l'UI,
#    puis faire le rendu final :
python -m gtrack_overlay export -t session.jsonl -v camera.mp4 -c mon_preset.json `
  --out sortie.mp4
```

### Workflow de synchronisation dans l'UI

1. Se placer sur l'image du clap (curseur, ou bouton « Aller au repère »).
2. Cliquer **« Repère = image courante »** : l'image vidéo est associée au
   marqueur `TOP_SYNCHRO` du log.
3. Vérifier le chrono / le régime au moment du clap.
4. Affiner avec **± 10 ms** ou **± 100 ms**.
5. Tester un virage connu : le régime et la vitesse doivent réagir au bon
   moment. Le delta et les secteurs se recalent automatiquement.
6. Pour une caméra qui dérive sur une longue session, ajouter un second repère
   (`sync.anchors`, voir § 6).

L'offset est **toujours ajouté côté télémétrie** :

- `offset = +0,10 s` → la télémétrie affichée est celle de `t + 0,10 s` ;
- cela revient à afficher les données 100 ms plus tard, donc à « avancer » la
  vidéo.

---

## 5. Synchronisation temporelle

### 5.1 Modèle

On cherche une fonction `f` qui associe à un temps vidéo `v` un temps
télémétrie `t` :

```
t = f(v) + offset
```

Trois modes, dans l'ordre de préférence :

**a) Marqueur `TOP_SYNCHRO` (recommandé)**

```
t(v) = t_marker + (v − v_marker) + offset
```

- `t_marker` : `elapsed_ms / 1000` du marqueur dans le JSONL ;
- `v_marker` : temps vidéo de l'image du clap, réglé dans l'UI ;
- l'horloge télémétrie est monotone (`elapsed_ms`) : insensible aux changements
  d'heure ou à une synchro NTP pendant la session.

**b) Repères multiples (dérive caméra)**

```json
"sync": {
  "mode": "anchors",
  "anchors": [
    [5.0, 5.0],
    [245.0, 245.4],
    [605.0, 605.9]
  ]
}
```

Chaque paire est `[temps_vidéo, temps_télémétrie]`. On interpole linéairement
entre les repères ; on extrapole au-delà avec une pente bornée à ±10 % pour
éviter qu'un mauvais repère ne casse tout le montage. **Entre deux repères, les
ancres sont honorées exactement.**

**c) Métadonnées vidéo**

Si la caméra est à l'heure, l'heure de création du fichier (`creation_time`,
UTC) et l'`epoch_ms` de début de session donnent un alignement approximatif.
Utile pour un premier dégrossi, rarement pour un montage final.

### 5.2 Interpolation des données

Deux fréquences coexistent : GNSS RaceBox ~25 Hz et OBD ~1–40 requêtes/s
(chaque champ n'est pas rafraîchi à la même cadence).

- **Champs numériques continus** (vitesse, rpm, températures, pressions…) :
  interpolation linéaire entre deux échantillons.
- **Champs d'état** (rapport, `gear_pre`, `sector_index`, `fix_ok`) : maintien
  de la dernière valeur (interpolation « step »).
- **Trou de données** : si l'écart entre deux échantillons dépasse
  `max_gap` (2,5 s par défaut), on maintient la dernière valeur au lieu de
  relier les points. Au-delà de `stale_after` (3 s), la valeur est marquée
  périmée (`frame.is_stale()`), et l'UI peut l'afficher différemment.
- **Avant le premier échantillon** : valeur absente (`—`), jamais
  d'extrapolation arrière.

La vitesse utilise par défaut le GNSS (plus fluide, 25 Hz) et bascule sur l'OBD
si le GNSS est périmé. Réglage : `data.speed_source` = `auto` | `gnss` | `obd`.

### 5.3 Chrono, secteurs, delta

Les événements `lap` du JSONL donnent `elapsed_ms` (fin de tour) et
`duration_ms`. On en déduit l'intervalle `[fin − durée, fin]` de chaque tour,
même pour les tours qui n'étaient pas encore terminés au moment du tournage.

- **Tour courant** : temps depuis le début de l'intervalle courant ; après le
  dernier tour, on prolonge le tour suivant.
- **Meilleur tour** : meilleur tour éligible **déjà terminé** à l'instant `t`
  (`valid_for_best`, avec repli `durée ≥ 15 s`). Un tour en cours ne peut pas
  devenir « meilleur » avant la ligne.
- **Secteurs** : lus dans `sectors_ms` ou les événements `sector`, révélés au fur
  et à mesure de la progression dans le tour.
- **Delta** : calculé par **profil de distance** du meilleur tour :
  1. intégration de la vitesse GNSS pour obtenir la distance parcourue ;
  2. profil `(progression 0→1, temps)` du meilleur tour ;
  3. à l'instant courant, progression = distance parcourue / distance du
     meilleur tour ;
  4. `delta = temps courant − temps de référence à la même progression`.

Le delta est donc un vrai delta « à la position », pas un simple écart de
chrono. Limites : il faut du GNSS, et il devient moins fiable en cas de grosse
sortie de piste ou de tour de rentrée (le profil de distance n'est plus
comparable). Dans ce cas l'overlay affiche `—`.

---

## 6. Schéma de configuration

Le preset est un objet JSON fusionné avec les valeurs par défaut. Les listes
(`widgets`, `anchors`) sont **remplacées**, pas concaténées. YAML est accepté si
PyYAML est installé.

```jsonc
{
  "version": 1,
  "name": "Circuit day — défaut",

  "video": {
    "width": null,          // null = largeur source
    "height": null,         // null = hauteur source
    "fps": null,            // null = fps source
    "encoder": "auto",      // auto | libx264 | h264_nvenc | h264_qsv | h264_amf | h264_videotoolbox
    "quality": 20,          // CRF x264 / CQ nvenc / global_quality qsv
    "preset": "medium",
    "audio": "aac"          // aac | copy | none
  },

  "data": {
    "speed_source": "auto", // auto | gnss | obd
    "stale_after_s": 3.0
  },

  "sync": {
    "mode": "offset",       // marker | offset | metadata | anchors
                            // « offset » par défaut : le preset reste réutilisable.
                            // L'UI bascule en « marker » quand on pose le repère.
    "marker_label": "TOP_SYNCHRO",
    "video_marker_time": 0.0, // temps vidéo du clap, ex. 5.0
    "offset_s": 0.0,
    "anchors": []           // [[video_s, telemetry_s], ...] si mode=anchors
  },

  "units": {
    "speed": "kmh",         // kmh | mph
    "temp": "c"             // c | f
  },

  "theme": {
    "font": "bahnschrift",
    "mono": "consolas",
    "text": "#E8EEF5",
    "muted": "#7D8DA0",
    "accent": "#3DD6F5",
    "green": "#31D0AA",
    "amber": "#FFB020",
    "red": "#FF4136",
    "violet": "#A98BFF",
    "panel": "#070A0ED9",
    "panel_alt": "#0E1319E6",
    "line": "#26313D",
    "radius": 14,
    "shadow": true
  },

  "thresholds": {
    "oil_temp_c":        { "warn": 110, "alert": 115, "direction": "high" },
    "water_temp_c":      { "warn": 100, "alert": 105, "direction": "high" },
    "gearbox_oil_temp_c":{ "warn": 115, "alert": 125, "direction": "high" },
    "oil_pressure_bar":  { "warn": 2.0, "alert": 1.2, "direction": "low" }
  },

  "widgets": [
    { "id": "speed", "type": "speed", "anchor": "bottom-left", "pos": [0.045, 0.945],
      "scale": 1.0, "gauge": true, "max": 300, "unit": "auto", "label": "SPEED" },

    { "id": "rpm", "type": "rpm", "anchor": "bottom-center", "pos": [0.50, 0.955],
      "scale": 1.0, "max": 8000, "segments": 36, "show_gear": true },

    { "id": "lap", "type": "lap", "anchor": "top-left", "pos": [0.03, 0.04],
      "scale": 1.0, "show_best": true, "show_last": true,
      "show_delta": true, "show_sectors": true },

    { "id": "temps", "type": "values", "anchor": "top-right", "pos": [0.97, 0.04],
      "scale": 1.0, "title": "TEMPERATURES", "rows": [
        { "key": "oil_temp_c", "label": "OIL", "unit": "°C", "decimals": 0 },
        { "key": "water_temp_c", "label": "WATER", "unit": "°C", "decimals": 0 },
        { "key": "gearbox_oil_temp_c", "label": "GBOX", "unit": "°C", "decimals": 0 }
      ] },

    { "id": "map", "type": "map", "anchor": "bottom-right", "pos": [0.97, 0.955],
      "scale": 1.0, "size": 0.235, "title": "CIRCUIT", "trail": false }
  ]
}
```

### 6.1 Positionnement

Chaque widget possède :

- `anchor` : point de référence du widget (`top-left`, `top-center`,
  `top-right`, `left`, `center`, `right`, `bottom-left`, `bottom-center`,
  `bottom-right`) ;
- `pos` : coordonnées **normalisées** `[x, y]` dans l'image (0 → 1) du point
  d'ancrage ;
- `scale` : multiplicateur de taille (les tailles de base sont dessinées pour
  du 1080p, puis mises à l'échelle avec la hauteur de sortie) ;
- `clamp` (optionnel, `true` par défaut) : garde le widget dans l'image.

Exemple : `anchor = "bottom-left"`, `pos = [0.045, 0.945]` place le coin
inférieur gauche du widget à 4,5 % de la largeur et 94,5 % de la hauteur.
Dans l'UI, le bouton **Calques** permet de faire glisser les cadres à la souris :
les `pos` sont réécrits dans le preset.

### 6.2 Types de widgets

| `type` | Contenu | Options principales |
|---|---|---|
| `speed` | valeur + jauge circulaire (ou carte compacte) | `gauge`, `max`, `label`, `unit` |
| `rpm` | barre LED + valeur + rapport | `max`, `segments`, `show_gear` |
| `gear` | rapport seul en gros | — |
| `lap` | tour courant, meilleur, dernier, delta, secteurs | `show_best`, `show_last`, `show_delta`, `show_sectors` |
| `sectors` | S1/S2/S3 seuls | — |
| `values` | lignes libellé/valeur/unité avec seuils | `title`, `rows[]` (`key`, `label`, `unit`, `decimals`, `warn`, `alert`, `direction`), `width` |
| `map` | mini-tracé circuit + position | `size`, `title`, `trail` |
| `bars` | barres horizontales (papillon, frein, pression) | `title`, `rows[]` (`key`, `label`, `max`, `unit`, `color`) |
| `text` | texte fixe / métadonnées | `text`, `sub`, `size`, `color`, `panel` |
| `timecode` | timecode vidéo/télémétrie (contrôle) | — |

Les clés de `values` / `bars` sont les noms de canaux du JSONL :
`speed_kmh`, `rpm`, `gear`, `throttle_pct`, `brake_bar`, `oil_pressure_bar`,
`oil_temp_c`, `water_temp_c`, `gearbox_oil_temp_c`, `tire_p_*_bar`,
`tire_t_*_c`, `batt_v`, `fuel_l`, etc. Voir § 8.

Le widget `text` accepte les placeholders `{track}`, `{vehicle}` et `{session}`.

### 6.3 Seuils

Un seuil se résout dans cet ordre : **surcharge de la ligne** > **preset** >
**défaut** > **header JSONL**. Le header G-Track stocke généralement
`{"min": x, "max": y}` :

- pour les températures/pressions hautes, `max` devient l'alerte et
  `warn = max − 5` ;
- pour les grandeurs basses (`oil_pressure_bar`, `batt_v`…), `min` devient
  l'alerte basse ;
- une valeur fournie explicitement dans le preset n'est jamais écrasée.

Couleurs : `warn` → ambre, `alert` → rouge, sinon texte normal. Les valeurs
périmées sont signalées par un point ambre dans le widget `values`.

### 6.4 Unités

- `units.speed = "mph"` convertit la vitesse et la jauge (`max` inclus).
- `units.temp = "f"` convertit les lignes `values` dont l'unité contient `°C`.

---

## 7. Rendu vidéo

### 7.1 Pipeline

1. `ffprobe` lit largeur/hauteur/rotation/fps/durée/audio.
2. Pour chaque image de sortie, `Timeline.frame(video_t)` résout les valeurs.
3. `Renderer.render()` dessine l'overlay RGBA transparent.
4. Les octets RGBA sont écrits dans le `stdin` de FFmpeg.
5. FFmpeg décode la source, applique `overlay`, encode en H.264 et recopie/réencode
   l'audio.

Aucune séquence PNG intermédiaire n'est écrite sur disque : le pipe évite des
centaines de Go de fichiers temporaires.

### 7.2 Résolution, FPS, audio

- Par défaut : résolution et FPS de la source.
- Surcharge : `video.width`, `video.height`, `video.fps`, ou options CLI
  `--width/--height/--fps`.
- L'overlay est redessiné à la résolution de sortie ; la vidéo est mise à
  l'échelle par FFmpeg (`lanczos`).
- Audio : AAC 192 kb/s par défaut ; `"copy"` pour copier le flux source ;
  `"none"` pour supprimer.
- `-movflags +faststart` : fichier lisible en streaming.

### 7.3 Accélération matérielle

`encoder: "auto"` teste au démarrage `h264_nvenc`, `h264_qsv`, `h264_amf`,
`h264_videotoolbox`, puis retombe sur `libx264`. Le test est un mini-encodage
de 0,05 s : un encodeur présent dans FFmpeg mais sans GPU compatible est ignoré.

Ordres de grandeur sur la scène par défaut (5 widgets, carte, 1280×720) :

| Élément | Mesure |
|---|---|
| Rendu overlay 1080p | ~11 ms/image (≈ 94 fps max) |
| Rendu overlay 4K | ~27 ms/image (≈ 37 fps max) |
| Export 720p30 | ~2,3× temps réel (x264) / ~3× (AMF, machine de test) |
| Export 1080p60 | ~1× temps réel (AMF) |
| Export 640×360 (UI) | ~3× temps réel (AMF) |

Le goulot d'étranglement est le transfert RGBA + l'encodage, pas Pillow. Pour un
export 4K60, privilégier NVENC/QSV/AMF et un SSD rapide.

### 7.4 Rotation, HDR, 10 bits

- La rotation EXIF/`side_data` est détectée : la résolution de sortie est
  permutée si nécessaire, FFmpeg applique l'autorotation.
- HDR/10 bits : le pipeline force `yuv420p` (SDR 8 bits). Pour un montage HDR,
  il faudra ajouter un tonemap et un encodeur 10 bits ; ce n'est pas géré dans
  cette version.

---

## 8. Formats d'entrée

### JSONL G-Track (recommandé)

Une ligne = un événement. Champs utilisés :

```json
{"type":"gnss","elapsed_ms":48217,"epoch_ms":1763801234571,"lat":47.2,"lon":14.7,
 "speed_kmh":151.2,"heading_deg":82.4,"g_x":0.4,"g_y":0.1,"sats":14,"fix_ok":true}

{"type":"obd","elapsed_ms":48213,"values":{"rpm":6900,"speed_kmh":148.5,"gear":4,
 "oil_temp_c":108,"water_temp_c":92,"oil_pressure_bar":4.6}}

{"type":"lap","elapsed_ms":111000,"lap_number":3,"duration_ms":102345,
 "sectors_ms":[34100,35200,33045],"valid_for_best":true}

{"type":"marker","elapsed_ms":5000,"label":"TOP_SYNCHRO"}
```

Le parseur accepte aussi les événements `sector`, `session_header`,
`session_end`, `track`, `status`, et les fichiers `.json` contenant une liste
d'objets ou `{"records":[...]}`.

### CSV DashWare / RaceBox (repli)

Le CSV de l'application (`timestamp_ms, speed_kmh, rpm, water_temp_c, …`) est
accepté, ainsi que les colonnes usuelles RaceBox (`Date`, `Time`, `Latitude`,
`Longitude`, `Speed`, `Heading`, `GForceX`…). Sans événements de tour ni
marqueur, le chrono et `TOP_SYNCHRO` ne sont pas disponibles : utiliser
`sync.mode = "offset"` et les canaux `lap_time_ms` / `delta_chrono_ms` s'ils
existent.

### Canaux exposés

`speed_kmh` (résolu), `speed_obd_kmh`, `gnss_speed_kmh`, `rpm`, `gear`,
`gear_pre`, `throttle_pct`, `pedal_pct`, `engine_load_pct`, `steering_deg`,
`brake_bar`, `oil_pressure_bar`, `turbo_bar`, `torque_nm`, `water_temp_c`,
`oil_temp_c`, `gearbox_oil_temp_c`, `tire_p_*_bar`, `tire_t_*_c`, `batt_v`,
`fuel_l`, `lat`, `lon`, `heading_deg`, `g_x`, `g_y`, `sats`, `gnss_fix_ok`.

Grandeurs calculées : `lap_time`, `best_lap`, `last_lap`, `delta`,
`lap_number`, `lap_total`, `sector_1..3`, `best_sector_1..3`, `lap_progress`.

---

## 9. Référence CLI

| Commande | Rôle |
|---|---|
| `info` | résumé du log, tours, marqueurs, canaux, synchro |
| `markers` | liste les marqueurs et suggère une commande |
| `still` | exporte une image PNG à un temps vidéo |
| `preview` | extrait vidéo rapide (souvent 50 %, x264 veryfast) |
| `export` | rendu final |
| `ui` | interface locale de synchro / édition / export |
| `init` | écrit un preset par défaut |
| `demo` | génère une session + vidéo de démonstration |

Options communes : `-t/--telemetry`, `-v/--video`, `-c/--config`,
`--sync-mode`, `--marker-label`, `--video-marker`, `--offset`,
`--anchor VIDEO=TEL` (répétable), `--width`, `--height`, `--fps`,
`--encoder`, `--quality`, `--debug`, `--quiet`, `--circuits`.

Exemples :

```bash
# Deux repères pour corriger une dérive de 0,4 s sur 10 minutes
python -m gtrack_overlay export -t s.jsonl -v cam.mp4 `
  --anchor 5.0=5.0 --anchor 605.0=605.4 --out final.mp4

# Forcer NVENC et un extrait
python -m gtrack_overlay export -t s.jsonl -v cam.mp4 `
  --start 120 --duration 90 --encoder h264_nvenc --quality 22 --out stint.mp4

# Changer le décalage sans toucher au preset
python -m gtrack_overlay preview -t s.jsonl -v cam.mp4 --offset 0.12
```

---

## 10. Interface web locale

![Interface de prévisualisation](docs/ui.jpg)

```bash
python -m gtrack_overlay ui -t session.jsonl -v camera.mp4 -c presets/circuit_day.json
```

- **Vidéo + overlay** : l'overlay PNG est demandé au serveur (~12–15 im/s en
  lecture, immédiat en pause).
- **Synchro** : marqueur, image du clap, offset ±10/100 ms, timecodes
  vidéo/télémétrie en direct.
- **Calques** : affiche les boîtes des widgets ; glisser-déposer met à jour
  `pos` dans le preset.
- **Preset JSON** : édition directe, application immédiate.
- **Export** : extrait ou vidéo complète, échelle, encodeur, barre de progression,
  lecture du fichier exporté.

L'UI n'ouvre qu'un serveur local (`127.0.0.1`) et ne téléverse rien. Le fichier
vidéo est servi avec des requêtes HTTP `Range` pour permettre le seek.

---

## 11. Structure du projet

```
tools/video-overlay/
├── gtrack_overlay/
│   ├── cli.py          # commandes info/still/preview/export/ui/demo
│   ├── config.py       # preset, thème, seuils
│   ├── telemetry.py    # JSONL/CSV → séries temporelles
│   ├── sync.py         # TimeMap marker/offset/metadata/anchors
│   ├── timeline.py     # valeurs interpolées, chrono, delta, carte
│   ├── render.py       # widgets Pillow
│   ├── ffmpeg.py       # ffprobe, encodeurs, pipe overlay
│   ├── ui.py           # serveur HTTP local
│   ├── demo.py         # génération de la démo
│   └── ui_assets/      # HTML/CSS/JS de l'interface
├── presets/
│   ├── circuit_day.json
│   ├── minimal.json
│   └── endurance.json
├── tests/
│   └── test_core.py
├── requirements.txt
├── pyproject.toml
└── README.md
```

Tests :

```bash
cd tools/video-overlay
python -m unittest discover -s tests -v
```

---

## 12. Limites connues et pistes

- **Delta** : dépend du GNSS et de la répétabilité du tracé. Un delta
  « théorique » par secteur (comme dans l'app) serait une amélioration.
- **Carte** : utilise `circuits.json` (57 tracés) ou la trace GPS de session.
  Les tracés OSM peuvent contenir des points aberrants ; un nettoyage
  percentile serait utile pour certains circuits.
- **HDR / 10 bits** : non géré (sortie SDR `yuv420p`).
- **Rotation** : détectée, mais les métadonnées de rotation exotiques
  (plusieurs transformations) ne sont pas couvertes.
- **Caméras à fichier fragmenté** (GoPro chapitrée) : concaténer les chapitres
  avant l'export, ou ajouter un support `concat` dans `ffmpeg.py`.
- **Sous-titres / commentaires** : non gérés.
- **Interface** : pas de rendu temps réel accéléré ; la prévisualisation est un
  aperçu image par image. Pour un vrai scrub 60 fps, un backend Skia/WebGL
  serait nécessaire, mais ce n'est pas le besoin principal.
- **Export 4K60** : possible, mais le pipe RGBA coûte cher ; envisager un
  découpage en tuiles ou un rendu direct dans FFmpeg via `libplacebo`.

---

## 13. Dépannage

| Symptôme | Cause / solution |
|---|---|
| `FFmpeg introuvable` | installer FFmpeg ou définir `FFMPEG_BIN` / `FFPROBE_BIN` |
| `h264_nvenc` échoue | pilote NVIDIA absent/trop ancien ; `--encoder libx264` |
| La vidéo ne se lit pas dans l'UI | MOV/HEVC non supporté par Chromium ; convertir en MP4/H.264 ou utiliser `preview` |
| Overlay décalé de quelques images | vérifier `video_marker_time`, puis ajuster l'offset par 10 ms |
| `—` partout au début | les premiers échantillons OBD/GNSS arrivent après le départ ; normal |
| Températures/pressions mal colorées | vérifier `thresholds` et `direction` (`high`/`low`) |
| Texte trop petit en 720p | exporter en 1080p, ou augmenter `scale` des widgets |
| `Preset JSON` refusé | erreur de virgule/guillemet ; le message de l'UI indique l'erreur |
| Police manquante | Bahnschrift/Segoe UI/Consolas (Windows) ou DejaVu (Linux) ; sinon police Pillow par défaut |
| Export très lent | activer NVENC/QSV/AMF, réduire la résolution ou la durée |

---

## 14. Licence

Prototype interne G-Track. Les dépendances Pillow (MIT-CMU), NumPy (BSD),
FFmpeg (LGPL/GPL selon build) conservent leurs licences respectives.
