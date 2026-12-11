# Journal des versions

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
