# Installer G-Track sur le téléphone et dans la voiture

## Fichiers générés

| Fichier | Usage |
|---|---|
| `dist/G-Track-release.apk` | installation directe sur le téléphone (signé release) |
| `dist/G-Track-release.aab` | upload Google Play Console (Internal App Sharing / Internal Testing) |

Le keystore de signature est dans `keystore/gtrack-release.jks` (à conserver : il sera
obligatoire pour toutes les futures mises à jour Play). Les mots de passe sont dans
`keystore.properties`.

## 1. Installation téléphone

```powershell
adb uninstall com.gtrack
adb install -r dist/G-Track-release.apk
```

Ou copier l’APK sur le téléphone et l’installer avec le gestionnaire de fichiers
(autoriser « Installer des applications inconnues »).

Après installation : ouvrir **G-Track Telemetry**, accepter localisation / Bluetooth /
notifications. En paysage, l’app affiche les 3 pages graphiques du mockup.

> Le build debug et le build release n’ont pas la même signature : désinstaller l’ancienne
> version avant d’installer la release.

## 2. Mode voiture sans Android Auto (recommandé pour le rendu graphique)

1. Ouvrir l’app sur le téléphone.
2. Tourner le téléphone en paysage.
3. Fixer le téléphone sur le tableau de bord.
4. Démarrer la démo ou la session OBD.

C’est le seul mode qui affiche les jauges graphiques complètes dans la voiture.

## 3. Android Auto (écran de la voiture)

### Pourquoi l’APK sideloadé n’apparaît pas

Depuis 2026, Android Auto refuse les applications **Car App Library** qui ne sont pas
installées depuis Google Play. Le réglage « Sources inconnues » d’Android Auto ne
s’applique **pas** à ce type d’application. L’APK est correct, mais la voiture ne le
reconnaîtra pas tant qu’il n’est pas installé via Play.

### Solution officielle : Google Play Internal App Sharing

1. Créer un compte Google Play Developer (frais unique).
2. Dans Play Console : créer l’application **G-Track**.
3. Aller dans **Tester → Partage interne d’applications** (Internal app sharing)
   ou **Test interne**.
4. Uploader `dist/G-Track-release.aab`.
5. Ouvrir le lien de test sur le téléphone et installer l’app depuis le Play Store.
6. Sur le téléphone : Android Auto → **Personnaliser le lanceur** → ajouter **G-Track**.
7. Brancher le téléphone à la voiture : l’app apparaît dans le lanceur.

Le partage interne ne passe pas par la revue Play et marque l’installation comme venant
du Play Store, ce qui débloque Android Auto.

### Solution de contournement : UnknownAuto + Shizuku

Sans compte Play, on peut marquer l’APK comme installé depuis le Play Store :

1. Installer **Shizuku** et le démarrer (débogage sans fil).
2. Installer **UnknownAuto** : https://github.com/GitMag/UnknownAuto
3. Dans UnknownAuto, choisir `G-Track-release.apk` et lancer l’installation.
4. Activer le mode développeur Android Auto et « Sources inconnues ».
5. Brancher le téléphone et vérifier que G-Track apparaît dans le lanceur.

C’est un outil tiers, non officiel ; le comportement dépend de la version d’Android.
À utiliser en connaissance de cause.

### Limite d’Android Auto

Android Auto n’autorise pas le rendu Compose libre. Sur l’écran de la voiture, l’app
s’affiche en **templates** (`PaneTemplate`) : les mêmes valeurs et alertes, mais sans les
jauges graphiques du mockup. Le rendu graphique complet est sur le téléphone en paysage
ou sur un autoradio **Android Automotive OS**.

## 4. Android Automotive OS (autoradio avec OS Android)

Si le véhicule tourne sous Android Automotive OS (et non Android Auto projeté) et que
l’accès développeur/ADB est disponible :

```powershell
adb install -r dist/G-Track-release.apk
adb shell am start -n com.gtrack/.ui.automotive.AutomotiveTelemetryActivity
```

L’activité `AutomotiveTelemetryActivity` affiche les 3 pages graphiques en plein écran.
La plupart des véhicules de série ne permettent pas l’installation d’APK.
