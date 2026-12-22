#!/usr/bin/env python3
"""Exercise the built CLI against the real ephemeral API and its fixed mock commands."""

import argparse
import json
from html.parser import HTMLParser
from http.cookiejar import CookieJar, DefaultCookiePolicy
import os
from pathlib import Path
import signal
import socket
import select
import subprocess
import tempfile
import time
from urllib.error import HTTPError
from urllib.parse import urlencode, urlparse
from urllib.request import HTTPCookieProcessor, Request, build_opener, urlopen


def request(url, *, token=None, data=None, method=None, form=False):
    headers = {}
    if token:
        headers["Authorization"] = f"Bearer {token}"
    if data is not None:
        headers["Content-Type"] = "application/x-www-form-urlencoded" if form else "application/json"
        data = (urlencode(data) if form else json.dumps(data)).encode()
    try:
        with urlopen(Request(url, data, headers, method=method), timeout=20) as response:
            body = response.read()
            return json.loads(body) if "json" in response.headers.get("Content-Type", "") else None
    except HTTPError as error:
        raise RuntimeError(f"{method or 'GET'} {url}: {error.code} {error.read(400).decode()}") from error


def mock_project(api, token):
    # The profile cache may not yet include a newly created organization or project.
    def read_after_creation(url):
        for attempt in range(6):
            try:
                return request(url, token=token)
            except RuntimeError:
                if attempt == 5:
                    raise
                request(f"{api}/profile/caches", token=token, method="DELETE")
                time.sleep(1)

    # an organization of its own: the plan limits the projects of one, and each run adds a project
    name = f"CLI smoke {int(time.time())}"
    org = request(f"{api}/organizations", token=token, method="POST", data={"name": name, "displayName": name})["id"]
    read_after_creation(f"{api}/organizations/{org}")
    root = f"{api}/organizations/{org}/projects"
    project = request(root, token=token, method="POST", data={
        "organizationId": org, "name": name,
        "description": "Ephemeral mock CLI smoke test",
    })
    path = f"{root}/{project['id']}"
    models = read_after_creation(f"{path}/ai-models")
    by_name = {model["model"]: model for model in models}
    project["projectAgent"]["completionModel"] = by_name["mock-gemini-2.0-flash"]
    project["projectAgent"]["semanticSearchModel"] = by_name["mock-gemini-embedding"]
    request(path, token=token, method="PUT", data=project)
    return project["id"]


class LoginForm(HTMLParser):
    action = None

    def handle_starttag(self, tag, attrs):
        attributes = dict(attrs)
        if tag == "form" and attributes.get("id") == "kc-form-login":
            self.action = attributes["action"]


def browser_login(binary, env):
    user_session = dict(env)
    user_session.pop("GENDOX_TOKEN", None)
    with socket.socket() as listener:
        listener.bind(("127.0.0.1", 0))
        callback_port = listener.getsockname()[1]
    with subprocess.Popen([binary, "login", "--no-browser", "--callback-port", str(callback_port)], env=user_session, text=True,
                          stdout=subprocess.PIPE, stderr=subprocess.PIPE) as process:
        try:
            assert "browser" in process.stderr.readline()
            url = process.stderr.readline().strip()
            assert urlparse(url).hostname in {"localhost", "127.0.0.1", "::1"}
            # Real browsers allow secure cookies on localhost. The ephemeral stack uses HTTP.
            cookies = CookieJar(DefaultCookiePolicy(secure_protocols=("http", "https")))
            browser = build_opener(HTTPCookieProcessor(cookies))
            with browser.open(url, timeout=20) as response:
                form = LoginForm()
                form.feed(response.read().decode())
            assert form.action
            credentials = urlencode({"username": "testuser1@test.com", "password": "123456789"}).encode()
            with browser.open(Request(form.action, credentials), timeout=20) as response:
                assert "/callback?" in response.geturl(), response.status
            stdout, stderr = process.communicate(timeout=15)
            assert process.returncode == 0 and "Signed in" in stdout, stderr
        finally:
            if process.poll() is None:
                process.kill()
    return user_session


