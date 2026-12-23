# Étude — écran Android aftermarket pour Alpine A110 S

**Objet :** faire tourner l’APK G-Track en plein écran graphique dans une Alpine A110 S, sans passer par les templates Android Auto.

**Date :** 26 novembre 2026  
**Périmètre :** Alpine A110 II (2017 → aujourd’hui), A110 S / R, avec ou sans Alpine Telemetrics d’origine.

---

## 1. Résumé exécutif

Trois familles de solutions peuvent installer et afficher l’APK G-Track en plein écran :

| Solution | APK natif | Graphiques G-Track | Intégration A110 | Réversible | Budget indicatif | Risque |
|---|---|---|---|---|---|---|
| **EVOX 10" turnkey** | Oui | Oui | Excellente (écran dédié A110) | Moyenne | ~1 349 € posé | Remplace l’écran d’origine, garantie |
| **EVOX DIY + Joying 10,1"** | Oui | Oui | Très bonne (kit A110) | Moyenne | Kit EVOX + ~400–500 € + pose | Installation 3–4 h |
| **CarPlay/AA AI Box** | Oui | Oui | Utilise l’écran d’origine | Excellente | ~200–400 € | Compatibilité/performances à tester |
| **Tablette Android + support** | Oui | Oui | Additionnelle, non intégrée | Excellente | ~300–700 € | Encombrement, soleil, alimentation |
| **Autoradio CarPlay/AA classique** | Non | Non (templates) | Variable | Bonne | 300–800 € | Ne répond pas au besoin |

### Recommandation

- **Meilleure intégration, budget accepté :** **EVOX 10" turnkey**. C’est la seule solution réellement conçue pour l’A110, avec écran 10", CarPlay/Android Auto, Google Play, télémétrie EVOX et installation par un atelier. Elle peut installer l’APK G-Track comme n’importe quelle app Android.
- **Meilleur rapport risque/prix pour la voiture d’un ami :** **tablette Android + support**. Aucun démontage, réversible, l’app tourne en natif avec GPS et Bluetooth.
- **Compromis si tu veux garder l’écran d’origine :** **AI Box CarPlay/Android Auto**. À tester impérativement sur l’A110 avant achat.
- **À éviter :** Pioneer, Kenwood, Sony, Alpine Halo et autres autoradios « CarPlay/Android Auto » non-Android : ils n’installent pas d’APK.

> Le compte Google Play Developer n’est **pas nécessaire** pour cette approche : G-Track tourne en natif sur l’écran Android. Le compte Play ne concerne que la projection Android Auto.

---

## 2. Ce que l’app G-Track exige techniquement

| Exigence | Détail | Impact sur le choix |
|---|---|---|
| Android | minSdk 29 (Android 10), target 36 | Écran Android 10+ ; Android 13 recommandé |
| Écran | paysage, ≥ 600 dp de large | 10" 1280×800 idéal ; 7" possible mais dense |
| Google Play Services | GPS via FusedLocationProvider | Écran avec GMS/Google Play recommandé |
| Bluetooth | SPP (ELM327) + BLE (RaceBox/TPMS) | **Point critique** : beaucoup d’autoradios n’exposent que le Bluetooth audio |
| GPS | GPS interne ou téléphone | Écran avec GPS + antenne |
| Service de premier plan | session OBD/GPS | Autoriser les services en arrière-plan |
| APK | installation hors Play / sideload | Google Play ou gestionnaire de fichiers + « sources inconnues » |
| Compte | aucun | L’app est autonome, pas de serveur |

### Point de vigilance Bluetooth

G-Track lit l’ELM327 en **Bluetooth SPP** (et le RaceBox en BLE). C’est le point qui fait échouer beaucoup de solutions aftermarket :

- Une tablette Android classique expose généralement SPP + BLE → **le plus sûr**.
- Un autoradio Android chinois (Joying, Teyes, Dasaita) expose souvent le Bluetooth pour le téléphone et l’audio ; le SPP OBD n’est pas garanti. Joying vend toutefois son propre ELM327 et documente la connexion OBD → **à tester**.
- Un AI Box CarPlay peut avoir un Bluetooth limité → **à tester**.
- Si le SPP ne fonctionne pas, l’app ne lira pas l’OBD ; le GPS et le chrono continueront de fonctionner, mais pas la télémétrie moteur.

---

