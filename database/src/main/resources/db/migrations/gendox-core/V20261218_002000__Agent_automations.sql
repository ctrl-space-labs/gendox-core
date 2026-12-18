CREATE TABLE gendox_core.agent_automation (
    id uuid PRIMARY KEY,
    organization_id uuid NOT NULL REFERENCES gendox_core.organizations(id),
    project_id uuid NOT NULL REFERENCES gendox_core.projects(id),
    owner_id uuid NOT NULL REFERENCES gendox_core.users(id),
    name varchar(120) NOT NULL,
    prompt text NOT NULL,
    cron varchar(120),
    zone varchar(80) NOT NULL,
    next_run timestamptz,
    enabled boolean NOT NULL DEFAULT true,
    retired boolean NOT NULL DEFAULT false
);

CREATE INDEX automation_due ON gendox_core.agent_automation(next_run) WHERE enabled;
CREATE INDEX automation_owner ON gendox_core.agent_automation(project_id, owner_id);

CREATE TABLE gendox_core.agent_run (
    id uuid PRIMARY KEY,
    automation_id uuid NOT NULL REFERENCES gendox_core.agent_automation(id),
    event_key varchar(160) NOT NULL,
    status varchar(32) NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    started_at timestamptz,
    thread_id uuid,
    question_id uuid,
    UNIQUE (automation_id, event_key)
);

CREATE INDEX agent_run_history ON gendox_core.agent_run(automation_id, created_at DESC);
CREATE INDEX agent_run_queue ON gendox_core.agent_run(created_at) WHERE status = 'QUEUED';
CREATE UNIQUE INDEX agent_run_active ON gendox_core.agent_run(automation_id) WHERE status = 'RUNNING';
