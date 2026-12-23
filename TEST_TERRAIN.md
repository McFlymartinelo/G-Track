# G-Track — procédure de test terrain (banc → voiture → circuit → vidéo)

> Objectif : valider en conditions réelles les 5 étapes codées dans `ARCHITECTURE.md`.
> Prévoir : téléphone avec G-Track installé, ELM327 BLE appairé, RaceBox allumée,
> câble USB MTP, DHU ou head unit Alpine, caméra embarquée, ~45 min sur circuit.

---

## 0. Préparation (5 min)

```powershell
.\gradlew.bat assembleDebug
adb install -r app\build\outputs\apk\debug\app-debug.apk
adb logcat -c
adb logcat -s GTrackCar:* RaceBox:* TelemetryService:* HostValidator:*
```

Côté téléphone :
1. Autoriser **localisation précise**, **Bluetooth (scan/connexion)**, **notifications**.
2. Android Auto → Réglages → Version → 10 appuis → Paramètres développeur → **Sources inconnues = ON**.
3. Dans G-Track → écran OBD : sélectionner l'ELM327 BLE, profil **Alpine A110**, vérifier « CONNECTÉ ».
4. RaceBox allumée et en publicité BLE (voyant bleu).
5. USB en mode **Transfert de fichiers (MTP)**, écran déverrouillé.

---

## 1. Banc — sans voiture (10 min)

| Action | Résultat attendu |
|---|---|
| Lancer la **démo** depuis le téléphone | Grille 3×2 avec valeurs animées, shift-light, chrono/secteurs |
| DHU : ouvrir G-Track puis « Voir la démo » | 2 pages, `‹ PAGE` / `PAGE ›`, **Top Synchro** dans la barre d'actions |
| Appuyer sur REC puis **Top Synchro** | Toast « Top Synchro », marqueur dans le log |
| Appuyer sur Top Synchro **sans** REC | Message « Démarrez l'enregistrement pour poser un marqueur » |
| Arrêter REC, regarder `Documents/G-Track` | `gtrack_*.csv` **et** `gtrack_*.jsonl` présents (pas de `.pending`) |

Vérifier le JSONL :

```powershell
$f = Get-ChildItem "$env:USERPROFILE\Documents\G-Track\*.jsonl" | Sort-Object LastWriteTime | Select-Object -Last 1
Get-Content $f.FullName | ForEach-Object { $_ | ConvertFrom-Json } |
  Where-Object { $_.type -eq 'event' } |
  Select-Object event, epoch_ms, elapsed_ms, marker_id, lap_number
```

Attendu : `meta`, puis `sample`, puis un `sync_marker` avec `marker_id = 1`.

---

## 2. OBD réel — voiture arrêtée, contact mis (10 min)

1. Lancer une **session OBD** (pas la démo) depuis le téléphone.
2. Ouvrir le **journal ELM327** (debug OBD). Attendu : séquences `ATSH 7E0` → `221102` → `221201` → `221117`, puis `ATSH 7E1`/`740`/`745` une fois par passe.
   - **≤ 4 changements de header par passe** = regroupement OK.
   - Si le journal défile trop vite, c'est normal : le moteur cadence FAST chaque passe, MEDIUM/1/3, SLOW/1/10.
3. Valeurs plausibles moteur chaud : régime 700–900 tr/min, LdR ~85–95 °C, huile ~90–110 °C, tension batterie 13,5–14,5 V, pneus 2,1–2,5 bar.
4. Débrancher l'ELM327 3 s puis le rebrancher : les valeurs **ne doivent pas passer à 0** ; elles restent affichées (ancienneté) puis reprennent.
5. Si un PID est décroché : le journal affiche `PID … non supporté — désactivé` après 4 échecs ; la boucle continue.

> Si tout est en `NO DATA` : vérifier le profil, le header `ATSH`, et que le connecteur BLE envoie bien le `\r` final (déjà corrigé dans `ObdBleConnector`).

---

## 3. RaceBox — source GNSS prioritaire (10 min)

| Vérification | Signal |
|---|---|
| Logcat au démarrage de session | `RaceBox: RaceBox détectée : RaceBox … (adresse)` puis `RaceBox abonnée à …` |
| Champ `gnss.source` dans le JSONL | `RACEBOX` quand le capteur est allumé, `PHONE_GPS` après l'avoir éteint (~1 s) |
| Vitesse/cap | Cohérents avec la vitesse OBD et la direction réelle |
| Chrono | Les secteurs sautent au bon endroit (la RaceBox est plus précise que le GPS téléphone) |