## 3. Contraintes spécifiques à l’A110 S

- **Écran d’origine 7"** intégré à la console ; le remplacer demande un kit de façade, un faisceau et une dépose.
- **Alpine Telemetrics** : application native Alpine (standard sur A110 S), avec manomètres, pressions, températures, chrono. Elle disparaît si on remplace l’écran par un autoradio aftermarket ; EVOX fournit sa propre télémétrie.
- **Commandes au volant, ampli Focal, caméra, radars** : à vérifier avec le kit (faisceau, adaptateurs).
- **Modes de conduite / échappement** : en général commandés par des boutons physiques, pas par l’écran ; à confirmer sur le millésime.
- **Garantie Alpine** : une modification du système multimédia peut impacter la garantie électrique. Pour la voiture d’un ami, c’est un point à valider avec le concessionnaire.
- **Revente / valeur** : garder les pièces d’origine et privilégier une installation réversible.
- **Place disponible** : l’habitacle est petit ; un écran 10" ou une tablette 11" peut gêner la visibilité ou les commandes. L’EVOX est étudié pour la console d’A110 ; une tablette doit être montée bas et discrètement.

---

## 4. Solution A — EVOX 10" pour Alpine A110 (turnkey)

### Ce que c’est

Un écran tactile **10"** avec :
- Apple CarPlay et Android Auto ;
- **Google Play Store** (donc installation d’APK possible) ;
- télémétrie **EVOX Trackday** (3 pages Sport / Performance / Track) ;
- Bluetooth, GPS, 4×50 W, égaliseur 30 bandes ;
- remplacement direct de l’écran et de l’autoradio d’origine ;
- compatibilité **A110 II 2017 → aujourd’hui**, A110 / A110 S / A110 R, y compris sans Telemetrics d’origine.

### Le matériel

L’unité est basée sur un **Joying 10,1" single-DIN ultra-thin** :
- Android 13 ;
- 8 Go RAM + 128 Go (option obligatoire pour le kit EVOX) ;
- 1280×800 ;
- Snapdragon 6125 ;
- Bluetooth 5.1, GPS, CarPlay/Android Auto, Google Play.

### Prix et installation

- **Turnkey** : **1 349,10 € TTC** (promo, au lieu de 1 499 €), installation comprise, en atelier en région parisienne (91/77).
- **DIY** : kit complet (faisceau A110, support écran, module EVOX) **sans tablette** ; il faut acheter le Joying 8/128 séparément (~400–500 €) et l’installer soi-même (3–4 h, tutoriel vidéo). Demander le prix exact du kit DIY à EVOX : le tarif affiché sur la page correspond au turnkey.
- Délai atelier : 2–2,5 h.

### Pour G-Track

- Installer l’APK via le gestionnaire de fichiers/USB, autoriser les sources inconnues, ou via ADB si l’unité le permet.
- L’écran 10" 1280×800 en paysage affiche les 3 pages G-Track confortablement.
- **À tester avant achat** : Bluetooth SPP avec l’ELM327, GPS/GMS, lecture OBD, coexistante avec le module EVOX, commandes au volant, audio Focal.

### Avantages

- Seule solution **spécifique A110**, intégration propre, écran plus grand que l’origine.
- Android complet + Google Play : G-Track s’installe comme sur une tablette.
- Télémétrie EVOX intégrée (CAN), CarPlay/AA, audio.
- Installation professionnelle possible.

### Inconvénients

- Prix élevé.
- Remplace l’écran/radio d’origine → perte de l’interface Alpine d’origine et de Telemetrics ; garantie/assurance à vérifier.
- Le Bluetooth OBD n’est pas garanti à 100 % ; il faut tester.
- Modification non triviale de la voiture d’un ami.

---

## 5. Solution B — EVOX DIY + Joying 10,1"

C’est la même base que la solution A, mais tu achètes le Joying toi-même et tu installes le kit EVOX.

- **Avantages** : moins cher que le turnkey, même intégration, choix du vendeur Joying.
- **Inconvénients** : installation 3–4 h, démontage de la console, risque de casse/garantie, support limité au kit.
- **Budget** : kit EVOX (prix sur devis) + Joying 8/128 (~400–500 €) + outillage.
- **Pour un ami** : à faire avec quelqu’un qui a déjà démonté un intérieur, ou par un pro.

---

## 6. Solution C — AI Box CarPlay/Android Auto (garder l’écran d’origine)

