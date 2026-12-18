---
sidebar_position: 10
title: Commands on your computer
description: How the Gendox desktop app approves the commands an agent runs on your computer, the four approval modes, the allowed folders, and choosing the mode and model per agent.
---

# Commands on your computer

In the Gendox desktop app an agent can run commands on your computer: a shell on macOS and Linux, PowerShell
on Windows. The **approval mode** decides whether you are asked first. In a browser, agents never run
commands on your computer.

## The approval modes

| Mode | What happens | Where |
|---|---|---|
| **Ask** (default) | Each command waits for you to choose **Run** or **Don’t allow**. | Every OS |
| **Auto** | Commands run without asking. They write only in the folders you allowed. | macOS, Linux |
| **Full access** | Commands run without asking. They can change any file on your computer. | Windows |
| **Plan** | No commands. The agent only discusses and plans the work. | Every OS |

Choose the default in **Profile → Desktop → Default approval mode**.

## Allowed folders

Commands start in your **working folder**, `Gendox` in your home folder unless you choose another one. In
**Profile → Desktop** you can allow more folders. When a command needs a folder you have not allowed, the app
shows its full path and asks before adding it.

On **macOS and Linux** the app enforces the allowed folders: a command and everything it starts can write only
in them and in temporary folders (its own, and on macOS your user's). Reading files and using the network are not limited.

On **Windows** the allowed folders are not enforced yet: an approved command can change any file you can.
That is why Auto is not offered there.

The folder limit guards against mistakes, not against a command written to get around it. Approving a
command, or choosing Auto or Full access, is trusting it with what your user account can do.

## Choose the mode and model for one agent

Beside **Send** in a chat you see the agent’s model and, in the desktop app, its approval mode. Changing them
applies to that agent only, on this device:

- **Mode**: for example Plan for an agent that should only advise, or Full access for one you trust with your
  files. Choosing the default mode again makes the agent follow Profile → Desktop.
- **Model**: answers in your chats with this agent come from the model you choose instead of the agent’s
  own, marked *agent’s* in the list. The agent’s settings, and other people’s chats, do not change.

These choices are saved in the app on this device, not on the Gendox server: another computer or browser
starts from the defaults. The model list shows your organization’s models. A chat embedded on a website
always uses the agent’s own model.

## Which mode to use

- **Ask** when you want to see every command first. This is the safe choice for a new agent.
- **Auto** (macOS, Linux) for an agent you trust to work inside its folders.
- **Full access** (Windows) only for an agent and a task you trust with all your files.
- **Plan** to talk the work through before anything runs. Switch to another mode when you are ready.

Choosing Plan as the default in Profile → Desktop stops a command that is already running.
