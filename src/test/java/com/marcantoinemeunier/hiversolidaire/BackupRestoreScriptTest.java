package com.marcantoinemeunier.hiversolidaire;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.MethodOrderer.OrderAnnotation;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.TestInstance.Lifecycle;
import org.junit.jupiter.api.TestMethodOrder;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * Sauvegarde et restauration (ADR-0018) : lance les vrais {@code deploy/backup.sh} et {@code deploy/restore.sh}, sur
 * une base de l'image PostgreSQL de la production, migrée et remplie par {@code scripts/seed-dev.sql}.
 *
 * <p>Seuls changent : le dossier des archives ({@code HS_BACKUP_DIR}), le conteneur de la base
 * ({@code HS_DB_CONTAINER}) et, pour la restauration en production, un faux conteneur {@code app} (sans appli). Les
 * étapes s'enchaînent dans l'ordre.
 */
@TestInstance(Lifecycle.PER_CLASS)
@TestMethodOrder(OrderAnnotation.class)
class BackupRestoreScriptTest {

    private static final Path DEPLOY = ScriptRunner.DEPLOY;
    private static final Pattern DB_IMAGE = Pattern.compile("image: (postgres:\\S+)");
    private static final Pattern REPORT_LINE = Pattern.compile("^(\\w+) +(\\S+) +(\\S+)$", Pattern.MULTILINE);
    private static final String MARKER = "restore_marker";

    @TempDir
    static Path work;

    private PostgreSQLContainer postgres;
    private DriverManagerDataSource dataSource;
    private JdbcTemplate jdbc;
    private final ScriptRunner scripts = new ScriptRunner();
    private Path archives;

    @BeforeAll
    void start() throws IOException {
        var databaseImage = productionDatabaseImage();
        postgres = new PostgreSQLContainer(DockerImageName.parse(databaseImage).asCompatibleSubstituteFor("postgres"));
        postgres.start();
        dataSource = new DriverManagerDataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
        jdbc = new JdbcTemplate(dataSource);
        Flyway.configure().dataSource(dataSource).locations("classpath:db/migration").load().migrate();
        var seed = Files.readString(Path.of("scripts/seed-dev.sql"));
        new TransactionTemplate(new DataSourceTransactionManager(dataSource))
                .executeWithoutResult(status -> jdbc.execute(seed));

        archives = work.resolve("backups");
        var override = work.resolve("compose.test.yaml");
        Files.writeString(override, """
                # Test seulement : faux conteneur app (sans appli), réseau edge propre au test.
                services:
                  app:
                    image: %s
                    entrypoint: ["sleep", "infinity"]
                    depends_on: !reset {}
                    healthcheck:
                      test: ["CMD", "true"]
                      interval: 1s
                      start_period: 0s
                networks:
                  edge:
                    external: false
                """.formatted(databaseImage));

        scripts.put("COMPOSE_FILE", DEPLOY.resolve("compose.prod.yaml") + ":" + override);
        scripts.put("COMPOSE_PROJECT_NAME", "hs-backup-test-" + UUID.randomUUID().toString().substring(0, 8));
        scripts.put("POSTGRES_DB", "unused");
        scripts.put("POSTGRES_USER", "unused");
        scripts.put("POSTGRES_PASSWORD", "unused");
        scripts.put("HS_DB_CONTAINER", postgres.getContainerId());
        scripts.put("HS_BACKUP_DIR", archives.toString());
    }

    @AfterAll
    void stop() {
        try {
            scripts.run(List.of("docker", "compose", "down", "--volumes", "--remove-orphans"));
        } finally {
            if (postgres != null) {
                postgres.stop();
            }
        }
    }

    @Test
    @Order(1)
    void creates_a_private_archive_and_shows_how_to_copy_it() throws IOException {
        var result = scripts.script("backup.sh", List.of(), "");

        assertThat(result.exitCode()).as(result.output()).isZero();
        assertThat(files()).singleElement().asString()
                .matches("hiver-solidaire-\\d{4}-\\d{2}-\\d{2}-\\d{6}\\.dump");
        var archive = latestArchive();
        assertThat(PosixFilePermissions.toString(Files.getPosixFilePermissions(archive))).isEqualTo("rw-------");
        assertThat(PosixFilePermissions.toString(Files.getPosixFilePermissions(archives))).isEqualTo("rwx------");
        assertThat(result.output()).contains("scp ").contains(archive.toString());
    }

    @Test
    @Order(2)
    void a_failed_backup_leaves_no_file_and_deletes_nothing() throws IOException {
        var old = oldArchive("hiver-solidaire-2026-01-01-050000.dump", 31);
        var before = files();

        var result = scripts.script("backup.sh", List.of(), "", Map.of("HS_DB_CONTAINER", "hs-no-such-container"));

        assertThat(result.exitCode()).as(result.output()).isNotZero();
        assertThat(result.output()).contains("ÉCHEC de la sauvegarde");
        assertThat(files()).containsExactlyInAnyOrderElementsOf(before);
        Files.delete(old);
    }

