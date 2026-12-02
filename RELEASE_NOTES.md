## Onde 1.18 · Windows 1.8.42

- Lecteur PC intégré avec lecture automatique lorsque le téléphone a été autorisé, et confirmation personnalisée à la première connexion.
- Volume général dans Onde et réglages par sortie, dont le volume du lecteur PC. Le lecteur PC partage son réglage avec le téléphone.
- Synchronisation PC jusqu’à +60 secondes et réglage mémorisé par PC et par récepteur Cast.

## Android 1.7.61 · Windows 1.8.41

- Les titres Blu-ray affichent le nom, la jaquette et le type de menu lorsque le disque les fournit.
- Sur Windows, Pluxy ouvre le menu original des ISO Blu-ray compatibles hébergés sur le même PC. Les autres ISO conservent leur parcours de lecture habituel.
- Sur Android TV, **Menu original du disque** permet de piloter le menu avec la télécommande. Le rendu du menu est assuré par le serveur Windows 1.8.41.
- Pluxy pour Windows accepte les demandes d’écoute de Pluxy Onde sur le réseau local, en mode Lecteur ou Serveur.

## Android 1.7.58

- Correction des plantages liés aux dégradés sur les téléviseurs Android 8, vérifiée sur Philips 55OLED803.
- Sauts avant/arrière de 5 secondes et paliers d’accélération atteints plus rapidement lorsque la touche est maintenue.

## Android 1.7.57

- Le fond sombre des commandes est limité au panneau du bas, sans dégradé sur toute la vidéo.
- Les barres système du lecteur sont transparentes, sans contraste ajouté par Android.

## Android 1.7.56 · Windows 1.8.40

- ISO : correction du mode audio compatible et prise en compte explicite du passthrough forcé.
- Les langues des pistes Blu-ray sont récupérées depuis le disque et conservées dans le flux.
- Accès aux titres du disque et aux chapitres depuis les options de lecture.
- Téléchargement de sous-titres français ou anglais depuis le lecteur Android, via SubtitleDB sans compte.
- Les sous-titres téléchargés suivent la position du film après une avance ou un retour.

## Android 1.7.54

- Les réglages sont accessibles depuis l’écran de recherche de serveur, même sans connexion.

## Android 1.7.53

- Le lecteur précharge les vignettes proches quand la lecture dispose d’assez de vidéo en réserve. Les images déjà en mémoire s’affichent immédiatement au déplacement du curseur.

## Android 1.7.52

- Pendant le déplacement du curseur, la dernière vignette reste visible jusqu’à ce que la suivante soit prête.

## Android 1.7.51

- Pendant le déplacement du curseur, la vignette apparaît dès qu’une image valide est prête. Si l’image manque, seul le temps s’affiche.

## Android 1.7.50

- « Changer de mode » reste accessible en bas des réglages, avec une icône et le mode actuel. La ligne en double dans Général est retirée.
- Le choix Lecteur / Serveur affiche des icônes et une coche sur le mode actif.

## Android 1.7.49

- Paramètres réduits à trois entrées : Lecture, Affichage et Général.
- Bibliothèque regroupée dans Affichage. Connexion, Profils, Accessibilité et Application réunis dans Général, avec des sections directement accessibles et sans sous-menu supplémentaire.
- Les anciens liens vers ces réglages ouvrent leur nouvelle rubrique.

## Windows 1.8.37 · Android 1.7.48

- Reconnaissance des chapitres « Ending credits », présents dans des épisodes réels mais ignorés jusque-là par le passage automatique et le bouton manuel. Les scènes placées après ces chapitres restent conservées.
- Réactiver le mode automatique permet de passer de nouveau le générique courant, même après un premier passage et un retour arrière.
- Tolérance de 250 ms entre la durée du fichier et la fin d’un chapitre, pour ne pas écarter un générique à cause d’un arrondi.
- Vérification des analyses tardives pendant toute la lecture, sans arrêt après environ trente minutes. Les vérifications cessent dès que les deux repères sont connus ou à la fermeture du lecteur.

## Android 1.7.47

- Surveillance du rendu vidéo pendant que l’horloge de lecture avance, même lorsque le lecteur ne signale aucune mise en tampon.
- Après huit secondes sans nouvelle image, relance limitée à la piste vidéo, avec conservation du flux et des réglages audio. Les pauses, avances rapides, passages en arrière-plan et vidéos à très faible cadence sont exclus.
- Récupérations espacées et limitées à deux par média. La relance vidéo n’est pas comptée comme une coupure réseau et ne demande aucune conversion.
- Ajout de diagnostics pour distinguer un blocage du rendu d’une attente réseau. La cause précise d’un gel occasionnel sur un appareil reste à confirmer avec ses journaux.

