ALTER TABLE assignment_plan ADD COLUMN publication_version integer NOT NULL DEFAULT 0;

CREATE TABLE assignment_publication (
 id uuid PRIMARY KEY, instance_country_id uuid NOT NULL,
 assignment_plan_id uuid NOT NULL REFERENCES assignment_plan(id), version integer NOT NULL,
 active boolean NOT NULL, published_at timestamptz NOT NULL, published_by varchar(255) NOT NULL,
 modified_at timestamptz, modified_by varchar(255), effective_from date NOT NULL,
 reason text NOT NULL, snapshot_json text NOT NULL,
 created_at timestamptz NOT NULL, updated_at timestamptz NOT NULL,
 UNIQUE(instance_country_id,assignment_plan_id,version)
);
CREATE UNIQUE INDEX ux_assignment_publication_active ON assignment_publication(instance_country_id,assignment_plan_id) WHERE active;

CREATE TABLE assignment_revision (
 id uuid PRIMARY KEY, instance_country_id uuid NOT NULL,
 assignment_plan_id uuid NOT NULL REFERENCES assignment_plan(id), base_version integer NOT NULL,
 base_fingerprint text NOT NULL, status varchar(24) NOT NULL CHECK(status IN ('OPEN','PUBLISHED','DISCARDED')),
 opened_by varchar(255) NOT NULL, modified_by varchar(255) NOT NULL, modified_at timestamptz NOT NULL,
 created_at timestamptz NOT NULL, updated_at timestamptz NOT NULL
);
CREATE UNIQUE INDEX ux_assignment_revision_open ON assignment_revision(instance_country_id,assignment_plan_id) WHERE status='OPEN';
CREATE TABLE assignment_revision_entry (
 id uuid PRIMARY KEY, instance_country_id uuid NOT NULL,
 revision_id uuid NOT NULL REFERENCES assignment_revision(id), shift_occurrence_id uuid NOT NULL REFERENCES shift_occurrence(id),
 employee_id uuid, modified_by varchar(255) NOT NULL, modified_at timestamptz NOT NULL, reason text,
 compatibility_index numeric(5,2), id_score numeric(5,2), warning_json text NOT NULL,
 created_at timestamptz NOT NULL, updated_at timestamptz NOT NULL,
 UNIQUE(instance_country_id,revision_id,shift_occurrence_id)
);

-- V1 describes the live projection at migration time, including previously audited replacements.
INSERT INTO assignment_publication(id,instance_country_id,assignment_plan_id,version,active,published_at,published_by,
 effective_from,reason,snapshot_json,created_at,updated_at)
SELECT gen_random_uuid(),p.instance_country_id,p.id,1,true,coalesce(p.published_at,p.created_at),
 coalesce(p.published_by_username,'MIGRATION'),p.week_start,'Publicación existente conservada como V1',
 jsonb_build_object('planId',p.id,'companyId',p.company_id,'weekStart',p.week_start,
 'originalPublication',p.published_snapshot_json,
 'assignments',coalesce((SELECT jsonb_agg(to_jsonb(a) ORDER BY a.shift_occurrence_id) FROM operational_assignment a
 WHERE a.instance_country_id=p.instance_country_id AND a.assignment_plan_id=p.id AND a.status<>'REMOVED'),'[]'::jsonb),
 'shifts',coalesce((SELECT jsonb_agg(to_jsonb(s) ORDER BY s.starts_at,s.id) FROM shift_occurrence s
 WHERE s.instance_country_id=p.instance_country_id AND EXISTS(SELECT 1 FROM operational_assignment a
 WHERE a.instance_country_id=p.instance_country_id AND a.assignment_plan_id=p.id AND a.shift_occurrence_id=s.id)),'[]'::jsonb))::text,
 now(),now() FROM assignment_plan p WHERE p.status IN ('PUBLISHED','CLOSED');
UPDATE assignment_plan SET publication_version=1 WHERE status IN ('PUBLISHED','CLOSED');
