package com.marcantoinemeunier.hiversolidaire.auth;

import com.marcantoinemeunier.hiversolidaire.benevole.VolunteerService;
import com.marcantoinemeunier.hiversolidaire.inscription.RegistrationChoice;
import com.marcantoinemeunier.hiversolidaire.inscription.ReturnPage;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.Clock;
import org.springframework.security.core.Authentication;
import org.springframework.security.web.DefaultRedirectStrategy;
import org.springframework.security.web.RedirectStrategy;
import org.springframework.security.web.authentication.AuthenticationSuccessHandler;
import org.springframework.web.util.UriComponentsBuilder;

/**
 * Après la connexion : note l'heure de connexion (durée absolue de 30 jours), puis envoie vers le formulaire de
 * première connexion (qui garde le choix et la page de départ), ou vers la suite donnée par
 * {@link ReturnPage#afterSignIn}. L'adresse de redirection est toujours un chemin local, jamais recopié de la
 * requête : aucune redirection ouverte. Elle n'est jamais sous {@code /admin}, voir {@link ReturnPage}.
 */
class LoginSuccessHandler implements AuthenticationSuccessHandler {

    private final VolunteerService volunteers;
    private final Clock clock;
    private final RedirectStrategy redirect = new DefaultRedirectStrategy();

    LoginSuccessHandler(VolunteerService volunteers, Clock clock) {
        this.volunteers = volunteers;
        this.clock = clock;
    }

    @Override
    public void onAuthenticationSuccess(HttpServletRequest request, HttpServletResponse response,
            Authentication authentication) throws IOException {
        request.getSession().setAttribute(SessionLifetimeFilter.AUTHENTICATED_AT, clock.instant());
        var principal = (VolunteerPrincipal) authentication.getPrincipal();
        var choice = RegistrationChoice.parse(request.getParameter(RegistrationChoice.DAY_PARAM),
                request.getParameter(RegistrationChoice.CHOICE_PARAM));
        var returnPage = ReturnPage.parse(request.getParameter(ReturnPage.PARAM));
        String target;
        if (volunteers.profileCompleted(principal.id())) {
            target = ReturnPage.afterSignIn(choice.orElse(null), returnPage.orElse(null));
        } else {
            var profile = UriComponentsBuilder.fromPath("/profil");
            choice.ifPresent(c -> c.appendTo(profile));
            returnPage.ifPresent(page -> page.appendTo(profile));
            target = profile.encode().build().toUriString();
        }
        redirect.sendRedirect(request, response, target);
    }
}
