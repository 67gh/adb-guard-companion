# ADB Guard Companion

**L'application est son propre terminal (sans Termux).** Au premier démarrage, elle installe seule son environnement (dossiers, scripts, profil, politique, vérification des outils du système, test de bout en bout) ; « Réparer / réinstaller » le refait à tout moment (onglet Préparation). Appuyez ensuite sur « Détecter le root et configurer » (KernelSU, Magisk ou APatch) et ouvrez l'onglet **Terminal** : `ls`, `cat`… tournent dans le shell d'Android ; `adb-guard shell getprop ro.product.model` passe par la politique et par votre validation (empreinte ou code) si la commande est sensible.

**Assistant IA intégré** : l'onglet Assistant dialogue avec Claude (clé API Anthropic à vous, facturée à l'usage, chiffrée par le Keystore). Vous décrivez une tâche ; l'assistant lit l'écran (`read_screen`), agit (`adb_guard`) et attend (`wait`). Ses commandes suivent **exactement le même circuit que le terminal** : politique, blocage, validation humaine avec empreinte ou code, journal. Il ne peut ni contourner un refus ni approuver à votre place. Le contenu lu à l'écran et les sorties de commandes sont envoyés à l'API : un consentement est demandé avant d'enregistrer la clé.

**Limites du terminal intégré** : c'est le shell d'Android (sh et outils toybox), pas un Linux complet. Pas de gestionnaire de paquets, pas de Node ni de Claude Code, et pas de programmes plein écran (vi, top, less) car il n'y a pas de pseudo-terminal. Un agent comme Claude Code exige encore Termux (mode avancé).

**Mode avancé (agent dans Termux)** : Réglages > « Mode avancé » affiche le dossier partagé, l'installation dans Termux, l'appairage ADB, la validation des demandes d'un agent externe. Le reste de ce document décrit surtout ce mode.

Application Android (Kotlin, Jetpack Compose) qui accompagne un agent IA local tournant dans **Termux** et pilotant l'appareil par **ADB sans fil en boucle locale** (`127.0.0.1`), à travers le garde-fou `adb-guard.sh`.

L'application **ne contourne rien** : elle vérifie l'environnement, ouvre les bons écrans système, déploie les fichiers et sert d'interface de validation humaine.

## Fonctionnement

```
Agent (Termux) ──> adb-guard <args> ──> policy.conf : ALLOW / BLOCK / CONFIRM / CONFIRM_UI
                        │
                        ├─ ALLOW   → adb exécuté, journalisé ALLOWED
                        ├─ BLOCK   → refusé (code 3), journalisé BLOCKED
                        └─ CONFIRM → pending/<id>.req ──> ADB Guard Companion
                                       responses/<id>.resp <── Approuver / Refuser
                                       → APPROVED (exécuté) / DENIED (4) / TIMEOUT (5)
```

Échange par fichiers dans un dossier du stockage partagé (ex. `Documents/adb-guard`), choisi via le Storage Access Framework : aucune permission de stockage globale.

| Fichier | Rôle |
|---|---|
| `adb-guard.sh` | Garde-fou, à copier dans `$PREFIX/bin/adb-guard` |
| `policy.conf` | Règles (regex), première correspondance gagnante, défaut CONFIRM |
| `audit.log` | `horodatage⇥STATUT⇥id⇥commande` |
| `AGENT_MEMORY.md` | Modèle de mémoire pour l'agent (modifiable dans l'app) |
| `termux-install.sh` | Copie `adb-guard` dans Termux, installe `android-tools`, règle `ADB_GUARD_DIR` |
| `guard.conf` | Mode (`BACKEND=adb` ou `root`) et utilisateur root, écrit par l'app |
| `termux-selftest.sh` | Auto-test de bout en bout, écrit `selftest-status.txt` |
| `termux-root-check.sh` | Teste `su` dans Termux, écrit `root-check.txt` |
| `termux-pair.sh` | `adb pair` / `adb connect` en `127.0.0.1` avec le port et le code saisis |
| `pending/`, `responses/` | Demandes et réponses de validation |