### Principe

Un boîtier Android (CarlinKit Tbox, Ottocast, etc.) se branche sur le port USB CarPlay/Android Auto de l’A110. La voiture le voit comme un téléphone CarPlay/AA, mais le boîtier fait tourner **Android** et affiche son interface sur l’écran d’origine. Il peut installer des APK.

### Avantages

- **Aucun démontage** : l’écran, l’audio et les commandes d’origine restent en place.
- Réversible en débranchant le boîtier.
- Bien moins cher qu’un remplacement d’écran (~200–400 €).
- G-Track tourne en natif Android, pas en template.

### Inconvénients / risques

- Performances variables (CPU/RAM, chauffe).
- Résolution/format de l’écran A110 à vérifier (7", souvent 1280×480/720) : l’UI G-Track sera plus dense.
- Bluetooth SPP/BLE souvent limité → OBD à tester.
- GPS : certains boîtiers ont un GPS, d’autres utilisent le téléphone.
- Le boîtier occupe le port CarPlay/AA ; on bascule entre l’interface d’origine et le boîtier.
- Compatibilité avec l’A110 (USB, touchscreen, micro) à tester.

### Verdict

C’est la solution la plus séduisante **si** un boîtier est compatible avec l’A110 et si le Bluetooth OBD fonctionne. À acheter chez un vendeur avec retour possible, et à tester avant de garder.

---

## 7. Solution D — tablette Android + support

### Principe

Une tablette Android 10–13" (Samsung Galaxy Tab Active4 Pro 10,1", Tab Active5 8", Xiaomi Pad 6 11", Lenovo Tab P12) montée sur un support RAM/ProClip, alimentée en USB-C 12 V, avec un ELM327 Bluetooth.

### Avantages

- **La plus simple et la plus réversible** : aucun démontage.
- Android complet, Google Play, GPS, Bluetooth SPP/BLE → l’app fonctionne comme sur un téléphone.
- Écran souvent plus lumineux et plus grand qu’un autoradio chinois.
- Parfaite pour la voiture d’un ami : on retire la tablette après la journée circuit.
- Aucun impact sur la garantie/Telemetrics.

### Inconvénients

- Ce n’est pas intégré : câbles, support, encombrement.
- Risque de reflet/soleil ; choisir 500 nits+, film mat, support solide.
- Alimentation à soigner (12 V commuté ou batterie externe) pour ne pas vider la batterie.
- Pas d’intégration audio/commandes au volant (pas nécessaire pour G-Track).
- Il faut penser à la fixer pour qu’elle ne gêne ni la visibilité ni les airbags.

### Budget

- Tablette : 250–600 €.
- Support RAM/ProClip : 50–150 €.
- ELM327 : 20–80 €.
- Alimentation USB-C 12 V : 20–50 €.
- Total : ~350–800 €.

### Verdict

**Meilleur choix pour un ami / une voiture qu’on ne veut pas modifier.** C’est la solution que je recommande par défaut.

---

## 8. Solution E — autoradio Android générique + façade A110

- Joying, Teyes, Dasaita, Seicane : Android 10–13, 4–8 Go, 1280×720/800, Google Play.
- Problème : **façade et faisceau spécifiques A110** difficiles à trouver ; le kit EVOX est justement ce qui manque.
- Sans kit A110, il faut fabriquer un entourage et couper le faisceau → risque élevé, finition aléatoire.
- À envisager seulement si tu as un installateur qui a déjà fait une A110.

---

## 9. Solution F — à éviter

Les autoradios **Pioneer / Kenwood / Sony / Alpine Halo** avec CarPlay/Android Auto :
- ils ne font pas tourner Android ;
- ils ne peuvent pas installer l’APK ;
- ils n’affichent que les templates Android Auto/CarPlay.

Ils ne répondent pas au besoin « G-Track en graphiques ».

---

## 10. Matrice de décision

