package com.adbguard.companion.ui

/** Prérequis à exécuter une seule fois dans Termux, affichés dans l'app avec un bouton Copier. */
object TermuxSetup {
    val PREREQUISITES = """
        termux-setup-storage
        mkdir -p ~/.termux
        sed -i '/allow-external-apps/d' ~/.termux/termux.properties 2>/dev/null
        echo "allow-external-apps = true" >> ~/.termux/termux.properties
        termux-reload-settings
    """.trimIndent()

    const val EXPLANATION =
        "À faire une seule fois dans Termux, avant les boutons d'installation et d'appairage. " +
            "termux-setup-storage donne à Termux l'accès au dossier partagé ; allow-external-apps " +
            "autorise cette application à y lancer des commandes. Sans cela, Termux affiche " +
            "« RunCommandService requires allow-external-apps ». Si l'erreur persiste, forcez l'arrêt de Termux puis rouvrez-le."

    const val OVERLAY_EXPLANATION =
        "Autorisez aussi Termux à « s'afficher par-dessus les autres applications ». Depuis Android 10, " +
            "c'est ce qui permet à Termux d'ouvrir sa session quand l'application la demande, et au " +
            "garde-fou de faire apparaître l'écran de validation pendant que l'agent travaille."
}
