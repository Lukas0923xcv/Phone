#!/usr/bin/env python3
"""
A stand-in for the Claude Messages API, for the emulator tests.

The debug build of the launcher can be pointed at this server instead of
api.anthropic.com. The server answers from a script the test sets up, keeps
every request it got, and refuses what the real API refuses: a wrong key, a
tool call without its result, and reasoning (a thinking block) that comes back
under another model, another tool list or other messages than it was made with.
That last check is the error the launcher once ran into on a real phone.

No request leaves the machine and no API key is needed.

Run this file by itself for a self-test of the server: python3 ci/fake_claude.py
"""

import base64
import collections
import http.server
import json
import threading
import time
import urllib.error
import urllib.request

FAST = "claude-haiku-5-5"
STRONG = "claude-opus-5-5"
FALLBACK_BETA = "server-side-fallback-2026-07-01"

# The system prompts of the launcher's side jobs. Everything else is the chat.
NOTIFICATION_SYSTEM = "You sort phone notifications"
SORT_SYSTEM = "You sort apps into home screen folders"
PHOTO_SYSTEM = "You pick photos"

FORBIDDEN_PARAMETERS = ("thinking", "temperature", "top_p", "top_k", "tool_choice")


class Answer:
    def __init__(self, words="", calls=(), status=200, kind="", message="", delay=0.0, stop_reason=None, reasoning=True):
        self.words = words
        self.calls = list(calls)
        self.status = status
        self.kind = kind
        self.message = message
        self.delay = delay
        self.stop_reason = stop_reason
        self.reasoning = reasoning


def text(words, delay=0.0):
    """Claude says something and is done."""
    return Answer(words=words, delay=delay)


def tool(name, arguments=None, words="", delay=0.0):
    """Claude calls one tool."""
    return Answer(words=words, calls=[(name, arguments or {})], delay=delay)


def tools(calls, words=""):
    """Claude calls several tools in one answer."""
    return Answer(words=words, calls=calls)


def error(status, kind, message):
    """The API refuses the request the way it does for a wrong key, missing credit or overload."""
    return Answer(status=status, kind=kind, message=message)


class Request:
    def __init__(self, headers, body):
        self.headers = headers
        self.body = body
        self.time = time.time()
        self.model = body.get("model", "")
        self.system = body.get("system", "") if isinstance(body.get("system", ""), str) else ""
        self.messages = body.get("messages", [])
        self.tool_names = [t.get("name") for t in body.get("tools", []) if isinstance(t, dict)]
        if self.system.startswith(NOTIFICATION_SYSTEM):
            self.kind = "notification"
        elif self.system.startswith(SORT_SYSTEM):
            self.kind = "sort"
        elif self.system.startswith(PHOTO_SYSTEM):
            self.kind = "photo"
        else:
            self.kind = "chat"

    @property
    def first_text(self):
        """The text of the first message, which in a chat holds the earlier chat, the state and the request."""
        return _text_of(self.messages[0]) if self.messages else ""

    @property
    def last_text(self):
        return _text_of(self.messages[-1]) if self.messages else ""

    @property
    def user_request(self):
        """What the user typed, as the launcher passes it on."""
        marker = "The user's request: "
        position = self.first_text.rfind(marker)
        return self.first_text[position + len(marker):] if position >= 0 else ""

    @property
    def tool_results(self):
        """The results in the last message, as (tool_use_id, text, is_error)."""
        last = self.messages[-1] if self.messages else {}
        content = last.get("content")
        if not isinstance(content, list):
            return []
        return [(b.get("tool_use_id"), b.get("content"), bool(b.get("is_error")))
                for b in content if isinstance(b, dict) and b.get("type") == "tool_result"]


def _text_of(message):
    content = message.get("content")
    if isinstance(content, str):
        return content
    if isinstance(content, list):
        return "\n".join(b.get("text", "") for b in content if isinstance(b, dict) and b.get("type") == "text")
    return ""


def _fingerprint(model, system, tools_value, messages):
    return json.dumps([model, system, tools_value, messages], sort_keys=True, ensure_ascii=False)


