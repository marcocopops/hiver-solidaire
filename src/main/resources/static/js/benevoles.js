// Liste des bénévoles : le champ de recherche de back-office.js filtre le tableau dans le navigateur. Sans JavaScript, le
// formulaire envoie la recherche au serveur. Chargé après back-office.js. Fichier statique : la CSP interdit le
// JavaScript inline.
(function () {
    'use strict';

    function start(form, input) {
        var tools = window.hiverSolidaire;
        var table = document.getElementById('tableau-benevoles');
        var none = document.getElementById('aucun-benevole');
        var people = Array.from(table.querySelectorAll('tbody tr')).map(function (row) {
            var name = row.getAttribute('data-nom');
            var details = row.getAttribute('data-details');
            return {
                row: row, name: name, details: details, text: tools.searchText(name, details),
                order: row.querySelector('a').textContent.trim()
            };
        }).sort(function (a, b) {
            return a.order.localeCompare(b.order, 'fr');
        });
        var field;

        function show(matches) {
            var count = 0;
            people.forEach(function (person) {
                var visible = matches(person);
                person.row.hidden = !visible;
                count += visible ? 1 : 0;
            });
            table.hidden = !count;
            none.hidden = count > 0;
            field.clear.hidden = !input.value;
        }

        /** Tous les bénévoles qui correspondent au texte saisi ; champ vide : tout le monde. */
        function filter() {
            show(function (person) {
                return !input.value.trim() || tools.rank(person.text, input.value) >= 0;
            });
        }

        field = tools.searchField(input, {
            people: people,
            label: document.querySelector('label[for="' + input.id + '"]').textContent,
            clearLabel: input.getAttribute('data-clear'),
            empty: input.getAttribute('data-empty'),
            freeText: true,
            choose: function (chosen) {
                input.value = chosen ? chosen.name : '';
                show(function (person) {
                    return !chosen || person === chosen;
                });
            },
            leave: function () {
                if (!input.value.trim()) {
                    filter();
                }
            }
        });
        input.addEventListener('input', function () {
            field.clear.hidden = !input.value;
        });
        form.addEventListener('submit', function (event) {
            event.preventDefault();
            field.close();
            filter();
        });
        filter();
    }

    document.addEventListener('DOMContentLoaded', function () {
        var form = document.getElementById('recherche-benevoles');
        var input = document.getElementById('q');
        var list = document.getElementById('liste-benevoles');

        if (!input.defaultValue) {
            start(form, input);
            return;
        }
        // Page ouverte avec une recherche dans l'adresse : le serveur n'a envoyé que ses résultats, on demande la liste
        // entière. En cas d'échec, la recherche reste celle du serveur.
        fetch(form.action).then(function (response) {
            return response.text();
        }).then(function (body) {
            var complete = new DOMParser().parseFromString(body, 'text/html').getElementById('liste-benevoles');
            if (complete) {
                list.replaceWith(document.importNode(complete, true));
                start(form, input);
            }
        }).catch(function () {
            // Réseau coupé : rien à changer.
        });
    });
}());
