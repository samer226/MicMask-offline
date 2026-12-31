# Manuel d'utilisation de MicMask
<!-- manual-rev: 2026120195 -->

> Ce manuel a été écrit pour MicMask 3.3.0.
>
> **Ceci est la version hors ligne.** Elle n'a aucun accès au réseau (l'application n'a même pas l'autorisation Internet). Tout ce qui demande Internet a été retiré : le dépôt de modèles avec ses téléchargements et ses écoutes, les mises à jour dans l'application, le manuel en ligne, Link (envoi du son vers un PC ou un autre téléphone), la connexion à distance, les statistiques anonymes, les commentaires depuis l'application, les annonces et le mur des sponsors. Ajoutez des voix et des modèles complémentaires à partir de fichiers présents sur le téléphone avec **Importer un modèle** (voir [Importer des voix](#importer-des-voix)). Les sections ci-dessous qui décrivent des fonctions en ligne sont conservées à titre de référence et portent la mention *(absent de la version hors ligne)*.

## Sommaire

1. [Commencer en trois étapes](#commencer-en-trois-étapes)
2. [Quelle configuration choisir](#quelle-configuration-choisir)
3. [Introduction](#introduction)
4. [Configuration requise](#configuration-requise)
5. [Installation et mise à jour](#installation-et-mise-à-jour)
6. [Modes de fonctionnement](#modes-de-fonctionnement) (comment le son arrive dans les autres applications)
7. [Trois façons de changer de voix](#trois-façons-de-changer-de-voix)
8. [Première configuration](#première-configuration)
9. [Changement de voix par IA en temps réel](#changement-de-voix-par-ia-en-temps-réel)
10. [Importer des voix](#importer-des-voix)
11. [Voix de base et carte son](#changeur-de-voix-de-base-et-carte-son)
12. [Micro, enregistrements, couvertures et rythme](#micro-enregistrements-couvertures-et-rythme)
13. [Tuile des réglages rapides et widget](#tuile-des-réglages-rapides-et-widget)
14. [Fenêtre flottante](#fenêtre-flottante)
15. [Conversion de fichiers audio, synthèse vocale et packs de sons](#conversion-de-fichier-synthèse-vocale-et-packs-de-sons)
16. [Partager et Ouvrir avec](#partager-et-ouvrir-avec)
17. [Link](#link) (envoi du son entre le téléphone et un PC ou un autre téléphone)
18. [Utilisation dans QQ / WeChat / les jeux](#utilisation-dans-qq--wechat--les-jeux)
19. [Lire la ligne d'état des performances](#lire-la-ligne-détat-des-performances)
20. [Dépannage](#dépannage)
21. [Exporter les journaux et donner son avis](#exporter-les-journaux-et-donner-un-retour)
22. [Soutenir le projet](#soutenir-le-projet)
23. [Avertissement légal et licences des modèles](#avertissement-et-licences-des-modèles)
24. [Licence](#licence)

---

## Commencer en trois étapes

Si c'est votre première fois, suivez simplement ces trois étapes ; vous lirez les détails plus tard.

1. **Installer** : installez l'APK de MicMask. Installez aussi [Shizuku](https://shizuku.rikka.app/) et démarrez-le comme il l'indique (un téléphone rooté peut se passer de Shizuku, voir [Modes de fonctionnement](#modes-de-fonctionnement)). Ouvrez MicMask, allez dans **Réglages → Mode de fonctionnement**, choisissez « Mode Shizuku » (ou « Mode ROOT ») et touchez Autoriser dans la demande d'autorisation.
2. **Obtenir une voix (un modèle)** : MicMask est livré sans voix. Placez un fichier de modèle sur le téléphone, puis dans **Voix → Voix IA** touchez **Importer un modèle** et choisissez-le, ou partagez le fichier vers « Importer dans MicMask ». Après l'importation, touchez la voix une fois pour la sélectionner. **Réglages → Liens des modèles** indique où trouver chaque modèle et comment l'ajouter. Vous pouvez aussi créer une voix à partir de quelques secondes de parole, voir [Cloner une voix à partir d'un enregistrement](#4-cloner-une-voix-à-partir-dun-enregistrement). *(La version en ligne peut aussi télécharger des voix depuis un dépôt de modèles ; la version hors ligne ne le peut pas.)*
3. **Toucher Démarrer** : dans **Voix → Voix IA**, touchez « Démarrer » sur la carte du haut, puis passez à WeChat, QQ ou un jeu et parlez normalement ; votre interlocuteur entend la voix modifiée. Pour l'entendre d'abord : maintenez « Maintenir pour enregistrer un aperçu », dites une phrase et relâchez pour la réécouter.

> À la première utilisation, lancez une fois le « Test de performance » (au-dessus de la liste des voix locales) pour que l'application adapte ses réglages à votre téléphone. Repère de latence : environ 300 ms mesurées sur un Snapdragon 8 Gen 3 au niveau Standard.

---

## Quelle configuration choisir

Décidez d'abord où vous voulez changer votre voix, puis utilisez la combinaison indiquée dans le tableau. Le « mode de fonctionnement » détermine comment le son arrive dans les autres applications, la « méthode de changement de voix » détermine ce que devient le son, et « Link » sert à travailler avec un PC ou un autre téléphone *(Link est absent de la version hors ligne)*.

| Ce que vous voulez faire | Mode de fonctionnement | Méthode / Link | Il faut aussi |
| --- | --- | --- | --- |
| Appels vocaux WeChat / QQ, envoi de messages vocaux | Mode Shizuku ou ROOT | Voix IA (Voix de base pour économiser la batterie) | Le haut-parleur provoque facilement de l'écho ; casque ou écouteurs conseillés |
| Micro ouvert dans des jeux comme Honor of Kings | Mode Shizuku ou ROOT | Voix IA | Casque ou écouteurs conseillés ; si les performances sont insuffisantes, voir les deux dernières lignes |
| Directs sur Douyin, tournage de vidéos, autres applications d'enregistrement | Mode Shizuku ou ROOT | Voix IA / Voix de base ; la Carte son virtuelle pour chanter | — |
| Enregistrer la voix modifiée avec le dictaphone du système | Mode Shizuku ou ROOT | Voix IA | Ne fonctionne pas sur certains téléphones vivo / iQOO ; utilisez alors la ligne suivante |
| Dictaphone système vivo / iQOO, applications que le système rend muettes quand le téléphone ouvre le micro | Téléphone : Shizuku / ROOT | Link : un changeur de voix sur le PC (RVC, etc.) modifie la voix, MicMask pour PC l'envoie au téléphone, le téléphone active seulement « Réception » ([configuration 5](#8-montages-deux-appareils-lun-des-deux-a-le-micro)) | MicMask pour PC et un changeur de voix sur le PC, même réseau ou connexion à distance |
| Le téléphone est trop lent ; emprunter la puissance d'un autre téléphone | Ce téléphone : Shizuku / ROOT / mode autorisation système | Sur l'autre téléphone, activez « Changer la voix pour les autres » dans Avancé ; sur ce téléphone, activez « Réception » + « Envoi » et touchez-le ([configuration 2](#8-montages-deux-appareils-lun-des-deux-a-le-micro)) | L'autre téléphone sait faire tourner la Voix IA ; les deux sur le même réseau, ou une connexion à distance |
| Le téléphone est trop lent ; emprunter un PC pour changer la voix | Téléphone : Shizuku / ROOT | Le téléphone active « Envoi » + « Réception » vers le PC ; un changeur de voix sur le PC traite le son et le renvoie ([configuration 6](#8-montages-deux-appareils-lun-des-deux-a-le-micro)) | MicMask pour PC et RVC ou un logiciel de changement de voix semblable sur le PC |
| Utiliser le téléphone comme micro à voix modifiée pour un PC | Peu importe | Le téléphone change la voix + « Envoi » ; le PC active la réception ([configuration 3](#8-montages-deux-appareils-lun-des-deux-a-le-micro)) | MicMask pour PC (il faut aussi VB-CABLE) ou le client PC MicYou |
| La voix IA est hachée sur ce téléphone | Mode Shizuku ou ROOT | **Téléphone → Vitesse possible** teste le téléphone et le règle ; s'il ne suit toujours pas, utilisez [Parler d'abord, envoyer ensuite](#parler-dabord-envoyer-ensuite-cette-version) ou une [voix clonée](#4-cloner-une-voix-à-partir-dun-enregistrement) | — |
| Ni Shizuku ni root | Mode normal | Enregistrer une phrase, diffuser une phrase (par le haut-parleur) | Votre interlocuteur entend aussi votre vraie voix ; effet limité |
| Téléphone rooté dont le shell n'a pas l'autorisation audio (par ex. certains Xiaomi sous Android 11) | Mode autorisation système (flasher le module MicMask) | Voix IA / de base | Magisk / KernelSU / APatch |

---

## Introduction

MicMask est un **changeur de voix par IA natif et en temps réel** pour Android. Il transforme votre voix en une autre directement sur le téléphone, en temps réel, et l'injecte dans le micro d'applications comme QQ, WeChat et les jeux, si bien que votre interlocuteur entend la voix modifiée.

Principales fonctions :

- **Pas besoin de root** : avec [Shizuku](https://shizuku.rikka.app/), le son va directement dans le micro des autres applications ; les téléphones rootés peuvent aussi se passer de Shizuku (mode ROOT, module d'autorisation système).
- **Pas de machine virtuelle ni de conteneur de clonage d'applications** : les applications visées s'installent et s'ouvrent normalement.
- **Une vraie IA sur l'appareil** : fondée sur la conversion vocale RVC, avec ONNX Runtime sur le processeur du téléphone ; les enregistrements ne sont jamais envoyés à un serveur.
- **Latence** : environ 300 ms mesurées sur un Snapdragon 8 Gen 3 au niveau Standard.
- **Gratuit et libre** : GPL-3.0, code source public sur GitHub.

En plus du changement de voix par IA en temps réel, MicMask propose un changeur de voix de base (changement de hauteur + effets sur le caractère de la voix), une carte son virtuelle, l'envoi d'effets sonores au micro, la conversion de fichiers audio, la synthèse vocale et « Link » (envoi du son entre le téléphone et un PC ou un autre téléphone ; absent de la version hors ligne).

---

## Configuration requise

| Élément | Exigence |
| --- | --- |
| Version d'Android | Android 8.0 ou plus récent pour l'installation ; **le mode d'injection Shizuku demande Android 10 ou plus récent** |
| Architecture du processeur | **arm64-v8a** (ARM 64 bits) uniquement ; les téléphones 32 bits et les émulateurs x86 ne sont pas pris en charge |
| Puce | Le changement de voix par IA en temps réel sollicite beaucoup le processeur ; l'appareil de test de l'auteur est un Snapdragon 8 Gen 3 (environ 300 ms au niveau Standard). Sur d'autres puces, lancez d'abord le « Test de performance » ; si elle ne suit pas, utilisez le niveau Économie d'énergie 0,5 s ou (version en ligne) « Link » pour qu'un autre téléphone change la voix à votre place |
| Stockage | L'APK pèse quelques dizaines de Mo ; chaque voix demande quelques dizaines de Mo en plus ; le modèle de phrase pour la conversion de fichiers pèse environ 75 Mo ; le clonage de voix demande 74 Mo, plus 369 Mo pendant la création d'une voix ; les modèles de synthèse vocale s'ajoutent séparément |
| Autre | L'injection en temps réel demande Shizuku, le root ou le module d'autorisation système ; casque ou écouteurs conseillés |

> Les téléphones Snapdragon, et les téléphones Dimensity sous Android 12 ou plus récent, peuvent confier le vocodeur, l'analyse de la parole (HuBERT) et la hauteur au NPU (voir [Paramètres avancés](#paramètres-avancés)). Avec tout sur le NPU, l'auteur de MicMask a mesuré sur la ligne d'état une latence d'environ 670–690 ms sur un Dimensity 9400 et un 9500, et de 610–650 ms sur un Snapdragon 8 Gen 3. Toutes les puces peuvent aussi utiliser le GPU pour le vocodeur (cette version) ; sinon, tout tourne sur le processeur.

---

## Installation et mise à jour

### Télécharger et installer

1. Placez sur le téléphone le fichier APK de cette version (`MicMask-<version>-android-arm64-v8a.apk`).
2. L'application officielle MicMask est signée avec une autre clé : il faut donc d'abord la désinstaller. Avant cela, exportez les voix que vous voulez garder et faites une sauvegarde, car la désinstallation efface les données de l'application.
3. Ouvrez l'APK sur le téléphone pour l'installer. Si le système signale des « sources inconnues », autorisez le navigateur ou le gestionnaire de fichiers à installer des applications, comme demandé.

### Mises à jour dans l'application

*(Absent de la version hors ligne : pas de recherche de mise à jour ni de téléchargement. Pour mettre à jour, installez vous-même un APK plus récent.)*

Dans la version en ligne, ouvrez **Réglages → Autre → À propos de MicMask** :

- **Rechercher les mises à jour** : touchez pour vérifier maintenant ; s'il existe une nouvelle version, ses changements s'affichent, et après le téléchargement vous touchez « Toucher pour installer ».
- **Recevoir les versions de test** : activé, on vous propose à la fois les versions de test alpha / bêta / rc et les versions stables ; les nouveautés arrivent en premier, mais peuvent être instables. Désactivé, seules les versions stables sont proposées.
- **Vérifier au démarrage** : désactivé, les mises à jour obligatoires sont quand même vérifiées.
- **Miroirs de téléchargement** : quand GitHub est inaccessible, un miroir est choisi automatiquement après un test de vitesse ; vous pouvez aussi ajouter ici des miroirs à la main.

### Remarques sur la mise à jour

- Installez par-dessus l'application existante pour la mettre à jour ; les voix, les préréglages et les réglages sont conservés.
- Si le changement de voix en temps réel fonctionne mal après une mise à jour, arrêtez-le puis redémarrez-le (la nouvelle version relance le service d'injection). Si la voix reste modifiée après avoir quitté l'application, ou si le changement ne s'arrête pas, touchez **Réglages → Autre → Arrêter l'injection**.

### Sauvegarde et restauration

Avant de changer de téléphone, de désinstaller et réinstaller, ou d'effacer les données, vous pouvez enregistrer tout ce que vous avez réglé dans un seul fichier et le restaurer plus tard d'un geste. Emplacement : **Réglages → Autre → Sauvegarde et restauration** (sous « Exception de batterie »).

- **Sauvegarder dans un fichier** : choisissez où l'enregistrer (nom par défaut `MicMask-Backup-<date>-<time>.zip`) et un zip est créé. Le fichier n'existe qu'à l'endroit choisi ; **rien ne part en ligne et rien n'est envoyé**. La désinstallation efface les dossiers de l'application : enregistrez-le donc dans un dossier public comme Téléchargements (ou copiez-le vous-même sur un PC ou un espace cloud), pas sous `Android/data`.
- **Inclus** : tous les réglages (paramètres de voix, paramètres avancés de l'IA, mode de fonctionnement, portée, fenêtre flottante, apparence et langue, réglages de Link et appareils enregistrés, réglages de mise à jour, etc.), vos préréglages, les adresses des dépôts de modèles, les alias, l'ordre et les épingles des voix, les effets sonores que vous avez ajoutés (les 21 effets fournis d'origine ne sont pas sauvegardés ; une installation neuve les contient), l'empreinte vocale enregistrée (filtre d'empreinte vocale et mise au point vocale ; seulement si vous la cochez), les enregistrements de votre bibliothèque et les « phrases fréquentes » de la synthèse vocale.
- **Non inclus** : les fichiers de modèles et de voix (ils sont volumineux ; après la restauration, importez-les de nouveau ; les noms, alias et réglages similaires sont conservés et se réassocient automatiquement quand les voix sont revenues), les journaux, les rapports de plantage, les enregistrements hors de la bibliothèque, les fichiers issus de la conversion, le manuel en cache, l'extension de connexion à distance, et ce qui n'appartient qu'à ce téléphone, comme les résultats du test de performance, l'identifiant de l'appareil et le consentement à la confidentialité (relancez le test sur un nouveau téléphone).
- **Restaurer depuis un fichier** : choisissez un zip sauvegardé auparavant. La date de sauvegarde, la version et un résumé du contenu s'affichent d'abord ; après votre confirmation, il **remplace** les réglages, préréglages, effets sonores, empreintes vocales et phrases fréquentes actuels de ce téléphone (les modèles téléchargés ne sont pas touchés), puis vous demande de redémarrer l'application. Si le changement de voix est en cours, il est d'abord arrêté.
- Restaurer dans une version ancienne une sauvegarde faite par une version plus récente affiche un avertissement ; les réglages que l'ancienne version ne connaît pas sont ignorés et le reste est restauré normalement. Les fichiers qui ne sont pas des sauvegardes MicMask, ou qui sont abîmés, sont refusés d'emblée et rien n'est écrit.

**Ce que contient le fichier** (cette version) : **Sauvegarder dans un fichier** vous laisse choisir entre Réglages, Préréglages, Enregistrements et sons, et Empreinte vocale. Le fichier n'est pas chiffré : quiconque l'obtient peut le lire, et l'empreinte vocale peut permettre de vous identifier ; elle est donc désactivée par défaut.

**Dossier de sauvegarde** (cette version) : **Réglages → Autre → Dossier de sauvegarde**. Choisissez un dossier une seule fois ; MicMask y crée les sous-dossiers « Settings » (réglages), « Presets » (préréglages) et « Recordings » (enregistrements), quand vous touchez « Sauvegarder maintenant » ou de lui-même chaque jour (« Sauvegarder chaque jour », les 5 dernières sont gardées). Tout ce qui s'y trouve reste quand l'application est désinstallée : réinstallez-la, choisissez le même dossier et restaurez séparément les réglages, les préréglages ou les enregistrements. Choisissez un dossier qu'aucune autre application n'envoie en ligne.

**Réinitialiser les réglages** (cette version) : **Réglages → Autre → Réinitialiser les réglages** remet une partie ou la totalité dans son état d'origine. Vos réglages actuels sont d'abord enregistrés, et « Annuler la dernière réinitialisation » les ramène. La suppression des préréglages, des enregistrements ou des modèles a son propre interrupteur pour chacun et ne peut pas être annulée.

---

## Modes de fonctionnement

Changez-en dans **Réglages → Mode de fonctionnement**. Impossible de le modifier pendant que le changement de voix tourne ; arrêtez-le d'abord.

Le mode de fonctionnement détermine comment MicMask fait arriver la voix modifiée dans le « micro » de WeChat, QQ, des jeux et des autres applications. Si vous pouvez utiliser Shizuku ou le root, n'utilisez pas le Mode normal.

### Mode Shizuku (recommandé)

- **Convient pour** : les téléphones sans root ; les appels WeChat / QQ, le micro ouvert dans les jeux, les directs, l'enregistrement et presque tous les autres cas.
- **Il faut** : Android 10 ou plus récent, Shizuku installé et démarré.
- **Résultat** : votre interlocuteur n'entend que la voix modifiée, jamais votre vraie voix. Prend en charge **le changement de voix par IA en temps réel, le changeur de voix de base et la carte son virtuelle**.

Préparation :

1. Installez Shizuku : téléchargez-le sur le [site de Shizuku](https://shizuku.rikka.app/) ou dans une boutique d'applications.
2. Démarrez Shizuku :
   - **Android 11 et plus récent** : activez le « Débogage sans fil » dans les options pour les développeurs, choisissez « Démarrer via le débogage sans fil » dans Shizuku et associez comme demandé.
   - **Android 10** : reliez le téléphone à un PC et lancez avec adb la commande de démarrage que Shizuku affiche.
   - Les téléphones rootés peuvent aussi démarrer Shizuku directement avec le root.
3. De retour dans MicMask, touchez **Réglages → Mode de fonctionnement → Mode Shizuku** et choisissez Autoriser dans la demande d'autorisation de Shizuku.

> Quand Shizuku est démarré par le débogage sans fil, **vous devez le redémarrer après chaque redémarrage du téléphone**. Sur certains systèmes, il s'arrête aussi quand le Wi-Fi est coupé ou que le débogage sans fil se déconnecte, et doit être relancé.

Problèmes courants : le changement de voix ne fait rien après un redémarrage → ouvrez Shizuku et démarrez-le de nouveau ; la demande d'autorisation n'est pas apparue → autorisez MicMask dans la liste de gestion des applications de Shizuku.

### Mode ROOT

- **Convient pour** : les téléphones déjà rootés (Magisk / KernelSU / APatch) dont l'utilisateur ne veut pas de Shizuku.
- **Il faut** : le root.
- **Comment** : **Réglages → Mode de fonctionnement → Mode ROOT**, puis autorisez-le dans la demande du gestionnaire root. Il fonctionne comme le mode Shizuku, et rien d'autre n'est à faire après un redémarrage.
- Ce mode est expérimental ; s'il fonctionne mal, revenez au mode Shizuku.

### Mode normal (aucune autorisation nécessaire)

- **Convient pour** : vous n'avez pas encore Shizuku ni le root et vous voulez essayer.
- **Il faut** : rien.

Les voix et les effets sonores sortent **par le haut-parleur** :

- La Voix IA et la Voix de base deviennent « **enregistrer une phrase, puis la diffuser** » : maintenez le bouton pour enregistrer une phrase et relâchez pour la convertir et la diffuser par le haut-parleur. Vous pouvez aussi maintenir pour enregistrer dans la fenêtre flottante. L'« Effet final » de la Voix IA ne s'applique pas ici.
- La carte son virtuelle n'est pas disponible.
- Comme le son passe par le haut-parleur, **votre interlocuteur peut entendre votre vraie voix en même temps**. C'est un dépannage quand Shizuku est impossible à utiliser.

### Câble vers un autre téléphone (cette version)

Deux téléphones et un câble audio. Vous parlez dans le téléphone qui a MicMask, et c'est l'autre téléphone qui passe l'appel. Cela marche pour **tous** les appels, y compris les appels téléphoniques classiques (SIM, 2G/3G/4G), et ne demande ni Shizuku ni root.

**Ce qu'il vous faut**

1. Un câble audio partant de la prise casque du téléphone MicMask (ou d'un adaptateur USB-C).
2. Un doubleur en Y sur l'autre téléphone, qui sépare la prise à 4 contacts en **micro** et **écouteurs**. Le câble va côté micro, vos écouteurs côté écouteurs : c'est là que vous entendez l'appel.
3. En général, un adaptateur entre les deux, vendu comme **« ligne vers micro »** ou **« atténuateur pour casque »** (environ −40 dB). Une prise casque est environ cent fois trop forte pour une entrée micro, et comme elle n'a presque pas de résistance, beaucoup de téléphones la prennent pour un bouton de casque enfoncé et raccrochent, ou ne voient pas de micro du tout.

**Mise en place**

1. **Réglages → Mode de fonctionnement → Câble vers un autre téléphone** : activez-le. En dessous, vous voyez si un câble est branché.
2. **Optimiser pour les appels** : *Appel normal* pour la 2G et la 3G (UMTS), *Appel HD* si votre réseau et celui de votre interlocuteur proposent la HD Voice. Choisissez *Appel normal* en cas de doute. *Bande personnalisée* vous laisse fixer vous-même la fréquence la plus basse (50–1000 Hz) et la plus haute (1000–8000 Hz) ; elle n'est tout de même jamais plus large que votre filtre de sortie.
3. Réglez le volume des médias de ce téléphone à environ la moitié et le **Niveau du câble** à −10 dB avec l'adaptateur, −30 dB sans. Démarrez le changeur de voix et montez le niveau jusqu'à ce que les autres vous comprennent bien. Des grésillements signifient que c'est trop fort ; une entrée saturée produit aussi du son hors de votre bande.
   Autres réglages (cette version) : **Limite des crêtes** (−1 à −20 dB, −6 par défaut) retient les passages forts avant la limite de bande ; **Tampon du câble** (20–200 ms, 40 par défaut) est un compromis entre le retard et les coupures ; **Sortie du câble** choisit la prise casque ou l'USB quand les deux sont branchés. Le tampon et la sortie prennent effet au prochain démarrage.
4. Désactivez sur ce téléphone l'égaliseur, Dolby et les effets sonores semblables : ils modifieraient votre voix après MicMask. Si vous entendez un ronflement, débranchez les chargeurs.

**Ce que fait « Optimiser pour les appels » :** il retire tout ce que l'appel ne peut pas transporter (en dessous de 100 et au-dessus de 3400 Hz pour un appel normal) avant que cela ne quitte le téléphone, et abaisse les crêtes fortes de 6 dB pour qu'elles ne saturent pas l'entrée de l'autre téléphone. Il n'élargit jamais votre bande et ne touche ni à la hauteur, ni aux résonances, ni à la mélodie, ni au rythme. Ce qu'il ne peut pas faire : le réseau téléphonique compresse ensuite chaque appel. Lors d'un test sur PC avec le codec vocal 3G (6 sortes de voix, 7 personnes), les voix modifiées ont gardé exactement leur hauteur et leurs résonances à un demi-ton près. Hors de la bande d'appel, il restait un son de 47 à 50 dB inférieur à la voix, et seulement de 27 à 33 dB inférieur sans l'option. Si vous fixez vous-même une bande beaucoup plus étroite, le codec ajoute un léger bruit autour (33 à 38 dB sous la voix), et personne ne peut le désactiver. Le câble, le second téléphone et un vrai réseau ne faisaient pas partie du test. Après la limite de bande, rien dans l'application n'élargit à nouveau la bande : à tous les niveaux de câble, et pendant que l'application compense l'écart entre les horloges des deux téléphones, le son en dehors reste 75 dB sous la voix. Certains téléphones et réseaux fabriquent eux-mêmes des sons plus aigus pour que l'appel sonne plus plein. Ils les fabriquent à partir de votre voix modifiée ; ce qui a été coupé n'a jamais quitté le téléphone.

**Sécurité :** ce téléphone écoute toujours avec son propre micro intégré. Si le câble sort, si MicMask s'arrête ou plante, les autres entendent du silence, pas votre vraie voix, et rien n'est diffusé par le haut-parleur. Mais le micro de l'autre téléphone prend le relais si **sa** prise sort : ils entendent alors tout ce qui se dit près de cet autre téléphone.

### Module MicMask (facultatif, téléphones rootés)

Les versions publiées de cette variante hors ligne ne contiennent pas le module. Prenez `MicMask-2.1.4-privapp-module.zip` dans la version 2.1.4 du projet original (https://github.com/Taocrypt/MicMask/releases/tag/v2.1.4, à télécharger sur n'importe quel appareil) : il ne contient pas d'application à lui mais utilise le MicMask installé sur le téléphone, et sa build 6 est celle dont cette version a besoin. Dans Magisk / KernelSU / APatch, choisissez « Installer depuis le stockage » et redémarrez. Le module apporte deux fonctions :

- **Mode autorisation système** : pour les téléphones dont le shell n'a pas l'autorisation de routage audio (par exemple certains Xiaomi sous Android 11). Après le flashage, une liste déroulante « Mode autorisation système » apparaît sous « Réglages → Mode de fonctionnement » (activée automatiquement à la première détection), et l'injection tourne dans le processus de l'application : ni Shizuku ni su ne sont nécessaires. Quelques systèmes demandent encore un redémarrage avant que cela marche.
- **Audio interne (module 2.0)** : activez-le dans « Réglages → Mode de fonctionnement » et cochez, sous « Applications cibles de l'audio interne », les applications pour lesquelles changer la voix (aucune n'est sélectionnée par défaut ; sans sélection, l'injection normale est utilisée). La voix modifiée va directement là où ces applications lisent leur enregistrement.
  - **Après les avoir cochées, ces applications doivent être redémarrées pour que cela marche** : le module ne se charge qu'au démarrage d'une application, et celles qui restent en arrière-plan, comme WeChat et QQ, tournaient déjà avant que vous les cochiez ; sans redémarrage, elles reçoivent toujours votre vraie voix. Quand vous cochez une application ou ouvrez la liste, MicMask affiche les « applications à redémarrer pour que cela prenne effet » ; touchez « Tout redémarrer » pour les fermer (root nécessaire), et cela marche dès qu'elles sont rouvertes.
  - Si une application enregistre pendant le changement de voix sans être reliée, la ligne d'état la nomme et vous demande de la redémarrer.
  - Les anti-triche des jeux peuvent détecter du code chargé dans le processus ; réfléchissez avant de cocher des jeux.
  - Douyin, Toutiao, TikTok et les autres applications de ByteDance embarquent leur propre composant d'interception. Deux dans la même application entrent en conflit et peuvent la laisser bloquée sur son écran de démarrage ; le module s'y charge donc en mode compatible (indiqué « app ByteDance (mode compatible) » dans la liste) : il prend en charge tout de suite la façon habituelle d'enregistrer, et les autres quand le composant de l'application est prêt. Si une application se bloque encore, décochez-la, forcez son arrêt et désactivez l'audio interne.
- **Le module doit correspondre à la version de l'application** : après une mise à jour de l'application, si « Audio interne (module) » ou la ligne d'état indique « Le module ne correspond pas à cette version de l'application », flashez de nouveau le zip du module de la même version et redémarrez (depuis la 2.1.1-alpha.23, le module est en build 3 ; depuis la 2.1.4-alpha.5, en build 4 ; depuis la 2.1.4, en build 6). Un ancien module avec une application récente peut manquer de correctifs et afficher des statistiques illisibles.
- **Mettre à jour le module depuis le gestionnaire** (build 4 et suivantes) : le module contient une adresse de mise à jour. Quand « Mettre à jour » apparaît dans la liste des modules de Magisk / KernelSU / APatch, **mettez d'abord l'application à la même version**, puis touchez la mise à jour et redémarrez (le flashage du module copie l'application installée sur le téléphone). Les modules de test ne proposent que des mises à jour de test ; les modules stables ne proposent que des mises à jour stables. *(C'est l'APK de la version hors ligne qui est copié ; n'installez pas l'application officielle par-dessus.)*
- **Protection contre les redémarrages en boucle (build 4 et suivantes)** : le module note chaque démarrage et se met en retrait automatiquement quand le démarrage tourne mal, sans passer par le mode sans échec :
  - Si le démarrage précédent **ne s'est pas terminé** (bloqué sur l'écran de démarrage 45 secondes ou plus puis redémarrage forcé, ou processus système system_server / zygote redémarrés 2 fois ou plus pendant le démarrage), au démarrage suivant le module **désactive automatiquement « Autorisation système » et « Audio interne »** (pas d'application système privilégiée, pas d'audio interne) ; tout le reste est inchangé et le téléphone démarre normalement. Sur Magisk, cela prend effet dès ce démarrage, avant la règle propre à Magisk « deux démarrages ratés d'affilée, puis désactivation de tous les modules et de Zygisk au troisième ».
  - Si le démarrage **échoue encore** avec ces deux fonctions désactivées, au démarrage suivant le module **se désactive entièrement** (affiché comme désactivé dans le gestionnaire).
  - Si le téléphone reste sur l'écran de démarrage pendant que les processus système redémarrent sans cesse (3 redémarrages avant la fin du démarrage), le module **redémarre une fois le téléphone de lui-même**, et le démarrage suivant est traité comme ci-dessus ; il redémarre de lui-même au plus deux fois par heure. Si le téléphone est complètement figé, il ne redémarrera pas tout seul ; maintenez le bouton d'alimentation (ou alimentation + volume haut) pour forcer un redémarrage.
  - À l'ouverture, MicMask affiche « Dernier démarrage échoué, module réduit automatiquement », avec l'heure et une cause probable. Vous pouvez : **Exporter les journaux pour les commentaires**, **Rétablir seulement l'autorisation système**, **Rétablir seulement l'audio interne**, **Tout rétablir** ou **Laisser désactivé**. Le rétablissement demande le root et prend effet après un redémarrage ; rétablissez un élément à la fois et vérifiez que le téléphone démarre avant de rétablir l'autre. Vous pouvez rouvrir cette fenêtre plus tard depuis « Réglages → Mode de fonctionnement → Secours du module ». Reflasher le module dans le gestionnaire rétablit tout.
  - Le module ne peut traiter que les problèmes survenant après qu'il a pu s'exécuter : un blocage plus tôt (noyau, montage des partitions), ou une cause qui n'est pas MicMask (par exemple deux implémentations de Zygisk en même temps), demande toujours le mode sans échec du gestionnaire, voir [Dépannage](#bloqué-au-démarrage-ou-redémarrage-en-boucle-le-module-sest-désactivé).
- **L'audio interne ne se charge jamais dans les applications système essentielles** (build 4 et suivantes) : l'interface système, le lanceur, les services Google Play et leurs processus, le Google Services Framework, le Play Store, Téléphone, la gestion des appels, Paramètres, le contrôleur d'autorisations, la pile réseau, le Bluetooth, le NFC, les fournisseurs de contenu système, etc. ne figurent plus dans la liste des applications cibles ; celles déjà sélectionnées apparaissent en rouge avec une demande de les décocher, et le module les ignore de toute façon.

---

## Trois façons de changer de voix

Passez de l'une à l'autre en haut de l'onglet **Voix**. **Une seule fonctionne à la fois** : quand la Voix IA est active, aller sur la page « Voix de base » ou « Carte son virtuelle » ne fait que changer de page ; la page indique « Un autre mode est actif » et son bouton Démarrer est grisé. Pour changer de méthode, arrêtez-la d'abord sur sa page puis démarrez sur la nouvelle ; ou touchez directement une autre méthode dans la fenêtre flottante, où le passage se fait automatiquement. La section en cours a un petit point devant son titre. Chaque méthode garde ses propres paramètres, sans écraser ceux des autres.

Conseil : touchez deux fois l'onglet de la barre du bas où vous êtes pour remonter en haut et replier les contenus temporairement ouverts (comme « Voir tout » pour les voix, les réglages avancés, les fonctions expérimentales) ; les groupes que vous avez repliés dans les réglages restent tels quels.

Pour avoir « voix IA + effets de réverbération / égaliseur », pas besoin de lancer les deux : sur la page Voix IA, réglez **Effet final** sur « Voix de base » ou « Carte son virtuelle », et les effets actuels de cette page s'appliquent après la sortie de l'IA (voir [Effets finaux](#effets-finaux)).

### Changeur de voix IA

- **Convient pour** : avoir la voix d'une autre personne (homme vers femme, femme vers homme, une voix précise) ; fonctionne pour les appels WeChat / QQ, le micro ouvert dans les jeux et les directs.
- **Il faut** : un modèle de voix (importé depuis un fichier) ou une voix [clonée à partir d'un enregistrement](#4-cloner-une-voix-à-partir-dun-enregistrement) ; plus le téléphone est puissant, plus c'est fluide. Repère de latence : environ 300 ms sur un Snapdragon 8 Gen 3 au niveau Standard.
- **Comment** : sélectionnez une voix → réglez le « Décalage de hauteur » (une voix d'homme avec un modèle de voix de femme : en général +12, même sexe 0) → touchez « Démarrer ».
- **Problèmes courants** : voix hachée → lancez d'abord le « Test de performance » ; si cela ne suffit pas, choisissez le niveau Économie d'énergie 0,5 s dans « Avancé » ; le premier mot est avalé → baissez le « Seuil de silence ». Voir [Changement de voix par IA en temps réel](#changement-de-voix-par-ia-en-temps-réel).

### Changeur de voix de base

- **Convient pour** : les téléphones moyens, ou quand vous voulez changer de voix presque sans latence (plus aigu / plus grave, petite fille, homme âgé, robot, etc.) sans avoir besoin de ressembler à une personne précise.
- **Il faut** : aucun modèle.
- **Comment** : choisissez un préréglage de voix, ou réglez vous-même la hauteur et le caractère de la voix → touchez « Démarrer ».
- **Problèmes courants** : la voix ressemble presque à la vôtre → vérifiez que vous n'avez pas choisi le préréglage « Original » et que la hauteur n'est pas à 0.

**Réglages du caractère de la voix (cette version).** La page Voix de base a une carte pour chaque caractéristique de la voix, et chacune a son propre curseur :

- **Hauteur** : changement de hauteur, amplitude de l'intonation (de monotone à exagérée), profondeur et vitesse du vibrato, **vibrato naturel** (seulement sur les sons tenus, après un délai que vous réglez, avec une vitesse et une profondeur qui varient), instabilité de la hauteur.
- **Source de la voix** : souffle, chuchotement, voix éraillée, voix craquée, effort vocal (doux ↔ forcé), richesse harmonique, **fausset** (un saut de hauteur jusqu'à 12 demi-tons qui garde vos résonances, plus fin et plus soufflé), **début des sons** (soufflé ↔ dur) et **fin des sons** (soufflée ↔ craquée).
- **Résonance** : décalage global des formants, « Garder un timbre naturel » (annule l'effet « voix d'écureuil » du changement de hauteur), netteté des formants, nasalité, brillance/projection, et une section **Régler chaque formant** avec la fréquence et la force de F1, F2, F3 et F4 séparément. **Chaque voyelle** (a, e, i, o, u) a son propre réglage d'ouverture (F1) et d'avant/arrière (F2) qui n'agit que quand le son est proche de cette voyelle ; l'application apprend où se trouvent vos voyelles pendant la première demi-seconde de parole.
- **Volume et dynamique** : trémolo, sifflantes, plus les réglages existants de poitrine, clarté, brillance, coupe-bas, grondement, compresseur, infragraves et porte de bruit.
- **Effets musicaux**, inspirés des fonctions du Roland E-4 Voice Tweaker :
  - **Correction de hauteur** vers une tonalité et une gamme, avec vitesse réglable ; **Hauteur fixe (robot)** maintient votre voix sur la note de la tonalité, sur quatre octaves.
  - **Harmonie** avec jusqu'à trois voix supplémentaires : vos propres intervalles, ou l'un des dix **types d'harmonie** qui suivent la tonalité.
  - **Vocodeur** : un synthétiseur avec vos mots, de la dent de scie fine au bruit, en passant par la dent de scie, le carré et l'impulsion. Avec un type d'harmonie, il joue l'accord.
  - **Écho en rythme** : l'écho suit un tempo (de 1/16 à 1/2 note). La réverbération, l'écho, le chorus, le coupe-bas et la porte de bruit se trouvent dans Ambiance et effets.
  - **Boucleur** : enregistrez jusqu'à 24 secondes de votre voix modifiée, laissez-la se répéter et superposez des couches, avec annuler et rétablir. **Découpage** rejoue la boucle dans un autre ordre, à l'envers, répétée ou écourtée (19 types, dix niveaux de force ; les motifs sont les nôtres, Roland ne publie pas les siens). Il fonctionne dans tous les modes tant que le changement de voix en direct tourne ; la boucle est effacée quand vous arrêtez.
  - Non inclus : le MIDI, la synchronisation et les connexions audio USB du E-4.
- **Débit, pauses et durée des sons** : le débit de parole et la longueur des pauses ne marchent qu'en « Enregistrer puis lire » (il faut l'enregistrement entier). La **Durée des voyelles** et la **Durée des consonnes** (50–200 %) marchent aussi en direct : des vibrations isolées ou des portions de souffle sont répétées ou supprimées, la hauteur ne change pas, et le temps ajouté à une phrase (au plus 0,3 s) est rattrapé à la pause suivante.
- **Ambiance et effets** : modulateur en anneau (métallique/robot), coupe-haut (téléphone/radio), chorus, écho, réverbération et réduction de bits.
- Les boutons **Émotion, style de parole et état** modifient plusieurs de ces réglages à la fois (par exemple joyeux, triste, en colère, calme, chuchotement, crier fort, malade, fatigué) ; chaque curseur reste modifiable ensuite.
  - **Bégaiement**, **Zézaiement** (le « s » devient « th ») et **Chuintement** sont aussi des états. Ils changent votre façon de parler, pas la personne à qui vous ressemblez ; les voix IA peuvent donc les avoir aussi : **Voix IA → Bégaiement et zézaiement**. Un bégaiement répète, étire ou bloque le début d'un mot et ajoute du délai, jamais plus que « Retard maximal » sous Rythme de parole.
  - **Accents (légers)** : britannique, américain, écossais, irlandais, australien, indien, français ou allemand. Seules quelques voyelles et la mélodie changent : ce n'est donc qu'une touche d'accent, un vrai accent n'est pas possible en direct sur un téléphone. Pour un vrai, utilisez le mode Parole avec une voix qui l'a.

Chaque groupe est replié ; touchez son titre pour l'ouvrir (le titre indique combien de valeurs vous avez modifiées). Chaque curseur, interrupteur et section a un bouton « ? » qui explique ce que c'est et ce que cela fait. Chaque carte a une partie « Avancé » dépliable avec les réglages plus fins (fréquences des filtres, vitesses, attaque/relâchement, etc.). Touchez une valeur pour saisir un nombre exact ; touchez « Réinitialiser », affiché dès qu'un curseur a été modifié, pour revenir à la valeur par défaut. Ces réglages ne concernent que la Voix de base ; la Voix IA et la carte son ne les utilisent pas.

### Carte son virtuelle

- **Convient pour** : le chant et les directs, pour ajouter de la réverbération, de l'égalisation, de la compression et d'autres effets sans que la voix devienne celle d'une autre personne.
- **Il faut** : le mode Shizuku / ROOT (indisponible en Mode normal) ; casque ou écouteurs conseillés.
- **Comment** : choisissez un préréglage de scène, ajustez les boutons et les curseurs selon vos besoins → touchez « Démarrer ». Elle a aussi une table de mixage, une musique de fond et des racks d'effets, voir [La carte son virtuelle en détail](#la-carte-son-virtuelle-en-détail).
- **Problèmes courants** : sifflement (larsen) avec le retour activé → mettez un casque, ou désactivez le retour.

---

## Première configuration

1. **Accepter les conditions** : au premier lancement, l'avis de collecte de données et l'avertissement légal s'affichent ; lisez-les et acceptez. *(La version en ligne demande aussi si vous voulez participer aux statistiques anonymes ; la version hors ligne ne collecte rien.)*
2. **Accorder l'accès au micro** : quand vous démarrez le changement de voix ou un enregistrement, autorisez l'enregistrement quand le système le demande.
3. **Choisir un mode de fonctionnement** : préparez Shizuku et autorisez-le comme décrit dans la section précédente (ou utilisez le mode ROOT) ; si vous n'avez encore ni l'un ni l'autre, utilisez le Mode normal.
4. **Obtenir une voix** :
   - Dans **Voix → Voix IA**, touchez « Importer un modèle » pour importer un modèle depuis le téléphone (voir [Importer des voix](#importer-des-voix)).
   - *(Version en ligne seulement : dans **Réglages → Dépôt de modèles**, touchez « Ajouter un dépôt » et saisissez l'adresse d'un dépôt de confiance (un lien models.json, une page de dépôt GitHub ou une adresse de dépôt CNB). L'ajout du dépôt officiel (adresse contenant `Taocrypt/MicMask`) affiche un avis une seule fois : ses voix sont entretenues par la communauté, uniquement pour essayer, sans garantie de résultat ; ce projet ne fournit aucun modèle de voix supplémentaire (surtout pas non autorisé ou protégé par le droit d'auteur) ; les voix autorisées sont les bienvenues sous forme de PR au dépôt, et vous pouvez aussi créer votre propre dépôt en suivant ses règles. L'avertissement complet se trouve dans le fichier README du dépôt. Téléchargez ensuite une voix dans la liste « Dépôt de modèles » de **Voix → Voix IA**.)*
5. **Définir la portée** : **Réglages → Réglages du changement de voix → Portée** ; la valeur par défaut « Détection automatique » convient.
6. **Démarrer le changement de voix** : dans **Voix → Voix IA**, sélectionnez une voix et touchez « Démarrer » sur la carte du haut.
7. **Écouter** : après le démarrage, maintenez « Maintenir pour enregistrer un aperçu » pour enregistrer un extrait, puis relâchez pour l'écouter et vérifier le résultat ; vous pouvez aussi activer le « Retour audio en direct » pour écouter au casque.

---

## Changement de voix par IA en temps réel

Emplacement : barre du bas **Voix** → passez à **Voix IA** en haut.

### Télécharger des voix et dépôts de modèles

*(Absent de la version hors ligne : pas de dépôt de modèles, pas de téléchargement ni d'écoute en ligne. Importez plutôt les voix depuis des fichiers, voir [Importer des voix](#importer-des-voix). Cette section décrit la version en ligne.)*

- La section « Dépôt de modèles » en bas de la page liste les voix des dépôts que vous avez ajoutés ; vous pouvez filtrer par « Homme / Femme / Anime / Autre », chercher et filtrer par dépôt. Touchez pour télécharger ; une fois téléchargée, la voix apparaît dans « Voix locales ».
- **Écouter** (affiché seulement quand le dépôt fournit des extraits) : sous les catégories, choisissez « source homme » ou « source femme » (votre dernier choix est mémorisé), puis touchez « ▶ Écouter » sur la carte d'une voix pour entendre le même enregistrement converti avec cette voix, sans télécharger d'abord la voix entière.
  - Une étiquette comme « source homme +12 » : le nombre est la hauteur (en demi-tons) utilisée pour créer l'extrait. Source homme avec une voix de femme : en général +12, source femme avec une voix d'homme : en général −12, même sexe 0 ; vous pouvez vous en servir comme guide pour votre propre « Décalage de hauteur ».
  - « ▶ Original » en haut à droite fait entendre l'enregistrement avant conversion, pour comparer.
  - La progression s'affiche pendant la lecture ; touchez de nouveau pour arrêter. Un seul extrait est lu à la fois ; toucher un autre extrait, quitter la page Voix IA ou passer en arrière-plan l'arrête.
  - Les extraits sont lus au volume des médias, par le haut-parleur ou le casque, et ne sont **jamais envoyés au micro** ; ils marchent aussi pendant le changement de voix (par le haut-parleur, le micro peut les capter ; casque conseillé).
  - Au premier toucher, l'extrait est téléchargé depuis le dépôt (environ 90 Ko) ; après vérification de son sha256 et de sa taille, il est gardé dans le cache de l'application et lu directement ensuite ; si le dépôt le met à jour, il est retéléchargé automatiquement. En cas d'échec du téléchargement, la raison s'affiche et vous pouvez toucher de nouveau pour réessayer. Avec plusieurs dépôts, le même extrait se rabat sur eux dans l'ordre.
  - Les extraits sont créés hors ligne par le responsable du dépôt avec les paramètres par défaut de l'application, et peuvent différer un peu du changement de voix en temps réel sur votre téléphone (vocodeur NEON / NPU, hauteur FCPE, réduction de bruit, index et autres réglages) ; ils ne sont qu'un guide pour choisir une voix.
- Les dépôts se gèrent dans **Réglages → Dépôt de modèles** :
  - « Ajouter un dépôt » : saisissez une note (facultative) et l'adresse du dépôt ou le lien models.json. À l'enregistrement, la liste est d'abord vérifiée : un ✕ rouge signifie qu'elle est inutilisable (ne s'ouvre pas, est une page web, JSON incorrect, champs manquants, liste vide, déjà ajoutée), un ⚠ jaune qu'elle fonctionne mais est mal formée (identifiants de voix en double, sha256 / taille manquants, etc.) ; si vous êtes sûr, touchez « Ajouter quand même ». Les espaces en trop, la ponctuation chinoise et les mauvais préfixes dans l'adresse sont corrigés automatiquement.
    - Si le presse-papiers contient, à l'ouverture, un texte de dépôt partagé par quelqu'un ou un lien de dépôt, les champs sont remplis pour vous (« Rempli depuis le presse-papiers » apparaît sous le champ) ; les dépôts déjà ajoutés ne sont pas remplis, et vous voyez « Le dépôt du presse-papiers est déjà ajouté ».
    - Ajouter un dépôt, ou en changer un pour un non officiel, affiche d'abord « Ajouter un dépôt non officiel » : MicMask ne peut pas vérifier le contenu des dépôts tiers, et il n'est enregistré qu'après votre confirmation « Je comprends le risque, ajouter quand même ».
  - Maintenez ⋮⋮ et faites glisser pour changer l'ordre ; les dépôts placés plus haut sont prioritaires. Touchez une entrée pour modifier sa note, la supprimer, ou la « Partager » / « Copier » à quelqu'un (quand la personne la copie, « Ajouter un dépôt » la remplit automatiquement) ; l'interrupteur à droite l'active ou la désactive.
  - « Tout actualiser » récupère de nouveau les listes. Toucher encore pendant la récupération ne la relance pas ; toucher dans les 10 secondes après la fin affiche juste de réessayer plus tard. Après une récupération réussie, le nombre de voix obtenues s'affiche ; touchez « Voir » pour aller directement à **Voix → Voix IA**.
  - Le modèle de hauteur facultatif FCPE (page IA « Avancé → Moteur de calcul → Algorithme de hauteur ») se télécharge aussi depuis ces dépôts ; il n'est pas téléchargé automatiquement avec les voix.
- Les dépôts sont entretenus par la communauté ; n'ajoutez que des dépôts en qui vous avez confiance et que vous avez le droit d'utiliser.

### Voix locales

- Touchez une voix pour la sélectionner ; **vous pouvez changer de voix directement pendant le changement de voix** : la ligne d'état affiche « Passage à X… » et le changement prend effet quand c'est prêt. Avec le vocodeur réglé sur NPU, le vocodeur NPU de la nouvelle voix est d'abord préparé en arrière-plan (l'ancienne voix continue pendant ce temps et la ligne d'état affiche « Préparation du vocodeur… ») ; une fois prêt, la voix et son vocodeur sont échangés ensemble, sans passer par le graphe complet sur le processeur, au son plus grossier. L'attente est de 20 secondes au plus ; au-delà, la voix est d'abord lue avec le graphe complet sur le processeur, puis basculée quand c'est prêt.
- Maintenez ⋮⋮ à gauche et faites glisser pour changer l'ordre ; à droite se trouvent « Épingler / Désépingler » et trois icônes : modifier (changer le nom affiché), partager (exporter la voix) et supprimer.
- La petite étiquette d'une voix indique le moteur utilisé : **RVC** pour les modèles entraînés, **MeanVC2** pour les voix [clonées à partir d'un enregistrement](#4-cloner-une-voix-à-partir-dun-enregistrement). Pour les voix RVC, elle indique aussi le calcul demandé : **Léger**, **Moyen** ou **Lourd**. Sur un téléphone lent, choisissez une voix légère ; les voix clonées en demandent moins que toutes.
- Les voix marquées « Mode compatibilité » sont des fichiers ONNX au format w-okada importés directement, et sont plus lentes (voir [Importer des voix](#importer-des-voix)).
- Avec « Réglages par voix » activé, les voix dont le sous-titre gris sous le nom contient « Configurée » ont déjà leur propre jeu de réglages, voir [Réglages par voix](#réglages-par-voix) ci-dessous. Les noms longs passent à la ligne (jusqu'à 3 lignes).
- Au-delà de 8 voix, la liste se replie automatiquement : seules les 6 premières s'affichent (la voix sélectionnée est toujours visible) ; touchez « Voir tout » en dessous pour tout voir et « Réduire » pour replier. Les voix épinglées viennent en premier et restent visibles même quand la liste est repliée.
- Le bouton « Test de performance » : environ 1 à 2 minutes ; il mesure ce téléphone et applique le résultat automatiquement : le niveau est réglé sur auto, le vocodeur le plus rapide (ORT / NEON / NPU) et le moteur HuBERT sont choisis, puis plusieurs nombres de threads pour les caractéristiques et la synthèse sont essayés, avec « les deux ensemble ne dépassent pas le nombre de grands cœurs », en gardant le plus stable (mesuré comme en usage normal : avec « comparer les répartitions de cœurs au test » activé, il affecte l'inférence aux grands cœurs ; le réglage de threads actuel sert de référence, et les exécutions en série comptent la somme des deux étapes). Dès que le vocodeur et HuBERT sont mesurés, une fenêtre montre les réglages choisis, et les threads continuent d'être essayés en arrière-plan (le bouton affiche « Essai des threads… » et la ligne d'état le jeu en cours) ; à la fin, le jeu le plus rapide est appliqué automatiquement : si la fenêtre de résultat est encore ouverte, elle est mise à jour, sinon un message bref apparaît ; la fenêtre ne se rouvre pas. Si vous touchez « Démarrer » pendant que les threads sont encore essayés, l'application attend la fin du jeu en cours, arrête la recherche et démarre le changement de voix automatiquement (avec le jeu le plus rapide mesuré jusque-là) ; vous ne pouvez pas changer de voix entre-temps. Ne mettez pas l'application en arrière-plan pendant le test. Sur les téléphones Dimensity (MediaTek), ce bouton lance un « test de performance combiné » (qui compare plusieurs configurations avec un extrait vocal intégré, voir les remarques dans [Paramètres avancés](#paramètres-avancés)), et « Effacer l'étalonnage actuel » se trouve en dessous.

### Parler d'abord, envoyer ensuite (cette version)

Pour les téléphones trop lents pour changer la voix pendant que vous parlez. Activez **Voix → Voix IA → Parler d'abord, envoyer ensuite**, puis touchez « Démarrer ».

1. Maintenez le bouton « Maintenez et dites une phrase » sur la page IA ou dans la fenêtre flottante. Le bouton du téléphone ou du casque choisi dans Réglages → Confidentialité → Bouton du téléphone fonctionne aussi.
2. Parlez, puis relâchez. La phrase entière est transformée sans aucune précipitation, puis diffusée dans l'appel : la voix n'est donc jamais hachée. Les autres l'entendent quelques secondes plus tard.
3. Glissez vers le haut tout en maintenant pour jeter la phrase.

Votre propre micro reste fermé tout du long, une phrase peut durer jusqu'à 60 secondes, et elle n'est enregistrée nulle part. Tous les réglages de la page IA comptent. Activer ou désactiver cette fonction pendant un appel vous rend muet quelques secondes.

### Réglages par voix

**Interrupteur principal (désactivé par défaut)** : l'interrupteur « Réglages par voix » au-dessus de « Rétablir les valeurs par défaut » dans « IA → Avancé ». Depuis la 2.1.4-alpha.5, il est désactivé par défaut, y compris après les mises à jour.

- **Désactivé** (comme avant l'existence de cette fonction) : toutes les voix partagent un seul jeu de hauteur, gain, formant, index et autres réglages ; changer de voix ne modifie pas ces valeurs et aucun avis de réglages n'apparaît ; la liste des voix n'affiche pas « Configurée » ; l'exportation d'une voix n'inclut pas les réglages (la fenêtre d'exportation n'a pas cette option) ; à l'importation d'un paquet de voix contenant des réglages, ils sont enregistrés (sans être appliqués) si ce téléphone n'en a pas encore pour cette voix, et s'il en a déjà, ceux de ce téléphone sont gardés sans poser de question ; « Rétablir les valeurs par défaut » ne réinitialise que le jeu partagé et ne propose pas « effacer aussi les réglages propres à toutes les voix ». Les réglages enregistrés auparavant pour chaque voix sont **conservés, pas supprimés**, et reviennent quand vous réactivez l'option (supprimer une voix supprime tout de même ses réglages).
- **Au moment de l'activer** : si la voix actuelle a ses propres réglages, ils s'appliquent aussitôt ; sinon, vos réglages actuels sont enregistrés comme les siens. Ensuite, tout fonctionne comme décrit ci-dessous.
- **Au moment de le désactiver** : les valeurs en usage à cet instant (les réglages de la voix actuelle avant la désactivation) deviennent les réglages partagés par toutes les voix.

Quand il est activé, chaque voix garde son propre jeu de réglages, échangé automatiquement quand vous changez de voix :

- **Mémorisés par voix** : décalage de hauteur, gain de volume, formant (y compris la méthode des formants), part de l'index, protection des consonnes sourdes, suivi du volume, algorithme de hauteur (RMVPE / FCPE), verrouillage de phase.
- **Partagés par toutes les voix** : niveau, seuil de silence, threads d'analyse / de synthèse, vocodeur, NPU, réduction du bruit d'entrée / de sortie, affectation aux grands cœurs, diagnostic de planification, effet final et tous les autres réglages.
- **Au changement de voix** : les réglages de la voix actuelle sont d'abord réenregistrés pour elle ; si la nouvelle voix a ses propres réglages, ils sont chargés automatiquement avec l'avis « Réglages propres à cette voix chargés » ; sinon, les réglages actuels de la voix précédente sont repris et enregistrés comme ses réglages de départ, avec l'avis « Cette voix n'a pas encore ses propres réglages ; ceux de la voix précédente sont gardés ». Ensuite, les deux voix se règlent indépendamment. Le changement pendant le changement de voix fonctionne de la même façon : les réglages s'appliquent dès que la nouvelle voix se fait entendre (si le verrouillage de phase ou la part de l'index diffère de la voix précédente et qu'un profil de test est utilisé, elle se recharge une fois de plus, avec une pause d'environ 1 à 3 secondes).
- **Étiquette « Configurée »** : dans la liste des voix locales, les voix qui ont leurs propres réglages affichent « Configurée » dans le petit texte sous le nom (la ligne avec la taille, « Utilisé », etc.). La première fois après la mise à jour vers cette version, seule la voix alors sélectionnée reçoit des réglages créés à partir de vos valeurs actuelles ; les autres reçoivent les leurs selon les règles ci-dessus la première fois que vous passez à elles.
- Supprimer une voix supprime aussi ses réglages. Les réglages sont inclus dans « Sauvegarde et restauration ».
- Les préréglages de voix (les préréglages ★ des pages Voix de base / carte son) ne changent que la hauteur et les effets du changeur de voix de base, aucun réglage de voix IA.

**Rétablir les valeurs par défaut** (ceci décrit le cas où l'interrupteur est activé ; sinon voir plus haut) : « Rétablir les valeurs par défaut », en bas de la page avancée, demande d'abord une confirmation. Après confirmation, les paramètres avancés sont réinitialisés comme avant ; le formant de la voix actuelle (méthode comprise), la part de l'index, la protection des consonnes sourdes, le suivi du volume, le verrouillage de phase et l'algorithme de hauteur reviennent aux valeurs par défaut et sont réenregistrés pour la voix actuelle ; **le décalage de hauteur et le gain de volume ne changent pas**, et les réglages des autres voix ne sont pas touchés. Cocher « Effacer aussi les réglages propres à toutes les voix » dans la fenêtre (décoché par défaut) supprime les réglages de toutes les voix ; la voix actuelle reconstruit alors les siens à partir des valeurs après réinitialisation (décalage de hauteur et gain de volume inchangés), et les modifications ultérieures des curseurs y sont enregistrées comme d'habitude ; l'étiquette « Configurée » ne reste que sur la voix actuelle, et les autres reconstruisent les leurs par « reprise » quand vous passez à elles.

**Exporter et importer** (ceci décrit le cas où l'interrupteur est activé) : au partage (exportation) d'une voix, « Inclure les réglages de cette voix » est désactivé par défaut ; activez-le à la main quand c'est nécessaire pour écrire les réglages de la voix dans le paquet exporté (l'interrupteur est grisé si la voix n'a pas encore ses propres réglages). Quand ce paquet est importé sur un autre téléphone, les réglages sont enregistrés comme ceux de cette voix (et appliqués aussitôt si c'est la voix actuelle) ; si ce téléphone a déjà des réglages différents pour cette voix, une fenêtre vous demande « Remplacer » ou « Garder ceux de ce téléphone ». Les anciennes versions de MicMask ignorent ces réglages à l'importation d'un nouveau paquet ; l'importation du modèle n'est pas affectée.

### Changement de hauteur (demi-tons)

Le curseur va de -12 à +12 demi-tons, avec trois boutons raccourcis :

| Bouton | Valeur | Convient pour |
| --- | --- | --- |
| Homme → femme | +12 | Une voix d'homme avec un modèle de voix de femme. Si c'est trop grave, utilisez +12 ; si c'est trop aigu, revenez à +10 |
| Même genre | 0 | Votre voix et le modèle sont du même genre. Ajustez de ±1–3 si c'est étouffé ou trop aigu |
| Femme → homme | -12 | Une voix de femme avec un modèle de voix d'homme |

De +4 à +9, on est entre les deux : pratique pour une voix neutre, un effet garçon ou une voix féminine grave.

### Gain de volume

Augmentez-le si votre interlocuteur vous trouve trop faible ; baissez-le si le son est déformé ou saturé. Il se règle en direct pendant le changement de voix ; touchez « Réinitialiser » pour le rétablir.

### Effets finaux

Emplacement : sous « Gain de volume » sur la page Voix IA. Choisissez l'un des trois ; par défaut, **Aucun** :

- **Aucun** : aucun effet n'est ajouté à la sortie de l'IA (comme avant).
- **Voix de base** : applique les réglages actuels de caractère de voix de la page « Voix de base » (corps, clarté, brillance, anti-étouffement, voix éraillée, ambiance, suppression du bruit et les autres effets du préréglage de voix choisi). **Le caractère de la voix seulement, pas la hauteur** : la « hauteur » et le gain de volume de la Voix de base n'interviennent pas ; utilisez le « Décalage de hauteur » de la page IA pour la hauteur et son « Gain de volume » pour le volume. (Les nouveaux réglages de caractère de voix du mode de base de cette version, comme les formants et le vibrato, ne sont pas non plus appliqués à la sortie de l'IA.)
- **Carte son virtuelle** : applique tous les boutons et curseurs actuels de la page « Carte son virtuelle » (réverbération, écho, égaliseur, compression, etc.) ; le « Gain de volume » de la page IA s'ajoute à la sortie de la carte son.

Il n'y a pas de paramètres en plus : une fois le choix fait, le nom du préréglage appliqué s'affiche en dessous ; touchez « Régler › » pour aller à la page correspondante (cela change seulement de page, pas de méthode de changement de voix). Changer d'option pendant le changement de voix par IA, ou modifier des paramètres sur la page correspondante, **prend effet immédiatement** sans recharger le modèle.

- Si la **porte de bruit** (suppression du bruit) de la source choisie est activée, un avertissement « peut couper les fins de mots » s'affiche : les fins de mots de la sortie IA sont faibles et facilement coupées par la porte de bruit ; si vous n'en avez pas besoin, poussez la porte de bruit tout à gauche (désactivée) sur cette page. Elle n'est pas désactivée automatiquement.
- En mode IA, la fenêtre flottante a un bouton « Post » : chaque toucher fait défiler « Post » (aucun) → « Base » (Voix de base) → « Carte » (Carte son virtuelle) ; le texte du bouton indique l'option en cours, et il est mis en évidence quand elle est appliquée. Avec « Base » ou « Carte » sélectionné, une rangée en plus avec les préréglages de cette page (y compris vos préréglages ★) apparaît sous la rangée des voix ; touchez-en un pour l'appliquer aussitôt à la sortie de l'IA.
- **Non pris en charge** : le Mode normal (sans Shizuku, « enregistrer une phrase, diffuser une phrase ») et « Changer la voix pour les autres » de Link (le côté qui change la voix pour quelqu'un d'autre) n'utilisent pas les effets finaux. Les modes Shizuku, ROOT et autorisation système (y compris l'audio interne) les prennent tous en charge.
- Ce réglage est inclus dans « Sauvegarde et restauration ».

### Paramètres avancés

Touchez « Avancé ▾ ». Les éléments modifiés affichent « Personnalisé » ; « Rétablir les valeurs par défaut » remet tout d'un geste (y compris les fonctions expérimentales repliées ; une confirmation est d'abord demandée et la liste de vos modifications affichée ; la hauteur et le gain ne changent pas ; avec « Réglages par voix » activé, les éléments liés à la voix ne sont réinitialisés que pour la voix actuelle, voir [Réglages par voix](#réglages-par-voix)).

Une fois ouverte, la section est divisée en quatre groupes par fonction, les plus utilisés en premier, et classés dans chaque groupe selon leur fréquence d'usage :

| Groupe | Contenu (de haut en bas) |
| --- | --- |
| Performances et latence | Profil de vitesse, niveau, threads d'analyse / threads de synthèse |
| Qualité et timbre | Seuil de silence, part de l'index (index), protection des consonnes sourdes, réduction du bruit d'entrée, réduction du bruit de sortie, limite de l'index (à l'importation) |
| Moteur de calcul | Vocodeur (avec « NPU » sur Snapdragon et Dimensity), algorithme de hauteur, « HuBERT / hauteur sur NPU » (Snapdragon et Dimensity) et composant NPU (sur Snapdragon seulement) |
| Expérimental (replié par défaut) | Diagnostic de planification (mode de planification, gestion du retard d'entrée, affecter l'inférence aux grands cœurs, objectif d'indice de performance plus strict (ADPF), revenir à NEON quand le contrôle NPU échoue de peu), suivi du volume, formant, verrouillage de phase, restauration des aigus (affichée seulement quand une voix clonée est sélectionnée), protection du début de phrase (affichée seulement sur Snapdragon), calcul NEON fusionné, expérimental : étalonnage CPU/NEON (affiché seulement sur les téléphones non Dimensity utilisant la planification PR #3). Replié, le titre affiche « Personnalisé » si quelque chose à l'intérieur a été modifié |

Quand une voix clonée (MeanVC2) est sélectionnée, tout ce qui ne marche qu'avec les voix RVC est masqué : niveau, threads, index, vocodeur, algorithme de hauteur, NPU, formant, verrouillage de phase et planification.

**Étapes d'affinage** (cette version, seulement pour les voix clonées, sous « Performances et latence ») : combien de fois chaque portion de son est retravaillée, 3, 2 ou 1 fois. Trois donnent le meilleur son, chaque étape en moins économise du calcul. « Auto » retire une étape avant que le son ne se hache et la remet après une minute de calme.

Chaque élément est expliqué ci-dessous.

**Profil de vitesse** (cette version) : Entrée de gamme, Milieu de gamme et Haut de gamme règlent d'un geste le niveau, les threads et l'algorithme de hauteur ; Personnalisé s'allume quand vos réglages ne correspondent à aucun d'eux. En dessous, l'application indique celui qui convient à votre téléphone. Elle décide d'après le processeur (vitesse, nombre de cœurs rapides, calcul en demi-précision) et non d'après la marque, car chaque marque vend des téléphones aux puces très différentes ; cela marche donc aussi bien pour Snapdragon, Exynos, Helio, Dimensity, Kirin et Unisoc.

| Profil | Niveau | Algorithme de hauteur |
| --- | --- | --- |
| Entrée de gamme | Économie d'énergie 0,5 s | FCPE si son modèle est installé, sinon RMVPE |
| Milieu de gamme | Standard 0,3 s | RMVPE |
| Haut de gamme | Faible latence 0,2 s | FCPE si son modèle est installé, sinon RMVPE |

**Niveau**

| Niveau | Description |
| --- | --- |
| Auto (par défaut) | Choisit le niveau à la latence la plus faible qui tourne de façon stable d'après le test de performance ; passe automatiquement au niveau économie d'énergie si le son continue de se hacher |
| Le plus rapide 0,15 s | Environ 0,3 s plus rapide que Standard (le tampon de sortie rétrécit avec le pas) : lance le modèle Standard toutes les 0,15 s, soit environ deux fois plus de calcul ; demande un téléphone très rapide ; revient automatiquement à Standard 0,3 s s'il ne suit pas. « Algorithme de hauteur : FCPE » (plus léger que RMVPE) laisse plus de marge |
| Faible latence 0,2 s | Environ 0,2 s plus rapide que Standard : lance le modèle Standard toutes les 0,2 s, soit environ 50 % de calcul en plus ; pour les téléphones haut de gamme ; revient automatiquement à Standard 0,3 s |
| Pro 0,25 s | Environ 0,1 s plus rapide que Standard : lance le modèle Standard toutes les 0,25 s, soit environ 20 % de calcul en plus ; conseillé seulement pour les meilleurs téléphones ; revient automatiquement à Standard 0,3 s s'il ne suit pas |
| Standard 0,3 s | Latence la plus faible ; si le téléphone ne suit pas, le son se hache, et il **ne descend pas automatiquement d'un niveau** |
| Économie d'énergie 0,5 s | Environ 0,2 s de latence en plus, demande moins de calcul et chauffe moins |

> Descente automatique de niveau : en « Auto », si l'inférence prend sans cesse du retard (par exemple le téléphone chauffe et ralentit, ou l'application passe en arrière-plan et le processeur ralentit), l'application passe automatiquement au niveau Économie d'énergie 0,5 s pour éviter les coupures.
>
> Après la descente, l'application « essaie » le nouveau niveau pendant un moment pour voir si 0,5 s suit vraiment mieux : s'il est plus lent ou a plus de coupures, elle revient en arrière. Si vous parlez peu pendant l'essai (pas assez de parole continue pour comparer), elle revenait toujours en arrière auparavant ; désormais, elle vérifie d'abord si le niveau d'origine prenait déjà du retard avant l'essai (plus de la moitié des derniers blocs d'inférence dépassaient la durée d'un bloc, ou 3 coupures / blocs perdus ou plus dans la dernière minute avec plus d'un quart des blocs au-delà de la durée d'un bloc). Si oui, elle garde le niveau 0,5 s et ne revient pas en arrière.
>
> Une fois qu'une descente a réussi pendant une session, les changements faits ensuite dans « Avancé » qui demandent de recharger le modèle (par exemple les threads ou le calcul NEON fusionné) réutilisent le niveau 0,5 s au lieu de repartir de 0,3 s et de saccader un moment avant de redescendre ; toucher « Arrêter » pour finir la session (ou changer de voix) revient au choix du niveau d'après le résultat du test. Le journal les note comme « RVC_TIER_TRIAL action=KEEP reason=insufficient-speech-standard-overloaded » et « RVC_TIER_RESUME ».

**Seuil de silence** : le son sous ce niveau n'est pas envoyé au modèle (économise la batterie, retire le bruit de fond). Par défaut -60. Baissez-le si le premier mot est avalé ; montez-le si l'endroit est bruyant.

**Part de l'index (index)** : 0 désactive, 0,3 par défaut. Plus haut, la voix ressemble davantage à la voix visée, avec moins d'accent et moins de votre vraie voix qui transparaît, mais l'articulation peut devenir floue. Réglable seulement pour les voix importées avec un index de recherche `.index` ; sans lui, l'application indique « Cette voix n'a pas d'index ».

**Protection des consonnes sourdes** : 0–0,5, 0,33 par défaut, 0,5 désactive. Avec l'index activé, les attaques sans hauteur, les consonnes et les respirations utilisent moins de caractéristiques de l'index et gardent davantage les caractéristiques d'origine, ce qui réduit l'articulation floue et les respirations « chantées » avec une hauteur ; plus la valeur est petite, plus la protection est forte. Sans effet quand la part de l'index est à 0. Elle s'applique quand vous relâchez le curseur, sans rechargement. La « Protection des consonnes sourdes » de la conversion de fichiers est un réglage à part ; les deux ne s'influencent pas.

**Réduction du bruit d'entrée / réduction du bruit de sortie** (expérimental, désactivées toutes deux par défaut) : la réduction du bruit d'entrée supprime le bruit de fond constant (ventilateurs, ronflement électrique) avant qu'il n'atteigne le modèle, pour que le modèle ne le « chante » pas ; c'est particulièrement utile quand l'enregistrement passe par l'accessibilité et que la réduction de bruit du système ne s'applique pas. Sa méthode est soit « Débruitage IA », un petit réseau de neurones qui retire aussi le bruit du clavier et de la rue sans délai en plus, soit « Léger », qui ne retire que le bruit constant et demande moins de calcul. « Original conservé » laisse une partie du son non traité, pour que le souffle et les « s » doux restent complets. Si le téléphone est trop lent pour le débruitage IA, l'application revient d'elle-même à Léger. La réduction du bruit de sortie relance une réduction de bruit sur la voix modifiée pour retirer le souffle de synthèse, ce qui peut rendre le son légèrement étouffé. Les deux s'activent et se désactivent pendant le changement de voix. Elles sont différentes du « Mode de réduction de bruit » de « Réglages → Réglages du changement de voix » (annulation d'écho + suppression du bruit du système).

**Limite de l'index (à l'importation)** : le nombre maximal de vecteurs de recherche gardés à l'importation d'un `.index` : 10k (par défaut) / 30k / tous. Plus il y en a, plus la voix ressemble à la voix visée, mais plus elle utilise de mémoire (en v2, environ 30 Mo par tranche de 10k) ; « tous » est limité automatiquement par la mémoire de ce téléphone. Il n'affecte que les importations suivantes ; réimportez le `.index` pour qu'un changement prenne effet ; le message de fin d'importation indique combien ont réellement été gardés.

**Threads d'analyse / threads de synthèse** fixent le nombre de threads utilisés pour extraire les caractéristiques de la voix et pour synthétiser le son ; en dessous, l'application affiche « Le système signale N cœurs disponibles ». Avec les valeurs par défaut de 3 / 4, l'application les abaisse automatiquement selon les cœurs de ce téléphone (les deux ensemble pas plus que « grands cœurs + 1 »), vous n'avez donc généralement rien à changer. Si vous les changez à la main : les deux étapes tournent en même temps, donc **leur somme ne doit pas dépasser le nombre de grands cœurs**, sinon elles débordent sur les petits cœurs et ralentissent ; en cas de doute, touchez « Test de performance » pour comparer. Les valeurs réglées à la main sont utilisées telles quelles et ne sont plus ajustées automatiquement. Changer de niveau ou de threads pendant le changement de voix recharge le modèle, avec une pause de quelques secondes.

Sur les téléphones Dimensity, « IA → Test de performance » compare le processeur et NEON avec le même extrait vocal intégré. Les résultats sont enregistrés par voix, version du modèle et cœurs disponibles. Lancez le test avec le changement de voix arrêté. Les autres plateformes n'en ont pas besoin par défaut et l'ancien test fonctionne comme avant ; pour l'essayer, dépliez « Avancé → Expérimental » et touchez « Étalonnage CPU/NEON expérimental » sous « Expérimental : étalonnage CPU/NEON (inutile par défaut) » ; les résultats s'effacent au même endroit (sur les téléphones Dimensity, « Effacer l'étalonnage actuel » est sous « Test de performance »). Les premiers essais isolés servent seulement à trier ; le niveau final est choisi d'après la sortie continue, le retard de mixage en attente et le débit.

Un profil de test ne dépend que du niveau, des threads d'analyse / de synthèse, de « comparer les répartitions de cœurs au test », du vocodeur (y compris HuBERT sur NPU et le calcul NEON fusionné), de l'index activé ou non et de la version du modèle : changer l'un d'eux invalide le profil et recharge. Le seuil de silence, la part de l'index, le suivi du volume, le formant, le verrouillage de phase, la réduction de bruit, le filtre d'empreinte vocale / la mise au point vocale, l'annulation d'écho, la source d'enregistrement et l'algorithme de hauteur peuvent tous se régler pendant le changement de voix sans invalider le profil. Avec un profil de test, changer de voix pendant le changement de voix est aussi une bascule à chaud sans coupure : si la nouvelle voix n'a pas été testée, le profil actuel est réutilisé ; si elle l'a été et que le résultat diffère, elle fait une courte pause et recharge avec le nouveau profil. Mettre à jour l'application n'invalide pas les résultats du test ; seule une mise à jour du système ou un changement de version d'ONNX Runtime oblige à le relancer (exception : cette version a changé les règles du test, donc après la mise à jour l'ancien profil est invalidé une fois ; l'application vous le signale, et vous pouvez le relancer au besoin).

Le « Calcul NEON fusionné » sous « IA → Avancé → Expérimental » (utilisé avec « Moteur de calcul → Vocodeur ») est désactivé par défaut et généralement inutile. Il fusionne plusieurs étapes de synthèse en une, ce qui peut réduire un peu les saccades et légèrement la latence. Il s'applique quand « Auto » ou « NEON » est sélectionné, que l'appareil gère le FP16 et que la validation du son réussit. Il se replie quand l'appareil ne le gère pas ou que la validation échoue. La durée d'un bloc, le temps d'inférence et le temps de mixage en attente affichés dans l'interface sont indépendants ; la latence entre votre parole et la réception du son par l'application visée ne se mesure qu'avec des enregistrements des deux côtés.

La « Protection du début de phrase » sous « IA → Avancé → Expérimental » n'est affichée que sur les téléphones Snapdragon, désactivée par défaut et commune à toutes les voix (elle n'est pas mémorisée par voix). Essayez-la si la première phrase après un moment de silence est avalée : pendant le silence, le tampon de sortie garde un peu plus (environ le temps « analyse + synthèse » plus 70 ms, au plus la durée d'un bloc), pour qu'une première inférence tardive ne provoque pas de coupure. En contrepartie, la latence est un peu plus élevée quand vous recommencez à parler après un silence, au plus environ la durée d'un bloc. Effet immédiat ; « Rétablir les valeurs par défaut » la désactive. La fin de la ligne de journal « voice parameters » indique « first-phrase buffer guard=on » ou « =off ».

**Restauration des aigus** (expérimental, désactivée par défaut ; affichée seulement quand une voix clonée est sélectionnée) : les voix clonées sortent en 16 kHz et sonnent un peu ternes. Cette fonction ajoute les sons manquants au-dessus de 8 kHz.

- Elle a besoin de ses propres petits modèles : importez-les avec « Importer un modèle », voir **Réglages → Liens des modèles**. S'ils manquent, l'interrupteur vous dit lesquels.
- **Moteur** : Auto commence avec LavaSR puis passe à NovaSR, puis à un simple rééchantillonnage, si le téléphone ne suit pas. LavaSR sonne mieux ; NovaSR est très petit et léger.
- **Précision LavaSR** : Auto utilise int8 en direct et fp16 pour les enregistrements et les écoutes. Un changement prend effet au prochain démarrage ; l'interrupteur et le moteur prennent effet tout de suite.
- Latence en plus en direct : environ 0,1 s avec LavaSR int8, 0,2 s avec fp16, 0,02 s avec NovaSR.
- « Rétablir les valeurs par défaut » la désactive mais garde les modèles. « Supprimer les modèles de restauration des aigus » libère la place.

**Diagnostic de planification** (depuis la 2.1.1-alpha.31, sous « Avancé → Expérimental ») : pour étudier les saccades, une latence qui augmente ou une articulation dégradée ; en général, n'y touchez pas. **Snapdragon et Dimensity ont des valeurs par défaut différentes** :

| Élément | Par défaut sur Snapdragon, etc. (hors Dimensity) | Par défaut sur Dimensity |
| --- | --- | --- |
| Mode de planification | Auto → planification alpha.27 | Auto → planification PR #3 |
| Gestion du retard d'entrée | Désactivé | 3 blocs |
| Affecter l'inférence aux grands cœurs | Activé (s'applique avec la planification alpha.27) | Activé (normalement inutilisé avec la planification PR #3, laissé au système) |
| Objectif d'indice de performance plus strict (ADPF) | Désactivé (la cible est un bloc entier) | Activé (60 % de la durée d'un bloc) |
| Revenir à NEON quand le contrôle NPU échoue de peu | Désactivé | Activé (sur Dimensity, ne compte que si le vocodeur est réglé sur NPU) |

- **Mode de planification** : Auto / planification alpha.27 / planification PR #3. La « planification alpha.27 » est la même que dans la 2.1.1-alpha.27 : elle affecte l'inférence aux grands cœurs et attribue les threads selon les règles de l'alpha.27 ; quand le traitement ne suit pas, elle jette ce bloc et met du silence à la place (la latence ne s'accumule pas) ; elle n'utilise pas de profils de test ; le côté injection ne fait ni la coupe des silences d'enregistrement ni la mise en tampon au démarrage de la PR #3. La « planification PR #3 » est l'optimisation pour Dimensity : elle laisse la planification au système, utilise le profil du test combiné, gère le retard d'enregistrement et la mise en tampon au démarrage, et protège contre la surcharge. Dans les alpha.28–30, Snapdragon utilisait aussi certains changements de la PR #3, et des utilisateurs ont signalé plus de latence et une articulation moins bonne sur Snapdragon ; depuis l'alpha.31, Snapdragon revient donc par défaut à la planification alpha.27. Changer le mode de planification recharge le modèle ; après le passage à la planification alpha.27, le « Test de performance » Dimensity revient aussi à l'ancien test et le profil de test n'est plus utilisé (il n'est pas supprimé, et resservira quand vous reviendrez à la planification PR #3).
- **Gestion du retard d'entrée** : que faire quand l'inférence ne suit pas et que l'enregistrement s'accumule. Désactivé = ne rien faire (comportement alpha.27 ; avec la planification PR #3, la latence peut continuer d'augmenter). 1,5 bloc / 3 blocs = quand le retard dépasse 1,5 / 3 blocs, comprimer d'abord les pauses entre les phrases en attente (seules les pauses sous le seuil de silence et de plus de 0,2 s sont retirées, en gardant 60 ms à chaque bout), et seulement s'il dépasse encore la limite, jeter le plus ancien segment de parole (avec un très court fondu de sortie et d'entrée à la jointure). Si le seuil de silence reste à -60 dB et qu'il y a du bruit de fond, les pauses sont souvent au-dessus du seuil et ne peuvent pas être comprimées ; seuls des segments de parole peuvent alors être jetés ; régler le seuil de silence entre -45 et -40 dB permet la compression des pauses.
- **Affecter l'inférence aux grands cœurs**, **ADPF**, **revenir à NEON quand le contrôle NPU échoue de peu** : voir les éléments ci-dessous. Leurs valeurs par défaut suivent « le mode de planification réellement en vigueur » : par exemple, forcer la « planification PR #3 » sur Snapdragon fait prendre à ceux de ces éléments que vous n'avez pas modifiés les valeurs par défaut de la colonne Dimensity. « Rétablir les valeurs par défaut » les remet ensemble sur auto et sur les valeurs par défaut de ce téléphone.

**Affecter l'inférence aux grands cœurs (comparer les répartitions de cœurs au test)** (auparavant « Affecter l'inférence aux grands cœurs » ; même réglage, son état est donc conservé à la mise à jour ; activé par défaut) fait deux choses. En usage normal (sans profil de test) : activé, l'inférence est affectée aux grands cœurs, comme dans l'alpha.27 et avant, ce qui réduit les saccades dues au passage sur les petits cœurs ; prend effet au prochain démarrage du changement de voix. Avec la planification PR #3 (par défaut sur Dimensity), cela reste normalement laissé au système (avec un ajustement automatique à part). Dans les alpha.28 et alpha.29, cette étape ne prenait pas effet ; elle a été rétablie. Pendant le test : seulement s'il est activé, le test (Dimensity) et l'« Étalonnage CPU/NEON expérimental » comparent aussi « fixé sur les cœurs les plus rapides », « analyse et synthèse sur des cœurs séparés » et la planification du système ; les téléphones non Dimensity ajoutent aussi « l'affectation habituelle aux grands cœurs » comme candidate (le profil mesuré n'est donc pas pire que d'habitude), et la plus stable est enregistrée dans le profil de test ; avec un profil de test, son attribution des cœurs est utilisée. Désactivé, tout est laissé à la planification du système et les profils de test existants ne s'appliquent plus. Quand on ne peut pas distinguer grands et petits cœurs (par exemple sur des puces n'ayant que des cœurs performants), la planification du système est aussi utilisée.

**Vocodeur** : comment tourne la dernière étape du synthétiseur.

| Option | Description |
| --- | --- |
| Auto (par défaut) | Mesure les options processeur (et le NPU, si son composant est installé) et choisit la plus rapide |
| ORT | Exécute tout le graphe avec ONNX Runtime sur le processeur ; meilleure compatibilité |
| NEON | Noyaux natifs fp16 ; demande un processeur avec les instructions demi-précision ARMv8.2 |
| NPU | Confie le travail au NPU Snapdragon ; chaque voix doit être compilée à la première utilisation, et en cas d'erreur il revient automatiquement au processeur. Sur les téléphones Dimensity, c'est le NPU Dimensity, voir ci-dessous. Affiché seulement sur ces deux familles |
| GPU (cette version) | Confie le travail à la puce graphique via OpenGL ES 3.1, que possèdent presque tous les téléphones depuis environ 2016. Aucun téléchargement en plus, toutes les familles de puces. Revient automatiquement au processeur en cas d'erreur |

**Processeur, GPU et NPU ensemble** (cette version) : la voix IA a trois tâches : comprendre votre parole, mesurer sa hauteur et fabriquer la nouvelle voix. Les deux premières et la troisième tournent toujours en même temps. Les confier à des processeurs différents évite qu'elles se ralentissent : par exemple, le NPU comprend la parole pendant que le processeur mesure la hauteur, et le GPU fabrique la voix.

- **Utiliser le processeur (CPU) / la puce graphique (GPU) / la puce IA (NPU)** : trois interrupteurs, tous activés au départ. Désactivé signifie jamais utilisé. Ce que votre téléphone n'a pas est grisé et ignoré. Le processeur ne peut pas être totalement écarté : la hauteur et la première moitié de la voix en ont toujours besoin, et il prend le relais quand autre chose échoue.
- **Utiliser processeur, GPU et NPU ensemble** : règle tout de suite le partage ci-dessus, avec ce que votre téléphone possède.
- **Mesurer la hauteur en même temps** : la hauteur n'attend plus l'analyse de la parole. Plus rapide sur les téléphones avec beaucoup de cœurs rapides, plus lent sur ceux qui en ont peu. Quand l'analyse est sur le NPU, c'est toujours le cas.

Sur les téléphones Dimensity, le NPU prend en charge l'analyse de la parole et la hauteur. Le test de performance ne l'essaie là qu'une fois activé, car le premier démarrage prend jusqu'à 40 secondes et 1,2 Go de stockage.

Tout utiliser n'est pas toujours le plus rapide : une petite puce graphique peut être plus lente que le processeur, et plus de processeurs font chauffer le téléphone. Laissez donc le **Test de performance** décider. Il essaie ORT, NEON, GPU et NPU un par un, trouve la meilleure façon de partager le travail pour votre puce graphique, fait tourner les deux moitiés de l'IA en même temps comme en usage réel, vérifie si la hauteur doit attendre, puis essaie différents nombres de threads processeur. La combinaison la plus rapide dont le son est correct est enregistrée. Il mesure au lieu de se fier à la marque : il marche donc pour toutes les familles de puces : Snapdragon, Exynos, Dimensity, Helio, Kirin et Unisoc. Sur les téléphones Dimensity et Helio, le test CPU/NEON décrit plus haut suit quand le GPU ne l'emporte pas. « Auto » sans test de performance n'essaie jamais le GPU.

| Puces à partir de 2022 | Processeur | GPU | NPU |
| --- | --- | --- | --- |
| Snapdragon 8 Gen 1 et plus récents, 7 Gen 1 et plus récents, 7s Gen 2, 6 Gen 1 | oui | oui | oui, avec le composant de Qualcomm (testé seulement sur le 8 Gen 3) |
| Autres Snapdragon | oui | oui | non |
| La plupart des Dimensity 7000, 8000 et 9000 | oui | oui | oui, rien à importer (mesuré sur les 9400 et 9500 ; sur le 8300, le logiciel du fabricant de la puce a planté, et l'application reste alors sur le processeur) |
| Helio | oui | oui | non |
| Exynos, Kirin, Unisoc | oui | oui | non : il faut les outils propres à leurs fabricants |

La partie GPU a été vérifiée par rapport au calcul exact sur un PC, mais pas encore sur des téléphones.

La première fois que chaque voix utilise le GPU, le son obtenu est comparé au calcul exact. Le calcul rapide en demi-précision est essayé d'abord, puis la pleine précision ; sous 20 dB, le GPU n'est pas utilisé pour cette voix. Un téléphone dont le pilote graphique plante pendant cette vérification a droit à un essai de plus ; après un second plantage, il attend la prochaine mise à jour du système. Si vous avez choisi le GPU, il est utilisé tant qu'il demande au plus 80 % du temps disponible, même si le processeur seul serait plus rapide. S'il n'est pas utilisé, l'onglet Téléphone indique pourquoi pendant que la voix IA tourne.

La première fois que chaque voix utilise le NPU, le son obtenu est comparé une fois au modèle d'origine (validation). S'il diffère trop (sous 15 dB), le NPU n'est pas utilisé et l'application revient au processeur comme avant ; s'il diffère légèrement (15–20 dB) et que « Revenir à NEON quand le contrôle NPU échoue de peu » est activé (dans le diagnostic de planification ; activé par défaut avec la planification PR #3, désactivé avec la planification alpha.27), NEON est essayé d'abord : si le chargement montre qu'il peut suivre (temps de synthèse de 75 % au plus de la durée d'un bloc), NEON est utilisé, avec un son presque identique au modèle d'origine mais plus de charge processeur ; seulement s'il ne peut pas suivre, le graphe complet ORT est utilisé. Dans les deux cas, une ligne d'aide en plus apparaît sous la ligne d'état ; avec le graphe complet ORT, elle indique « La qualité sonore peut baisser ».

**Objectif d'indice de performance plus strict (ADPF)** (dans le diagnostic de planification ; désactivé par défaut avec la planification alpha.27, activé avec la planification PR #3) : pendant le changement de voix, l'application dit au système « dans quel délai chaque bloc d'inférence doit finir », et le système ajuste la fréquence du processeur en conséquence. Activé, la cible est de 60 % de la durée d'un bloc (180 ms en Standard) : le système risque moins de baisser la fréquence parce qu'« il reste de la marge », et il en reste quand le téléphone chauffe ; le désactiver rétablit l'ancienne cible d'un bloc entier (300 ms), ce qui peut économiser de la batterie mais prend plus facilement du retard. Effet immédiat, sans incidence sur le profil de test. Aucun effet sur les systèmes antérieurs à Android 12.

**Algorithme de hauteur** : RMVPE (par défaut) ou FCPE.

| Option | Description |
| --- | --- |
| RMVPE (par défaut) | Le plus stable, et celui avec lequel la plupart des voix RVC ont été entraînées |
| FCPE | Extraction de la hauteur plus rapide (mesurée sur PC à environ 1/4 de RMVPE ; sur téléphone, on attend 25–40 ms de gagnées par bloc), le modèle ne pèse qu'environ 15 Mo et démarre plus vite ; il juge la hauteur un peu différemment de RMVPE, certaines voix peuvent donc sonner un peu autrement (contour de la hauteur, souffle) ; revenez à RMVPE si cela ne vous plaît pas |

FCPE a besoin de son modèle (environ 15 Mo, licence MIT, issu de [CNChTu/FCPE](https://github.com/CNChTu/FCPE), converti en ONNX et quantifié par MicMask). Dans la version hors ligne, importez `fcpe_q8.onnx` avec « Importer un modèle » ; en attendant, RMVPE est utilisé. *(La version en ligne le télécharge depuis les dépôts de **Réglages → Dépôt de modèles**, comme les modèles de base HuBERT / RMVPE : le dépôt officiel le fournit ; avec plusieurs dépôts, le plus haut est essayé d'abord, puis le suivant ; après le téléchargement, son intégrité est vérifiée et il n'est stocké que sur le téléphone.)* Si vous n'en voulez plus, touchez « Supprimer le modèle FCPE » (retour à RMVPE). Changer pendant le changement de voix prend effet immédiatement, sans pause ni rechargement de la voix ; si le modèle a été ajouté pendant le changement de voix, l'application le transmet d'abord au processus d'injection puis bascule. Si le modèle FCPE manque ou ne se charge pas, RMVPE est utilisé automatiquement et le journal le signale. Cela ne concerne que le changement de voix en temps réel (y compris « enregistrer puis lire » et la conversion pour l'autre appareil de Link) ; la conversion de fichiers utilise toujours RMVPE.

**Vocodeur NPU sur Dimensity** (en test ; Android 12 et plus récent) : choisissez « NPU » comme vocodeur. Rien à importer. La première fois qu'une voix est utilisée, l'application construit et compile son modèle sur le téléphone (environ 5 secondes) et compare le son à l'original, selon les mêmes règles que sur Snapdragon. Ensuite, il se charge en moins d'une seconde. Si la construction, la compilation ou le premier essai échoue, NEON est essayé, et ORT si NEON ne marche pas ou n'est pas plus rapide ; la ligne d'état indique lequel est utilisé et finit par « (vocodeur NPU inutilisable) ». Un essai raté est retenté une fois après chaque mise à jour de l'application. « Auto » ne choisit jamais le NPU Dimensity.

**HuBERT / hauteur sur NPU** (désactivé par défaut, en test) : confie au NPU l'analyse de la parole (HuBERT) et, avec RMVPE comme algorithme de hauteur, la plus grande partie de la mesure de la hauteur. Le premier démarrage prépare les modèles sur le téléphone :

| | Snapdragon | Dimensity |
| --- | --- | --- |
| Il faut | le composant NPU, voir ci-dessous | rien |
| Premier démarrage | environ 10–40 s | environ 10–40 s (13 s sur un 9400+, 36 s sur un 9500) |
| Stockage | environ 400 Mo | environ 1,2 Go |

Il n'y a aucun son pendant ce temps et la ligne d'état indique que le modèle NPU est en préparation. Ensuite, il se charge en une seconde environ. Si le résultat diffère trop de celui du processeur, ou si le NPU est nettement plus lent, le travail reste sur le processeur. Sur quelques téléphones, le NPU met parfois des secondes pour un bloc : l'application passe alors sur le processeur, réessaie le NPU une fois à votre prochain démarrage, et reste sur le processeur si cela se reproduit. Si les mots dits juste avant la touche appuyer-pour-parler se perdent, comparez avec cet interrupteur désactivé. Vous pouvez arrêter ou quitter l'application entre-temps : elle reprendra la prochaine fois. C'est seulement si la préparation du modèle fait planter le processus vocal deux fois de suite que l'application retient que ce téléphone ne sait pas le faire.

**Composant NPU** : l'accélération NPU demande le moteur d'exécution QNN de Qualcomm. Il est publié sous la licence propre de Qualcomm, ne fait pas partie du code libre de MicMask et n'est pas livré avec l'APK. Dans la version hors ligne, téléchargez vous-même `qnn-runtime-2.42.0.aar` depuis Maven Central sur un autre appareil, copiez-le sur le téléphone et ajoutez-le avec « Importer un modèle » : l'application décompresse les fichiers pour l'architecture de votre téléphone et vérifie chacun d'eux avec sa somme de contrôle fixée. *(La version en ligne affiche la licence de Qualcomm à la première utilisation et, après votre accord, télécharge le paquet officiel depuis Maven Central ou un miroir local, avec reprise des téléchargements.)* Le composant est stocké dans `Android/data/com.taocrypt.micmask/files/qnn-<version>-<arch>` ; si une application de nettoyage supprime ce dossier et qu'il ne peut pas être recréé, l'application indique « Impossible de créer le dossier du composant NPU » avec la raison donnée par le système ; redémarrez le téléphone et réessayez (en mode autorisation système, il est plutôt stocké dans le dossier interne de l'application). Si le composant est supprimé, « Non installé » réapparaît quand vous revenez dans l'application.

**Suivi du volume** (expérimental, désactivé par défaut) : le volume de la voix modifiée suit celui de votre vraie voix, donc parler doucement donne aussi un son doux. 0 désactive ; plus haut, il suit votre voix de plus près ; aux réglages élevés, le volume général peut baisser, associez-le alors au gain de volume.

**Formant** (expérimental, 0 par défaut) : garde la hauteur et change seulement l'épaisseur ou la finesse de la voix. Vers la droite, plus fine et plus brillante ; vers la gauche, plus épaisse et plus grave ; plage ±6. Effet pendant que vous faites glisser, sans rechargement.

**Méthode des formants** (sous le curseur, PSOLA par défaut) :

- **PSOLA** (par défaut) : ne traite que les parties voisées, ne coûte presque rien au processeur et n'ajoute pas de latence ; les consonnes sourdes (s, ch, f, etc.) sont inchangées.
- **Enveloppe (expérimental)** : estime toute l'enveloppe spectrale (la forme du conduit vocal) et la déplace d'un bloc, en décalant seulement les formants et pas la hauteur ; les consonnes sourdes changent aussi, la voix sonne donc plus cohérente. Le prix : plus de calcul processeur (des dizaines de transformées en plus par bloc de 0,3 s ; le temps sur de vrais appareils reste à mesurer) et environ 30 ms de latence en plus (déjà comptées dans la « Latence ~ » de la ligne d'état). Elle ne fait rien et n'ajoute aucune latence quand le formant est à 0. En cas de saccades ou de coupures, revenez à PSOLA pour comparer. Le changement prend effet immédiatement, sans rechargement.

**Verrouillage de phase** (expérimental, désactivé par défaut) : aligne la phase de chaque segment synthétisé à son début et à sa fin, ce qui réduit les légers « clics » entre les blocs. Changer recharge le modèle ; la première activation pour chaque voix réécrit une fois le modèle sur le téléphone.

### Portée

Emplacement : **Réglages → Réglages du changement de voix → Portée** (non modifiable pendant le changement de voix).

- **Détection automatique** (par défaut sur les nouvelles installations) : toute application qui commence à enregistrer (appels vocaux, messages vocaux, discussion vocale de jeu, reconnaissance vocale, etc.) reçoit la voix modifiée ; inutile de choisir des applications. L'enregistrement de MicMask lui-même est exclu.
- **Manuel** : seules les « Applications cibles » sélectionnées reçoivent la voix modifiée. Touchez « Applications cibles » pour les cocher dans une liste ; vous pouvez chercher, trier par nom / date d'installation et afficher les applications système. Les applications d'un profil cloné ou professionnel sont listées à part, par exemple « WeChat (clone 999) », pour ne cocher que celle que vous voulez (jusqu'à 64). Sans application sélectionnée, vous n'avez qu'un aperçu local.

### Autres interrupteurs des réglages du changeur de voix

Emplacement : **Réglages → Réglages du changement de voix**.

- **Source d'entrée** : Auto (utilise le micro du casque quand un casque filaire / USB est branché) / micro intégré / micro du casque / Casque Bluetooth.
  - Quand « Casque Bluetooth » est sélectionné, le système met le casque en **mode appel** : pendant ce temps, les vidéos et la musique lues sur le téléphone passent en **mono** (gauche et droite mélangées) et la qualité baisse nettement (les appels Bluetooth ne sont qu'à environ 16 kHz). C'est une limite du protocole d'appel Bluetooth. Un avis l'explique à la première sélection. **Conseil : utilisez le micro intégré en entrée et le casque seulement pour écouter.**
  - **Utiliser seulement si nécessaire** (affiché seulement avec Casque Bluetooth sélectionné, désactivé par défaut) : activé, la liaison d'appel Bluetooth n'est prise que pendant qu'une application visée enregistre ; 3 secondes après la fin de son enregistrement, elle est libérée et les vidéos / la musique repassent en stéréo. Quand l'application visée ouvre le micro, le micro intégré assure d'abord, puis après environ 0,5–1,5 s, une fois la liaison Bluetooth établie, il passe au micro Bluetooth : **le tout début de l'appuyer-pour-parler est donc le son du micro intégré** ; certains casques émettent aussi un son ou coupent brièvement les médias au changement. Activez-le si vous regardez souvent des vidéos pendant le changement de voix ; laissez-le désactivé si vous envoyez surtout des messages vocaux en appuyer-pour-parler et voulez que le début vienne aussi du micro du casque.
  - Si Casque Bluetooth est sélectionné mais qu'il n'est pas connecté / qu'aucun micro Bluetooth n'est trouvé, l'application utilise une autre source pour cette session et ferme la liaison d'appel ouverte pour le Bluetooth (pour que le casque ne reste pas bloqué en mode appel).
- **Mode de réduction de bruit** : activé = annulation d'écho + suppression du bruit (enregistrement d'appel) ; désactivé = micro brut, priorité à la qualité. Changer pendant le changement de voix le redémarre.
- **Enregistrement compatible** : sur certains téléphones, l'enregistrement de MicMask échoue, et l'enregistrement compatible est alors activé automatiquement ; activer cet interrupteur utilise toujours la méthode compatible. Essayez-le si vous voyez « aucune donnée du micro après le démarrage du changement de voix ».
- **Retour audio en direct** : envoie la voix modifiée dans le casque. **Par le haut-parleur, cela siffle ; mettez un casque** ; l'activer sans casque demande d'abord une confirmation.
  - **Volume du retour** (affiché quand le retour est activé) : 0–100 % par pas de 1 %. Il change seulement le volume auquel vous vous entendez, pas ce que les autres entendent, et « Rétablir les valeurs par défaut » ne le touche pas.
- **Interrupteur de la fenêtre flottante** : voir [Fenêtre flottante](#fenêtre-flottante).

### Jamais ma vraie voix (cette version)

Emplacement : **Réglages → Réglages du changement de voix → Jamais ma vraie voix**. Choisissez les applications qui ne doivent jamais entendre votre vraie voix. Tant qu'elles ne reçoivent pas votre voix transformée, elles n'entendent que du silence : si vous oubliez de lancer le changement de voix, s'il plante ou si vous l'arrêtez pendant un appel.

1. Shizuku ou ROOT doit fonctionner, comme pour le changement de voix lui-même.
2. Cochez les applications. Sous chacune, vous voyez ce qu'elle entend en ce moment : du silence ou votre voix transformée.
3. Lancez le changement de voix avant ou pendant l'appel. L'application retrouve le micro dès que la voix transformée lui parvient, et le perd avant que le changement de voix s'arrête.

Si la protection est perdue pendant que le changement de voix tourne, MicMask active **Muet**, vibre et vous le dit. Si vous voyez **Protection impossible**, cette application peut entendre votre vraie voix.

À savoir :

- **Après un redémarrage du téléphone, il n'y a pas de protection** tant que vous n'avez pas ouvert MicMask avec Shizuku ou ROOT en marche. Android remet les autorisations du micro à chaque démarrage.
- Les appels téléphoniques normaux ne sont pas protégés : les applications de téléphone et d'urgence ne sont jamais touchées, pour que vous puissiez toujours appeler à l'aide.
- En mode normal et avec le câble vers un autre téléphone, les applications choisies n'entendent que du silence.
- Décochez toutes les applications avant de désinstaller MicMask. Si vous avez oublié, elles restent muettes : désactivez puis réactivez leur autorisation du micro dans les réglages d'Android.
- La fonction n'a pas encore été essayée sur un vrai téléphone. Testez-la une fois : cochez une application, laissez le changement de voix arrêté et enregistrez-y un message vocal. Le message doit être muet.

### Qualité d'enregistrement (cette version)

Emplacement : **Réglages → Qualité d'enregistrement**. S'applique à « enregistrer puis lire » et aux enregistrements sauvegardés ; le changement de voix en direct tourne toujours à 48000 Hz.

- **Traitement du micro** : Standard (par défaut), Appel (réduit le plus le bruit), Reconnaissance vocale ou Brut (sans traitement). Si les enregistrements contiennent du souffle ou des parasites, essayez **Appel** ; Brut est le plus bruité.
- **Fréquence d'échantillonnage** : de 16000 à 48000 Hz (48000 par défaut). **Profondeur de bits** : 8 bits, 16 bits, 24 bits ou 32 bits flottants, pour les enregistrements et les fichiers WAV sauvegardés. Si le téléphone ne peut pas enregistrer avec un réglage, le plus proche qui fonctionne est utilisé.
- **Profondeur de bits en direct** (cette version) : 16 bits (par défaut) ou 8 bits, pour la voix que les autres entendent en direct, dans tous les modes. En 8 bits, le son est granuleux et les sons très faibles disparaissent. 24 et 32 bits ne sont pas proposés, car MicMask transmet son son aux autres applications en 16 bits.
- **Débit M4A** : de 64 à 256 kbps, utilisé quand vous exportez en M4A.

### Reconnaissance d'empreinte vocale

Emplacement : **Réglages → Empreinte vocale**. La mise au point vocale fonctionne dans tous les modes en direct et avec « enregistrer puis lire », le filtre d'empreinte vocale seulement avec le changement de voix par IA en temps réel. Choisissez l'un des trois modes : Désactivé (par défaut) / Filtre d'empreinte vocale / Mise au point vocale (Alkove). *(Dans la version hors ligne, le modèle d'empreinte vocale et les fichiers Alkove s'ajoutent avec « Importer un modèle ».)*

- **Mise au point vocale** : retire du micro les personnes proches et les bruits de fond avant tout autre traitement, et ne laisse que votre voix. Enregistrez d'abord votre empreinte vocale (environ 8 secondes, dans un endroit calme) : sans cela, elle garde la voix la plus proche et la plus forte. Elle a besoin des trois fichiers `.alk` (4,5 Mo en tout) et ajoute environ 0,07 s de délai en mode de base et Parole. Si le téléphone est trop lent pour elle ou s'il manque un fichier, le son passe sans filtrage et la ligne d'état le signale. La conversion de fichiers ne l'utilise pas.
- **Filtre d'empreinte vocale** : enregistrez d'abord votre empreinte vocale (environ 10 secondes ; l'enregistrer pendant le changement de voix est plus précis, car cela utilise le même trajet audio que le changement de voix réel). Ensuite, chaque passage de parole est comparé à votre empreinte : au-dessus du **Seuil de passage**, il est considéré comme le vôtre et modifié normalement ; sous le seuil d'atténuation (seuil de passage − 0,07), il est considéré comme celui d'une autre personne et la voix modifiée est baissée de 20 dB ; entre les deux, la décision précédente est conservée, et après que vous avez fini de parler, le son passe encore 0,7 s.
- **Seuil conseillé** : votre propre ressemblance varie beaucoup selon le téléphone et l'endroit (sur certains téléphones, la vôtre n'est que de 0,4–0,6). Après l'enregistrement, gardez le filtre activé et parlez normalement ; quand 20 ressemblances de votre propre parole sont recueillies, un « Seuil conseillé » apparaît sous le seuil de passage : le bas de ces ressemblances (le 10e centile) moins 0,05, arrondi à 0,05 vers le bas, entre 0,25 et 0,70. Seul un toucher sur « Appliquer » remplace le seuil par la suggestion ; **votre seuil n'est jamais changé automatiquement** ; quand il a déjà la valeur suggérée, « Appliqué » s'affiche. La suggestion n'est calculée qu'à partir des 120 premières ressemblances après l'enregistrement : si d'autres personnes ont beaucoup parlé pendant ce temps, elle sera basse ; si elle atteint le plancher de 0,25, votre propre ressemblance est faible dès le départ, et il vaut mieux réenregistrer avec le changement de voix activé, dans l'endroit que vous utilisez d'habitude. Réenregistrer recalcule la suggestion.
- Si vos propres mots sont souvent atténués : regardez s'il y a un seuil conseillé et appliquez-le, ou baissez le seuil de passage à la main. Si la voix d'autres personnes passe : montez-le.

---

## Importer des voix

MicMask est **livré sans aucun modèle de voix**. Il y a quatre façons d'en obtenir :

### 1. Télécharger depuis un dépôt de modèles (recommandé)

*(Absent de la version hors ligne ; utilisez la méthode 2 ou 3.)* Voir la section précédente. Les voix d'un dépôt sont déjà converties dans un format en continu adapté à l'inférence en temps réel sur un téléphone ; elles marchent dès le téléchargement et sont les plus rapides.

### 2. Importer un .pth RVC directement sur le téléphone (avec éventuellement un .index)

Pour les cas où vous n'avez que les fichiers `.pth` (et `.index`) produits par l'entraînement RVC.

1. Placez sur le téléphone le `.pth` et son fichier `.index` correspondant.
2. Dans **Voix → Voix IA**, touchez « Importer un modèle » et **sélectionnez à la fois le `.pth` et le `.index`** dans le sélecteur de fichiers (appui long pour en choisir plusieurs).
3. L'application construit deux voix en temps réel sur le téléphone, « niveau Standard » et « niveau Économie d'énergie », et convertit le `.index` en un index de recherche compact (10k entrées gardées par défaut ; passez à 30k ou à tous avec « Limite de l'index » dans « Avancé » sur la page IA). Cela prend en général de quelques dizaines de secondes à une ou deux minutes ; ne quittez pas l'application pendant ce temps.

Vous pouvez aussi utiliser « Partager » ou « Ouvrir avec » sur un fichier `.pth` dans QQ / WeChat / un gestionnaire de fichiers et choisir « Importer dans MicMask » (voir [Partager et Ouvrir avec](#partager-et-ouvrir-avec)).

Ce qui est pris en charge et les limites :

- RVC v1 / v2 et les fréquences d'échantillonnage 32k / 40k / 48k sont pris en charge ; **le modèle doit avoir la hauteur (f0)**.
- Les modèles sans hauteur et les structures inhabituelles (comme des taux de suréchantillonnage personnalisés) sont signalés comme non pris en charge.
- Les modèles entraînés avec Applio s'importent directement, y compris ceux à un seul locuteur. Seul le vocodeur **HiFi-GAN** fonctionne ; les modèles entraînés avec MRF HiFi-GAN ou RefineGAN sont signalés comme non pris en charge et devraient être réentraînés avec HiFi-GAN.
- Si le `.pth` était dans un `.zip`, décompressez-le d'abord.
- Les téléphones avec peu de mémoire peuvent aussi importer, car l'application garde les résultats intermédiaires dans des fichiers temporaires. Si elle indique quand même que la mémoire est insuffisante, fermez d'autres applications et réessayez.
- Les anciens fichiers `.pth` (format non zip) doivent d'abord être réenregistrés sur un PC avec une version récente de PyTorch.
- Cela marche sans `.index`, mais la « Part de l'index » ne peut pas être réglée. Quand vous importez un `.index` seul, son nom de fichier doit contenir le nom de la voix pour que l'application sache à quelle voix il appartient.

Les **fichiers complémentaires** s'importent de la même façon, avec « Importer un modèle » : les modèles de base HuBERT / RMVPE, le modèle de hauteur FCPE (`fcpe_q8.onnx`), le modèle d'empreinte vocale, les fichiers de mise au point vocale Alkove (`.alk`), les fichiers de clonage de voix, les fichiers de restauration des aigus et le moteur NPU (`qnn-runtime-2.42.0.aar`). **Réglages → Liens des modèles** donne l'adresse web de chacun, à copier dans un navigateur, avec les étapes pour l'ajouter. Les gros fichiers livrés en morceaux (`….onnx.p000`, `.p001` …) sont réassemblés par l'application : sélectionnez ensemble tous les morceaux d'un fichier.

### 3. Importer un zip de modèle ou un ONNX

- **Zip de modèle / .onnx en continu** : modèles en continu convertis sur un PC avec `tools/convert_rvc.py` du projet (noms de fichiers comme `<voice>_stream_qdq.onnx`, `<voice>_stream_b50_qdq.onnx`), rassemblés dans un zip ou sélectionnés directement. C'est le format le plus rapide et le plus conseillé.
- **ONNX compatible** : les ONNX RVC exportés par le voice-changer de w-okada s'importent aussi directement ; la voix reçoit une étiquette « Mode compatibilité ». C'est le modèle d'origine à segment entier, **bien plus lent que la version en continu** : utilisable pour « enregistrer puis lire », mais en temps réel conseillé seulement sur des téléphones très performants. Il est conseillé de le convertir en version en continu avec `convert_rvc.py`.

- **Fichier de départ** (cette version) : un zip d'environ 200 Mo avec les modèles de base (HuBERT, RMVPE, FCPE) et le kit temps réel pour les voix clonées, pour ne pas avoir à rassembler les fichiers un par un. Son lien se trouve sur la page IA tant que des fichiers manquent, et dans **Réglages → Liens des modèles**. Téléchargez-le avec un navigateur, touchez « Import manuel » et choisissez le zip tel quel. Ajoutez ensuite une voix.

### 4. Cloner une voix à partir d'un enregistrement

Emplacement : **Voix → Voix IA → Plus → Extraire une voix**. Cette fonction crée une voix à partir de 5 à 10 secondes de parole, sans aucun entraînement. Le moteur s'appelle MeanVC2 et il est expérimental.

**Une seule fois : ajoutez les fichiers.** Le [fichier de départ](#3-importer-un-zip-de-modèle-ou-un-onnx) en contient cinq. Il vous faut six fichiers : le kit temps réel (5 fichiers, 74 Mo) et l'encodeur vocal (`speaker.int8.onnx`, 369 Mo). Les adresses sont dans **Réglages → Liens des modèles**. Sur la page « Extraire une voix », lisez l'avertissement, cochez la case, touchez « Accepter et choisir le fichier » et sélectionnez les six fichiers ensemble. Chaque fichier est vérifié avec sa somme de contrôle officielle.

**Pour chaque voix :**

1. Touchez « Enregistrer » et parlez pendant 5 à 10 secondes, ou touchez « Choisir un audio » pour prendre un enregistrement (wav, m4a, mp3 … ; seule sa première minute est utilisée). Il faut au moins 3 secondes de parole. « Enregistreur flottant » ouvre une petite fenêtre par-dessus les autres applications, qui enregistre le micro ou, à partir d'Android 10, le son que joue une autre application ; certaines applications le bloquent et vous n'obtenez alors que du silence.
2. « Écouter » joue un exemple intégré avec la nouvelle voix.
3. Donnez-lui un nom et touchez « Enregistrer comme voix ». Elle apparaît sous « Voix locales » avec la mention « MeanVC2 ». Sélectionnez-la et touchez « Démarrer ».

| | Voix clonée (MeanVC2) | Voix entraînée (RVC) |
| --- | --- | --- |
| Il vous faut | 5 à 10 s de parole | un modèle entraîné |
| Ressemble à la personne | moins | plus |
| Chant | non | oui |
| Latence et charge | plus faibles | plus élevées |

- La hauteur s'adapte toute seule à la nouvelle voix : laissez « Décalage de hauteur » à 0.
- Elle fonctionne en direct, avec « Appuyer pour parler » et en mode enregistrer puis lire. La conversion de fichier demande toujours une voix RVC.
- Pour un son plus clair, activez « Restauration des aigus », voir [Paramètres avancés](#paramètres-avancés).
- L'encodeur vocal ne sert qu'à créer des voix : « Supprimer l'encodeur vocal » libère 369 Mo, et vos voix enregistrées continuent de fonctionner. Une voix clonée ne pèse que quelques Ko ; partagez-la comme n'importe quelle autre voix.
- Ne clonez que votre propre voix, ou la voix d'une personne qui a donné son accord.

| Méthode | Vitesse | Index | Recommandation |
| --- | --- | --- | --- |
| Téléchargement depuis un dépôt (version en ligne) | La plus rapide | Dépend du dépôt | ★★★ |
| Import d'un .pth (+ .index) sur le téléphone | Rapide (quantifié sur le téléphone) | Pris en charge | ★★★ |
| Zip de streaming / .onnx converti sur un PC | La plus rapide | Dépend de son inclusion lors de la conversion | ★★ |
| Clonage à partir d'un enregistrement (MeanVC2) | Rapide | Non utilisé | ★★ |
| ONNX compatible (w-okada) | Lente | Non pris en charge | ★ |

> N'importez que votre propre voix ou des modèles que vous avez le droit d'utiliser ; voir [Avertissement et licences des modèles](#avertissement-et-licences-des-modèles).

---

## Changeur de voix de base et carte son

### Changeur de voix de base

Emplacement : barre du bas **Voix** → passez sur **Voix de base** en haut. Changement de hauteur à faible latence et effets de caractère de voix ; aucun modèle d'IA n'est nécessaire et le téléphone est peu sollicité.

- **Préréglages de voix** : Original, Homme→Femme, Petite fille, Femme mûre, Femme→Homme, Homme mûr, Monstre, Robot, Téléphone. Cette version ajoute Femme naturelle, Homme naturel, Enfant, Personne âgée, Joyeux, Triste, En colère, Chuchotement, Robot métallique et Radio, les personnages et les lieux, des voix naturelles homme → femme (douce, claire, alto, jeune femme) et sept reines (Reine, Reine du drame, Reine des glaces, Reine royale, Méchante reine, Reine adorable, Reine à la voix rauque). Les voix homme → femme amènent votre hauteur *moyenne* à une valeur cible (environ 175 à 240 Hz), quelle que soit la vôtre, gardent des résonances humaines et ajoutent un peu de souffle et de mélodie. L'affichage bascule entre « ▦ Grille / ☰ Liste ».
- **Force du profil** (cette version) : Léger / Moyen / Fort, au-dessus des profils, applique chaque voix intégrée et chaque profil d'anonymat plus doucement ou plus fortement ; la voix en cours change aussitôt. Chaque profil affiche son anonymat mesuré pour la force choisie : 🛡 1 à 4, ou ○ quand un système de reconnaissance trouve encore votre nom la plupart du temps.
- **Profils d'anonymat** (cette version) : Léger, Équilibré, Aigus, Ligne téléphonique, Robot plat, Grave, Chuchotement fantôme, Maximum, Non reliable, Irréversible, Femme anonyme, et quatre profils chaleureux ou mignons (Mignonne, Douce et tendre, Chaleureuse, Délicate). Les boucliers viennent d'enregistrements de 26 personnes : un système de reconnaissance du locuteur (CAM++) devait nommer la personne directement *et* après qu'un attaquant connaissant le profil a appliqué ses réglages à l'envers ; c'est le moins bon résultat qui compte (tools/anoneval, `run.sh presets`). Ce n'est pas une garantie : vos mots, votre accent et vos tournures de phrase vous identifient toujours. La page IA a ses propres profils, qui remplacent votre hauteur moyenne et votre mélodie.
- **Irréversible** (Protection de l'empreinte vocale, cette version) : les changements ordinaires de hauteur et de résonance peuvent être annulés par toute personne qui connaît les réglages. Ce réglage ajoute ce qui ne peut pas l'être : un changement secret des résonances, de la déformation McAdams et de la hauteur à chaque nouvelle phrase (tiré du générateur aléatoire sécurisé du téléphone, jamais conservé), les détails fins au-dessus d'environ 1,5 kHz remplacés par un bruit modelé comme la parole, votre spectre moyen à long terme remplacé par un spectre générique, le détail des formants flouté et les petites variations de hauteur lissées. Environ 30 ms de retard en plus.
- **Davantage de protection de l'empreinte vocale** (cette version) : **Cacher votre micro** (une coloration aléatoire secrète à chaque session masque la réponse en fréquence propre à votre appareil), **Retirer le fond sonore** (une porte de bruit dans le moteur vocal : les bruits réguliers de la pièce, les ventilateurs et la circulation disparaissent, environ 30 ms de retard), **Retirer souffles et bruits de bouche** (les petits sons entre les mots sont baissés après 120 ms) et **Uniformiser l'articulation** (les résonances de chaque voyelle sont rapprochées de votre moyenne). **Réglages → Filtre de sortie → Retirer le ronflement électrique** enlève le ronflement du réseau à 50/60 Hz, qui peut permettre de dater et de localiser un enregistrement ; le changeur de voix de base le retire avant de changer la hauteur. **Réglages → Confidentialité → Mélanger le rythme des pauses** rallonge ou raccourcit au hasard chaque pause, jusqu'à 0,25 s (un retard qui ne change que pendant que vous vous taisez, les mots ne sont donc jamais coupés) ; seul, cela ne cache pas votre rythme de parole, voir « Rythme de parole » plus bas. Voix de base, carte son et voix IA, ajoute 0 à 0,25 s de retard.
- **Cacher votre humeur et votre rythme** (Protection de l'empreinte vocale, cette version) : **Compression de hauteur** réduit chaque mouvement de hauteur vers votre moyenne, sauts brusques compris (mesuré sur 26 voix à 80 % : étendue 3,3 → 1,2 demi-ton, sauts 2,3 → 0,7). **Mélodie et volume neutres** remplace votre mélodie par une mélodie inventée. **Mélanger la durée des sons** rallonge ou raccourcit au hasard les sons et les pauses (0 à 0,1 s de retard). **Cacher vos cordes vocales** brouille la forme des impulsions, **Silence artificiel** met le même léger bruit dans chaque pause, et **Retirer les « euh »** coupe les longues hésitations stables (il lui arrive de toucher un vrai mot). Pour le volume, utilisez **Compression** à 100 % : un éclat de voix plus fort de 12 dB ne ressortait plus fort que d'environ 1 dB.
- **Sons « s » standard** (Protection de l'empreinte vocale, cette version) : chaque « s » et « ch » reçoit le même sifflement standard, car la zone où le vôtre a son énergie dépend de vos dents et de votre langue. Les mots restent aussi clairs qu'avant. Cela n'enlève qu'un seul indice, utilisez-le donc avec un profil d'anonymat. **Consonnes standard** fait la même chose pour la force avec laquelle vous prononcez p, t, k et les autres consonnes sourdes : elles sortent toutes à peu près aussi fortes.
- **Retirer l'écho de la pièce** (Protection de l'empreinte vocale, cette version) : apprend à quelle vitesse votre pièce redevient silencieuse et baisse ce qui n'est qu'un reste du son précédent, pour que la pièce ne révèle plus où vous êtes. Dans des pièces simulées, la traîne après un mot est devenue plus faible de 12 à 14 dB ; les 50 premières ms d'écho restent. Il lui faut quelques secondes de parole pour apprendre la pièce.
- **Nasalité standard** et **Consonnes sonores standard** (Protection de l'empreinte vocale, cette version) : la première rapproche la nasalité de vos voyelles de la moyenne de 26 personnes (les différences entre elles ont diminué d'un quart à la moitié), la seconde rend m, n, l, r, v et z à peu près aussi forts chez tout le monde et donne à chaque « z » le même sifflement. Les mots restent à peu près aussi clairs qu'avant. Chacune enlève un petit indice, utilisez-les donc avec un profil d'anonymat.
- **Qualité de voix standard** (Protection de l'empreinte vocale, cette version) : tout le monde reçoit les mêmes cordes vocales. Le timbre et le souffle de votre voix sont recréés sur vos propres résonances, et là où votre voix se met à craquer, la dernière hauteur normale continue. Un petit système de reconnaissance vocale a mal compris 19 % des mots (11 % sans), et un système de reconnaissance du locuteur nommait encore 90 % de 26 personnes : il faut donc aussi un profil d'anonymat. Ne fait pas partie de Confidentialité maximale.
- **Débuts et fins standard** (Protection de l'empreinte vocale, cette version) : chaque son apparaît progressivement sur les mêmes 20 ms, et ce qui traîne à plus de 15 dB en dessous (voix craquée, souffle, soupir) est effacé en fondu, si bien qu'on n'entend plus si vous attaquez les mots fort ou doucement et si vous finissez vos phrases en voix craquée. Un « s » ou un « f » en fin de mot est gardé ; un « m » ou un « n » final très faible peut être écourté. Pas de retard en plus. Pas encore mesuré face à des systèmes de reconnaissance et ne fait pas partie de Confidentialité maximale.
- **Reconstruire la voix** (Protection de l'empreinte vocale, cette version) : la voix est fabriquée à partir de zéro. Seuls passent votre hauteur, votre volume par grands paliers et la plus proche de 256 formes sonores communes ; le souffle, les cordes vocales, la pièce et le micro ne passent pas. Mesuré avec 26 personnes : un système de reconnaissance en nommait encore 42 %, et un petit système de reconnaissance vocale a mal compris 27 % des mots (10 % sans). Avec **Remplacer les habitudes de hauteur** et **Garder un timbre naturel** à 100 %, il en a nommé 19 % (au hasard : 4 %) avec 28 % de mots mal compris. Monter ou descendre beaucoup les résonances en même temps fait perdre bien plus de mots. Le son est moins naturel qu'avec les autres réglages. Le profil d'anonymat **Voix reconstruite** réunit tout cela : 🛡🛡🛡 en Léger (30 % mal compris), 🛡🛡🛡🛡 en Moyen et en Fort (35 et 42 %), y compris face à quelqu'un qui connaît les réglages.
- **Masquer les traits vocaux redondants** (Réglages → Confidentialité, cette version) : un seul interrupteur qui renforce ce qu'une nouvelle couleur de voix laisse intact : mélodie neutre, compression, masquage des émotions, durée des sons, cordes vocales, silence artificiel, sons « s », consonnes (sonores aussi) et nasalité standard, et un peu d'uniformisation des voyelles. Les voix de base, la carte son et les voix IA reçoivent le tout (sur une voix IA, cela agit sur ce que le modèle a produit), le mode Parole seulement la compression. Mesuré sur les voix de base : un petit système de reconnaissance vocale a mal compris plus de la moitié des mots (11 % sans), et un système de reconnaissance du locuteur nommait encore environ 60 % de 26 personnes : il faut donc aussi un profil d'anonymat.
- **Appuyer pour parler** (Réglages → Confidentialité, ou la puce dans la fenêtre flottante, cette version) : les autres ne vous entendent que tant que vous maintenez le bouton sur la page Voix ou dans la fenêtre flottante. Le micro est fermé avant le changeur de voix, donc rien de ce que vous avez dit avant d'appuyer ne sort, même avec le retard de la voix IA. L'IA continue de tourner quand le bouton est relâché, les premiers mots passent donc à pleine vitesse ; cela consomme un peu de batterie. Les phrases, les sons et les enregistrements de couverture partent quand même. **Bouton physique** vous permet de maintenir un bouton de volume, ou le bouton d'un casque filaire, pendant qu'une autre application est ouverte ; le volume ne change pas. Activez une fois « MicMask : appuyer pour parler » dans les réglages d'accessibilité d'Android (si Android parle d'un paramètre restreint : Infos sur l'appli de MicMask → trois points → Autoriser les paramètres restreints). Ce service ne voit que les appuis sur les boutons, pas l'écran. Les boutons des casques Bluetooth ne fonctionnent pas, et aucun bouton ne fonctionne quand l'écran est éteint.
- **Biper des mots** (Réglages → Confidentialité, cette version) : les autres entendent un bip, ou un silence, à la place des mots que vous choisissez. Un petit modèle vocal écoute en avance sur le téléphone, votre voix arrive donc 1,2 s plus tard. Fonctionne en mode Base et IA, avec la carte son et pour « enregistrer d'abord, lire ensuite » ; le mode Parole retire ces mots du texte. La conversion de fichier l'utilise aussi. Anglais uniquement ; écrivez les autres noms comme un anglophone les écrirait. Lors de notre test, il a repéré 21 mots choisis sur 24, avec environ un faux bip par minute pour 23 mots, et il lui arrive de rogner un mot voisin. Ne comptez pas dessus pour quelque chose que personne ne doit entendre. Aucun son non vérifié n'est envoyé : pendant le chargement du modèle, ou s'il échoue, les autres entendent du silence.
- **Retirer rires, toux et soupirs** (Réglages → Confidentialité, cette version) : les autres entendent du silence à la place. Un petit système de reconnaissance de sons écoute en avance et retire ce qui est fort mais n'est pas de la parole ; même retard de 1,2 s que pour les bips, et les deux ensemble ne s'additionnent pas. Lors d'un test sur PC avec 46 enregistrements placés entre des phrases parlées, il a retiré 85 à 97 % des rires, toux, éternuements et soupirs, et 3 % de la parole. Le tout début d'un rire juste après un mot passe encore, et le chant sans paroles claires est retiré aussi.
- **Confidentialité maximale** (Réglages → Confidentialité, cette version) : un seul interrupteur qui active tout ce qui précède, quelle que soit la voix utilisée : Irréversible et Masquage des émotions à 100 %, une nouvelle variation aléatoire à chaque session, micro caché, retrait du fond sonore, de l'écho de la pièce, des souffles et du ronflement, pauses mélangées et traits redondants masqués. Avec une voix IA, il remplace aussi vos habitudes de hauteur, et le reste agit sur ce que le modèle a produit. Vos propres curseurs restent tels quels.
- **Trouver mon meilleur masque** (carte d'anonymat sur la page Base, cette version) : nécessite le modèle d'empreinte vocale et une prise « enregistrer puis lire » de quelques phrases. Il essaie 24 variantes de votre voix actuelle sur les 20 premières secondes de cette prise : hauteur moyenne à 5 demi-tons au plus de la vôtre, résonances, déformation McAdams, toujours avec Irréversible activé. Chaque essai est noté deux fois par le système de reconnaissance du locuteur, tel quel et après qu'un attaquant connaissant les réglages les a inversés, et c'est le moins bon score qui compte. Le meilleur est enregistré et sélectionné comme profil « Mon meilleur masque ». Cela prend quelques minutes ; Annuler n'enregistre rien. Écoutez avant de vous en servir : l'essai le plus anonyme n'est pas toujours le plus naturel.
- **Verrouillage de l'app** (Réglages → Confidentialité, cette version) : MicMask demande le verrouillage d'écran du téléphone (code PIN, schéma, mot de passe ou empreinte digitale) à l'ouverture, puis de nouveau après plus de 30 secondes hors de vue. Tant qu'elle est verrouillée, rien de l'application ne s'affiche, même pour les lecteurs d'écran. Il faut un verrouillage d'écran dans les réglages du téléphone. Un changement de voix en cours continue ; la fenêtre flottante, la tuile et le widget ne sont pas verrouillés. **Bloquer les captures d'écran** suffit à lui seul à tenir MicMask hors des captures d'écran, des enregistrements d'écran et de la liste des applications récentes ; le verrouillage de l'app l'inclut.
- **Accent** (réglages du mode Parole, cette version) : affiché pour chaque voix Piper anglaise importée (américain, britannique, écossais, irlandais, anglais du Nord), lu dans le nom de son dossier. Si au moins deux accents sont importés, choisissez-en un ici : la première voix qui l'a devient la voix par défaut.
- **Nouvelle voix à chaque session** (réglages du mode Parole, cette version) : à chaque démarrage, le mode Parole choisit en secret l'une de vos voix importées pour la langue, l'un de ses locuteurs et une vitesse entre 0,9× et 1,1× la vôtre, pour que deux appels ne puissent pas être reliés par la voix de synthèse. Avec une seule voix à un seul locuteur, seule la vitesse change.
- **Si le changement de voix tombe en panne** (cette version) : les autres entendent du silence au lieu de votre vraie voix jusqu'à ce que vous touchiez Arrêter, et le téléphone vibre. Une limite : si Android arrête lui-même le processus d'injection (ou si Shizuku s'arrête), le vrai micro revient ; vous recevez alors l'alerte « Le changement de voix s'est arrêté : les applications qui enregistrent entendent maintenant votre vraie voix ».
- **Filtre de sortie** (Réglages, cette version) : la dernière étape dans tous les modes. Choisissez une bande téléphonique (300–3400, 300–3000, 250–2600 Hz) ou une bande étroite (700–1900, 800–1900, 700–1500, 800–1500, 800–1300, 850–1500, 850–1850, 1000–2000, 1000–1800, 1200–1800 Hz), ou réglez vous-même le coupe-bas (jusqu'à 2000 Hz) et le coupe-haut. **Supprimer tout ce qui est hors de la bande** n'y laisse rien au lieu de seulement le rendre plus faible ; environ 40 ms de retard en plus. **Ajouter une coupure** retire entièrement une seule fréquence ou une plage à l'intérieur de la bande, par exemple 1100–1200 Hz dans 1000–1500 Hz : jusqu'à quatre, que vous réglez, modifiez et supprimez vous-même, avec ou sans bande. Avec une coupure, tout ce qui est hors de la bande est aussi toujours supprimé complètement. Le son revient en fondu sur environ 45 Hz de chaque côté ; le filtre retarde alors d'environ 80 ms. **Laisser passer F1 / F2 / F3 / F4+** : désactivez les formants dont vous ne voulez pas et ils sont supprimés, pic compris, en les suivant quand ils se déplacent avec votre voix (et non à une fréquence fixe). Chaque formant a une **plage** : automatique, ou la vôtre en Hz (large d'au moins 200 Hz). Activé : seule sa plage passe, et ce qui n'est dans aucune plage est supprimé. Désactivé : toute la plage que vous avez réglée est supprimée en permanence, ainsi que le formant lui-même. Au moins un formant reste activé ; environ 80 ms de retard en plus, 120 ms avec une coupure. Le retour audio, l'aperçu d'enregistrement et le mode enregistrer puis lire utilisent aussi le filtre.
- **Volume de sortie** (Réglages, cette version) : la dernière étape après le filtre de sortie, dans tous les modes, y compris pour les sons de la page Sons et les enregistrements. **Volume maximal** (−3 à −30 dB) : rien ne sort plus fort que cela ; les sons plus forts sont baissés, les sons plus faibles restent tels quels. **Normaliseur** (Léger, Fort) amène la parole faible et forte au même niveau. **Compresseur** (30, 60, 100 %) aplatit les passages forts et faibles. Ajoute 5 ms de retard. Les choix marqués 🛡 (−20 dB, Fort, 100 %) ont le mieux caché l'humeur lors de notre test : ensemble, ils ont fait passer un détecteur d'humeur de 73 % à 43 % de bonnes réponses (au hasard : 14 %), ou à 67 % s'il avait été entraîné sur du son modifié de la même façon. Ils ne cachent pas qui vous êtes ; utilisez pour cela un profil d'anonymat.
- **Hauteur et volume** : hauteur (demi-tons) et gain de volume.
- **Caractère de la voix** : corps (graves), clarté (médiums), brillance (aigus), son moins étouffé (coupe-bas), grain (exciteur), ambiance (réverbération), réduction de bruit (porte de bruit). Cette version ajoute l'ensemble complet des réglages de caractère de voix décrits plus haut sous [Changeur de voix de base](#changeur-de-voix-de-base).
- **Nouveau profil** (cette version) : touchez **＋ Nouveau profil**, donnez-lui un nom et choisissez le point de départ : les réglages actuels, une voix toute prête ou une copie de l'un de vos propres profils. Un profil (★) garde la hauteur, le gain de volume, les couches d'émotion et tous les curseurs de la page. Après une modification, **Enregistrer les modifications dans ★ …** apparaît et le met à jour. Un appui long sur un profil ★ permet de le partager, le renommer ou le supprimer ; les codes de partage commencent par `MICMASK-PRESET:` et peuvent être collés directement dans une discussion pour un ami, qui touche « Importer ». Les noms déjà pris reçoivent automatiquement (2)(3).
- **Créer des voix et rester anonyme** (cette version) : une page guide en haut de Voix de base et dans **Réglages → Autre**. Elle apprend à composer une voix, à rester anonyme tout en restant compréhensible au téléphone, et explique chaque fonction vocale.

Ces paramètres ne s'appliquent qu'au mode Voix de base et n'affectent pas la carte son. Quand « Effet final » sur la page Voix IA est réglé sur « Voix de base », la sortie de l'IA reçoit aussi le caractère de voix de cette page (pas la hauteur).

### La carte son virtuelle en détail

Emplacement : barre du bas **Voix** → **Carte son virtuelle** en haut. **Non disponible en Mode normal.** Elle garde votre propre voix et ajoute des effets de studio, une table de mixage et de la musique : pratique pour chanter et diffuser en direct. Portez un casque ; sans lui, le retour siffle et le micro capte la musique une deuxième fois.

Choisissez d'abord un préréglage de scène, il règle tous les effets d'un coup, puis ajustez à votre goût. Si « Effet final » sur la page Voix IA est « Carte son virtuelle », la voix IA passe par les mêmes effets.

**Modules d'effets.** Chaque module est une carte. Touchez son titre pour l'ouvrir. L'interrupteur l'active ou le désactive et garde vos valeurs, et la petite étiquette indique le retard qu'il ajoute. Touchez deux fois un bouton rotatif ou un fader pour le réinitialiser ; chaque bouton rotatif a un « ? ».

| Module | Contenu |
|---|---|
| Nettoyage | Réduction de bruit (un petit réseau de neurones qui retire aussi les bruits de clavier et de rue, +10 ms), Anti-ronflette (50 ou 60 Hz), porte de bruit. « HPF SC porte » fait que la porte ignore le ronflement et le vent, « Seuil voix porte » ne l'ouvre que pour la parole |
| EQ | Coupe-bas, trois grands réglages et 15 bandes étroites de 25 Hz à 16 kHz |
| Dynamique | Compresseur, dé-esseur pour les « s » sifflants, gain automatique qui garde votre volume constant |
| Ton | Exciteur, Lampe, Basses dynam., infrabasses et deux effets qui saturent le son exprès |
| Espace | Réverbération, chorus, écho |
| Sortie | Gain de sortie, écrêtage doux et le limiteur, toujours actif |
| Réglages fins | Les sous-réglages de ces effets, comme les temps d'attaque et de relâchement (cette version) |

Si le téléphone est trop lent pour un module, l'application le saute pour que le son ne se hache pas, et la carte le signale. Désactivez-le puis réactivez-le pour réessayer.

**Mixage.** Trois voies (Voix, Sons, Accomp.) vont vers deux sorties : **Envoi** est ce que votre interlocuteur entend, **Retour audio** est ce que vous entendez dans votre casque. « Voie », « Vers envoi » et « Vers retour » choisissent ce que les trois faders règlent. M coupe une voie, un double appui sur un fader le met à 0 dB. La table de mixage fonctionne aussi avec la voix IA et la voix de base. L'interrupteur sur la carte l'ouvre en fenêtre flottante avec trois pages : principale, accompagnement et effets sonores.

- **Accomp.** : la musique sous votre voix. « Capturer » prend le son d'autres applications, après que vous avez accepté un avertissement ; « Importer fichier » lit des chansons de votre téléphone, une ou plusieurs, avec répétition. L'application retarde la musique pour votre interlocuteur afin qu'elle reste calée sur votre voix changée. Si vous paraissez encore en avance ou en retard, déplacez « Calage fin ».
  - **Méthode de capture** : « scrcpy » laisse la musique jouer comme d'habitude mais ne peut pas capturer certaines applications. « Quve » atteint plus d'applications, avec un léger retard sur votre propre haut-parleur. « Auto » prend ce qui a marché la dernière fois et change après un échec ou 3 secondes de silence. Certaines applications interdisent la capture ; dans ce cas, rien n'y fait.
  - **Empêcher la coupure de l'accompagnement** : beaucoup d'applications de musique se mettent en pause dès qu'un appel ouvre le micro. Cette option empêche l'application d'appel de réclamer l'usage exclusif du son ; le réglage est remis en place quand vous arrêtez.
- **Ducking à la voix** : baisse la musique de 3 à 30 dB pendant que vous parlez.
- **Écho de la voix** : répète votre voix comme dans une vallée. Il est distinct de l'écho des modules d'effets. « Position » détermine si les effets placés après modifient aussi l'écho ; avec « Après mixage », la musique et les effets sonores ont aussi de l'écho.
- **Enregistrement rapide** dans la fenêtre flottante peut enregistrer votre voix changée avec l'accompagnement.

**Rack kX.** Exécute les plugins d'effets du [kX Project](https://github.com/kxproject/kx-audio-driver), un pilote pour d'anciennes cartes Sound Blaster. Dans le mixeur kX sur un ordinateur, choisissez « Save Settings », copiez le fichier .kx sur le téléphone et importez-le. « Plugins » liste chaque plugin avec ses réglages et indique s'il fonctionne exactement (« pris en charge »), avec de petites différences (« approximé ») ou pas du tout (« ignoré »). Quand le rack est activé, il a sa propre fenêtre flottante ; épinglez sur sa page d'accueil les réglages dont vous avez le plus besoin. « Apparence » change l'aspect de cette fenêtre : importez des skins (.mkxs) ou créez le vôtre.

**Avancé (JamesDSP).** Un second jeu d'effets issu du projet [JamesDSP](https://github.com/james34602/JamesDSPManager) : réverbération avec 19 salles, basses, son à lampes, limiteur et scripts (Liveprog). Le menu ⋯ importe un préréglage de l'application JamesDSP puis indique ce qui a pu être repris.

Les **préréglages** enregistrent tout cela : effets, mixage, rack kX et JamesDSP. Partagez-en un sous forme de fichier (.mvscp) avec son rack et son script, ou sous forme de code de partage sans eux.

---

### Une voix secrète par contact (cette version)

Donnez une voix à chaque personne à qui vous parlez souvent. Anna entend toujours la même voix, votre propriétaire en entend toujours une autre, et les deux voix ne semblent pas venir de la même personne.

1. Ouvrez **Voix de base** et touchez **＋ Ajouter un contact** sous **Contacts**.
2. Saisissez un nom. L'application ne lit jamais votre carnet d'adresses. Choisissez le type de voix (Femme, Homme ou Peu importe) et la force.
3. Touchez le nom avant d'appeler cette personne, puis démarrez le changement de voix comme d'habitude. Le nom reste affiché en haut pendant qu'il fonctionne. La fenêtre flottante montre aussi les noms : vous pouvez changer sans ouvrir l'application.

Bon à savoir :

- Quand vous ajoutez un contact, l'application tire un nombre secret et en fait une voix. Chaque nouveau contact reçoit une voix nettement différente des autres.
- Si vous déplacez un curseur ou choisissez une autre voix, le contact est libéré et la page le dit. Touchez le nom pour retrouver exactement la même voix. Avant d'appeler quelqu'un d'autre, choisissez une autre voix : une voix à peine modifiée ressemble encore à celle du contact.
- **Personne** revient au profil dont vient la voix. Celui-ci change d'une session à l'autre.
- Appui long sur un nom pour le renommer ou le supprimer. Une voix supprimée ne peut pas être retrouvée, même avec le même nom.
- La voix reste aussi la même avec **Confidentialité maximale**. Ne touchez pas aux réglages de confidentialité pour autant : en activer ou en désactiver un change votre voix pour tout le monde.
- Les sauvegardes contiennent les noms et les nombres secrets. **Effacer mes données vocales** les supprime de ce téléphone.

Ce que cela ne peut pas faire : les gens et la reconnaissance vocale simple ne remarquent pas que deux de vos contacts parlent à la même personne. Quelqu'un qui compare de longs enregistrements peut encore le découvrir grâce à ce que vous dites, à vos habitudes et à votre accent.

## Micro, enregistrements, couvertures et rythme

Ce chapitre décrit des fonctions propres à cette version.

### Micro (avant le changement de voix)

Emplacement : **Réglages → Micro**. Tout ce qui se trouve ici agit avant que votre voix soit changée, dans tous les modes : gain du micro, porte de bruit, fréquence la plus basse et la plus haute, plages de fréquences retirées, ronflement du micro (50 / 60 Hz), gain automatique, compresseur et limiteur. Retirer des plages ajoute environ 80 ms au total. Plus la bande est étroite, moins les voix IA, la reconnaissance vocale et le retrait des voix proches sont précis.

### Autre micro (après le changement de voix)

Emplacement : **Réglages → Autre micro**. Fait sonner le résultat comme s'il avait été enregistré avec un autre matériel : fréquence la plus basse et la plus haute, courbe de tonalité à 12 bandes, distance à la bouche, souffle de fond, compression intégrée, distorsion de saturation et fréquence d'échantillonnage.

- **Micro de téléphone** propose des modèles tout prêts pour Samsung, Blackview, Huawei, Tecno, Oppo, Xiaomi et d'autres. Ceux marqués « estimation » ne sont pas mesurés : il n'existe pas de mesures publiques pour eux.
- **Imiter un enregistrement** : choisissez de la parole enregistrée avec le téléphone que vous voulez imiter, 30 secondes ou plus, et MicMask copie sa tonalité.
- **Préréglages de micro** enregistre les deux pages en un seul préréglage.

Cela change le son du micro. Cela ne peut pas changer ce que les autres applications lisent sur le modèle de votre téléphone.

### Bibliothèque : vos propres enregistrements

Emplacement : **Sons → Enregistrements**. Enregistrez avec vos réglages de voix actuels (IA, Base ou Parole) ou laissez MicMask lire un texte, puis enregistrez le résultat avec un nom, un groupe et des étiquettes. Filtrez par groupe, étiquette, mode de création, voix ou langue ; « Détails » affiche tout ce que l'on sait d'un enregistrement, dont la voix et ses réglages, la durée, le volume et la date. Les favoris apparaissent en premier dans la bibliothèque rapide, qui s'ouvre depuis la page Voix, la fenêtre flottante et les autres modes. Les enregistrements restent sur ce téléphone.

### Vérifier avant d'envoyer (cette version)

Avant qu'un enregistrement quitte le téléphone, MicMask peut y chercher ce qui pourrait vous trahir. Touchez **Vérifier avant d'envoyer** sous un enregistrement terminé de la page de la voix ou sous un fichier converti. Il répond à quatre questions, chacune avec ✓, ⚠ ou – (vérification impossible, avec la raison) :

1. **Voix** : vous reconnaît-on encore ? Elle est comparée à votre enregistrement d'origine ou, s'il n'existe plus, à votre empreinte vocale. Il faut pour cela le modèle d'empreinte vocale.
2. **Fond sonore** : y a-t-il des sons qui révèlent où vous êtes, comme des trains, des sirènes ou des cloches d'église ?
3. **Paroles** : MicMask écrit ce qui est dit et marque les numéros de téléphone et de carte, les adresses e-mail, les rues, les mots de votre liste à biper et les noms après « je m'appelle ». Il faut pour cela un modèle de reconnaissance du mode Parole.
4. **Fichier** : y a-t-il une date dans le nom ou dans le fichier ? **Partager** envoie un nouveau fichier avec un nom au hasard.

✓ veut dire que rien n'a été trouvé, pas qu'il n'y a rien. Réécoutez l'enregistrement vous-même.

**Pendant un appel** : activez **Vérifier d'abord chaque phrase** sous « Parler d'abord, envoyer ensuite ». Quand vous relâchez le bouton, MicMask passe au premier plan et vérifie la phrase ; **Envoyer** la fait entendre dans l'appel, **Ne pas envoyer** la jette. Vous n'êtes pas obligé d'attendre la fin de la vérification. La phrase n'est enregistrée nulle part.

**Texte d'un enregistrement** : ouvrez un enregistrement dans la bibliothèque et touchez **Afficher le texte**. MicMask écrit ce qui est dit, avec le modèle de reconnaissance et la langue du mode Parole. Vous pouvez copier le texte ou le faire transcrire à nouveau. Il est gardé avec l'enregistrement et supprimé avec lui. Attendez-vous à des erreurs, surtout avec les noms.

Tout se passe sur le téléphone, sans internet.

### Dire : synthèse vocale en arabe, anglais et français

Emplacement : **Sons → Enregistrements → Dire**, et dans les boutons rapides de chaque mode. Tapez un texte et touchez « Dire maintenant » (ou la touche Envoyer du clavier) pour le dire dans l'appel, ou « Enregistrer dans la bibliothèque ». La fonction utilise les voix Piper et Kokoro du mode Parole ; la page « Liens des modèles » liste des voix pour les trois langues. L'arabe s'écrit normalement sans les signes de voyelles, dont les voix ont besoin : MicMask les ajoute tout seul. Lors d'un test sur six phrases, cela a fait passer les mots mal lus de 52 % à 5 %.

**Le libanais en lettres latines** (cette version) : écrivez comme dans une discussion, par exemple « kifak, shu 3am ta3mel ». MicMask connaît environ 32 000 mots libanais et levantins par leur son ; les différentes façons d'écrire un mot mènent donc au même, et les autres mots sont lus lettre par lettre. « Lu ainsi » sous le texte montre ce que la voix arabe va dire. On peut mélanger les langues ; « Automatique » trouve la langue de chaque phrase. Lors d'un test avec 511 phrases libanaises, 400 anglaises et 400 françaises, plus de 99 % des mots ont reçu la bonne langue. Le naturel n'a été vérifié que par un auditeur informatique, qui connaît l'arabe littéral : écoutez une fois vous-même.

**Rapide sur les téléphones lents** (cette version) : le son est préparé pendant que vous écrivez, et phrase par phrase, pour que la première s'entende le plus tôt possible. Seuls les téléphones avec très peu de mémoire gardent une voix chargée au lieu de trois ; changer de langue y prend plus de temps.

**Parler au lieu d'écrire** (cette version) : touchez, parlez, puis touchez « J'ai fini de parler ». Vos paroles sont écrites dans le champ, sur le téléphone et sans internet. Pendant un appel, les autres n'entendent rien entre-temps. Avec « Dire tout de suite ce que j'ai dit », la voix de synthèse le dit sans vous attendre. Il faut un modèle de reconnaissance : pour l'arabe, choisissez la langue « Arabe » et importez le modèle arabe depuis « Liens des modèles ». Le libanais est reconnu avec plus d'erreurs que l'arabe littéral.

**Vos enregistrements dans Dire** (cette version) :

- Un toucher joue un enregistrement dans l'appel, à côté du champ de texte.
- « Mots qui le lancent » dans les détails d'un enregistrement : quand vous écrivez ces mots, l'enregistrement est joué à leur place, et la voix lit le reste.
- « Utiliser sa voix pour « Dire » » donne à la voix de synthèse le son de cet enregistrement. Il faut le modèle MeanVC2, et c'est plus lent. « Ressemble à » permet de l'arrêter. N'utilisez que la voix de personnes qui sont d'accord.

### Enregistrements de couverture

Emplacement : **Réglages → Enregistrements de couverture**. Une couverture est un enregistrement avec votre voix actuelle, joué quand le changeur de voix est muet : pendant le chargement de l'IA, quand elle est trop lente ou échoue, ou quand vous touchez **Couvrir maintenant**. Activez « Utiliser comme enregistrement de couverture » quand vous en enregistrez un, par exemple « Un instant, laissez-moi réfléchir ».

- Il démarre tout seul après le délai que vous réglez (0,6 s au départ), apparaît en fondu, s'aligne sur le volume et le fond sonore de la voix en direct, et s'arrête à une pause naturelle dès que la voix revient. Le même enregistrement n'est jamais joué deux fois de suite.
- Votre micro est coupé pendant qu'une couverture joue. En mode IA, ce que vous avez dit entre-temps (jusqu'à 10 s) suit avec du retard.
- En mode Parole, une couverture ne démarre toute seule qu'après une erreur, car les longs silences y sont normaux ; « Couvrir maintenant » fonctionne toujours.
- Les voix de base avec des éléments aléatoires sonnent un peu différemment à chaque fois : un enregistrement ne peut pas les reproduire exactement, et une personne attentive peut remarquer une répétition.

### Rythme de parole

Emplacement : **Réglages → Rythme de parole**. Ajoute des pauses aléatoires entre les mots et les phrases et change sans cesse la vitesse et la durée des sons, car votre cadence peut vous identifier. La parole en direct ne peut qu'être retenue : « Retard maximal » est le maximum que cela peut ajouter, et le retard diminue de nouveau à chacune de vos pauses.

Voici ce que cela cache, mesuré avec 26 personnes et un programme qui n'entend que le rythme (au hasard, il aurait raison dans 4 % des cas) :

| Variation du rythme | Le programme connaît votre vraie voix | Il connaît votre voix transformée |
|---|---|---|
| désactivée | 73 % | 73 % |
| 25 % | 62 % | 69 % |
| 50 % | 41 % | 64 % |
| 100 % | 28 % | 58 % |

Le retard maximal était de 1,5 seconde. « Mélanger la durée des sons » et « Mélanger le rythme des pauses » seuls n'ont presque rien changé (71 % et 75 %). « Confidentialité maximale » n'active pas le rythme de parole, à cause du retard.

- **Débit de parole en direct** (80 à 120 %) : vous fait passer pour quelqu'un qui parle plus lentement ou plus vite, à la même hauteur, dans tous les modes. Plus lent ajoute un retard que vos pauses rattrapent. Plus rapide retient le début d'une phrase jusqu'à une demi-seconde puis vous rattrape ; une fois cette avance épuisée, on vous entend à votre propre vitesse jusqu'à votre prochaine pause. Les enregistrements deviennent simplement plus longs ou plus courts.
- **Respirations automatiques** : une respiration douce dans vos pauses, après que vous avez parlé au moins 1,5 seconde. Vous réglez combien de pauses en reçoivent une et son volume. Chaque respiration est créée à neuf et s'arrête dès que vous reprenez.

### Temps de parole

Emplacement : **Réglages → Temps de parole**, désactivé par défaut. Remplit vos pauses avec un léger murmure, avec vos propres courts enregistrements (« Peut remplir les pauses »), ou les deux, pour que vous sembliez parler davantage. Les autres l'entendent aussi. Vous réglez son volume, la durée qu'une pause doit avoir et le moment où cela s'arrête.

### Échapper à l'analyse vocale

Emplacement : **Réglages → Confidentialité**. Un seul interrupteur qui renforce toutes les protections contre les programmes qui jugent les personnes au téléphone d'après la mélodie, l'accentuation, le volume, la respiration, les hésitations et le rythme. Il ne peut pas tout cacher : lors d'un test, un détecteur entraîné sur des voix masquées devinait encore l'humeur dans 45 % des cas (le pur hasard donne 14 %), et vos mots peuvent toujours être analysés. Le mode Parole est celui qui cache le plus.

---

### Deux voix sur un bouton

Emplacement : **Réglages → Confidentialité → Un bouton change la voix**. Un appui court sur un bouton de volume, ou sur le bouton d'un casque filaire, passe d'une voix à l'autre pendant le changement de voix, même quand une autre appli est à l'écran. Une vibration pour la voix 1, deux pour la voix 2. Le volume ne bouge pas ; quand le changement de voix est arrêté, le bouton fonctionne normalement.

- Le réglage n'apparaît que lorsque MicMask tourne avec Shizuku ou ROOT, en mode Base ou IA.
- Choisissez le bouton et les deux voix. Les modes Base et IA ont chacun leur paire ; vos propres préréglages de Base sont aussi dans la liste.
- Une voix IA met un instant à se charger. L'ancienne voix continue jusque-là, et la vibration vient quand les autres entendent la nouvelle.
- « Appuyer pour parler » garde sa propre touche : seules les touches libres sont proposées.
- Activez une fois « MicMask : appuyer pour parler » dans les réglages d'accessibilité d'Android, comme pour appuyer pour parler. Les boutons des casques Bluetooth ne marchent pas, et aucun bouton ne marche quand l'écran est éteint.

### Ne pas dire les numéros et adresses

Emplacement : **réglages du mode Parole**, désactivé au départ. La voix de synthèse dit « numéro » ou « adresse » à la place des numéros de téléphone, de carte et de compte, des e-mails et des sites, en français, anglais ou arabe. Le texte à l'écran montre le même mot : vous voyez que cela marche. Cela vaut aussi pour le texte que vous tapez.

- Six chiffres ou plus à la suite comptent comme un numéro, même dits en mots (« zéro six douze… »). Les heures, prix, années, dates et petits nombres restent.
- Dites un numéro sans longue pause : sinon, ses premiers chiffres peuvent être prononcés avant que MicMask voie que c'est un numéro.
- Elle peut en manquer un ou en cacher un sans danger, et elle ne travaille qu'avec ce que la reconnaissance a compris. Les adresses postales et les noms restent ; utilisez « Remplacer des mots » pour ceux-là.

### Traduire dans une autre langue

Emplacement : **réglages du mode Parole → Traduire en**, désactivé par défaut. Vous parlez anglais, français ou arabe, et les autres entendent une autre de ces trois langues dite par la voix de synthèse. Tout se passe sur le téléphone, sans internet.

Il vous faut trois choses. Ce qui manque s'affiche sous le réglage, chaque fois avec un bouton :

1. **Le fichier de traduction** `MicMask-translation-1.zip` (95 Mo). Téléchargez-le avec votre navigateur depuis la page des fichiers de l'application et importez-le tel quel avec **Importer le fichier de traduction**. Ne le décompressez pas.
2. **Une voix pour la langue que les autres doivent entendre.** La page **Liens des modèles** propose des voix.
3. **Un modèle de reconnaissance qui comprend votre langue.** Pour le français et l'arabe, c'est Whisper (tiny ou base).

Dites ensuite une phrase et faites une pause. L'écran montre ce qui a été compris et, en dessous, la traduction.

À savoir :

- **Il fait des erreurs.** Dans notre test, « half past three » (trois heures et demie) est devenu « six heures et demie ». Vérifiez les heures, les montants et les noms à l'écran, et ne l'utilisez pas pour des questions médicales ou juridiques ni pour des urgences.
- Si une phrase ne peut pas être traduite, rien n'est dit et l'écran indique pourquoi. Vos propres mots ne sont jamais dits à la place.
- Chaque phrase arrive plus tard, nettement plus tard sur un téléphone ancien. Les phrases courtes marchent le mieux.
- Entre l'arabe et le français, la traduction passe par l'anglais, donc il se perd davantage.
- Réglez **Langue parlée** si vous ne parlez qu'une langue. C'est plus sûr que la détection automatique.
- Votre voix, votre accent et votre choix de mots sont cachés, mais pas ce que vous racontez.
- « Ne pas dire les numéros et adresses » et votre liste de mots agissent aussi sur la traduction.

### Alerte bruits de fond (cette version)

Emplacement : **Réglages → Confidentialité → Alerte bruits de fond**, désactivée au départ. Une sirène, un train, un chien, une cloche d'église ou un appel à la prière, de la musique, un avion, des enfants, une sonnette, un téléphone ou la circulation peuvent révéler aux autres où vous êtes. Un petit module de reconnaissance des sons, sur le téléphone, les cherche dans tous les modes en direct. Vous choisissez les bruits qui comptent.

- **M'avertir** : le téléphone vibre, et la page Voix, la fenêtre flottante et la notification indiquent ce qui a été entendu et à quelle heure, par exemple « Entendu : Sirène, 14:02 ». Les autres entendent toujours le bruit.
- **Silence jusqu'à la fin du bruit** : les autres entendent du silence tant que le bruit est là, et quelques secondes de plus. Votre voix est retenue 1,2 s, pour que le début d'un bruit fort ne passe généralement pas non plus. Un bruit plus faible n'est remarqué qu'après 1 à 5 s ; jusque-là, les autres l'entendent. Avec « Biper des mots », le retard reste le même. Un son qui n'a pas été vérifié n'est jamais envoyé : pendant le chargement, en cas de panne ou si le téléphone est trop lent, les autres entendent du silence.
- Le mode Parole n'envoie que du texte : là, elle avertit seulement. Avec « Parler d'abord, envoyer ensuite », la phrase enregistrée est vérifiée et coupée avant d'être transformée.
- Ne comptez pas uniquement dessus. Dans un test sur PC avec 8 bruits enregistrés sous une voix, elle en a remarqué 7 quand ils étaient aussi forts que la voix, 7 quand ils étaient 10 dB plus faibles et 2 quand ils étaient 20 dB plus faibles. Six minutes de parole seule n'ont donné aucune fausse alerte. Fredonner, rire très fort ou imiter un animal peut la déclencher : c'était le cas de 12 extraits sur 81. Les cloches, les appels à la prière et les avions n'ont pas été testés avec de vrais enregistrements, et une forte pluie peut être prise pour de la circulation.
- Elle demande de la puissance de calcul : une voix IA peut saccader sur un téléphone plus lent. Ce qui a été entendu s'affiche seulement à l'écran et n'est jamais écrit dans le journal.

## Tuile des réglages rapides et widget

Cette version. Les deux démarrent et arrêtent le changeur de voix sans avoir à chercher l'application.

- **Tuile** : déroulez les réglages rapides, touchez le crayon (Modifier) et faites glisser **MicMask** dedans. Elle affiche le mode en cours. Sur un téléphone verrouillé, elle vous demande d'abord de le déverrouiller.
- **Widget** : appui long sur l'écran d'accueil → Widgets → **MicMask**. Bleu = arrêté, rouge = en marche.

Ils démarrent le dernier mode utilisé. Si MicMask était fermé, il s'ouvre d'abord puis démarre. L'arrêt rend votre vraie voix à l'autre application, comme Arrêter dans l'application.

---

## Fenêtre flottante

Activation : **Réglages → Réglages du changement de voix → interrupteur de la fenêtre flottante** (la première fois, vous devez accorder l'autorisation « fenêtre flottante / superposition aux autres applications »).

- **Touchez** la bulle flottante pour déployer la fenêtre de contrôle : changez de mode (IA / Base / Carte), choisissez des préréglages, voyez les performances ; **touchez deux fois** pour ouvrir l'application ; **appui long** pour fermer la fenêtre flottante.
- Touchez un bouton de mode pour démarrer, touchez-le de nouveau pour arrêter ; faites glisser la bulle pour la coller au bord.
- Dans la fenêtre de contrôle, vous pouvez activer ou désactiver rapidement « Retour audio » et « Réduction de bruit » (en mode IA, il y a aussi le bouton « Post », voir [Effets finaux](#effets-finaux)), lancer des packs de sons et de l'audio local (touchez un extrait pour l'envoyer au micro), et voir la température de la batterie, la mémoire, le nombre de coupures, etc. Si tous les packs de sons sont désactivés sur la page « Sons », toute la section « Pack de sons » de la fenêtre de contrôle est masquée (sans espace vide) ; réactiver un pack la fait réapparaître.
- Faites un appui long sur « ⤡ » en bas à droite de la fenêtre de contrôle et faites glisser pour régler librement la largeur et la hauteur ; touchez deux fois « ⤡ » pour revenir à la taille par défaut.
- Réglages d'apparence (affichés quand l'interrupteur de la fenêtre flottante est activé) : taille de la bulle, opacité de la bulle, taille du contenu du panneau, opacité du panneau, « Masquer à moitié au bord une fois réduite » (après 3 secondes sans interaction, la bulle se range à moitié dans le bord de l'écran), et « Rétablir les valeurs par défaut » pour tous les remettre.
- En Mode normal, vous pouvez aussi maintenir le doigt pour enregistrer une phrase dans la fenêtre flottante ; relâchez pour la convertir et la jouer sur le haut-parleur.

---

## Conversion de fichier, synthèse vocale et packs de sons

### Conversion de fichier

Emplacement : « Plus → Conversion de fichier » en bas de **Voix → Voix IA**. Convertit un extrait audio entier en une fois, à partir de la synthèse RVC, avec une meilleure qualité que le changement de voix en temps réel.

1. **Modèle de phrase** : à la première utilisation, faites « Importer depuis le téléphone » (zip ou .onnx / .bin) puis touchez « Charger le modèle ». *(La version en ligne peut aussi « télécharger le modèle de phrase en ligne », environ 75 Mo, synthétiseur + index de recherche.)* Une fois chargé, il reste en mémoire ; touchez de nouveau pour libérer la mémoire.
2. **Entrée** : « Choisir un audio » (wav / mp3 / m4a / flac / ogg) ou « Enregistrer » directement ; « Enregistreur flottant » enregistre par-dessus les autres applications, depuis le micro ou depuis ce qu'une autre application joue. Vous pouvez aussi partager un audio depuis QQ / WeChat / un gestionnaire de fichiers vers « Importer dans MicMask » et choisir « Conversion de fichier ». Les audios enregistrés et importés sont gardés dans « Historique des enregistrements ». Les fichiers vocaux SILK de QQ / WeChat sont détectés et l'on vous demande d'abord de les transcoder.
3. **Paramètres** : changement de hauteur (d'homme à femme, en général +8 à +12), recherche vocale (plus proche de la voix cible, un peu plus lente), part de la recherche, protection des consonnes sourdes (0,33 par défaut). « Paramètres avancés » contient le numéro de voix, le chevauchement des blocs et les threads d'inférence ; en cas de doute, gardez les valeurs par défaut.
4. Touchez « Lancer la conversion ». Les longs audios sont découpés automatiquement aux endroits les plus calmes ; la notification montre la progression, et vous pouvez « Annuler la conversion » à tout moment.
5. **Résultat** : écoute, export (enregistré dans « Music/MicMask », en WAV ou M4A), ajout à un pack de sons, mise en attente d'envoi, envoi au micro. Les résultats récents sont gardés dans « Résultats précédents ».

Quand vous n'avez plus besoin de la conversion de fichier, « Supprimer le modèle de phrase » libère l'espace ; les modèles de caractéristiques et de hauteur partagés avec le changement de voix en temps réel sont conservés.

### Synthèse vocale

Emplacement : « Plus → Synthèse vocale ». Tapez un texte pour produire de la parole, à partir de GPT-SoVITS, entièrement calculée sur le téléphone ; chaque phrase prend des dizaines de secondes.

- À la première utilisation, importez les modèles de synthèse depuis le téléphone. *(La version en ligne peut aussi les télécharger depuis un dépôt, en ne prenant que les fichiers manquants.)*
- **Chinois uniquement** ; l'anglais et les chiffres sont ignorés.
- Vous pouvez choisir un « Ton » (chaque ton est accompagné d'un enregistrement de référence dont il imite les montées, les descentes et le rythme) et une « Vitesse » ; les paramètres avancés sont la température d'échantillonnage, Top-K, Top-P et la pénalité de répétition, et les valeurs par défaut sont les plus stables.
- Les résultats peuvent être écoutés et envoyés au micro ; ceux que vous utilisez vont dans « Phrases fréquentes », et ceux rarement utilisés sont nettoyés automatiquement.

### Packs de sons et audio local

Emplacement : barre du bas **Sons**.

- **Pack de sons** : 21 effets sonores intégrés (licence CC0). « Ajouter des sons » accepte les formats audio courants comme mp3, m4a, wav, ogg et flac, dans un groupe de votre choix ; « Importer un pack de sons » importe un `.mim3` que quelqu'un a partagé (vous pouvez aussi partager un `.mim3` directement vers « Importer dans MicMask ») ; « Créer un pack de sons » rassemble des audios du téléphone dans un `.mim3` (enregistré dans `Download/MicMask/<group name>.mim3`) ; « Exporter » à droite de chaque titre de groupe l'emballe pour le partage, et « Renommer » change son nom.
- **Phrases** (cette version) : 68 phrases et courts paragraphes en anglais tout prêts, classés par situation (salutations, oui et non, qualité de l'appel, questions, confidentialité, aide, au revoir, textes plus longs) et lus par une voix de synthèse de femme ou d'homme. Choisissez la voix une fois ; ensuite chaque phrase est à un appui, ici ou dans la fenêtre flottante, où chaque groupe a sa propre rangée (masquez ceux dont vous n'avez pas besoin avec l'interrupteur à côté du groupe). Elles ne contiennent rien de votre voix. Ajoutez vos propres enregistrements à un groupe avec « Ajouter des sons ».
- **Expressions** (cette version) : 128 sons que les gens font sans mots, de la toux, du raclement de gorge, du reniflement et du soupir jusqu'au rire, aux pleurs et au bâillement, par des femmes et par des hommes, en 11 groupes (Respiration ; Gorge et nez ; Rires ; Pleurs et douleur ; Surprise et peur ; Joie ; Dégoût et colère ; Réfléchir et répondre ; Bruits de bouche ; Effort, cris, fredonnement ; Imitations et prouesses vocales, comme un chien, un coq, le yodel, le chant de gorge et le beatbox). Touchez une carte pour l'écouter, « Envoyer au micro » pour l'envoyer ; dans la fenêtre flottante, un seul appui l'envoie, une étoile le place en haut, et l'interrupteur à côté d'un groupe y masque le groupe. La plupart ont deux ou trois enregistrements par voix, et chaque appui en prend un autre. Près de la moitié sont des enregistrements de vraies personnes, les autres sont créés par ordinateur.
  - **À travers mon changeur de voix** (activé) : l'enregistrement prend un instant la place de votre micro et passe par le changeur de voix de base ou IA avec vos réglages, à peu près aussi fort que vous parlez, pour sortir avec la voix que les autres connaissent. Choisissez « Femme » ou « Homme » selon celle qui est la plus proche de votre **vraie** voix. En mode IA, 55 sons que l'IA ne sait pas faire (reniflement, baiser, ronflement, cri) ne passent pas par elle : MicMask prend l'enregistrement de femme ou d'homme, selon celui qui est le plus proche de la voix IA, et l'amène à la hauteur et au timbre de cette voix. Avec « parler d'abord, envoyer ensuite », MicMask fait de même avant l'envoi de la phrase.
  - Une voix **clonée** sait seulement parler et transformerait un rire ou une toux en charabia. Elle ne prend que les 24 sons parlés (« Oh non », « Oups », « Hmm ») ; tout le reste est amené de la même façon à sa hauteur et à son timbre. Une voix entraînée prend 73 des 128.
  - Désactivé : les autres entendent l'enregistrement lui-même, choisissez donc celui qui convient à la voix que vous utilisez. Il en va de même en mode Parole, quand votre micro est coupé, et en mode IA avec la mise au point vocale ou le filtre d'empreinte vocale.
  - D'où viennent les enregistrements : [EmoGator](https://github.com/fredbuhl/EmoGator) de Fred W. Buhl (Apache 2.0) ; [FSD50K](https://zenodo.org/records/4060432), des sons de Freesound (CC0, et [CC BY 3.0](https://creativecommons.org/licenses/by/3.0/) par AderuMoro, andrutzab, balloonhead, Ch0cchi, digifishmusic, Eelke, jorickhoofd, kleine_blume, LiamG_SFX, LittleRainySeasons, monkslut, njazzz, Otakua, silversatyr, unfa, ZyryTSounds, Bram, VocalPercussion) ; d'autres [sons de Freesound](https://huggingface.co/datasets/benjamin-paine/freesound-laion-640k) (CC0, CC BY 3.0 par DWOBoyle, vikuserro, xpoki, et [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/) par Benboncan, drotzruhn) ; les animaux viennent du [Vocal Imitation Set](https://zenodo.org/records/1340763) de Bongjun Kim et Bryan Pardo (CC BY 4.0) ; créés par ordinateur : [Vocal Burst DB](https://huggingface.co/datasets/laion/vocal-burst-db) et [Synthetic Vocal Bursts](https://huggingface.co/datasets/laion/synthetic-vocal-bursts-voice-acting) de LAION ([CC BY 4.0](https://creativecommons.org/licenses/by/4.0/)). Tous ont été découpés, débarrassés des grondements graves et ajustés en volume ; la liste complète se trouve dans le fichier NOTICE.md du dépôt.
- **Phrases et sons seulement (micro coupé)** (cette version) : les autres entendent ce que vous touchez et rien d'autre. Cette option s'active toute seule quand une phrase ouvre le canal micro, peut être changée dans la fenêtre flottante pendant un appel, et prend fin quand vous arrêtez.
- **Audio local** : importez de la musique ou des enregistrements depuis le téléphone ; vous pouvez aussi « partager » un audio depuis WeChat / QQ / un gestionnaire de fichiers vers « Importer dans MicMask » et choisir « Importer un audio local » (il est d'abord copié dans le dossier privé de l'application, sous le nom du fichier d'origine). Pendant qu'un audio joue, la fenêtre flottante affiche une barre de progression avec le temps à côté de « Arrêter le son » ; faites-la glisser pour sauter à un endroit.
- **Sons du dépôt** : effets sonores listés dans les manifestes des dépôts de modèles, téléchargeables directement. *(Absent de la version hors ligne.)*
- Touchez une carte pour écouter (haut-parleur) ; touchez « Envoyer au micro » pour la faire entendre à votre interlocuteur. L'envoi au micro est mélangé après le changement de voix ; quand le changement de voix ne tourne pas, le canal micro est ouvert automatiquement en mode carte son. Vous pouvez régler le volume (0 à 150 % par pas de 1 %, commun aux packs de sons et à l'audio local ; touchez le pourcentage pour taper un nombre) et « Répéter en boucle pendant l'envoi » ; « Tout arrêter » arrête tout d'un coup. Un nouveau volume s'applique aussitôt, et arrêter le changeur de voix arrête aussi le son.
- Faites un appui long sur un extrait pour en sélectionner plusieurs, puis supprimez, renommez ou déplacez vers un autre groupe.
- « Écouter pendant l'envoi au micro » (un seul interrupteur pour les packs de sons et l'audio local, comme « Répéter en boucle pendant l'envoi ») : pendant l'envoi à votre interlocuteur, joue aussi une copie sur votre téléphone au volume des médias (haut-parleur ou casque actuel). **Le retour en direct ne contient que votre voix, pas les effets sonores** ; activez cette option pour entendre sur le téléphone les effets que vous envoyez ; le son s'entend même quand le retour est activé. Le son ainsi diffusé peut être capté par le micro ; un casque est recommandé.

> En Mode normal, il n'y a pas d'injection dans le micro ; les effets sonores sont joués sur le haut-parleur.

---

## Partager et Ouvrir avec

Utilisez « Partager » ou « Ouvrir avec » sur un fichier dans QQ / WeChat / un gestionnaire de fichiers ; MicMask n'a qu'une seule entrée : **Importer dans MicMask**. L'application oriente automatiquement selon le type de fichier :

| Fichier | Destination |
| --- | --- |
| Pack de sons `.mim3` | Importation du pack de sons, ouvre la page « Sons » |
| Fichiers de modèle (`.zip` / `.pth` / `.onnx` / `.index` / `.bin`) | Importation de voix (comme « Importer un modèle ») |
| Audio ordinaire (mp3 / wav / m4a / ogg / flac, etc.) | Une boîte de dialogue pour choisir : **Conversion de fichier** (un extrait à la fois ; s'il y en a plusieurs, le premier est ouvert), **Importer un audio local** (sélection multiple, importé dans « Sons → Audio local ») ou **Ajouter à un pack de sons** (ajouté au groupe « Mes sons ») |
| Tout le reste | Indique que le fichier n'est pas reconnu |

> Le système ne peut pas décoder les fichiers vocaux SILK de QQ / WeChat ; si vous choisissez « Conversion de fichier » ou « Importer un audio local », on vous demande de les convertir d'abord en mp3 / wav.

---

## Link

*(Absent de la version hors ligne : Link envoie de l'audio sur le réseau, la page, la connexion à distance et l'affichage des performances sont donc retirés. Cette section décrit la version en ligne.)*

Emplacement : barre du bas **Link**. Envoie de l'audio entre un téléphone et un PC (MicMask pour PC ou le client PC MicYou), ou entre deux téléphones. De haut en bas, la page contient : **Envoi**, **Réception**, Avancé (dont « Changer la voix pour les autres ») et la connexion à distance.

> Depuis la version 2.1.1-alpha.25, la page Link est revenue à deux cartes, « Envoi » et « Réception », et **les deux peuvent être activées en même temps** (le « choix d'un mode parmi quatre » des versions alpha.19 à 24 a disparu). Les anciens réglages sont convertis automatiquement lors de la mise à jour : envoyer la voix changée → Envoi ; recevoir et injecter → Réception ; demander à l'autre côté de changer ma voix → Envoi + Réception ; changer la voix pour les autres → uniquement « Changer la voix pour les autres » sous Avancé.

### Envoyer, recevoir, convertir pour l'autre appareil

- **Envoi** : touchez un appareil dans la carte Envoi (ou scannez un code QR / tapez une adresse) pour commencer à envoyer. **Ce qui est envoyé est choisi automatiquement** :
  1. Pendant que Réception injecte → envoie le **vrai micro** (pris par le service d'injection ; le son reçu n'est jamais renvoyé, il n'y a donc pas de boucle) ;
  2. sinon, si ce téléphone change sa voix → envoie la **voix changée** (l'autre côté entend le résultat) ;
  3. ni l'un ni l'autre → l'application enregistre elle-même le **micro brut**.
- **Réception** : activez l'interrupteur et ce téléphone se met à l'écoute ; la carte affiche le code d'appairage, un code QR et l'adresse de ce téléphone. Le son reçu **remplace le micro pour les applications cibles de ce téléphone** (il faut Shizuku / ROOT / le mode d'autorisation système ; le Mode normal peut seulement le diffuser par le haut-parleur). Tant que ce téléphone change sa propre voix, le son reçu est diffusé par le haut-parleur, puis repasse en injection quand le changement de voix local s'arrête.
- **Changer la voix pour les autres** (sous « Avancé ») : ce téléphone sert de nœud d'inférence ; quand un appareil connecté (un autre téléphone ou un PC) le demande, il change la voix de cet appareil avec la voix actuelle de ce téléphone et la renvoie sur la même connexion. **Il change seulement la voix de l'autre côté et n'injecte jamais le son de l'autre côté dans ce téléphone** ; pour injecter le son reçu sur ce téléphone, activez « Réception » séparément. L'utiliser en même temps que le changement de voix local partage la puissance de calcul ; la page vous en avertit mais ne l'empêche pas.
- **Demander à l'autre appareil de changer ma voix** (sous « Avancé », activé par défaut) : quand « Réception » est activé sur ce téléphone, se connecter à un appareil où « Changer la voix pour les autres » est activé lui demande automatiquement de changer votre voix : ce téléphone envoie votre vraie voix, l'autre côté la change et la renvoie, et ce téléphone l'injecte dans l'application cible. Si l'autre côté désactive « Changer la voix pour les autres », est occupé ou si l'inférence échoue, on revient à un simple envoi et la carte Envoi le signale. Désactivez-le si vous n'en voulez pas.

**Comment se connecter (cas général)** : mettez les deux appareils sur le même Wi-Fi (5 GHz recommandé) ou ouvrez un point d'accès sur l'un d'eux. L'appareil auquel on se connecte active « Réception » (ou « Changer la voix pour les autres »), et la page affiche un code QR et un code d'appairage ; l'appareil qui se connecte le touche dans la liste des appareils de la carte Envoi (en saisissant le code d'appairage si demandé) ou touche « Scanner ». Les appareils déjà connectés une fois sont mémorisés et se reconnectent automatiquement à la prochaine ouverture de l'application (« Réception » est aussi rétabli automatiquement). Si vous n'êtes pas sur le même réseau, utilisez la [Connexion à distance](#connexion-à-distance-repliée-par-défaut) ci-dessous.

**USB vers un PC** : avec adb installé sur le PC et le débogage USB activé sur le téléphone, cliquez sur « Connexion USB en un clic » dans MicMask pour PC (ou laissez « Connexion USB automatique » activé ; vous pouvez aussi lancer `adb reverse tcp:47310 tcp:47310` vous-même). Tapez ensuite **127.0.0.1** dans « Envoi » sur le téléphone (avec le code d'appairage affiché sur le PC). En USB, il n'y a que cette seule connexion, et **les deux sens l'utilisent** :

- Téléphone → PC : « Envoi » du téléphone se connecte à 127.0.0.1, c'est tout.
- PC → téléphone : la redirection USB occupe le port de réception 47310 du téléphone, « Réception » sur le téléphone n'écoute donc plus lui-même, et la carte affiche « La redirection USB utilise le port 47310 : connectez-vous à 127.0.0.1 dans Envoi… ». Laissez « Réception » activé sur le téléphone et « Envoi » connecté à 127.0.0.1, puis envoyez vers ce téléphone depuis l'application PC ; le son du PC revient au téléphone sur la même connexion et est injecté (comme pour « envoyer et recevoir en même temps », « Envoi » du téléphone prend alors le vrai micro, il n'y a donc pas de boucle).
- Après avoir débranché le câble USB, « Réception » sur le téléphone reprend son écoute normale en quelques secondes, et les connexions Wi-Fi continuent de fonctionner.

> C'est pourquoi, dans les versions précédentes, « Réception » sur le téléphone répétait « le port 47310 est utilisé » et réessayait toutes les 5 secondes pendant que l'USB était connecté. Quand le port est vraiment pris par un autre programme, les nouvelles tentatives automatiques s'espacent peu à peu (5, 10, 30, 60 secondes) et s'arrêtent après 10 essais ; désactivez puis réactivez « Réception » pour réessayer.

### Ce que joue le retour

Le retour de Link (Avancé → Retour de Link) joue **le son qui arrive finalement dans l'application cible** ; portez un casque :

- **En réception et injection** : joue le son reçu et injecté. Par exemple, quand un changeur de voix sur le PC traite le son et le renvoie au téléphone, le retour joue la voix changée du PC, pas celle du téléphone.
- **Envoi seul, ce téléphone changeant sa voix** : joue la voix changée de ce téléphone (le retour du service d'injection).
- **Envoi seul, ce téléphone ne changeant pas sa voix** : demande à l'autre côté de renvoyer ce qu'il reçoit (faible débit) ; si l'autre côté a une version plus ancienne ou ne le renvoie pas, la voix brute locale peut être jouée (marquée « brut »).
- **Quand vous demandez à l'autre côté de changer votre voix** : joue la voix changée que l'autre côté renvoie.

Si le retour est trop faible, réglez **Volume du retour** sous « Retour de Link » sur +6 / +12 / +18 dB (limité en douceur automatiquement après amplification). Cela ne change que le retour que vous entendez, pas le son envoyé à l'application cible ni à l'autre côté. Si l'autre côté est fort mais que vous l'entendez faiblement, exportez le journal et regardez « level » dans les lignes « Link: receive ← » : une parole sous −30 dBFS signifie que le son envoyé par l'autre côté est lui-même faible, vérifiez donc le volume de la sortie du logiciel ou de l'appareil de capture de l'autre côté.

### 8 montages (deux appareils, l'un des deux a le micro)

Décidez d'abord **qui parle (quel appareil a le micro)**, **qui change la voix** et **dans quelle application, sur quel appareil, le son doit arriver**, puis réglez le tout comme dans le tableau. Pour « injecter », le téléphone concerné a toujours besoin de Shizuku, de ROOT ou du mode autorisation système (ou du module MicMask).

| N° | Deux appareils | Micro sur | Qui change la voix | Réglage de A | Réglage de B | Le son arrive dans |
| --- | --- | --- | --- | --- | --- | --- |
| 1 | Téléphone A → Téléphone B | A | A (MicMask) | Démarrer le changement de voix sur l'onglet Voix ; Link « Envoi », toucher B | « Réception » | L'application cible de B |
| 2 | Téléphone A ↔ Téléphone B | B | A (MicMask) | Avancé « Changer la voix pour les autres » | « Réception » + « Envoi », toucher A (demande automatiquement à l'autre appareil) | L'application cible de B |
| 3 | Téléphone A → PC B | Téléphone | Téléphone (MicMask) | Démarrer le changement de voix ; « Envoi », toucher le PC | Application PC « Réception », « Lire sur » CABLE Input | Le logiciel du PC qui utilise « CABLE Output » comme micro |
| 4 | Téléphone A ↔ PC B | PC | Téléphone (MicMask) | Avancé « Changer la voix pour les autres » | Application PC « Demander au téléphone de changer ma voix » + se connecter au téléphone ; « Réception » joue sur CABLE Input | Le logiciel du PC qui utilise « CABLE Output » |
| 5 | PC A → Téléphone B | PC | Changeur de voix sur le PC (RVC, etc.) | Application PC « Envoi », « Source d'entrée » = la sortie du changeur de voix | « Réception » | L'application cible du téléphone B |
| 6 | PC A ↔ Téléphone B | Téléphone | Changeur de voix sur le PC | Application PC « Réception » (lire sur = entrée du logiciel) + « Envoi » (source d'entrée = sortie du logiciel) | « Envoi », toucher le PC + « Réception » | L'application cible du téléphone B |
| 7 | PC A → PC B | A | Logiciel sur A (facultatif) | Application PC « Envoi », source d'entrée = micro ou sortie du logiciel | Application PC « Réception », lire sur CABLE Input | Le logiciel de B qui utilise « CABLE Output » |
| 8 | PC A ↔ PC B | B | Logiciel sur A | Application PC « Réception » (lire sur = entrée du logiciel) + « Envoi » (source d'entrée = sortie du logiciel) vers B | Application PC « Envoi » vers A + « Réception » qui joue sur CABLE Input | Le logiciel de B qui utilise « CABLE Output » |

Un par un :

1. **Téléphone A → Téléphone B, A parle, A change la voix, B injecte** : A démarre le changement de voix sur l'onglet Voix et touche B dans Link « Envoi » ; B active « Réception ». A envoie la voix changée et B la fait entrer dans son propre WeChat / QQ / jeu / enregistreur. Retour : A écoute sa propre voix changée ; B n'a pas besoin de retour (ce n'est pas la voix de B).
2. **Téléphone A ↔ Téléphone B, B parle, A change la voix de B, B injecte** (quand B est trop lent) : A active « Changer la voix pour les autres » sous « Avancé » (A a une voix sélectionnée et peut faire tourner la Voix IA) ; B active « Réception », puis touche A dans « Envoi ». Avec « Demander à l'autre appareil de changer ma voix » activé chez B, B le demande automatiquement à A : B envoie la vraie voix → A la change → elle est renvoyée à B → B l'injecte dans l'application cible. Le retour de B joue la voix changée que A renvoie. A change seulement la voix et n'injecte jamais le son de B dans A lui-même.
3. **Téléphone A → PC B, le téléphone parle et change la voix** (le téléphone comme micro à voix changée du PC) : le téléphone démarre le changement de voix et touche le PC dans « Envoi » ; l'application PC active « Réception » avec « Lire sur » réglé sur **CABLE Input** (VB-CABLE, installable en un clic dans l'application PC). Le logiciel de discussion / de jeu / d'enregistrement du PC choisit **CABLE Output** comme micro.
4. **Téléphone A ↔ PC B, le PC parle, le téléphone change la voix du PC** : le téléphone active « Changer la voix pour les autres » sous « Avancé » ; l'application PC active « **Demander au téléphone de changer ma voix** », règle « Source d'entrée » sur le micro du PC et se connecte au téléphone (« Changer la voix pour les autres » doit être activé sur le téléphone ; il porte la mention « peut changer la voix pour les autres » dans la liste). Le PC envoie la vraie voix → le téléphone la change → elle est renvoyée au PC et jouée sur l'appareil « Lire sur » (choisissez CABLE Input), et le micro du logiciel PC est réglé sur CABLE Output. Le retour du PC joue la voix changée que le téléphone renvoie.
5. **PC A → Téléphone B, le PC parle, un changeur de voix sur le PC change la voix, le téléphone injecte** : MicMask pour PC **ne change pas les voix lui-même** ; cela revient à un logiciel que vous installez, comme RVC ou w-okada. Réglez l'entrée du logiciel sur le micro du PC et sa sortie sur un câble virtuel (ou n'importe quel haut-parleur) ; dans « Envoi » de l'application PC, réglez « Source d'entrée » sur ce câble virtuel (ou « App : nom du logiciel » pour capturer par processus). Le téléphone active « Réception » et le son est injecté dans l'application cible du téléphone (il faut Shizuku / ROOT / autorisation système / module). Utile dans des cas comme l'enregistreur système vivo / iQOO, où le système rend l'enregistrement muet dès que le téléphone ouvre son micro ; le téléphone ne doit alors **pas** activer « Envoi » (cela utiliserait le micro du téléphone).
6. **PC A ↔ Téléphone B, le téléphone parle, un changeur de voix sur le PC change la voix, le téléphone injecte** (le montage à double sens de la version alpha.17) : le téléphone active « Réception » puis touche le PC dans « Envoi » (le téléphone envoie le vrai micro). L'application PC active à la fois « Réception » et « Envoi », câblés ainsi : **« Lire sur » de l'application PC = l'entrée du changeur de voix** (par exemple lire sur CABLE Input, avec l'entrée du logiciel réglée sur CABLE Output), et **la sortie du changeur de voix = « Source d'entrée » de l'application PC** (un autre câble virtuel, ou « App : nom du logiciel »). Vraie voix du téléphone → changée par le logiciel du PC → renvoyée au téléphone → le téléphone l'injecte dans l'application cible. Le retour du téléphone joue la voix changée du PC. Le téléphone lui-même ne doit **pas** démarrer le changement de voix (sinon le son reçu sort du haut-parleur au lieu d'être injecté). Le « schéma de référence des périphériques audio » de l'application PC vous aide à vérifier le câblage de ces deux câbles.
7. **PC A → PC B, A parle** : les deux ont MicMask pour PC. « Envoi » de A se connecte à B avec « Source d'entrée » réglée sur le micro (ou sur la sortie d'un changeur de voix sur A) ; « Réception » de B joue sur CABLE Input, et le logiciel de B utilise CABLE Output comme micro. Les applications PC ne font que la liaison ; le traitement revient à votre propre logiciel.
8. **PC A ↔ PC B, B parle, un logiciel sur A traite la voix** : « Envoi » de B se connecte à A (source d'entrée = micro de B) pendant que « Réception » de B joue sur CABLE Input ; « Réception » de A joue sur l'entrée du changeur de voix, et « Envoi » de A se connecte à B avec source d'entrée = sortie du changeur de voix. Le logiciel de B utilise CABLE Output comme micro.

> Conseil : si l'envoi et la réception sont activés tous les deux et que l'autre personne utilise un haut-parleur, elle peut entendre de l'écho ; portez un casque. Un téléphone qui envoie et reçoit en même temps ouvre son propre micro, et le système peut rendre certaines applications muettes (voir la section vivo / iQOO ci-dessous).

### Avancé (replié par défaut)

Touchez « Avancé ▾ » ; les éléments sont, dans l'ordre :

1. **Connexion automatique** (activée par défaut) : à l'ouverture de l'application, rétablit la réception, se connecte aux appareils appairés et se reconnecte automatiquement après une coupure. Si vous touchez vous-même « Arrêter l'envoi », l'envoi automatique ne reprend que lorsque vous rétablissez la connexion à la main.
2. **Nom de l'appareil** : le nom que les autres voient quand ils cherchent sur le réseau local et se connectent.
3. **Protocole de transport** : celui de MicMask (chiffré, recommandé) ou compatible MicYou (non chiffré, PCM uniquement). Ne peut pas être changé pendant un envoi ou une réception.
4. **Codec préféré** : Opus (économise des données, résiste à la perte de paquets) ou PCM (USB / point d'accès direct). La préférence du récepteur l'emporte : quand ce téléphone reçoit, l'autre appareil envoie avec le codec réglé ici ; quand ce téléphone envoie, il utilise le réglage du récepteur, pas celui-ci. Quand un téléphone envoie vers l'application PC, c'est le « codec de réception (téléphone → PC) » de l'application PC qui est utilisé (Opus par défaut) ; pour utiliser PCM, changez-le dans l'application PC (désactivez-y d'abord la réception). Le codec réellement utilisé est indiqué dans la ligne d'état de l'envoi et dans la ligne du journal « Link: send codec → … using X per the receiver's preference ».
5. **Retour de Link** : voir « Ce que joue le retour » ci-dessus ; portez un casque.
6. **Affichage des performances** : une petite capsule en haut de l'écran qui montre la latence de bout en bout, la gigue / le tampon, la perte de paquets, le débit, le temps de calcul de l'autre appareil et la charge du processeur ; touchez pour passer de l'affichage complet à l'affichage compact, appui long pour déplacer. La première fois, autorisez « Superposition aux autres applications ».
7. **Pas de chiffrement dans les tunnels** : ne concerne que les connexions à travers des tunnels VPN comme Tailscale / WireGuard / ZeroTier / EasyTier, et seulement quand l'option est activée sur les deux appareils ; les connexions en réseau local et directes par Internet sont toujours chiffrées.
8. **Changer la voix pour les autres** (protocole MicMask uniquement) : voir plus haut. Quand l'option est activée, trois options de prétraitement apparaissent dessous : débruiter la voix de l'autre personne, suspendre le calcul quand elle se tait, et utiliser son empreinte vocale pour écarter les autres voix.
9. **Demander à l'autre appareil de changer ma voix** (protocole MicMask uniquement, activé par défaut) : voir plus haut.

À la fin se trouve « Mode d'emploi », qui couvre la connexion à un PC, l'USB et la connexion entre réseaux différents.

### Connexion à distance (repliée par défaut)

En bas de la page Link. Pour quand les deux appareils ne sont pas sur le même réseau : activez-la, téléchargez le module complémentaire comme demandé, connectez-vous au même compte Tailscale, puis choisissez l'autre appareil dans la liste. Le nœud tourne dans le processus de l'application ; les connexions à distance sont coupées quand le système gèle ou ferme l'application. Avec les réseaux EasyTier, ZeroTier ou WireGuard, tapez simplement l'adresse de l'autre appareil marquée VPN ; depuis la version 0.1.0-alpha.6 de l'application PC, ces cartes réseau virtuelles sont aussi reconnues à leur nom d'affichage (« Pas de chiffrement dans les tunnels » s'applique alors).

### Enregistreur système vivo et iQOO

Sur certains téléphones vivo / iQOO, dès que MicMask utilise le micro du téléphone, le système coupe l'enregistreur système, et aucune méthode d'enregistrement ne peut lever cela ; la ligne d'état propose d'utiliser Link. Dans ce cas, suivez le [montage 5](#8-montages-deux-appareils-lun-des-deux-a-le-micro) : changez la voix avec un changeur de voix sur un PC, envoyez-la au téléphone avec MicMask pour PC, et activez seulement « Réception » sur le téléphone, pas « Envoi » (quand le téléphone n'ouvre pas son propre micro, l'enregistreur système enregistre normalement). *(La version hors ligne n'a pas Link, ce contournement n'y est donc pas disponible.)*

---

## Utilisation dans QQ / WeChat / les jeux

Avec le mode Shizuku comme exemple :

1. Vérifiez que Shizuku fonctionne, que le mode de fonctionnement de MicMask est « Mode Shizuku » et qu'il affiche « Autorisé » (ou utilisez le mode ROOT / le mode autorisation système).
2. Laissez la portée sur « Détection automatique », ou choisissez « Manuel » et cochez QQ / WeChat / le jeu sous « Applications cibles ».
3. Sélectionnez une voix dans MicMask et touchez « Démarrer ». Il est conseillé d'activer aussi la fenêtre flottante, pour changer de voix et arrêter depuis les autres applications.
4. Passez sur QQ / WeChat / le jeu et lancez un appel vocal, envoyez un message vocal ou ouvrez le chat vocal du jeu comme d'habitude. Votre interlocuteur entend la voix changée.
5. Pour entendre votre propre voix changée, mettez un casque et activez « Retour audio en direct ».
6. Quand vous avez terminé, touchez « Arrêter » dans la fenêtre flottante ou dans l'application. Si une application n'a plus de son après l'arrêt, voir [Dépannage](#dépannage).

Conseils :

- Si la latence semble forte dans les jeux ou les appels, essayez le niveau « Standard 0,3 s » dans les paramètres avancés de l'IA (si le téléphone suit).
- Si votre interlocuteur dit que votre voix est faible ou déformée, réglez « Gain de volume ».
- Si le son est étouffé, essayez de désactiver « Mode de réduction de bruit » dans Réglages → Réglages du changement de voix (le micro brut est alors utilisé).

En Mode normal : maintenez « Maintenir pour enregistrer une phrase » pour enregistrer et relâchez pour la convertir et la jouer sur le haut-parleur ; il faut tenir le téléphone près de l'autre appareil ou utiliser le haut-parleur pendant un appel. Votre interlocuteur entend aussi votre vraie voix, l'effet est donc limité.

---

## Lire la ligne d'état des performances

Pendant le changement de voix IA en temps réel, la carte du haut affiche un résumé des performances sur une ligne, par exemple :

```text
Latency ~516 ms · real-time factor 0.55
```

| Champ | Signification |
| --- | --- |
| Latence ~ | Temps approximatif entre le moment où vous parlez et celui où le son est remis au mixeur du système = **longueur de bloc + file du bloc prêt à la sortie + tampon de sortie** (les trois figurent dans les détails dépliés). En version 2.1.2-alpha.6 et antérieures, après l'ouverture du micro, « en attente avant le mixeur » était utilisé à la place du tampon de sortie : la longueur de bloc et le temps de traitement étaient comptés deux fois et l'affichage était trop élevé de plusieurs centaines de ms jusqu'à un changement de voix à chaud ; la latence audio réelle n'était pas touchée. N'inclut pas le traitement propre à l'autre application (QQ / WeChat, etc.) ni le temps de réseau |
| Facteur temps réel (RTF) | **Charge de l'étape ÷ longueur de bloc**, c'est-à-dire le « × le bloc » des détails. **Proche de 1, cela signifie des coupures** ; au-dessus de 0,9, un ⚠ apparaît en fin de ligne |

Dans l'exemple : bloc 300 ms + file du bloc prêt à la sortie 96 ms + tampon de sortie 120 ms ≈ 516 ms ; charge de l'étape 166 ms ÷ 300 ms ≈ 0,55.

Touchez la ligne d'état pour déplier les détails :

- **X ms en attente avant le mixeur · Charge de l'étape Y ms (R× le bloc)** : en attente = son déjà calculé qui attend dans le tampon de sortie que le mixeur du système le prenne (calculé d'après l'avancement en échantillons de cette capture et du mixeur) ; charge de l'étape = le temps du plus lent entre l'extraction des caractéristiques et la synthèse vocale (la somme des deux quand elles se suivent) ; R = charge de l'étape ÷ longueur de bloc. Quand un service plus ancien n'indique pas l'attente, cette ligne affiche « Charge de l'étape X ms · Bloc Y ms ».
- **Caractéristiques X / Y ms (médiane/p95)** : temps d'extraction des caractéristiques HuBERT + extraction de la hauteur (index compris). Avec FCPE comme algorithme de hauteur, il est en général nettement plus petit.
- **Synthèse X / Y ms (médiane/p95)** : temps du synthétiseur vocal.
- **File du bloc prêt à la sortie X / Y ms (médiane/p95) · Bloc Z ms** : temps entre la fin de l'enregistrement d'un bloc et la fin du calcul, quand le résultat entre dans la file de sortie (auparavant « de bout en bout »).
- **Hors budget / blocs perdus / blocs silencieux** : le nombre de blocs dont le calcul a dépassé la longueur de bloc, les blocs jetés et les blocs sautés parce qu'ils étaient sous le seuil de silence. Avec la planification alpha.27, quand le traitement ne suit pas, le bloc est jeté et remplacé par du silence (comportement d'alpha.27) ; avec la planification PR #3, « Gestion du retard d'entrée » s'applique : quand le retard dépasse la limite, les pauses entre les phrases sont d'abord compressées, et seulement si cela ne suffit pas, le segment de parole le plus ancien est abandonné (avec un très court fondu de sortie / d'entrée au raccord) ; les segments de parole abandonnés comptent comme des blocs perdus : on a l'impression de perdre de temps en temps un demi-mot, au lieu de prendre toujours plus de retard et d'avaler finalement un passage au hasard. Des pertes de blocs fréquentes signifient que le téléphone ne tient pas à ce moment-là ; passez au niveau économie d'énergie ou laissez le téléphone refroidir.
- **Tampon de sortie / sous-alimentations / micro / applications qui enregistrent** : longueur de la file de sortie, nombre de coupures, niveau du micro et nombre d'applications cibles qui enregistrent en ce moment.
- **File de capture / entrée écrasée pendant cette session** : la quantité d'enregistrement que le calcul n'a pas encore prise, et la durée totale écrasée par de nouveaux enregistrements quand le calcul n'a pas pu suivre (affiché seulement avec les versions du service qui le permettent).

Le temps d'attente ne va que jusqu'au mixeur du système ; le moment où l'application cible (QQ / WeChat, etc.) reçoit vraiment le son doit être mesuré à part, avec des enregistrements aux deux extrémités.

Quand vous ne parlez pas, la ligne affiche « En attente de parole… · Bloc X ms ».

Comment la lire :

- Le « facteur temps réel » (c'est-à-dire « × le bloc ») reste au-dessus de 0,9 et les coupures continuent d'augmenter → passez au niveau Économie d'énergie 0,5 s, fermez les applications en arrière-plan ou laissez le téléphone refroidir ; sur les téléphones Dimensity, arrêtez le changement de voix et lancez une fois le « Test de performance ».
- L'alerte « hors budget » n'apparaît que lorsqu'un seul étage (caractéristiques ou synthèse) dépasse la longueur de bloc, ou que la file du bloc prêt à la sortie dépasse deux fois la longueur de bloc ; au plus une fois toutes les 5 secondes.

### L'onglet Téléphone (cette version)

Emplacement : barre du bas **Téléphone**. Il ne fait que lire des valeurs : rien n'est conservé ni envoyé.

- **Caractéristiques** : modèle, version d'Android, puce, cœurs du processeur avec leur vitesse maximale, puce graphique, puce d'IA, mémoire et stockage.
- **Utilisation actuelle** : mis à jour toutes les quelques secondes tant que l'onglet est ouvert. Charge du processeur, de la puce graphique et de la mémoire, part de MicMask, température et retard de la voix IA en cours. La charge du processeur entier ne peut être lue que pendant que le changeur de voix tourne. La charge graphique peut être lue sur beaucoup de téléphones Snapdragon, MediaTek et Exynos ; les autres affichent « Indisponible ». Aucun téléphone n'indique la charge de sa puce d'IA : l'onglet dit seulement si MicMask l'utilise.
- **Tous les processus** (sous « Utilisation actuelle ») : chaque programme qui tourne sur le téléphone avec sa part du processeur et sa mémoire, mis à jour toutes les 3 secondes. Filtrez par applications, système ou MicMask, et triez par processeur ou mémoire. Sous MicMask, vous voyez aussi chaque partie de l'IA : comprendre la parole, la hauteur, fabriquer la voix. Android ne montre à une application que ses propres processus : la liste complète a donc besoin du processus vocal de MicMask. Touchez « Afficher tous les processus » pour le démarrer avec Shizuku ou ROOT (aucune voix n'est changée par cela). En mode autorisation système, seuls les processus de MicMask peuvent être affichés. La page ne fait que regarder : elle ne peut pas fermer de programmes, et rien n'est conservé ni envoyé.
- **Qui fait quoi** : quel processeur fait quel travail, avec les réglages décrits sous [Changement de voix IA en temps réel](#changement-de-voix-par-ia-en-temps-réel).
- **Vitesse possible** : le test de performance. Importez d'abord les modèles d'IA et une voix. Il indique ensuite, pour des morceaux de 0,15 à 0,5 seconde, quelle part du temps le téléphone est occupé et de combien la voix a du retard sur vous. Jusqu'à 80 %, tout est fluide ; jusqu'à 100 %, c'est juste ; au-delà, le son se hache. Les premières lignes le disent avec des mots, séparément pour les voix entraînées (RVC) et pour les voix clonées : fluide, tout juste, ou trop lourd pour ce téléphone, et quoi faire alors. En dessous figurent les temps de chaque processeur. Les chiffres viennent d'une seule voix lors d'un court test : un téléphone chaud ou un jeu au premier plan seront donc plus lents ; l'application dans laquelle vous parlez ajoute son propre retard.
- **Réglages pour ce téléphone** (sous « Vitesse possible ») : ce qui est réglé maintenant → ce que le test conseille, pour la vitesse, les threads, la méthode de hauteur, chaque processeur et les étapes d'affinage. « Réglage automatique » (activé par défaut) applique aussitôt le résultat et passe à la méthode de hauteur plus légère FCPE si le téléphone ne suit pas pendant un appel ; il vous prévient quand il le fait. Désactivez-le pour ne recevoir que des conseils : « Appliquer le conseil » les reprend, « Tout régler vous-même » ouvre chaque réglage un par un. Ce sont les mêmes réglages que sous Voix IA → Avancé.

### Tout tester (cette version)

Où : barre du bas **Téléphone** → **Tout tester**. La page vous guide à travers neuf vérifications et dit après chacune si cela fonctionne sur ce téléphone. Il faut environ 10 minutes. Vous pouvez arrêter, passer une étape et continuer un autre jour ; les résultats restent.

Avant de commencer : mettez un casque, installez-vous dans une pièce calme et terminez tous les appels. Une étape arrête le changement de voix un moment : une application qui enregistre pendant ce temps reçoit votre vraie voix. Si un appel est en cours, ou si une application enregistre à travers MicMask, l'étape ne démarre pas.

1. **Préparation** : autorisation du micro, mode de fonctionnement, Muet, exception de batterie et mémoire libre.
2. **Son vers les autres applications** : envoie un son de test et vérifie que les applications le reçoivent.
3. **Voix de base** : vous lisez une phrase deux fois, d'abord avec votre voix normale, puis transformée. MicMask choisit une voix protégée nettement plus haute ou plus basse que la vôtre, enregistre ce qu'une application entend et vérifie le volume, les coupures, la hauteur et, si le modèle d'empreinte vocale est présent, à quel point on vous reconnaît encore. Ensuite il fait écouter l'enregistrement et demande si cela vous ressemblait.
4. **Voix IA** : la même chose avec la voix que vous utilisez. L'étape vérifie aussi que le téléphone suit. Seulement si une voix est installée.
5. **Carte son virtuelle** : la même chose avec vos réglages de carte son.
6. **Parole** : le téléphone a-t-il compris la phrase, et la voix de synthèse est-elle arrivée à temps ? Seulement si un modèle de reconnaissance et une voix sont installés.
7. **Expressions et sons** : envoie une expression et vérifie que les applications l'entendent.
8. **Muet et Arrêter** : les applications ne doivent rien entendre quand Muet est activé, et le micro doit être libre après Arrêter.
9. **Un vrai appel** : passez un appel de test ou envoyez un message vocal dans votre application habituelle, puis répondez à trois questions. Seule cette étape montre ce qui arrive vraiment à l'autre bout.

✓ signifie que cela fonctionne, ⚠ que cela fonctionne mais peut être amélioré, ✗ que cela ne fonctionne pas, – que l'étape a été passée. Si quelque chose ne va pas, une ligne dit quoi essayer.

Si l'étape 3 dit **Les applications semblent encore entendre votre vraie voix**, ne comptez pas sur le changement de voix avant que l'étape réussisse.

**Ce que le test ne peut pas faire** : en mode autorisation système, avec le câble et avec le module MicMask, le téléphone ne peut pas s'écouter lui-même, et le mode Normal ne change pas la voix pendant les appels. Ces étapes y sont passées ; utilisez l'étape 9.

**Vos réglages** reviennent après chaque étape. Si le changement de voix était actif, il redémarre, et le téléphone reste sur Muet jusque-là.

**Le rapport** en bas de la page contient la version de l'application, la version d'Android, le modèle du téléphone, le processeur, le résultat et les chiffres de chaque étape et les types d'erreurs. Il ne contient aucun enregistrement, rien de ce que vous avez dit, aucun nom et aucun nom de fichier. Il est en anglais. Rien n'est envoyé tout seul : touchez « Copier le rapport » ou « Partager le rapport » et choisissez qui le reçoit. Les enregistrements du test restent seulement en mémoire et disparaissent quand vous lancez l'étape suivante ou quittez la page.

### Latence trop élevée ? (autotest en un appui)

Le changement de voix IA tourne entièrement sur le téléphone (rien ne part dans le cloud) et il est très exigeant : un téléphone haut de gamme est recommandé. Pour les situations exigeantes comme les gros jeux, la version en ligne conseille d'utiliser [Link](#link) pour confier le changement de voix à un PC ou à un autre téléphone, ce téléphone ne faisant qu'envoyer et recevoir le son.

Touchez « Latence trop élevée ? » à droite de la ligne d'état pour voir les facteurs courants et vérifier ce téléphone : puce, température, batterie et économie d'énergie, mémoire, processeur, état de fonctionnement (niveau / longueur de bloc / moteur de calcul / facteur temps réel), appareil de sortie, et une comparaison de latence « dans MicMask / après être passé à une autre application ». Chaque élément est marqué « OK / Vérifier / Effet important », suivi de conseils sans doublons ; ceux qui peuvent être appliqués en un appui ont un bouton (changer de niveau, mettre le vocodeur sur Auto, optimisation de la batterie, réglages d'économie d'énergie, ouvrir Link).

- **Facteur temps réel bas (< 0,7) mais latence élevée** : il y a assez de puissance de calcul ; la latence vient de la longueur de bloc et de la mise en tampon, passez à un niveau plus rapide.
- **Facteur temps réel proche de 1 ou au-dessus, ou blocs perdus récemment** : le téléphone est à sa limite et un niveau plus rapide n'aidera pas ; laissez-le refroidir, désactivez l'économie d'énergie, chargez-le, fermez les applications en arrière-plan, utilisez une voix plus légère ou utilisez Link.
- **Bridé pendant qu'une certaine application enregistre** : chaque fois qu'une application cible arrête d'enregistrer, MicMask note les blocs perdus de ce passage et la fréquence des grands cœurs. Si une application (par exemple le « maintenir pour parler » des messages privés de Kuaishou) perd ≥ 20 % des blocs pendant qu'elle enregistre et que la fréquence des grands cœurs est sous la moitié de son maximum, la ligne d'état indique « X est bridée pendant l'enregistrement » et le premier conseil de l'autotest le dit aussi : le système a limité la fréquence du processeur pour cette application (fréquent avec les règles d'énergie par application comme celles d'HyperOS), et quand le changement de voix ne suit pas, il avale un mot sur deux. Conseillé : réglez le mode de planification sous IA → Avancé → Expérimental → Diagnostic de planification sur « Auto » et la gestion du retard d'entrée sur « 3 blocs » (un appui dans l'autotest), activez le mode performance dans les réglages du système, et, après avoir fini de parler, attendez 1 à 2 secondes de plus avant de relâcher. Dès que cette application enregistre un passage normal, l'indication disparaît toute seule.
- **Surchauffe et bridage du téléphone** : quand l'état thermique du système est « modéré » ou plus, que la marge thermique est presque épuisée ou que le processeur est très chaud pendant le changement de voix (environ 95 °C ou plus), le premier conseil dit « Le téléphone chauffe et ralentit » : laissez-le d'abord refroidir (retirez la coque, ne jouez pas pendant la charge), fermez les applications en arrière-plan inutilisées, puis vérifiez de nouveau la latence.
- **Puce** : mesuré sur Snapdragon 8 Gen 3 et plus, et sur Dimensity 9400 et plus avec le NPU activé, la latence de la ligne d'état peut rester sous 1000 ms (environ 610 à 690 ms). Les puces Snapdragon, Dimensity et autres moins puissantes peuvent donner plus. Sur un téléphone Dimensity, essayez d'abord le NPU sous « Avancé → Moteur de calcul » ; le plus efficace reste un téléphone plus puissant.
- **Vocodeur NPU non utilisé** : si le vocodeur est réglé sur « NPU » mais que ce téléphone n'a pas pu l'utiliser cette fois, c'est le processeur qui fait le travail et la latence est plus élevée. Le premier conseil est alors de mettre le vocodeur sur « Auto » (un appui dans l'autotest) ; arrêtez le changement de voix et relancez le « Test de performance ».
- **Plus lent après être passé à un jeu ou à une autre application** : le système baisse la priorité de MicMask, et les jeux lui disputent aussi le processeur et la puce graphique. Verrouillez MicMask dans les applications récentes, désactivez l'optimisation de la batterie, gardez la fenêtre flottante activée, et baissez la qualité graphique et la fréquence d'images du jeu.

Si vous utilisez une voix RVC et que l'autotest affiche 2500 ms ou plus, un bouton « Essayer MeanVC2 » apparaît. Il ouvre « Extraire une voix » et compare les deux moteurs, voir [Cloner une voix à partir d'un enregistrement](#4-cloner-une-voix-à-partir-dun-enregistrement).

« Toujours trop élevée » en bas de la boîte de dialogue : la latence ne touche que le rythme de la conversation, pas la qualité du son que votre interlocuteur entend ; pour jouer entre amis ou discuter en vocal, elle n'a donc en général pas d'importance. Après confirmation, la ligne d'état affiche « Fluide / Lent » à la place (fluide = facteur temps réel < 0,85 et aucun bloc perdu dans les 30 dernières secondes) ; faites un appui long pour voir les chiffres un moment ; rétablissez-les sous IA « Avancé → Performances et latence → Afficher la latence en chiffres ». Le journal continue d'enregistrer les chiffres, et les journaux exportés contiennent le dernier résultat de l'autotest.

---

## Dépannage

### Une application n'a plus de son après l'arrêt

Touchez **Réglages → Autre → Rétablissement du son** (« Touchez si une application n'a plus de son »). Cela arrête l'injection, rétablit le vrai micro et remet l'autorisation `PLAY_AUDIO` sur autorisée si elle avait été mise sur refusée.

> Quand le journal indique « `PLAY_AUDIO` is denied for these apps », l'autorisation de lecture d'une application a été désactivée par le système ou un autre outil (**pas par MicMask**) ; « Rétablissement du son » la répare en un appui.

### Après le démarrage, mon interlocuteur n'entend rien, ou entend ma vraie voix

- Vérifiez que le mode de fonctionnement est le mode Shizuku et qu'il est autorisé, et que Shizuku tourne toujours (après un redémarrage du téléphone, il faut relancer Shizuku).
- Avec « Audio interne (module) » activé, touchez « Tout redémarrer » sous « Applications cibles de l'audio interne », ou forcez l'arrêt de l'application cible dans les réglages du système puis rouvrez-la.
- L'enregistreur système vivo / iQOO n'enregistre pas la voix changée : voir [Link](#enregistreur-système-vivo-et-iqoo).
- Avec la portée réglée sur « Manuel », vérifiez que l'application cible est cochée.
- Démarrez d'abord le changement de voix, puis lancez l'appel dans l'application cible ; si vous êtes déjà en appel, raccrochez et rappelez.
- Si la ligne d'état affiche une indication sur le micro (aucune donnée reçue du micro, silence total, coupé par le système), essayez d'activer « Enregistrement compatible ».
- Avec le micro d'entrée réglé sur « Casque Bluetooth », certaines combinaisons de téléphone et de casque n'enregistrent rien (le système n'a pas établi la liaison d'appel Bluetooth). MicMask réessaie une fois automatiquement ; s'il n'y a toujours pas de son, il utilise le micro du téléphone pour cette session et la ligne d'état indique « Le micro du casque Bluetooth est silencieux ; passage au micro du téléphone » ; dans ce cas, remettez le micro d'entrée sur « Auto ».
- Si la voix reste changée après avoir quitté l'application, ou si le changement de voix ne s'arrête pas, touchez **Réglages → Autre → Arrêter l'injection**.
- Si le message « rendue muette par le système » ou « utilisez Link » revient sans cesse pour une application, ou si l'ouverture du micro dans les appels n'obtient jamais la méthode d'enregistrement d'appel, et que vous avez déjà changé de casque et mis à jour le système : touchez **Réglages → Autre → Réinitialiser les sources** pour que MicMask choisisse de nouveau la prochaine fois.
- Le système de certains téléphones ne permet pas l'injection ; exportez les journaux et signalez le problème. Si toucher Démarrer affiche « Le système de ce téléphone ne laisse pas Shizuku / adb injecter dans le micro », voir [la section suivante](#démarrer-indique-le-système-de-ce-téléphone-ne-laisse-pas-shizuku--adb-injecter-dans-le-micro).
- Si chaque Démarrer signale « Échec du transfert des modèles : Échec de l'appel » ou « Service d'injection déconnecté », ou affiche « Ce Shizuku n'est pas la version officielle » : voir [cette section](#ce-shizuku-nest-pas-la-version-officielle).

### Démarrer indique « Le système de ce téléphone ne laisse pas Shizuku / adb injecter dans le micro »

Le journal indique « Live voice changing failed to start: this ROM's shell lacks the MODIFY_AUDIO_ROUTING permission ». Le système de ce téléphone ne donne pas au shell (les services lancés par Shizuku ou adb tournent en tant que shell) l'autorisation d'acheminer l'audio : MicMask ne peut donc pas faire entrer la voix changée dans le micro des autres applications. C'est une limite du système (ROM) ; **toucher de nouveau Démarrer ou relancer Shizuku n'y changera rien** (constaté sur certains Huawei sous Android 12 et certains Xiaomi sous Android 11).

- **Téléphone rooté** : flashez le [module MicMask](#module-micmask-facultatif-téléphones-rootés) et redémarrez, puis activez « Mode autorisation système » dans « Réglages → Mode de fonctionnement ». Le « Mode ROOT » seul ne marche en général pas non plus : quand le mode ROOT lance le service d'injection, il redescend lui aussi à l'identité shell.
- **Sans root** : vous ne pouvez utiliser que le [Mode normal](#mode-normal-aucune-autorisation-nécessaire) (enregistrer puis lire sur le haut-parleur ; votre interlocuteur peut entendre votre vraie voix), ou (version en ligne) utiliser [Link](#link) pour qu'un PC ou un autre téléphone change la voix et vous l'envoie (l'appareil qui reçoit doit aussi pouvoir injecter).

La première fois que MicMask rencontre cette erreur, il affiche une explication et mémorise le résultat pour « ce téléphone + le mode de fonctionnement actuel + la version actuelle de l'application » : ensuite, toucher Démarrer dans le même mode affiche directement l'explication sans lancer l'injection. Changer de mode de fonctionnement, basculer « Audio interne (module) », mettre à jour l'application ou le système relance la vérification automatiquement ; vous pouvez aussi toucher **Réglages → Autre → Réinitialiser les sources** pour effacer ce résultat à la main.

### « Ce Shizuku n'est pas la version officielle »

Dans le journal, le service d'injection se déconnecte quelques dizaines de millisecondes après s'être connecté (« Injection service connected: uid=2000 »), et la « tail of injection process stdout/stderr » contient `ClassNotFoundException: moe.shizuku.api.BinderContainer`, ou le mot `shizukucompat` apparaît ; l'interface affiche « Échec du transfert des modèles : Échec de l'appel », à chaque fois que vous touchez Démarrer.

Cause : ce téléphone a une **version tierce compatible avec Shizuku**, et non le Shizuku officiel de RikkaApps. Le code de cette version compatible qui lance le processus d'injection est défectueux : après avoir transmis le service d'injection, il n'arrive pas à lire ses propres données et fait quitter tout le processus, en emportant le processus d'injection. Ce n'est pas un problème de MicMask ni du système du téléphone ; relancer Shizuku ou réinstaller MicMask n'y changera rien.

La première fois que MicMask le détecte, il dit « Version non officielle de Shizuku détectée : MicMask lancera lui-même l'injection. Touchez à nouveau Démarrer », et la fois suivante il lance lui-même le processus d'injection (en contournant le lanceur de la version compatible). Si cela marche, il continue de lancer ainsi en mode Shizuku ; si le lancement par lui-même ne marche pas non plus, il affiche « Ce Shizuku n'est pas la version officielle » et mémorise le résultat pour « ce téléphone + mode de fonctionnement + version de l'application + Shizuku » : ensuite, toucher Démarrer affiche directement l'explication sans lancer l'injection.

Solution :

1. Désinstallez la version tierce compatible avec Shizuku.
2. Installez le Shizuku officiel : réalisé par RikkaApps, depuis [GitHub](https://github.com/RikkaApps/Shizuku/releases) ou Google Play (ou via le [site de Shizuku](https://shizuku.rikka.app/)), et lancez-le en suivant les étapes du [mode Shizuku](#mode-shizuku-recommandé).
3. Revenez à MicMask et autorisez de nouveau Shizuku. Après le passage à la version officielle, une nouvelle autorisation, un changement de mode de fonctionnement ou une mise à jour de l'application efface automatiquement le résultat ci-dessus ; vous pouvez aussi toucher **Réglages → Autre → Réinitialiser les sources** pour l'effacer à la main.

### « Impossible d'écrire dans le dossier de données externe de l'application » ou l'import d'une voix échoue

À l'ouverture de l'application, elle indique « Impossible d'écrire dans le dossier de données externe de l'application (Android/data/com.taocrypt.micmask) », ou l'import d'une voix .pth, les enregistrements QQ en attente, la synthèse vocale, etc. signalent « accès refusé » : le dossier existe toujours mais n'appartient plus à MicMask (fréquent après un effacement des données, une réinstallation ou une écriture par root / adb), et l'application ne peut donc plus y écrire.

- Supprimez tout le dossier `Android/data/com.taocrypt.micmask` avec un gestionnaire de fichiers (ou root), puis redémarrez MicMask : le système le recrée. Les enregistrements, les fichiers produits et les modèles qui s'y trouvent sont supprimés avec lui ; copiez-les d'abord ailleurs si vous en avez besoin.
- Depuis la version 2.1.4-alpha.4, l'import d'une voix .pth n'échoue plus à cause de cela : les modèles vont dans le dossier interne de l'application, et les anciens fichiers externes qu'on ne peut pas supprimer sont ignorés. Cet avis n'est affiché qu'une seule fois.

### Sifflement et écho

- Avec le haut-parleur, le son est repris par le micro et provoque un sifflement. **Portez un casque**, ou désactivez « Retour audio en direct ». Activer « Retour audio en direct » sans casque demande d'abord une confirmation (dans la fenêtre flottante, touchez de nouveau dans les 4 secondes).
- Activer « Mode de réduction de bruit » (annulation d'écho) réduit l'écho.
- **La voix de votre interlocuteur est changée par votre téléphone puis renvoyée, de plus en plus aiguë** (les deux sur haut-parleur avec les micros ouverts en même temps, par exemple un salon vocal QQ à micro libre) : sur haut-parleur, la voix de votre interlocuteur est captée par votre micro, changée et renvoyée, ce qui forme un écho ; chaque boucle décale de nouveau la hauteur, elle devient donc de plus en plus aiguë. Quand MicMask détecte « haut-parleur + application cible qui enregistre en continu + une autre application qui joue du son », il vous avertit une fois (avec une option « ne plus afficher »). Solutions :
  - **Portez un casque** (filaire ou Bluetooth). Dès que l'un de vous deux en porte un, la boucle est rompue ; le mieux est que vous en portiez un tous les deux.
  - Désactivez « Retour audio en direct » quand vous utilisez le haut-parleur.
  - Montez le seuil de silence (par exemple -45 dB ; si l'écho reste net, allez à -40 dB, et revenez en arrière si des mots sont avalés) ; baissez le volume de l'application cible et ne laissez pas le téléphone sur la table, micro tourné vers le son.
  - Enregistrez une empreinte vocale pour le **filtre d'empreinte vocale** et activez-le ; les voix qui ne ressemblent pas à la vôtre sont baissées. Si vous utilisez la mise au point vocale mais que le téléphone ne suit pas (le journal indique « nearest voice »), MicMask passe automatiquement sur haut-parleur au filtre d'empreinte vocale enregistré.
  - L'interrupteur « Annulation d'écho » n'annule que l'écho du retour / de l'aperçu d'enregistrement ; **il ne peut pas annuler la voix de votre interlocuteur que des applications comme QQ diffusent par le haut-parleur**.
- Sur haut-parleur, le gain automatique est limité à +6 dB (au casque, toujours +30 dB) pour éviter d'amplifier l'écho avec le reste ; si votre propre voix devient trop faible sur haut-parleur et est traitée comme du silence, baissez un peu le seuil de silence.

### En Mode normal, mon interlocuteur entend ma vraie voix (fuite à la lecture)

Le Mode normal peut seulement jouer la voix changée sur le haut-parleur, et le micro de l'application cible enregistre toujours votre vraie voix. C'est une limite propre au Mode normal ; pour remplacer complètement votre vraie voix, utilisez le mode Shizuku.

### Coupures, saccades, latence qui augmente

- Regardez le « facteur temps réel » de la ligne d'état : s'il est proche de 1, utilisez le niveau Économie d'énergie 0,5 s, ou gardez « Auto » pour qu'il baisse de niveau automatiquement.
- Utilisez d'abord les threads par défaut. Sur les téléphones Dimensity, arrêtez le changement de voix et comparez les modes de planification avec la voix actuelle dans « Test de performance », en vérifiant les résultats de sortie continue et de retard.
- Lancez le test sous **Téléphone → Vitesse possible**. Il dit si ce téléphone suit et le règle tout seul (« Réglages pour ce téléphone »).
- Si l'application dit « Le téléphone n'arrive pas à suivre cette voix », elle propose des solutions plus légères : la méthode de hauteur FCPE, une voix clonée, ou [Parler d'abord, envoyer ensuite](#parler-dabord-envoyer-ensuite-cette-version), qui ne se hache jamais.
- Quand le téléphone devient très chaud, le processeur ralentit ; retirez la coque et baissez la luminosité de l'écran.
- Quand MicMask est en arrière-plan, certains systèmes le brident, le temps de synthèse augmente nettement et une baisse de niveau automatique peut se déclencher.
- Touchez « Latence trop élevée ? » sur la ligne d'état pour l'autotest, voir [Latence trop élevée ? (autotest en un appui)](#latence-trop-élevée-autotest-en-un-appui).

### Le changement de voix s'arrête au bout d'un moment en arrière-plan

- De la version 2.1.1-alpha.19 à alpha.21, sur vivo, Xiaomi et d'autres téléphones, il s'arrêtait tout seul environ 20 secondes après le passage à une autre application ; c'est corrigé, passez donc à alpha.22 ou plus récent. Depuis alpha.23, sur les téléphones où MicMask ne peut pas voir les informations des processus (comme certains OPPO), le changement de voix n'est plus arrêté non plus quand l'application est restée longtemps sans répondre.
- Certains systèmes (ROM) ferment les applications en arrière-plan. Dans les réglages du système, autorisez le démarrage automatique / associé pour **MicMask et Shizuku**, mettez l'optimisation de la batterie sur « Sans restriction » et verrouillez MicMask dans les applications récentes ; sur vivo, activez aussi « Consommation élevée en arrière-plan ».
- **Réglages → Autre → Exception de batterie** l'ajoute en un appui (cela ne concerne que le processus de l'application, c'est-à-dire l'interface, la fenêtre flottante et Link ; pas le calcul de la voix dans le processus d'injection).

### Le premier mot est coupé

- Baissez « Seuil de silence » dans les paramètres avancés (-60 par défaut ; vous pouvez descendre jusqu'à -65, voire -70).
- Quand une application tierce (WeChat, QQ, etc.) ouvre le micro, l'enregistrement de MicMask peut être coupé par le système (limite d'enregistrements simultanés). Depuis la version 2.1.4-alpha.2, il reprend la main immédiatement dans ce cas au lieu d'attendre 2 secondes, et à l'ouverture du micro il retire davantage du silence accumulé avant que vous appuyiez, pour que la première phrase passe plus tôt. Si le début est encore avalé, exportez les journaux et signalez le problème (cherchez « target mic open » dans le journal).
- Si, sur un téléphone Snapdragon, la première phrase après un moment de silence est avalée, essayez « Avancé → Expérimental → Protection du début de phrase » ; la latence quand vous commencez à parler augmente légèrement (au plus environ une longueur de bloc), voir [Paramètres avancés](#paramètres-avancés).
- Avec un casque Bluetooth comme source d'entrée et « Utiliser seulement si nécessaire » activé, les premières 0,5 à 1,5 s environ sont le son du micro intégré, voir [Autres réglages du changeur de voix](#autres-interrupteurs-des-réglages-du-changeur-de-voix).

### L'import d'un .pth échoue

- Vérifiez qu'il s'agit d'un modèle RVC v1 / v2 avec hauteur (f0), à une fréquence d'échantillonnage de 32k / 40k / 48k.
- Les anciens fichiers `.pth` doivent être réenregistrés sur un PC avec une version récente de PyTorch.
- « Vocodeur non pris en charge » signifie que le modèle a été entraîné avec MRF HiFi-GAN ou RefineGAN (Applio) ; seul HiFi-GAN fonctionne.
- Le message d'erreur est affiché dans le résultat de l'import et aussi écrit dans le journal.

### Téléchargements lents ou interrompus

*(Absent de la version hors ligne, qui ne télécharge rien.)* Il s'agit en général d'un problème de réseau sans lien avec l'application. Quand un téléchargement reste très lent (moins de 100 Ko/s en moyenne pendant 15 secondes d'affilée) ou que le réseau tombe, l'application affiche une explication une fois (une seule fois par téléchargement). Vous pouvez :

1. Utiliser un dépôt de secours : ajoutez-le ou changez-en dans « Réglages → Dépôt de modèles » ; les adresses sont disponibles dans le groupe QQ ou le canal Tencent.
2. Essayer un autre réseau, par exemple les données mobiles (beaucoup d'utilisateurs disent que c'est plus rapide).
3. Aller dans la section « Partage de ressources » du canal Tencent, chercher # base models pour télécharger les deux modèles de base, puis télécharger les modèles de voix dont vous avez besoin et les importer dans l'application.

### Bloqué au démarrage ou redémarrage en boucle, le module s'est désactivé

Avec le module MicMask installé (build 4 et suivants, le zip de module 2.1.4-alpha.5) :

- **En général, vous n'avez rien à faire** : si le démarrage précédent ne s'est pas terminé, au démarrage suivant le module désactive automatiquement « Autorisation système » et « Audio interne » ; si le téléphone ne démarre toujours pas, il désactive tout le module au démarrage d'après. Quand des processus système redémarrent sans cesse et que le téléphone reste bloqué sur l'écran de démarrage, le module redémarre une fois le téléphone de lui-même ; s'il est complètement figé, appuyez longuement sur le bouton marche/arrêt (ou marche/arrêt + volume haut) pour forcer un redémarrage.
- Après le démarrage, l'ouverture de MicMask affiche « Dernier démarrage échoué, module réduit automatiquement ». Touchez d'abord « **Exporter les journaux pour les commentaires** » (l'export contient `module-diag/` : les étapes des 4 derniers démarrages, des instantanés des incidents et, avec root, un diagnostic complet ainsi que les journaux de démarrage gardés par KernelSU / APatch), puis rétablissez les éléments un par un. Vous pouvez aussi choisir « Laisser désactivé » et les rétablir plus tard dans « Réglages → Mode de fonctionnement → Secours du module ».
- Si le téléphone ne démarre toujours pas après ce retrait automatique, la cause n'est très probablement pas MicMask (par exemple un conflit d'implémentations Zygisk ou un autre module). Passez dans le mode sans échec du gestionnaire : quand le logo du fabricant apparaît au démarrage, maintenez « volume bas » jusqu'à ce que le système soit lancé (Magisk, KernelSU et APatch désactivent alors tous les modules ; Magisk désactive aussi Zygisk), puis retirez ou désactivez le module MicMask dans le gestionnaire.
- Si, après un redémarrage, le téléphone passe en mode récupération en indiquant « Can't load Android system / factory data reset », **choisissez « Try again / Reboot », pas la réinitialisation d'usine**.
- Dans un signalement, indiquez le modèle du téléphone, la version du système, la version d'Android, le gestionnaire et sa version, le Zygisk utilisé (celui de Magisk / Zygisk Next / ReZygisk / NeoZygisk), les autres modules installés et les applications cochées pour l'audio interne.

### Limites connues

- Téléphones arm64 uniquement ; le changement de voix IA en temps réel sollicite beaucoup le processeur, et les téléphones de milieu et d'entrée de gamme peuvent ne faire tourner que le niveau économie d'énergie.
- Les modèles quantifiés perdent un peu de qualité sonore par rapport à la version PC.
- Les règles audio de certains téléphones ou de certaines versions du système ne permettent pas l'injection : le changement de voix en temps réel n'est alors pas disponible (le Mode normal fonctionne ; avec root, essayez le mode autorisation système du module MicMask).
- Sur certains téléphones vivo / iQOO, l'enregistreur système est coupé par le système pendant que MicMask a le micro ouvert ; seul Link fonctionne alors (un changeur de voix sur un PC change la voix, l'application PC l'envoie, le téléphone ne fait que recevoir). La version hors ligne n'a pas Link.
- L'usage du haut-parleur provoque facilement des sifflements ; portez un casque.
- Shizuku lancé par le débogage sans fil doit être relancé après un redémarrage du téléphone.
- Les premières versions de test (avant 2.0-alpha7) utilisaient un ancien nom de paquet, qui n'est pas la même application que l'actuel `com.taocrypt.micmask` : elles ne peuvent donc pas être mises à jour sur place ; désinstallez l'ancienne version et réinstallez ; ses données ne sont pas conservées.

---

## Exporter les journaux et donner un retour

Quand quelque chose ne va pas, les journaux aident à trouver vite la cause. Dans cette version, les journaux sont écrits en anglais.

1. Après avoir reproduit le problème, ouvrez **Réglages → Autre → Journaux**.
2. Vous pouvez filtrer par niveau (erreur / avertissement / info / débogage / mesures), chercher et mettre en pause.
3. Touchez « Exporter » et remplissez un **titre** (utilisé comme nom de fichier ; si vous avez choisi un type de problème, « [type] » est ajouté devant) et **le problème précis** (décrivez la situation ou les étapes pour le reproduire avec le plus de détails possible : ce que vous avez fait, ce qui s'est passé, quand cela a commencé ; au moins 20 caractères, sans compter la ponctuation et les espaces, et les caractères ou phrases répétés ne comptent pas). Il est conseillé de remplir le **numéro QQ** facultatif (5 à 12 chiffres) pour vous recontacter, sinon votre retour risque d'être ignoré ; s'il est rempli, il est écrit dans le report.txt de l'export. Ensuite, enregistrez dans `Download/MicMask` et partagez directement, ou touchez « Partager » pour envoyer le texte du journal affiché. Avec Shizuku / ROOT, le logcat.txt de l'export contient les journaux système filtrés (plantages, module, audio, Bluetooth), sans enregistrements.
   En haut de la fenêtre d'export, vous pouvez choisir un **type de problème** (latence élevée / téléchargement lent ou interrompu / coupures et saccades / les autres ne m'entendent pas / autre), qui est écrit dans le journal et dans report.txt. Choisir « latence élevée » permet de lancer d'abord un [autotest de latence](#latence-trop-élevée-autotest-en-un-appui), dont le résultat est joint automatiquement au journal ; choisir « téléchargement lent ou interrompu » affiche d'abord les [remarques sur le réseau](#téléchargements-lents-ou-interrompus), et vous pouvez quand même continuer l'export ensuite.
4. Sans Shizuku, ou si vous soupçonnez un problème de compatibilité avec le système, touchez « Autotest », copiez la commande d'autodiagnostic adb, exécutez-la sur un PC et envoyez le résultat au développeur avec les journaux.
5. Pour les problèmes de saccades, vous pouvez d'abord vérifier vous-même en donnant les journaux, avec le [texte d'analyse des saccades](https://github.com/samer226/MicMask-offline/blob/main/docs/lag-prompt.md), à un assistant d'IA.

Moyens de contact (**Réglages → Autre → À propos de MicMask → Communauté et retours**) ; la version hors ligne n'a pas de retour intégré à l'application, utilisez donc les moyens ci-dessous depuis un autre appareil :

- **Signaler un problème** *(version en ligne uniquement)* : décrivez le problème dans l'application, avec des journaux et des captures d'écran si vous voulez.
- **Groupe QQ** : 780988679 (groupe des utilisateurs de MicMask).
- **Canal Tencent** : MicMask001 (le seul officiel, [page de partage du canal](https://pd.qq.com/qqweb/qunpro/share?_wv=3&_wwv=128&appChannel=share&attaContentID=52e2f61d5f1b4354a3fc33b79c39a447&biz=ka&businessType=9&from=246610&inviteCode=2ShAXwM1bvp&mainSourceId=share&subSourceId=others)) ; rejoignez le canal si le groupe QQ est plein. « Rejoindre le canal » ouvre d'abord QQ directement, et se rabat sur la page web du canal dans le navigateur si QQ n'est pas installé ou ne s'ouvre pas.
- **GitHub Issues** : <https://github.com/Taocrypt/MicMask/issues> ; mettez le modèle du téléphone et la puce dans le titre.

Dans un signalement, donnez autant d'informations que possible : modèle du téléphone, version d'Android, version de MicMask, mode de fonctionnement, voix et niveau utilisés, et les étapes qui ont mené au problème. Précisez que vous utilisez cette version hors ligne dérivée ; le projet d'origine ne pourra peut-être pas vous aider pour les changements qui y ont été faits.

---

## Soutenir le projet

MicMask est entièrement gratuit et open source. S'il vous est utile, vous pouvez soutenir l'auteur sur [Afdian](https://afdian.com/a/taocrypt).

- *(Version en ligne uniquement.)* **Réglages → Autre → À propos de MicMask → Soutenir le développement → Parrainer** mène à Afdian et associe cet appareil automatiquement ; toutes les promotions dans l'application sont désactivées pendant la période de parrainage.
- Après avoir payé sur le web, changé de téléphone ou réinstallé, vous pouvez faire l'association avec le numéro de commande (jusqu'à 3 appareils par parrain).
- Les parrains apparaissent sur le mur des parrains de l'application.

---

## Avertissement et licences des modèles

> Ce qui suit sont des rappels d'usage et **ne constitue pas un avis juridique**. En cas de doute, consultez un professionnel.

- Ce projet sert uniquement à l'apprentissage et au divertissement. **Il est interdit de l'utiliser pour vous faire passer pour quelqu'un d'autre, frauder, harceler ou pour tout autre but illégal** ; les utilisateurs en portent l'entière responsabilité.
- MicMask est livré sans aucun modèle de voix. Les dépôts de modèles et les modèles tiers sont entretenus par la communauté et ne font pas partie de ce projet.
- **Avant d'utiliser un modèle de la voix d'une autre personne, ou de la cloner à partir d'un enregistrement, vous devez avoir l'autorisation de la personne à qui appartient la voix**. Entraîner ou utiliser des modèles de la voix de personnes réelles (dont les streamers, les célébrités et les gens de votre entourage) peut toucher au droit à l'image, au droit sur la voix, aux droits de la personnalité et à des questions semblables ; utiliser la voix de personnages d'anime ou de jeux peut toucher aux droits des comédiens de doublage et des titulaires de droits d'auteur.
- N'utilisez pas le changement de voix pour vous faire passer pour quelqu'un d'autre dans des communications, des transactions ou une authentification.
- Les contenus produits par IA que la loi oblige à signaler (par exemple des audios et vidéos publiés publiquement) doivent être signalés comme il se doit.
- Tous les calculs se font localement sur le téléphone et les enregistrements ne sont jamais envoyés. Cette version hors ligne n'a aucun accès au réseau et ne collecte aucune statistique. Pour la version en ligne, les informations sur les données (statistiques anonymes, annonces et retours) se trouvent dans l'application sous « À propos → Autre → Notes de confidentialité ».

---

## Licence

MicMask est un logiciel open source sous licence [GPL-3.0](https://github.com/Taocrypt/MicMask/blob/main/LICENSE). Les mentions des projets d'origine et des composants tiers se trouvent dans le fichier [NOTICE.md](https://github.com/Taocrypt/MicMask/blob/main/NOTICE.md) du dépôt.

Code source : <https://github.com/Taocrypt/MicMask>
