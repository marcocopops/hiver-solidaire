package com.marcantoinemeunier.hiversolidaire.inscription;

import java.util.Arrays;
import java.util.Optional;
import org.springframework.web.util.UriComponentsBuilder;

/**
 * Page publique d'où vient « Me connecter », et où revenir après la connexion (cahier des charges §6). Comme
 * {@link RegistrationChoice}, elle passe de page en page et par le lien magique, jamais par la session : le lien peut
 * être ouvert sur un autre appareil.
 *
 * <p>Le paramètre {@code retour} est une clé de cette liste fermée, jamais une adresse : une valeur inconnue est
 * ignorée, pas de redirection ouverte. Aucune page de {@code /admin} ici : la connexion s'y terminerait sur une
 * redirection de Cloudflare Access vers un autre domaine, que la CSP ({@code form-action 'self'}) bloque après
 * l'envoi d'un formulaire. Le back-office s'ouvre par le menu.
 */
public enum ReturnPage {
    HOME("accueil", "/"),
    PLANNING("planning", "/planning"),
    PLANNING_TO_COMPLETE("planning-a-completer", "/planning?filtre=a-completer"),
    PRIVACY_NOTICE("donnees-personnelles", "/donnees-personnelles");

    public static final String PARAM = "retour";

    private final String param;
    private final String path;

    ReturnPage(String param, String path) {
        this.param = param;
        this.path = path;
    }

    /** Valeur du paramètre {@code retour}. */
    public String param() {
        return param;
    }

    /** Chemin local de la page. */
    public String path() {
        return path;
    }

    /** Page désignée par le paramètre {@code retour}, ou vide s'il manque ou ne correspond à rien de connu. */
    public static Optional<ReturnPage> parse(String value) {
        return Arrays.stream(values()).filter(page -> page.param.equals(value)).findFirst();
    }

    /**
     * Page affichée, d'après son chemin et le filtre du planning ; vide si ce n'est pas une page où revenir. Depuis le
     * choix d'un poste, on revient au planning.
     */
    public static Optional<ReturnPage> of(String path, String planningFilter) {
        return switch (path) {
            case "/" -> Optional.of(HOME);
            case "/planning" -> Optional.of("a-completer".equals(planningFilter) ? PLANNING_TO_COMPLETE : PLANNING);
            case "/inscription" -> Optional.of(PLANNING);
            case "/donnees-personnelles" -> Optional.of(PRIVACY_NOTICE);
            default -> Optional.empty();
        };
    }

    /**
     * Suite de la connexion, profil rempli : confirmation du choix fait sur le planning, sinon la page de départ,
     * sinon « Mes inscriptions », pour un coordinateur aussi. Les deux paramètres peuvent être {@code null}.
     */
    public static String afterSignIn(RegistrationChoice choice, ReturnPage returnPage) {
        if (choice != null) {
            return choice.appendTo("/inscription/confirmer");
        }
        return returnPage == null ? "/mes-inscriptions" : returnPage.path;
    }

    public UriComponentsBuilder appendTo(UriComponentsBuilder uri) {
        return uri.queryParam(PARAM, param);
    }
}