## Pourquoi pas un « vrai Termux » intégré

Les paquets Termux sont compilés pour le chemin `/data/data/com.termux`, et Android interdit à une application récente d'exécuter des binaires placés dans son stockage (seul un script lu par `sh` passe). Le terminal intégré repose donc sur le shell du système, et sur un pont : la commande `adb-guard` du terminal dépose une demande dans `home/run/req`, le moteur Kotlin de l'application applique la politique, demande la validation, exécute par `su` et répond dans `home/run/resp`. L'ADB sans fil exige encore Termux (ou une future implémentation du protocole ADB dans l'application).

## Deux modes d'exécution

| | ADB sans fil (défaut) | Root (su) |
|---|---|---|
| Prérequis | Android 11+, Wi-Fi, débogage sans fil, appairage | KernelSU, Magisk ou APatch, root accordé à Termux |
| Exécution | `adb` en `127.0.0.1` | `su -c "<commande>" 2000` (utilisateur shell) ou `su -c` (uid 0) |
| Commandes | toutes | `shell`, `exec-out`, `push`, `pull`, `install`, `devices`, `get-state` ; les autres : code 6 |

Le mode se choisit dans l'onglet Déploiement ; il est écrit dans `guard.conf`. La politique, les validations et le journal sont identiques dans les deux modes. En mode simple, l'application exécute elle-même les commandes par su ; en mode avancé, c'est Termux qui utilise le root. En mode root, la politique bloque aussi `su`, `ksud`, `magisk` et `apd`, même appelés par chemin (`/system/bin/su`). Le bouton « Tester le root dans Termux » lance `termux-root-check.sh` et indique si votre `su` gère l'uid 2000 ; sinon, choisissez « root complet (uid 0) ».

## Premiers pas (obligatoire, une seule fois dans Termux)

```
termux-setup-storage
mkdir -p ~/.termux
sed -i '/allow-external-apps/d' ~/.termux/termux.properties 2>/dev/null
echo "allow-external-apps = true" >> ~/.termux/termux.properties
termux-reload-settings
```

Puis, dans les réglages Android : **Termux > Afficher par-dessus les autres applications > Autoriser** (bouton direct dans l'app). Depuis Android 10, sans cette autorisation, Termux ne peut pas ouvrir sa session quand l'app le lui demande, et le garde-fou ne peut pas faire apparaître l'écran de validation.

Sans `allow-external-apps`, Termux refuse les boutons de l'app avec l'erreur « RunCommandService requires allow-external-apps ». L'application affiche ces commandes avec un bouton Copier en tête de l'onglet Préparation.

## Fonctions

- **Préparation** : checklist (Android, options développeur, ADB, débogage sans fil, Wi-Fi, Termux, batterie, fichiers, journal), raccourcis vers les écrans système, test de port local.
- **Déploiement** : choix du dossier, écriture des fichiers, éditeurs de `policy.conf` (validé avant enregistrement) et `AGENT_MEMORY.md`, installation dans Termux et appairage ADB lancés via l'API `RUN_COMMAND` de Termux, commandes manuelles en secours.
- **Validation** : demandes en attente ; approbation avec confirmation puis authentification de l'appareil (empreinte, visage ou code, désactivable) ; refus direct ; délai de validation réglable (30 s à 10 min) ; surveillance en arrière-plan avec notifications, relancée après redémarrage.
- **Auto-test** : un bouton exécute dans Termux `adb-guard devices` puis une commande soumise à validation, et affiche le résultat dans l'app.
- **Journal** : `audit.log` filtrable, compteurs, export (partage texte), vidage avec confirmation ; rotation automatique au-delà de 1 Mo (`audit.log.1`).
- **À propos** : version, ordre d'installation, limites et codes de sortie, dans l'onglet Préparation.

## Ce qui est automatique / manuel

| Automatisé par l'app | Manuel (imposé par Android ou Termux) |
|---|---|
| Checklist, raccourcis vers les écrans système | Activer le débogage sans fil |
| Écriture et édition des fichiers | Lire le port et le code d'association à l'écran et les saisir |
| Installation d'`adb-guard` dans Termux (bouton) | Une fois : `termux-setup-storage` et `allow-external-apps = true` |
| `adb pair` + `adb connect` (bouton, après saisie) | Accorder « Exécuter des commandes dans Termux » et les notifications |
| Notifications et validation des demandes | Approuver chaque commande sensible |

## Compiler

Ce dépôt ne contient pas le wrapper Gradle (fichier binaire). Une seule fois, avec Gradle 8.9+ installé :

```
gradle wrapper --gradle-version 8.9
./gradlew testDebugUnitTest assembleDebug
```

APK : `app/build/outputs/apk/debug/app-debug.apk`. Sur GitHub, le workflow `.github/workflows/android.yml` exécute les tests du script, les tests unitaires, compile l'APK debug et le publie en artefact (rien n'est publié si une étape échoue).

