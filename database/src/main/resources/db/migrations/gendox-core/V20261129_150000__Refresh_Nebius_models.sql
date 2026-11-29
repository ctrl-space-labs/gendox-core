-- ===========================================================================
-- Nebius: add newer models and retire the ones they replace.
-- Price is input price per 1K tokens, as in V20260916_150500.
-- Also records, in audit_logs, the model that used the tokens.
-- Safe to run more than once: inserts skip existing models, retiring an
-- already retired model moves nothing, and the column is added only once.
-- ===========================================================================


-- ---------------------------------------------------------------------------
-- 1. New models
-- ---------------------------------------------------------------------------
INSERT INTO gendox_core.ai_models
(model, url, name, price, created_at, updated_at, description, ai_model_type_id, api_type_id,
 model_tier_type_id, organization_id, ai_model_provider_id, is_active,
 supports_reasoning, default_reasoning_effort, model_origin, hosting_region)
SELECT v.model, 'https://api.tokenfactory.nebius.com/v1/chat/completions', v.name, v.price, NOW(), NOW(), v.description,
       (SELECT id FROM gendox_core.types WHERE name = 'COMPLETION_MODEL' AND type_category = 'AI_MODEL_TYPE'),
       (SELECT api_type_id FROM gendox_core.ai_model_providers WHERE name = 'NEBIUS'),
       (SELECT id FROM gendox_core.types WHERE name = v.tier AND type_category = 'MODEL_TIER'),
       NULL,
       (SELECT id FROM gendox_core.ai_model_providers WHERE name = 'NEBIUS'),
       TRUE, TRUE, v.effort, 'CN', 'GLOBAL'
FROM (VALUES
    -- $0.15/M input, $0.60/M output
    ('MiniMaxAI/MiniMax-M3.1-Flash',         'NEBIUS-MINIMAX-M3.1-FLASH',   0.00015, 'MiniMax M3.1 Flash on Nebius: low-cost reasoning and tool use with text and image input. 1M context.',  'FREE_MODEL',     'low'),
    -- $0.30/M input, $1.20/M output
    ('deepseek-ai/DeepSeek-V4.1-Flash-1017', 'NEBIUS-DEEPSEEK-V4.1-FLASH',  0.00030, 'DeepSeek V4.1 Flash on Nebius: reasoning, coding and tool use with text and image input. 1M context.', 'FREE_MODEL',     'low'),
    -- $1.32/M input, $3.96/M output
    ('deepseek-ai/DeepSeek-V4-Pro-0813',     'NEBIUS-DEEPSEEK-V4-PRO-0813', 0.00132, 'DeepSeek V4 Pro 0813 on Nebius: advanced reasoning, coding and long-horizon agentic work. 1M context.', 'STANDARD_MODEL', 'medium'),
    -- $2/M input, $10/M output
    ('moonshotai/Kimi-K3.1-Pro',             'NEBIUS-KIMI-K3.1-PRO',        0.00200, 'Kimi K3.1 Pro on Nebius: agentic tool use with text and image input. 1M context.',                     'PREMIUM_MODEL',  'medium')
) AS v(model, name, price, description, tier, effort)
WHERE NOT EXISTS (SELECT 1 FROM gendox_core.ai_models
                  WHERE name = v.name AND organization_id IS NULL);


-- ---------------------------------------------------------------------------
-- 2. Retire the models they replace
-- Moves every agent and task that uses the old model to its replacement, then deactivates it.
-- Messages keep the model they were answered with.
-- ---------------------------------------------------------------------------
CREATE OR REPLACE FUNCTION pg_temp.retire_model(old_name TEXT, new_name TEXT)
    RETURNS TEXT AS
$$
DECLARE
    old_id   UUID;
    new_id   UUID;
    agents   INT := 0;
    tasks    INT := 0;
    affected INT := 0;
BEGIN
    SELECT id INTO old_id FROM gendox_core.ai_models WHERE name = old_name AND organization_id IS NULL;
    SELECT id INTO new_id FROM gendox_core.ai_models WHERE name = new_name AND organization_id IS NULL;

    IF old_id IS NULL THEN
        RETURN format('SKIP  %s -> %s (old model not present)', old_name, new_name);
    END IF;
    IF new_id IS NULL THEN
        RAISE EXCEPTION 'Replacement % for % is missing', new_name, old_name;
    END IF;

    UPDATE gendox_core.project_agent SET completion_model_id = new_id, updated_at = NOW()
    WHERE completion_model_id = old_id;
    GET DIAGNOSTICS affected = ROW_COUNT; agents := agents + affected;

    UPDATE gendox_core.project_agent SET advanced_search_model_id = new_id, updated_at = NOW()
    WHERE advanced_search_model_id = old_id;
    GET DIAGNOSTICS affected = ROW_COUNT; agents := agents + affected;

    UPDATE gendox_core.project_agent SET decision_model_id = new_id, updated_at = NOW()
    WHERE decision_model_id = old_id;
    GET DIAGNOSTICS affected = ROW_COUNT; agents := agents + affected;

    UPDATE gendox_core.project_agent SET moderation_model_id = new_id, updated_at = NOW()
    WHERE moderation_model_id = old_id;
    GET DIAGNOSTICS affected = ROW_COUNT; agents := agents + affected;

    UPDATE gendox_core.tasks SET completion_model_id = new_id
    WHERE completion_model_id = old_id;
    GET DIAGNOSTICS tasks = ROW_COUNT;

    UPDATE gendox_core.ai_models SET is_active = FALSE, updated_at = NOW()
    WHERE id = old_id AND is_active = TRUE;

    RETURN format('OK    %s -> %s (%s agent field(s), %s task(s) moved)', old_name, new_name, agents, tasks);
END;
$$ LANGUAGE plpgsql;

DO
$$
DECLARE
    r TEXT;
BEGIN
    -- No longer in Nebius's price list ($0.14 -> $0.30/M input)
    r := pg_temp.retire_model('NEBIUS-DEEPSEEK-V4-FLASH', 'NEBIUS-DEEPSEEK-V4.1-FLASH');  RAISE NOTICE '%', r;
    -- No longer in Nebius's price list; 0813 is newer and cheaper ($1.75 -> $1.32/M input)
    r := pg_temp.retire_model('NEBIUS-DEEPSEEK-V4-PRO',   'NEBIUS-DEEPSEEK-V4-PRO-0813'); RAISE NOTICE '%', r;
    -- Still served, but K3.1 Pro is newer and cheaper ($3 -> $2/M input)
    r := pg_temp.retire_model('NEBIUS-KIMI-K3',           'NEBIUS-KIMI-K3.1-PRO');        RAISE NOTICE '%', r;
    -- No longer in Nebius's price list; MiniMax M3.1 Flash is newer and cheaper ($0.20 -> $0.15/M input)
    r := pg_temp.retire_model('NEBIUS-QWEN3-235B',        'NEBIUS-MINIMAX-M3.1-FLASH');   RAISE NOTICE '%', r;
END
$$;


-- ---------------------------------------------------------------------------
-- 3. The model behind each token count
-- No foreign key, like the other audit_logs columns since V20251011_102510:
-- deleting a model never fails because of its audit logs, and inserts take no
-- lock on ai_models. Older rows, and rows that count no tokens, stay NULL.
-- ---------------------------------------------------------------------------
ALTER TABLE gendox_core.audit_logs
    ADD COLUMN IF NOT EXISTS ai_model_id UUID;

COMMENT ON COLUMN gendox_core.audit_logs.ai_model_id IS
    'ai_models.id of the model that used token_count; no foreign key, so it may point to a deleted model';
