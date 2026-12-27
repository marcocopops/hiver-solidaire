// Commun aux pages du back-office : champ de recherche d'un bénévole, copie des adresses e-mail et réglages de htmx pour
// les pages qui l'utilisent. Chargé après htmx (defer, dans l'ordre), donc avant son initialisation au
// DOMContentLoaded : les réglages s'appliquent dès le départ. Fichier statique : la CSP interdit le JavaScript inline.
(function () {
    'use strict';

    // Avec JavaScript, les pages réagissent d'elles-mêmes : les boutons « Afficher » ne servent plus (CSS .js .sans-js).
    document.documentElement.classList.add('js');

    var MAX_RESULTS = 8;

    /** Sans accents ni majuscules : « lea » trouve « Léa ». Un numéro en +33 se cherche comme en 06. */
    function plain(text) {
        return text.normalize('NFD').replace(/[\u0300-\u036f]/g, '').toLowerCase().replace(/\+33 ?(?=\d)/g, '0').trim();
    }

    /** Texte où chercher un bénévole : nom et détails, et le téléphone aussi sans ses espaces. */
    function searchText(name, details) {
        var text = plain(name + ' ' + details);
        return text + ' ' + text.replace(/(\d) (?=\d)/g, '$1');
    }

    /**
     * Tous les mots cherchés doivent être présents, dans n'importe quel ordre (« martin anne » trouve « Anne Martin »).
     * 0 si chacun commence un mot du texte, 1 s'ils sont ailleurs, -1 s'il en manque un.
     */
    function rank(text, query) {
        return plain(query).split(/\s+/).reduce(function (worst, word) {
            if (worst < 0 || text.indexOf(word) < 0) {
                return -1;
            }
            return (' ' + text).indexOf(' ' + word) >= 0 ? worst : 1;
        }, 0);
    }

    /**
     * Champ de recherche d'un bénévole (motif « combobox » d'ARIA), commun aux exports, à « Éditer le planning » et à la
     * liste des bénévoles. La recherche se fait dans le navigateur, aucun nom saisi ne part dans une URL. Les textes
     * sont posés par textContent, jamais en HTML.
     *
     * settings : people ({name, details, text}), label, clearLabel, empty (aucun résultat), choose(bénévole, ou null si
     * le champ est effacé), leave() quand on quitte le champ, freeText si Entrée peut aussi envoyer le texte saisi.
     */
    function searchField(input, settings) {
        var box = document.createElement('div');
        var clear = document.createElement('button');
        var list = document.createElement('ul');
        var results = [];
        var active = 0;

        box.className = 'recherche';
        input.type = 'text';
        input.autocomplete = 'off';
        input.setAttribute('role', 'combobox');
        input.setAttribute('aria-autocomplete', 'list');
        input.setAttribute('aria-controls', input.id + '-resultats');
        clear.type = 'button';
        clear.className = 'recherche__effacer';
        clear.textContent = '×';
        clear.setAttribute('aria-label', settings.clearLabel);
        list.id = input.id + '-resultats';
        list.className = 'recherche__resultats';
        list.setAttribute('role', 'listbox');
        list.setAttribute('aria-label', settings.label);

        function close() {
            list.hidden = true;
            input.setAttribute('aria-expanded', 'false');
            input.removeAttribute('aria-activedescendant');
        }

        function choose(person) {
            settings.choose(person);
            close();
        }

        function item(person, index) {
            var element = document.createElement('li');
            var details = document.createElement('small');
            element.id = list.id + '-' + index;
            element.setAttribute('role', 'option');
            element.setAttribute('aria-selected', String(index === active));
            element.textContent = person.name;
            details.textContent = person.details;
            element.appendChild(details);
            // mousedown : avant que le champ perde le focus et ferme la liste.
            element.addEventListener('mousedown', function (event) {
                event.preventDefault();
                choose(person);
            });
            return element;
        }

        function render() {
            list.textContent = '';
            results.forEach(function (person, index) {
                list.appendChild(item(person, index));
            });
            if (results.length) {
                input.setAttribute('aria-activedescendant', list.id + '-' + active);
            } else {
                var empty = document.createElement('li');
                empty.textContent = settings.empty;
                list.appendChild(empty);
                input.removeAttribute('aria-activedescendant');
            }
            list.hidden = false;
            input.setAttribute('aria-expanded', 'true');
        }

        function search() {
            active = 0;
            if (!input.value.trim()) {
                close();
                return;
            }
            // Tri stable : à pertinence égale, l'ordre alphabétique de la liste est gardé.
            results = settings.people.map(function (person) {
                return {person: person, rank: rank(person.text, input.value)};
            }).filter(function (match) {
                return match.rank >= 0;
            }).sort(function (a, b) {
                return a.rank - b.rank;
            }).slice(0, MAX_RESULTS).map(function (match) {
                return match.person;
            });
            render();
        }

        input.addEventListener('input', search);
        // Seul le choix d'un bénévole compte comme un changement, pas le texte cherché.
        input.addEventListener('change', function (event) {
            event.stopPropagation();
        });
        input.addEventListener('keydown', function (event) {
            var choosing = !list.hidden && results.length;
            if (event.key === 'Enter' && (choosing || !settings.freeText)) {
                // Entrée choisit, elle n'envoie pas le formulaire.
                event.preventDefault();
            }
            if (list.hidden) {
                return;
            }
            if (event.key === 'Escape') {
                // Ferme la liste seulement, pas la fenêtre qui contient le champ.
                event.preventDefault();
                close();
            } else if (event.key === 'Enter' && choosing) {
                choose(results[active]);
            } else if ((event.key === 'ArrowDown' || event.key === 'ArrowUp') && choosing) {
                event.preventDefault();
                active = (active + (event.key === 'ArrowDown' ? 1 : -1) + results.length) % results.length;
                render();
            }
        });
        input.addEventListener('blur', function () {
            close();
            settings.leave();
        });
        clear.addEventListener('click', function () {
            choose(null);
            input.focus();
        });

        input.parentNode.insertBefore(box, input);
        box.appendChild(input);
        box.appendChild(clear);
        box.appendChild(list);
        close();
        return {box: box, clear: clear, close: close};
    }

    /**
     * Remplace une liste déroulante de bénévoles par le champ de recherche. La liste reste dans la page, cachée : c'est
     * elle qui porte la valeur envoyée.
     */
    function searchable(select) {
        var input = document.createElement('input');
        var label = document.querySelector('label[for="' + select.id + '"]');
        var field;

        function showSelection() {
            input.value = select.value ? select.options[select.selectedIndex].text : '';
            field.clear.hidden = !select.value;
        }

        function choose(person) {
            var value = person ? person.value : '';
            var changed = select.value !== value;
            select.value = value;
            showSelection();
            if (changed) {
                select.dispatchEvent(new Event('change', {bubbles: true}));
            }
        }

        input.id = select.id + '-recherche';
        input.placeholder = select.getAttribute('data-placeholder');
        label.htmlFor = input.id;
        select.hidden = true;
        select.parentNode.insertBefore(input, select);
        field = searchField(input, {
            people: Array.prototype.slice.call(select.options, 1).map(function (option) {
                var details = option.getAttribute('data-details');
                return {value: option.value, name: option.text, details: details, text: searchText(option.text, details)};
            }),
            label: label.textContent,
            clearLabel: select.getAttribute('data-clear'),
            empty: select.getAttribute('data-empty'),
            choose: choose,
            leave: function () {
                // Champ vidé : plus de bénévole. Recherche abandonnée : le bénévole choisi revient.
                if (input.value.trim()) {
                    showSelection();
                } else {
                    choose(null);
                }
            }
        });
        field.box.appendChild(select);
        showSelection();
    }

    /** Bouton « Copier » d'un champ d'adresses e-mail (exports et bénévoles). */
    function copyEmails(button) {
        var field = document.getElementById('emails');
        var initial = button.textContent;

        function done() {
            button.textContent = button.getAttribute('data-copied');
            window.setTimeout(function () {
                button.textContent = initial;
            }, 2000);
        }

        function fallback() {
            field.select();
            if (document.execCommand('copy')) {
                done();
            }
        }

        if (button.textContent === button.getAttribute('data-copied')) {
            return;
        }
        if (navigator.clipboard) {
            navigator.clipboard.writeText(field.value).then(done, fallback);
        } else {
            fallback();
        }
    }

    // Le champ des adresses est remplacé à chaque changement de période sur les exports : on écoute le document.
    document.addEventListener('click', function (event) {
        if (event.target.id === 'copier-emails') {
            copyEmails(event.target);
        }
    });

    window.hiverSolidaire = {searchable: searchable, searchField: searchField, searchText: searchText, rank: rank};

    if (!window.htmx) {
        return;
    }
    // CSP (cahier des charges §8) : pas de <style> injecté, pas d'évaluation de code, pas de script dans les réponses.
    htmx.config.includeIndicatorStyles = false;
    htmx.config.allowEval = false;
    htmx.config.allowScriptTags = false;
    // Ces pages contiennent des coordonnées : aucune copie de page dans le stockage du navigateur (historique htmx).
    htmx.config.historyEnabled = false;
    htmx.config.historyCacheSize = 0;
    // Requêtes vers l'appli seulement (réglage par défaut, rendu explicite).
    htmx.config.selfRequestsOnly = true;
}());
