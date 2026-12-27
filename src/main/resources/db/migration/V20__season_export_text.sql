-- Texte libre de la page des exports, imprimé au-dessus du référent : un seul par saison, commun aux coordinateurs.
-- Exception au principe « aucun champ libre » (cahier des charges §7) : rien sur les personnes accueillies.
-- 500 caractères au plus, retours à la ligne compris (ExportText). Vide : NULL, rien ne s'affiche.
ALTER TABLE season ADD COLUMN export_text varchar(500);

-- Sa modification est inscrite au journal d'audit (saison seulement, jamais le contenu).
ALTER TABLE audit_log
    DROP CONSTRAINT audit_log_action,
    ADD CONSTRAINT audit_log_action CHECK (action IN (
        'ALERT_HANDLED', 'VOLUNTEER_REVIEWED', 'REGISTRATION_CANCELLED', 'REGISTRATION_MOVED',
        'REGISTRATION_CREATED', 'VOLUNTEER_CREATED', 'VOLUNTEER_IDENTITY_CORRECTED', 'VOLUNTEER_DELETED',
        'SEASON_CREATED', 'SEASON_UPDATED', 'SAMPLE_SEASON_DELETED', 'REGISTRATIONS_EXPORTED',
        'PRINTABLE_PLANNING_VIEWED', 'EXPORT_TEXT_UPDATED'));
