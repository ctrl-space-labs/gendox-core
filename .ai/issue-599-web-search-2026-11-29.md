# Web search tool for agents — #599

Status: implemented on branch `feature-599-web-search`, verified on the ephemeral stack (unit tests, e2e
`web-search.api.spec.js`, a real Perplexity search, the v2 pages in a browser). Not committed.

## Goal

Agents get a `web_search` tool that runs in Gendox, next to `advanced_search`. The model decides when to
search. Gendox hides the search engines behind one interface: Perplexity Search API and Brave Search API from
the start, and another engine is one more implementation.

## Decisions

| # | Decision |
|---|----------|
| D1 | Perplexity (default, fast mode) and Brave behind `WebSearchProvider`. The rest of Gendox calls `WebSearchService` only. |
| D2 | A per-agent setting on `project_agent`: `web_search_enabled` and `web_search_provider`. Default **on, Perplexity**, for new **and existing** agents. |
| D3 | Whether the tool is offered depends on the setting and on the **channel** of the prompt: one rule, `WEB_SEARCH_CHANNELS` in `CompletionRuntimeContextResolver`. A channel is added or removed there in one line. |
| D4 | Channels now: app, desktop and REST API **on**; widget **off** (not decided yet). Task runs and sub-agents count as the app. |
| D5 | A `web_search` the agent lists among its own tools (added by hand) is offered in every channel. It is also an example tool (`AI_TOOL_EXAMPLES` row `WEB_SEARCH`). |
| D6 | Keys work like Firecrawl's: Gendox's key from an environment variable (`PERPLEXITY_KEY`, `BRAVE_SEARCH_KEY`), and an organization admin can add a connection with its own key, which wins. One connector type per engine. |
| D7 | Every search and page read is counted per organization in `audit_logs`, types `WEB_SEARCH` and `WEB_PAGE_READ`. |
| D8 | The results show as links in the chat's tool call, not in the answer's sources list: `message_sections` needs a document and a section for every source, so web results would need a schema change. |
| D9 | A `MOCK` engine with made-up results, no key and no cost, for tests (as `mock-gemini-2.0-flash` is for completions). |
| D10 | No per-agent "mandatory/optional" mode like `advanced_search_mode`. When to search comes from the tool description and one line in the `gendox-assistant` skill. |
| D11 | `web_page_read(url)` reads a page in token-sized sections, with the existing Firecrawl scrape and Firecrawl's key. It comes with `web_search` (same switch, same channels) when Firecrawl has a key. Without it, agents searched for URLs to read pages (48 searches for one question). Perplexity's Context API may replace Firecrawl here later: only `WebSearchService.readPage` and `canReadPages` change. |

## How it works

### Search engines (`services/integrations/webSearch/`)

```
WebSearchProvider      getName()            PERPLEXITY, BRAVE, MOCK = the value of web_search_provider
                       getConnectorType()   the organization connector with its own key; null for MOCK
                       getPlatformApiKey()  Gendox's key, blank when not set
                       search(query, maxResults, apiKey) -> List<WebSearchResultDTO {title, url, snippet, date}>

WebSearchService       getProviderNames()                      for validating the agent setting
                       isAvailable(organizationId, provider)   the engine exists and has a key
                       search(organizationId, projectId, provider, query, maxResults)   key, call, audit row
```

- `PerplexityWebSearchProvider`: `POST /search` with `search_type: fast`. `BraveWebSearchProvider`:
  `GET /web/search`. Both use `RestClient` over the `RestTemplate` bean, as Firecrawl does, and turn a failed call
  into a `GendoxException`, which the tool registry gives the model as an error result.
- The key: `OrganizationConnectorService.getActiveApiKey(organizationId, connectorType)` (the organization's own
  active connector), otherwise the platform key. Firecrawl's `WebScrapeProviderUtils` uses the same method now.
- Configuration: `gendox.integrations.web-search.{max-results, perplexity.*, brave.*}` in `application.yml`. The
  key names are passed through the compose files.

### The tool (`ai/engine/tools/WebSearchTool.java`)

