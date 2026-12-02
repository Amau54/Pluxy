# Pluxy Onde

Onde diffuse l’audio autorisé par Android vers Google Cast et les ordinateurs du réseau local. Le récepteur intégré à Pluxy pour Windows apparaît dans **Destinations** quand Pluxy est ouvert en mode lecteur ou serveur. Épinglez le PC pour le retrouver à l’accueil. Touchez sa ligne pour lui envoyer une demande de lecture que vous pouvez accepter sur le PC.

[Télécharger l’APK de Pluxy Onde](https://github.com/Amau54/Pluxy/releases/download/onde-latest/Pluxy-Onde.apk)

## Favoris et synchronisation

Depuis l’accueil, utilisez **+ Favori** pour combiner un ou plusieurs PC, une destination Cast et la sortie Bluetooth active. Un appui sur le favori lance le direct ou réutilise celui en cours et envoie les demandes aux PC sélectionnés. À la première demande, cochez **Autoriser ce téléphone pour les prochains directs** dans Pluxy Windows 1.8.42 pour ouvrir le lecteur automatiquement par la suite. Les autorisations se retirent depuis l’icône Pluxy près de l’horloge. Connectez la sortie Bluetooth dans Android pour que le favori l’utilise.

Onde restaure le décalage de chaque récepteur Cast et PC. Le lecteur Wi-Fi propose de −75 ms à +60 s. Une écoute par lien mémorise son réglage dans le navigateur, pour la même adresse du téléphone.

Le volume général agit sur l’ensemble de la diffusion. **Volumes par sortie** permet d’ajuster le PC, le Cast ou le Bluetooth actif depuis le téléphone. Pour un groupe Cast compatible, **Volumes des enceintes** règle aussi chaque membre.

## Calibration acoustique

Pendant le direct, ouvrez **Synchronisation → Calibrer au micro**. Lancez la lecture du lecteur PC intégré, puis mettez le média sur le téléphone en pause et placez le téléphone au point d’écoute. Onde envoie deux signaux par sortie et garde la première mesure fiable en donnant la priorité au Cast, puis au Bluetooth, puis au PC. Un groupe Cast est mesuré comme une seule sortie.

**Appliquer** enregistre les corrections disponibles par PC. Une mesure non reproductible ou hors plage ne change aucun réglage. Onde mesure le chemin Bluetooth géré par Android. Les écarts Bluetooth restent affichés dans les résultats. La mesure du micro reste sur le téléphone et s’arrête à la fermeture de la fenêtre.

## Mises à jour

Onde vérifie les mises à jour à l’ouverture et propose de télécharger une version compatible. Pour lancer une vérification manuelle, ouvrez **? → Mises à jour**. Android demande confirmation avant l’installation.

Onde consulte la release GitHub `onde-latest` de `Amau54/Pluxy`. Le canal contient deux fichiers :

- `Pluxy-Onde.apk`, l’APK signée.
- `ONDE_BUILD_INFO.json`, le manifeste produit à partir de cette APK.

Pour préparer une version, incrémentez `versionCode` et mettez à jour `versionName` dans `client/onde/build.gradle.kts`, puis exécutez `tools/Build-Onde-Update.ps1`. Le script utilise la clé indiquée par `PLUXY_ONDE_KEYSTORE`, `PLUXY_ONDE_KEY_ALIAS`, `PLUXY_ONDE_STORE_PASSWORD` et `PLUXY_ONDE_KEY_PASSWORD`. Pour les installations de test déjà signées avec la clé debug locale, utilisez `-UseLocalDebugKey` avec la même clé.

Le dossier `dist/onde-update` contient les fichiers à joindre à la release `onde-latest`. Sur une release existante, envoyez l’APK avant de remplacer le manifeste. Onde vérifie le package, le code de version, l’empreinte SHA-256 et la correspondance du certificat avec l’application installée. Conservez la même clé pour les versions suivantes.
