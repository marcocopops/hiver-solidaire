// Fiche journée du back-office : un changement de date ouvre la journée choisie. Fichier statique : la CSP interdit le
// JavaScript inline. Sans JavaScript, le bouton « Afficher » envoie le formulaire.
(function () {
    'use strict';

    // Avec JavaScript, le bouton « Afficher » ne sert plus (CSS .js .sans-js).
    document.documentElement.classList.add('js');

    document.addEventListener('DOMContentLoaded', function () {
        var form = document.getElementById('choix-jour');
        var field = document.getElementById('jour');
        if (!form || !field) {
            return;
        }
        field.addEventListener('change', function () {
            // Date incomplète en cours de saisie ou hors de la saison (min, max) : on attend.
            if (field.value && field.value !== field.defaultValue && field.checkValidity()) {
                form.submit();
            }
        });
    });
}());
