package com.marcantoinemeunier.hiversolidaire.auth;

import static org.assertj.core.api.Assertions.assertThat;

import com.marcantoinemeunier.hiversolidaire.Browser;
import com.marcantoinemeunier.hiversolidaire.RecordingMagicLinkSender;
import com.marcantoinemeunier.hiversolidaire.TestClockAndMailConfiguration;
import com.marcantoinemeunier.hiversolidaire.TestCoordinatorEmails;
import com.marcantoinemeunier.hiversolidaire.TestVolunteers;
import com.marcantoinemeunier.hiversolidaire.TestcontainersConfiguration;
import java.util.regex.Pattern;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

/** Après la connexion, retour à la page d'où vient « Me connecter » (cahier des charges §6). */
@SpringBootTest
@AutoConfigureMockMvc
@Import({TestcontainersConfiguration.class, TestClockAndMailConfiguration.class})
class SignInReturnTest {

    private static final String DAY = "2027-01-13";
    private static final Pattern SIGN_IN_LINK = Pattern.compile("href=\"(/connexion[^\"]*)\"");
    private static final Pattern RETURN_FIELD = Pattern.compile("name=\"retour\" value=\"([^\"]*)\"");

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

    /** Valeur du champ caché {@code retour} de la page, ou {@code null} : ce que le formulaire enverrait. */
    private static String returnField(String html) {
        var matcher = RETURN_FIELD.matcher(html);
        return matcher.find() ? matcher.group(1) : null;
    }

    private static String signInLink(String html) {
        var matcher = SIGN_IN_LINK.matcher(html);
        assertThat(matcher.find()).as("entrée « Me connecter »").isTrue();
        return matcher.group(1);
    }

    /**
     * Le vrai parcours depuis une page publique, lien ouvert sur un autre appareil. Chaque formulaire n'envoie que ce
     * que sa page contient. {@code phone} est l'appareil qui se connecte.
     */
    private MockHttpServletResponse signInFrom(String page, String email, Browser phone) throws Exception {
        var computer = new Browser(mockMvc);
        var form = computer.get(signInLink(computer.get(page).getContentAsString())).getContentAsString();
        var sentReturn = returnField(form);
        if (sentReturn == null) {
            computer.requestLink(email);
        } else {
            computer.requestLink(email, "retour", sentReturn);
        }
        var link = sender.lastSentTo(email).orElseThrow();
        var confirmation = phone.get(link.link().getRawPath() + "?" + link.link().getRawQuery()).getContentAsString();
        var confirmedReturn = returnField(confirmation);
        return confirmedReturn == null
                ? phone.post("/login/ott", "token", link.token())
                : phone.post("/login/ott", "token", link.token(), "retour", confirmedReturn);
    }

    @ParameterizedTest
    @CsvSource({
        "/, /",
        "/planning, /planning",
        "/planning?filtre=a-completer, /planning?filtre=a-completer",
        "/planning?filtre=inconnu, /planning",
        "/inscription?jour=" + DAY + ", /planning",
        "/donnees-personnelles, /donnees-personnelles",
        // Pas de page où revenir : « Mes inscriptions ».
        "/compte-supprime, /mes-inscriptions"})
    void a_volunteer_returns_to_the_page_they_signed_in_from_on_another_device(String page, String landing)
            throws Exception {
        var email = volunteers.volunteer().email();
        var phone = new Browser(mockMvc);

        assertThat(signInFrom(page, email, phone).getRedirectedUrl()).isEqualTo(landing);
        assertThat(phone.get(landing).getStatus()).isEqualTo(200);
    }

    @Test
    void a_coordinator_returns_to_the_home_page_and_can_open_the_back_office() throws Exception {
        var email = volunteers.coordinator().email();
        var phone = new Browser(mockMvc);

        assertThat(signInFrom("/", email, phone).getRedirectedUrl()).isEqualTo("/");
        assertThat(phone.get("/").getContentAsString()).contains("href=\"/admin\"");
        assertThat(phone.get("/admin").getStatus()).isEqualTo(200);
    }

