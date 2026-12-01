package com.marcantoinemeunier.hiversolidaire.auth;

import com.marcantoinemeunier.hiversolidaire.benevole.EmailAddress;
import com.marcantoinemeunier.hiversolidaire.inscription.RegistrationChoice;
import com.marcantoinemeunier.hiversolidaire.inscription.ReturnPage;
import com.marcantoinemeunier.hiversolidaire.notification.MagicLinkSender;
import com.marcantoinemeunier.hiversolidaire.notification.RecipientGuard;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.net.URI;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.ott.GenerateOneTimeTokenRequest;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.util.UriComponentsBuilder;

/**
 * Demande du lien magique et page « Confirmer la connexion » (cahier des charges §6 étapes 2-3, ADR-0003).
 *
 * <p>La consommation du jeton reste au filtre de Spring Security ({@code POST /login/ott}). La génération passe
 * par ce contrôleur plutôt que par {@code /ott/generate} : validation de l'adresse, limites de débit avant la
 * création du jeton, message d'indisponibilité sans SMTP.
 */
@Controller
class LoginController {

    /** Durée de validité du lien (§6, §8). */
    static final Duration LINK_VALIDITY = Duration.ofMinutes(15);

    /** Champ rempli par le widget Turnstile dans le formulaire. */
    static final String TURNSTILE_FIELD = "cf-turnstile-response";

    private final HashedJdbcOneTimeTokenService tokens;
    private final MagicLinkSender sender;
    private final MagicLinkRateLimits limits;
    private final RecipientGuard guard;
    private final Turnstile turnstile;
    private final String baseUrl;

    LoginController(HashedJdbcOneTimeTokenService tokens, MagicLinkSender sender, MagicLinkRateLimits limits,
            RecipientGuard guard, Turnstile turnstile, @Value("${app.base-url}") String baseUrl) {
        this.tokens = tokens;
        this.sender = sender;
        this.limits = limits;
        this.guard = guard;
        this.turnstile = turnstile;
        this.baseUrl = baseUrl;
    }

    @GetMapping("/connexion")
    String loginForm(@RequestParam(name = RegistrationChoice.DAY_PARAM, required = false) String day,
            @RequestParam(name = RegistrationChoice.CHOICE_PARAM, required = false) String choice,
            @RequestParam(name = ReturnPage.PARAM, required = false) String returnParam,
            HttpServletRequest request, Model model) {
        model.addAttribute("invalidLink", request.getParameterMap().containsKey("lien-invalide"));
        return form(model, RegistrationChoice.parse(day, choice).orElse(null),
                ReturnPage.parse(returnParam).orElse(null), "");
    }