Tests du script seuls (Linux, bash) : `bash scripts/test-adb-guard.sh`.

## Limites de sécurité (à lire)

- `adb-guard.sh` est un **garde-fou contre les erreurs d'un agent coopératif**, pas une frontière de sécurité : l'agent tourne avec le même utilisateur Termux, il peut appeler `adb` directement ou écrire lui-même un fichier `responses/<id>.resp`. Une vraie isolation demanderait que la clé ADB et la décision soient hors de portée de l'agent.
- Le dossier partagé est lisible par les applications ayant accès au stockage. `audit.log` contient les commandes en clair (y compris un éventuel `input text`).
- Sans la surveillance, la liste n'est actualisée que lorsque l'app est ouverte. Avec, un service de premier plan lit le dossier toutes les 2 s (coût batterie modeste ; le SAF ne permet pas de surveillance par événements).
- L'approbation n'est jamais possible directement depuis la notification ni l'écran verrouillé : elle exige l'app et une confirmation.
- Le code d'association est transmis à Termux comme argument de commande ; il n'est pas enregistré par l'app.
- La lecture de l'état du débogage sans fil utilise une clé non publique : si Android la refuse, l'état est affiché « inconnu », jamais supposé.
- Le test de port indique seulement qu'un service écoute sur `127.0.0.1:<port>`.

## État de maturité

| Composant | État |
|---|---|
| `adb-guard.sh`, `policy.conf`, `termux-install.sh`, `termux-pair.sh` | TESTED (45 tests bash avec faux `adb`, `su` et `pm` : politique, validation, mode root, délai, rotation, installation, appairage, auto-test) |
| `GuardParsers` (journal, demandes, chemins, validation de politique) | IMPLEMENTED, tests JUnit exécutés en CI |
| Interface, SAF, checklist, test de port | IMPLEMENTED, vérifié sur appareil par l'utilisateur (v0.1.0) |
| Service de surveillance, notifications, RUN_COMMAND, éditeurs (v0.2.x) | IMPLEMENTED, à vérifier sur appareil |
| Mode root : sélection, guard.conf, test root, checklist | IMPLEMENTED, test root vérifié sur appareil par l'utilisateur |
| Installation dans Termux via RUN_COMMAND | IMPLEMENTED, vérifié sur appareil par l'utilisateur |
| Authentification, redémarrage, délai, auto-test, export (v1.0.0) | IMPLEMENTED, à vérifier sur appareil |
| Moteur intégré (politique, su), configuration rapide du root, mode avancé (v1.1.0) | IMPLEMENTED, à vérifier sur appareil ; tests JUnit exécutés en CI |
| Assistant IA : boucle d'outils, client API, lecture d'écran, clé chiffrée (v1.3.0) | IMPLEMENTED ; boucle et client TESTED en JUnit (CI) avec faux modèle ; jamais essayé avec la vraie API ni sur appareil |
| Terminal intégré : installation automatique, shell, pont adb-guard (v1.2.0) | IMPLEMENTED ; client du pont TESTED en bash/dash (6 tests) ; reste à vérifier sur appareil |
