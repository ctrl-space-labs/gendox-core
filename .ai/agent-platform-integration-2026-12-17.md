# Agent platform integration and next milestone

17 December 2026 · Proposed integration sequence for the [agent roadmap](agentic-platform-roadmap-2026-11-10.md). No release decision has been made.

## What to integrate

The review starts at `main` (`fa875436`) and uses `origin/dev` (`7cd8948a`) as the integration base. The following sequence keeps the existing release path through dev. Recheck the tips before starting.

| Order | Source | What it contributes | Acceptance check |
| --- | --- | --- | --- |
| 1 | `origin/dev` | Google reasoning token accounting, S3 object creation events, disk-backed PDF page counts and limited retries for non-streamed completions | Reproduce the document tests from a clean checkout. Use a tracked or generated PDF in the test. Verify retry limits and no replay after streaming starts. |
| 2 | `feature-approval-usage-import` (`029bc506`) | Web search, page reading, provider fixes, CLI and shared command runner, steering, server approvals, usage and agent import | Test upgrades, then replay an interrupted conversation and an approval from each supported client. Import an exported definition as a new agent. Reconcile usage with the audit log. |
| 3 | `feature-desktop-options-and-permissions` (`7119562d`) | Per-agent model and command settings, model eligibility checks and the desktop and CLI release plan | Keep the shared runner. Exercise chat from initial request through approval and resume, including a change of model, reload, decline and a new question. Validate command policies separately on each supported OS. |
| 4 | `docs-widget-integration-guide` (`cec3f942`) | Integration design guide, navigation and skill catalog | Retain both the CLI and widget entries. Describe how to create a new agent from a file and how to update an existing integration. Build the docs and check the new links. |

The web search and agent roadmap branches are ancestors of step 2. Integrate their changes once. The embedded analytics hotfix, v2 redesign and artifacts are already in main. Keep the GraalVM experiment separate until its Linux build and document rendering can be assessed independently.

### Release checks

- Test on a fresh database and one already migrated through `V20261130_120000`. The search migration sorts before that version. Check applied histories before assigning a new version to any unpublished migration. Preserve every migration already used in a shared environment. Check the usage aggregation while new audit records arrive.
- Keep the agent's tool policy through tool selection, execution, interruption and resume. A pending action must have a clear decision, an actor and a result. Verify that a repeated answer causes no second action. Record sensitive review details privately.
- A new chat message interrupts the prior turn in the December branch. Test a slow first turn and a fast second turn. Each answer must retain only its own sources and pending calls. Distinguish interruption from undoing work that has already completed.
- Confirm the web search default for existing agents and the intended channels before enabling provider keys. Show usage as an estimate at current model prices.
- Build v2 and run smoke tests plus search, server approval, import, usage and model-selection regressions on the combined tree. Test the CLI interactively and in a background job. Verify the supported desktop modes on each OS. Keep signing and distribution separate from the source merge.
- Promote the tested integration through dev to main after review. If the desktop work needs more time, steps 1, 2 and 4 can ship together once their checks pass.

## Roadmap reconciliation

Keep the original roadmap intact. At integration, publish one self-contained current revision reflecting the merged behavior and link it from the project guidance. Distinguish code present on main, candidate changes, validation and releases.

- Main already includes shared artifacts, widgets, artifact data and custom models. Mini apps and live boards remain future work.
- The December candidate adds web search, interruption, approvals, usage and import. Connection declarations remain open. Track client support and verification separately. Replace stale commit references with evidence from the integrated branch.
- Use the 6 December release plan for distribution decisions. Align it with the CLI and desktop plans on Windows behavior. Check the SDK choice against the actual Spring AI dependency before designing MCP.
- Preserve the single completion loop, a common tool policy and the thread history. Before external actions, define who can use a connection, who can approve an action, and how someone can review its outcome. Keep credentials outside model-visible messages.

## Proposed first product test

Decision support is the roadmap's reference scenario. Use it as a hypothesis until a customer workflow is selected. A first demonstration can start with one existing document source and one team member, without waiting for the full connector catalog.

1. The operator asks what changed since a known prior document or snapshot. The agent identifies one material change, cites both versions and marks missing evidence.
2. The operator corrects an assumption in chat. The agent updates one shared artifact and preserves its history.
3. The operator chooses a next step. Start with a draft when the action has no approved integration. For a connected action, show its exact effect, collect a decision and record the outcome.
4. Repeat with an unchanged input and a missing source. The operator should be able to tell the difference. Compare the result and time spent against the current manual process.

If the central value is noticing a change without being asked, bring forward one scheduled check and a notification. If the data lives outside Gendox, build the minimum connection and one read tool first. A shared board is justified when several people need the same live state. Defer additional channels and general-purpose execution until the chosen workflow requires them.

### Decisions to capture with the product owner

- First user, recurring task and current workaround. Which part of the task makes Gendox worth returning to?
- Required evidence and acceptable mistakes. What may the agent do alone, what needs a named approver and what must stay manual?
- First data source and working surface. Does the user initiate work, or does the agent interrupt them? What counts as a useful interruption?
- Success measure, a reason to stop and what to postpone. Record the chosen workflow in a dedicated plan once agreed.
