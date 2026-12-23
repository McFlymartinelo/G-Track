# G-Track — Architecture & plan d'implémentation

## 1. Architecture globale

```mermaid
flowchart LR
  subgraph Sources
    ELM[ELM327 SPP/BLE<br/>ObdConnector]
    RB[RaceBox Mini/S<br/>25 Hz BLE NUS]
    PG[Téléphone GPS<br/>fallback]
  end

  subgraph "TelemetryService (foreground)"
    P[ObdPriorityPoller<br/>ONCE/FAST/MEDIUM/SLOW<br/>groupé par header CAN]
    G[GnssHub<br/>RaceBox > Phone GPS]
    L[LapEngine<br/>secteurs / optimal / out-in lap]
    J[JsonlSessionLogger<br/>+ CsvSessionLogger DashWare]
  end

  ELM --> P --> S[(ObdPollSnapshot<br/>values +fraîcheur)]
  RB --> G
  PG --> G
  G -->|ticks + lignes| L
  P -->|ObdPollSample flux brut| J
  G -->|GnssFix| J
  L -->|LapResult / sector| J
  BTN[Top Synchro] --> J

  S --> UI[UI téléphone Compose<br/>1 Hz]
  L --> UI
  S --> AA[Car App Session<br/>3 pages : pilotage / pneus / chrono]
  L --> AA
  J --> EXP[JSONL + summary<br/>incrustation vidéo]
```

**Règle d'or** : un seul producteur par flux, découplage total entre *collecte* (fréquence
max) et *affichage* (1 Hz). `TelemetryService` reste le point d'intégration ; le poller,
`LapEngine` et les loggers sont purs/testables.

### Threads & backpressure

| Flux | Fréquence | Consommateur | Mécanisme |
|---|---|---|---|
| `ObdPriorityPoller.samples` | ~10–40 cmd/s | JSONL | `SharedFlow(DROP_OLDEST, 512)` |
| `ObdPriorityPoller.snapshot` | 1 Hz (fin de cycle) | UI + Car App | `StateFlow` |
| `RaceBoxBleClient.fixes` | 25 Hz | chrono + JSONL | `StateFlow` (dernier fix) |
| `TelemetryData` UI | 1 Hz | Compose / templates | `flow.sample(1000)` |

Le poller ne fait **jamais** d'I/O fichier : il émet, le service écrit sur `Dispatchers.IO`.

## 2. Moteur de polling (`ObdPriorityPoller.kt`)

- `ObdAlpinePidCatalog.queriesFor(activeMetrics, tiers, header)` filtre sur les widgets actifs
  **et** le profil de logging, puis annote chaque `ObdPidQuery` de son `ObdPollTier`/`metricKey`.
- `ONCE` (0151 carburant, 0100/0120 PIDs supportés, 0902 VIN) au premier cycle uniquement.
- `FAST` à chaque cycle (~1 s), `MEDIUM` tous les 3 cycles, `SLOW` tous les 10 cycles
  (12 PIDs pneus sur `745` + cata/EGT).
- Regroupement par header (`7E0`, `7E1`, `740`, `745`) ; header courant gardé en tête pour
  éviter un `ATSH` superflu ; `ATSH` n'est envoyé que si le header change réellement.
- `withTimeout(350 ms)` par commande : un PID muet ne bloque jamais la boucle.
- 4 échecs consécutifs → PID blacklisté pour la session (retry optionnel toutes les 60 passes).
- **Aucune valeur n'est écrasée sur erreur** : le snapshot conserve la dernière valeur valide ;
  `ageMs`/`MetricStatus` (FRESH / STALE / UNSUPPORTED / NEVER) pilotent l'affichage « ancien ».

Intégration minimale dans `TelemetryService` : remplacer `obdPidReader.poll()` par la
consommation de `poller.snapshot` pour l'UI et lancer un collecteur sur `poller.samples`
pour le log. L'ancien `ObdPidReader` reste pour les profils non-Alpine/génériques.

## 3. Chrono (`LapEngine.kt`)

- `onTick(TimingTick)` → chronos courants + delta vs meilleurs secteurs.
- `onCross(TrackLine, tick)` → `SF` finalise le tour, `S1`/`S2` ferment les secteurs 1/2,
  `S3` est un split informatif (3 secteurs = SF→S1→S2→SF).
