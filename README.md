# Affichage TV

Appli Android TV d'**affichage dynamique** : elle fait tourner une **playlist** de sources (pages web, images, entrée
HDMI, applis), chacune pendant une durée choisie, avec dates de diffusion, plages horaires, pause automatique quand
quelqu'un prend la télécommande, code PIN, et une **page d'administration web** pour tout régler depuis un PC.

- Java Android pur, aucune dépendance, APK de moins de 100 Ko, Android 8 ou plus récent
- Aucune donnée ne sort de la TV : pas de compte, pas de serveur externe, pas de télémétrie
- Essayée sur des TV TCL sous Google TV (Android 11 et 14) ; les étapes propres à TCL sont signalées

## Sommaire

1. [Installer](#1-installer)
2. [Premiers réglages](#2-premiers-réglages)
3. [Playlist](#3-playlist)
4. [Pages (tuiles)](#4-pages-tuiles)
5. [Personnaliser](#5-personnaliser)
6. [Paramètres](#6-paramètres)
7. [API de l'admin web](#7-api-de-ladmin-web)
8. [Commandes ADB](#8-commandes-adb)
9. [Allumer et éteindre la TV (facultatif)](#9-allumer-et-éteindre-la-tv-facultatif)
10. [Dépannage](#10-dépannage)
11. [Sécurité](#11-sécurité)
12. [Licence](#12-licence)

---

## 1. Installer

Télécharger l'APK et son `.sha256` dans les **Releases** de ce dépôt, ou compiler (JDK 17 et Android SDK 34) :

```bash
echo "sdk.dir=/chemin/vers/android-sdk" > local.properties
./gradlew assembleRelease          # → app/build/outputs/apk/release/app-release.apk
```

Une appli compilée par vous est signée avec votre propre clé : pour passer de l'APK des Releases à la vôtre (ou
l'inverse), il faut d'abord désinstaller l'ancienne, ce qui efface ses réglages et ses pages.

Activer le débogage réseau (ADB) sur la TV, puis :

```bash
TV=192.0.2.10:5555                  # adresse de votre TV
adb connect $TV
adb -s $TV install -r app-release.apk

# L'ouvrir une fois : Android bloque une appli jamais lancée (démarrage automatique, commandes ADB).
adb -s $TV shell am start -n app.affichagetv/.PlayerActivity

# Revenir au premier plan après l'HDMI ou une appli, et ne pas être mis en veille :
adb -s $TV shell 'appops set app.affichagetv SYSTEM_ALERT_WINDOW allow'
adb -s $TV shell 'dumpsys deviceidle whitelist +app.affichagetv'

# TV TCL seulement, démarrage automatique (Android 11, puis Android 14) :
adb -s $TV shell 'cmd appops set app.affichagetv APP_AUTO_START allow; appops write-settings'
adb -s $TV shell 'cmd appops set app.affichagetv AUTO_START allow; appops write-settings'
```

Pour la **pause automatique**, activer « Affichage TV – pause télécommande » dans les paramètres d'accessibilité de la
TV. Ce service voit passer les touches de la télécommande mais n'en bloque et n'en enregistre aucune.

## 2. Premiers réglages

Ouvrir **« Affichage – Réglages »** sur la TV (ou touche **Menu** / **appui long sur OK** pendant qu'une page est affichée) :

1. **Options → Nom de l'écran** : « Accueil », « Atelier »… pour distinguer plusieurs TV.
2. **Sécurité → Mot de passe admin** : il active l'admin web. Tant qu'il est vide, elle reste fermée.
3. **Sécurité → Code PIN** (facultatif) : demandé à l'ouverture des réglages sur la TV.

Puis, depuis un PC du même réseau, ouvrir l'adresse affichée en haut des réglages (`http://<ip de la TV>:8080`),
utilisateur `admin`. Le nom de l'écran se change aussi là, en cliquant dessus en haut à gauche ; il apparaît dans
l'onglet du navigateur.

## 3. Playlist

Les sources tournent dans l'ordre, en boucle. Chacune a un nom et une durée en minutes, et peut être désactivée.

| Type | Valeur |
|---|---|
| **Page web** (`web`) | Une adresse `https://…`, une tuile, ou plusieurs séparées par `\|` qui se relaient toutes les « Rotation » secondes |
| **Entrée TV / HDMI** (`input`) | Choisie dans la liste des entrées de la TV |
| **Application** (`app`) | Choisie dans la liste des applis installées |

## 4. Pages (tuiles)

| Sorte | Adresse | Comment la changer |
|---|---|---|
| **Envoyée** | `page:fichier.html`, `page:affiche.jpg` | Admin web → Pages : envoyer, remplacer, supprimer |
| **Intégrée** | `about:nom` | Fichier `app/src/main/assets/nom.html`, puis recompiler |

- **HTML** conçu pour **1920 × 1080**, ou **image** (`.jpg .png .webp .gif`), 20 Mo au plus.
- **Du / Au** : dates de diffusion incluses ; hors de ces dates la page est sautée. **Chaque année** : seuls le jour et
  le mois comptent (anniversaires, fêtes).
- **Supprimer** (avec confirmation, dans l'admin web ou sur la TV) : une page envoyée est effacée ; une page intégrée
  est masquée et peut être remise.
- Une jauge montre la place prise. La limite est de 2 Go, en gardant une réserve pour le système de la TV.

Pages intégrées, à copier et à adapter :

| Adresse | Page |
|---|---|
| `about:horloge` | Heure et date (affichée par défaut) |
| `about:exemple-evenement` | « Save the date » avec calendrier et compte à rebours |
| `about:exemple-noel` | Repas de Noël, neige et compte à rebours |
| `about:exemple-anniversaire` | Joyeux anniversaire, gâteau et feux d'artifice |

Les textes et dates de ces exemples sont fictifs. Les valeurs à changer sont signalées par « À personnaliser » dans
chaque fichier : en modifier une copie, puis l'envoyer depuis l'admin web.

## 5. Personnaliser

- **Logo** : remplacer `app/src/main/assets/logo.jpg` (carré) et recompiler. Les pages l'utilisent avec `logo.jpg`.
- **Couleurs** : bleu `#1E4E9A`, bleu nuit `#0D1F3C`, bleu clair `#4FA3FF`, or `#FFC94D`. Elles sont dans
  `admin.html` (variables CSS `--blue`…), `SettingsActivity.java`, `res/drawable/banner.xml` et les pages d'exemple.
- **Nom de l'appli** : `res/values/strings.xml` et `admin.html`.

## 6. Paramètres

La configuration est un JSON, le même pour la TV, l'admin web et ADB.

| JSON (défaut) | Description |
|---|---|
| `screenName` (vide) | Nom de l'écran, 60 caractères au plus |
| `enabled` (`true`) | `false` : l'appli ne change plus rien à l'écran |
| `items` | Sources : `type`, `label`, `value`, `minutes` (1 à 1440), `rotateSeconds` (5 à 3600), `enabled` |
| `pageDates` | `{"page:x.html": {"from": "2027-12-01", "until": "2027-12-18", "yearly": false}}` |
| `hiddenPages` | Tuiles intégrées retirées de la liste |
| `pauseMinutes` (`5`) | Pause après un appui sur la télécommande ; `0` = jamais |
| `reloadMinutes` (`0`) | Recharge la page toutes les N minutes ; `0` = jamais |
| `webZoom` (`100`) | Zoom des pages web, en % |
| `bootDelaySeconds` (`5`) | Attente après l'allumage avant la première source |
| `tvApp` (vide) | Appli qui ouvre les entrées TV ; vide = Android choisit. Sur TCL : `com.tcl.tv/.TVActivity` |
| `schedule` | Plage de l'alternance : `enabled`, `days` (`"12345"`, 1 = lundi), `start`, `end`, `outside` (`stop`, `black`, `item`), `outsideItem` |
| `power` | Horaires d'allumage de la TV, voir [§ 9](#9-allumer-et-éteindre-la-tv-facultatif) |
| `pin`, `adminPassword` (vides) | Jamais renvoyés en clair par l'admin web ni par ADB |
| `adminPort` (`8080`) | Port de l'admin web |

## 7. API de l'admin web

Authentification HTTP Basic, utilisateur `admin`.

| Méthode et chemin | Effet |
|---|---|
| `GET /api/status` | État en direct, nom de l'écran, version |
| `GET /api/config` · `POST /api/config` | Lire / remplacer la configuration (`pin` et `adminPassword` vides = inchangés) |
| `POST /api/name?value=Atelier` | Renommer l'écran |
| `GET /api/sources` | Entrées TV et applis disponibles |
| `POST /api/next` · `/api/resume` · `/api/pause?minutes=30` · `/api/show?index=1` | Piloter l'affichage |
| `GET /api/pages` · `GET /api/storage` | Bibliothèque de pages, place disponible |
| `POST /api/pages?name=affiche.jpg` | Envoyer une page (corps = le fichier) |
| `DELETE /api/pages?address=page:affiche.jpg` | Supprimer une tuile |
| `POST /api/pages/restore?address=about:exemple-noel` | Remettre une tuile intégrée |
| `POST /api/power?action=on` (ou `off`) | Demander l'allumage ou la veille ([§ 9](#9-allumer-et-éteindre-la-tv-facultatif)) |

## 8. Commandes ADB

Acceptées seulement depuis `adb shell` (permission système `DUMP`).

```bash
R="-n app.affichagetv/.AdbReceiver -a app.affichagetv"
adb -s $TV shell am broadcast $R.STATUS
adb -s $TV shell am broadcast $R.GET_CONFIG          # secrets masqués
adb -s $TV shell am broadcast $R.NEXT                # aussi : RESUME, PAUSE --ei minutes 30, SHOW --ei index 1
adb -s $TV shell am broadcast $R.LIST_PAGES          # aussi : STORAGE, DELETE_PAGE --es name affiche.jpg

adb -s $TV push affiche.jpg /data/local/tmp/affiche.jpg
adb -s $TV shell "chmod 644 /data/local/tmp/affiche.jpg; am broadcast $R.PUT_PAGE --es path /data/local/tmp/affiche.jpg --es name affiche.jpg"
```

`SET_CONFIG --es json '{…}'` remplace la configuration ; nom, PIN et mot de passe absents sont conservés.

## 9. Allumer et éteindre la TV (facultatif)

Une appli Android ne peut ni rallumer la TV ni la mettre en veille. Un petit ordinateur toujours allumé du même réseau
(serveur, Raspberry Pi…) peut le faire par ADB, en appliquant les horaires réglés dans l'admin web :

1. Installer `adb` et `python3`, copier `serveur/tv-pilote.py` et `serveur/tv-pilote.sh` dans `/usr/local/bin/`
   (exécutables).
2. Lancer `adb connect <ip de la TV>:5555` en root et accepter la clé sur la TV.
3. Copier `serveur/cron.d-tv-pilote` dans `/etc/cron.d/tv-pilote` et y mettre l'adresse de la TV (une ligne par TV).
4. Sur la TV, garder le réseau actif en veille (sur TCL : *Réseau et Internet › Mode veille du réseau*).

Sans ce serveur, la section « Allumage de la TV » de l'admin web reste sans effet.

## 10. Dépannage

| Symptôme | Solution |
|---|---|
| L'alternance ne revient pas après l'HDMI | Redonner l'autorisation `SYSTEM_ALERT_WINDOW` ([§ 1](#1-installer)) |
| L'alternance reste en pause | Reprise `pauseMinutes` après le dernier appui sur la télécommande, ou bouton **Reprendre** |
| La pause ne se déclenche jamais | Réactiver le service d'accessibilité |
| Rien au démarrage de la TV | Sur TCL, redonner l'autorisation de démarrage automatique ([§ 1](#1-installer)) |
| « Admin coupée » | Définir un mot de passe admin sur la TV |
| Admin web injoignable | Vérifier l'adresse de la TV (à réserver dans la box) ; certaines TV coupent le Wi-Fi en veille |

Journal : `adb -s $TV logcat -s Affichage:I`

## 11. Sécurité

- L'admin web passe en **HTTP simple** : à réserver à un réseau local de confiance, jamais à exposer sur Internet.
- ADB réseau donne un contrôle complet de la TV : n'autoriser que vos propres ordinateurs.
- Le PIN et le mot de passe sont stockés dans l'espace privé de l'appli. Une configuration exportée peut contenir des
  adresses privées ou des clés dans les URL : la relire avant de la partager.

## 12. Licence

[GNU GPL v3](LICENSE) : utilisation, modification et redistribution libres ; une version modifiée que vous redistribuez
doit rester sous la même licence, avec son code source. Fourni sans garantie.
