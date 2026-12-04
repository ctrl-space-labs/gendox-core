-- ===========================================================================
-- Nebius: add newer models and retire the ones they replace.
-- Price is input price per 1K tokens, as in V20260916_150500.
-- Also records, in audit_logs, the model that used the tokens, splits model prices
-- into input, cached input and output per 1M tokens, and replaces retired models.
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

    UPDATE gendox_core.project_agent SET rerank_model_id = new_id, updated_at = NOW()
    WHERE rerank_model_id = old_id;
    GET DIAGNOSTICS affected = ROW_COUNT; agents := agents + affected;

    -- The agent's documents must be embedded again with the new model before search finds them
    UPDATE gendox_core.project_agent SET semantic_search_model_id = new_id, updated_at = NOW()
    WHERE semantic_search_model_id = old_id;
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

-- ===========================================================================
-- 4. Model prices in USD per 1M tokens: input, cached input and output.
-- Replaces ai_models.price (input per 1K), now deprecated and dropped later.
-- Prices from the providers' pages on 2026-11-30; NULL where none is published.
-- ===========================================================================

-- ---------------------------------------------------------------------------
-- 4a. The new price columns
-- ---------------------------------------------------------------------------
ALTER TABLE gendox_core.ai_models
    ADD COLUMN IF NOT EXISTS input_price_per_1m        NUMERIC(14, 6) NOT NULL DEFAULT 0,
    ADD COLUMN IF NOT EXISTS cached_input_price_per_1m NUMERIC(14, 6),
    ADD COLUMN IF NOT EXISTS output_price_per_1m       NUMERIC(14, 6);

COMMENT ON COLUMN gendox_core.ai_models.input_price_per_1m IS
    'USD per 1M input tokens, uncached';
COMMENT ON COLUMN gendox_core.ai_models.cached_input_price_per_1m IS
    'USD per 1M cached input tokens (cache reads); NULL when the provider publishes none';
COMMENT ON COLUMN gendox_core.ai_models.output_price_per_1m IS
    'USD per 1M output tokens, reasoning included; NULL when not applicable or unknown';


-- ---------------------------------------------------------------------------
-- 4b. Carry the input price over from price (per 1K -> per 1M)
-- Only rows still at the default, so a second run keeps the prices of step 3.
-- ---------------------------------------------------------------------------
UPDATE gendox_core.ai_models
SET input_price_per_1m = ROUND(price * 1000, 6)
WHERE price IS NOT NULL
  AND input_price_per_1m = 0;


-- ---------------------------------------------------------------------------
-- 4c. Current prices of the active catalog models (regular prices, not promotions)
-- ---------------------------------------------------------------------------
UPDATE gendox_core.ai_models m
SET input_price_per_1m        = v.input,
    cached_input_price_per_1m = v.cached,
    output_price_per_1m       = v.output,
    updated_at                = NOW()
