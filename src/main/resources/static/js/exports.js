// Page des exports du back-office. Chargé après back-office.js (htmx et champ de recherche). Fichier statique : la CSP
// interdit le JavaScript inline.
(function () {
    'use strict';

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

    /**
     * Texte libre : htmx l'enregistre quand on quitte le champ. Si l'on imprime juste après l'avoir modifié, il part
     * aussi avec la demande, pour que la page ne sorte jamais avec l'ancien texte. Inchangé, il n'est pas renvoyé : une
     * page restée ouverte n'écrase pas le texte d'un autre coordinateur.
     */
    function trackText(field) {
        var form = field.form;
        var status = document.getElementById('texte-etat');
        var saved = field.value;
        var sent = saved;

        form.addEventListener('htmx:beforeRequest', function () {
            sent = field.value;
        });
        form.addEventListener('htmx:afterRequest', function (event) {
            if (event.detail.successful) {
                saved = sent;
            } else {
                status.textContent = status.getAttribute('data-failed');
            }
        });
        field.addEventListener('input', function () {
            status.textContent = '';
        });
        return function () {
            return field.value === saved ? null : field.value;
        };
    }

    /** Dessine un élément de la page dans un canvas, d'après sa mise en page : fonds, bordures, icônes et textes. */
    function draw(root, sprite) {
        // 2 pixels par pixel CSS, moins pour une très longue période : Safari limite la surface d'un canvas.
        var MAX_AREA = 16000000;
        var origin = root.getBoundingClientRect();
        var scale = Math.min(2, Math.sqrt(MAX_AREA / (origin.width * origin.height)));
        var canvas = document.createElement('canvas');
        var context = canvas.getContext('2d');

        canvas.width = Math.floor(origin.width * scale);
        canvas.height = Math.floor(origin.height * scale);
        context.scale(scale, scale);
        context.translate(-origin.left, -origin.top);

        function box(color, x, y, width, height) {
            context.fillStyle = color;
            context.fillRect(x, y, width, height);
        }

        function borders(style, rect) {
            var left = parseFloat(style.borderLeftWidth);
            var right = parseFloat(style.borderRightWidth);
            var top = parseFloat(style.borderTopWidth);
            var bottom = parseFloat(style.borderBottomWidth);
            box(style.borderLeftColor, rect.left, rect.top, left, rect.height);
            box(style.borderRightColor, rect.right - right, rect.top, right, rect.height);
            box(style.borderTopColor, rect.left, rect.top, rect.width, top);
            box(style.borderBottomColor, rect.left, rect.bottom - bottom, rect.width, bottom);
        }

        function icon(element, style, rect) {
            var symbol = sprite.getElementById(element.querySelector('use').getAttribute('href').split('#')[1]);
            context.save();
            context.translate(rect.left, rect.top);
            context.scale(rect.width / 24, rect.height / 24);
            context.strokeStyle = style.color;
            context.lineWidth = 2;
            context.lineCap = 'round';
            context.lineJoin = 'round';
            symbol.querySelectorAll('path').forEach(function (path) {
                context.stroke(new Path2D(path.getAttribute('d')));
            });
            symbol.querySelectorAll('circle').forEach(function (circle) {
                context.beginPath();
                context.arc(Number(circle.getAttribute('cx')), Number(circle.getAttribute('cy')),
                    Number(circle.getAttribute('r')), 0, 2 * Math.PI);
                context.stroke();
            });
            context.restore();
        }

        /** Le navigateur a déjà coupé les lignes : on les retrouve par la position de chaque caractère. */
        function text(node, style) {
            var range = document.createRange();
            var line = '';
            var start = null;
            var offset = 0;

            function flush() {
                if (start) {
                    var metrics = context.measureText(line);
                    var height = metrics.fontBoundingBoxAscent + metrics.fontBoundingBoxDescent;
                    context.fillText(line, start.left, start.top + (start.height - height) / 2
                        + metrics.fontBoundingBoxAscent);
                }
                line = '';
                start = null;
            }

            context.font = style.fontWeight + ' ' + style.fontSize + ' ' + style.fontFamily;
            context.fillStyle = style.color;
            Array.from(node.data).forEach(function (character) {
                var blank = !character.trim();
                range.setStart(node, offset);
                offset += character.length;
                range.setEnd(node, offset);
                var rect = range.getClientRects()[0];
                if (!rect || (blank && (!rect.width || !start))) {
                    return;
                }
                if (start && Math.abs(rect.top - start.top) > 2) {
                    flush();
                    if (blank) {
                        return;
                    }
                }
                start = start || rect;
                line += blank ? ' ' : character;
            });
            flush();
        }

        function paint(element) {
            var style = getComputedStyle(element);
            var rect = element.getBoundingClientRect();
            if (style.display === 'none' || element.classList.contains('hors-ecran')) {
                return;
            }
            if (element.tagName.toLowerCase() === 'svg') {
                icon(element, style, rect);
                return;
            }
            box(style.backgroundColor, rect.left, rect.top, rect.width, rect.height);
            borders(style, rect);
            element.childNodes.forEach(function (child) {
                if (child.nodeType === Node.ELEMENT_NODE) {
                    paint(child);
                } else if (child.nodeType === Node.TEXT_NODE && child.data.trim()) {
                    text(child, style);
                }
            });
        }

        paint(root);
        return canvas;
    }

    function parse(url, options, type) {
        return fetch(url, options).then(function (response) {
            if (!response.ok) {
                throw new Error('HTTP ' + response.status);
            }
            return response.text();
        }).then(function (body) {
            return new DOMParser().parseFromString(body, type);
        });
    }

    /**
     * Image PNG de la page imprimable : on demande cette page au serveur (POST audité), on la met en page hors de
     * l'écran, on la dessine, on la télécharge. Rien n'est envoyé ailleurs, et la CSP n'a pas à s'ouvrir.
     */
    function downloadPng(button) {
        var form = button.form;
        var initial = button.textContent;
        var data = new URLSearchParams(new FormData(form));
        var stage = document.createElement('div');

        button.disabled = true;
        Promise.all([
            parse(button.getAttribute('data-url'), {method: 'POST', body: data}, 'text/html'),
            parse('/images/icones.svg', {}, 'image/svg+xml'),
            document.fonts.load('400 1rem "Atkinson Hyperlegible"'),
            document.fonts.load('700 1rem "Atkinson Hyperlegible"')
        ]).then(function (loaded) {
            var page = loaded[0];
            if (!page.body.classList.contains('impression')) {
                throw new Error('Unexpected page');
            }
            stage.className = 'image-planning image-planning--' + data.get('affichage');
            stage.setAttribute('aria-hidden', 'true');
            stage.appendChild(document.importNode(page.querySelector('h1'), true));
            Array.from(page.querySelector('main').children).forEach(function (child) {
                stage.appendChild(document.importNode(child, true));
            });
            document.body.appendChild(stage);
            var canvas = draw(stage, loaded[1]);
            return new Promise(function (resolve, reject) {
                canvas.toBlob(function (blob) {
                    return blob ? resolve(blob) : reject(new Error('Empty image'));
                }, 'image/png');
            });
        }).then(function (blob) {
            var link = document.createElement('a');
            link.href = URL.createObjectURL(blob);
            link.download = 'planning-' + data.get('du') + '-' + data.get('au') + '.png';
            link.click();
            window.setTimeout(function () {
                URL.revokeObjectURL(link.href);
            }, 10000);
        }).catch(function () {
            button.textContent = button.getAttribute('data-failed');
            window.setTimeout(function () {
                button.textContent = initial;
            }, 4000);
        }).then(function () {
            stage.remove();
            button.disabled = false;
        });
    }

    document.addEventListener('DOMContentLoaded', function () {
        var select = document.getElementById('referent');
        if (select) {
            window.hiverSolidaire.searchable(select);
        }
        var text = document.getElementById('texte');
        var unsavedText = text ? trackText(text) : function () {
            return null;
        };

        /** Ajoute au formulaire d'export le texte modifié mais pas encore enregistré, ou le retire. */
        function attachText(form) {
            var value = unsavedText();
            var hidden = form.querySelector('[name="texte"]');
            if (hidden) {
                hidden.remove();
            }
            if (value !== null) {
                hidden = document.createElement('textarea');
                hidden.name = 'texte';
                hidden.hidden = true;
                hidden.value = value;
                form.appendChild(hidden);
            }
        }

        document.addEventListener('submit', function (event) {
            if (event.target.id === 'exports-actions') {
                attachText(event.target);
            }
        });
        document.addEventListener('click', function (event) {
            if (event.target.id === 'telecharger-png') {
                attachText(event.target.form);
                downloadPng(event.target);
            }
            if (event.target.id === 'copier-emails') {
                copyEmails(event.target);
            }
        });
    });
}());
