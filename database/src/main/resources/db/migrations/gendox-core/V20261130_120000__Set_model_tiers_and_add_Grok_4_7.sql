-- ===========================================================================
-- Set the tiers of the models added in V20261129_150000.
-- They copied the tier of the model they replaced, which differs between
-- environments: on DEV, Embed 5 Fast became STANDARD, so Gendox's key was refused.
-- ===========================================================================
UPDATE gendox_core.ai_models m
SET model_tier_type_id = t.id,
    updated_at         = NOW()
FROM (VALUES
    ('COHERE_EMBED_V5_FAST',  'FREE_MODEL'),
    ('COHERE_EMBED_V5_PRO',   'FREE_MODEL'),
    ('COHERE_RERANK_V5_FAST', 'FREE_MODEL'),
    ('COHERE_RERANK_V5_PRO',  'STANDARD_MODEL'),
    ('COMMAND-A-PLUS',        'STANDARD_MODEL'),
    ('MISTRAL-LARGE-4',       'STANDARD_MODEL'),
    ('ZAI-GLM-5.3',           'STANDARD_MODEL')
) AS v(name, tier)
JOIN gendox_core.types t ON t.name = v.tier AND t.type_category = 'MODEL_TIER'
WHERE m.name = v.name
  AND m.organization_id IS NULL
  AND m.model_tier_type_id IS DISTINCT FROM t.id;


-- ===========================================================================
-- Grok 4.7, xAI's current model (docs.x.ai/developers/models, < 200K prompt tokens).
-- Copies the row of Grok 4.6.
-- ===========================================================================
INSERT INTO gendox_core.ai_models
(model, url, name, created_at, updated_at, description, ai_model_type_id, api_type_id,
 model_tier_type_id, organization_id, ai_model_provider_id, is_active,
 supports_reasoning, default_reasoning_effort, system_role_name, supports_sampling_params,
 model_origin, hosting_region, input_price_per_1m, cached_input_price_per_1m, output_price_per_1m)
SELECT 'grok-4.7', t.url, 'GROK-4.7', NOW(), NOW(),
       'Grok 4.7: xAI flagship for code, agentic tool calling and configurable reasoning. 500K context.',
       t.ai_model_type_id, t.api_type_id,
       (SELECT id FROM gendox_core.types WHERE name = 'PREMIUM_MODEL' AND type_category = 'MODEL_TIER'),
       NULL, t.ai_model_provider_id, TRUE,
       t.supports_reasoning, t.default_reasoning_effort, t.system_role_name, t.supports_sampling_params,
       t.model_origin, t.hosting_region, 2.00, 0.50, 6.00
FROM gendox_core.ai_models t
WHERE t.name = 'GROK-4.6' AND t.organization_id IS NULL
  AND NOT EXISTS (SELECT 1 FROM gendox_core.ai_models
                  WHERE name = 'GROK-4.7' AND organization_id IS NULL);
