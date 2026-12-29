-- Rappels de la veille aux bénévoles (cahier des charges §6) : activés ou coupés par un coordinateur, pour toute la
-- saison. Activés par défaut : rien ne change pour la saison en cours, et une nouvelle saison les envoie.
ALTER TABLE season ADD COLUMN reminders_enabled boolean NOT NULL DEFAULT true;

-- Un rappel qui attendait un nouvel essai quand ils sont coupés est abandonné, avec sa propre raison.
ALTER TABLE mail_delivery
    DROP CONSTRAINT mail_delivery_abandon_reason,
    ADD CONSTRAINT mail_delivery_abandon_reason CHECK (
        (abandoned_at IS NULL AND abandon_reason IS NULL)
        -- IS NOT NULL explicite : sans lui, « NULL IN (...) » vaut NULL et le CHECK laisserait passer.
        OR (abandoned_at IS NOT NULL AND abandon_reason IS NOT NULL
            AND abandon_reason IN ('NO_RECIPIENT', 'NOTHING_TO_SEND', 'EXPIRED', 'FAILED', 'RESERVED_DOMAIN',
                'REMINDERS_OFF')));

-- Chaque changement est inscrit au journal d'audit.
ALTER TABLE audit_log
    DROP CONSTRAINT audit_log_action,
    ADD CONSTRAINT audit_log_action CHECK (action IN (
        'ALERT_HANDLED', 'VOLUNTEER_REVIEWED', 'REGISTRATION_CANCELLED', 'REGISTRATION_MOVED',
        'REGISTRATION_CREATED', 'VOLUNTEER_CREATED', 'VOLUNTEER_IDENTITY_CORRECTED', 'VOLUNTEER_DELETED',
        'SEASON_CREATED', 'SEASON_UPDATED', 'SAMPLE_SEASON_DELETED', 'REGISTRATIONS_EXPORTED',
        'PRINTABLE_PLANNING_VIEWED', 'EXPORT_TEXT_UPDATED', 'REMINDERS_ENABLED', 'REMINDERS_DISABLED'));
