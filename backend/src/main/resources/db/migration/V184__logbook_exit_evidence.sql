alter table operator_logbook_record
    add column if not exists exit_evidence_refs_json text not null default '[]',
    add column if not exists exit_evidence_origins_json text not null default '{}';
