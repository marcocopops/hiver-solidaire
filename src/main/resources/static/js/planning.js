// Page « Éditer le planning » : fenêtres pour supprimer une participation ou inscrire un bénévole. htmx va chercher le
// contenu de la fenêtre et remplace la carte de la journée ; ce fichier ouvre et ferme la fenêtre. Chargé après
// back-office.js. Fichier statique : la CSP interdit le JavaScript inline.
(function () {
    'use strict';

    document.addEventListener('DOMContentLoaded', function () {
        var dialog = document.getElementById('fenetre');
        if (!dialog || !window.htmx) {
            return;
        }

        /** Contenu reçu : champ de recherche, puis ouverture (déjà ouverte après un refus). */
        function open() {
            var select = dialog.querySelector('select');
            var submit = dialog.querySelector('button[type="submit"]');
            var field;
            if (select && select.hidden) {
                // Après un refus, htmx signale aussi la carte reçue avec la fenêtre, déjà prête.
                return;
            }
            if (select) {
                window.hiverSolidaire.searchable(select);
                field = document.getElementById(select.id + '-recherche');
                submit.disabled = !select.value;
                select.addEventListener('change', function () {
                    submit.disabled = !select.value;
                });
            }
            if (!dialog.open) {
                dialog.showModal();
            }
            if (field) {
                field.focus();
            }
        }

        /** Page périmée, session expirée ou réseau coupé : on propose de recharger. */
        function fail() {
            dialog.replaceChildren(document.getElementById('fenetre-echec').content.cloneNode(true));
            if (!dialog.open) {
                dialog.showModal();
            }
        }

        /** Une participation sur deux postes : les deux pastilles réagissent ensemble, la suppression libère les deux. */
        function link(target) {
            var chip = target && target.closest ? target.closest('[data-inscription]') : null;
            var id = chip && chip.getAttribute('data-inscription');
            document.querySelectorAll('[data-inscription]').forEach(function (other) {
                other.classList.toggle('pastille--liee', other.getAttribute('data-inscription') === id);
            });
        }

        document.addEventListener('htmx:afterSwap', function (event) {
            var target = event.detail.target;
            var card;
            if (target === dialog) {
                open();
            } else if (dialog.open && target.id.indexOf('jour-') === 0) {
                dialog.close();
                card = document.getElementById(target.id);
                (card.querySelector('.pastille--change') || card.querySelector('summary')).focus({preventScroll: true});
            }
        });
        document.addEventListener('htmx:responseError', fail);
        document.addEventListener('htmx:sendError', fail);

        // Clic sur « Annuler » ou à côté de la fenêtre. mousedown : une sélection de texte finie dehors ne ferme pas.
        dialog.addEventListener('click', function (event) {
            if (event.target.closest('[data-fermer]')) {
                dialog.close();
            }
        });
        dialog.addEventListener('mousedown', function (event) {
            var box = dialog.getBoundingClientRect();
            if (event.target === dialog && (event.clientX < box.left || event.clientX > box.right
                    || event.clientY < box.top || event.clientY > box.bottom)) {
                dialog.close();
            }
        });
        // Les coordonnées ne restent pas dans la page.
        dialog.addEventListener('close', function () {
            dialog.replaceChildren();
        });

        document.addEventListener('mouseover', function (event) {
            link(event.target);
        });
        document.addEventListener('focusin', function (event) {
            link(event.target);
        });
    });
}());