def turn(binary, env, arguments, *, approve=None, stop=False):
    process = subprocess.Popen([binary, "chat", "--json", *arguments], env=env, text=True,
                               stdin=subprocess.PIPE, stdout=subprocess.PIPE)
    events = []
    stopped = False
    try:
        for line in process.stdout:
            event = json.loads(line)
            events.append(event)
            if event["event"] == "approval":
                assert approve is not None, events
                process.stdin.write(json.dumps({"toolCallId": event["data"]["toolCallId"], "approved": approve}) + "\n")
                process.stdin.flush()
            if stop and not stopped and event["event"] == "command_output" and "before-stop" in event["data"]["text"]:
                stopped = True
                process.send_signal(signal.SIGINT)
        assert process.wait(timeout=10) == 0, events
    finally:
        if process.poll() is None:
            process.kill()
            process.wait()
        process.stdin.close()
        process.stdout.close()
    assert events[-1]["event"] == "done", events
    return events


def get(events, kind):
    match = next((event["data"] for event in events if event["event"] == kind), None)
    assert match is not None, (kind, events)
    return match


def interactive_and_herdr(binary, env, thread, marker, root):
    if os.name == "nt":
        return
    import errno
    import fcntl
    import pty
    import struct
    import termios

    log = root / "herdr.log"
    client = root / "mock-herdr"
    client.write_text('''#!/bin/sh
printf '%s\n' "$*" >> "$GENDOX_SMOKE_HERDR_LOG"
''')
    client.chmod(0o700)
    env = dict(env, TERM="xterm-256color", HERDR_ENV="1", HERDR_PANE_ID="test-pane",
               HERDR_BIN_PATH=str(client), HERDR_SOCKET_PATH=str(root / "herdr.sock"),
               GENDOX_SMOKE_HERDR_LOG=str(log))
    terminal, child = pty.openpty()
    fcntl.ioctl(child, termios.TIOCSWINSZ, struct.pack("HHHH", 30, 110, 0, 0))
    output = bytearray()
    approved = False
    message = "[gendox-cli-smoke] allow"
    process = subprocess.Popen([binary, "chat", "--thread", thread, "--mode", "ask", message],
                               env=env, stdin=child, stdout=child, stderr=child)
    os.close(child)
    start = time.monotonic()
    try:
        while process.poll() is None and time.monotonic() - start < 25:
            if select.select([terminal], [], [], 0.1)[0]:
                try:
                    output.extend(os.read(terminal, 65536))
                except OSError as error:
                    if error.errno != errno.EIO:
                        raise
            if not approved and b"Run it?" in output and log.exists() and "--state blocked" in log.read_text():
                assert not marker.exists()
                os.write(terminal, b"y\r")
                approved = True
        assert process.poll() == 0 and approved and marker.exists(), bytes(output[-3000:])
        reports = log.read_text()
        assert "--state working" in reports and "--state blocked" in reports and "release-agent" in reports, reports
        assert f"chat --thread {thread}" in reports and "--tui" not in reports, reports
    finally:
        if process.poll() is None:
            process.kill()
        process.wait()
        os.close(terminal)
    print("Terminal approval and Herdr status, resume arguments and release passed")


