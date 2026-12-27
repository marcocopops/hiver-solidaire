package com.marcantoinemeunier.hiversolidaire.config;

import com.marcantoinemeunier.hiversolidaire.auth.MagicLinkLogin;
import com.marcantoinemeunier.hiversolidaire.auth.VolunteerPrincipal;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.Arrays;
import org.springframework.boot.security.autoconfigure.actuate.web.servlet.EndpointRequest;
import org.springframework.boot.security.autoconfigure.web.servlet.PathRequest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.DelegatingAuthenticationEntryPoint;
import org.springframework.security.web.authentication.HttpStatusEntryPoint;
import org.springframework.security.web.authentication.LoginUrlAuthenticationEntryPoint;
import org.springframework.security.web.header.writers.DelegatingRequestMatcherHeaderWriter;
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter.ReferrerPolicy;
import org.springframework.security.web.header.writers.StaticHeadersWriter;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.NegatedRequestMatcher;
import org.springframework.security.web.util.matcher.OrRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;

@Configuration
public class SecurityConfig {

    private static final String CONTENT_SECURITY_POLICY = "default-src 'self'; frame-ancestors 'none'; "
            + "form-action 'self'; base-uri 'self'; object-src 'none'";

    /**
     * Page de demande de lien seulement : exception à la règle « pas de CDN » pour Cloudflare Turnstile (ADR-0013),
     * limitée à son script et à son cadre. Aucune autre directive ne s'ouvre, et aucune autre page.
     */
    private static final String LOGIN_CONTENT_SECURITY_POLICY = "default-src 'self'; "
            + "script-src 'self' https://challenges.cloudflare.com; frame-src https://challenges.cloudflare.com; "
            + "frame-ancestors 'none'; form-action 'self'; base-uri 'self'; object-src 'none'";

    private static final RequestMatcher LOGIN_FORM = PathPatternRequestMatcher.withDefaults().matcher("/connexion");

    private static final RequestMatcher BACK_OFFICE = new OrRequestMatcher(
            PathPatternRequestMatcher.withDefaults().matcher("/admin"),
            PathPatternRequestMatcher.withDefaults().matcher("/admin/**"));

    private static final String PERMISSIONS_POLICY = "camera=(), microphone=(), geolocation=(), payment=(), "
            + "usb=(), accelerometer=(), gyroscope=(), magnetometer=(), interest-cohort=()";

    /** Pages du bénévole connecté : sans connexion, on l'envoie vers {@code /connexion}. */
    private static final String[] VOLUNTEER_PAGES = {
        "/profil", "/inscription/confirmer", "/inscription/confirmee", "/mes-inscriptions", "/mes-inscriptions/annuler",
        "/mon-compte", "/mon-compte/supprimer"
    };

    /**
     * Port de management (8081) : seul {@code health} est servi, pour le healthcheck Docker.
     * Ce port n'est jamais routé par le tunnel.
     */
    @Bean
    @Order(1)
    SecurityFilterChain managementSecurityFilterChain(HttpSecurity http) throws Exception {
        http
                .securityMatcher(EndpointRequest.toAnyEndpoint())
                .authorizeHttpRequests(requests -> requests
                        .requestMatchers(EndpointRequest.to("health")).permitAll()
                        .anyRequest().denyAll())
                .logout(AbstractHttpConfigurer::disable)
                .exceptionHandling(handling -> handling
                        .authenticationEntryPoint(new HttpStatusEntryPoint(HttpStatus.FORBIDDEN)));
        return baseline(http).build();
    }