## Windows 1.8.36 · Android 1.7.46

- Passage des intros et génériques réservé aux séries : aucun saut automatique, bouton de passage ou réglage associé pendant la lecture d’un film ou d’une vidéo personnelle.
- Les réglages généraux précisent leur application aux séries.

## Windows 1.8.35 · Android 1.7.45

- Windows : mode Organiser dans Films, Séries et Vidéos, avec glisser-déposer des cartes, ordre personnel mémorisé par serveur et profil, raccourcis clavier et remise à zéro.
- Serveur Windows : ajout de dossiers par dépôt depuis l’Explorateur, réorganisation avec poignées ou boutons Monter/Descendre, catégories conservées.
- Lecteur : les passages automatiques d’intro et de générique se règlent séparément, dans les réglages et les options du lecteur. Chaque passage activé s’effectue sans bouton ; désactivé, son bouton reste disponible.
- Séries : un générique détecté jusqu’à la toute fin enchaîne directement sur l’épisode suivant quand il existe, sans sacrifier les scènes après le générique.

## Windows 1.8.34 · Android 1.7.44

- Mobile et tablette : glisser verticalement sur la droite de la vidéo règle la luminosité ; sur la gauche, le volume. Un indicateur discret confirme le réglage. Les boutons et le curseur conservent leur fonctionnement.
- Bibliothèque mobile : les catégories sont accessibles par des onglets horizontaux défilants, sans menu déroulant.
- Serveur Windows : un seul bouton « Gérer la bibliothèque » réunit les dossiers, leur ajout et l’analyse dans une fenêtre interne.

## Windows 1.8.33 · Android 1.7.43

- Lecteur Android : suppression du soulignement des commandes de passage ; le focus automatique et la teinte claire sont conservés.
- Les messages techniques de tampon, adaptation et reconnexion restent dans les diagnostics sans notifications pendant la lecture. Les erreurs nécessitant une action gardent leur panneau de récupération.
- Démarrage : appels de préparation parallèles, réserve initiale plafonnée à 1,5 seconde et indicateur retardé pour éviter les flashes. Le budget mémoire et la réserve renforcée après une vraie coupure restent conservés.
- Navigation vidéo : focus du curseur stabilisé, aperçu conservé pendant le déplacement, attente adaptée aux miniatures en préparation, requêtes annulables et préparation d’une image voisine après stabilisation de la lecture. Une erreur sur une position ne désactive plus les aperçus du film entier.
- Serveur PC : extraction des aperçus depuis les images clés, avec un seul thread de décodage et de filtre. Les fichiers aux images clés espacées gardent leur aperçu près de la fin.

## Android 1.7.42

- TV : « Passer l’intro » et « Passer le générique » prennent automatiquement le focus lorsque les commandes sont masquées. Un soulignement fin et une teinte claire signalent qu’un seul appui suffit, sans fond ni changement de texte.
- Le focus n’est pas repris en boucle lorsque l’utilisateur navigue. L’avance, le recul et l’ouverture des commandes restent accessibles à la télécommande.

## Android 1.7.41

- Navigation TV : Haut et Bas suivent toujours les catégories visibles dans le rail. Les liens sont recalculés après le chargement du catalogue ; Accueil ne saute plus directement à Paramètres.
- Films : une recherche vide dans une autre rubrique ne masque plus les médias. Les messages de filtre ne s’affichent que si un filtre est réellement actif ; une bibliothèque vide indique le type de média manquant.

## Windows 1.8.32 · Android 1.7.40

- Séries : le décompte de l’épisode suivant apparaît pendant les cinq dernières secondes du média, puis la lecture enchaîne à sa fin, sans ajouter cinq secondes d’attente.
- Le décompte suit la position de lecture : une pause ou une attente réseau ne coupe pas les dernières images. Revenir en arrière ferme la proposition ; la désactivation de la lecture automatique conserve l’épisode jusqu’à sa fin.

## Windows 1.8.31 · Android 1.7.39