def chat_commands(binary, env, api, token, project, thread):
    """/compact, /pin, /settle, /reopen and /threads in a terminal, with the change saved on the server."""
    if os.name == "nt":
        return
    import pty

    # Only stdin needs a terminal. Capture plain output so the test doesn't depend on editor redraws.
    def chat(*commands):
        terminal, child = pty.openpty()
        try:
            os.write(terminal, ("\n".join((*commands, "/quit")) + "\n").encode())
            return subprocess.run([binary, "chat", "--thread", thread], env=env, stdin=child,
                                  stdout=subprocess.PIPE, text=True, timeout=30, check=True).stdout
        finally:
            os.close(child)
            os.close(terminal)

    chat("/compact")
    messages = request(f"{api}/threads/{thread}/messages?size=100", token=token)["content"]
    assert any(m.get("name") == "context_summary" for m in messages), messages[:3]

    for command, expected in [("/pin", "PINNED"), ("/settle", "SETTLED"), ("/reopen", "ACTIVE")]:
        output = chat(command, "/threads", "")  # Enter leaves the list
        rows = request(f"{api}/threads?projectIdIn={project}&size=100&sort=conversationOrder", token=token)["content"]
        saved = next(row["preference"]["status"] for row in rows if row["id"] == thread)
        assert saved == expected, (command, saved, output)
        if expected != "ACTIVE":
            assert f"{expected.lower()} · " in output, output
    print("Compact, pin, settle, reopen and the ordered chat list passed")


def folder_grant(binary, env, thread, root):
    """In a terminal, a command in a folder that is not allowed asks to allow exactly that folder."""
    if os.name == "nt":
        return
    import errno
    import pty

    other = (root / "other").resolve()
    other.mkdir()
    terminal, child = pty.openpty()
    output = bytearray()
    answered = []
    process = subprocess.Popen([binary, "chat", "--thread", thread, "--mode", "ask", "--cwd", str(other),
                                "[gendox-cli-smoke] allow"], env=env, stdin=child, stdout=child, stderr=child)
    os.close(child)
    start = time.monotonic()
    try:
        while process.poll() is None and time.monotonic() - start < 25:
            if select.select([terminal], [], [], 0.1)[0]:
                try:
                    output.extend(os.read(terminal, 65536))
                except OSError as error:
                    if error.errno != errno.EIO:
                        raise
            for prompt in (b"Run it?", b"Allow writing in this folder?"):
                if prompt not in answered and prompt in output:
                    os.write(terminal, b"y\r")  # Enter, as a terminal sends it
                    answered.append(prompt)
        assert process.poll() == 0 and len(answered) == 2, bytes(output[-3000:])
        assert str(other).encode() in output and (other / "gendox-cli-marker.txt").exists(), bytes(output[-3000:])
        allowed = subprocess.run([binary, "folders", "list"], env=env, capture_output=True, text=True, check=True).stdout
        assert str(other) in allowed.splitlines(), allowed
    finally:
        if process.poll() is None:
            process.kill()
        process.wait()
        os.close(terminal)
    print("Folder grant for the requested folder passed")


def web_search_and_artifacts(binary, env, api, token, project):
    """The CLI channel gets web search and artifacts, and the CLI links an artifact to the web app."""
    org = next(o["id"] for o in request(f"{api}/profile", token=token)["organizations"]
               if any(p["id"] == project for p in o.get("projects", [])))
    path = f"{api}/organizations/{org}/projects/{project}"
    settings = request(path, token=token)
    skills = request(f"{api}/skills", token=token)
    skills = skills.get("content", skills) if isinstance(skills, dict) else skills
    artifacts = next(skill for skill in skills if skill["name"] == "artifacts")
    settings["projectAgent"].update(webSearchEnabled=True, webSearchProvider="MOCK")
    settings["projectAgent"]["agentSkills"] = (settings["projectAgent"].get("agentSkills") or []) + [
        {"skillId": artifacts["id"], "name": "artifacts"}]
    request(path, token=token, method="PUT", data=settings)

    events = turn(binary, env, ["--project", project, "Please search the web for gendox"])
    search = next(e for e in events if e["event"] == "tool_result" and e["data"]["name"] == "web_search")
    assert "example.com/mock-search/1" in search["data"]["result"], search
    plain = subprocess.run([binary, "chat", "--project", project, "--mode", "plan", "Please search the web for gendox"],
                           env=env, capture_output=True, text=True, stdin=subprocess.DEVNULL, timeout=60)
    assert "Searching the web: " in plain.stdout and "  1. Mock result 1" in plain.stdout, plain.stdout[-2000:]

    events = turn(binary, env, ["--project", project, "Please make an artifact about gendox"])
    made = next(e for e in events if e["event"] == "tool_result" and e["data"]["name"] == "create_artifact")
    link = urlparse(made["data"]["link"])
    artifact = json.loads(made["data"]["result"])["artifactId"]
    assert link.path == "/gendox/agent-home/" and f"projectId={project}" in link.query, link
    assert link.fragment.startswith("/artifact?threadId=") and f"artifactId={artifact}" in link.fragment, link
    print("Web search results and artifact link passed")


