package com.marcantoinemeunier.hiversolidaire.inscription;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

/** Page de retour après la connexion (cahier des charges §6) : une liste fermée, jamais une adresse. */
class ReturnPageTest {

    private static final RegistrationChoice CHOICE = RegistrationChoice.parse("2027-01-13", "BREAKFAST").orElseThrow();

    @ParameterizedTest
    @EnumSource
    void each_page_is_found_by_its_own_key(ReturnPage page) {
        assertThat(ReturnPage.parse(page.param())).contains(page);
    }

    @ParameterizedTest
    @EnumSource
    void each_path_is_local_and_outside_the_back_office(ReturnPage page) {
        // « //hote » et « /\hote » mènent à un autre site ; /admin passe par Cloudflare Access, donc un autre domaine.
        assertThat(page.path()).startsWith("/").doesNotStartWith("//").doesNotContain("\\")
                .doesNotStartWith("/admin");
        assertThat(page.param()).matches("[a-z-]+");
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"https://evil.example.org", "//evil.example.org", "/\\evil.example.org", "/", "/planning",
            "/admin", "admin", "HOME", "Accueil", "accueil ", "accueil,planning", "planning?filtre=a-completer"})
    void anything_else_is_ignored(String value) {
        assertThat(ReturnPage.parse(value)).isEmpty();
    }

    @Test
    void the_page_shown_is_recognised_from_its_path_and_filter() {
        assertThat(ReturnPage.of("/", null)).contains(ReturnPage.HOME);
        assertThat(ReturnPage.of("/planning", null)).contains(ReturnPage.PLANNING);
        assertThat(ReturnPage.of("/planning", "a-completer")).contains(ReturnPage.PLANNING_TO_COMPLETE);
        assertThat(ReturnPage.of("/planning", "inconnu")).contains(ReturnPage.PLANNING);
        assertThat(ReturnPage.of("/donnees-personnelles", null)).contains(ReturnPage.PRIVACY_NOTICE);
        // Choix d'un poste : retour au planning, d'où vient la journée.
        assertThat(ReturnPage.of("/inscription", null)).contains(ReturnPage.PLANNING);
    }

    @ParameterizedTest
    @ValueSource(strings = {"/admin", "/admin/journee", "/error", "/connexion", "/compte-supprime", "/mes-inscriptions",
            "/planning/autre"})
    void other_pages_have_no_return(String path) {
        assertThat(ReturnPage.of(path, null)).isEmpty();
    }

    @Test
    void a_pending_registration_comes_before_the_return_page_then_my_registrations() {
        assertThat(ReturnPage.afterSignIn(CHOICE, ReturnPage.HOME))
                .isEqualTo("/inscription/confirmer?jour=" + LocalDate.of(2027, 1, 13) + "&choix=BREAKFAST");
        assertThat(ReturnPage.afterSignIn(null, ReturnPage.HOME)).isEqualTo("/");
        assertThat(ReturnPage.afterSignIn(null, ReturnPage.PLANNING_TO_COMPLETE))
                .isEqualTo("/planning?filtre=a-completer");
        assertThat(ReturnPage.afterSignIn(null, null)).isEqualTo("/mes-inscriptions");
    }
}
