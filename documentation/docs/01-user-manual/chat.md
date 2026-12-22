---
sidebar_position: 5
title: Chat with an agent
description: Ask an agent questions, read its sources, attach files, use Deep thinking, give feedback, and find, pin, settle, rename or delete past conversations.
---

# Chat with an agent

import chatDemo from './img/v2/chat-ask-and-sources.gif';

The agent answers from its [knowledge](./knowledge.md) and shows the passages each answer is based on.

You can also open your conversations from a terminal with the [Gendox CLI](./terminal-chat.md).

## Quick demo

<img src={chatDemo} alt="Asking the agent a question and opening the sources of its answer" width="100%" />

---

## Ask a question

1. Click **New chat**, the pencil beside **Search chats** in the sidebar.
2. Type your question in the message box. **Enter** sends it, **Shift+Enter** starts a new line.
3. The answer appears as it is written. While the agent works you may see steps such as *Searching Support Assistant's knowledge*, *Read skill: …* or *Used advanced_search*. Click a step to see its details.

The conversation gets a name from its first question, and appears in the sidebar under **Unsettled**.

### In the message box

| Control | What it does |
|---|---|
| 📎 **Attach files or images** | Adds files to this question only. They are not added to the agent's knowledge. |
| **Deep thinking** | Slower, more thorough: the agent plans, searches several times and checks its answer. Use it for hard questions. |

---

## Read the sources

Under each answer, click **Sources**. The panel lists the passages **Used in this answer**, with the document each one comes from. Click a document to open it at that passage.

Passages the agent found but did not use are listed separately, so you can see what else matched.

![The Sources panel of an answer](./img/v2/chat-sources.jpg)

> If an answer has no sources, the agent answered without its documents. You can make it always search them: [Configure the agent → Finding answers](./configure-the-agent.md#finding-answers).

### Other actions on an answer

| Button | What it does |
|---|---|
| **Copy** | Copies the answer as text. |
| **Ask again** | Generates a new answer to the same question. |
| 👍 **Good answer** / 👎 **Bad answer** | Records your feedback on the answer. |

---

## Conversations

The sidebar lists your conversations with every agent of the organization. Click one to continue it.

| Group | What is in it |
|---|---|
| **Needs you** | Conversations that wait for your approval. Shown only when there are any. |
| **Pinned** | The conversations you want to keep at the top. |
| **Unsettled** | Everything still open. |
| **Settled** | What you are done with. Nothing is deleted, and you can reopen it. |

- **Search chats** filters the list. **Only this agent**, beside it, hides the conversations of other agents.
- The **⋯** menu of a conversation lets you **pin**, **settle**, **rename** or **delete** it.
- On a computer, drag conversations to change their order. On a phone, open the list with the sidebar button at the top left.

---

## Chat in other places

The same agent can answer:

- **On every page of the app**, through the [Gendox assistant](./workspace-tour.md#gendox-assistant).
- **In the Try it panel** of the agent's Behavior settings, to test changes before visitors see them ([Configure the agent](./configure-the-agent.md#behavior)).
- **On your website**, through the chat widget or the plugin for WordPress ([Deploy](./configure-the-agent.md#deploy)).
- **From your own app**, through the API ([Gendox API](../02-api/01-gendox-api.md)).
