# Designing the integration

How to split the work between instructions, skills, tools and local context, and how to keep the setup in the site's repository.

## Put each thing in the right place

| What the agent needs | Where | Cost |
|---|---|---|
| Who it is, tone, hard limits | **Behavior → Instructions** | Sent with every message. Keep it to one page |
| How to use the tools, data schema, recipes, examples | **A skill** (`SKILL.md`) | Read only when relevant |
| What the user sees now: page, active filters, open item | **Local context** | Sent with every message. Keep it under about 1 KB |
| Anything that can be looked up: option lists, records, totals, full page state | **Sync tool** | Only when called. The result stays in the conversation, so the agent can reuse it |
| Something that happens on the page | **Async tool**, or Sync if it can fail or the outcome matters | Only when called |
| Documents to quote | **Knowledge** | Searched by Gendox |

### Local context or a Sync tool?

Before Sync tools, local context was the only way to give the agent data, so integrations sent every available filter value with each message. Do not do that any more.

- Send in context only what "this", "here" and "these" can refer to: names and ids, not contents.
- Move lists, records and long state to Sync tools, such as `find_filter_values` and `get_app_state`.
- Tell the agent in the skill to look up once and reuse the values.
- Set `data-gendox-local-context-max-responses` to the number of context values left. If it is too high, every message waits for `max-wait-ms`.

## Choose Sync or Async

Use **Sync** when the agent's next step or its answer depends on the result. That includes actions that can fail or come back empty: `set_filters` that returns the number of matches lets the agent notice 0 and correct itself. Use **Async** for plain actions, such as opening a page.

## Design the tools

- **Few tools that match what users ask for.** One `create_dashboard` with a list of charts is better than five calls. One `set_filters` with optional fields is better than one tool per filter.
- **Work from every page.** Register the tools once for the whole site, and let the handler open the right page. In a single-page app use the client router, so the chat stays loaded.
- **Say when to use it** in `description`, and describe each parameter. Use `enum` for fixed choices.
- **Avoid parameters named `title`** inside nested objects. With a Gemini model, a required nested `title` was never filled in. `chartTitle` avoids the clash with the JSON Schema keyword.
- **Make merge and replace explicit** when a tool changes state.
- **Return little.** Give a status, counts and the first rows, with a limit. Results are saved in the conversation.
- **Return errors that can be acted on.** "Missing columns: tons. The query returned: flag, n" lets the agent fix the call. "Failed" does not.
- **Report partial success per item**, and say what to do next.
- **Add a timeout** to each Sync handler. The chat is blocked until it returns.
- **Treat arguments as untrusted.** Validate them, allow only known values and URLs, and keep limits such as read-only queries on the server. For actions that cost money, send something or delete data, turn on **Ask before running** for the tool.

## Write the skill for the tools

A good skill has, in this order:

1. A table from what the user wants to which tool to call.
2. Which tools return a result.
3. The steps for the most important task, including what to do when a call fails.
4. The schema, and facts about the data that are easy to get wrong.
5. Working recipes to copy. Run each one first: the agent repeats their mistakes as well.

## Make the first minute impressive

- Set 3 **Suggested questions** in **Deploy → Look and branding** that show different abilities and give a visual result. Test each one in the real chat.
- The SDK cannot send a message from the host page. Example cards on the page should open a ready result directly, or open the chat.
- When the agent is the main feature of a page, dock the chat beside the content instead of floating it.

## Keep the setup in the repository

Gendox does not read the site's repository. Keep the source there, and copy changes to Gendox:

```
gendox/
  README.md          where each file goes, and the suggested questions
  instructions.md    Behavior → Instructions
  tools.json         [{ "execution": "sync", "schema": { "name": … } }, …]
  skills/<name>/SKILL.md
```

Add a test that the names in `tools.json` equal the handlers registered in the browser. A Sync tool without a handler returns an error to the agent, and in a client without the SDK the answer waits for it.

When changing tools, deploy the site's handlers first, then change the tools in Gendox. Several sites or versions may use the same agent, so use a second agent for testing larger changes.

### Export and import

- **Settings → General → Export** downloads the agent's setup as YAML or JSON: instructions, models, settings, chat look, tools and skills. Documents, conversations and members are not included. Use it as a backup before changes and to compare the live agent with the repository.
- An exported file can be imported as a **new** agent under **Create agent → Start from a file** (JSON or YAML), or through the API (`POST /organizations/{organizationId}/projects/definition`). An existing agent is not updated by an import: copy changes by hand, pasting instructions and tool schemas and uploading each `SKILL.md`.

## Test with the real agent

Testing the handlers alone misses the problems between the model and the tools. For each suggested question, check in the real chat:

1. Which tools were called, with which arguments, and how many failed. To log them, wrap the handlers in `window.gendox.tools.allTools` from the console.
2. That the numbers in the answer match the returned data.
3. A follow-up, such as "only British ones" or "change this chart", which tests the context.
4. An impossible request, to see how the agent handles an empty result.

## Example: a data explorer

| Tool | Runs | Why |
|---|---|---|
| `get_app_state` | Sync | Full state, only when needed |
| `find_filter_values` | Sync | Replaces sending all filter values as context |
| `set_filters` | Sync | Returns the number of matches |
| `query_data` | Sync | One fact, answered in the chat |
| `create_dashboard` | Sync | Returns data or an error for each chart |
| `open_page`, `clear_filters` | Async | Plain actions |

```js
const withTimeout = (work, ms = 30000) =>
  Promise.race([
    work,
    new Promise((_, reject) =>
      setTimeout(() => reject(new Error('Took too long. Narrow the request.')), ms))
  ])

window.gendox.tools.registerTool('set_filters', async (args) => {
  const { filters, ignored } = validate(args)          // known names only
  await router.push('/explore?' + toQuery(filters))    // client router, chat stays open
  const { total } = await withTimeout(countMatches(filters))
  return {
    filters,
    matches: total,
    ...(ignored.length && { ignored }),
    ...(total === 0 && { hint: 'No matches. Check the values with find_filter_values.' })
  }
})

// Context: only what the user can point at
window.gendox.widget.addLocalContextRequestCallback('APP_STATE', () => ({
  contextType: 'APP_STATE',
  value: JSON.stringify({ page, filters, charts: charts.map(({ id, title }) => ({ id, title })) })
}))
```