    @Bean
    @Order(2)
    SecurityFilterChain securityFilterChain(HttpSecurity http, MagicLinkLogin magicLinkLogin) throws Exception {
        http.authorizeHttpRequests(requests -> requests
                .requestMatchers("/", "/error").permitAll()
                // Planning public, choix d'une soirée et notice d'information : lecture seule, sans donnée personnelle.
                .requestMatchers(HttpMethod.GET, "/planning", "/inscription", "/donnees-personnelles").permitAll()
                // Fin de la suppression du compte : la session vient d'être invalidée.
                .requestMatchers(HttpMethod.GET, "/compte-supprime").permitAll()
                // Page de santé pour la sonde externe : code de statut seulement (monitoring.PublicHealthController).
                .requestMatchers(HttpMethod.GET, "/sante").permitAll()
                .requestMatchers(HttpMethod.HEAD, "/sante").permitAll()
                // Demande du lien, page « Confirmer la connexion » et consommation du jeton (POST protégé par CSRF).
                .requestMatchers(HttpMethod.GET, "/connexion", "/connexion/envoye", "/login/ott").permitAll()
                .requestMatchers(HttpMethod.POST, "/connexion", "/login/ott").permitAll()
                .requestMatchers(PathRequest.toStaticResources().atCommonLocations()).permitAll()
                .requestMatchers(HttpMethod.GET, VOLUNTEER_PAGES).hasRole(VolunteerPrincipal.ROLE)
                .requestMatchers(HttpMethod.POST, "/profil", "/inscription", "/mes-inscriptions/annuler",
                        "/mon-compte/telephone", "/mon-compte/pseudo", "/mon-compte/recontact", "/mon-compte/supprimer",
                        "/deconnexion")
                        .hasRole(VolunteerPrincipal.ROLE)
                // Back-office : rôle coordinateur sur chaque route, toutes méthodes, en plus de Cloudflare Access
                // (défense en profondeur : l'appli ne fait pas confiance à Access, cahier des charges §8).
                .requestMatchers("/admin", "/admin/**").hasRole(VolunteerPrincipal.COORDINATOR_ROLE)
                .anyRequest().denyAll())
                .exceptionHandling(handling -> handling.authenticationEntryPoint(entryPoint()));
        magicLinkLogin.apply(http);
        return baseline(http).build();
    }

    /** Pages du bénévole : redirection vers la connexion. Tout le reste : 403, sans rien révéler. */
    private static AuthenticationEntryPoint entryPoint() {
        var volunteerPages = new OrRequestMatcher(Arrays.stream(VOLUNTEER_PAGES)
                .map(path -> (RequestMatcher) PathPatternRequestMatcher.withDefaults().matcher(HttpMethod.GET, path))
                .toList());
        return DelegatingAuthenticationEntryPoint.builder()
                .addEntryPointFor(new LoginUrlAuthenticationEntryPoint("/connexion"), volunteerPages)
                .defaultEntryPoint(new HttpStatusEntryPoint(HttpStatus.FORBIDDEN))
                .build();
    }

    /**
     * Back-office : interdit à Cloudflare de réécrire les pages. Son masquage des adresses e-mail les remplace par
     * « [email protected] », qu'un script rétablit au chargement de la page seulement : ni l'image PNG des exports ni les
     * fragments htmx n'en profitent. La directive s'ajoute à celles déjà posées (pas de mise en cache).
     */
    private static void forbidTransformation(HttpServletRequest request, HttpServletResponse response) {
        var current = response.getHeader(HttpHeaders.CACHE_CONTROL);
        if (current == null) {
            response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store, no-transform");
        } else if (!current.contains("no-transform")) {
            response.setHeader(HttpHeaders.CACHE_CONTROL, current + ", no-transform");
        }
    }

    private HttpSecurity baseline(HttpSecurity http) throws Exception {
        return http
                .csrf(Customizer.withDefaults())
                .formLogin(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .headers(headers -> headers
                        .addHeaderWriter(new DelegatingRequestMatcherHeaderWriter(LOGIN_FORM,
                                new StaticHeadersWriter("Content-Security-Policy", LOGIN_CONTENT_SECURITY_POLICY)))
                        .addHeaderWriter(new DelegatingRequestMatcherHeaderWriter(new NegatedRequestMatcher(LOGIN_FORM),
                                new StaticHeadersWriter("Content-Security-Policy", CONTENT_SECURITY_POLICY)))
                        .addHeaderWriter(new DelegatingRequestMatcherHeaderWriter(BACK_OFFICE,
                                SecurityConfig::forbidTransformation))
                        .contentTypeOptions(Customizer.withDefaults())
                        .referrerPolicy(referrer -> referrer.policy(ReferrerPolicy.STRICT_ORIGIN_WHEN_CROSS_ORIGIN))
                        .permissionsPolicyHeader(permissions -> permissions.policy(PERMISSIONS_POLICY))
                        // HSTS est posé par Cloudflare (cahier des charges, §8).
                        .httpStrictTransportSecurity(hsts -> hsts.disable())
                        // Le planning affiche les pseudos des bénévoles : aucune page n'a à figurer dans les moteurs
                        // de recherche (cahier des charges §4, modèle de menaces).
                        .addHeaderWriter(new StaticHeadersWriter("X-Robots-Tag", "noindex, nofollow")));
    }
}