- **Tour optimal théorique** = Σ des meilleurs secteurs, calculés uniquement sur les tours
  éligibles (`STANDING_START`, `FLYING_LAP`, `LAUNCHED`) — `OUT_LAP`/`IN_LAP` exclus.
- `OUT_LAP` : départ depuis la voie des stands ; `IN_LAP` : passage SF suivant dans la voie
  des stands ; `FLYING_LAP` : ligne franchie > 60 km/h sans arrêt ; `LAUNCHED` : tour lancé.
- Tours < 15 s rejetés (faux franchissements). `lapCount` session + `dayLapCount` cumulé journée.

## 4. Log & synchro vidéo (`LogSchema.kt`, `JsonlSessionLogger.kt`)

Ligne type (JSONL) :

```json
{"type":"obd","epoch_ms":1763801234567,"elapsed_ms":48213,"cycle":48,"tier":"FAST",
 "header_can":"7E0","command":"221201","metric":"rpm","ok":true,"response":"62 12 01 1A F4",
 "values":{"rpm":6900,"speed_kmh":148.5,"gear":4}}
```

```json
{"type":"gnss","epoch_ms":1763801234571,"elapsed_ms":48217,"source":"RACEBOX_BLE",
 "lat":47.2188,"lon":14.764,"speed_kmh":151.2,"heading_deg":82.4,"sats":14,"fix_ok":true}
```

```json
{"type":"marker","epoch_ms":1763801300000,"elapsed_ms":111000,"label":"TOP_SYNCHRO","source":"button"}
```

`epoch_ms` = horloge absolue (UTC), `elapsed_ms` = horloge monotone de session. Le marqueur
« Top Synchro » est recalé sur l'image du clap ; tous les événements sont ensuite interpolés
par `elapsed_ms` pour l'incrustation. Un `_summary.json` clôt la session (tours, meilleurs,
marqueurs, métadonnées véhicule/circuit/seuils). Le CSV DashWare reste généré en parallèle.

## 5. Android Auto (3 pages)

| Page 1 — Pilotage | Page 2 — Températures & pneus | Page 3 — Circuit & chrono |
|---|---|---|
| Vitesse | Huile moteur 🔴 >115 °C | Tour en cours |
| Régime | Huile boîte 🔴 >125 °C | Tour x / 24 |
| Pression huile | LdR 🔴 >105 °C | Meilleur tour |
| Papillon / pédale | 4 pneus (pression + température) | Tour optimal théorique |
| Pression freins | Temp. pneu max 🔴 >90 °C | Secteurs S1/S2/S3 |
| Delta chrono | — | Δ / meilleur |

Valeur absente → `— indisponible` ; valeur ancienne → suffixe « ancien ». Couleurs
`CarColor.RED/YELLOW/GREEN` via `ForegroundColorSpan`. Le mode templates (Android Auto
téléphone / DHU) utilise `PaneTemplate` + `ActionStrip` ; le mode Compose (téléphone,
tablette, AAOS) reprend le mockup v2 avec jauges coniques, widget 4 pneus et carte réelle.

## 6. Plan d'implémentation (validation terrain rapide)

1. **Socle OBD (½ jour)** — ajouter `ObdPollTier`, `queriesFor`, `ObdPriorityPoller` ;
   bench sur banc/voiture arrêtée : vérifier `ATSH` (compteur de switch), latence par
   cycle, et que FAST reste ~1 Hz malgré les 12 PIDs pneus en SLOW.
