package com.marcantoinemeunier.hiversolidaire.notification;

import jakarta.mail.MessagingException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;

/**
 * Envoi du lien par SMTP (Mailpit en développement), en texte brut et en HTML avec un bouton
 * ({@code templates/mail/lien-connexion.*}). L'envoi part sur deux fils dédiés avec une file bornée :
 * la requête n'attend jamais le serveur SMTP, et une rafale au-delà de la file est abandonnée (journalisée sans
 * adresse) plutôt que de bloquer l'appli. Les limites par IP et par adresse rendent ce cas exceptionnel.
 */
class SmtpMagicLinkSender implements MagicLinkSender, DisposableBean {

    private static final Logger LOG = LoggerFactory.getLogger(SmtpMagicLinkSender.class);

    private final JavaMailSender mailSender;
    private final MailRenderer renderer;
    private final String from;
    private final ThreadPoolExecutor executor = new ThreadPoolExecutor(2, 2, 0, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(200), Thread.ofVirtual().name("magic-link-mail-", 0).factory(),
            (task, pool) -> LOG.warn("Magic link e-mail dropped: send queue is full"));

    SmtpMagicLinkSender(JavaMailSender mailSender, MailRenderer renderer, String from) {
        this.mailSender = mailSender;
        this.renderer = renderer;
        this.from = from;
    }

    @Override
    public boolean available() {
        return true;
    }

    @Override
    public void send(String email, URI link) {
        var rendered = renderer.render("lien-connexion", "mail.magicLink.subject", null, Map.of("link", link.toString()));
        var message = mailSender.createMimeMessage();
        try {
            var helper = new MimeMessageHelper(message, true, StandardCharsets.UTF_8.name());
            helper.setFrom(from);
            helper.setTo(email);
            helper.setSubject(rendered.subject());
            helper.setText(rendered.text(), rendered.html());
        } catch (MessagingException e) {
            // Seule la classe de l'exception : son message peut contenir l'adresse du destinataire.
            LOG.warn("Magic link e-mail could not be prepared ({})", e.getClass().getSimpleName());
            return;
        }
        executor.execute(() -> {
            try {
                mailSender.send(message);
            } catch (RuntimeException e) {
                // Seule la classe de l'exception : son message peut contenir l'adresse du destinataire. Rien ne
                // remonte au gestionnaire par défaut du fil, qui imprimerait ce message.
                LOG.warn("Magic link e-mail could not be sent ({})", e.getClass().getSimpleName());
            }
        });
    }

    @Override
    public void destroy() throws InterruptedException {
        executor.shutdown();
        executor.awaitTermination(10, TimeUnit.SECONDS);
    }
}