def server_tool_approval(binary, env, api, token, project):
    """A tool Gendox runs, set to ask first, waits for the user here: in JSON, at a pipe and in a background job."""
    org = next(o["id"] for o in request(f"{api}/profile", token=token)["organizations"]
               if any(p["id"] == project for p in o.get("projects", [])))
    path = f"{api}/organizations/{org}/projects/{project}"
    settings = request(path, token=token)
    before = settings["projectAgent"].get("aiTools") or []
    settings["projectAgent"]["aiTools"] = before + [{
        "type": "function", "execution": "ACTION", "requiresApproval": True, "jsonSchema": json.dumps({
            "name": "web_search", "description": "Search the web",
            "parameters": {"type": "object", "properties": {"query": {"type": "string"}}}})}]
    request(path, token=token, method="PUT", data=settings)
    question = "Please search the web for gendox"

    def search_result(events):
        return next(e["data"]["result"] for e in events if e["event"] == "tool_result" and e["data"]["name"] == "web_search")

    # every mode asks, Auto included: the mode is about commands on this computer
    events = turn(binary, env, ["--project", project, "--mode", "auto", question], approve=True)
    asked = get(events, "approval")
    assert asked["name"] == "web_search" and "query" in asked["arguments"] and "command" not in asked, asked
    assert get(events, "local_result")["result"] == {"approved": True}, events
    assert "example.com/mock-search/1" in search_result(events), events

    thread = get(events, "start")["threadId"]
    events = turn(binary, env, ["--thread", thread, question], approve=False)
    assert get(events, "local_result")["result"]["declined"] is True, events
    tools = [m for m in request(f"{api}/threads/{thread}/messages?size=100", token=token)["content"]
             if m["role"] == "tool" and m["name"] == "web_search"]
    assert len(tools) == 2 and sum("declined" in m["value"] for m in tools) == 1, tools

    # with nobody to ask, nothing runs
    plain = subprocess.run([binary, "ask", "--project", project, question], env=env, capture_output=True, text=True,
                           stdin=subprocess.DEVNULL, timeout=60)
    assert "Allow the agent to use this tool?" in plain.stdout and "Tool call declined." in plain.stdout, plain.stdout[-2000:]
    assert "Mock result 1" not in plain.stdout, plain.stdout[-2000:]

    job = subprocess.run([binary, "ask", "--detach", "--project", project, question],
                         env=env, capture_output=True, text=True, timeout=60, check=True).stdout.split()[1]
    wait_for_job(binary, env, job, "waiting")
    approved = subprocess.run([binary, "approve", job], env=env, check=True, capture_output=True, text=True).stdout
    assert approved.startswith("Approved: web_search {"), approved
    wait_for_job(binary, env, job, "done")
    watched = subprocess.run([binary, "watch", job], env=env, capture_output=True, text=True, timeout=30, stdin=subprocess.DEVNULL)
    assert "Mock result 1" in watched.stdout, watched.stdout[-2000:]

    settings = request(path, token=token)
    settings["projectAgent"]["aiTools"] = before
    request(path, token=token, method="PUT", data=settings)
    print("Approval of a tool Gendox runs passed: allowed, declined, nobody to ask, background job")


def wait_for_job(binary, env, job, state):
    status = ""
    for _ in range(50):
        status = subprocess.run([binary, "status"], env=env, capture_output=True, text=True, check=True).stdout
        if f"{job}  {state}" in status:
            return
        time.sleep(0.3)
    raise AssertionError(status)