2. **Couverture de tests (1 h)** — `LapEngineTest` (secteurs, optimal, out/in lap),
   `RaceBoxFrameParserTest` (trame d'exemple rev 9 fournie par RaceBox),
   `ObdPidCatalogTest` (aucune clé dupliquée, tous les headers valides).
3. **RaceBox (½ jour)** — scanner NUS, s'abonner à TX, vérifier checksum et 25 Hz ;
   comparer vitesse RaceBox vs OBD `221102` sur un tour lent. Bascule automatique
   au GPS téléphone si aucune trame valide depuis 2 s.
4. **Chrono (½ jour)** — brancher `LapEngine` sur les lignes de `TrackGeometry`,
   saisir le tracé du circuit séance, valider 3 tours consécutifs avec secteurs cohérents.
5. **Logging + Top Synchro (½ jour)** — collecter `samples`, écrire JSONL + CSV, poser
   le marqueur, faire un montage test de 30 s avec incrustation recalée.
6. **Car App (½ jour)** — intégrer `GtrackDashboardTemplate` dans `TrackNavigationScreen`,
   configurer les 2 pages depuis le téléphone, tester sur AA/Automotive OS en roulage.
7. **Journée circuit** — relevé des PIDs réellement supportés, ajustement des tiers,
   vérification « aucune valeur écrasée » sur perte BLE/ELM, export final au monteur.

## 7. État d'implémentation (build `assembleDebug` ✅)

| Module | Fichier | Câblé |
|---|---|---|
| Polling priorisé + cache fraîcheur | `obd/ObdPriorityPoller.kt`, `ObdPollTier.kt` | ✅ `TelemetryService.startAcquisition` / `readFromObdAndGps` |
| Catalogue PID annoté | `ObdAlpinePidCatalog.queriesFor()` | ✅ |
| RaceBox BLE (NUS, 25 Hz, checksum) | `gnss/RaceBoxBleClient.kt` | ✅ `TelemetryService.connectRaceBox()` + collecte des fixes |
| Chrono pur + secteurs/optimal | `track/LapEngine.kt` | ✅ module testable (le service utilise encore `TrackManager` pour l'UI) |
| Log JSONL + `TOP_SYNCHRO` | `session/LogSchema.kt`, `JsonlSessionLogger.kt` | ✅ `startRecording()` / `stopRecording()` / `markTopSynchro()` |
| 3 pages Car App v2 (4 pneus, plus de widget rapport) | `auto/GtrackDashboardTemplate.kt`, `CarWidgetDefaults.kt` | ✅ template compilé, page 3 chrono |
| UI Compose fidèle au mockup v2 | `ui/gtrack/*` (`GtTheme`, `GtComponents`, `AaDashboardScreen`, `PhoneDriverScreen`) | ✅ téléphone + AAOS |
| Sélecteur de circuits + tracé réel | `ui/gtrack/GtCircuitMap.kt` | ✅ catalogue 57 tracés et appel `selectCircuit()` |
| Seuils d'alerte persistants | `ui/gtrack/GtPreferences.kt` | ✅ configuration téléphone |
| Choix / ordre des widgets AA | `ui/gtrack/GtWidgetConfig.kt`, `GtWidgetPickerDialog.kt`, `GtConfigScreen.kt` | ✅ 6 slots page 1, 5 slots page 2 (4ᵉ large), persistance |
| Affichage téléphone sans Android Auto | `ui/gtrack/PhoneDriverScreen.kt` | ✅ tableau de bord, chrono, config, résumé |
| Catalogue 57 circuits (F1 + France) | `assets/circuits.json`, `track/circuit/*` | ✅ `TelemetryService.availableCircuits()` / `selectCircuit()` |

Scripts de génération des données : `docs/build_app_circuits.ps1` (OSM tachwire + F1),
`docs/build_app_circuits_ydd.ps1` (complément français géoréférencé), `docs/mockups/build_circuits*.ps1`.

Reste à brancher côté terrain : appairage RaceBox depuis l'UI (l'adresse est exposée par
`TelemetryService.connectRaceBox`), édition manuelle des lignes SF/secteurs et export
`_summary.json`. Les données et les écrans de sélection sont déjà en place.

## 8. Points à trancher sur le terrain

- Le header `740` (angle volant) répond lentement sur certains millésimes : le passer en MEDIUM
  si le cycle dépasse 1,2 s.
- `222C03` (rapport pré-engagé) n'existe que sur certaines boîtes : laissé en SLOW et
  auto-blacklisté si absent.
- RaceBox firmware < 3.3 : vitesse sol uniquement (pas de 3D-speed) — OK pour le chrono.
- Seuils d'alerte à personnaliser dans l'app téléphone (valeurs par défaut ci-dessus).
