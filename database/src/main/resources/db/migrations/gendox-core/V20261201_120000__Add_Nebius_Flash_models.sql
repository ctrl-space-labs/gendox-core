-- ===========================================================================
-- Nebius: add DeepSeek V4.1 Flash 1214 (base and fast) and Kimi K3.2 Flash,
-- and replace DeepSeek V4.1 Flash 1017 with 1214.
-- Prices in USD per 1M tokens, from tokenfactory.nebius.com on 2027-01-02.
-- Numbered before the V20261204 migrations still to be merged, because Flyway
-- runs without outOfOrder on DEV and PROD.
-- Safe to run more than once.
-- ===========================================================================


-- ---------------------------------------------------------------------------
-- 1. New models
-- Copy the row of DeepSeek V4.1 Flash 1017 and set their own id, tier and prices.
-- ---------------------------------------------------------------------------
INSERT INTO gendox_core.ai_models
(model, url, name, created_at, updated_at, description, ai_model_type_id, api_type_id,
 model_tier_type_id, organization_id, ai_model_provider_id, is_active,
 supports_reasoning, default_reasoning_effort, system_role_name, supports_sampling_params,
 model_origin, hosting_region, input_price_per_1m, cached_input_price_per_1m, output_price_per_1m)
SELECT v.model, t.url, v.name, NOW(), NOW(), v.description, t.ai_model_type_id, t.api_type_id,
       (SELECT id FROM gendox_core.types WHERE name = v.tier AND type_category = 'MODEL_TIER'),
       NULL, t.ai_model_provider_id, TRUE,
       t.supports_reasoning, t.default_reasoning_effort, t.system_role_name, t.supports_sampling_params,
       t.model_origin, t.hosting_region, v.input, v.cached, v.output
FROM (VALUES
    ('deepseek-ai/DeepSeek-V4.1-Flash-1214',      'NEBIUS-DEEPSEEK-V4.1-FLASH-1214',
     'DeepSeek V4.1 Flash 1214 on Nebius: reasoning, coding and tool use with text and image input. 1M context.',
     'FREE_MODEL',     0.30::NUMERIC, 0.006::NUMERIC, 1.20::NUMERIC),
    ('deepseek-ai/DeepSeek-V4.1-Flash-1214-fast', 'NEBIUS-DEEPSEEK-V4.1-FLASH-1214-FAST',
     'DeepSeek V4.1 Flash 1214 fast on Nebius: the same model at about 2.5 times the speed and twice the price. 1M context.',
     'STANDARD_MODEL', 0.60,          0.012,          2.40),
    ('moonshotai/Kimi-K3.2-Flash',                'NEBIUS-KIMI-K3.2-FLASH',
     'Kimi K3.2 Flash on Nebius: reasoning, coding and agentic tool use with text and image input. 1M context.',
     'FREE_MODEL',     0.30,          0.006,          1.20)
) AS v(model, name, description, tier, input, cached, output)
JOIN gendox_core.ai_models t ON t.name = 'NEBIUS-DEEPSEEK-V4.1-FLASH' AND t.organization_id IS NULL
WHERE NOT EXISTS (SELECT 1 FROM gendox_core.ai_models
                  WHERE name = v.name AND organization_id IS NULL);


-- ---------------------------------------------------------------------------
-- 2. Retire the model they replace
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
    -- Same price; 1214 is the newer release
    r := pg_temp.retire_model('NEBIUS-DEEPSEEK-V4.1-FLASH', 'NEBIUS-DEEPSEEK-V4.1-FLASH-1214'); RAISE NOTICE '%', r;
END
$$;
