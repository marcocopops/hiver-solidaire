package com.marcantoinemeunier.hiversolidaire.notification;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.mail.Multipart;
import jakarta.mail.Part;
import jakarta.mail.internet.MimeMessage;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.context.support.ResourceBundleMessageSource;
import org.springframework.mail.javamail.JavaMailSenderImpl;

/** Le lien de connexion part en texte brut et en HTML, avec un bouton et le lien en clair dessous. */
class SmtpMagicLinkSenderTest {

    private static final URI LINK = URI.create("https://localhost:8080/login/ott?token=abc&jour=2027-01-04");

    @Test
    void the_link_is_sent_as_a_button_and_in_plain_text() throws Exception {
        var sent = new CompletableFuture<MimeMessage>();
        var mailSender = new JavaMailSenderImpl() {
            @Override
            public void send(MimeMessage... messages) {
                sent.complete(messages[0]);
            }
        };
        var sender = new SmtpMagicLinkSender(mailSender, new MailRenderer(messages()),
                "Hiver Solidaire <hiver-solidaire@example.org>");

        sender.send("benevole@example.org", LINK);
        var message = sent.get(5, TimeUnit.SECONDS);
        sender.destroy();
        message.saveChanges();

        assertThat(message.getSubject()).isEqualTo("Votre lien de connexion — Hiver Solidaire");
        assertThat(message.getAllRecipients()).extracting(Object::toString).containsExactly("benevole@example.org");
        var parts = new ArrayList<Part>();
        collect(message, parts);
        var text = content(parts, "text/plain");
        var html = content(parts, "text/html");
        assertThat(text).contains("Pour continuer votre navigation sur le site d’Hiver Solidaire, cliquez sur le lien")
                .contains(LINK.toString());
        var escapedLink = LINK.toString().replace("&", "&amp;");
        assertThat(html).contains("href=\"" + escapedLink + "\"").contains(">Me connecter</a>")
                .contains("background-color: #b45309")
                .contains("Si le bouton ne fonctionne pas").contains(">" + escapedLink + "</a>");
    }

    private static ResourceBundleMessageSource messages() {
        var source = new ResourceBundleMessageSource();
        source.setBasename("messages");
        source.setDefaultEncoding(StandardCharsets.UTF_8.name());
        source.setFallbackToSystemLocale(false);
        return source;
    }

    private static void collect(Part part, List<Part> parts) throws Exception {
        if (part.isMimeType("multipart/*")) {
            var multipart = (Multipart) part.getContent();
            for (int i = 0; i < multipart.getCount(); i++) {
                collect(multipart.getBodyPart(i), parts);
            }
        } else {
            parts.add(part);
        }
    }

    private static String content(List<Part> parts, String type) throws Exception {
        for (var part : parts) {
            if (part.isMimeType(type)) {
                return (String) part.getContent();
            }
        }
        throw new AssertionError("No " + type + " part");
    }
}
