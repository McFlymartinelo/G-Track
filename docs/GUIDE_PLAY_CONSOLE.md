# Envoyer G-Track à ton ami par Google Play

But : que ton ami installe G-Track **depuis le Play Store**, sans que l'app soit publique.
Sans ça, Android Auto ne l'affiche pas sur l'écran de la voiture.

Règles vérifiées dans l'aide Google le 23 décembre 2026. Les noms de menus peuvent varier un peu.

## 1. Créer le compte développeur

1. Va sur <https://play.google.com/console/signup> avec ton compte Google.
2. Choisis **Personnel**. Il faut avoir 18 ans.
3. Paie les **25 $**, une seule fois.
4. Vérifie ton e-mail et ton téléphone. Google peut demander une pièce d'identité et une carte
   bancaire à ton nom légal.
5. Si la Console te le demande, installe l'app mobile **Google Play Console** sur un téléphone Android
   pour confirmer que tu en as un.

La validation de l'identité peut prendre du temps : fais cette étape avant de fixer une date avec ton ami.

À savoir : si une app devient publique, Google affiche ton nom légal, ton pays et ton e-mail de
développeur. Prends une adresse e-mail que tu acceptes de montrer.

## 2. Créer l'app

Dans la Console, **Créer une application** :

- Nom : `G-Track`
- Langue : français
- Type : **Application**, **Gratuite**
- Coche les déclarations après les avoir lues.

Ne remplis pas la fiche Play Store : elle ne sert que pour une app publique.

## 3. Envoyer le fichier (partage interne)

1. Ouvre <https://play.google.com/console/internal-app-sharing>.
2. Clique **Importer** et choisis `dist/G-Track-1.1.0.aab` (le `.aab`, pas le `.apk`).
3. Nomme la version `1.1.0 essai Alpine` et confirme.
4. Clique sur l'icône **copier** : c'est le lien à envoyer.

Pas d'examen par Google à cette étape. Le lien marche **60 jours**, pour 100 personnes au maximum.
Par défaut, toute personne qui a le lien peut installer l'app. Pour limiter à ton ami :
**Tester et publier → Tests → Partage interne d'applications**, puis ajoute son adresse Gmail.

## 4. Message à envoyer à ton ami

> Salut ! Pour tester G-Track dans l'Alpine :
>
> 1. Désinstalle G-Track si tu l'as déjà (copie d'abord le dossier Documents/G-Track si tu veux
>    garder tes enregistrements).
> 2. Ouvre le Play Store → ta photo de profil → Paramètres → À propos.
>    Appuie 7 fois sur « Version du Play Store ».
> 3. Dans les Paramètres du Play Store, active « Partage interne d'applications ».
> 4. Ouvre ce lien sur ton téléphone et installe : [COLLE LE LIEN ICI]
> 5. Suis le guide joint, voiture à l'arrêt.
>
> Dis-moi aussi l'année de ta voiture, le modèle de ton boîtier OBD, et si Android Auto marche
> déjà sur ton écran.

Joins `dist/GUIDE_TEST_ALPINE.md`.

## 5. Si ça coince

| Problème | Solution |
|---|---|
| Le lien ne s'ouvre pas ou l'app est introuvable | Vérifier l'étape 3 du message, et que le compte du Play Store est celui que tu as autorisé |
| « Application non installée » | Une ancienne version est encore là, avec une autre signature : la désinstaller |
| G-Track absent de l'écran de la voiture | Téléphone : réglages Android Auto → **Personnaliser le lanceur** → cocher G-Track, puis rebrancher |
| Toujours absent | Dans l'app, envoyer le diagnostic : la ligne « Installée par » doit indiquer le Play Store. Sinon passer au test interne ci-dessous |
| Lien expiré | Réimporter le même fichier, un nouveau lien est créé |

## 6. Plus tard : le test interne

Utile pour toi et tes amis dans la durée : les mises à jour arrivent par le Play Store,
sans nouveau lien. Jusqu'à 100 testeurs.

1. **Tester et publier → Paramètres avancés → Facteurs de forme** : ajoute **Android Auto**
   et accepte les conditions.
2. **Tester et publier → Tests → Test interne → Testeurs** : crée une liste avec les adresses Gmail.
3. Crée une version, importe le `.aab`, puis déploie-la.
4. Copie le lien des testeurs et envoie-le. La première fois, il peut mettre quelques heures à marcher.

Chaque nouvelle version envoyée ici doit avoir un `versionCode` plus grand que la précédente.
La Console peut aussi demander d'expliquer le service au premier plan (position, appareil connecté) :
« enregistre la position et les données OBD pendant une session lancée par l'utilisateur ».

La règle des **12 testeurs pendant 14 jours** ne concerne que la mise en production publique.

## À ne pas faire

- **Ne pas publier en production** : les jauges utilisent une surface prévue par Google pour les cartes.
  Un examen public les refuserait très probablement.
- **Ne jamais partager** le dossier `keystore/` ni `keystore.properties`. Garde-en une copie en lieu sûr.

## Sources

- [Partage interne d'applications](https://support.google.com/googleplay/android-developer/answer/9844679)
- [Tests internes, fermés et ouverts](https://support.google.com/googleplay/android-developer/answer/9845334)
- [Créer un compte Play Console](https://support.google.com/googleplay/android-developer/answer/6112435)
- [Tester une app voiture](https://developer.android.com/training/cars/testing)
- [Distribuer une app voiture](https://developer.android.com/training/cars/distribute)