def model_choice(binary, env, api, token, project):
    """--model answers one run with another model, also after a local command; an unknown one is refused."""
    org = next(o["id"] for o in request(f"{api}/profile", token=token)["organizations"]
               if any(p["id"] == project for p in o.get("projects", [])))
    path = f"{api}/organizations/{org}/projects/{project}"
    settings = request(path, token=token)
    mock = settings["projectAgent"]["completionModel"]
    # the agent's own model has no key here: only the chosen one can answer, before and after the command
    other = next(m for m in request(f"{path}/ai-models", token=token)
                 if m["aiModelType"]["name"] == "COMPLETION_MODEL" and "mock" not in m["model"]
                 and m["modelTierType"] == mock["modelTierType"])  # one the plan allows
    settings["projectAgent"]["completionModel"] = other
    request(path, token=token, method="PUT", data=settings)
    try:
        events = turn(binary, env, ["--project", project, "--model", mock["model"].upper(), "--mode", "auto",
                                    "[gendox-cli-smoke] allow"])
        assert get(events, "local_result")["result"]["exit_code"] == 0, events
        assert "MOCK GEMINI" in "".join(e["data"].get("text", "") for e in events if e["event"] == "delta"), events
    finally:
        settings["projectAgent"]["completionModel"] = mock
        request(path, token=token, method="PUT", data=settings)
    unknown = subprocess.run([binary, "ask", "--project", project, "--model", "no-such-model", "hello"],
                             env=env, capture_output=True, text=True, stdin=subprocess.DEVNULL, timeout=30)
    assert unknown.returncode != 0 and "No model no-such-model" in unknown.stderr, unknown.stderr
    print("Chosen model answered the whole turn; an unknown one was refused")


def background_job(binary, env, project, root):
    """ask --detach runs one turn in the background; status, approve and watch follow and answer it."""
    work = (root / "job").resolve()
    work.mkdir()
    # a background job cannot ask for a folder: it must be allowed beforehand
    subprocess.run([binary, "folders", "allow", work], env=env, check=True)
    started = subprocess.run([binary, "ask", "--project", project, "--cwd", str(work), "[gendox-cli-smoke] allow"],
                             env=dict(env), capture_output=True, text=True, timeout=60)
    assert started.returncode == 0 and "Continue this chat" in started.stdout, started
    assert not (work / "gendox-cli-marker.txt").exists(), "Ask mode ran a command without approval"

    out = subprocess.run([binary, "ask", "--detach", "--project", project, "--cwd", str(work), "[gendox-cli-smoke] allow"],
                         env=env, capture_output=True, text=True, timeout=60, check=True).stdout
    job = out.split()[1]
    status = ""
    for _ in range(50):
        status = subprocess.run([binary, "status"], env=env, capture_output=True, text=True, check=True).stdout
        if f"{job}  waiting" in status:
            break
        time.sleep(0.3)
    assert f"{job}  waiting" in status, status
    subprocess.run([binary, "approve", job], env=env, check=True, capture_output=True)
    for _ in range(50):
        status = subprocess.run([binary, "status"], env=env, capture_output=True, text=True, check=True).stdout
        if f"{job}  done" in status:
            break
        time.sleep(0.3)
    assert f"{job}  done" in status and (work / "gendox-cli-marker.txt").exists(), status
    watched = subprocess.run([binary, "watch", job], env=env, capture_output=True, text=True, timeout=30, stdin=subprocess.DEVNULL)
    assert "gendox-cli-ok" in watched.stdout and "The job is done." in watched.stdout, watched.stdout[-2000:]

    out = subprocess.run([binary, "ask", "--detach", "--project", project, "--mode", "auto", "[gendox-cli-smoke] stop"],
                         env=env, capture_output=True, text=True, timeout=60, check=True).stdout
    job = out.split()[1]
    time.sleep(2)
    stopped = subprocess.run([binary, "stop", job], env=env, capture_output=True, text=True, timeout=30, check=True).stdout
    assert "stopped" in stopped, stopped
    print("Background job, approval, watch and stop passed")