class FakeClaude:
    def __init__(self, key):
        self.key = key
        self.lock = threading.Lock()
        self.requests = []
        self.script = collections.deque()
        # What the launcher did that the real API would refuse, or that no answer was scripted for.
        self.problems = []
        self.issued = {}
        self.counter = 0
        # The side jobs answer by these, which a test can replace.
        self.on_notification = lambda request: "KEEP"
        self.on_sort = lambda request: ""
        self.on_photo = lambda request: "1"
        self.server = None
        self.port = 0

    # The test's side

    def expect(self, *answers):
        """Queues answers for the next chat requests, in order. An answer can be a function of the request."""
        with self.lock:
            self.script.extend(answers)

    def of_kind(self, kind):
        with self.lock:
            return [r for r in self.requests if r.kind == kind]

    @property
    def chats(self):
        return self.of_kind("chat")

    def clear(self):
        """Forgets the requests, the script and the problems, between two steps of a test."""
        with self.lock:
            self.requests.clear()
            self.script.clear()
            self.problems.clear()

    def take_problems(self):
        with self.lock:
            found = list(self.problems)
            self.problems.clear()
            return found

    def wait_for(self, condition, timeout=30.0):
        """Waits until condition(self) is true. Returns whether it became true."""
        deadline = time.time() + timeout
        while time.time() < deadline:
            if condition(self):
                return True
            time.sleep(0.2)
        return condition(self)

    # The server

    def start(self, port=0):
        fake = self

        class Handler(http.server.BaseHTTPRequestHandler):
            protocol_version = "HTTP/1.1"

            def log_message(self, *args):
                pass

            def _send(self, status, payload, content_type="application/json"):
                data = payload if isinstance(payload, bytes) else json.dumps(payload).encode("utf-8")
                self.send_response(status)
                self.send_header("content-type", content_type)
                self.send_header("content-length", str(len(data)))
                self.send_header("connection", "close")
                self.end_headers()
                self.wfile.write(data)
                self.close_connection = True

            def do_GET(self):
                self._send(200, b"pong", "text/plain")

            def do_POST(self):
                length = int(self.headers.get("content-length") or 0)
                raw = self.rfile.read(length)
                headers = {name.lower(): value for name, value in self.headers.items()}
                status, payload, delay = fake.handle(self.path, headers, raw)
                if delay:
                    time.sleep(delay)
                try:
                    self._send(status, payload)
                except OSError:
                    # The launcher gave up on the request, which "New chat" does on purpose.
                    pass

        self.server = http.server.ThreadingHTTPServer(("127.0.0.1", port), Handler)
        self.server.daemon_threads = True
        self.port = self.server.server_address[1]
        threading.Thread(target=self.server.serve_forever, daemon=True).start()
        return self.port

    def stop(self):
        if self.server is not None:
            self.server.shutdown()
            self.server.server_close()
            self.server = None

    # One request

    def handle(self, path, headers, raw):
        """Returns (status, body, seconds to wait before answering)."""
        if path.split("?")[0] != "/v1/messages":
            return self._refuse(404, "not_found_error", f"no such path: {path}", note=True)
        if headers.get("x-api-key") != self.key:
            # Not a problem of the launcher: a test may send a wrong key on purpose.
            return (*_error(401, "authentication_error", "invalid x-api-key"), 0.0)
        if not headers.get("anthropic-version"):
            return self._refuse(400, "invalid_request_error", "anthropic-version: header is required", note=True)
        try:
            body = json.loads(raw.decode("utf-8"))
        except (ValueError, UnicodeDecodeError):
            return self._refuse(400, "invalid_request_error", "The request body is not valid JSON", note=True)
        if not isinstance(body, dict):
            return self._refuse(400, "invalid_request_error", "The request body is not an object", note=True)

        request = Request(headers, body)
        with self.lock:
            self.requests.append(request)
        refusal = self._check(request)
        if refusal is not None:
            return self._refuse(400, "invalid_request_error", refusal, note=True)

        if request.kind != "chat":
            problem = _photo_problem(request) if request.kind == "photo" else None
            if problem:
                return self._refuse(400, "invalid_request_error", problem, note=True)
            side_job = {"notification": self.on_notification, "sort": self.on_sort, "photo": self.on_photo}[request.kind]
            try:
                answer = text(str(side_job(request)))
            except Exception as failure:  # A check inside the test's answer failed.
                with self.lock:
                    self.problems.append(f"{type(failure).__name__}: {failure}")
                answer = text("")
        else:
            with self.lock:
                answer = self.script.popleft() if self.script else None
            if answer is None:
                with self.lock:
                    self.problems.append(f"a chat request nobody scripted an answer for: {request.user_request[:120]!r}")
                answer = text("(the test scripted no answer for this)")
            elif callable(answer):
                try:
                    answer = answer(request)
                except Exception as failure:  # A check inside a scripted answer failed.
                    with self.lock:
                        self.problems.append(f"{type(failure).__name__}: {failure}")
                    answer = text("(the scripted answer failed)")

        if answer.status != 200:
            return (*_error(answer.status, answer.kind, answer.message), answer.delay)
        return 200, self._message(request, answer), answer.delay

    def _refuse(self, status, kind, message, note):
        if note:
            with self.lock:
                self.problems.append(f"HTTP {status}: {message}")
        return (*_error(status, kind, message), 0.0)

    def _check(self, request):
        """What the real API would refuse about this request, or None."""
        body = request.body
        if request.model not in (FAST, STRONG):
            return f"model: unknown model {request.model!r}"
        if not isinstance(body.get("max_tokens"), int) or body["max_tokens"] < 1:
            return "max_tokens: field required"
        messages = body.get("messages")
        if not isinstance(messages, list) or not messages:
            return "messages: at least one message is required"
        if messages[0].get("role") != "user":
            return "messages: first message must use the \"user\" role"
        if messages[-1].get("role") != "user":
            return "messages: the conversation must end with a user message"
        for name in FORBIDDEN_PARAMETERS:
            if name in body:
                return f"{name}: the launcher is not meant to send this parameter"
        beta = request.headers.get("anthropic-beta", "")
        if "fallbacks" in body and FALLBACK_BETA not in beta:
            return "fallbacks: Extra inputs are not permitted"
        if request.model == STRONG and "fallbacks" not in body:
            return "the larger model is meant to be asked with a fallback"
        tool_list = body.get("tools", [])
        names = [t.get("name") for t in tool_list]
        if len(names) != len(set(names)):
            return "tools: Tool names must be unique."
        for entry in tool_list:
            if not entry.get("name") or not isinstance(entry.get("input_schema"), dict):
                return "tools: each tool needs a name and an input_schema"

        for index, message in enumerate(messages):
            content = message.get("content")
            if message.get("role") != "assistant" or not isinstance(content, list):
                continue
            # Reasoning is valid only in the conversation it was made in.
            for position, block in enumerate(content):
                if block.get("type") not in ("thinking", "redacted_thinking"):
                    continue
                made_with = self.issued.get(block.get("signature"))
                now = _fingerprint(request.model, body.get("system"), tool_list, messages[:index])
                if made_with != now:
                    return (f"messages.{index}.content.{position}: Invalid `signature` in `thinking` block. "
                            "The block is bound to a different conversation: thinking blocks are only valid "
                            "when the model, the tools and all earlier messages are the ones they were produced with.")
            # Every tool call is answered in the very next message.
            used = [b.get("id") for b in content if b.get("type") == "tool_use"]
            if used:
                following = messages[index + 1] if index + 1 < len(messages) else {}
                results = following.get("content") if following.get("role") == "user" else None
                answered = [b.get("tool_use_id") for b in results if isinstance(b, dict) and b.get("type") == "tool_result"] \
                    if isinstance(results, list) else []
                missing = [i for i in used if i not in answered]
                if missing:
                    return (f"messages.{index + 1}: `tool_use` ids were found without `tool_result` blocks "
                            f"immediately after: {', '.join(map(str, missing))}.")
        return None

    def _message(self, request, answer):
        with self.lock:
            self.counter += 1
            number = self.counter
            content = []
            if answer.reasoning:
                signature = f"sig-{number}"
                self.issued[signature] = _fingerprint(
                    request.model, request.body.get("system"), request.body.get("tools", []), request.messages)
                content.append({"type": "thinking", "thinking": "", "signature": signature})
        if answer.words:
            content.append({"type": "text", "text": answer.words})
        for position, (name, arguments) in enumerate(answer.calls):
            content.append({"type": "tool_use", "id": f"toolu_{number}_{position}", "name": name, "input": arguments})
        return {
            "id": f"msg_{number}",
            "type": "message",
            "role": "assistant",
            "model": request.model,
            "content": content,
            "stop_reason": answer.stop_reason or ("tool_use" if answer.calls else "end_turn"),
            "stop_sequence": None,
            "usage": {"input_tokens": 100, "output_tokens": 20},
        }