Si aucune trame n'arrive : le format exact doit être confirmé. Ouvrir la characteristic `NOTIFY` avec **nRF Connect**, copier une payload, puis la tester via `RaceBoxGpsSource.injectRaw(bytes)` (méthode publique prévue pour ça). Deux formats sont déjà acceptés : JSON (`latitude`/`longitude`/`speed_kmh`/`bearing_deg`) et 3 doubles little-endian lat/lon/vitesse en m/s.

---

## 4. Circuit — chrono et optimal (15 min sur piste)

1. Charger le bon circuit : **limite actuelle** — la session live utilise `TrackGeometry.defaultSample()` (Red Bull Ring schématique). Pour un autre circuit, il faut renseigner un tracé via `TrackGeometry.fromTrace(...)` ; l'auto-détection depuis le GPS n'est pas encore câblée à l'UI.
2. Faire **3 tours propres** puis un tour lent :
   - tour 1 = `OUT_LAP` (classifieur), tours 2–3 = `FLYING_LAP` ;
   - secteurs S1/S2/S3 cohérents avec les repères visuels de la piste ;
   - ligne AA « Tour optimal » = somme des trois meilleurs secteurs, avec `isTheoretical = true` si aucun tour réel n'a atteint cette somme ;
   - compteur de tours du jour incrémenté et conservé après redémarrage de l'app.
3. Poser un **Top Synchro** au même point physique à chaque passage (ex. ligne de départ) : `marker_id` 1, 2, 3… dans le JSONL.

---

## 5. Incrustation vidéo — recalage (5 min)

1. Récupérer le fichier :

```powershell
adb pull /sdcard/Documents/G-Track/ ./session/
```

2. Extraire les marqueurs :

```powershell
$g = Get-ChildItem .\session\*.jsonl | Select-Object -Last 1
Get-Content $g.FullName | ForEach-Object { $_ | ConvertFrom-Json } |
  Where-Object { $_.event -eq 'sync_marker' } |
  Format-Table marker_id, epoch_ms, elapsed_ms, label
```

3. Dans le logiciel de montage : repérer l'image du top, lire son `epoch_ms` caméra, calculer
   `offset = epoch_caméra - epoch_marqueur`, puis appliquer cet offset à toute la piste JSONL.
   La colonne `elapsed_ms` permet de travailler sans horloge absolue.

---

## 6. Diagnostic rapide

| Symptôme | Cause probable | Action |
|---|---|---|
| App absente du lanceur AA | Sources inconnues OFF | §0 étape 2 |
| Chargement infini AA | Notifications AA refusées | Autoriser les notifications |
| « Session télémétrie inactive » | Aucun service phone | Lancer démo ou session OBD |
| Toutes valeurs à « — » | PID pas encore tombés (MEDIUM/SLOW) | Attendre 1 à 10 passes ; ne pas confondre avec 0 °C |
| Fausse alerte température à froid | Valeur sentinel `-1` | `CarDashboardContract.alertLevel` la traite comme `UNKNOWN` |
| `NO DATA` sur tous les PID | Mauvais profil ou header | Journal ELM327 + profil Alpine |
| RaceBox invisible | Permission BLE / pas de pub / nom différent | Logcat `RaceBox`, nRF Connect |
| `.jsonl` absent | REC jamais appuyé ou clôture en cours | Appuyer REC, attendre la fin de `stopRecording()` |
| Marqueur introuvable | Top Synchro sans REC | Message d'erreur affiché ; recommencer avec REC actif |

---

## Checklist à cocher

- [ ] Démo AA : 2 pages, 6 widgets, pagination, alertes visuelles
- [ ] OBD : ≤ 4 `ATSH` par passe, RPM/vitesse/températures plausibles
- [ ] Résilience : déconnexion ELM327 → valeurs conservées, boucle continue
- [ ] RaceBox : `gnss.source = RACEBOX`, fallback `PHONE_GPS` vérifié
- [ ] 3 tours : secteurs, tour optimal, out/in-lap, compteur du jour
- [ ] Top Synchro : marqueurs 1..n dans le JSONL
- [ ] Export : CSV DashWare + JSONL lisibles, recalage vidéo à ±1 image
