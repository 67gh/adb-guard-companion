# Journal des versions

## 1.3.0
- Assistant IA intégré (API Anthropic) : outils adb_guard, read_screen, wait ; mêmes règles que le terminal.
- Clé API chiffrée par le Keystore ; consentement avant l'envoi de données ; choix du modèle ; arrêt à tout moment.
- Chemin unique des commandes (terminal et assistant) : politique, validation, journal, exécution.
- Onglets renommés : Accueil, Assistant, Terminal, Demandes, Journal, Réglages.

## 1.2.1
- Le PATH du terminal conserve le PATH d'origine après les chemins Android (corrige la vérification des outils hors Android, découverte par les tests en CI).

## 1.2.0
- Terminal intégré : shell persistant (sh du système) dans l'application, historique, redémarrage.
- Installation automatique de l'environnement au premier démarrage et après mise à jour ; « Réparer / réinstaller » et « Réinitialiser » dans Préparation.
- Commande `adb-guard` dans le terminal : pont vers le moteur (politique, validation avec authentification, exécution par su).
- Test de bout en bout pendant l'installation (liaison terminal ↔ moteur).

## 1.1.0
- Mode simple sans Termux : « Détecter le root et configurer » (test du root par l'application elle-même).
- Moteur intégré : politique (même logique qu'adb-guard.sh) et exécution par su.
- Console optionnelle (Réglages) : commandes validées par la politique, approbation avec authentification.
- Journal et politique utilisables sans dossier partagé (stockage privé de l'application).
- Onglet Réglages ; options Termux (dossier, installation, appairage, auto-test) regroupées dans le « Mode avancé ».

## 1.0.0
- Authentification de l'appareil (empreinte, visage ou code) avant chaque approbation, activée par défaut.
- Délai de validation réglable dans l'app (écrit dans `guard.conf`), rotation de `audit.log` au-delà de 1 Mo.
- Auto-test de bout en bout (`termux-selftest.sh`) avec résultat affiché dans l'app.
- Surveillance relancée après redémarrage ou mise à jour de l'app.
- Journal : compteurs et export. Section « À propos ».

## 0.3.x
- Mode root via su (KernelSU, Magisk, APatch), utilisateur shell (uid 2000) ou root complet, test du root.
- Les scripts lancés depuis l'app attendent Entrée et écrivent leur résultat, affiché dans l'app.

## 0.2.x
- Notifications de validation en arrière-plan, installation et appairage via RUN_COMMAND de Termux,
  éditeurs de politique et de mémoire, prérequis Termux (allow-external-apps, affichage par-dessus).

## 0.1.0
- Checklist, raccourcis système, déploiement des fichiers, validation, journal.