def _error(status, kind, message):
    return status, {"type": "error", "error": {"type": kind, "message": message}}


def _photo_problem(request):
    """The wallpaper search sends one JPEG sheet of previews and a question."""
    content = request.messages[0].get("content")
    if not isinstance(content, list):
        return "the photo request has no picture"
    images = [b for b in content if b.get("type") == "image"]
    if len(images) != 1:
        return f"the photo request has {len(images)} pictures instead of one"
    source = images[0].get("source", {})
    if source.get("type") != "base64" or source.get("media_type") != "image/jpeg":
        return "the picture is not a base64 JPEG"
    try:
        data = base64.b64decode(source.get("data", ""), validate=True)
    except ValueError:
        return "the picture is not valid base64"
    if data[:3] != b"\xff\xd8\xff" or len(data) < 500:
        return "the picture is not a JPEG"
    return None


# Self-test

def _post(port, key, body, beta=None):
    headers = {"content-type": "application/json", "x-api-key": key, "anthropic-version": "2026-10-21"}
    if beta:
        headers["anthropic-beta"] = beta
    request = urllib.request.Request(
        f"http://127.0.0.1:{port}/v1/messages", data=json.dumps(body).encode("utf-8"), headers=headers, method="POST")
    try:
        with urllib.request.urlopen(request, timeout=10) as response:
            return response.status, json.loads(response.read())
    except urllib.error.HTTPError as failure:
        return failure.code, json.loads(failure.read())


