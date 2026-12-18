# Tuned Gemini models on Vertex: thinking, token usage and caching — findings 2026-12-07

An agent runs on a supervised-tuned Gemini model (base model `gemini-3.8-flash`) deployed to a Vertex AI endpoint. A direct call to that endpoint without a thinking config produced 6,000–7,800 thinking tokens per call and one answer was cut at the 10,000-token output limit; with a thinking budget of 0 the same call produced no thinking and a complete answer. The question was what Gendox sends, what it records, and whether the system prompt (~7,900 tokens, identical on every call) can be cached.

## 1. What Gendox sends

- The model's API type is `OPEN_AI_API`, so `AiModelUtils` dispatches to `OpenAiServiceAdapter`, which posts to the model's `url` in the OpenAI-compatible shape. Vertex models without an organization key use Gendox's service account token.
- The provider is `VERTEX_AI`, one of `GOOGLE_PROVIDERS`, so `applyReasoning` sends no `reasoning_effort`. When the model has `supports_reasoning = false`, or no effort is set on the agent or the model, it sends:

  ```json
  "extra_body": { "google": { "thinking_config": { "thinking_budget": 0 } } }
  ```

  An effort of `low`, `medium` or `high` sends `thinking_level` with `include_thoughts: true` instead, and the model thinks.
- This was in place before today's change. The thinking seen in the direct test came from calling the endpoint without a thinking config, not from Gendox.

**Verified:** Vertex honours this `extra_body` on the tuned endpoint. After the deploy, four calls had 4,693–7,988 completion tokens and 12,296–21,663 characters of answer, a steady ~2.7 characters per token on every call. Hidden thinking in any one of them would have pulled its ratio down; `reasoning_content` was empty on all.

## 2. Where usage is recorded

- `AiModelUtils.askCompletion` logs one INFO line per call: input tokens (cached), output tokens (reasoning), and since today the finish reason.
- `CompletionService.saveCompletionAuditLogs` writes two `audit_logs` rows per call:
  - `COMPLETION_REQUEST`: `token_count` (prompt), `cached_token_count`
  - `COMPLETION_RESPONSE`: `token_count` (completion), `reasoning_token_count`
  - both with `ai_model_id` since 2026-11-30.
- `total_tokens` and the finish reason are not stored.
- The usage page (`daily_model_usage`, branch `feature-approval-usage-import`, not merged yet) aggregates `output_tokens` from the `COMPLETION_RESPONSE` rows and has no reasoning column. Its cost estimate is only as good as those rows.

## 3. Bug fixed: thinking was not counted for tuned models

Google's OpenAI-compatible API leaves thinking out of `completion_tokens`; the adapter recovers it as `total_tokens − prompt_tokens − completion_tokens`. It did so only when the model name contained `gemini` (case-sensitive). A tuned model's name or endpoint path need not, so for these models:

- `reasoning_token_count` was always 0, and
- `completion_tokens` excluded the thinking, so the usage page would understate output and cost.

Commit `7fc9e93d` (on `dev`) applies the calculation to every `GEMINI` and `VERTEX_AI` model, guards against missing usage fields and negative values, and adds the finish reason to the log line. Rows written before the deploy keep the old values.

## 4. Caching the system prompt

### Implicit cache

The OpenAI-compatible response maps Vertex's cached tokens to `prompt_tokens_details.cached_tokens`, which Gendox records. Implicit caching is best-effort: on this endpoint it hit once in 19 calls (6,770 of ~10,200 prompt tokens). Gendox sends nothing that affects it.

### Explicit context cache: not available for tuned models

Tested directly against the endpoint:

1. A cache created with the tuned endpoint as its model is refused: the model must be a publisher model, `projects/{project}/locations/{location}/publishers/google/models/{model}`.
2. A cache created on the base model (`publishers/google/models/gemini-3.8-flash`) is accepted (7,889 tokens), but the tuned endpoint refuses to use it: the model in the inference request does not match the model in the cached content.

So a tuned model can only rely on the implicit cache. No Gendox change is needed or possible for explicit caching until Vertex supports it for tuned models. The test cache was deleted afterwards.

## Open points

- Only 4 of the 10 documents in the post-deploy run show calls in the audit log; check whether the others failed.
- One pre-deploy call had 9,434 completion tokens, close to the limit. Its answer length would show whether it was a long answer or included thinking.