- Lecteur : « Passer l’intro » et « Passer le générique » plus grands et plus lisibles sur TV, avec une police renforcée et une ombre douce, toujours sans fond.
- TV : Haut depuis la première rangée de l’accueil rejoint la recherche, sans retour inattendu sur Accueil dans le rail gauche.
- Android : une mise à jour disponible est proposée à la prochaine ouverture de l’application même si une proposition a été fermée auparavant. Les changements d’écran et rotations ne multiplient pas les propositions.
- Windows : vérification immédiate à la réouverture depuis la zone de notification, avec proposition au premier lancement et sans répétition dans la même session.
- Le style général du catalogue reste celui de la version 1.7.37. La retouche Google TV reste limitée au panneau de fin de lecture.

## Windows 1.8.30

- Option serveur « Ranger les médias vus dans Vu », désactivée par défaut et disponible uniquement avec un seul profil. Un second profil suspend le rangement.
- À l’activation, choix entre les prochains visionnages uniquement et le rangement des médias déjà vus. Les fichiers sont déplacés après la lecture, avec leurs sous-titres, dans un sous-dossier Vu à côté de chaque média.
- Identifiants, classement des séries, historique et emplacement affiché conservés après déplacement et redémarrage. Aucun écrasement d’un fichier existant ; les opérations interrompues peuvent être récupérées.
- Mise à jour de Pillow vers 13.0.0 pour corriger les alertes de sécurité signalées par la vérification des dépendances.

## Windows 1.8.29

- Analyse des intros et génériques : priorité basse, décodage et filtres sur un seul thread, processus d’analyse limités à un cœur et pauses entre les traitements. La préparation attend lorsque le PC fonctionne sur batterie ou que le processeur est très sollicité.
- Les intros sont préparées d’abord dans la bibliothèque. Les génériques sont recherchés pendant la lecture du média concerné, avec le même budget réduit ; les autres médias restent en attente.
- Réutilisation des résultats déjà calculés, y compris l’intro quand le générique reste à analyser. Les requêtes successives du lecteur et les changements de position conservent le travail en cours.

## Android 1.7.38

- Épisode suivant : image au format 16:9, typographie allégée et alignements harmonisés. Décompte discret avec une fine ligne de progression, toujours sans fond de panneau.
- Conservation du lancement après cinq secondes et de l’annulation immédiate avec OK sur la télécommande.

## Android 1.7.37

- Épisode suivant : suppression du fond et du contour du panneau. L’image et les textes se superposent directement à la vidéo ; une ombre légère garde le texte lisible.

## Windows 1.8.28 · Android 1.7.36

- TV : paramètres en bas du rail gauche, sous Musique. Présentation, densité et thème sont regroupés dans Paramètres → Affichage.
- Recherche limitée à la rubrique ouverte, avec les filtres dans le même panneau. Suppression des boutons Affichage et Filtres au-dessus du catalogue TV.
- Tri des films et séries par date de sortie, avec repli sur l’année connue. Les dates inconnues restent à la fin du tri.
- Films déjà vus placés après les autres, même avec plusieurs pages ; rangée Déjà vus à la fin du mode Découvrir.
- Bannière du lanceur Android TV recentrée pour afficher le logo et le nom Pluxy complet.

## Windows 1.8.27 · Android 1.7.35

- TV : passage de l’intro ou du générique avec un seul appui sur OK pendant la lecture, sans ouvrir les commandes. Texte blanc discret en bas à droite, sans fond ; aucune proposition pour une intro de moins de huit secondes.
- Épisode suivant : image agrandie, panneau sombre et décompte de cinq secondes. L’unique action Annuler ramène directement à la bibliothèque ; le réglage de lecture automatique reste respecté.
- Un média est considéré comme vu dès 90 % de lecture sur les deux serveurs, y compris dans l’historique existant.
- Windows : une mise à jour disponible est proposée au lancement même si une proposition précédente avait été fermée.

## Windows 1.8.26 · Android 1.7.34

- Préparation automatique des intros et génériques après l’ajout des films et épisodes à la bibliothèque, avant toute demande du lecteur.
- Vérification périodique des nouveaux fichiers, priorité aux ajouts récents et traitement d’un seul média à la fois.
- La lecture interrompt les préparations des autres médias. Les repères déjà trouvés restent enregistrés ; le travail reprend ensuite.
- Réutilisation du cache après redémarrage et nouvelle tentative après une interruption. Une analyse en cours peut encore manquer au tout premier lancement immédiat d’un fichier.

## Windows 1.8.8 · Android 1.7.14

