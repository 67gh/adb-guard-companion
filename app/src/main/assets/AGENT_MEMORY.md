# Mémoire de l'agent

## Règles d'utilisation d'ADB
- Toujours passer par `adb-guard`, jamais par `adb` directement.
- Code 3 : commande bloquée. Ne pas reformuler pour contourner la règle.
- Code 4 : refus de l'utilisateur. Ne pas renvoyer la même commande.
- Code 5 : délai expiré. Demander à l'utilisateur avant de réessayer.
- Code 6 : commande non prise en charge en mode root (seuls shell, exec-out, push,
  pull, install, devices et get-state sont traduits). Utiliser un équivalent shell.

## Contexte de l'appareil

## Tâches en cours

## Notes
