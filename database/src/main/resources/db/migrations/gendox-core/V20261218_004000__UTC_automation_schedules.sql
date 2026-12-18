-- A local cron expression can change its UTC hour during the year.
-- Pause affected schedules for review instead of silently shifting future runs.
UPDATE gendox_core.agent_automation
SET enabled = false, next_run = null
WHERE cron IS NOT NULL AND zone <> 'UTC';

ALTER TABLE gendox_core.agent_automation DROP COLUMN zone;

CREATE UNIQUE INDEX agent_run_question ON gendox_core.agent_run(question_id) WHERE question_id IS NOT NULL;
