package com.marcantoinemeunier.hiversolidaire.admin;

import static org.assertj.core.api.Assertions.assertThat;

import com.marcantoinemeunier.hiversolidaire.Browser;
import com.marcantoinemeunier.hiversolidaire.RecordingMagicLinkSender;
import com.marcantoinemeunier.hiversolidaire.TestClockAndMailConfiguration;
import com.marcantoinemeunier.hiversolidaire.TestCoordinatorEmails;
import com.marcantoinemeunier.hiversolidaire.TestVolunteers;
import com.marcantoinemeunier.hiversolidaire.TestcontainersConfiguration;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

/**
 * Exports (§6, §8) : tableau de la période à l'écran (page et fragment htmx, non audités), page imprimable et CSV
 * (POST audités) ; prochaine semaine par défaut, 31 jours au plus.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import({TestcontainersConfiguration.class, TestClockAndMailConfiguration.class})
@ExtendWith(OutputCaptureExtension.class)
class ExportTest {

    /** Mardi 5 et samedi 9 janvier 2027 : la semaine de l'horloge de test (lundi 4). NEXT : la semaine suivante. */
    private static final LocalDate SOON = LocalDate.of(2027, 1, 5);
    private static final LocalDate WEEKEND = LocalDate.of(2027, 1, 9);
    private static final LocalDate NEXT = LocalDate.of(2027, 1, 12);
    private static final LocalDate LATER = LocalDate.of(2027, 2, 24);

    @Autowired
    MockMvc mockMvc;

    @Autowired
    RecordingMagicLinkSender sender;

    @Autowired
    TestCoordinatorEmails coordinators;

    @Autowired
    JdbcTemplate jdbc;

    TestVolunteers volunteers;

    @BeforeEach
    void setUp() {
        volunteers = new TestVolunteers(mockMvc, sender, coordinators, jdbc);
    }

    @AfterEach
    void clean() {
        jdbc.update("UPDATE season SET export_text = NULL");
        // Un petit-déjeuner inscrit depuis la journée D appartient à la soirée D-1 (ADR-0009) : on nettoie les deux.
        for (var date : new LocalDate[] {SOON, WEEKEND.minusDays(1), WEEKEND, NEXT, LATER}) {
            jdbc.update("DELETE FROM coordinator_alert WHERE evening_id = (SELECT id FROM evening WHERE evening_date = ?)",
                    date);
            jdbc.update("DELETE FROM registration WHERE evening_id = (SELECT id FROM evening WHERE evening_date = ?)",
                    date);
        }
    }

    private int audits(UUID coordinatorId, String action) {
        return jdbc.queryForObject("SELECT count(*) FROM audit_log WHERE coordinator_id = ? AND action = ?",
                Integer.class, coordinatorId, action);
    }

    /** Bénévole sans e-mail au nom qui ressemble à une formule de tableur. */
    private UUID formulaVolunteer(String pseudo) {
        var id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO volunteer (id, last_name, first_name, phone, pseudo, profile_completed_at, reviewed_at)
                VALUES (?, '=HYPERLINK("http://example.org")', '@Anne', '+33600000009', ?, now(), now())
                """, id, pseudo);
        return id;
    }

    @Test
    void the_csv_contains_the_registrations_of_the_period_with_formulas_neutralised(CapturedOutput output)
            throws Exception {
        var anne = volunteers.volunteer();
        TestVolunteers.register(anne.browser(), SOON, "NIGHT_AND_DINNER");
        TestVolunteers.register(anne.browser(), LATER, "BREAKFAST");
        var coordinator = volunteers.coordinator();
        var browser = coordinator.browser();
        var pseudo = Browser.uniquePseudo();
        var formula = formulaVolunteer(pseudo);
        browser.get("/admin/inscriptions/nouvelle?jour=" + WEEKEND + "&benevole=" + formula + "&choix=BREAKFAST");
        browser.post("/admin/inscriptions/nouvelle", "jour", WEEKEND.toString(), "benevole", formula.toString(), "choix",
                "BREAKFAST");
        browser.get("/admin/exports");

        var response = browser.post("/admin/exports/inscriptions.csv", "du", "2027-01-04", "au", "2027-01-10");

        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(response.getContentType()).startsWith("text/csv");
        assertThat(response.getHeader("Content-Disposition")).startsWith("attachment")
                .contains("inscriptions-2027-01-04-2027-01-10.csv");
        assertThat(response.getHeader("Cache-Control")).contains("no-store");
        var csv = response.getContentAsString(StandardCharsets.UTF_8);
        assertThat(csv).startsWith("﻿\"Jour\";\"Activité\"")
                .contains("\"2027-01-05\";\"Dîner et nuit\";\"Passer la nuit et partager le dîner\";\"Martin\";\"Anne\";\""
                        + anne.pseudo() + "\";\"'+33600000001\";\"" + anne.email() + "\"")
                .contains("\"'=HYPERLINK(\"\"http://example.org\"\")\";\"'@Anne\"")
                // Hors période : le petit-déjeuner du 25 février.
                .doesNotContain("2027-02-25");
        assertThat(audits(coordinator.id(), "REGISTRATIONS_EXPORTED")).isEqualTo(1);
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM audit_log WHERE coordinator_id = ? AND action = 'REGISTRATIONS_EXPORTED'
                    AND period_from = DATE '2027-01-04' AND period_to = DATE '2027-01-10'
                """, Integer.class, coordinator.id())).isEqualTo(1);
        assertThat(output.getAll()).doesNotContain(anne.email()).doesNotContain("HYPERLINK");
    }


    @Test
    void the_page_shows_the_next_week_with_contact_details_without_audit(CapturedOutput output) throws Exception {
        var anne = volunteers.volunteer();
        TestVolunteers.register(anne.browser(), NEXT, "NIGHT_AND_DINNER");
        var coordinator = volunteers.coordinator();

        var response = coordinator.browser().get("/admin/exports");

        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(response.getContentAsString())
                .contains("value=\"2027-01-11\"").contains("value=\"2027-01-17\"")
                .contains("Ouvrir la page imprimable").contains("Exporter au format CSV").contains("Afficher")
                .contains("11 janvier").contains("17 janvier").doesNotContain("10 janvier").doesNotContain("18 janvier")
                .contains("Anne Martin").contains("06 00 00 00 01").contains(anne.email())
                .contains("class=\"calendrier\"").doesNotContain("class=\"liste-jour\"")
                .contains("images/icones.svg#poste-BREAKFAST")
                .contains("hx-get=\"/admin/exports/tableau\"")
                .contains("src=\"/js/htmx-2.0.4.min.js\"").contains("src=\"/js/exports.js\"");
        assertThat(audits(coordinator.id(), "PRINTABLE_PLANNING_VIEWED")).isZero();
        assertThat(audits(coordinator.id(), "REGISTRATIONS_EXPORTED")).isZero();
        assertThat(output.getAll()).doesNotContain(anne.email());
    }

    @Test
    void the_page_shows_the_chosen_period_and_keeps_it_for_the_exports() throws Exception {
        var browser = volunteers.coordinator().browser();

        var html = browser.get("/admin/exports?du=2027-01-06&au=2027-01-08").getContentAsString();

        assertThat(html).contains("6 janvier").contains("8 janvier").doesNotContain("5 janvier")
                .doesNotContain("9 janvier")
                .contains("type=\"hidden\" name=\"du\" value=\"2027-01-06\"")
                .contains("type=\"hidden\" name=\"au\" value=\"2027-01-08\"");
    }

    @Test
    void the_fragment_contains_the_table_with_emails_and_the_export_buttons_for_the_period() throws Exception {
        var anne = volunteers.volunteer();
        TestVolunteers.register(anne.browser(), SOON, "NIGHT_AND_DINNER");
        var browser = volunteers.coordinator().browser();
        var pseudo = Browser.uniquePseudo();
        var noEmail = formulaVolunteer(pseudo);
        browser.get("/admin/inscriptions/nouvelle?jour=" + WEEKEND + "&benevole=" + noEmail + "&choix=BREAKFAST");
        browser.post("/admin/inscriptions/nouvelle", "jour", WEEKEND.toString(), "benevole", noEmail.toString(), "choix",
                "BREAKFAST");

        var response = browser.get("/admin/exports/tableau?du=2027-01-05&au=2027-01-09&affichage=liste");

        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(response.getContentAsString()).doesNotContain("<html").doesNotContain("<header")
                .contains("Anne Martin").contains(anne.pseudo()).contains(anne.email())
                .contains(pseudo).contains("Sans e-mail")
                .contains("hx-swap-oob=\"true\"").contains("name=\"_csrf\"")
                .contains("type=\"hidden\" name=\"du\" value=\"2027-01-05\"")
                .contains("type=\"hidden\" name=\"au\" value=\"2027-01-09\"")
                .doesNotContain("disabled");
    }

    @Test
    void an_invalid_period_gives_a_clear_message_on_the_page_and_in_the_fragment() throws Exception {
        var anne = volunteers.volunteer();
        TestVolunteers.register(anne.browser(), SOON, "NIGHT_AND_DINNER");
        var browser = volunteers.coordinator().browser();
        var cases = new String[][] {
                {"du=2027-01-10&au=2027-01-04", "« Au » doit tomber le même jour que « Du » ou après."},
                {"du=2027-01-01&au=2027-03-01", "La période ne peut pas dépasser 31 jours."},
                {"du=hier&au=2027-01-04", "Indiquez deux dates valides."},
                {"du=&au=", "Indiquez deux dates valides."}};

        for (var c : cases) {
            for (var path : new String[] {"/admin/exports?", "/admin/exports/tableau?"}) {
                var response = browser.get(path + c[0]);

                assertThat(response.getStatus()).as(path + c[0]).isEqualTo(200);
                assertThat(response.getContentAsString()).as(path + c[0]).contains(c[1]).contains("disabled");
                // Ni planning ni adresses de la période ; seul le choix du référent cherche parmi tous les e-mails.
                assertThat(response.getContentAsString().replaceAll("(?s)<select id=\"referent\".*?</select>", ""))
                        .as(path + c[0]).doesNotContain(anne.email());
            }
        }
        // Les champs gardent ce qui a été saisi.
        assertThat(browser.get("/admin/exports?du=2027-01-10&au=2027-01-04").getContentAsString())
                .contains("value=\"2027-01-10\"").contains("value=\"2027-01-04\"");
    }

    @Test
    void an_invalid_period_is_refused_without_audit() throws Exception {
        var coordinator = volunteers.coordinator();
        var browser = coordinator.browser();

        for (var path : new String[] {"/admin/exports/inscriptions.csv", "/admin/exports/impression"}) {
            browser.get("/admin/exports");
            var inverted = browser.post(path, "du", "2027-01-10", "au", "2027-01-04");
            assertThat(inverted.getStatus()).as(path).isEqualTo(400);
            assertThat(inverted.getContentAsString()).as(path).contains("« Au » doit tomber le même jour");
            browser.get("/admin/exports");
            var tooLong = browser.post(path, "du", "2027-01-01", "au", "2027-02-01");
            assertThat(tooLong.getStatus()).as(path).isEqualTo(400);
            assertThat(tooLong.getContentAsString()).as(path).contains("31 jours");
            browser.get("/admin/exports");
            assertThat(browser.post(path, "du", "hier", "au", "2027-01-04").getStatus()).as(path).isEqualTo(400);
            browser.get("/admin/exports");
            assertThat(browser.post(path).getStatus()).as(path).isEqualTo(400);
        }
        assertThat(audits(coordinator.id(), "REGISTRATIONS_EXPORTED")).isZero();
        assertThat(audits(coordinator.id(), "PRINTABLE_PLANNING_VIEWED")).isZero();
    }

    @Test
    void the_csv_accepts_31_days() throws Exception {
        var browser = volunteers.coordinator().browser();
        browser.get("/admin/exports");

        assertThat(browser.post("/admin/exports/inscriptions.csv", "du", "2027-01-01", "au", "2027-01-31").getStatus())
                .isEqualTo(200);
    }

    @Test
    void exports_are_not_available_by_get() throws Exception {
        var browser = volunteers.coordinator().browser();

        assertThat(browser.get("/admin/exports/inscriptions.csv?du=2027-01-04&au=2027-01-10").getStatus())
                .isIn(403, 404, 405);
        assertThat(browser.get("/admin/exports/impression?du=2027-01-04&au=2027-01-10").getStatus())
                .isIn(403, 404, 405);
    }

    @Test
    void the_printable_planning_shows_the_chosen_period_with_contact_details() throws Exception {
        var anne = volunteers.volunteer();
        TestVolunteers.register(anne.browser(), SOON, "NIGHT_AND_DINNER");
        var coordinator = volunteers.coordinator();
        var browser = coordinator.browser();
        browser.get("/admin/exports");

        var response = browser.post("/admin/exports/impression", "du", "2027-01-05", "au", "2027-01-06");

        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(response.getContentAsString()).contains("Planning du 05 janvier au 06 janvier")
                .contains("5 janvier").contains("6 janvier").doesNotContain("7 janvier")
                .doesNotContain("4 janvier")
                .contains("Anne Martin").contains("06 00 00 00 01").contains(emailInCalendar(anne.email()))
                .contains("place à pourvoir")
                .doesNotContain("htmx");
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM audit_log WHERE coordinator_id = ? AND action = 'PRINTABLE_PLANNING_VIEWED'
                    AND period_from = DATE '2027-01-05' AND period_to = DATE '2027-01-06'
                """, Integer.class, coordinator.id())).isEqualTo(1);
    }

    /** Dans le calendrier, l'adresse peut passer à la ligne avant l'arobase. */
    private static String emailInCalendar(String email) {
        return email.replace("@", "<wbr>@");
    }

    private static String section(String html, String start, String end) {
        var from = html.indexOf(start);
        assertThat(from).as(start).isNotNegative();
        return html.substring(from, html.indexOf(end, from));
    }

    @Test
    void the_emails_of_the_period_are_listed_once_each_separated_by_semicolons() throws Exception {
        var anne = volunteers.volunteer();
        TestVolunteers.register(anne.browser(), SOON, "NIGHT_AND_DINNER");
        TestVolunteers.register(anne.browser(), WEEKEND, "NIGHT_AND_DINNER");
        var paul = volunteers.volunteer();
        TestVolunteers.register(paul.browser(), SOON, "NIGHT_AND_DINNER");
        var outside = volunteers.volunteer();
        TestVolunteers.register(outside.browser(), NEXT, "NIGHT_AND_DINNER");
        var browser = volunteers.coordinator().browser();
        var noEmail = formulaVolunteer(Browser.uniquePseudo());
        browser.get("/admin/inscriptions/nouvelle?jour=" + WEEKEND + "&benevole=" + noEmail + "&choix=BREAKFAST");
        browser.post("/admin/inscriptions/nouvelle", "jour", WEEKEND.toString(), "benevole", noEmail.toString(), "choix",
                "BREAKFAST");

        for (var path : new String[] {"/admin/exports", "/admin/exports/tableau"}) {
            var html = browser.get(path + "?du=2027-01-05&au=2027-01-09").getContentAsString();
            var field = section(html, "<div id=\"emails-periode\"", "</div>");

            assertThat(field).as(path)
                    .contains("value=\"" + Stream.of(anne.email(), paul.email()).sorted()
                            .collect(Collectors.joining("; ")) + "\"")
                    .contains("(2, 1 bénévole sans e-mail)")
                    .doesNotContain(outside.email()).doesNotContain(" name=");
        }
    }

    @Test
    void the_referent_is_shown_on_the_page_the_fragment_and_the_printable_page_without_being_stored() throws Exception {
        var anne = volunteers.volunteer();
        var id = anne.id().toString();
        var browser = volunteers.coordinator().browser();
        var query = "?du=2027-01-04&au=2027-01-10&referent=" + id;

        for (var display : new String[] {"calendrier", "liste"}) {
            browser.get("/admin/exports");
            for (var html : new String[] {
                    browser.get("/admin/exports" + query + "&affichage=" + display).getContentAsString(),
                    browser.get("/admin/exports/tableau" + query + "&affichage=" + display).getContentAsString(),
                    printed(browser, display, id)}) {
                assertThat(section(html, "<section class=\"referent\"", "</section>")).as(display)
                        .contains("Référent pour la période du 04 janvier au 10 janvier")
                        .contains("Anne Martin").contains("06 00 00 00 01").contains(anne.email());
            }
        }
        // Rien n'est gardé d'une visite à l'autre.
        assertThat(browser.get("/admin/exports").getContentAsString()).doesNotContain("<section class=\"referent\"");
    }

    /** Sinon Cloudflare remplace les adresses par « [email protected] », jusque dans l'image PNG (SecurityConfig). */
    @Test
    void the_proxy_may_neither_rewrite_nor_store_the_pages_that_show_emails() throws Exception {
        var browser = volunteers.coordinator().browser();
        browser.get("/admin/exports");
        var printable = browser.post("/admin/exports/impression", "du", "2027-01-04", "au", "2027-01-10");

        for (var response : List.of(browser.get("/admin/exports"), browser.get("/admin/exports/tableau"), printable,
                browser.get("/admin/benevoles"))) {
            assertThat(response.getStatus()).isEqualTo(200);
            assertThat(response.getHeaders("Cache-Control")).singleElement().asString()
                    .contains("no-store").contains("no-transform");
        }
    }

    private String printed(Browser browser, String display, String referent) throws Exception {
        browser.get("/admin/exports");
        return browser.post("/admin/exports/impression", "du", "2027-01-04", "au", "2027-01-10", "affichage", display,
                "referent", referent).getContentAsString();
    }

    @Test
    void an_unknown_or_malformed_referent_is_ignored() throws Exception {
        var browser = volunteers.coordinator().browser();

        for (var referent : new String[] {"", "inconnu", UUID.randomUUID().toString(), "%3Cscript%3E"}) {
            var response = browser.get("/admin/exports?referent=" + referent);

            assertThat(response.getStatus()).as(referent).isEqualTo(200);
            assertThat(response.getContentAsString()).as(referent).doesNotContain("<section class=\"referent\"")
                    .doesNotContain("inconnu").doesNotContain("<script>");
        }
    }

    @Test
    void the_printable_page_follows_the_chosen_display_and_never_lists_the_emails_field() throws Exception {
        var browser = volunteers.coordinator().browser();

        assertThat(printed(browser, "calendrier", "")).contains("impression--calendrier")
                .contains("class=\"calendrier\"").doesNotContain("class=\"liste-jour\"")
                .doesNotContain("emails-periode");
        assertThat(printed(browser, "liste", "")).contains("impression--liste")
                .contains("class=\"liste-jour\"").doesNotContain("class=\"calendrier\"")
                .doesNotContain("emails-periode");
        // Valeur inconnue : le calendrier.
        assertThat(printed(browser, "autre", "")).contains("impression--calendrier");
    }

    @Test
    void two_weeks_make_one_calendar_on_screen_and_two_on_paper() throws Exception {
        var browser = volunteers.coordinator().browser();
        browser.get("/admin/exports");

        var screen = browser.get("/admin/exports?du=2027-01-04&au=2027-01-17").getContentAsString();
        browser.get("/admin/exports");
        var paper = browser.post("/admin/exports/impression", "du", "2027-01-04", "au", "2027-01-17")
                .getContentAsString();

        assertThat(screen.split("class=\"calendrier\"", -1)).hasSize(2);
        assertThat(paper.split("class=\"calendrier\"", -1)).hasSize(3);
    }

    @Test
    void the_next_week_button_is_hidden_only_when_that_week_is_shown() throws Exception {
        var browser = volunteers.coordinator().browser();

        assertThat(section(browser.get("/admin/exports").getContentAsString(), "<a id=\"prochaine-semaine\"", ">"))
                .contains("hidden");
        for (var dates : new String[] {"du=2027-01-04&au=2027-01-10", "du=2027-01-10&au=2027-01-04"}) {
            assertThat(section(browser.get("/admin/exports/tableau?" + dates + "&affichage=liste").getContentAsString(),
                    "<a id=\"prochaine-semaine\"", ">"))
                    .doesNotContain("hidden").contains("du=2027-01-11").contains("au=2027-01-17")
                    .contains("affichage=liste");
        }
    }

    private String savedText() {
        return jdbc.queryForObject("SELECT max(export_text) FROM season", String.class);
    }

    @Test
    void the_text_is_saved_prefilled_and_printed_above_the_referent(CapturedOutput output) throws Exception {
        var anne = volunteers.volunteer();
        var coordinator = volunteers.coordinator();
        var browser = coordinator.browser();
        browser.get("/admin/exports");

        var response = browser.post("/admin/exports/texte", "texte", "Clé au <b>local</b>\r\nMerci à tous", "du",
                "2027-01-04", "au", "2027-01-10", "affichage", "liste");

        assertThat(response.getStatus()).isEqualTo(302);
        assertThat(response.getRedirectedUrl()).startsWith("/admin/exports?").contains("du=2027-01-04")
                .contains("au=2027-01-10").contains("affichage=liste").doesNotContain("local");
        var escaped = "Clé au &lt;b&gt;local&lt;/b&gt;\nMerci à tous";
        // Un autre coordinateur retrouve le texte, quelle que soit la semaine.
        var other = volunteers.coordinator().browser();
        for (var path : new String[] {"/admin/exports", "/admin/exports?du=2027-02-01&au=2027-02-07"}) {
            assertThat(section(other.get(path).getContentAsString(), "<textarea id=\"texte\"", "</textarea>")).as(path)
                    .endsWith(">" + escaped).contains("rows=\"3\"").contains("maxlength=\"500\"");
        }
        for (var display : new String[] {"calendrier", "liste"}) {
            var html = printed(browser, display, anne.id().toString());
            assertThat(html).as(display).contains("<p class=\"texte-libre\">" + escaped + "</p>");
            assertThat(html.indexOf("texte-libre")).isLessThan(html.indexOf("<section class=\"referent\""));
        }
        assertThat(audits(coordinator.id(), "EXPORT_TEXT_UPDATED")).isEqualTo(1);
        assertThat(output.getAll()).doesNotContain("Merci à tous");
    }

    @Test
    void htmx_gets_a_confirmation_and_the_same_text_is_not_audited_again() throws Exception {
        var coordinator = volunteers.coordinator();
        var browser = coordinator.browser();

        for (int i = 0; i < 2; i++) {
            browser.get("/admin/exports");
            var response = browser.postHtmx("/admin/exports/texte", "texte", "Bonjour");
            assertThat(response.getStatus()).isEqualTo(200);
            assertThat(response.getContentAsString().strip()).isEqualTo("Enregistré");
        }

        assertThat(savedText()).isEqualTo("Bonjour");
        assertThat(audits(coordinator.id(), "EXPORT_TEXT_UPDATED")).isEqualTo(1);
    }

    @Test
    void a_text_changed_just_before_printing_is_saved_and_printed() throws Exception {
        var browser = volunteers.coordinator().browser();
        browser.get("/admin/exports");

        var html = browser.post("/admin/exports/impression", "du", "2027-01-04", "au", "2027-01-10", "texte",
                "Dernière minute").getContentAsString();

        assertThat(html).contains("<p class=\"texte-libre\">Dernière minute</p>");
        assertThat(savedText()).isEqualTo("Dernière minute");
        // Sans texte dans la demande, celui qui est enregistré reste.
        assertThat(printed(browser, "calendrier", "")).contains("Dernière minute");
    }

    @Test
    void an_emptied_text_is_no_longer_printed_and_a_too_long_one_is_refused() throws Exception {
        var coordinator = volunteers.coordinator();
        var browser = coordinator.browser();
        browser.get("/admin/exports");
        browser.post("/admin/exports/texte", "texte", "Bonjour");
        browser.get("/admin/exports");

        assertThat(browser.post("/admin/exports/texte", "texte", "a".repeat(501)).getStatus()).isEqualTo(400);
        assertThat(savedText()).isEqualTo("Bonjour");

        browser.get("/admin/exports");
        browser.post("/admin/exports/texte", "texte", "  ");
        assertThat(savedText()).isNull();
        assertThat(printed(browser, "calendrier", "")).doesNotContain("texte-libre");
        assertThat(audits(coordinator.id(), "EXPORT_TEXT_UPDATED")).isEqualTo(2);
    }
}