def self_test():
    key = "sk-ant-self-test-000000000000"
    fake = FakeClaude(key)
    port = fake.start()
    one_tool = [{"name": "set_timer", "description": "x", "input_schema": {"type": "object"}}]
    two_tools = one_tool + [{"name": "use_stronger_model", "description": "x", "input_schema": {"type": "object"}}]
    hello = [{"role": "user", "content": "Current state of the phone:\nnothing\nThe user's request: hello"}]

    def body(model, messages, tool_list=None, **more):
        made = {"model": model, "max_tokens": 100, "system": "You run a phone launcher.", "messages": messages}
        if tool_list:
            made["tools"] = tool_list
        made.update(more)
        return made

    with urllib.request.urlopen(f"http://127.0.0.1:{port}/ping", timeout=5) as response:
        assert response.read() == b"pong"

    status, answer = _post(port, "sk-ant-wrong", body(FAST, hello))
    assert status == 401 and answer["error"]["type"] == "authentication_error", answer
    assert not fake.problems and not fake.requests

    # A plain answer.
    fake.expect(text("Hi."))
    status, answer = _post(port, key, body(FAST, hello, two_tools))
    assert status == 200 and answer["stop_reason"] == "end_turn", answer
    assert [b["type"] for b in answer["content"]] == ["thinking", "text"]
    assert fake.chats[-1].user_request == "hello" and fake.chats[-1].tool_names == ["set_timer", "use_stronger_model"]

    # A tool call, its result, the final words.
    fake.expect(tool("set_timer", {"seconds": 60}), lambda r: text("result was " + r.tool_results[0][1]))
    status, first = _post(port, key, body(FAST, hello, two_tools))
    assert status == 200 and first["stop_reason"] == "tool_use", first
    use = next(b for b in first["content"] if b["type"] == "tool_use")
    grown = hello + [
        {"role": "assistant", "content": first["content"]},
        {"role": "user", "content": [{"type": "tool_result", "tool_use_id": use["id"], "content": "Queued.", "is_error": False}]},
    ]
    status, second = _post(port, key, body(FAST, grown, two_tools))
    assert status == 200 and second["content"][-1]["text"] == "result was Queued.", second
    assert not fake.problems, fake.problems

    # The same reasoning under another tool list: what the launcher once did after a large request.
    status, refused = _post(port, key, body(FAST, grown, one_tool))
    assert status == 400 and "Invalid `signature` in `thinking` block" in refused["error"]["message"], refused
    # Under another model.
    status, refused = _post(port, key, body(STRONG, grown, two_tools, fallbacks="default"), beta=FALLBACK_BETA)
    assert status == 400 and "signature" in refused["error"]["message"], refused
    # After other messages.
    moved = [{"role": "user", "content": "something else"}] + grown[1:]
    status, refused = _post(port, key, body(FAST, moved, two_tools))
    assert status == 400 and "signature" in refused["error"]["message"], refused
    # A made-up signature.
    forged = json.loads(json.dumps(grown))
    forged[1]["content"][0]["signature"] = "sig-999"
    status, refused = _post(port, key, body(FAST, forged, two_tools))
    assert status == 400, refused
    # Without the reasoning the same messages are fine, which is the way out the API names.
    stripped = json.loads(json.dumps(grown))
    stripped[1]["content"] = [b for b in stripped[1]["content"] if b["type"] != "thinking"]
    fake.expect(text("fine"))
    status, fine = _post(port, key, body(FAST, stripped, one_tool))
    assert status == 200, fine
    assert len(fake.take_problems()) == 4

    # A tool call nobody answered.
    unanswered = hello + [{"role": "assistant", "content": first["content"]}, {"role": "user", "content": "never mind"}]
    status, refused = _post(port, key, body(FAST, unanswered, two_tools))
    assert status == 400 and "without `tool_result`" in refused["error"]["message"], refused

    # The larger model needs its fallback and the header that allows it.
    status, refused = _post(port, key, body(STRONG, hello, one_tool))
    assert status == 400, refused
    status, refused = _post(port, key, body(STRONG, hello, one_tool, fallbacks="default"))
    assert status == 400 and "fallbacks" in refused["error"]["message"], refused
    fake.expect(text("large"))
    status, large = _post(port, key, body(STRONG, hello, one_tool, fallbacks="default"), beta=FALLBACK_BETA)
    assert status == 200 and large["model"] == STRONG, large

    # Parameters the launcher is not meant to send, and broken requests.
    for extra in ({"thinking": {"type": "adaptive"}}, {"temperature": 0.5}, {"tool_choice": {"type": "any"}}):
        status, refused = _post(port, key, body(FAST, hello, two_tools, **extra))
        assert status == 400, (extra, refused)
    for broken in (body("gpt-4", hello), body(FAST, []), body(FAST, [{"role": "assistant", "content": "hi"}]),
                   body(FAST, hello + [{"role": "assistant", "content": "prefill"}]),
                   body(FAST, hello, one_tool + one_tool)):
        status, refused = _post(port, key, broken)
        assert status == 400, (broken, refused)
    fake.take_problems()

    # Errors a test asks for.
    fake.expect(error(529, "overloaded_error", "Overloaded"), error(400, "invalid_request_error", "Your credit balance is too low"))
    assert _post(port, key, body(FAST, hello))[0] == 529
    status, refused = _post(port, key, body(FAST, hello))
    assert status == 400 and "credit" in refused["error"]["message"]
    assert not fake.take_problems()

    # A chat request without a scripted answer is a problem of the test, and is reported.
    status, answer = _post(port, key, body(FAST, hello))
    assert status == 200 and len(fake.take_problems()) == 1

    # A scripted answer that fails its own check is reported too.
    def demanding(request):
        raise AssertionError("the request was not what the test expected")
    fake.expect(demanding)
    status, answer = _post(port, key, body(FAST, hello))
    assert status == 200 and "AssertionError" in fake.take_problems()[0]

    # The side jobs.
    sort_body = {"model": FAST, "max_tokens": 100, "system": "You sort phone notifications for one user.",
                 "messages": [{"role": "user", "content": "App: Shop\nTitle: Sale\nText: 70% off"}]}
    fake.on_notification = lambda r: "REMOVE" if "Sale" in r.first_text else "KEEP"
    status, answer = _post(port, key, sort_body)
    assert status == 200 and answer["content"][-1]["text"] == "REMOVE" and fake.of_kind("notification")
    jpeg = base64.b64encode(b"\xff\xd8\xff\xe0" + b"\x00" * 600).decode("ascii")
    photo_body = {"model": FAST, "max_tokens": 100, "system": "You pick photos for a phone's wallpaper.", "messages": [
        {"role": "user", "content": [
            {"type": "image", "source": {"type": "base64", "media_type": "image/jpeg", "data": jpeg}},
            {"type": "text", "text": "These are 3 photos"}]}]}
    fake.on_photo = lambda r: 2
    status, answer = _post(port, key, photo_body)
    assert status == 200 and answer["content"][-1]["text"] == "2", answer
    photo_body["messages"][0]["content"][0]["source"]["data"] = base64.b64encode(b"not a picture").decode("ascii")
    assert _post(port, key, photo_body)[0] == 400
    fake.take_problems()

    # A slow answer arrives late, and the server takes other requests meanwhile.
    fake.expect(text("slow", delay=1.0))
    started = time.time()
    results = []
    slow = threading.Thread(target=lambda: results.append(_post(port, key, body(FAST, hello))))
    slow.start()
    time.sleep(0.2)
    assert _post(port, key, sort_body)[0] == 200 and time.time() - started < 0.9
    slow.join()
    assert results[0][0] == 200 and time.time() - started >= 1.0

    assert fake.wait_for(lambda f: len(f.chats) > 3, timeout=1)
    fake.clear()
    assert not fake.requests and not fake.script
    fake.stop()
    print("fake Claude self-test OK")


if __name__ == "__main__":
    self_test()