- Commandes vidéo plus discrètes, icônes Windows redessinées et couleurs des trois thèmes harmonisées.
- Aperçus pendant la navigation dans une vidéo, préparés à la demande et mis en cache par le serveur PC ou Android 8.1 et plus. Le temps reste disponible quand l'aperçu ne peut pas être créé.
- Fiches plus compactes, synopsis abrégé avec accès au texte complet et bande-annonce à côté de Lire sur Windows.
- Épisodes TV plus compacts, métadonnées regroupées et état vu conservé sur toute la ligne.
- Proposition de l'épisode suivant avec décompte et progression discrets. Retour et passage en arrière-plan annulent le lancement automatique ; le réglage de lecture automatique reste respecté.
- Accueil Windows avec temps restant sur les reprises, aperçus des dossiers photos et pochettes des albums.

## Windows 1.8.1 · Android 1.7.6

- Windows : une application unique avec choix Lecteur ou Serveur, mémorisé et modifiable dans les options.
- Téléchargement PC : installateur graphique, raccourci et désinstallation ; le dépôt complet n'est plus nécessaire.
- Lecteur PC : films, séries par saisons, vidéos, dossiers photos, musique, thèmes et lecture native des fichiers originaux.
- Serveur PC : préparation de Python et FFmpeg sans fenêtre de commande ; démarrage automatique via l'application installée.
- Android : reprise du rendu Dolby/DTS après déplacement, cible conservée pendant le chargement et secours temporel en copie vidéo/audio sur serveur PC.
- Navigation : maintien gauche/droite progressif jusqu'à ×64, sans multiplier les ouvertures de flux pendant le maintien.
- Android : Media3 1.11.1, avec les correctifs récents de navigation Matroska et de rendu.
- Serveur PC : les flux abandonnés après un déplacement libèrent immédiatement FFmpeg et leur place réservée, pour éviter les erreurs 503 après plusieurs reprises.
- Windows : changement de mode rafraîchi même depuis le lecteur déjà ouvert ; les flèches du clavier restent utilisables depuis les commandes vidéo.

# Pluxy 1.7.5

Une seule application Android : **version 1.7.5, versionCode 59**.

- Navigation dans le film corrigée : les flux avec adaptation du son redémarrent à la position demandée, en conservant la vidéo originale. Cette navigation nécessite aussi la mise à jour du serveur PC.
- Les dossiers de saisons avec des tags de qualité ou de release sont regroupés sous une seule série. Les saisons et épisodes restent séparés dans sa fiche.
- Photos : sous-dossiers repliés au départ, images de la racine visibles, boutons « Tout déplier » et « Tout replier », état mémorisé par serveur.
- Serveur PC : catégories Photos et Musique disponibles pour les dossiers, même avec une ancienne liste d’extensions vidéo.
- Les images des cartes suivent les angles arrondis et remplissent leur cadre.

- Si le serveur devient inaccessible, Pluxy recherche automatiquement les serveurs du réseau et vérifie qu’ils répondent. Un seul serveur disponible se connecte directement ; plusieurs ouvrent un choix. Si aucun n’est disponible, la recherche continue en arrière-plan.
- Les vérifications réseau ont un délai court. Lors d’un changement de serveur, l’ancienne bibliothèque est retirée avant de charger la nouvelle ; les réglages propres à chaque serveur restent conservés.

- Choix Lecteur ou Serveur au premier lancement. Le mode reste mémorisé et se change dans les options des deux interfaces. Le passage au lecteur arrête le serveur sans effacer ses réglages.
- Diaporama : gauche/droite passe directement aux images, haut/bas change de dossier. Un indicateur discret donne le dossier courant ; les images voisines et les dossiers adjacents sont préchargés.
- Navigation horizontale TV : les cartes restent dans leur ligne, les éléments hors écran sont parcourus et les actualisations ne reprennent plus le focus pendant un déplacement.
- Les vidéos personnelles se lancent directement. Films et séries gardent leur fiche.
- Marges et espaces entre les cartes légèrement réduits, avec les zones tactiles conservées.

Cette APK met à jour l’ancien lecteur Pluxy. L’ancienne application Pluxy Serveur est un autre package : arrêtez son serveur, puis sélectionnez vos dossiers et renseignez vos réglages dans le mode Serveur de Pluxy. Aucun fichier média n’est déplacé.

[Téléchargements](https://github.com/Amau54/Pluxy/releases/tag/dev-latest) · [Signature des APK](docs/DEBUG_SIGNING.md).
