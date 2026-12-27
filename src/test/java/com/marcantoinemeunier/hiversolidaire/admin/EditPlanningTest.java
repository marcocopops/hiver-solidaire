package com.marcantoinemeunier.hiversolidaire.admin;

import static org.assertj.core.api.Assertions.assertThat;

import com.marcantoinemeunier.hiversolidaire.Browser;
import com.marcantoinemeunier.hiversolidaire.MutableClock;
import com.marcantoinemeunier.hiversolidaire.RecordingMagicLinkSender;
import com.marcantoinemeunier.hiversolidaire.TestClockAndMailConfiguration;
import com.marcantoinemeunier.hiversolidaire.TestCoordinatorEmails;
import com.marcantoinemeunier.hiversolidaire.TestVolunteers;
import com.marcantoinemeunier.hiversolidaire.TestcontainersConfiguration;
import com.marcantoinemeunier.hiversolidaire.planning.domain.ParisTime;
import java.time.LocalDate;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

/**
 * Page « Éditer le planning » (cahier des charges §6) : les cartes du planning public, où un coordinateur retire une
 * participation ou inscrit un bénévole dans une fenêtre. Mêmes règles, même verrou et même journal d'audit que la fiche
 * journée ({@link CoordinatorDayTest}).
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import({TestcontainersConfiguration.class, TestClockAndMailConfiguration.class})
class EditPlanningTest {

    /** Mercredi 27 janvier 2027. */
    private static final LocalDate DAY = LocalDate.of(2027, 1, 27);
    private static final LocalDate[] EVENINGS = {DAY.minusDays(1), DAY};

    @Autowired
    MockMvc mockMvc;

    @Autowired
    RecordingMagicLinkSender sender;

    @Autowired
    TestCoordinatorEmails coordinators;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    MutableClock clock;

    TestVolunteers volunteers;

    @BeforeEach
    void setUp() {
        volunteers = new TestVolunteers(mockMvc, sender, coordinators, jdbc);
    }

    @AfterEach
    void clean() {
        clock.set(TestClockAndMailConfiguration.DURING_SEASON);
        for (var date : EVENINGS) {
            jdbc.update("DELETE FROM coordinator_alert WHERE evening_id = (SELECT id FROM evening WHERE evening_date = ?)",
                    date);
            jdbc.update("DELETE FROM registration WHERE evening_id = (SELECT id FROM evening WHERE evening_date = ?)",
                    date);
        }
    }

    private UUID activeRegistration(UUID volunteerId, LocalDate eveningDate) {
        return jdbc.queryForObject("""
                SELECT r.id FROM registration r JOIN evening e ON e.id = r.evening_id
                WHERE r.volunteer_id = ? AND e.evening_date = ? AND r.cancelled_at IS NULL
                """, UUID.class, volunteerId, eveningDate);
    }

    private int active(UUID volunteerId) {
        return jdbc.queryForObject("SELECT count(*) FROM registration WHERE volunteer_id = ? AND cancelled_at IS NULL",
                Integer.class, volunteerId);
    }

    private int audits(UUID coordinatorId, String action) {
        return jdbc.queryForObject("SELECT count(*) FROM audit_log WHERE coordinator_id = ? AND action = ?",
                Integer.class, coordinatorId, action);
    }

    /** Carte d'une journée dans la page ou dans une réponse htmx. */
    private static String card(String html, LocalDate day) {
        var start = html.indexOf("<li id=\"jour-" + day + "\"");
        assertThat(start).as("carte du " + day).isNotNegative();
        var next = html.indexOf("<li id=\"jour-", start + 1);
        return html.substring(start, next < 0 ? html.length() : next);
    }

    private static int count(String html, String text) {
        return html.split(java.util.regex.Pattern.quote(text), -1).length - 1;
    }

    private static String removeLink(UUID registration) {
        return "hx-get=\"/admin/planning/supprimer?inscription=" + registration + "\"";
    }

    private static String addLink(LocalDate day, String post) {
        return "hx-get=\"/admin/planning/inscrire?jour=" + day + "&amp;poste=" + post + "\"";
    }

    @Test
    void every_name_and_every_open_place_can_be_clicked() throws Exception {
        var anne = volunteers.volunteer();
        TestVolunteers.register(anne.browser(), DAY, "PREPARE_AND_SHARE.SIDES");
        var bob = volunteers.volunteer();
        TestVolunteers.register(bob.browser(), DAY.minusDays(1), "BREAKFAST");

        var page = volunteers.coordinator().browser().get("/admin/planning");

        assertThat(page.getStatus()).isEqualTo(200);
        var html = page.getContentAsString();
        assertThat(html).contains("<h1>Éditer le planning</h1>").contains("entete--coordinateur")
                .contains("<dialog id=\"fenetre\"")
                .contains("src=\"/js/back-office.js\"").contains("src=\"/js/planning.js\"")
                .doesNotContain("Je m’inscris").doesNotContain("Les miennes")
                // Prénom et nom pour les coordinateurs ; les coordonnées restent sur la fiche journée.
                .doesNotContain(anne.pseudo()).doesNotContain(anne.email()).doesNotContain("+33600000001");
        var card = card(html, DAY);
        // Anne tient deux postes par une seule participation, Bob le petit-déjeuner de la soirée de la veille.
        assertThat(count(card, removeLink(activeRegistration(anne.id(), DAY)))).isEqualTo(2);
        assertThat(count(card, "<span>Anne Martin</span>")).as("deux fois Anne, une fois Bob").isEqualTo(3);
        assertThat(card).contains(removeLink(activeRegistration(bob.id(), DAY.minusDays(1))))
                .contains(addLink(DAY, "MAIN_DISH")).contains(addLink(DAY, "DINNER_PRESENCE"))
                .contains(addLink(DAY, "NIGHT")).doesNotContain(addLink(DAY, "SIDES"))
                .doesNotContain(addLink(DAY, "BREAKFAST"))
                .contains("href=\"/admin/journee?jour=" + DAY + "\"")
                // Sans JavaScript, les liens mènent aux pages de confirmation existantes.
                .contains("href=\"/admin/inscriptions/nouvelle?jour=" + DAY + "\"");

        // Le planning public, lui, ne montre toujours que les pseudos.
        assertThat(new Browser(mockMvc).get("/planning").getContentAsString()).contains(anne.pseudo())
                .doesNotContain("Martin");
    }

    @Test
    void the_filter_keeps_only_the_days_with_needs() throws Exception {
        for (var choice : new String[] {"PREPARE_AND_SHARE.MAIN_DISH", "PREPARE_AND_SHARE.SIDES", "NIGHT_AND_DINNER"}) {
            TestVolunteers.register(volunteers.volunteer().browser(), DAY, choice);
        }
        TestVolunteers.register(volunteers.volunteer().browser(), DAY.minusDays(1), "BREAKFAST");
        var browser = volunteers.coordinator().browser();

        assertThat(card(browser.get("/admin/planning").getContentAsString(), DAY)).contains("Complet");
        assertThat(browser.get("/admin/planning?filtre=a-completer").getContentAsString())
                .doesNotContain("id=\"jour-" + DAY + "\"").contains("id=\"jour-" + DAY.plusDays(1) + "\"");
    }

    @Test
    void the_removal_window_names_the_volunteer_and_changes_nothing() throws Exception {
        var anne = volunteers.volunteer();
        TestVolunteers.register(anne.browser(), DAY, "PREPARE_AND_SHARE.SIDES");
        var registration = activeRegistration(anne.id(), DAY);

        var window = volunteers.coordinator().browser().get("/admin/planning/supprimer?inscription=" + registration);

        assertThat(window.getStatus()).isEqualTo(200);
        assertThat(window.getContentAsString()).doesNotContain("<html").contains("Mer. 27 janv.")
                .contains("Anne Martin (" + anne.pseudo() + ")")
                .contains("Préparer les accompagnements et partager le dîner")
                .contains("Deux postes seront libérés : Accompagnements et Partager le dîner.")
                .contains("name=\"inscription\" value=\"" + registration + "\"").contains("name=\"_csrf\"")
                .contains("Annuler").contains("Supprimer");
        assertThat(active(anne.id())).isEqualTo(1);
    }

    @Test
    void removing_a_participation_returns_the_updated_day_and_is_audited() throws Exception {
        var anne = volunteers.volunteer();
        TestVolunteers.register(anne.browser(), DAY, "PREPARE_AND_SHARE.SIDES");
        var registration = activeRegistration(anne.id(), DAY);
        var coordinator = volunteers.coordinator();
        coordinator.browser().get("/admin/planning/supprimer?inscription=" + registration);

        var response = coordinator.browser().postHtmx("/admin/planning/supprimer", "inscription",
                registration.toString(), "jour", DAY.toString());

        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(card(response.getContentAsString(), DAY)).doesNotContain("Anne Martin")
                .contains(addLink(DAY, "SIDES")).contains("Participation supprimée.");
        assertThat(active(anne.id())).isZero();
        assertThat(audits(coordinator.id(), "REGISTRATION_CANCELLED")).isEqualTo(1);

        // Déjà supprimée (autre coordinateur, double clic) : la carte à jour, sans nouvelle ligne d'audit.
        var again = coordinator.browser().postHtmx("/admin/planning/supprimer", "inscription", registration.toString(),
                "jour", DAY.toString());
        assertThat(card(again.getContentAsString(), DAY)).contains(addLink(DAY, "SIDES"));
        assertThat(audits(coordinator.id(), "REGISTRATION_CANCELLED")).isEqualTo(1);
        assertThat(coordinator.browser().get("/admin/planning/supprimer?inscription=" + registration).getStatus())
                .isEqualTo(404);
    }

    @Test
    void the_removal_window_warns_when_someone_was_to_pick_the_meal_up() throws Exception {
        var anne = volunteers.volunteer();
        TestVolunteers.register(anne.browser(), DAY, "PREPARE_AT_HOME.MAIN_DISH");
        TestVolunteers.register(volunteers.volunteer().browser(), DAY, "PICK_UP_AND_SHARE");

        assertThat(volunteers.coordinator().browser()
                .get("/admin/planning/supprimer?inscription=" + activeRegistration(anne.id(), DAY)).getContentAsString())
                .contains("Une personne doit venir récupérer ce repas : prévenez-la.")
                .doesNotContain("Deux postes");
    }

    @Test
    void the_registration_window_offers_only_what_fills_the_clicked_place() throws Exception {
        var anne = volunteers.volunteer();
        var browser = volunteers.coordinator().browser();

        var night = browser.get("/admin/planning/inscrire?jour=" + DAY + "&poste=NIGHT").getContentAsString();
        assertThat(night).contains("Nuit, mer. 27 janv.").contains("<option value=\"" + anne.id() + "\"")
                .contains("type=\"hidden\" name=\"choix\" value=\"NIGHT_AND_DINNER\"").doesNotContain("type=\"radio\"")
                .contains("href=\"/admin/benevoles\"").contains("Si le bénévole n’est pas encore inscrit");

        // Sans repas à récupérer, partager le dîner demande de préparer un plat.
        var dinner = browser.get("/admin/planning/inscrire?jour=" + DAY + "&poste=DINNER_PRESENCE")
                .getContentAsString();
        assertThat(dinner).contains("value=\"PREPARE_AND_SHARE.MAIN_DISH\"").contains("value=\"PREPARE_AND_SHARE.SIDES\"")
                .doesNotContain("PICK_UP_AND_SHARE").doesNotContain("PREPARE_AT_HOME");

        // Avec un repas préparé chez soi, la récupération vient en premier, cochée.
        TestVolunteers.register(anne.browser(), DAY, "PREPARE_AT_HOME.MAIN_DISH");
        var pickup = browser.get("/admin/planning/inscrire?jour=" + DAY + "&poste=DINNER_PRESENCE")
                .getContentAsString();
        assertThat(pickup.indexOf("PICK_UP_AND_SHARE")).isNotNegative()
                .isLessThan(pickup.indexOf("PREPARE_AND_SHARE.SIDES"));
        assertThat(pickup).containsPattern("value=\"PICK_UP_AND_SHARE\"[^>]*checked")
                .doesNotContain("PREPARE_AND_SHARE.MAIN_DISH");

        assertThat(browser.get("/admin/planning/inscrire?jour=" + DAY + "&poste=MAIN_DISH").getStatus())
                .as("plus de place").isEqualTo(404);
        assertThat(browser.get("/admin/planning/inscrire?jour=" + DAY + "&poste=VAISSELLE").getStatus()).isEqualTo(404);
        assertThat(browser.get("/admin/planning/inscrire?jour=2030-01-01&poste=NIGHT").getStatus()).isEqualTo(404);
    }

    @Test
    void registering_a_volunteer_returns_the_updated_day_and_is_audited() throws Exception {
        var anne = volunteers.volunteer();
        var coordinator = volunteers.coordinator();
        coordinator.browser().get("/admin/planning/inscrire?jour=" + DAY + "&poste=NIGHT");

        var response = coordinator.browser().postHtmx("/admin/planning/inscrire", "jour", DAY.toString(), "poste",
                "NIGHT", "benevole", anne.id().toString(), "choix", "NIGHT_AND_DINNER");

        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(response.getHeader("HX-Retarget")).isNull();
        assertThat(card(response.getContentAsString(), DAY)).contains("Anne Martin")
                .contains(removeLink(activeRegistration(anne.id(), DAY))).contains("Bénévole inscrit.")
                // Le minimum est atteint, mais une deuxième personne peut passer la nuit.
                .contains(addLink(DAY, "NIGHT")).contains("2e personne");
        assertThat(audits(coordinator.id(), "REGISTRATION_CREATED")).isEqualTo(1);
    }

    @Test
    void a_second_night_volunteer_fills_the_night() throws Exception {
        TestVolunteers.register(volunteers.volunteer().browser(), DAY, "NIGHT_AND_DINNER");
        var bob = volunteers.volunteer();
        var browser = volunteers.coordinator().browser();
        browser.get("/admin/planning/inscrire?jour=" + DAY + "&poste=NIGHT");

        var response = browser.postHtmx("/admin/planning/inscrire", "jour", DAY.toString(), "poste", "NIGHT",
                "benevole", bob.id().toString(), "choix", "NIGHT_AND_DINNER");

        assertThat(card(response.getContentAsString(), DAY)).contains(removeLink(activeRegistration(bob.id(), DAY)))
                .doesNotContain(addLink(DAY, "NIGHT")).doesNotContain("2e personne");
    }

    @Test
    void a_refused_registration_stays_in_the_window_with_its_reason() throws Exception {
        var anne = volunteers.volunteer();
        TestVolunteers.register(anne.browser(), DAY, "NIGHT_AND_DINNER");
        var coordinator = volunteers.coordinator();
        coordinator.browser().get("/admin/planning/inscrire?jour=" + DAY + "&poste=NIGHT");

        var response = coordinator.browser().postHtmx("/admin/planning/inscrire", "jour", DAY.toString(), "poste",
                "NIGHT", "benevole", anne.id().toString(), "choix", "NIGHT_AND_DINNER");

        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(response.getHeader("HX-Retarget")).isEqualTo("#fenetre");
        assertThat(response.getHeader("HX-Reswap")).isEqualTo("innerHTML");
        var html = response.getContentAsString();
        assertThat(html).contains("Ce bénévole a déjà ce poste sur cette soirée.")
                .containsPattern("<option value=\"" + anne.id() + "\"[^>]*selected");
        // La carte derrière la fenêtre est remise à jour, au cas où un autre coordinateur l'aurait changée.
        assertThat(card(html, DAY)).contains("hx-swap-oob=\"true\"").contains("Anne Martin");
        assertThat(active(anne.id())).isEqualTo(1);
        assertThat(audits(coordinator.id(), "REGISTRATION_CREATED")).isZero();
    }

    @Test
    void what_is_past_is_shown_but_cannot_be_changed() throws Exception {
        var anne = volunteers.volunteer();
        TestVolunteers.register(anne.browser(), DAY.minusDays(1), "BREAKFAST");
        var registration = activeRegistration(anne.id(), DAY.minusDays(1));
        // Le 27 à midi : le petit-déjeuner du jour appartient à la soirée du 26, passée.
        clock.set(DAY.atTime(12, 0).atZone(ParisTime.ZONE).toInstant());
        var coordinator = volunteers.coordinator();

        var html = coordinator.browser().get("/admin/planning").getContentAsString();

        assertThat(html).doesNotContain("id=\"jour-" + DAY.minusDays(1) + "\"");
        assertThat(card(html, DAY)).contains("Anne Martin").doesNotContain(removeLink(registration))
                .contains(addLink(DAY, "NIGHT"));
        coordinator.browser().get("/admin/planning/inscrire?jour=" + DAY + "&poste=NIGHT");
        var response = coordinator.browser().postHtmx("/admin/planning/supprimer", "inscription",
                registration.toString(), "jour", DAY.toString());
        assertThat(response.getHeader("HX-Retarget")).isEqualTo("#fenetre");
        assertThat(response.getContentAsString()).contains("Anne Martin")
                .contains("son historique ne se modifie pas").doesNotContain("Participation supprimée.");
        assertThat(active(anne.id())).isEqualTo(1);
        assertThat(audits(coordinator.id(), "REGISTRATION_CANCELLED")).isZero();
    }

    @Test
    void a_volunteer_cannot_change_the_planning() throws Exception {
        var anne = volunteers.volunteer();
        TestVolunteers.register(anne.browser(), DAY, "NIGHT_AND_DINNER");
        var registration = activeRegistration(anne.id(), DAY);
        Browser browser = volunteers.volunteer().browser();
        browser.get("/mon-compte");

        assertThat(browser.get("/admin/planning").getStatus()).isEqualTo(403);
        assertThat(browser.postHtmx("/admin/planning/supprimer", "inscription", registration.toString(), "jour",
                DAY.toString()).getStatus()).isEqualTo(403);
        assertThat(active(anne.id())).isEqualTo(1);
    }
}