| Critère | EVOX turnkey | EVOX DIY | AI Box | Tablette | Autoradio Android générique |
|---|---|---|---|---|---|
| Installer l’APK | Oui | Oui | Oui (à tester) | Oui | Oui |
| Graphiques G-Track | Oui | Oui | Oui | Oui | Oui |
| Garde l’écran d’origine | Non | Non | **Oui** | Oui (ajout) | Non |
| Réversible | Moyenne | Moyenne | **Excellente** | **Excellente** | Moyenne |
| Intégration A110 | **Excellente** | Très bonne | Moyenne | Faible | Faible |
| Budget | ~1 349 € | kit + ~450 € | ~200–400 € | ~350–800 € | ~300–600 € |
| Risque | Moyen | Moyen | Moyen | **Faible** | Élevé |
| Bluetooth OBD | À tester | À tester | À tester | **Très probable** | À tester |
| Recommandé pour un ami | Si budget | Non | À tester | **Oui** | Non |

---

## 11. Checklist avant achat / avant installation

### À demander au vendeur

1. Version Android exacte, RAM/ROM, Google Play/GMS ?
2. Bluetooth : SPP + BLE ou audio seulement ? Peut-on tester un ELM327 ?
3. GPS : interne, antenne fournie ? Compatible Google Play Services ?
4. Résolution, luminosité (nits), traitement antireflet ?
5. Installation d’APK hors Play : gestionnaire de fichiers, ADB, sources inconnues ?
6. Faisceau A110 : commandes au volant, ampli Focal, caméra, radars, Telemetrics, modes de conduite ?
7. Garantie, retour, délai, prix posé.
8. Peut-on tester l’APK G-Track sur une unité de démonstration ?

### À tester avec l’APK G-Track

- Installation de l’APK et lancement en paysage.
- Affichage des 3 pages, lisibilité, taille des textes.
- GPS : fix, vitesse, chrono.
- Bluetooth : appairage ELM327, lecture RPM/vitesse/températures.
- BLE RaceBox/TPMS si utilisé.
- Service de premier plan, notification, reprise après veille/redémarrage.
- Touch, reflets, gants, soleil.
- Audio/commandes au volant/caméra après installation.
- Coexistence avec EVOX Telemetry / l’interface d’origine.

---

## 12. Budget récapitulatif

| Poste | EVOX turnkey | EVOX DIY | AI Box | Tablette |
|---|---|---|---|---|
| Écran/boîtier | inclus | Joying ~400–500 € | 200–400 € | 250–600 € |
| Kit A110 | inclus | kit EVOX (devis) | — | — |
| Support | — | — | — | 50–150 € |
| ELM327 | 20–80 € | 20–80 € | 20–80 € | 20–80 € |
| Alimentation | inclus | inclus | inclus | 20–50 € |
| Pose | incluse | 3–4 h DIY | 5 min | 15 min |
| **Total** | **~1 349 €** | **~900–1 200 €** | **~250–500 €** | **~350–800 €** |

Les prix sont indicatifs (nov. 2026) et hors promotions/options.

---

## 13. Recommandation finale

1. **Si la voiture est à un ami et que tu veux zéro risque : tablette Android + support.** C’est réversible, l’app tourne en natif, et tu peux tester chez toi avant de monter dans la voiture.
2. **Si tu veux l’intégration « constructeur » et que le budget suit : EVOX 10" turnkey.** C’est la seule solution vraiment pensée pour l’A110. Fais tester l’APK et l’ELM327 sur une unité de démo avant de payer.
3. **Si tu veux garder l’écran d’origine sans démontage : AI Box CarPlay/AA**, avec retour possible et test obligatoire.
4. **Ne prends pas un autoradio CarPlay/AA non-Android** : il ne pourra jamais installer l’APK.

Dans tous les cas, **le compte Play Developer n’est pas utile ici** : l’écran aftermarket fait tourner l’APK en natif. Garde l’APK release signé (`G-Track-release.apk`) et le keystore pour les mises à jour.

---

## 14. Sources

- EVOX Performance — écran 10" Alpine A110 :  
  https://www.evox-performance.com/en/goodies-lifestyle/2917-evox-apple-carplay-android-tablet-trackday-telemetry-for-alpine-a110.html
- Joying 10,1" single-DIN Android 13 8/128 :  
  https://www.joyingauto.eu/joying-newly-designed-ui-10-1-inch-single-din-ultra-thin-full-fit-screen-car-radio.html
- Alpine Telemetrics (application native A110 S) :  
  https://www.alpine-cars.co.uk/connected-services/telemetrics.html
- Android for Cars — templates et catégories :  
  https://developer.android.com/training/cars/apps
- Documentation G-Track du projet : `docs/GTRACK_ARCHITECTURE.md`, `docs/INSTALL_CAR.md`.