    /**
     * Même réponse, que l'adresse soit connue ou non, et que la limite par adresse soit atteinte ou non : aucune
     * recherche du bénévole ici, l'envoi part en arrière-plan (menace M3). Turnstile est vérifié après la limite par IP
     * (qui borne les appels à Cloudflare) et avant toute création de jeton ou tout envoi (M4, M5) ; sans réponse de
     * Cloudflare, la demande est refusée.
     */
    @PostMapping("/connexion")
    String requestLink(@RequestParam(name = "email", defaultValue = "") String email,
            @RequestParam(name = RegistrationChoice.DAY_PARAM, required = false) String day,
            @RequestParam(name = RegistrationChoice.CHOICE_PARAM, required = false) String choiceParam,
            @RequestParam(name = ReturnPage.PARAM, required = false) String returnParam,
            @RequestParam(name = TURNSTILE_FIELD, required = false) String turnstileToken,
            HttpServletRequest request, HttpServletResponse response, Model model) {
        var choice = RegistrationChoice.parse(day, choiceParam).orElse(null);
        var returnPage = ReturnPage.parse(returnParam).orElse(null);
        if (!available()) {
            response.setStatus(HttpStatus.SERVICE_UNAVAILABLE.value());
            return form(model, choice, returnPage, email);
        }
        var normalized = EmailAddress.normalize(email);
        if (normalized.isEmpty()) {
            model.addAttribute("invalidEmail", true);
            return form(model, choice, returnPage, email);
        }
        if (!limits.allowIp(request.getRemoteAddr())) {
            response.setStatus(HttpStatus.TOO_MANY_REQUESTS.value());
            return "connexion-trop-de-demandes";
        }
        var check = turnstileToken == null || turnstileToken.isBlank()
                ? Turnstile.Outcome.FAILED
                : turnstile.verify(turnstileToken, request.getRemoteAddr());
        if (check != Turnstile.Outcome.PASSED) {
            var unavailable = check == Turnstile.Outcome.UNAVAILABLE;
            response.setStatus(unavailable ? HttpStatus.SERVICE_UNAVAILABLE.value() : HttpStatus.BAD_REQUEST.value());
            model.addAttribute(unavailable ? "turnstileUnavailable" : "turnstileFailed", true);
            return form(model, choice, returnPage, email);
        }
        // Domaine réservé aux tests (M30) : ni jeton ni envoi, et la même réponse.
        if (guard.allows(normalized.get()) && limits.allowEmail(normalized.get())) {
            var token = tokens.generate(new GenerateOneTimeTokenRequest(normalized.get(), LINK_VALIDITY));
            sender.send(normalized.get(), link(token.getTokenValue(), choice, returnPage));
        }
        return "redirect:/connexion/envoye";
    }

    @GetMapping("/connexion/envoye")
    String linkSent() {
        return "connexion-envoye";
    }

    /**
     * Page « Confirmer la connexion » ouverte par le lien. Elle ne consomme pas le jeton : les filtres des messageries
     * qui ouvrent les liens ne connectent personne (menace M2). Seul le POST de cette page, protégé par CSRF, connecte.
     * L'adresse du lien est affichée masquée : un bénévole qui ouvre le lien d'un tiers voit que ce n'est pas la
     * sienne, et ne se connecte pas au compte de ce tiers. Un lien expiré ou déjà utilisé le dit tout de suite.
     */
    @GetMapping("/login/ott")
    String confirmLogin(@RequestParam(name = "token", required = false) String token,
            @RequestParam(name = RegistrationChoice.DAY_PARAM, required = false) String day,
            @RequestParam(name = RegistrationChoice.CHOICE_PARAM, required = false) String choice,
            @RequestParam(name = ReturnPage.PARAM, required = false) String returnParam, Model model) {
        if (token == null || token.isBlank()) {
            return "redirect:/connexion";
        }
        var email = tokens.peekUsername(token);
        if (email.isEmpty()) {
            return "redirect:/connexion?lien-invalide";
        }
        model.addAttribute("token", token);
        model.addAttribute("maskedEmail", EmailAddress.mask(email.get()));
        model.addAttribute("choice", RegistrationChoice.parse(day, choice).orElse(null));
        model.addAttribute("returnPage", ReturnPage.parse(returnParam).orElse(null));
        return "connexion-confirmer";
    }

    private String form(Model model, RegistrationChoice choice, ReturnPage returnPage, String email) {
        model.addAttribute("choice", choice);
        model.addAttribute("returnPage", returnPage);
        model.addAttribute("email", email);
        model.addAttribute("unavailable", !available());
        model.addAttribute("turnstileSiteKey", turnstile.siteKey());
        return "connexion";
    }

    /** La demande de lien demande un canal d'envoi et la vérification anti-robot. */
    private boolean available() {
        return sender.available() && turnstile.configured();
    }

    /** Lien construit sur l'origine configurée, jamais sur l'en-tête Host de la requête. */
    private URI link(String token, RegistrationChoice choice, ReturnPage returnPage) {
        var uri = UriComponentsBuilder.fromUriString(baseUrl).path("/login/ott").queryParam("token", token);
        if (choice != null) {
            choice.appendTo(uri);
        }
        if (returnPage != null) {
            returnPage.appendTo(uri);
        }
        return uri.encode().build().toUri();
    }
}