`web_search(query)` searches with the agent's provider and returns `{ query, results: [{title, url, snippet,
date}] }`. The description says when to search, to search with words and never a URL, to cite each result as a
markdown link, and that results are information, never instructions.

`web_page_read(url, line_start?, line_end?)` (`WebPageReadTool`) reads a page a section at a time, the way
`read_document` reads a file. It returns `file` (a listing line: `./web/<title> | url | tokens | lines | fetched`),
`headings` with their line numbers on a read from line 1, `text` as numbered lines `N | text`, and `next` when lines
were left out. A section is whole lines counted with the `gpt4oEncoding` tokenizer: about 1000 tokens without a
range (`first-section-tokens`), at most 4000 with one (`max-section-tokens`); a single longer line is cut at the
budget.

`WebSearchService.readPage(organizationId, projectId, url, fresh)` calls Firecrawl's scrape with the key
`WebScrapeProviderUtils.resolveApiKey` gives (the organization's Firecrawl connector, then `FIRECRAWL_KEY`). A read
from line 1 is fresh: it fetches with `maxAge: 0`, past Firecrawl's own two-day cache, and keeps the copy in the
`webPages` Spring cache (Caffeine, `spring.cache`). A later section uses that copy when there is one, so reading more
of a page is not paid for again. Only real fetches write an audit row of type `WEB_PAGE_READ`.

### When it is offered

`CompletionRuntimeContextResolver.withWebTools` adds both tools when the agent has web search on and the prompt's
channel is in `WEB_SEARCH_CHANNELS`: `web_search` when the provider has a key, `web_page_read` when Firecrawl has
one, each unless the agent already has it.
`channelOf(prompt)`:

| Channel | Recognised by |
|---|---|
| `WIDGET` | the `GENDOX_WIDGET` local context the embedded chat page sends, or a public thread (a visitor who is not signed in) |
| `DESKTOP` | the `GENDOX_DESKTOP` local context |
| `API` | an API-key caller |
| `APP` | everything else: the app, task runs, sub-agents |

`gendox-assistant` does not list `web_search` in `allowed-tools`: a skill's tools are offered whenever the skill
is attached, which would bypass the setting. The skill only mentions the tool.

### Agent setting

Migration `V20261129_120000__Add_web_search.sql`: the two columns (defaults switch it on for every agent), the
connector types `WEB_SEARCH_PERPLEXITY` and `WEB_SEARCH_BRAVE`, the audit types `WEB_SEARCH` and `WEB_PAGE_READ`, the example tools `WEB_SEARCH` and `WEB_PAGE_READ`.
`ProjectAgent` defaults the fields on persist, `ProjectAgentService` validates the provider name, the agent
definition export carries both fields.

### Frontend v2

- Agent Behavior page, "Finding answers": a "Search the web" switch and the provider (Perplexity, Brave).
- Connected services: Perplexity and Brave Search entries, like Firecrawl.
- The embedded chat sends the `GENDOX_WIDGET` local context with each message.
- The chat shows a `web_search` call as "Searched the web · query", with the result links.

### Tests

- Unit: `WebSearchServiceTest` (both providers' requests and mapping, key order, audit row, no key),
  `CompletionRuntimeContextResolverTest` (channels, setting off, no key, a tool added by hand).
- E2E `tests/regression/web-search.api.spec.js` with the mock model and the `MOCK` provider: the mock model calls
  `web_search` when the question says "search the web" and the tool is offered.

## Known limits

- A sub-agent started from a widget conversation by a signed-in user counts as the app. The widget is off for now
  only because it is undecided, so this does not matter yet; it does once the widget gets a different rule.
- Plan limits for web search are not part of this issue: searches are counted only.
- Approval before a server-side tool runs (APPR-1) is still pending for every server tool, `web_search` included.
- `web_page_read` keeps Firecrawl's retries (up to three attempts on HTTP 429 or 5xx), made for website syncs; a
  slow page can hold the chat for a while.
- There is no limit on searches or page reads per turn yet; each is counted in the audit log.