    @Test
    @Order(3)
    void deletes_only_its_own_archives_after_thirty_days() throws IOException {
        var expired = oldArchive("hiver-solidaire-2026-01-01-050000.dump", 31);
        var recent = oldArchive("hiver-solidaire-2026-01-02-050000.dump", 29);
        var other = oldArchive("notes.txt", 400);

        var kept = scripts.script("backup.sh", List.of("--no-prune"), "");
        assertThat(kept.exitCode()).as(kept.output()).isZero();
        assertThat(expired).exists();

        var result = scripts.script("backup.sh", List.of(), "");
        assertThat(result.exitCode()).as(result.output()).isZero();
        assertThat(expired).doesNotExist();
        assertThat(recent).exists();
        assertThat(other).exists();
        Files.delete(recent);
        Files.delete(other);
    }

    @Test
    @Order(4)
    void restores_the_latest_archive_into_a_throwaway_database_with_the_same_counts() {
        var expected = expectedCounts();

        var result = scripts.script("restore.sh", List.of(), "");

        assertThat(result.exitCode()).as(result.output()).isZero();
        assertThat(result.output()).contains("Contrôle réussi").contains(latestArchive().toString());
        var report = report(result.output());
        assertThat(report.keySet()).containsAll(expected.keySet());
        expected.forEach((key, value) -> {
            assertThat(report.get(key)[0]).as("sauvegarde " + key).isEqualTo(value);
            assertThat(report.get(key)[1]).as("production " + key).isEqualTo(value);
        });
        assertThat(Integer.parseInt(expected.get("registrations"))).isPositive();
        assertThat(throwawayContainers()).isEmpty();
    }

    @Test
    @Order(5)
    void accepts_an_archive_copied_elsewhere_under_another_name() throws IOException {
        var copy = Files.copy(latestArchive(), work.resolve("copie depuis le pc.dump"));

        var result = scripts.script("restore.sh", List.of(copy.toString()), "");

        assertThat(result.exitCode()).as(result.output()).isZero();
        assertThat(result.output()).contains("Contrôle réussi").contains(copy.toString());
    }

    /** Chemins relatifs au dossier de l'appelant, pour les scripts comme pour l'archive. */
    @Test
    @Order(6)
    void works_from_another_directory_with_relative_paths() throws IOException {
        Files.copy(latestArchive(), work.resolve("relative.dump"));

        var backup = scripts.run(List.of("bash", "-c", "cd .. && deploy/backup.sh"));
        var restore = scripts.run(List.of("bash", "-c",
                "cd \"$0\" && \"$(realpath --relative-to=. \"$1\")\" relative.dump",
                work.toString(), DEPLOY.resolve("restore.sh").toString()));

        assertThat(backup.exitCode()).as(backup.output()).isZero();
        assertThat(restore.exitCode()).as(restore.output()).isZero();
        assertThat(restore.output()).contains(work.resolve("relative.dump").toString());
    }

    @Test
    @Order(7)
    void an_unknown_or_damaged_archive_is_refused() throws IOException {
        var damaged = Files.writeString(work.resolve("damaged.dump"), "pas une archive");

        var unknown = scripts.script("restore.sh", List.of("hiver-solidaire-absente.dump"), "");
        var unreadable = scripts.script("restore.sh", List.of(damaged.toString()), "");

        assertThat(unknown.exitCode()).as(unknown.output()).isNotZero();
        assertThat(unknown.output()).contains("archive introuvable");
        assertThat(unreadable.exitCode()).as(unreadable.output()).isNotZero();
        assertThat(unreadable.output()).contains("archive illisible");
        assertThat(throwawayContainers()).isEmpty();
    }

    @Test
    @Order(8)
    void production_restore_without_an_archive_or_the_right_confirmation_changes_nothing() {
        var name = latestArchive().getFileName().toString();
        var before = files();
        jdbc.execute("CREATE TABLE " + MARKER + " (id int)");
        try {
            var noArchive = scripts.script("restore.sh", List.of("--production"), postgres.getDatabaseName() + "\n");
            var wrongName = scripts.script("restore.sh", List.of("--production", name), "pas-la-bonne-base\n");

            assertThat(noArchive.exitCode()).as(noArchive.output()).isNotZero();
            assertThat(noArchive.output()).contains("préciser l'archive");
            assertThat(wrongName.exitCode()).as(wrongName.output()).isNotZero();
            assertThat(wrongName.output()).contains("confirmation incorrecte");
            assertThat(markerExists()).isTrue();
            assertThat(files()).containsExactlyInAnyOrderElementsOf(before);
        } finally {
            jdbc.execute("DROP TABLE " + MARKER);
        }
    }

