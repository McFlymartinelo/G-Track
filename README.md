# G-Track Telemetry

Application Android native (Kotlin / Jetpack Compose) pour le circuit : acquisition OBD-II,
GNSS RaceBox, chronométrage GPS et affichage conducteur sur téléphone, tablette et Android Auto.

L'interface reproduit le mockup **`docs/mockups/index.html`** (G-Track UI v2) :
fond `#070A0E`, panneaux `#0E1319`, jauges coniques, widget 4 pneus, tracés réels et écrans
téléphone de configuration / résumé.

## Écrans

### Android Auto / AAOS — 3 pages

1. **Pilotage** — vitesse (jauge), régime (barre LED), pression huile, papillon / pédale,
   pression freins, delta chrono.
2. **Températures & pneus** — huile moteur, huile boîte, liquide de refroidissement,
   widget 4 pneus (pression + température), température pneu max.
3. **Circuit & chrono** — tracé réel du circuit (catalogue OSM / GeoJSON), sélecteur de
   circuits, secteur S1/S2/S3, tour en cours, tour optimal théorique.

### Téléphone (sans Android Auto)

- **Tableau de bord** — vitesse en grand, huile moteur / boîte, delta, freins, 4 pneus,
  accès chrono et bouton **TOP SYNCHRO**.
- **Circuit & chrono** — carte du tracé, sélection du circuit, secteurs, meilleur tour,
  tour optimal.
- **Configuration** — pages AA, seuils d'alerte réglables, état des appareils,
  démarrage de la démo et enregistrement. Chaque emplacement de widget peut être
  remplacé (✎) et réordonné (↑ ↓) ; la page 2 conserve un emplacement large
  de 2 colonnes pour le widget 4 pneus.
- **Résumé de session** — meilleur tour, optimal théorique, évolution des tours,
  synchronisation vidéo et marqueur TOP SYNCHRO.

En paysage / grand écran, l'application bascule automatiquement sur les 3 pages AA.
Le bouton réglages ouvre la configuration ; l'icône résumé ouvre le résumé de session.

## Design system

Les tokens sont centralisés dans `ui/gtrack/GtTheme.kt` et les composants dans
`ui/gtrack/GtComponents.kt` (tuile, jauge conique, barre LED, pneus, chips, boutons,
sparkline, sections de chrono).

| Écran | Fichier |
|---|---|
| 3 pages AA | `ui/gtrack/AaDashboardScreen.kt` |
| Tracé réel + sélecteur | `ui/gtrack/GtCircuitMap.kt` |
| Téléphone | `ui/gtrack/PhoneDriverScreen.kt` |
| Configuration | `ui/gtrack/GtConfigScreen.kt` |
| Résumé de session | `ui/gtrack/GtSessionSummaryScreen.kt` |
| Racine responsive | `ui/gtrack/GtApp.kt` |

## Données & services

- `TelemetryService` : service de premier plan, flux télémétrie 1 Hz pour l'UI.
- `ObdPriorityPoller` : interrogation OBD priorisée (FAST / MEDIUM / SLOW), cache de fraîcheur.
- `RaceBoxBleClient` : GNSS 25 Hz, repli GPS téléphone.
- `TrackManager` / `LapEngine` : lignes SF et secteurs, ghost, tour optimal théorique.
- `JsonlSessionLogger` / `CsvSessionLogger` : logs de session + CSV DashWare.
- `CircuitCatalogRepository` : 57 tracés issus de `assets/circuits.json`.

Le mode démo simule aussi le déplacement sur le tracé sélectionné afin d'animer le chrono,
les secteurs et la carte sans matériel.

## Build

```bash
./gradlew assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

JDK 17, Android SDK 35. L'activité téléphone est `com.gtrack.ui.MainActivity`.
L'activité AAOS / bench est `com.gtrack.ui.automotive.AutomotiveTelemetryActivity`.

## Installation dans la voiture

Voir **`docs/INSTALL_CAR.md`**.

À retenir : Android Auto refuse les applications Car App Library installées hors Play Store
(même avec « Sources inconnues »). Pour l'écran de la voiture, il faut passer par
**Google Play Internal App Sharing / Test interne** (AAB fourni dans `dist/`), ou utiliser
l'outil tiers UnknownAuto + Shizuku. Le mode le plus simple et le seul qui affiche le rendu
graphique complet est le **téléphone en paysage** fixé dans la voiture.

## Limite Android Auto (mode templates)

La Car App Library n'autorise pas un rendu Compose libre : le mode Android Auto utilise
`PaneTemplate` (`auto/GtrackCarDashScreen.kt`, `auto/GtrackDashboardTemplate.kt`) avec les
mêmes contenus et alertes. Le rendu « pixel perfect » du mockup s'applique aux activités
Compose (téléphone, tablette, AAOS).