def logout(binary, env):
    """logout revokes the refresh token at the issuer and removes the sign-in, but remembers the server."""
    session_file = Path(env["GENDOX_CONFIG_DIR"]) / "cli-credentials.json"
    session = json.loads(session_file.read_text())
    out = subprocess.run([binary, "logout"], env=env, capture_output=True, text=True, timeout=30, check=True).stdout
    assert out.startswith("Signed out of ") and "could not be reached" not in out, out
    assert not session_file.exists()
    try:
        request(session["token_endpoint"], form=True, data={
            "grant_type": "refresh_token", "client_id": session["client_id"], "refresh_token": session["refresh_token"]})
        raise AssertionError("The refresh token still works after logout")
    except RuntimeError as error:
        assert "400" in str(error), error
    without_server = {k: v for k, v in env.items() if k != "GENDOX_SERVER"}
    again = subprocess.run([binary, "ask", "hello"], env=without_server, capture_output=True, text=True, timeout=30)
    assert again.returncode != 0 and "gendox login" in again.stderr and "Choose a server" not in again.stderr, again.stderr
    assert subprocess.run([binary, "logout"], env=env, capture_output=True, text=True, check=True).stdout.strip() == "Not signed in."
    print("Logout revoked the session and kept the server")


def watch_in_herdr(binary, env, project, root):
    """gendox watch in a Herdr pane reports the job's state and resumes as the same watch."""
    if os.name == "nt":
        return
    import errno
    import pty

    work = (root / "herdr-job").resolve()
    work.mkdir()
    subprocess.run([binary, "folders", "allow", work], env=env, check=True)
    out = subprocess.run([binary, "ask", "--detach", "--project", project, "--cwd", str(work), "[gendox-cli-smoke] allow"],
                         env=env, capture_output=True, text=True, timeout=60, check=True).stdout
    job = out.split()[1]
    log = root / "herdr-watch.log"
    full_job = next((Path(env["GENDOX_CONFIG_DIR"]) / "jobs").glob(f"{job}*")).name
    client = root / "mock-herdr-watch"
    client.write_text("#!/bin/sh\nprintf '%s\\n' \"$*\" >> \"$GENDOX_SMOKE_HERDR_LOG\"\n")
    client.chmod(0o700)
    pane = dict(env, TERM="xterm-256color", HERDR_ENV="1", HERDR_PANE_ID="watch-pane",
                HERDR_BIN_PATH=str(client), HERDR_SOCKET_PATH=str(root / "herdr.sock"), GENDOX_SMOKE_HERDR_LOG=str(log))
    terminal, child = pty.openpty()
    process = subprocess.Popen([binary, "watch", job], env=pane, stdin=child, stdout=child, stderr=child)
    os.close(child)
    output = bytearray()
    approved = False
    start = time.monotonic()
    try:
        while process.poll() is None and time.monotonic() - start < 30:
            if select.select([terminal], [], [], 0.1)[0]:
                try:
                    output.extend(os.read(terminal, 65536))
                except OSError as error:
                    if error.errno != errno.EIO:
                        raise
            reports = log.read_text() if log.exists() else ""
            if not approved and b"Run it?" in output and "--state blocked" in reports:
                os.write(terminal, b"y\r")
                approved = True
        assert process.poll() == 0 and approved and (work / "gendox-cli-marker.txt").exists(), bytes(output[-2000:])
        reports = log.read_text()
        assert "--message Command approval" in reports and f"--agent-session-id job-{full_job} -- gendox watch {full_job}" in reports, reports
        assert "--state idle" in reports and "release-agent watch-pane" in reports, reports
    finally:
        if process.poll() is None:
            process.kill()
        process.wait()
        os.close(terminal)
    print("Watch in Herdr reported the job and resumed as the same watch")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("binary", type=Path)
    parser.add_argument("--api", required=True)
    parser.add_argument("--keycloak", required=True)
    args = parser.parse_args()
    api = args.api.rstrip("/")
    keycloak = args.keycloak.rstrip("/")
    assert all(urlparse(url).hostname in {"localhost", "127.0.0.1", "::1"} for url in (api, keycloak))
    token = request(f"{keycloak}/realms/gendox-idp-prod/protocol/openid-connect/token", form=True, data={
        "grant_type": "password", "client_id": "gendox-dev-test-client", "username": "testuser1@test.com",
        "password": "123456789", "scope": "openid email",
    })["access_token"]
    project = mock_project(api, token)
    binary = str(args.binary.resolve())
    # beside the binary, not in the temporary folder, which commands may write to on macOS
    with tempfile.TemporaryDirectory(prefix="gendox-cli-smoke-", dir=args.binary.resolve().parent) as root:
        root = Path(root).resolve()
        env = dict(os.environ, GENDOX_SERVER=api, GENDOX_TOKEN=token, GENDOX_CONFIG_DIR=str(root / "config"))
        work = root / "work"
        work.mkdir()
        marker = work / "gendox-cli-marker.txt"
        subprocess.run([binary, "folders", "allow", work], env=env, check=True)
        subprocess.run([binary, "folders", "use", work], env=env, check=True)
        events = turn(binary, env, ["--project", project, "[gendox-cli-smoke] allow"], approve=True)
        thread = get(events, "start")["threadId"]
        assert get(events, "local_result")["result"]["exit_code"] == 0, events
        assert "gendox-cli-ok" in get(events, "command_output")["text"]
        assert "gendox-cli-ok" in marker.read_text()
        marker.unlink()
        print("Approved command, live output and saved thread passed")

        events = turn(binary, env, ["--thread", thread, "[gendox-cli-smoke] deny"], approve=False)
        assert get(events, "local_result")["result"] == {"declined": True} and not marker.exists()
        assert get(events, "start")["threadId"] == thread
        print("Reopened thread and declined command passed")

        events = turn(binary, env, ["--thread", thread, "--mode", "auto", "[gendox-cli-smoke] outside"])
        result = get(events, "local_result")["result"]
        assert result["exit_code"] != 0 and not (root / "gendox-cli-outside.txt").exists(), result
        print("Out-of-scope write denied in Auto mode")

        events = turn(binary, env, ["--thread", thread, "--mode", "plan", "[gendox-cli-smoke] allow"])
        assert not any(e["event"] == "local_result" for e in events) and not marker.exists()
        print("Plan mode omitted the local command")

        events = turn(binary, env, ["--thread", thread, "--mode", "auto", "[gendox-cli-smoke] stop"], stop=True)
        result = get(events, "local_result")["result"]
        assert result["exit_code"] == 130 and "after-stop" not in result["stdout"], result
        print("Ctrl+C cancelled the command and returned its result")

        messages = request(f"{api}/threads/{thread}/messages?size=100", token=token)["content"]
        assert any(message["role"] == "tool" for message in messages) and any(message["role"] == "assistant" for message in messages)
        print(f"Verified persisted tool results and assistant messages in thread {thread}")
        chat_commands(binary, env, api, token, project, thread)
        folder_grant(binary, env, thread, root)
        web_search_and_artifacts(binary, env, api, token, project)
        server_tool_approval(binary, env, api, token, project)
        model_choice(binary, env, api, token, project)
        marker.unlink()
        background_job(binary, env, project, root)
        watch_in_herdr(binary, env, project, root)

        signed_in = browser_login(binary, env)
        events = turn(binary, signed_in, ["--thread", thread, "--mode", "plan", "Verify CLI sign-in"])
        assert get(events, "start")["threadId"] == thread
        print("Browser PKCE sign-in and signed-in conversation passed")
        interactive_and_herdr(binary, signed_in, thread, marker, root)
        logout(binary, signed_in)


if __name__ == "__main__":
    main()