    /** Une copie interrompue garde un sommaire lisible : seule une vraie restauration la révèle. */
    @Test
    @Order(9)
    void a_truncated_archive_is_refused_before_the_production_database_is_dropped() throws IOException {
        var complete = Files.readAllBytes(latestArchive());
        var truncated = Files.write(work.resolve("truncated.dump"), Arrays.copyOf(complete, complete.length - 100));
        jdbc.execute("CREATE TABLE " + MARKER + " (id int)");
        try {
            var result = scripts.script("restore.sh", List.of("--production", truncated.toString()),
                    postgres.getDatabaseName() + "\n");

            assertThat(result.exitCode()).as(result.output()).isNotZero();
            assertThat(result.output()).contains("Restauration dans la base jetable").doesNotContain("ATTENTION");
            assertThat(markerExists()).isTrue();
            assertThat(throwawayContainers()).isEmpty();
        } finally {
            jdbc.execute("DROP TABLE " + MARKER);
        }
    }

    @Test
    @Order(10)
    void production_restore_backs_up_first_then_replaces_the_database() throws IOException {
        var expected = expectedCounts();
        // Une archive de plus de 30 jours : la sauvegarde préalable ne doit pas l'effacer avant qu'on la restaure.
        var archive = latestArchive();
        Files.setLastModifiedTime(archive, daysAgo(40));
        jdbc.execute("CREATE TABLE " + MARKER + " (id int)");
        jdbc.update("UPDATE registration SET cancelled_at = now() WHERE cancelled_at IS NULL");

        var result = scripts.script("restore.sh", List.of("--production", archive.getFileName().toString()),
                postgres.getDatabaseName() + "\n");

        assertThat(result.exitCode()).as(result.output()).isZero();
        assertThat(archive).exists();
        assertThat(latestArchive()).isNotEqualTo(archive);
        assertThat(result.output()).contains("Sauvegarde préalable : " + latestArchive())
                .contains("Restauration terminée");
        // L'état modifié a disparu : c'est bien l'archive demandée qui a été restaurée, pas la sauvegarde préalable.
        assertThat(markerExists()).isFalse();
        assertThat(expectedCounts()).isEqualTo(expected);
        // Le faux conteneur app a été arrêté puis relancé, « healthy ».
        var app = scripts.run(List.of("docker", "compose", "ps", "--status", "running", "-q", "app"));
        assertThat(app.output().strip()).isNotEmpty();
    }

    // --- Outils ---------------------------------------------------------------------------------------------------

    private static String productionDatabaseImage() throws IOException {
        var matcher = DB_IMAGE.matcher(Files.readString(DEPLOY.resolve("compose.prod.yaml")));
        assertThat(matcher.find()).as("image PostgreSQL de compose.prod.yaml").isTrue();
        // « nom:tag@empreinte » : Testcontainers attend « nom@empreinte ».
        return matcher.group(1).replaceFirst(":[^@]+@", "@");
    }

    /** Mesures de restore-check.sql, calculées par le test sur la base source. */
    private Map<String, String> expectedCounts() {
        var counts = new LinkedHashMap<String, String>();
        counts.put("flyway_failed", "0");
        counts.put("seasons", count("SELECT count(*) FROM season"));
        counts.put("evenings", count("SELECT count(*) FROM evening"));
        counts.put("volunteers", count("SELECT count(*) FROM volunteer WHERE deleted_at IS NULL"));
        counts.put("registrations", count("SELECT count(*) FROM registration WHERE cancelled_at IS NULL"));
        counts.put("audit_log", count("SELECT count(*) FROM audit_log"));
        counts.put("mail_delivery", count("SELECT count(*) FROM mail_delivery"));
        counts.put("flyway_version", jdbc.queryForObject("SELECT version FROM flyway_schema_history WHERE success "
                + "AND version IS NOT NULL ORDER BY installed_rank DESC LIMIT 1", String.class));
        return counts;
    }

    private String count(String sql) {
        return String.valueOf(jdbc.queryForObject(sql, Long.class));
    }

    private boolean markerExists() {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT to_regclass(?) IS NOT NULL", Boolean.class, MARKER));
    }

    /** Lignes « mesure sauvegarde production » du rapport de restore.sh. */
    private static Map<String, String[]> report(String output) {
        var report = new HashMap<String, String[]>();
        var matcher = REPORT_LINE.matcher(output);
        while (matcher.find()) {
            report.put(matcher.group(1), new String[] {matcher.group(2), matcher.group(3)});
        }
        return report;
    }

    /** Tous les fichiers du dossier des archives, fichiers cachés (archive en cours d'écriture) compris. */
    private List<String> files() {
        try (var listing = Files.list(archives)) {
            return listing.map(path -> path.getFileName().toString()).sorted().toList();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private Path latestArchive() {
        return archives.resolve(files().stream().filter(name -> name.endsWith(".dump")).toList().getLast());
    }

    private Path oldArchive(String name, int days) throws IOException {
        var file = Files.writeString(archives.resolve(name), "factice");
        return Files.setLastModifiedTime(file, daysAgo(days));
    }

    private static FileTime daysAgo(int days) {
        return FileTime.from(Instant.now().minus(Duration.ofDays(days)));
    }

    private List<String> throwawayContainers() {
        var result = scripts.run(List.of("docker", "ps", "-aq", "--filter", "name=hiver-solidaire-restore-check"));
        return result.output().lines().filter(line -> !line.isBlank()).toList();
    }
}