    @Test
    void a_new_volunteer_returns_after_the_profile_even_when_it_is_first_refused() throws Exception {
        var phone = new Browser(mockMvc);
        var login = signInFrom("/", Browser.uniqueEmail(), phone);
        assertThat(login.getRedirectedUrl()).isEqualTo("/profil?retour=accueil");

        var profile = phone.get(login.getRedirectedUrl()).getContentAsString();
        assertThat(returnField(profile)).isEqualTo("accueil");
        var refused = phone.post("/profil", "pseudo", Browser.uniquePseudo(), "lastName", "", "firstName", "Anne",
                "phone", "0600000001", "retour", "accueil");
        assertThat(refused.getStatus()).isEqualTo(200);
        assertThat(returnField(refused.getContentAsString())).isEqualTo("accueil");

        var saved = phone.post("/profil", "pseudo", Browser.uniquePseudo(), "lastName", "Martin", "firstName", "Anne",
                "phone", "0600000001", "retour", "accueil");
        assertThat(saved.getRedirectedUrl()).isEqualTo("/");
        // Profil déjà rempli (retour arrière du navigateur) : même suite.
        assertThat(phone.get("/profil?retour=accueil").getRedirectedUrl()).isEqualTo("/");
    }

    @Test
    void the_return_is_kept_when_the_link_request_is_refused() throws Exception {
        var browser = new Browser(mockMvc);
        browser.get("/connexion?retour=planning");

        var refused = browser.requestLink("pas-une-adresse", "retour", "planning").getContentAsString();

        assertThat(returnField(refused)).isEqualTo("planning");
    }

    @Test
    void a_pending_registration_comes_before_the_return() throws Exception {
        var email = volunteers.volunteer().email();
        var browser = new Browser(mockMvc);
        browser.get("/connexion");
        browser.requestLink(email, "jour", DAY, "choix", "BREAKFAST", "retour", "accueil");
        var token = sender.lastSentTo(email).orElseThrow().token();
        browser.get("/login/ott?token=" + token);

        assertThat(browser.post("/login/ott", "token", token, "jour", DAY, "choix", "BREAKFAST", "retour", "accueil")
                .getRedirectedUrl()).isEqualTo("/inscription/confirmer?jour=" + DAY + "&choix=BREAKFAST");
    }

    @ParameterizedTest
    @ValueSource(strings = {"https://evil.example.org", "//evil.example.org", "/\\evil.example.org", "/admin",
            "javascript:alert(1)", "inconnu"})
    void an_unknown_return_is_never_followed_nor_copied(String value) throws Exception {
        var email = volunteers.volunteer().email();
        var browser = new Browser(mockMvc);
        var form = browser.perform(MockMvcRequestBuilders
                .get("/connexion").param("retour", value)).getContentAsString();
        assertThat(returnField(form)).isNull();

        browser.requestLink(email, "retour", value);
        var link = sender.lastSentTo(email).orElseThrow();
        assertThat(link.link().getRawQuery()).doesNotContain("retour");

        var confirmation = browser.perform(MockMvcRequestBuilders
                .get("/login/ott").param("token", link.token()).param("retour", value)).getContentAsString();
        assertThat(returnField(confirmation)).isNull();
        assertThat(browser.post("/login/ott", "token", link.token(), "retour", value).getRedirectedUrl())
                .isEqualTo("/mes-inscriptions");
    }

    @Test
    void the_confirmation_page_has_its_own_title_and_keeps_the_button_named_in_the_email() throws Exception {
        var email = Browser.uniqueEmail();
        var browser = new Browser(mockMvc);
        assertThat(browser.get("/connexion").getContentAsString()).contains("<h1>Me connecter</h1>");
        browser.requestLink(email);

        var page = browser.get("/login/ott?token=" + sender.lastSentTo(email).orElseThrow().token())
                .getContentAsString();

        assertThat(page).contains("<h1>Confirmer la connexion</h1>").doesNotContain("<h1>Me connecter</h1>")
                .containsPattern("<button[^>]*>Me connecter</button>");
    }
}
