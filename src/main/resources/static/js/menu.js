// Menu de l'en-tête, sur toutes les pages : un clic ou un appui à côté le replie. Fichier statique : la CSP interdit le
// JavaScript inline. Sans JavaScript, le menu (<details>) s'ouvre et se ferme par son bouton.
(function () {
    'use strict';

    // « pointerup » et non « click » : Safari sur iPhone n'envoie pas de clic pour un appui sur une zone inerte. Un
    // défilement au doigt n'en déclenche pas : le menu, qui suit l'écran avec la barre de l'en-tête, reste ouvert.
    document.addEventListener('pointerup', function (event) {
        var menu = document.querySelector('.menu[open]');
        if (menu && !menu.contains(event.target)) {
            menu.open = false;
        }
    });
}());
