// Page des exports du back-office. Chargé après htmx (defer, dans l'ordre), donc avant son initialisation au
// DOMContentLoaded : les réglages ci-dessous s'appliquent dès le départ. Fichier statique : la CSP interdit le
// JavaScript inline.
(function () {
    'use strict';

    // Avec JavaScript, le planning suit les réglages : le bouton « Afficher » ne sert plus (CSS .js .sans-js).
    document.documentElement.classList.add('js');

    var MAX_RESULTS = 8;

    /** Sans accents ni majuscules : « lea » trouve « Léa ». */
    function plain(text) {
        return text.normalize('NFD').replace(/[\u0300-\u036f]/g, '').toLowerCase().trim();
    }

    /** 0 si un mot commence par la recherche, 1 si elle est ailleurs dans le texte, -1 sinon. */
    function rank(text, query) {
        if ((' ' + text).indexOf(' ' + query) >= 0) {
            return 0;
        }
        return text.indexOf(query) >= 0 ? 1 : -1;
    }

    /**
     * Remplace la liste déroulante du référent par un champ de recherche (motif « combobox » d'ARIA). La liste reste
     * dans la page, cachée : c'est elle qui porte la valeur envoyée. La recherche se fait dans le navigateur, aucun nom
     * saisi ne part dans une URL. Les textes sont posés par textContent, jamais en HTML.
     */
    function searchable(select) {
        var box = document.createElement('div');
        var input = document.createElement('input');
        var clear = document.createElement('button');
        var list = document.createElement('ul');
        var label = document.querySelector('label[for="' + select.id + '"]');
        var people = Array.prototype.slice.call(select.options, 1).map(function (option) {
            var details = option.getAttribute('data-details');
            return {value: option.value, name: option.text, details: details, text: plain(option.text + ' ' + details)};
        });
        var results = [];
        var active = 0;

        box.className = 'recherche';
        input.type = 'text';
        input.id = select.id + '-recherche';
        input.autocomplete = 'off';
        input.placeholder = select.getAttribute('data-placeholder');
        input.setAttribute('role', 'combobox');
        input.setAttribute('aria-autocomplete', 'list');
        input.setAttribute('aria-controls', select.id + '-resultats');
        clear.type = 'button';
        clear.className = 'recherche__effacer';
        clear.textContent = '×';
        clear.setAttribute('aria-label', select.getAttribute('data-clear'));
        list.id = select.id + '-resultats';
        list.className = 'recherche__resultats';
        list.setAttribute('role', 'listbox');
        list.setAttribute('aria-label', label.textContent);
        label.htmlFor = input.id;

        function close() {
            list.hidden = true;
            input.setAttribute('aria-expanded', 'false');
            input.removeAttribute('aria-activedescendant');
        }

        function showSelection() {
            var option = select.options[select.selectedIndex];
            input.value = select.value ? option.text : '';
            clear.hidden = !select.value;
        }

        function choose(value) {
            var changed = select.value !== value;
            select.value = value;
            showSelection();
            close();
            if (changed) {
                select.dispatchEvent(new Event('change', {bubbles: true}));
            }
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
                choose(person.value);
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
                empty.textContent = select.getAttribute('data-empty');
                list.appendChild(empty);
                input.removeAttribute('aria-activedescendant');
            }
            list.hidden = false;
            input.setAttribute('aria-expanded', 'true');
        }

        function search() {
            var query = plain(input.value);
            active = 0;
            if (!query) {
                close();
                return;
            }
            // Tri stable : à pertinence égale, l'ordre alphabétique de la liste est gardé.
            results = people.map(function (person) {
                return {person: person, rank: rank(person.text, query)};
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
        // Seul le choix d'un bénévole recharge le planning, pas le texte cherché.
        input.addEventListener('change', function (event) {
            event.stopPropagation();
        });
        input.addEventListener('keydown', function (event) {
            if (event.key === 'Enter') {
                // Entrée choisit, elle n'envoie jamais le formulaire.
                event.preventDefault();
            }
            if (list.hidden) {
                return;
            }
            if (event.key === 'Escape') {
                close();
            } else if (event.key === 'Enter' && results.length) {
                choose(results[active].value);
            } else if ((event.key === 'ArrowDown' || event.key === 'ArrowUp') && results.length) {
                event.preventDefault();
                active = (active + (event.key === 'ArrowDown' ? 1 : -1) + results.length) % results.length;
                render();
            }
        });
        input.addEventListener('blur', function () {
            close();
            // Champ vidé : plus de référent. Recherche abandonnée : le référent choisi revient.
            if (input.value.trim()) {
                showSelection();
            } else {
                choose('');
            }
        });
        clear.addEventListener('click', function () {
            choose('');
            input.focus();
        });

        select.hidden = true;
        select.parentNode.insertBefore(box, select);
        box.appendChild(input);
        box.appendChild(clear);
        box.appendChild(list);
        box.appendChild(select);
        close();
        showSelection();
    }

    /** Copie des adresses ; le champ est remplacé à chaque changement de période, d'où l'écoute sur le document. */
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

    document.addEventListener('DOMContentLoaded', function () {
        var select = document.getElementById('referent');
        if (select) {
            searchable(select);
        }
        document.addEventListener('click', function (event) {
            if (event.target.id === 'copier-emails') {
                copyEmails(event.target);
            }
        });
    });

    if (!window.htmx) {
        return;
    }
    // CSP (cahier des charges §8) : pas de <style> injecté, pas d'évaluation de code, pas de script dans les réponses.
    htmx.config.includeIndicatorStyles = false;
    htmx.config.allowEval = false;
    htmx.config.allowScriptTags = false;
    // Le tableau contient des coordonnées : aucune copie de page dans le stockage du navigateur (historique htmx).
    htmx.config.historyEnabled = false;
    htmx.config.historyCacheSize = 0;
    // Requêtes vers l'appli seulement (réglage par défaut, rendu explicite).
    htmx.config.selfRequestsOnly = true;
}());
