# G-Track 1.1.0 : guide de test dans l'Alpine

Il faut : un téléphone Android, un boîtier OBD ELM327 Bluetooth, la voiture **à l'arrêt**.
Compte 15 minutes. À la fin, un seul fichier à renvoyer.

## 1. Sur le téléphone

1. Si une ancienne version de G-Track est installée, désinstalle-la.
   Copie d'abord ailleurs le dossier `Documents/G-Track` si tu veux garder tes enregistrements.
2. Installe G-Track (lien Play, ou fichier APK si tu testes sans l'écran de la voiture).
3. Ouvre l'app et accepte position, Bluetooth et notifications.

## 2. Le boîtier OBD

1. Branche le boîtier, puis démarre le moteur (voiture dehors, frein de parking serré).
2. Ferme les autres apps OBD (Torque, Car Scanner…) : le boîtier n'accepte qu'une connexion.
3. Dans G-Track : **⚙** → tout en bas → **Configurer l'adaptateur OBD** → **Chercher**.
4. Touche le boîtier dans la liste, puis **Démarrer la session**.
   - S'il n'apparaît pas : appaire-le dans les réglages Bluetooth du téléphone (code 0000 ou 1234),
     choisis **Bluetooth classique**, puis sélectionne-le.
5. Attends une minute. Les valeurs doivent apparaître et le régime suivre l'accélérateur.
6. Laisse tourner **3 minutes** : les pneus sont lus moins souvent que le reste.

Un « — » veut dire que la voiture n'a pas donné la valeur. C'est une information utile, pas une panne.

## 3. L'écran de la voiture

Seulement si l'app vient du lien Play : Android Auto n'accepte pas une app installée par fichier APK.

1. Branche le téléphone comme d'habitude pour Android Auto.
2. Ouvre **G-Track** dans la liste des apps de la voiture.
3. Les boutons en haut : page précédente, page suivante, enregistrer, mode texte.
   S'ils ont disparu, touche l'écran.
4. Passe sur les 3 pages et **prends une photo de chacune**.
5. Si l'écran reste noir ou illisible, essaie le bouton mode texte et prends aussi une photo.

## 4. Renvoyer le résultat

**Avant de fermer l'app** : **⚙** → tout en bas → **Envoyer le diagnostic**, puis choisis ta messagerie.
Ajoute les photos, l'année de la voiture et le modèle du boîtier.

Le fichier contient les échanges avec la voiture, le modèle du téléphone et les erreurs.
Il ne contient ni ta position, ni le numéro de châssis, ni l'adresse complète du boîtier.
Rien n'est envoyé sans toi.

## Sécurité

Ne manipule pas l'app en roulant. Sur circuit, les instruments de la voiture restent la référence,
surtout pour la température et la pression d'huile.
