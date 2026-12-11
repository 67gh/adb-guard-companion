ADB Guard — installation dans Termux
====================================

Méthode rapide : dans l'application, onglet Déploiement, boutons
« Installer / mettre à jour adb-guard dans Termux » puis « Appairer et
connecter ». Prérequis une seule fois dans Termux :
     termux-setup-storage
     mkdir -p ~/.termux
     sed -i '/allow-external-apps/d' ~/.termux/termux.properties 2>/dev/null
     echo "allow-external-apps = true" >> ~/.termux/termux.properties
     termux-reload-settings
   Sans cela, Termux affiche « RunCommandService requires allow-external-apps ».
   Puis : Réglages Android > Applications > Termux > Afficher par-dessus les
   autres applications > Autoriser (sinon Termux ne peut pas s'ouvrir au
   premier plan quand l'application ou le garde-fou le demande).

Méthode manuelle ci-dessous. Ces étapes restent manuelles : Android interdit à une application ordinaire
d'activer le débogage sans fil ou d'appairer ADB à votre place.

1. Accès au stockage partagé (une seule fois) :
     termux-setup-storage
2. Outils ADB :
     pkg install android-tools
3. Installer le garde-fou (les scripts ne sont pas exécutables depuis le
   stockage partagé, il faut les copier dans Termux) :
     export ADB_GUARD_DIR="$HOME/storage/shared/Documents/adb-guard"
     echo "export ADB_GUARD_DIR=\"$ADB_GUARD_DIR\"" >> ~/.bashrc
     cp "$ADB_GUARD_DIR/adb-guard.sh" "$PREFIX/bin/adb-guard"
     chmod +x "$PREFIX/bin/adb-guard"
4. Options pour les développeurs > Débogage sans fil > activer, puis
   « Associer l'appareil avec un code d'association » (écran partagé conseillé) :
     adb pair 127.0.0.1:<PORT_ASSOCIATION>
5. Connexion (port affiché sur l'écran principal du Débogage sans fil) :
     adb connect 127.0.0.1:<PORT>
6. Vérification :
     adb-guard devices

Après chaque mise à jour du script depuis l'application, refaites l'étape 3.
Variables : ADB_GUARD_TIMEOUT (secondes, défaut 120), ADB_GUARD_ADB (binaire adb).