FROM (VALUES
    -- OpenAI, developers.openai.com/api/docs/pricing (<= 272K input tokens)
    ('GPT-5.4',                     2.50::NUMERIC,  0.25::NUMERIC,   15.00::NUMERIC),
    ('GPT-5.4-MINI',                0.75,           0.075,           4.50),
    ('GPT-5.6-LUNA',                0.20,           0.02,            1.20),
    ('GPT-5.6-SOL',                 5.00,           0.50,            30.00),  -- regular price; $4/$20 was a promotion until 2026-11-30
    ('GPT-5.6-TERRA',               2.00,           0.20,            12.00),
    ('GPT-6.1-SOL',                 2.00,           0.10,            10.00),
    ('GPT-6.1-TERRA',               1.00,           0.05,            5.00),
    ('GPT-6.2-ASTRA',               8.00,           0.40,            40.00),
    ('GPT-6.2-SOL',                 2.00,           0.10,            10.00),
    ('GPT-6-ASTRA',                 10.00,          1.00,            50.00),
    ('GPT-6-LUNA',                  0.10,           0.01,            0.50),
    ('GPT-6-SOL',                   2.00,           0.20,            10.00),
    ('OMNI_MODERATION',             0,              NULL,            NULL),
    ('OPENAI_EMBEDDING_V3_LARGE',   0.13,           NULL,            NULL),
    ('OPENAI_EMBEDDING_V3_SMALL',   0.02,           NULL,            NULL),
    -- xAI, docs.x.ai/docs/models (< 200K prompt tokens)
    ('GROK-4.3',                    1.25,           0.20,            2.50),
    ('GROK-4.6',                    2.00,           0.50,            6.00),
    -- Anthropic, platform.claude.com/docs/en/about-claude/pricing (cache hits; Haiku 5.5 up to 100K)
    ('CLAUDE-FABLE-5.1',            10.00,          0.25,            50.00),
    ('CLAUDE-FABLE-5.2',            8.00,           0.20,            40.00),
    ('CLAUDE-HAIKU-4-5',            1.00,           0.10,            5.00),
    ('CLAUDE-HAIKU-5.5',            0.10,           0.01,            0.50),
    ('CLAUDE-OPUS-5',               5.00,           0.50,            25.00),
    ('CLAUDE-OPUS-5.5',             4.00,           0.20,            20.00),
    ('CLAUDE-SONNET-5',             2.00,           0.20,            10.00),
    ('CLAUDE-SONNET-5.5',           2.00,           0.10,            10.00),
    -- Google, aistudio.google.com/docs/pricing (<= 200K; regular prices: Gemini 4 Carbon's from
    -- 2026-12-01, Gemini 3.8 Flash's from 2027-01-01)
    ('GEMINI_3.1-PRO-PREVIEW',      2.00,           0.20,            12.00),
    ('GEMINI-3.5-FLASH-LITE',       0.30,           0.03,            2.50),
    ('GEMINI-3.8-FLASH',            1.50,           0.15,            7.50),
    ('GEMINI-4-CARBON',             4.00,           0.20,            20.00),
    ('GEMINI-4-HYDROGEN',           1.50,           0.075,           7.50),
    ('GEMINI-4-NEON',               3.00,           0.15,            15.00),
    ('GEMINI_EMBEDDING_001',        0.15,           NULL,            NULL),
    ('GEMINI-EMBEDDING-2',          0.20,           NULL,            NULL),
    ('GEMMA_4-31B-IT',              0,              0,               0),      -- free tier only
    -- Mistral, docs.mistral.ai/inference/pricing (-latest aliases priced as the version listed)
    ('CODESTRAL',                   0.30,           NULL,            0.90),
    ('MINISTRAL-3-14B',             0.20,           NULL,            0.20),
    ('MINISTRAL-3-8B',              0.15,           NULL,            0.15),
    ('MISTRAL_SMALL',               0.15,           NULL,            0.60),
    ('MISTRAL_MODERATION',          0,              NULL,            0),
    ('MISTRAL_EMBED',               0.10,           NULL,            NULL),
    -- Cohere, cohere.com/pricing
    ('COHERE_COMMAND',              1.00,           NULL,            2.00),
    ('COMMAND-R7B',                 0.0375,         NULL,            0.15),
    -- Nebius, tokenfactory.nebius.com public endpoints (base flavor)
    ('NEBIUS-DEEPSEEK-V4.1-FLASH',  0.30,           0.006,           1.20),
    ('NEBIUS-DEEPSEEK-V4-PRO-0813', 1.32,           0.04,            3.96),
    ('NEBIUS-GLM-5.3',              1.40,           0.26,            4.40),
    ('NEBIUS-GLM-5.3-FLASH',        0.15,           0.03,            0.50),
    ('NEBIUS-KIMI-K3.1-PRO',        2.00,           0.20,            10.00),
    ('NEBIUS-MINIMAX-M3.1-FLASH',   0.15,           0.015,           0.60),
    ('NEBIUS-QWEN3-30B',            0.10,           0.10,            0.30),
    -- Voyage AI, docs.voyageai.com/docs/pricing
    ('VOYAGE_RERANK_3',             0.05,           NULL,            NULL),
    ('VOYAGE_RERANK_3_LITE',        0.02,           NULL,            NULL),
    ('VOYAGE_3',                    0.06,           NULL,            NULL),
    ('VOYAGE_3_LARGE',              0.18,           NULL,            NULL),
    ('VOYAGE_3_LITE',               0.02,           NULL,            NULL),
    ('VOYAGE_4_LITE',               0.02,           NULL,            NULL),
    ('VOYAGE_CODE_3',               0.18,           NULL,            NULL),
    ('VOYAGE_FINANCE_2',            0.12,           NULL,            NULL),
    ('VOYAGE_LAW_2',                0.12,           NULL,            NULL),
    -- Typesafe AI, docs.typesafe.ai/models (output tokens are free)
    ('JEV-LATEST',                  0.042,          NULL,            0),
    -- Mock models, free
    ('MOCK_GEMINI',                 0,              0,               0),
    ('MOCK_GEMINI_EMBEDDING',       0,              NULL,            NULL)
) AS v(name, input, cached, output)
WHERE m.name = v.name
  AND m.organization_id IS NULL;


-- ---------------------------------------------------------------------------
-- 4d. Deprecate price
-- ---------------------------------------------------------------------------
ALTER TABLE gendox_core.ai_models
    ALTER COLUMN price DROP NOT NULL;

COMMENT ON COLUMN gendox_core.ai_models.price IS
    'DEPRECATED, to be removed: use input_price_per_1m, cached_input_price_per_1m and output_price_per_1m. Was the input price per 1K tokens; no longer read or written by the application.';


-- ===========================================================================
-- 5. Replace retired, deprecated and unpriced models
-- New models copy the row of the model they replace and set their own id and prices.
-- Agents moved to a new embedding model find no documents until those are embedded
-- again: run TRAINING for each such project over its whole history.
-- ===========================================================================
INSERT INTO gendox_core.ai_models
(model, url, name, created_at, updated_at, description, ai_model_type_id, api_type_id,
 model_tier_type_id, organization_id, ai_model_provider_id, is_active,
 supports_reasoning, default_reasoning_effort, system_role_name, supports_sampling_params,
 model_origin, hosting_region, input_price_per_1m, cached_input_price_per_1m, output_price_per_1m)
SELECT v.model, t.url, v.name, NOW(), NOW(), v.description, t.ai_model_type_id, t.api_type_id,
       t.model_tier_type_id, NULL, t.ai_model_provider_id, TRUE,
       t.supports_reasoning, t.default_reasoning_effort, t.system_role_name, t.supports_sampling_params,
       t.model_origin, t.hosting_region, v.input, v.cached, v.output
FROM (VALUES
    -- Mistral, docs.mistral.ai/models
    ('mistral-large-4-0',      'MISTRAL-LARGE-4',       'MISTRAL-MEDIUM-3.5',
     'Mistral Large 4: open-weight instruct and reasoning model with multimodal input. 1M context.',
     0.70::NUMERIC, 0.07::NUMERIC, 2.10::NUMERIC),
    ('zai-glm-5-3',            'ZAI-GLM-5.3',           'ZAI-GLM-5.2',
     'Z.ai GLM 5.3 hosted by Mistral: long-context coding and agentic work. 1M context.',
     1.40, 0.14, 4.40),
    -- Cohere, docs.cohere.com/docs/models; Command A+ is listed as free
    ('command-a-plus-05-2026', 'COMMAND-A-PLUS',        'COMMAND-A',
     'Command A+: Cohere mixture-of-experts model for agents, reasoning and translation, with image input. 128K context.',
     0, NULL, 0),
    ('rerank-v5.0-pro',        'COHERE_RERANK_V5_PRO',  'COHERE_RERANK_V4_PRO',
     'Cohere Rerank 5 Pro: highest ranking quality, multilingual, 32K context.',
     0.05, NULL, NULL),
    ('rerank-v5.0-fast',       'COHERE_RERANK_V5_FAST', 'COHERE_RERANK_V4_FAST',
     'Cohere Rerank 5 Fast: lower latency, multilingual, 32K context.',
     0.02, NULL, NULL),
    ('embed-v5.0-pro',         'COHERE_EMBED_V5_PRO',   'EMBED-V4.0',
     'Cohere Embed 5 Pro: multilingual text and image embeddings, 128K context.',
     0.12, NULL, NULL),
    ('embed-v5.0-fast',        'COHERE_EMBED_V5_FAST',  'COHERE_EMBED_MULTILINGUAL_V3.0',
     'Cohere Embed 5 Fast: lighter multilingual text and image embeddings, 128K context.',
     0.08, NULL, NULL)
) AS v(model, name, template, description, input, cached, output)
JOIN gendox_core.ai_models t ON t.name = v.template AND t.organization_id IS NULL
WHERE NOT EXISTS (SELECT 1 FROM gendox_core.ai_models
                  WHERE name = v.name AND organization_id IS NULL);

DO
$$
DECLARE
    r TEXT;
BEGIN
    -- Mistral: Magistral retired 2026-07-31, GLM 5.2 retired 2026-10-31, Medium 3.5 retires 2027-04-30
    r := pg_temp.retire_model('MAGISTRAL-MEDIUM',               'MISTRAL-LARGE-4');            RAISE NOTICE '%', r;
    r := pg_temp.retire_model('MAGISTRAL-SMALL',                'MISTRAL_SMALL');              RAISE NOTICE '%', r;
    r := pg_temp.retire_model('MISTRAL-MEDIUM-3.5',             'MISTRAL-LARGE-4');            RAISE NOTICE '%', r;
    r := pg_temp.retire_model('ZAI-GLM-5.2',                    'ZAI-GLM-5.3');                RAISE NOTICE '%', r;
    -- Cohere: command deprecated 2025-09-15; Command A, v4 rerank and v3/v4 embed have newer models
    r := pg_temp.retire_model('COHERE_COMMAND',                 'COMMAND-A-PLUS');             RAISE NOTICE '%', r;
    r := pg_temp.retire_model('COMMAND-A',                      'COMMAND-A-PLUS');             RAISE NOTICE '%', r;
    r := pg_temp.retire_model('COHERE_RERANK_V4_PRO',           'COHERE_RERANK_V5_PRO');       RAISE NOTICE '%', r;
    r := pg_temp.retire_model('COHERE_RERANK_V4_FAST',          'COHERE_RERANK_V5_FAST');      RAISE NOTICE '%', r;
    r := pg_temp.retire_model('EMBED-V4.0',                     'COHERE_EMBED_V5_PRO');        RAISE NOTICE '%', r;
    r := pg_temp.retire_model('COHERE_EMBED_MULTILINGUAL_V3.0', 'COHERE_EMBED_V5_FAST');       RAISE NOTICE '%', r;
    -- Groq: the Llamas are enterprise only, Gemma2 9B and Llama Guard 3 8B are no longer offered
    r := pg_temp.retire_model('LLAMA_3.1_8B_INSTANT',           'NEBIUS-DEEPSEEK-V4.1-FLASH'); RAISE NOTICE '%', r;
    r := pg_temp.retire_model('LLAMA_3.3_70B_VERSATILE',        'NEBIUS-DEEPSEEK-V4.1-FLASH'); RAISE NOTICE '%', r;
    r := pg_temp.retire_model('GEMMA2_9B_IT',                   'NEBIUS-DEEPSEEK-V4.1-FLASH'); RAISE NOTICE '%', r;
    r := pg_temp.retire_model('LLAMA_GUARD_3_8B',               'NEBIUS-DEEPSEEK-V4.1-FLASH'); RAISE NOTICE '%', r;
    -- OpenAI: GPT-5.x to the latest GPT-6 model of the same tier
    r := pg_temp.retire_model('GPT-5.4',                        'GPT-6.2-SOL');                RAISE NOTICE '%', r;
    r := pg_temp.retire_model('GPT-5.6-SOL',                    'GPT-6.2-SOL');                RAISE NOTICE '%', r;
    r := pg_temp.retire_model('GPT-5.6-TERRA',                  'GPT-6.1-TERRA');              RAISE NOTICE '%', r;
    r := pg_temp.retire_model('GPT-5.4-MINI',                   'GPT-6.1-TERRA');              RAISE NOTICE '%', r;
    r := pg_temp.retire_model('GPT-5.6-LUNA',                   'GPT-6-LUNA');                 RAISE NOTICE '%', r;
END
$$;
