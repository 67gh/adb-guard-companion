# ADB Guard Companion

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
| `AGENT_MEMORY.md` | Modèle de mémoire pour l'agent |
| `pending/`, `responses/` | Demandes et réponses de validation |

## Ce qui est automatique / manuel

| Automatisé par l'app | Manuel (imposé par Android) |
|---|---|
| Lecture de la version d'Android, du Wi-Fi, de Termux, de son optimisation batterie | Activer le débogage sans fil |
| Lecture des réglages développeur et ADB (le débogage sans fil quand Android l'autorise, sinon « inconnu ») | `adb pair` avec le code d'association |
| Ouverture des écrans Options développeur, Wi-Fi, Termux, batterie | `adb connect`, `termux-setup-storage` |
| Écriture des fichiers dans le dossier partagé | Copie de `adb-guard.sh` dans Termux + `chmod +x` |
| Approbation ou refus des demandes, lecture du journal | Autoriser Termux à s'afficher par-dessus les autres apps pour que `am start` ouvre la validation en arrière-plan |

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
- La liste des demandes est actualisée toutes les 2 s **uniquement quand l'app est au premier plan** (pas de service en arrière-plan).
- La lecture de l'état du débogage sans fil utilise une clé non publique : si Android la refuse, l'état est affiché « inconnu », jamais supposé.
- Le test de port indique seulement qu'un service écoute sur `127.0.0.1:<port>`.

## État de maturité

| Composant | État |
|---|---|
| `adb-guard.sh` + `policy.conf` | TESTED (14 tests bash, faux `adb`) |
| Analyse journal / demandes (`GuardParsers`) | IMPLEMENTED, tests JUnit écrits, exécutés en CI |
| Interface Compose, SAF, checklist, intents | IMPLEMENTED, non testé sur appareil |
