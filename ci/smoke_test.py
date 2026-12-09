#!/usr/bin/env python3
"""
Smoke test for the debug build on an Android emulator, driven through adb.

Usage: smoke_test.py <apk> <output directory>

The test installs the app and walks through the safety switch (on, the
question whether to keep it, off, the crash guard, the unanswered question,
the Quick Settings tile) and through the home screen (app list, drag and drop,
folders, the dock, widgets, settings, a restart and an update). Every step
leaves screenshots in the output directory. Exit code 0 means no step failed.
"""

import calendar
import math
import os
import re
import struct
import subprocess
import sys
import time
import traceback
import xml.etree.ElementTree as ET
import zlib

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import fake_claude  # noqa: E402  (the stand-in for the Claude API, next to this file)

NAMESPACE = "io.github.lukas0923xcv.phonelauncher"
# The debug build unless SMOKE_APP_ID names another one. The release build has no ".debug" at the end.
APP_ID = os.environ.get("SMOKE_APP_ID", NAMESPACE + ".debug")
# Only the debug build can be told to fail on purpose, and only its files can be read from the shell.
DEBUG_BUILD = APP_ID.endswith(".debug")
SWITCH_SCREEN = f"{APP_ID}/{NAMESPACE}.safety.SwitchActivity"
TILE = f"{APP_ID}/{NAMESPACE}.safety.SwitchTileService"
LOCK_SERVICE = f"{APP_ID}/{NAMESPACE}.home.LockService"
CLEANUP_SERVICE = f"{APP_ID}/{NAMESPACE}.notify.CleanupService"
# Typed into the settings like a real key. It only ever reaches the stand-in on this machine.
CLAUDE_KEY = "sk-ant-smoke-test-0000000000000000"
INPUT_HINT = "Ask Claude\u2026"
LABEL = "Phone Launcher"

# The grid of a fresh install.
COLUMNS = 4
ROWS = 6

# While something is dragged, the pages give up a strip of this height at the top for the bar
# that removes an item. The same number as DRAG_STRIP_DP in HomeActivity.
DRAG_STRIP_DP = 60
# How long a finger rests before a drag begins to move, in seconds. Android takes 0.4 for a long press.
DRAG_HOLD = 1.2
# How often one drag is tried, and how many repeats a whole run may need before it fails.
DRAG_TRIES = 3
MAX_DRAG_REPEATS = 3
# The tries at swiping a notification away: where the finger goes down and where it ends, as parts
# of the screen width, and the milliseconds. The ends lie beyond the edge of the screen. On a slow
# emulator Android measures no speed at the moment the finger lifts, and a row let go without speed
# is thrown out only when its hidden menu has faded out completely, which happens once the row has
# moved its full width (NotificationMenuRow and NotificationSwipeHelper in Android 14). A finger
# that stops at the edge cannot carry the row that far. Two tries end at the edge as before, in
# case an emulator ignores the part beyond it. Quick swipes were tried in the runs of 08. and
# 09.12.2026 and never took a notification away on the Android 13 and 14 emulators.
NOTIFICATION_SWIPES = (
    (0.12, 2.12, 1500),
    (0.88, -1.12, 1500),
    (0.12, 0.995, 1500),
    (0.12, 2.12, 2500),
    (0.88, -1.12, 2500),
    (0.88, 0.005, 1500),
    (0.12, 3.12, 3500),
    (0.12, 2.12, 900),
)
# How long the shade is left alone between the look at it and the swipe. Reading the screen
# connects an accessibility service for a moment. A guess that fits the logs, not a proven cause:
# a finger that goes down while Android is still busy with that waits too long for its first move
# to count, the row takes it for a long press, and the rest of the swipe is ignored.
SHADE_REST_SECONDS = 2.5
# What in Android's own log may explain a swipe that did nothing.
SWIPE_LOG = r"Skipped \d+ frames|Davey!|ANR in|InputDispatcher.*([Dd]rop|[Cc]ancel)|[Ll]ong.?press|NotificationGuts|[Ff]alsing"
# How long Android shows a new notification as a banner at the top of the screen.
HEADS_UP_SECONDS = 6

# The emulator counts as busy while more than this many processes want a processor at once,
# averaged over the last minute.
CALM_LOAD = 3.0

ON = "on"
OFF = "off"


class Failed(Exception):
    pass


class Skipped(Exception):
    pass


class Node:
    def __init__(self, element, parent):
        self.parent = parent
        self.text = element.get("text", "")
        self.desc = element.get("content-desc", "")
        self.cls = element.get("class", "")
        self.pkg = element.get("package", "")
        self.rid = element.get("resource-id", "")
        self.checked = element.get("checked") == "true"
        self.enabled = element.get("enabled") == "true"
        self.clickable = element.get("clickable") == "true"
        numbers = [int(value) for value in re.findall(r"-?\d+", element.get("bounds", ""))]
        self.box = tuple(numbers) if len(numbers) == 4 else (0, 0, 0, 0)
        self.children = [Node(child, self) for child in element.findall("node")]

    def walk(self):
        yield self
        for child in self.children:
            yield from child.walk()

    def center(self):
        left, top, right, bottom = self.box
        return (left + right) // 2, (top + bottom) // 2

    def width(self):
        return self.box[2] - self.box[0]

    def contains(self, point):
        left, top, right, bottom = self.box
        return left <= point[0] < right and top <= point[1] < bottom


def is_icon(node):
    return node.pkg == APP_ID and node.cls == "android.view.View" and node.desc != ""


class Home:
    """The parts of the launcher's home screen, picked out of a dump of the screen."""

    def __init__(self, nodes):
        self.nodes = nodes
        layer = None
        for node in nodes:
            if node.rid == "android:id/content" and node.pkg == APP_ID and node.children:
                layer = node.children[0]
                break
        parts = layer.children if layer is not None else []
        # The pages and the dock are the only plain view groups directly under the root.
        groups = [n for n in parts if n.cls == "android.view.ViewGroup"]
        self.workspace = groups[0] if groups else None
        self.dock = groups[1] if len(groups) > 1 else None
        pages = self.workspace.children if self.workspace is not None else []
        self.page = pages[0] if pages else None
        self.valid = self.page is not None and self.dock is not None
        self.drawer = next(
            (n for n in parts if n.cls == "android.widget.LinearLayout"
             and any(m.cls == "android.widget.EditText" for m in n.walk())), None)
        self.folder = next((n for n in parts if n.cls == "android.widget.FrameLayout"), None)

    def page_icons(self):
        return [n for n in self.page.children if is_icon(n)]

    def page_icon(self, name):
        return next((n for n in self.page_icons() if n.desc == name), None)

    def widgets(self):
        return [n for n in self.page.children if n.cls == "android.appwidget.AppWidgetHostView"]

    def dock_icons(self):
        return sorted((n for n in self.dock.children if is_icon(n)), key=lambda n: n.box[0])

    def drawer_icons(self):
        if self.drawer is None:
            return []
        grid = next((n for n in self.drawer.walk() if n.cls == "android.widget.GridView"), None)
        return [n for n in grid.children if is_icon(n)] if grid is not None else []

    def folder_icons(self):
        return [n for n in self.folder.walk() if is_icon(n)] if self.folder is not None else []

    def names(self):
        return {n.desc for n in self.page_icons()} | {n.desc for n in self.dock_icons()}

    def has_text(self, text):
        return any(n.text == text for n in self.nodes)


class Panel:
    """The Claude panel over the home screen, picked out of a dump of the screen."""

    def __init__(self, nodes):
        own = [n for n in nodes if n.pkg == APP_ID]
        self.input = next((n for n in own if n.cls == "android.widget.EditText"), None)
        self.send = next((n for n in own if n.desc == "Send"), None)
        self.is_open = self.input is not None and self.send is not None

        def button(label):
            return next((n for n in own if n.cls == "android.widget.Button" and n.text == label), None)

        self.attach = next((n for n in own if n.desc == "Attach a picture"), None)
        # The pictures chosen for the next message, as small previews in order.
        self.pictures = [n for n in own if n.desc == "Remove this picture"]
        self.apply = button("Apply")
        self.cancel = button("Cancel")
        self.undo = button("Undo")
        self.new_chat = button("New chat")
        scroll = next((n for n in own if n.cls == "android.widget.ScrollView"), None)
        lines = [n.text for n in scroll.walk() if n.cls == "android.widget.TextView"] if scroll is not None else []
        self.conversation = lines[0] if lines else ""
        self.busy = any(n.text == "Claude is working on it" for n in own)
        self.preview = [n.text[2:] for n in own if n.text.startswith("\u2022 ")]
        # An empty field reports its hint as its text.
        typed = self.input.text if self.input is not None else ""
        self.typed = "" if typed == INPUT_HINT else typed

    def after(self, request):
        """What the conversation says after the last time the user said this."""
        lower = self.conversation.lower()
        position = lower.rfind(request.lower())
        return self.conversation[position + len(request):] if position >= 0 else ""


# Android's photo picker lives in one of these packages, depending on the version and the image.
PICKER_PACKAGES = ("photopicker", "providers.media", "documentsui")


def in_picker(node):
    return any(part in node.pkg for part in PICKER_PACKAGES)


def photo_cells(nodes, width):
    """The photos in Android's photo picker, newest first: the grid runs from the top left.

    The picker differs between versions, so a photo is anything in the picker's package that is
    about square, at most about half the screen wide, and called a photo or drawn as a picture.
    """
    cells = []
    for node in nodes:
        if not in_picker(node):
            continue
        w, h = node.box[2] - node.box[0], node.box[3] - node.box[1]
        if w < 60 or h < 60 or w > width * 0.6 or not 0.7 <= w / h <= 1.43:
            continue
        words = f"{node.desc} {node.text}".lower()
        if "photo" in words or "image" in words or node.cls.endswith("ImageView"):
            cells.append(node)
    # A photo described by a parent and drawn by its child counts once: the outer one is tapped.
    # On Android 13 and 14 the picture of the newest photo is one pixel shorter than its tile, so
    # "outer" means a box that holds the other one whole, and of two equal boxes the one with words.
    def holds(outer, inner):
        return (outer.box[0] <= inner.box[0] and outer.box[1] <= inner.box[1]
                and outer.box[2] >= inner.box[2] and outer.box[3] >= inner.box[3])

    def area(node):
        return (node.box[2] - node.box[0]) * (node.box[3] - node.box[1])

    kept = []
    for cell in sorted(cells, key=lambda c: (-area(c), not (c.desc or c.text))):
        if not any(holds(k, cell) for k in kept):
            kept.append(cell)
    return sorted(kept, key=lambda n: (n.box[1], n.box[0]))


def described(cell, nodes):
    """The words of a photo of the picker: its own and those of everything drawn inside it."""
    inside = [n for n in nodes if in_picker(n) and cell.contains(n.center())]
    return " ".join(f"{n.desc} {n.text}" for n in [cell] + inside)


def write_png(path, width, height, colour):
    """A picture of one colour, small enough to write without a library."""
    def chunk(kind, data):
        body = kind + data
        return struct.pack(">I", len(data)) + body + struct.pack(">I", zlib.crc32(body) & 0xFFFFFFFF)

    row = b"\x00" + bytes(colour) * width
    with open(path, "wb") as handle:
        handle.write(b"\x89PNG\r\n\x1a\n")
        handle.write(chunk(b"IHDR", struct.pack(">IIBBBBB", width, height, 8, 2, 0, 0, 0)))
        handle.write(chunk(b"IDAT", zlib.compress(row * height, 9)))
        handle.write(chunk(b"IEND", b""))


def close_to(a, b, tolerance=45):
    return all(abs(x - y) <= tolerance for x, y in zip(a, b))


def free_cells(home):
    """The centres of all free cells of the page."""
    points = []
    for row in range(ROWS):
        for col in range(COLUMNS):
            point = cell_center(home.page, col, row)
            if not any(child.contains(point) for child in home.page.children):
                points.append(point)
    return points


def bar_problems(home, height, density, three_buttons):
    """Says which parts of the home screen lie under the status bar or the navigation bar.

    The limits are the smallest sizes Android gives those bars: 24 dp for the status bar,
    48 dp for a navigation bar with three buttons and 16 dp for the handle of the gestures.
    """
    def pixels(dp):
        return int(dp * density / 160 + 0.5)

    top, bottom = pixels(24), height - pixels(48 if three_buttons else 16)
    parts = [("the pages", home.workspace), ("the dock", home.dock)]
    if home.drawer is not None:
        parts += [("the search field of the app list", n) for n in home.drawer.walk()
                  if n.cls == "android.widget.EditText"]
        parts += [("the app list", n) for n in home.drawer.walk() if n.cls == "android.widget.GridView"]
    problems = []
    for name, node in parts:
        if node.box[1] < top:
            problems.append(f"{name} start at y={node.box[1]}, inside the status bar (the first {top} pixels)")
        if node.box[3] > bottom:
            problems.append(f"{name} end at y={node.box[3]}, inside the navigation bar (from y={bottom})")
    return problems


def pixel(screen, x, y):
    """Red, green and blue of one point of a screen as Device.pixels returns it."""
    width, _, data = screen
    start = (y * width + x) * 4
    return tuple(data[start:start + 3])


def contrast(screen, rows):
    """How far the darkest and the brightest point in the top rows of the screen are apart, 0 to 255."""
    width, _, data = screen
    low, high = 255, 0
    for y in range(0, rows, 2):
        start = y * width * 4
        for x in range(0, width * 4, 8):
            light = (data[start + x] * 299 + data[start + x + 1] * 587 + data[start + x + 2] * 114) // 1000
            low, high = min(low, light), max(high, light)
    return max(high - low, 0)


def shows_through(screen, home):
    """The dock icons that can be made out through the open app list, by name.

    The list has one plain colour. Where a dock icon lies underneath and no app of the list
    lies on top, the screen has to show exactly that colour, which is read at the left edge.
    """
    apps = home.drawer_icons()
    seen = []
    for icon in home.dock_icons():
        x, y = icon.center()
        reach = icon.width() // 8
        points = [(x, y), (x - reach, y), (x + reach, y), (x, y - reach), (x, y + reach)]
        if any(app.contains(point) for app in apps for point in points):
            continue
        if any(pixel(screen, px, py) != pixel(screen, 4, py) for px, py in points):
            seen.append(icon.desc)
    return seen


def cell_center(page, col, row, columns=COLUMNS, rows=ROWS):
    left, top, right, bottom = page.box
    return (int(left + (col + 0.5) * (right - left) / columns), int(top + (row + 0.5) * (bottom - top) / rows))


def empty_spot(home):
    """The centre of a free cell of the page, looked for from the bottom right."""
    for row in range(ROWS - 1, -1, -1):
        for col in range(COLUMNS - 1, -1, -1):
            point = cell_center(home.page, col, row)
            if not any(child.contains(point) for child in home.page.children):
                return point
    raise Failed("the page has no free cell")


def distance(a, b):
    return math.hypot(a[0] - b[0], a[1] - b[1])


def arrangement(home):
    """What is on the home screen and where, in a form that can be compared."""
    return {
        "page": sorted((n.desc, n.box) for n in home.page_icons()),
        "dock": [n.desc for n in home.dock_icons()],
        "widgets": sorted(n.box for n in home.widgets()),
    }


class Device:
    def __init__(self, out_dir):
        self.out_dir = out_dir
        self.shot_count = 0
        self.api = 0
        self.width = 1080
        self.height = 2400
        self.density = 420
        self.last_xml = ""
        self.stock_home = ""
        self.stock_package = ""
        self.motion_events = False
        # Drags that had to be done again because the long press at their start came late.
        self.drag_repeats = 0
        # Swipes on a notification that left it where it was.
        self.swipe_repeats = 0
        # Enter keys that did not send while Claude was busy and had to be pressed again.
        self.enter_repeats = 0
        self.log_lines = []
        # How often Android has reported each app as not responding.
        self.not_responding = {}

    # adb plumbing

    def adb(self, *args, timeout=90):
        try:
            result = subprocess.run(["adb", *args], capture_output=True, timeout=timeout)
        except subprocess.TimeoutExpired:
            return b""
        return result.stdout

    def sh(self, command, timeout=90):
        return self.adb("shell", command, timeout=timeout).decode("utf-8", "replace").replace("\r", "")

    def log(self, text):
        line = f"[{time.strftime('%H:%M:%S')}] {text}"
        print(line, flush=True)
        self.log_lines.append(line)

    def shot(self, name):
        self.shot_count += 1
        path = os.path.join(self.out_dir, f"{self.shot_count:02d}-{name}.png")
        data = self.adb("exec-out", "screencap", "-p")
        with open(path, "wb") as handle:
            handle.write(data)
        self.log(f"screenshot {os.path.basename(path)}")

    def pixels(self):
        """The screen as (width, height, RGBA bytes), or None when Android answers in another form."""
        data = self.adb("exec-out", "screencap", timeout=60)
        if len(data) < 16:
            return None
        width, height, kind = struct.unpack("<III", data[:12])
        # Twelve bytes come before the picture, sixteen from Android 9 on.
        header = len(data) - width * height * 4
        if kind != 1 or header not in (12, 16):
            return None
        return width, height, data[header:]

    # what is on the screen

    def dump(self):
        """Every node of the window in front, parents before their children."""
        for _ in range(4):
            out = self.sh("uiautomator dump /sdcard/smoke_ui.xml 2>&1")
            if "dumped to" in out:
                xml = self.adb("exec-out", "cat", "/sdcard/smoke_ui.xml").decode("utf-8", "replace")
                try:
                    root = ET.fromstring(xml)
                except ET.ParseError:
                    root = None
                if root is not None:
                    self.last_xml = xml
                    nodes = []
                    for element in root.findall("node"):
                        nodes.extend(Node(element, None).walk())
                    return nodes
            time.sleep(1)
        return []

    def texts(self, nodes):
        seen = []
        for node in nodes:
            for value in (node.text, node.desc):
                if value and value not in seen:
                    seen.append(value)
        return " | ".join(seen)[:1500]

    def tap(self, target):
        x, y = target.center() if isinstance(target, Node) else target
        self.sh(f"input tap {x} {y}")

    def long_press(self, target):
        x, y = target.center() if isinstance(target, Node) else target
        self.sh(f"input swipe {x} {y} {x} {y} 900")
        time.sleep(0.5)

    def drag(self, start, end, hold=DRAG_HOLD):
        """Touch and hold at start, then move to end and let go."""
        (x1, y1), (x2, y2) = start, end
        if self.motion_events:
            out = self.sh(f"input motionevent DOWN {x1} {y1}")
            if "rror" in out or "sage" in out:
                self.log("this Android has no 'input motionevent', falling back to 'input draganddrop'")
                self.motion_events = False
        if self.motion_events:
            # Hold still until the long press has fired, then move in a few steps.
            time.sleep(hold)
            steps = 6
            for i in range(1, steps + 1):
                self.sh(f"input motionevent MOVE {x1 + (x2 - x1) * i // steps} {y1 + (y2 - y1) * i // steps}")
            time.sleep(0.4)
            self.sh(f"input motionevent UP {x2} {y2}")
        else:
            # Here one command does the whole gesture, and it starts to move at the moment the long
            # press is due. It has to move slowly, so that the first steps do not count as a swipe.
            millis = int(min(40000, max(8000, distance(start, end) * 32)))
            self.sh(f"input draganddrop {x1} {y1} {x2} {y2} {millis}", timeout=120)
        time.sleep(0.7)

    def drag_until(self, plan, arrived, what):
        """A drag whose outcome is checked, done again when it never started.

        plan() brings the screen to where the drag begins and returns its start and end.
        arrived(home) says whether the drag did what it should.

        On a slow emulator the long press at the start of a drag can come late. The move that
        follows is then an ordinary swipe, which moves nothing and can open the notifications.
        That is the emulator's pace and no fault of the launcher, so the drag is done again with
        a longer hold. A drag that moved the item somewhere else is not repeated: plan() then
        starts from another place than before, and that fails the step. Every repeat is logged and
        counted, and more than MAX_DRAG_REPEATS in one run fail it too, so a launcher that often
        misses a long press does not slip through.
        """
        first_start = None
        for attempt in range(DRAG_TRIES):
            start, end = plan()
            if first_start is None:
                first_start = start
            elif distance(start, first_start) > 12:
                raise Failed(f"the drag ended in the wrong place ({what}): it began at {first_start}, "
                             f"and the item is now at {start}")
            self.drag(start, end, hold=DRAG_HOLD + 0.8 * attempt)
            last = attempt == DRAG_TRIES - 1
            try:
                return self.wait_home(arrived, what, timeout=25 if last else 10)
            except Failed:
                if last:
                    raise
            # The swipe the drag turned into may have opened the notifications.
            self.sh("cmd statusbar collapse")
            time.sleep(1)
            try:
                # A drag that did arrive, only slowly, is not done a second time.
                return self.wait_home(arrived, what, timeout=4)
            except Failed:
                pass
            self.drag_repeats += 1
            self.log(f"the drag did not arrive ({what}). The long press may have come late: "
                     f"once more, holding longer (repeat {self.drag_repeats} of this run)")
            if self.drag_repeats > MAX_DRAG_REPEATS:
                raise Failed(f"{self.drag_repeats} drags of this run did not start at the first try, "
                             f"the last one for: {what}")
        raise Failed(f"did not find {what}")

    def drop_point(self, home, point):
        """Where a point of the page is on the screen while something is dragged.

        The pages are drawn smaller then and rest on the dock, so that the bar at the top
        covers none of them. A drag has to end where its target is at that moment.
        """
        left, top, right, bottom = home.workspace.box
        strip = int(DRAG_STRIP_DP * self.density / 160 + 0.5)
        scale = (bottom - top - strip) / (bottom - top)
        middle = (left + right) / 2
        return int(middle + (point[0] - middle) * scale), int(bottom + (point[1] - bottom) * scale)

    def wait_node(self, predicate, what, timeout=25):
        deadline = time.time() + timeout
        nodes = []
        while time.time() < deadline:
            nodes = self.dump()
            self.dismiss_not_responding(nodes)
            for node in nodes:
                if predicate(node):
                    return node
            time.sleep(0.7)
        raise Failed(f"did not find {what}. On screen: {self.texts(nodes)}")

    def wait_until(self, condition, what, timeout=25):
        deadline = time.time() + timeout
        while time.time() < deadline:
            if condition():
                return
            time.sleep(0.7)
        raise Failed(f"timed out waiting for {what}")

    def wait_home(self, pick, what, timeout=25):
        """Waits until the home screen is in front and pick(home) returns something, and returns that."""
        deadline = time.time() + timeout
        nodes = []
        while time.time() < deadline:
            nodes = self.dump()
            self.dismiss_not_responding(nodes)
            home = Home(nodes)
            if home.valid:
                found = pick(home)
                if found:
                    return found
            time.sleep(0.7)
        raise Failed(f"did not find {what}. On screen: {self.texts(nodes)}")

    def find_scrolling(self, predicate, what, swipes=6):
        """Looks for a node on a scrolling screen, moving down until it is well clear of the lower edge."""
        nodes = []
        for _ in range(swipes + 1):
            nodes = self.dump()
            for node in nodes:
                if predicate(node) and node.box[1] < node.box[3] <= self.height * 0.9:
                    return node
            x = self.width // 2
            self.sh(f"input swipe {x} {int(self.height * 0.7)} {x} {int(self.height * 0.4)} 300")
            time.sleep(0.8)
        raise Failed(f"did not find {what}. On screen: {self.texts(nodes)}")

    def dismiss_not_responding(self, nodes):
        """Answers Android's "isn't responding" dialog, which slow emulators show for system apps.

        "Wait" keeps the test going. An app that is reported a third time gets "Close app",
        the way a user would deal with it, and Android starts it again when it is needed.
        The dialog must never be about Phone Launcher itself.
        """
        wait = next((n for n in nodes if n.rid == "android:id/aerr_wait"), None)
        if wait is None:
            return
        title = next((n.text for n in nodes if "responding" in n.text), "An app isn't responding")
        close = next((n for n in nodes if n.rid == "android:id/aerr_close"), None)
        if title.startswith(LABEL):
            self.tap(wait)
            time.sleep(1)
            raise Failed(f"Android showed '{title}'")
        self.not_responding[title] = self.not_responding.get(title, 0) + 1
        if self.not_responding[title] >= 3 and close is not None:
            self.log(f"'{title}' for the third time, closing that app")
            self.tap(close)
            self.not_responding[title] = 0
        else:
            self.log(f"'{title}', waiting")
            self.tap(wait)
        time.sleep(1)

    def dismiss_crash_dialog(self):
        nodes = self.dump()
        for node in nodes:
            if node.rid == "android:id/aerr_close" or node.text.lower() == "close app":
                self.log("closing Android's crash dialog")
                self.tap(node)
                time.sleep(1)
                return True
        # After the first crash of an app, Android 8 offers "Open app again" and nothing else.
        # The back button closes that dialog and starts nothing.
        if any(node.rid == "android:id/aerr_restart" for node in nodes):
            self.log("closing Android's crash dialog with the back button")
            self.sh("input keyevent KEYCODE_BACK")
            time.sleep(1)
            again = next((n for n in self.dump() if n.rid == "android:id/aerr_restart"), None)
            if again is not None:
                self.log("the dialog is still there, tapping 'Open app again'")
                self.tap(again)
                time.sleep(2)
            return True
        return False

    def load(self):
        """How busy the emulator is: the load average of the last minute, or "unknown"."""
        match = re.search(r"load average: ([0-9.]+)", self.sh("uptime"))
        return match.group(1) if match else "unknown"

    def settle(self, limit=240):
        """Waits until the emulator has finished starting up.

        For the first minutes after boot it is busy with itself. Taps get lost then, Android's
        own dialogs give up, and "isn't responding" dialogs cover the screen every few seconds.
        """
        started = time.time()
        calm_since = None
        load = "unknown"
        while time.time() - started < limit:
            nodes = self.dump()
            busy = any(node.rid == "android:id/aerr_wait" for node in nodes)
            self.dismiss_not_responding(nodes)
            load = self.load()
            if load != "unknown":
                busy = busy or float(load) > CALM_LOAD
            if busy:
                calm_since = None
            elif calm_since is None:
                calm_since = time.time()
            elif time.time() - calm_since >= 15:
                break
            time.sleep(5)
        self.log(f"waited {time.time() - started:.0f} seconds for the emulator to settle, load average {load}")

    # state of the system

    def default_home(self):
        out = self.sh("cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME")
        lines = [line.strip() for line in out.splitlines() if "/" in line]
        return lines[-1] if lines else ""

    def home_candidates(self):
        out = self.sh("cmd package query-activities --brief -a android.intent.action.MAIN -c android.intent.category.HOME")
        return [line.strip() for line in out.splitlines() if "/" in line]

    def resumed(self):
        out = self.sh("dumpsys activity activities")
        for pattern in (r"topResumedActivity=ActivityRecord\{[^}]*? u\d+ ([^ }]+)",
                        r"mResumedActivity: ActivityRecord\{[^}]*? u\d+ ([^ }]+)",
                        r"ResumedActivity: ActivityRecord\{[^}]*? u\d+ ([^ }]+)"):
            match = re.search(pattern, out)
            if match:
                return match.group(1)
        return ""

    def night_mode(self):
        """Android's setting for the dark theme: 'yes', 'no', or another word such as 'auto'."""
        match = re.search(r"Night mode:\s*(\w+)", self.sh("cmd uimode night"))
        return match.group(1).lower() if match else ""

    def home_instance(self):
        """A name for the home screen object that is showing. Android gives a rebuilt screen a new one."""
        out = self.sh("dumpsys activity top", timeout=60)
        ours = False
        for line in out.splitlines():
            words = line.split()
            if words[:1] == ["ACTIVITY"]:
                ours = len(words) > 1 and words[1].startswith(APP_ID + "/") and (
                    words[1].endswith(".HomeAlias") or words[1].endswith(".HomeActivity"))
            elif ours:
                match = re.match(r"\s*Local Activity (\w+) State", line)
                if match:
                    return match.group(1)
        return ""

    def rebuild_home(self, night):
        """Makes Android build the home screen anew by switching the dark theme, and waits for the new one."""
        before = self.home_instance()
        if not before:
            raise Failed("Android does not tell which home screen object is showing, so a rebuild cannot be told")
        self.sh(f"cmd uimode night {night}")
        deadline = time.time() + 40
        while time.time() < deadline:
            time.sleep(1)
            now = self.home_instance()
            if now and now != before:
                self.log(f"Android rebuilt the home screen for the dark theme '{night}': {before} became {now}")
                time.sleep(1.5)
                return now
        raise Failed(f"Android did not build the home screen anew after the dark theme was switched to '{night}'")

    def asleep(self):
        out = self.sh("dumpsys power | grep mWakefulness=")
        return "Asleep" in out or "Dozing" in out

    def marker(self, name, present):
        if not DEBUG_BUILD:
            return
        if present:
            self.sh(f"run-as {APP_ID} sh -c 'mkdir -p files && touch files/{name}'")
        else:
            self.sh(f"run-as {APP_ID} rm -f files/{name}")

    def clock(self):
        """The device's own time, in the form its log takes for 'since'."""
        return self.sh("date +'%m-%d %H:%M:%S.000'").strip()

    def log_since(self, since, pattern, limit=40):
        """Lines of the device's log since a moment of its own clock that match a pattern, newest last."""
        try:
            out = self.sh(f"logcat -d -v time -t '{since}'", timeout=60)
        except Exception:
            return []
        wanted = re.compile(pattern)
        return [line[:300] for line in out.splitlines() if wanted.search(line)][-limit:]

    def rebuilds_since(self, since):
        """How often Android built this app's screens anew since then, as a change of the system colours makes it do."""
        return len(self.log_since(since, r"Relaunch all activities", limit=1000))

    def own_crashes(self):
        """Stack traces of crashes of this app that are in the log right now."""
        out = self.sh("logcat -d -b crash -v brief", timeout=60)
        blocks = out.split("FATAL EXCEPTION")
        return [block[:1500] for block in blocks[1:] if APP_ID in block]

    # the switch

    def open_switch_screen(self):
        # The same intent as a tap on the app icon.
        self.sh("am start -W -a android.intent.action.MAIN -c android.intent.category.LAUNCHER "
                f"-n {SWITCH_SCREEN}")
        return self.wait_node(lambda n: n.cls == "android.widget.Switch" and n.pkg == APP_ID, "the switch")

    def switch_on(self):
        """Switches on through the switch screen and what Android shows then, the way a user does.

        On a busy emulator a tap gets lost now and then, and Android's question can give up
        after 15 seconds or lose its process. The switch is off again then. A user taps it once
        more, and so does this, up to three times. Every failed attempt is in the log.
        """
        problem = ""
        for attempt in range(1, 4):
            if attempt > 1:
                if APP_ID in self.default_home():
                    problem = ""
                    break
                # Whatever the earlier attempt left open goes away first.
                self.sh("input keyevent KEYCODE_BACK")
                time.sleep(1)
            switch = self.open_switch_screen()
            if switch.checked:
                raise Failed("the switch is already on")
            self.tap(switch)
            problem = self.answer_as_home()
            if not problem:
                break
            self.log(f"switching on, attempt {attempt} of 3: {problem}")
        if problem:
            raise Failed(f"switching on failed three times. The last time: {problem}")
        self.wait_for_new_home()

    def answer_as_home(self):
        """After the switch or the tile was tapped: makes Phone Launcher the home app in what Android shows.

        Returns an empty text once it is the home app, and otherwise what went wrong.
        """
        started = time.time()
        chosen_at = 0
        confirmed_at = 0
        seen = False
        nodes = []
        while time.time() - started < 50:
            if APP_ID in self.default_home():
                return ""
            nodes = self.dump()
            self.dismiss_not_responding(nodes)
            if self.api >= 29:
                # Android's question: a list of the home apps and the button "Set as default",
                # which works once another app than the current one is picked.
                question = [n for n in nodes if "permissioncontroller" in n.pkg]
                item = next((n for n in question if n.text == LABEL), None)
                button = next((n for n in question if n.text.lower() == "set as default"), None)
                seen = seen or bool(question)
                if button is not None and button.enabled and chosen_at:
                    # A second tap only when the first one has clearly had no effect.
                    if time.time() - confirmed_at > 5:
                        self.tap(button)
                        confirmed_at = time.time()
                elif item is not None and not confirmed_at and time.time() - chosen_at > 2:
                    self.tap(item)
                    chosen_at = time.time()
            else:
                # Android 8 and 9 have no question of their own. Their settings open instead, on a
                # page that lists the kinds of default apps first. Where Android remembers an
                # earlier choice, nothing opens at all and the launcher is the home app at once.
                # Only the settings app counts. The Quick Settings panel shows the tile under the
                # same name, and a tap there would switch the launcher off again.
                item = next((n for n in nodes if n.text == LABEL and "settings" in n.pkg), None)
                entry = next((n for n in nodes if n.text == "Home app" and "settings" in n.pkg), None)
                target = item if item is not None else entry
                if target is not None:
                    seen = True
                    self.tap(target)
                    time.sleep(1.5)
                    continue
            switch = next((n for n in nodes if n.cls == "android.widget.Switch" and n.pkg == APP_ID), None)
            if switch is not None and not switch.checked and time.time() - started > 4:
                if seen:
                    return "Android's question went away and the switch is off again"
                return "the switch screen is in front with the switch off, as if nothing had been tapped"
            time.sleep(0.7)
        return f"Phone Launcher did not become the home app within 50 seconds. On screen: {self.texts(nodes)}"

    def wait_for_new_home(self):
        if self.api < 29:
            # Android's settings stay in front after the choice. The back button leads to the
            # switch screen, and that one opens the home screen.
            for _ in range(4):
                time.sleep(1.5)
                if APP_ID in self.resumed():
                    break
                self.sh("input keyevent KEYCODE_BACK")
        self.wait_until(lambda: APP_ID in self.resumed(), "the new home screen to come to the front")

    def keep(self):
        """Answers the question whether to keep the launcher with Keep."""
        self.wait_node(lambda n: n.text == "Keep Phone Launcher?", "the question whether to keep the launcher")
        started = time.time()
        nodes = []
        while time.time() - started < 30:
            nodes = self.dump()
            self.dismiss_not_responding(nodes)
            if any(n.text == "Keep Phone Launcher?" for n in nodes):
                button = next((n for n in nodes if n.text.lower() == "keep" and n.cls.endswith("Button")), None)
                if button is not None:
                    self.tap(button)
                    # Time for the question to close, so that a second tap cannot land on the home screen.
                    time.sleep(1.5)
            elif Home(nodes).valid:
                return
            elif APP_ID not in self.default_home():
                raise Failed("the question whether to keep the launcher went unanswered, and the launcher switched back")
            time.sleep(1)
        raise Failed(f"the question whether to keep the launcher did not close. On screen: {self.texts(nodes)}")

    def switch_on_and_keep(self):
        """Switches on and answers with Keep, for the steps that are about something else.

        The question waits for 30 seconds. On a busy emulator the answer can come too late,
        and the launcher is right to switch back then. One more go is allowed in that case.
        """
        for attempt in (1, 2):
            self.switch_on()
            try:
                self.keep()
                return
            except Failed as error:
                if attempt == 2 or APP_ID in self.default_home():
                    raise
                self.log(f"switching on once more: {error}")
                self.sh("input keyevent KEYCODE_HOME")
                time.sleep(2)

    def tap_off(self, switch):
        """Taps the switch to off and waits for the previous home app to be the default again.

        A tap that gets lost on the way, under a dialog of Android for example, leaves the
        switch on. It is repeated then, up to three taps in all, and every repeat is logged.
        """
        for attempt in range(1, 4):
            self.tap(switch)
            tapped = time.time()
            lost = False
            while time.time() - tapped < 25:
                if self.default_home() == self.stock_home:
                    return
                nodes = self.dump()
                self.dismiss_not_responding(nodes)
                again = next((n for n in nodes if n.cls == "android.widget.Switch" and n.pkg == APP_ID), None)
                if again is not None and again.checked and time.time() - tapped > 6:
                    switch = again
                    lost = True
                    break
                time.sleep(0.7)
            if not lost:
                raise Failed("timed out waiting for the previous home app to be the default again")
            self.log(f"switching off, attempt {attempt} of 3: the switch is still on six seconds after the tap")
        raise Failed("the switch stayed on after three taps")

    def switch_off(self):
        """Switches off through the switch screen, the way a user does."""
        switch = self.open_switch_screen()
        if not switch.checked:
            raise Failed("the switch shows off while the launcher is the home app")
        self.tap_off(switch)

    def force_off(self):
        """Brings the phone back to the stock home screen without relying on the launcher's own UI."""
        self.marker("crash_on_start", False)
        self.marker("crash_once", False)
        self.marker("kill_on_start", False)
        if self.stock_home and self.default_home() != self.stock_home:
            self.sh(f"cmd package set-home-activity {self.stock_home}")
            time.sleep(2)
        self.sh("input keyevent KEYCODE_HOME")
        time.sleep(2)
        self.dismiss_crash_dialog()

    def ensure_off(self):
        # The switch itself says whether the launcher is on. Android's default home app does
        # not: after a crash of the launcher it asks, with the launcher still switched on.
        switch = self.open_switch_screen()
        if switch.checked:
            try:
                self.tap_off(switch)
            except Failed as error:
                self.log(f"switching off through the switch screen failed ({error}), forcing it")
                self.force_off()
        self.sh("input keyevent KEYCODE_HOME")
        time.sleep(1.5)

    def ensure_on(self):
        if APP_ID not in self.default_home():
            if self.open_switch_screen().checked:
                # Switched on, but Android asks which home app to use.
                self.choose_home("always")
            else:
                self.switch_on_and_keep()
        self.go_home()

    def answer_home_question(self, button):
        """Picks Phone Launcher in Android's question about the home app.

        Returns False when that question is not on the screen. The button is "just once"
        or "always".
        """
        system = [n for n in self.dump() if n.pkg == "android"]
        item = next((n for n in system if n.text == LABEL), None)
        # With an earlier choice on record, the question names that app in its title
        # and offers the buttons right away.
        suggested = any(LABEL in n.text and n.text != LABEL for n in system)
        if item is None and not suggested:
            return False
        if item is not None:
            self.tap(item)
            time.sleep(1.2)
            system = [n for n in self.dump() if n.pkg == "android"]
        choice = next((n for n in system if n.text.lower() == button and n.enabled), None)
        if choice is not None:
            self.tap(choice)
            time.sleep(1.5)
        return True

    def choose_home(self, button):
        """Presses the home button and answers Android's question with Phone Launcher."""
        for _ in range(4):
            self.sh("input keyevent KEYCODE_HOME")
            time.sleep(2)
            self.answer_home_question(button)
            time.sleep(1.5)
            if APP_ID in (self.default_home() if button == "always" else self.resumed()):
                return
        raise Failed("Android's question about the home app did not lead to Phone Launcher. "
                     f"On screen: {self.texts(self.dump())}")

    def notice(self, fragment, what):
        """Opens the switch screen and waits for the notice that explains why the launcher switched itself off."""
        self.open_switch_screen()
        return self.wait_node(lambda n: "switched itself off" in n.text and fragment in n.text, what)

    # the home screen

    def go_home(self):
        """Brings the launcher's home screen to the front with nothing open on top of it."""
        nodes = []
        for _ in range(5):
            self.sh("input keyevent KEYCODE_HOME")
            time.sleep(1.5)
            nodes = self.dump()
            self.dismiss_not_responding(nodes)
            keep = next((n for n in nodes if n.text.lower() == "keep" and n.cls.endswith("Button")), None)
            if keep is not None:
                self.tap(keep)
                continue
            home = Home(nodes)
            if home.valid and home.drawer is None and home.folder is None:
                return home
            # A dialog of the launcher or a screen of another app is in the way.
            self.sh("input keyevent KEYCODE_BACK")
            time.sleep(0.7)
        raise Failed(f"the home screen did not come to the front. On screen: {self.texts(nodes)}")

    def open_drawer(self):
        home = self.go_home()
        # A swipe up that starts in the dock, the way a thumb does it.
        x, y = home.dock.center()
        self.sh(f"input swipe {x} {y} {x} {y - int(self.height * 0.35)} 200")
        return self.wait_home(lambda h: h if h.drawer is not None and h.drawer_icons() else None,
                              "the app list with its apps")

    def add_from_list(self, target, taken):
        """Drags an app out of the app list onto the page. Returns the app's name."""
        chosen = []

        def plan():
            home = self.open_drawer()
            names = [n.desc for n in home.drawer_icons()]
            sources = [n for n in home.drawer_icons()
                       if n.desc not in taken and names.count(n.desc) == 1
                       and distance(n.center(), target) > 300 and n.box[3] < self.height * 0.8]
            if chosen:
                # A repeat takes the same app again.
                sources = [n for n in sources if n.desc == chosen[0]]
            if not sources:
                raise Failed(f"found no app in the list to drag. Visible: {names}")
            source = sources[0]
            if not chosen:
                chosen.append(source.desc)
            self.log(f"dragging {source.desc} from the app list at {source.center()} to {target}")
            return source.center(), self.drop_point(home, target)

        self.drag_until(
            plan, lambda h: h if h.drawer is None and h.page_icon(chosen[0]) is not None else None,
            "the app on the home screen after the drag out of the app list")
        return chosen[0]

    def open_home_menu(self, entry):
        home = self.go_home()
        self.long_press(empty_spot(home))
        self.tap(self.wait_node(lambda n: n.text == entry and n.pkg == APP_ID,
                                f"the entry '{entry}' in the menu of the home screen"))

    def open_settings(self):
        self.open_home_menu("Launcher settings")
        self.wait_until(lambda: "SettingsActivity" in self.resumed(), "the launcher settings to open")
        # The screen keeps its scroll position between visits. Start from the top.
        self.settings_top()

    def settings_top(self):
        x = self.width // 2
        for _ in range(4):
            self.sh(f"input swipe {x} {int(self.height * 0.3)} {x} {int(self.height * 0.8)} 150")
        time.sleep(1)

    def settings_find(self, predicate, what):
        """Looks through the whole settings screen from its top, wherever it was scrolled to before."""
        self.settings_top()
        return self.find_scrolling(predicate, what, swipes=16)

    # the Claude panel

    def panel(self):
        return Panel(self.dump())

    def wait_panel(self, pick, what, timeout=30):
        """Waits until the Claude panel is open and pick(panel) is true, and returns the panel."""
        deadline = time.time() + timeout
        nodes = []
        while time.time() < deadline:
            nodes = self.dump()
            self.dismiss_not_responding(nodes)
            panel = Panel(nodes)
            if panel.is_open and pick(panel):
                return panel
            time.sleep(0.5)
        raise Failed(f"did not find {what}. On screen: {self.texts(nodes)}")

    def open_panel(self, new_chat=False):
        home = self.go_home()
        bar = next((n for n in home.nodes if n.text == "Ask Claude" and n.pkg == APP_ID), None)
        if bar is None:
            raise Failed("the bar 'Ask Claude' is not on the home screen")
        self.tap(bar)
        panel = self.wait_panel(lambda p: True, "the Claude panel after a tap on its bar")
        if new_chat:
            self.tap(panel.new_chat)
            panel = self.wait_panel(lambda p: p.conversation == "" and not p.busy, "an empty conversation after 'New chat'")
            panel = self.clear_input(panel)
        return panel

    def clear_input(self, panel):
        """Deletes words an earlier step left in the input field. The field keeps them through New chat,
        as it should, and the next request would otherwise start with them."""
        if not panel.typed:
            return panel
        self.log(f"words left in the input field: {panel.typed!r}; deleting them")
        self.tap(panel.input)
        time.sleep(0.4)
        self.sh("input keyevent KEYCODE_MOVE_END")
        self.sh("input keyevent " + " ".join(["KEYCODE_DEL"] * (len(panel.typed) + 2)))
        return self.wait_panel(lambda p: p.typed == "", "an empty input field")

    def type_text(self, words):
        # The shell's input command takes %s for a space.
        self.sh("input text '" + words.replace(" ", "%s") + "'")

    def ask(self, words, by="button"):
        """Types a request into the open panel and sends it, with the Send button or the Enter key."""
        panel = self.clear_input(self.wait_panel(lambda p: True, "the Claude panel"))
        self.tap(panel.input)
        time.sleep(0.4)
        self.type_text(words)
        panel = self.wait_panel(lambda p: p.typed.lower() == words.lower(), f"'{words}' in the input field")
        if by == "enter":
            self.sh("input keyevent KEYCODE_ENTER")
        else:
            self.tap(panel.send)

    def dump_windows(self):
        """Every node of every window, the keyboard's included. Empty where Android cannot do that."""
        out = self.sh("uiautomator dump --windows /sdcard/smoke_windows.xml 2>&1")
        if "dumped to" not in out:
            return []
        xml = self.adb("exec-out", "cat", "/sdcard/smoke_windows.xml").decode("utf-8", "replace")
        try:
            root = ET.fromstring(xml)
        except ET.ParseError:
            return []
        nodes = []
        for hierarchy in root.iter("hierarchy"):
            for element in hierarchy.findall("node"):
                nodes.extend(Node(element, None).walk())
        return nodes

    def keyboard_keys(self):
        """The keys of the on-screen keyboard by what they say, as far as the keyboard tells."""
        keys = {}
        for node in self.dump_windows():
            if "inputmethod" not in node.pkg or node.box[3] <= node.box[1]:
                continue
            for label in (node.desc, node.text):
                if label and label.lower() not in keys:
                    keys[label.lower()] = node
        return keys

    # the settings of the launcher

    def setting_value(self, title):
        """The small line under a row of the launcher settings, which have to be open."""
        row = self.settings_find(lambda n: n.text == title and n.pkg == APP_ID, f"the row '{title}' in the settings")
        siblings = row.parent.children if row.parent is not None else []
        values = [n.text for n in siblings if n is not row and n.text]
        return values[0] if values else ""

    def setting_switch(self, label, on):
        """Sets a switch of the launcher settings, which have to be open."""
        def named(n):
            # Some versions of Android add the state ("ON") to what a switch says.
            return n.cls == "android.widget.Switch" and (n.text == label or n.text.startswith(label + " "))

        switch = self.settings_find(named, f"the switch '{label}'")
        if switch.checked != on:
            self.tap(switch)
            self.wait_node(lambda n: named(n) and n.checked == on,
                           f"the switch '{label}' to turn {'on' if on else 'off'}")

    def cleanup_counts(self):
        """What the settings say the notification cleanup has seen: (seen, swiped, opened, learned from)."""
        self.open_settings()
        status = self.settings_find(
            lambda n: n.pkg == APP_ID and (n.text.startswith("Running.") or n.text.startswith("Notification access")),
            "the note about the state of the cleanup")
        if not status.text.startswith("Running."):
            raise Failed(f"the settings do not say the cleanup is running: {status.text}")
        numbers = [int(x) for x in re.findall(r"\d+", status.text)]
        learned = self.settings_find(lambda n: n.pkg == APP_ID and n.text.startswith("Learned from"),
                                     "the note about what the filter has learned")
        return numbers[0], numbers[1], numbers[2], int(re.search(r"\d+", learned.text).group())

    # notifications

    def post_notification(self, tag, title, text, style=""):
        out = self.sh(f"cmd notification post {style} -t '{title}' {tag} '{text}'")
        if "posting" not in out:
            raise Failed(f"Android did not post the test notification: {out.strip()[:300]}")

    def active_notifications(self):
        """The keys of the notifications that are showing."""
        return self.sh("cmd notification list")

    def listener_bound(self):
        out = self.sh("dumpsys notification", timeout=60)
        start = out.find("Live notification listeners")
        return start >= 0 and "notify.CleanupService" in out[start:start + 2500]

    def swipe_notification_away(self, tag, title):
        """Swipes a notification out of the shade, as a person does who does not want it.

        Android removes a row that was let go more than about half its width from where it lay,
        or that was still moving fast. On a slow emulator a quick swipe arrives as two or three
        points: the row has then moved too little, its speed cannot be told, and it springs back.
        So every try is slow enough for the row to follow the finger all the way. A slow finger
        lifts without speed, though, and then Android 14 lets the row go only once the menu behind
        it has faded out, which takes a move of the full row width. So most tries carry the finger
        past the edge of the screen. Each try that did nothing is logged with what the row did and
        with what Android's own log said meanwhile.
        """
        seen = ""
        # While a new notification still shows as a banner at the top, its row in the shade is not at rest.
        time.sleep(HEADS_UP_SECONDS)
        for attempt, (origin, reach, millis) in enumerate(NOTIFICATION_SWIPES):
            if f"|{tag}|" not in self.active_notifications():
                return
            self.sh("cmd statusbar expand-notifications")
            time.sleep(2)
            nodes = self.dump()
            seen = self.texts(nodes)
            node = next((n for n in nodes if n.text == title and n.pkg != APP_ID), None)
            if node is None:
                self.log(f"the notification '{title}' is not in the shade yet (try {attempt + 1})")
                self.sh("cmd statusbar collapse")
                time.sleep(1)
                continue
            _, y = node.center()
            # Never from the very edge of the screen, where a swipe means "back".
            start = int(self.width * origin)
            end = int(self.width * reach)
            time.sleep(SHADE_REST_SECONDS)
            since = self.clock()
            self.sh(f"input swipe {start} {y} {end} {y} {millis}")
            # The row first slides out, and only then Android takes the notification away. Closing
            # the shade before that would put it back.
            gone = False
            for _ in range(8):
                time.sleep(1)
                if f"|{tag}|" not in self.active_notifications():
                    gone = True
                    break
            if not gone:
                said = self.log_since(since, SWIPE_LOG, limit=3) if since else []
                self.log(f"a swipe from x={start} to x={end} over {millis} ms left the notification '{title}': "
                         + self.row_after_swipe(title, node)
                         + (". Android's log meanwhile: " + " || ".join(line[:160] for line in said) if said
                            else ". Android's log names no cause"))
            self.sh("cmd statusbar collapse")
            time.sleep(1)
            if gone:
                if attempt:
                    self.swipe_repeats += attempt
                    self.log(f"the notification '{title}' went at swipe {attempt + 1}, from x={start} over {millis} ms")
                return
        raise Failed(f"the notification '{title}' could not be swiped away. In the shade: {seen[:400]}")

    def row_after_swipe(self, title, before):
        """What a notification that stayed looks like right after the swipe, for the log."""
        nodes = self.dump()
        now = next((n for n in nodes if n.text == title and n.pkg != APP_ID), None)
        if now is None:
            return "its row is not on screen any more, though Android still lists it"
        moved = now.box[0] - before.box[0]
        where = "its row lies where it was" if abs(moved) < 8 else f"its row lies {moved} pixels to the side"
        row = now
        while row.parent is not None and row.parent.box[2] - row.parent.box[0] < self.width * 0.98:
            row = row.parent
        around = " | ".join(t for t in (n.text or n.desc for n in row.walk()) if t)
        return f"{where}. The row shows: {around[:200]}"


class ClaudeTest:
    """What the Claude steps share: the stand-in for the API and whether the launcher was set up for it."""

    def __init__(self):
        self.fake = None
        self.ready = False
        # Set by the notification step once its rule is in the settings. A later step counts on it.
        self.rule_made = False

    def start(self, d):
        self.fake = fake_claude.FakeClaude(CLAUDE_KEY)
        port = self.fake.start()
        probe = "printf 'GET /ping HTTP/1.0\\r\\n\\r\\n' | nc -w 5 {} " + str(port)
        # 10.0.2.2 is the emulator's name for the machine it runs on.
        host = "10.0.2.2"
        if "pong" not in d.sh(probe.format(host)):
            d.adb("reverse", f"tcp:{port}", f"tcp:{port}")
            if "pong" in d.sh(probe.format("127.0.0.1")):
                host = "127.0.0.1"
            else:
                d.log("the stand-in for Claude did not answer a probe from the emulator; trying 10.0.2.2 anyway")
        url = f"http://{host}:{port}/v1/messages"
        d.sh(f"run-as {APP_ID} sh -c 'mkdir -p files && echo {url} > files/debug-endpoint'")
        if d.sh(f"run-as {APP_ID} cat files/debug-endpoint").strip() != url:
            raise Failed("could not point the launcher at the stand-in for Claude")
        d.log(f"the launcher talks to the stand-in for Claude at {url}")

    def need(self):
        """The stand-in, emptied for a new step."""
        if not DEBUG_BUILD:
            raise Skipped("only the debug build can be pointed at a stand-in for Claude")
        if not self.ready:
            raise Failed("the step that sets Claude up did not pass, so this one cannot run")
        self.fake.clear()
        self.fake.on_notification = lambda request: "KEEP"
        self.fake.on_photo = lambda request: "1"
        return self.fake

    def check(self):
        """Fails when the launcher sent something the real API would have refused."""
        problems = self.fake.take_problems()
        if problems:
            raise Failed("the stand-in for Claude refused or missed something: " + "; ".join(problems))


def expect_models(fake, expected):
    models = [r.model for r in fake.chats]
    if models != expected:
        raise Failed(f"the requests went to {models} instead of {expected}")


# The steps. Each one says whether it needs the launcher on or off when it starts.

def step_install(d, apk):
    d.stock_home = d.default_home()
    d.stock_package = d.stock_home.split("/")[0]
    d.log(f"home app before the install: {d.stock_home}")
    if not d.stock_home or d.stock_package == "android":
        raise Failed("the emulator has no default home app to compare with")
    packages_before = sorted(d.sh("pm list packages").split())

    out = d.adb("install", "-r", apk, timeout=300).decode("utf-8", "replace")
    d.log(f"adb install: {out.strip()}")
    if "Success" not in out:
        raise Failed("the APK did not install")

    if d.default_home() != d.stock_home:
        raise Failed(f"installing changed the home app to {d.default_home()}")
    if any(APP_ID in candidate for candidate in d.home_candidates()):
        raise Failed("the freshly installed app is offered as a home app although the switch is off")
    packages_after = sorted(d.sh("pm list packages").split())
    added = set(packages_after) - set(packages_before)
    removed = set(packages_before) - set(packages_after)
    if added != {f"package:{APP_ID}"} or removed:
        raise Failed(f"unexpected package changes: added {added}, removed {removed}")


def step_switch_screen(d):
    switch = d.open_switch_screen()
    d.shot("switch-screen-off")
    if switch.checked:
        raise Failed("the switch is on right after the install")
    d.wait_node(lambda n: n.text.startswith("Phone Launcher is off"), "the status line 'Phone Launcher is off'")


def step_on_keep_off(d):
    d.switch_on()
    d.wait_node(lambda n: n.text == "Keep Phone Launcher?", "the question whether to keep the launcher")
    d.shot("keep-question")
    d.keep()
    home = d.wait_home(lambda h: h, "the home screen")
    d.shot("home-first-run")
    d.log(f"dock after the first run: {[n.desc for n in home.dock_icons()]}")
    if not home.dock_icons():
        raise Failed("the dock is empty after the first run")

    # The app icon must lead to the switch, also right after switching on.
    switch = d.open_switch_screen()
    d.shot("switch-screen-on")
    if not switch.checked:
        raise Failed("the switch shows off while the launcher is the home app")
    d.wait_node(lambda n: n.text.startswith("Phone Launcher is your home screen"),
                "the status line 'Phone Launcher is your home screen'")
    d.tap_off(switch)
    if any(APP_ID in candidate for candidate in d.home_candidates()):
        raise Failed("still offered as a home app after switching off")
    d.wait_node(lambda n: n.text.startswith("Phone Launcher is off"), "the status line 'Phone Launcher is off'")
    d.sh("input keyevent KEYCODE_HOME")
    d.wait_until(lambda: d.stock_package in d.resumed(), "the previous home screen to come to the front")
    time.sleep(1)
    d.shot("stock-home-after-off")

    # Right after switching off, the switch screen must open and stay open too.
    switch = d.open_switch_screen()
    time.sleep(2)
    if APP_ID not in d.resumed():
        raise Failed("the switch screen went away again right after it was opened")
    if switch.checked:
        raise Failed("the switch shows on after switching off")


def step_app_list(d):
    home = d.open_drawer()
    time.sleep(1)
    d.shot("app-list")
    apps = [n.desc for n in home.drawer_icons()]
    d.log(f"{len(apps)} apps visible in the list: {apps}")
    if len(apps) < 5:
        raise Failed("the app list shows fewer than five apps")

    search = next(n for n in home.drawer.walk() if n.cls == "android.widget.EditText")
    # Before Android 10 there are always three buttons. Later the setting says which bar is in use.
    mode = "0" if d.api < 29 else d.sh("settings get secure navigation_mode").strip()
    d.log(f"pages {home.workspace.box}, dock {home.dock.box}, search field {search.box}, "
          f"screen {d.width}x{d.height}, navigation mode {mode}")
    problems = bar_problems(home, d.height, d.density, three_buttons=mode == "0")
    if problems:
        raise Failed("the home screen runs under the system bars: " + "; ".join(problems))

    screen = d.pixels()
    if screen is None:
        d.log("this Android version gives no plain picture of the screen, the two colour checks are left out")
    else:
        seen = shows_through(screen, home)
        if seen:
            raise Failed(f"the home screen shows through the app list: {seen} of the dock can be made out")
        # The pages start just below the status bar, so the rows above them are that bar.
        apart = contrast(screen, home.workspace.box[1])
        d.log(f"status bar over the app list: darkest and brightest point are {apart} of 255 apart")
        # Dark icons on the light list are about 145 apart, light icons on it about 20.
        if apart < 80:
            raise Failed("the status bar can hardly be read while the app list is open: "
                         f"its darkest and its brightest point are only {apart} of 255 apart")

    d.tap(search)
    time.sleep(1.5)
    d.sh("input text sett")
    target = d.wait_home(
        lambda h: next((n for n in h.drawer_icons() if n.desc == "Settings"), None),
        "Settings in the search result")
    d.shot("app-search")
    d.tap(target)
    d.wait_until(lambda: "com.android.settings" in d.resumed(), "the Settings app to open")
    d.sh("input keyevent KEYCODE_HOME")
    d.wait_until(lambda: APP_ID in d.resumed(), "the home button to bring Phone Launcher back")
    time.sleep(1.5)
    d.wait_home(lambda h: h if h.drawer is None else None, "the home screen with the app list closed")
    d.shot("home-after-app")

    crashes = d.own_crashes()
    if crashes:
        raise Failed("the launcher crashed during normal use:\n" + crashes[0])


def step_drag(d):
    home = d.go_home()
    taken = home.names()
    first = d.add_from_list(cell_center(home.page, 1, 1), taken)
    taken.add(first)
    second = d.add_from_list(cell_center(home.page, 2, 1), taken)
    home = d.wait_home(lambda h: h if h.page_icon(first) and h.page_icon(second) else None,
                       "both dragged apps on the page")
    d.shot("two-apps-added")

    # A tap on an icon starts the app.
    d.tap(home.page_icon(first))
    d.wait_until(lambda: APP_ID not in d.resumed(), f"{first} to open after a tap on its icon")
    home = d.go_home()

    def from_page(name, end):
        """A drag of an icon on the page to a place given by what the home screen looks like then."""
        def plan():
            now = d.go_home()
            icon = now.page_icon(name)
            if icon is None:
                raise Failed(f"{name} is no longer on the page. On the page: {sorted(now.names())}")
            return icon.center(), end(now)
        return plan

    # Move within the page.
    target = cell_center(home.page, 0, 3)
    home = d.drag_until(
        from_page(first, lambda now: d.drop_point(now, target)),
        lambda h: h if h.page_icon(first) is not None and h.page_icon(first).contains(target) else None,
        f"{first} in the cell it was dragged to")

    # One app dropped onto another makes a folder.
    home = d.drag_until(
        from_page(second, lambda now: d.drop_point(now, now.page_icon(first).center())),
        lambda h: h if h.page_icon("Folder") and not h.page_icon(first) and not h.page_icon(second) else None,
        "a folder in place of the two apps")
    d.shot("folder-created")
    d.tap(home.page_icon("Folder"))
    home = d.wait_home(lambda h: h if len(h.folder_icons()) == 2 else None, "the open folder with both apps")
    d.shot("folder-open")

    # Out of the folder again, into the top row, which lies right below the bar that removes
    # an item. A folder with one app left turns back into that app.
    target = cell_center(home.page, 2, 0)

    def out_of_folder():
        now = d.wait_home(lambda h: h, "the home screen")
        if len(now.folder_icons()) != 2:
            now = d.go_home()
            d.tap(now.page_icon("Folder"))
            now = d.wait_home(lambda h: h if len(h.folder_icons()) == 2 else None, "the open folder with both apps")
        child = next(n for n in now.folder_icons() if n.desc == second)
        return child.center(), d.drop_point(now, target)

    home = d.drag_until(
        out_of_folder,
        lambda h: h if h.folder is None and h.page_icon(first) and not h.page_icon("Folder")
        and h.page_icon(second) is not None and h.page_icon(second).contains(target) else None,
        "both apps back on the page, without the folder")

    # Dock to page, then page to the freed dock slot.
    dock_before = home.dock_icons()
    if dock_before:
        mover = dock_before[-1]
        slot = mover.center()
        target = cell_center(home.page, 3, 1)

        def out_of_dock():
            now = d.go_home()
            icon = next((n for n in now.dock_icons() if n.desc == mover.desc), None)
            if icon is None:
                raise Failed(f"{mover.desc} is no longer in the dock. In the dock: {[n.desc for n in now.dock_icons()]}")
            return icon.center(), d.drop_point(now, target)

        home = d.drag_until(
            out_of_dock,
            lambda h: h if len(h.dock_icons()) == len(dock_before) - 1 and h.page_icon(mover.desc) is not None
            and h.page_icon(mover.desc).contains(target) else None,
            f"{mover.desc} moved from the dock to the page")
        home = d.drag_until(
            from_page(second, lambda now: slot),
            lambda h: h if any(n.desc == second for n in h.dock_icons()) and not h.page_icon(second) else None,
            f"{second} in the dock")
        d.shot("dock-changed")

    # Dropped on the bar at the top, an icon leaves the home screen. Undo brings it back.
    spot = home.page_icon(first).center()
    # The Undo bar goes away by itself after a few seconds, so the button is taken from the same look at the screen.
    undo = d.drag_until(
        from_page(first, lambda now: (d.width // 2, now.workspace.box[1] + 60)),
        lambda h: None if h.page_icon(first) else next(
            (n for n in h.nodes if n.text == "Undo" and n.pkg == APP_ID), None),
        f"the home screen without {first} and with the Undo button after the drop on the bar at the top")
    d.tap(undo)
    home = d.wait_home(
        lambda h: h if h.page_icon(first) is not None and h.page_icon(first).contains(spot) else None,
        f"{first} back in its cell after Undo")

    # The same through the menu of the icon, this time without Undo.
    d.long_press(home.page_icon(first))
    remove = d.wait_node(
        lambda n: n.text == "Remove" and n.pkg == APP_ID, "the entry 'Remove' in the menu of an icon")
    d.shot("icon-menu")
    d.tap(remove)
    d.wait_home(lambda h: h if not h.page_icon(first) and h.has_text("Undo") else None,
                f"the home screen without {first} and with the Undo bar", timeout=6)
    d.wait_home(lambda h: h if not h.page_icon(first) and not h.has_text("Undo") else None,
                "the Undo bar to go away by itself")
    d.shot("after-drag-and-drop")

    crashes = d.own_crashes()
    if crashes:
        raise Failed("the launcher crashed while dragging:\n" + crashes[0])


def widget_rows(nodes):
    """(app, widget, size, node) for every widget row of the picker that is on screen."""
    rows = []
    group = "?"
    scroll = next((n for n in nodes if n.cls == "android.widget.ScrollView" and n.pkg == APP_ID), None)
    if scroll is None or not scroll.children:
        return rows
    for child in scroll.children[0].children:
        if child.cls == "android.widget.TextView":
            group = child.text
        elif child.cls == "android.widget.LinearLayout":
            texts = [m.text for m in child.walk() if m.cls == "android.widget.TextView" and m.text]
            if len(texts) >= 2:
                rows.append((group, texts[0], texts[1], child))
    return rows


def widget_rank(row):
    """Widgets that need no set-up and do not move come first."""
    group, label = row[0].lower(), row[1].lower()
    if "chrome" in group and "search" in label:
        return 0
    if "search" in label:
        return 1
    if "digital" in label:
        return 2
    if "clock" in group and "analog" not in label:
        return 3
    return 9


def scroll_picker(d, pages):
    x = d.width // 2
    for _ in range(pages):
        d.sh(f"input swipe {x} {int(d.height * 0.75)} {x} {int(d.height * 0.3)} 400")
        time.sleep(0.8)


def step_widget(d):
    before = len(d.go_home().widgets())
    d.open_home_menu("Widgets")
    d.wait_until(lambda: "WidgetPickerActivity" in d.resumed(), "the widget list to open")
    time.sleep(1)
    d.shot("widget-list")

    # Read the whole list first, page by page.
    found = []
    seen = set()
    for page in range(10):
        rows = widget_rows(d.dump())
        fresh = [row for row in rows if row[:3] not in seen]
        if page > 0 and not fresh:
            break
        for row in fresh:
            seen.add(row[:3])
            found.append((row[0], row[1], row[2], page))
        scroll_picker(d, 1)
    d.log(f"{len(found)} widgets offered: {[(g, w, s) for g, w, s, _ in found]}")
    if not found:
        raise Failed("the widget list is empty")
    d.sh("input keyevent KEYCODE_BACK")

    candidates = sorted(found, key=widget_rank)[:3]
    for group, label, size, page in candidates:
        d.log(f"adding the widget '{label}' of {group} ({size})")
        d.open_home_menu("Widgets")
        d.wait_until(lambda: "WidgetPickerActivity" in d.resumed(), "the widget list to open")
        time.sleep(1)
        scroll_picker(d, page)
        row = next((r for r in widget_rows(d.dump()) if r[1] == label and r[2] == size), None)
        if row is None:
            d.log("the widget is not on the screen where it was found before")
            d.sh("input keyevent KEYCODE_BACK")
            continue
        d.tap(row[3])
        deadline = time.time() + 30
        home = None
        while time.time() < deadline:
            nodes = d.dump()
            allow = next((n for n in nodes if n.pkg != APP_ID and n.cls.endswith("Button")
                          and n.text.lower() in ("create", "allow", "ok")), None)
            if allow is not None:
                d.shot("widget-permission")
                d.tap(allow)
                time.sleep(1.5)
                continue
            candidate = Home(nodes)
            if candidate.valid and len(candidate.widgets()) > before:
                home = candidate
                break
            time.sleep(1)
        if home is not None:
            break
        d.log(f"'{label}' did not arrive. In front: {d.resumed()}. On screen: {d.texts(d.dump())}")
        d.shot("widget-not-added")
        d.sh("input keyevent KEYCODE_BACK")
        time.sleep(1)
    else:
        raise Failed("none of the tried widgets arrived on the home screen")
    time.sleep(2)
    d.shot("widget-added")

    # Touch and hold on the widget opens its menu, and Change size makes it narrower or wider.
    widget = home.widgets()[0]
    d.long_press(widget)
    entry = d.wait_node(lambda n: n.text == "Change size" and n.pkg == APP_ID,
                        "the entry 'Change size' in the menu of a widget")
    d.tap(entry)
    d.wait_node(lambda n: n.desc == "Width +", "the size dialog")
    buttons = d.dump()
    change = next((n for n in buttons if n.desc == "Width −" and n.enabled), None) or \
        next((n for n in buttons if n.desc == "Width +" and n.enabled), None)
    if change is None:
        raise Failed("the size dialog offers no change of the width")
    d.tap(change)
    d.tap(d.wait_node(lambda n: n.text.lower() == "ok" and n.cls.endswith("Button"), "the OK button"))
    d.wait_home(
        lambda h: h if h.widgets() and h.widgets()[0].width() != widget.width() else None,
        "the widget with its new width")
    d.shot("widget-resized")

    crashes = d.own_crashes()
    if crashes:
        raise Failed("the launcher crashed while a widget was added:\n" + crashes[0])


def step_settings(d):
    before = arrangement(d.go_home())
    d.open_settings()
    d.shot("settings")
    d.tap(d.find_scrolling(lambda n: n.desc == "Columns +", "the plus button for the columns"))
    time.sleep(1.5)
    home = d.go_home()
    d.shot("five-columns")
    icons = home.page_icons()
    if not icons:
        raise Failed("no icon on the page to measure")
    if any(icon.width() > home.page.width() / 4.5 for icon in icons):
        raise Failed("the icons did not get narrower with five columns")
    if [name for name, _ in arrangement(home)["page"]] != [name for name, _ in before["page"]]:
        raise Failed(f"the grid change lost or added icons: {arrangement(home)} instead of {before}")

    d.open_settings()
    d.tap(d.find_scrolling(lambda n: n.text == "Bring back an earlier arrangement" and n.pkg == APP_ID,
                           "the button 'Bring back an earlier arrangement'"))
    d.tap(d.wait_node(lambda n: n.rid == "android:id/text1" and n.pkg == APP_ID, "the list of earlier arrangements"))
    d.tap(d.wait_node(lambda n: n.text.lower() == "replace" and n.cls.endswith("Button"), "the button 'Replace'"))
    time.sleep(2)
    after = arrangement(d.go_home())
    d.shot("earlier-arrangement-back")
    if after != before:
        raise Failed(f"the earlier arrangement did not come back as it was: {after} instead of {before}")


def step_hide(d):
    home = d.open_drawer()
    on_home = home.names()
    names = [n.desc for n in home.drawer_icons()]
    victim = next((n for n in home.drawer_icons() if n.desc not in on_home and names.count(n.desc) == 1), None)
    if victim is None:
        raise Failed("found no app in the list to hide")
    name = victim.desc
    d.long_press(victim)
    entry = d.wait_node(lambda n: n.text == "Hide from app list" and n.pkg == APP_ID,
                        "the entry 'Hide from app list' in the menu of an app")
    d.shot("app-list-menu")
    d.tap(entry)
    d.wait_home(
        lambda h: h if h.drawer_icons() and all(n.desc != name for n in h.drawer_icons()) else None,
        f"the app list without {name}")

    d.open_settings()
    d.tap(d.find_scrolling(lambda n: n.text == "Hidden apps" and n.pkg == APP_ID, "the row 'Hidden apps'"))
    d.tap(d.wait_node(lambda n: n.text == name and n.pkg == APP_ID, f"{name} in the list of hidden apps"))
    d.tap(d.wait_node(lambda n: n.text.lower() == "ok" and n.cls.endswith("Button"), "the OK button"))
    time.sleep(1)
    home = d.open_drawer()
    if all(n.desc != name for n in home.drawer_icons()):
        raise Failed(f"{name} did not come back to the app list")


def step_restart_and_update(d, apk):
    before = arrangement(d.go_home())
    d.log(f"arrangement: {before}")
    if not before["page"] and not before["widgets"]:
        raise Failed("the page is empty, so there is nothing to compare")

    d.sh(f"am force-stop {APP_ID}")
    time.sleep(2)
    after = arrangement(d.go_home())
    d.shot("after-restart")
    if after != before:
        raise Failed(f"the arrangement changed over a restart of the launcher: {after}")

    out = d.adb("install", "-r", apk, timeout=300).decode("utf-8", "replace")
    if "Success" not in out:
        raise Failed(f"installing over the running launcher failed: {out.strip()}")
    time.sleep(3)
    if APP_ID not in d.default_home():
        raise Failed(f"after an update the home app is {d.default_home()}")
    after = arrangement(d.go_home())
    d.shot("after-update")
    if after != before:
        raise Failed(f"the arrangement changed over an update of the launcher: {after}")


def step_lock(d):
    if d.api < 30:
        # Older versions start a new process for every injected tap, which is too slow for a double tap.
        raise Skipped("needs Android 11 or newer for a scripted double tap")
    d.sh(f"settings put secure enabled_accessibility_services {LOCK_SERVICE}")
    d.sh("settings put secure accessibility_enabled 1")
    time.sleep(3)
    d.open_settings()
    switch = d.find_scrolling(
        lambda n: n.cls == "android.widget.Switch" and n.text.startswith("Double tap"),
        "the switch for double tap to lock")
    if not switch.checked:
        d.tap(switch)
        time.sleep(1.5)
        # The explanation only appears while the service is not running.
        cancel = next((n for n in d.dump() if n.text.lower() == "cancel" and n.cls.endswith("Button")), None)
        if cancel is not None:
            d.log("the settings say the lock service is not running")
            d.tap(cancel)
    d.shot("settings-double-tap")

    home = d.go_home()
    x, y = empty_spot(home)
    # The two taps have to be between 40 and 300 milliseconds apart. How long the shell takes
    # between them depends on the machine, so a few different pauses are tried.
    for attempt, pause in enumerate(("", "sleep 0.05;", "", "sleep 0.1;")):
        d.sh(f"input tap {x} {y}; {pause} input tap {x} {y}")
        time.sleep(2.5)
        if d.asleep():
            d.log(f"the display went off after double tap number {attempt + 1}")
            break
    else:
        d.log("accessibility: " + d.sh("dumpsys accessibility | grep -i -m 6 phonelauncher"))
        raise Failed("the double tap did not switch the display off")
    d.sh("input keyevent KEYCODE_WAKEUP")
    time.sleep(1)
    d.sh("wm dismiss-keyguard")
    time.sleep(2)
    d.go_home()


def step_switch_back_button(d):
    d.switch_on()
    d.wait_node(lambda n: n.text == "Keep Phone Launcher?", "the question whether to keep the launcher")
    button = d.wait_node(lambda n: n.text.lower() == "switch back", "the button 'Switch back'")
    d.tap(button)
    d.wait_until(lambda: d.default_home() == d.stock_home, "the previous home app to be the default again")
    d.wait_until(lambda: d.stock_package in d.resumed(), "the previous home screen to come to the front")


def fail_until_off(d, marker, seconds):
    d.marker(marker, True)
    d.sh("logcat -b crash -c")
    d.sh(f"am force-stop {APP_ID}")
    deadline = time.time() + seconds
    presses = 0
    while time.time() < deadline and d.default_home() != d.stock_home:
        d.sh("input keyevent KEYCODE_HOME")
        presses += 1
        time.sleep(2.5)
        d.dismiss_crash_dialog()
        # After a crash of the launcher, Android asks which home app to use. Android 10 does
        # that after the first crash already. Someone who picks the broken launcher there
        # once more has to end up on the previous home screen as well.
        if d.answer_home_question("just once"):
            d.log("picked Phone Launcher again in Android's question about the home app")
            time.sleep(2.5)
            d.dismiss_crash_dialog()
    d.marker(marker, False)
    d.log(f"home button pressed {presses} times until the launcher was off")
    if d.default_home() != d.stock_home:
        raise Failed(f"the launcher was still the home app after {seconds} seconds of failing starts")
    d.dismiss_crash_dialog()
    d.sh("input keyevent KEYCODE_HOME")
    d.wait_until(lambda: d.stock_package in d.resumed(), "the previous home screen to come to the front")
    time.sleep(1)


def step_single_crash(d):
    """One crash must not switch the launcher off, and must not leave it in a state without a way on."""
    if not DEBUG_BUILD:
        raise Skipped("only the debug build can be made to crash on purpose")
    before = arrangement(d.go_home())
    d.sh("logcat -b crash -c")
    # The marker first: Android starts a stopped home app again at once.
    d.marker("crash_once", True)
    d.sh(f"am force-stop {APP_ID}")
    d.sh("input keyevent KEYCODE_HOME")
    d.wait_until(lambda: d.own_crashes(), "the launcher to crash once", timeout=40)
    time.sleep(4)
    d.dismiss_crash_dialog()
    crashes = len(d.own_crashes())
    if crashes != 1:
        raise Failed(f"expected one crash, the log shows {crashes}")
    now = d.default_home()
    d.log(f"default home after one crash: {now}")
    if now == d.stock_home:
        raise Failed("a single crash switched the launcher off")
    if APP_ID not in now:
        # Android no longer uses the crashed launcher without asking. The switch screen has
        # to say so, and Android's question has to bring the launcher back.
        switch = d.open_switch_screen()
        d.shot("switch-screen-after-one-crash")
        if not switch.checked:
            raise Failed("the switch shows off after a single crash")
        d.wait_node(lambda n: n.text.startswith("Phone Launcher is switched on. Android will ask"),
                    "the status line that says Android will ask")
        d.wait_node(lambda n: n.text.startswith("Phone Launcher crashed on"), "the notice about the crash")
        d.sh("input keyevent KEYCODE_HOME")
        time.sleep(2)
        d.shot("android-asks-after-one-crash")
        d.choose_home("always")
    after = arrangement(d.go_home())
    d.shot("home-after-one-crash")
    if after != before:
        raise Failed(f"the arrangement changed over a crash: {after} instead of {before}")
    switch = d.open_switch_screen()
    if not switch.checked:
        raise Failed("the switch shows off although Phone Launcher is the home app again")
    d.wait_node(lambda n: n.text.startswith("Phone Launcher is your home screen"),
                "the status line 'Phone Launcher is your home screen'")


def step_crash_guard(d):
    if not DEBUG_BUILD:
        raise Skipped("only the debug build can be made to crash on purpose")
    d.switch_on_and_keep()
    fail_until_off(d, "crash_on_start", 120)
    d.shot("stock-home-after-crashes")
    d.notice("crashed 2 times", "the notice about two crashes")
    d.shot("notice-crashes")
    d.tap(d.wait_node(lambda n: n.text.lower() == "show crash details", "the button 'Show crash details'"))
    d.wait_node(lambda n: "crash requested by the test marker file" in n.text, "the stack trace of the crash")
    d.shot("crash-details")
    d.tap(d.wait_node(lambda n: n.text.lower() == "close", "the Close button"))


def step_startup_guard(d):
    if not DEBUG_BUILD:
        raise Skipped("only the debug build can be made to fail its start on purpose")
    d.switch_on_and_keep()
    fail_until_off(d, "kill_on_start", 120)
    d.notice("never reached the screen", "the notice about failed starts")
    d.shot("notice-failed-starts")


def step_unanswered(d):
    d.switch_on()
    d.wait_node(lambda n: n.text == "Keep Phone Launcher?", "the question whether to keep the launcher")
    started = time.time()
    d.wait_until(lambda: d.default_home() == d.stock_home,
                 "the previous home app to come back without an answer", timeout=60)
    d.log(f"switched back {time.time() - started:.0f} seconds after the question appeared")
    d.wait_until(lambda: d.stock_package in d.resumed(), "the previous home screen to come to the front")
    d.notice("nobody confirmed", "the notice about the unanswered question")
    d.shot("notice-unanswered")


def click_tile(d):
    """Taps the tile with the Quick Settings panel open, as a user has it.

    With the panel closed, Android 8 holds the tap back until the panel opens the next time.
    """
    d.sh("cmd statusbar expand-settings")
    time.sleep(2)
    out = d.sh(f"cmd statusbar click-tile {TILE}").strip()
    if out:
        d.log(f"click-tile: {out}")


def step_tile(d):
    out = d.sh(f"cmd statusbar add-tile {TILE}").strip()
    if out:
        d.log(f"add-tile: {out}")
    time.sleep(4)
    if d.api < 29:
        # Android 8 remembers the home app that was chosen earlier and would switch on without
        # a word. With that forgotten, the tile has to get through Android's settings, the way
        # it does on a phone where the launcher was never on before.
        d.sh(f"cmd package set-home-activity {d.stock_home}")
        time.sleep(2)

    # Off: a tap on the tile opens the switch screen, which starts switching on by itself.
    problem = ""
    for attempt in range(1, 4):
        click_tile(d)
        problem = d.answer_as_home()
        if not problem:
            break
        d.log(f"switching on with the tile, attempt {attempt} of 3: {problem}")
        d.sh("cmd statusbar collapse")
    if problem:
        raise Failed(f"the Quick Settings tile did not switch the launcher on. The last attempt: {problem}")
    d.wait_for_new_home()
    d.wait_node(lambda n: n.text == "Keep Phone Launcher?", "the question whether to keep the launcher")
    d.shot("keep-question-after-tile")
    d.keep()
    d.go_home()

    # On: a tap on the tile switches off.
    click_tile(d)
    try:
        d.wait_until(lambda: d.default_home() == d.stock_home,
                     "the Quick Settings tile to switch the launcher off", timeout=30)
    finally:
        d.sh("cmd statusbar collapse")
    d.wait_until(lambda: d.stock_package in d.resumed(), "the previous home screen to come to the front")
    if any(APP_ID in candidate for candidate in d.home_candidates()):
        raise Failed("still offered as a home app after the tile switched the launcher off")
    d.sh("cmd statusbar expand-settings")
    time.sleep(2)
    d.shot("quick-settings")
    d.sh("cmd statusbar collapse")


def step_arrangement_kept(d, expected):
    """After all the switching on and off, the arrangement is still the one the test built."""
    d.switch_on_and_keep()
    now = arrangement(d.go_home())
    d.shot("arrangement-at-the-end")
    if expected and now != expected[0]:
        raise Failed(f"the arrangement is {now}, but before the safety steps it was {expected[0]}")
    d.switch_off()


def step_claude_setup(d, claude):
    if not DEBUG_BUILD:
        raise Skipped("only the debug build can be pointed at a stand-in for Claude")
    claude.start(d)
    d.sh("settings put secure show_ime_with_hard_keyboard 1")

    d.open_settings()
    if d.setting_value("API key") != "Not set":
        raise Failed("a fresh install already claims to have an API key")
    d.tap(d.settings_find(lambda n: n.text == "API key" and n.pkg == APP_ID, "the row 'API key'"))
    field = d.wait_node(lambda n: n.cls == "android.widget.EditText" and n.pkg == APP_ID, "the field for the API key")
    d.tap(field)
    time.sleep(0.8)
    d.sh(f"input text {CLAUDE_KEY}")
    time.sleep(0.8)
    shown = next((n.text for n in d.dump() if n.cls == "android.widget.EditText" and n.pkg == APP_ID), "")
    if CLAUDE_KEY in shown:
        raise Failed("the API key is shown in clear text while it is typed")
    d.shot("api-key-dialog")
    d.tap(d.wait_node(lambda n: n.text.lower() == "save" and n.cls.endswith("Button"), "the Save button"))
    time.sleep(1)
    if d.setting_value("API key") != "Stored, encrypted on this phone":
        raise Failed(f"after saving, the settings say about the key: {d.setting_value('API key')}")
    if CLAUDE_KEY in d.sh(f"run-as {APP_ID} sh -c 'cat files/* shared_prefs/* 2>/dev/null'"):
        raise Failed("the API key lies in the app's storage in clear text")

    d.setting_switch("Claude bar on the home screen", True)
    d.shot("settings-claude")
    home = d.go_home()
    bar = next((n for n in home.nodes if n.text == "Ask Claude" and n.pkg == APP_ID), None)
    if bar is None:
        raise Failed("the bar 'Ask Claude' did not appear on the home screen")
    d.shot("claude-bar")
    covered = [n.desc for n in home.page_icons() + home.dock_icons()
               if n.box[1] < bar.box[3] and bar.box[1] < n.box[3] and n.box[0] < bar.box[2] and bar.box[0] < n.box[2]]
    if covered:
        raise Failed(f"the bar 'Ask Claude' lies over icons: {covered}")
    mode = d.sh("settings get secure navigation_mode").strip()
    problems = bar_problems(home, d.height, d.density, three_buttons=mode == "0")
    if problems:
        raise Failed("with the Claude bar the home screen runs under the system bars: " + "; ".join(problems))
    claude.ready = True


def current_state(first_text):
    """The description of the phone in a request, without the chat that came before it."""
    return first_text.split("Current state of the phone:")[-1]


def installed_apps(state):
    """The installed apps as the description lists them: (a-ref, name)."""
    return re.findall(r'^  (a\d+) "([^"]+)"', current_state(state), re.M)


def unplaced_apps(state, on_home):
    """Apps that are nowhere on the home screen, not in a folder either, and whose name no other app has."""
    state = current_state(state)
    home = state.split("Installed apps")[0]
    placed = set(re.findall(r"\((a\d+)\)", home))
    listed = installed_apps(state)
    names = [name for _, name in listed]
    return [(ref, name) for ref, name in listed
            if ref not in placed and name not in on_home and names.count(name) == 1 and f'"{name}"' not in home]


def folder_children(state, title):
    """What the description lists inside a folder of the home screen: (i-ref, name), or None without the folder."""
    line = re.search(r'^  i\d+ folder "' + re.escape(title) + r'" containing: (.*) (?:at \d+,\d+|in slot \d+)$',
                     current_state(state), re.M)
    return re.findall(r'(i\d+) "([^"]+)"', line.group(1)) if line is not None else None


def moved_by(before, after, added):
    """What an arrangement with one more icon changed for the icons that were there before, in words."""
    changes = []
    old = sorted(before["page"])
    new = sorted(entry for entry in after["page"] if entry[0] != added)
    if new != old:
        changes.append(f"on the page {[e for e in old if e not in new]} became {[e for e in new if e not in old]}")
    if after["dock"] != before["dock"]:
        changes.append(f"the dock {before['dock']} became {after['dock']}")
    return changes


def one_more_app(on_home, picked):
    """Two answers of the stand-in: a tool call that puts one app nobody placed yet on the first page, then words."""
    def place_an_app(request):
        for ref, name in unplaced_apps(request.first_text, on_home):
            picked["ref"], picked["name"] = ref, name
            return fake_claude.tool("arrange_home", {"summary": f"{name} on the first page", "pages": [[ref]]})
        raise AssertionError("the state lists no app that is not on the home screen yet")

    def after_the_tool(request):
        results = request.tool_results
        if len(results) != 1 or "Queued" not in str(results[0][1]) or results[0][2]:
            raise AssertionError(f"the launcher answered the tool call with {results}")
        return fake_claude.text(f"I would put {picked['name']} on the first page.")

    return place_an_app, after_the_tool


def step_claude_request(d, claude):
    """A request, Claude's proposal, Apply and Undo."""
    fake = claude.need()
    home = d.go_home()
    before = arrangement(home)
    on_home = home.names()
    room = bool(free_cells(home))
    picked = {}
    words = "put one more app on the first page"

    fake.expect(*one_more_app(on_home, picked))
    d.open_panel(new_chat=True)
    d.shot("claude-panel")
    d.ask(words)
    panel = d.wait_panel(lambda p: p.apply is not None and not p.busy, "Claude's proposal with the Apply button")
    d.shot("claude-proposal")
    claude.check()
    expect_models(fake, [fake_claude.FAST, fake_claude.FAST])
    first, second = fake.chats
    if first.user_request.lower() != words:
        raise Failed(f"Claude was asked {first.user_request!r} instead of {words!r}")
    for part in ("Home screen:", "Installed apps", "Dock:", "Launcher settings:"):
        if part not in first.first_text:
            raise Failed(f"the description of the phone lacks the part '{part}'")
    if "Earlier in this chat" in first.first_text:
        raise Failed("a new chat started with an old conversation")
    if "use_stronger_model" not in first.tool_names or "arrange_home" not in first.tool_names:
        raise Failed(f"the fast model was offered these tools: {first.tool_names}")
    if CLAUDE_KEY in json_text(first.body) or CLAUDE_KEY in json_text(second.body):
        raise Failed("the API key is part of what Claude is told")
    if len(second.messages) != 3:
        raise Failed(f"the tool result came back in {len(second.messages)} messages instead of 3")
    if f"I would put {picked['name']} on the first page." not in panel.conversation or words not in panel.conversation.lower():
        raise Failed(f"the conversation does not show the request and the answer: {panel.conversation!r}")
    if len(panel.preview) != 1 or picked["name"] not in panel.preview[0]:
        raise Failed(f"the preview shows {panel.preview}")
    behind = Home(d.dump())
    if behind.valid and behind.page_icon(picked["name"]) is not None:
        raise Failed("the proposal was carried out before Apply was tapped")

    d.tap(panel.apply)
    panel = d.wait_panel(lambda p: p.undo is not None and "Done." in p.conversation and p.apply is None,
                         "the note 'Done.' with the Undo button")
    d.wait_home(lambda h: h.page_icon(picked["name"]), f"{picked['name']} on the first page after Apply")
    d.shot("claude-applied")
    behind = Home(d.dump())
    if not behind.valid or behind.page.box != home.page.box or behind.dock.box != home.dock.box:
        # With the keyboard up the page may be laid out differently. The step for the folder compares with the panel closed.
        d.log("The page is laid out differently under the open panel, so what the new app moved is not compared here")
    else:
        moved = moved_by(before, arrangement(behind), picked["name"])
        if room and moved:
            raise Failed(f"the page had a free cell, and still the new app moved what was there: {moved}")

    d.tap(panel.undo)
    d.wait_panel(lambda p: p.undo is None and "Taken back." in p.conversation, "the note 'Taken back.'")
    after = arrangement(d.go_home())
    d.shot("claude-undone")
    if after != before:
        raise Failed(f"Undo did not bring the arrangement back: {after} instead of {before}")
    claude.check()


def json_text(value):
    import json
    return json.dumps(value)


def step_claude_follow_up(d, claude):
    """A request the larger model answers, then more requests in the same chat. On a phone this once ended in an error."""
    fake = claude.need()
    before = arrangement(d.go_home())
    large_words, small_words, last_words = "tidy up the whole home screen", "and set a timer for tea", "what did we do so far"

    def hand_over(request):
        return fake_claude.tool("use_stronger_model", {"reason": "the whole home screen"})

    def large(request):
        if request.model != fake_claude.STRONG:
            raise AssertionError(f"after handing over, the request went to {request.model}")
        if "use_stronger_model" in request.tool_names:
            raise AssertionError("the larger model was offered the tool that hands over to it")
        if len(request.messages) != 1:
            raise AssertionError("the larger model was sent the fast model's turns")
        return fake_claude.tool("change_launcher_settings", {"show_app_names": False})

    fake.expect(hand_over, large, fake_claude.text("I would hide the app names."))
    d.open_panel(new_chat=True)
    d.ask(large_words)
    panel = d.wait_panel(lambda p: p.apply is not None and not p.busy, "the proposal of the larger model")
    d.shot("claude-larger-model")
    claude.check()
    if "larger model" not in panel.conversation:
        raise Failed("the panel does not say that the larger model answered")
    if not any("Show app names" in line and "off" in line for line in panel.preview):
        raise Failed(f"the preview shows {panel.preview}")
    d.tap(panel.cancel)
    d.wait_panel(lambda p: p.apply is None, "the proposal to go away after Cancel")

    def follow_up(request):
        if request.model != fake_claude.FAST:
            raise AssertionError(f"the next request went to {request.model}")
        if len(request.messages) != 1:
            raise AssertionError("the next request carried Claude's earlier answers along as messages")
        told = request.first_text.lower()
        for needed in ("earlier in this chat", large_words, "i would hide the app names.", "cancelled the proposal"):
            if needed not in told:
                raise AssertionError(f"the next request does not mention {needed!r}")
        return fake_claude.tool("set_timer", {"seconds": 90, "label": "Tea"})

    fake.expect(follow_up, fake_claude.text("A timer of 90 seconds."))
    d.ask(small_words, by="enter")
    panel = d.wait_panel(lambda p: p.apply is not None and not p.busy and "A timer of 90 seconds." in p.conversation,
                         "the answer to the request after the large one")
    d.shot("claude-follow-up")
    claude.check()
    if "went wrong" in panel.conversation:
        raise Failed(f"the follow-up request ended in an error: {panel.after(small_words)!r}")
    if not any("Timer" in line for line in panel.preview):
        raise Failed(f"the preview shows {panel.preview}")
    d.tap(panel.cancel)
    d.wait_panel(lambda p: p.apply is None, "the proposal to go away after Cancel")

    def recap(request):
        told = request.first_text.lower()
        if not (told.find(large_words) < told.find(small_words) < told.rfind(last_words)):
            raise AssertionError("the earlier requests are not listed in their order")
        if told.count("cancelled the proposal") != 2:
            raise AssertionError("the two cancelled proposals are not both on record")
        return fake_claude.text("Two proposals, both cancelled.")

    fake.expect(recap)
    d.ask(last_words)
    d.wait_panel(lambda p: not p.busy and "Two proposals, both cancelled." in p.conversation, "the answer to the third request")
    claude.check()
    expect_models(fake, [fake_claude.FAST, fake_claude.STRONG, fake_claude.STRONG,
                         fake_claude.FAST, fake_claude.FAST, fake_claude.FAST])
    after = arrangement(d.go_home())
    if after != before:
        raise Failed(f"cancelled proposals changed the home screen: {after} instead of {before}")


def step_claude_errors(d, claude):
    """What the API refuses is said in plain words, and the chat goes on afterwards."""
    fake = claude.need()
    d.open_panel(new_chat=True)
    cases = [
        ("question one", fake_claude.error(401, "authentication_error", "invalid x-api-key"), "The API key was refused"),
        ("question two", fake_claude.error(529, "overloaded_error", "Overloaded"), "Claude is busy right now"),
        ("question three", fake_claude.error(400, "invalid_request_error",
                                             "Your credit balance is too low to access the Anthropic API."), "no credit left"),
        ("question four", fake_claude.error(500, "api_error", "Internal server error"), "Claude is busy right now"),
        ("question five", fake_claude.Answer(words="half an ans", stop_reason="max_tokens"), "the answer was cut off"),
        ("question six", fake_claude.Answer(stop_reason="refusal"), "Claude declined this request"),
        ("question seven", fake_claude.error(400, "invalid_request_error", "messages: something odd"), "something odd"),
    ]
    for words, answer, expected in cases:
        fake.expect(answer)
        d.ask(words)
        d.wait_panel(lambda p: not p.busy and expected in p.after(words), f"'{expected}' after {words}")
    d.shot("claude-errors")
    claude.check()

    def after_failures(request):
        if "Earlier in this chat" in request.first_text:
            raise AssertionError("requests that failed are told to Claude as if they had been answered")
        return fake_claude.text("All good again.")

    fake.expect(after_failures)
    d.ask("question eight")
    d.wait_panel(lambda p: not p.busy and "All good again." in p.after("question eight"), "an answer after the failures")

    panel = d.panel()
    d.tap(panel.new_chat)
    d.wait_panel(lambda p: p.conversation == "", "an empty conversation after 'New chat'")

    def fresh(request):
        if "Earlier in this chat" in request.first_text or "question eight" in request.first_text:
            raise AssertionError("'New chat' kept the old conversation")
        return fake_claude.text("A fresh start.")

    fake.expect(fresh)
    d.ask("question nine")
    panel = d.wait_panel(lambda p: not p.busy and "A fresh start." in p.conversation, "an answer in the new chat")
    if "question eight" in panel.conversation:
        raise Failed("'New chat' left the old conversation on the screen")
    claude.check()
    d.go_home()


def step_claude_typing(d, claude):
    """Typing, deleting and sending in the panel, also while Claude is answering."""
    fake = claude.need()
    panel = d.open_panel(new_chat=True)
    d.tap(panel.input)
    time.sleep(0.5)
    d.type_text("helps")
    d.wait_panel(lambda p: p.typed.lower() == "helps", "'helps' in the input field")
    d.sh("input keyevent KEYCODE_DEL")
    d.wait_panel(lambda p: p.typed.lower() == "help", "the delete key to take a letter away")

    fake.expect(fake_claude.text("First answer.", delay=40.0), fake_claude.text("Second answer."))
    d.sh("input keyevent KEYCODE_ENTER")
    d.wait_panel(lambda p: p.busy and p.typed == "", "the request on its way and the field empty")
    # From here on the field is never tapped again: on a phone it took no delete key after a request was sent.
    d.type_text("tests")
    d.wait_panel(lambda p: p.typed.lower() == "tests", "typing right after sending, without a tap on the field")
    d.sh("input keyevent KEYCODE_DEL")
    panel = d.wait_panel(lambda p: p.typed.lower() == "test", "the delete key right after sending, without a tap on the field")
    d.shot("claude-typing-while-busy")
    pressed = d.clock()
    d.sh("input keyevent KEYCODE_ENTER")

    def second_request(p):
        return p.typed == "" and "test" in p.conversation.lower().split("help", 1)[-1]
    try:
        panel = d.wait_panel(second_request, "the second request in the conversation", timeout=12)
    except Failed:
        # Once on Android 16 the Enter key went nowhere and the word stayed in the field. Pressed once
        # more, and counted: a second time in one run fails the step, and the summary names it.
        d.enter_repeats += 1
        d.log(f"the Enter key did not send while Claude was busy; the field holds {d.panel().typed!r}. "
              f"Pressing it once more (repeat {d.enter_repeats} of this run)")
        d.shot("claude-enter-lost")
        for line in d.log_since(pressed, r"InputMethod|ImeTracker|LatinIME|Keyboard|PhoneLauncher|KEYCODE_ENTER", limit=25):
            d.log("device log: " + line)
        if d.enter_repeats > 1:
            raise Failed("the Enter key did not send while Claude was busy, for the second time in this run")
        d.sh("input keyevent KEYCODE_ENTER")
        panel = d.wait_panel(second_request, "the second request in the conversation after a second Enter")
    still_busy = panel.busy and len(fake.chats) == 1
    if not still_busy:
        d.log("the first answer came before the second request was sent, so the waiting line was not tried")
    panel = d.wait_panel(lambda p: not p.busy and "Second answer." in p.conversation,
                         "both answers, the second for the request sent while Claude was busy", timeout=90)
    if "First answer." not in panel.conversation:
        raise Failed("the answer to the first request got lost")
    asked = [r.user_request.lower() for r in fake.chats]
    if asked != ["help", "test"]:
        raise Failed(f"Claude was asked {asked} instead of ['help', 'test']")
    if "User: help" not in fake.chats[1].first_text and "user: help" not in fake.chats[1].first_text.lower():
        raise Failed("the second request does not know the first")

    # After the answers, still without a tap.
    d.type_text("words")
    d.wait_panel(lambda p: p.typed.lower() == "words", "typing after an answer, without a tap on the field")
    for _ in range(5):
        d.sh("input keyevent KEYCODE_DEL")
    d.wait_panel(lambda p: p.typed == "", "the delete key to empty the field after an answer")
    claude.check()

    # The keys of the on-screen keyboard, where Android can tell where they are.
    keys = d.keyboard_keys()
    delete = keys.get("delete") or keys.get("backspace")
    letters = [keys.get(letter) for letter in "was"]
    if delete is None or any(key is None for key in letters):
        d.log(f"the on-screen keyboard does not tell where its keys are, so they were not tapped. It tells: {sorted(keys)[:40]}")
        d.go_home()
        return
    for key in letters:
        d.tap(key)
        time.sleep(0.4)
    try:
        d.wait_panel(lambda p: p.typed.lower() == "was", "the letters from the on-screen keyboard", timeout=10)
    except Failed:
        d.log(f"taps on the on-screen keyboard did not type 'was' but {d.panel().typed!r}; its keys were not tried further")
        d.shot("claude-soft-keyboard-odd")
        d.go_home()
        return
    d.tap(delete)
    d.wait_panel(lambda p: p.typed.lower() == "wa", "the on-screen delete key to take a letter away")
    fake.expect(fake_claude.text("Third answer."))
    d.tap(d.panel().send)
    d.wait_panel(lambda p: not p.busy and "Third answer." in p.conversation, "the answer to the request typed on the screen")
    # The case from the phone: letters work after sending, the delete key does not.
    for _ in range(4):
        keys = d.keyboard_keys()
        delete = keys.get("delete") or keys.get("backspace")
        letters = [keys.get(letter) for letter in "as"]
        if delete is not None and all(key is not None for key in letters):
            break
        time.sleep(1.5)
    else:
        d.shot("claude-soft-keyboard-gone")
        raise Failed("the on-screen keyboard went away after a request was sent")
    for key in letters:
        d.tap(key)
        time.sleep(0.4)
    d.wait_panel(lambda p: p.typed.lower() == "as", "letters from the on-screen keyboard after sending")
    d.tap(delete)
    d.wait_panel(lambda p: p.typed.lower() == "a", "the on-screen delete key after sending, without a tap on the field")
    d.tap(delete)
    d.wait_panel(lambda p: p.typed == "", "the on-screen delete key to empty the field")
    d.shot("claude-soft-keyboard")
    d.log("the on-screen keyboard's own keys were tapped, delete included")
    claude.check()
    d.go_home()


def step_claude_wallpaper(d, claude):
    """A wallpaper from the photos: Android's question, the search by date, the sheet of previews, the wallpaper."""
    fake = claude.need()
    photos = [("smoke_red.png", (200, 40, 40), "2026-06-10"), ("smoke_green.png", (40, 170, 60), "2026-06-11"),
              ("smoke_blue.png", (40, 60, 200), "2026-06-12")]
    green = photos[1][1]
    for name, colour, day in photos:
        path = os.path.join(d.out_dir, name)
        write_png(path, 720, 1280, colour)
        # A picture file carries no date taken, like one saved from a chat. Its file date is all there is.
        stamp = calendar.timegm(time.strptime(day + " 12:00", "%Y-%m-%d %H:%M"))
        os.utime(path, (stamp, stamp))
        d.adb("push", path, f"/sdcard/Pictures/{name}")
        # adb is meant to keep the file date. Set it once more on the device, then have Android read the file again.
        d.sh(f"touch -t {day.replace('-', '')}1200 /sdcard/Pictures/{name}")
        d.sh(f"content call --uri content://media --method scan_file --arg /sdcard/Pictures/{name}")
        d.sh(f"am broadcast -a android.intent.action.MEDIA_SCANNER_SCAN_FILE -d file:///sdcard/Pictures/{name}")

    def indexed():
        out = d.sh("content query --uri content://media/external/images/media --projection _display_name")
        return all(name in out for name, _, _ in photos)

    try:
        d.wait_until(indexed, "Android to list the test photos", timeout=40)
    except Failed:
        raise Skipped("this emulator did not take the test photos into its gallery")
    listed = d.sh("content query --uri content://media/external/images/media "
                  "--projection _display_name:datetaken:date_modified:bucket_display_name")
    d.log("photos as Android lists them: " + listed.strip()[:600])
    days = {}
    for name, _, _ in photos:
        row = next((line for line in listed.splitlines() if name in line), "")
        modified = re.search(r"date_modified=(\d+)", row)
        days[name] = time.strftime("%Y-%m-%d", time.gmtime(int(modified.group(1)))) if modified else "?"
    if any(days[name] != day for name, _, day in photos):
        raise Skipped(f"this emulator does not keep the file dates of pictures pushed to it: {days}")

    def look_for_it(request):
        return fake_claude.tool("find_wallpaper", {
            "description": "the green one", "from_date": "2026-06-11", "to_date": "2026-06-11", "target": "home"})

    def without_access(request):
        result = str(request.tool_results[0][1])
        if "no access" not in result:
            raise AssertionError(f"without access to the photos the launcher told Claude: {result}")
        return fake_claude.text("I need access to your photos first.")

    def with_access(request):
        if request.user_request.lower() != words:
            raise AssertionError(f"after the grant the launcher asked {request.user_request!r} instead of repeating the request")
        return look_for_it(request)

    def found(request):
        result = str(request.tool_results[0][1])
        if "Found a photo from 2026-06-11" not in result:
            raise AssertionError(f"the search told Claude: {result}")
        return fake_claude.text("Here is the green one.")

    def choose(request):
        if "These are 1 photos" not in request.last_text:
            raise AssertionError(f"the search by date sent this sheet: {request.last_text[:90]}")
        return 1

    words = "use the green photo as wallpaper"
    fake.on_photo = choose
    fake.expect(look_for_it, without_access)
    d.open_panel(new_chat=True)
    d.ask(words)
    panel = d.wait_panel(lambda p: p.apply is not None and not p.busy, "the proposal to ask for access to the photos")
    claude.check()
    if not any("access to your photos" in line for line in panel.preview):
        raise Failed(f"the preview shows {panel.preview}")
    if fake.of_kind("photo"):
        raise Failed("a sheet of photos was sent before access was granted")

    fake.expect(with_access, found)
    d.tap(panel.apply)
    allow = d.wait_node(
        lambda n: n.rid.endswith("permission_allow_all_button") or n.rid.endswith("permission_allow_button")
        or (n.cls.endswith("Button") and n.text.lower() in ("allow all", "allow")),
        "Android's question about access to the photos")
    d.shot("photo-permission")
    d.tap(allow)
    panel = d.wait_panel(lambda p: p.apply is not None and not p.busy and "Here is the green one." in p.conversation,
                         "the proposal with the photo, without asking a second time", timeout=60)
    d.shot("claude-wallpaper-proposal")
    claude.check()
    if "Looking for the photo now" not in panel.conversation:
        raise Failed("the panel does not say that the search started after the grant")
    if not any("wallpaper" in line.lower() and "2026-06-11" in line for line in panel.preview):
        raise Failed(f"the preview shows {panel.preview}")
    sheets = fake.of_kind("photo")
    if len(sheets) != 1 or sheets[0].model != fake_claude.FAST:
        raise Failed(f"{len(sheets)} sheets of photos were sent")

    applied_at = d.clock()
    d.tap(panel.apply)
    # A new wallpaper changes the system colours, and Android then builds every open screen anew.
    # The panel has to come back as it was, with the whole chat.
    # The wallpaper is set in the background, and the note says so instead of a plain "Done.".
    later = "The new wallpaper appears in a moment"
    d.wait_panel(lambda p: later in p.conversation, "the note that the wallpaper appears in a moment")
    time.sleep(8)
    panel = d.wait_panel(lambda p: later in p.conversation, "the panel with the chat a while after the new wallpaper")
    rebuilds = d.rebuilds_since(applied_at)
    d.log(f"Android rebuilt the home screen {rebuilds} time(s) after the new wallpaper")
    for said in (words, "Looking for the photo now", "Here is the green one.", later):
        if said.lower() not in panel.conversation.lower():
            raise Failed(f"after the new wallpaper the chat no longer shows '{said}': {panel.conversation[-300:]}")
    if panel.apply is not None or panel.busy:
        raise Failed("after the new wallpaper the panel shows a proposal or is busy again")
    home = d.go_home()
    cells = free_cells(home)
    if d.pixels() is None or not cells:
        d.log("the screen cannot be read as a picture here, so the wallpaper's colour was not checked")
        return

    def green_behind_the_icons():
        screen = d.pixels()
        return screen is not None and any(close_to(pixel(screen, x, y), green) for x, y in cells)

    try:
        d.wait_until(green_behind_the_icons, "the green photo as the wallpaper", timeout=40)
    except Failed:
        screen = d.pixels()
        seen = [pixel(screen, x, y) for x, y in cells[:6]] if screen else []
        raise Failed(f"the wallpaper is not the green photo. Colours at free places: {seen}, wanted about {green}")
    d.shot("claude-wallpaper")


def pick_photo(d, wanted=None):
    """Taps a photo in Android's photo picker, and its button to confirm where there is one.

    With `wanted`, the photo whose description holds one of those words: a date in the forms the
    pickers use, as they describe each photo by the day it was taken. Without a match after a
    while, the first photo of the grid, and the log shows what the picker held.
    """
    nodes = []
    deadline = time.time() + 40
    cells = []
    chosen = None
    first_seen = None
    while time.time() < deadline:
        nodes = d.dump()
        d.dismiss_not_responding(nodes)
        cells = photo_cells(nodes, d.width)
        if cells and wanted is None:
            break
        if cells:
            chosen = next((c for c in cells if any(w.lower() in described(c, nodes).lower() for w in wanted)), None)
            if chosen is not None:
                break
            # The picker may still be taking in the newest picture. It gets a while to show it.
            first_seen = first_seen or time.time()
            if time.time() - first_seen > 15:
                break
        time.sleep(0.7)
    if not cells:
        d.shot("photo-picker-unknown")
        picker = sorted({n.pkg for n in nodes if in_picker(n)})
        raise Failed(f"found no photo in Android's photo picker (packages {picker}). On screen: {d.texts(nodes)}")
    seen = "; ".join(f"'{(c.desc or c.text)[:60]}' at {c.box}" for c in cells[:8])
    d.log(f"the photo picker shows {len(cells)} photos: {seen}")
    if chosen is None:
        if wanted is not None:
            d.log(f"no photo is described with {' or '.join(wanted)}, so the first one is taken")
            top = min(c.box[1] for c in cells)
            near = [n for n in nodes if in_picker(n) and n.box[3] > top - 200][:30]
            d.log("the picker around its photos: " + "; ".join(
                f"{n.cls.rsplit('.', 1)[-1]} '{(n.desc or n.text)[:40]}' {n.box}{' clickable' if n.clickable else ''}" for n in near))
        chosen = cells[0]
    d.shot("photo-picker")
    d.tap(chosen)
    # A picker that waits for a confirmation shows a button for it.
    time.sleep(1.5)
    nodes = d.dump()
    confirm = next((n for n in nodes if in_picker(n) and n.text.lower() in ("add", "done", "select", "hinzufügen", "fertig")
                    and (n.clickable or n.cls.endswith("Button"))), None)
    if confirm is not None:
        d.log(f"the photo picker wants a confirmation: '{confirm.text}'")
        d.tap(confirm)


# The day of the test picture, and how the pickers name it in their descriptions of the photos.
PICTURE_DAY = "2026-06-20"
PICTURE_LABELS = ("Jun 20, 2026", "20 Jun 2026")


def step_claude_picture(d, claude):
    """A picture from Android's photo picker goes with the message. Claude gets it shrunk to the size
    it reads, with its ref; it becomes the wallpaper on Apply and goes along with the next request."""
    fake = claude.need()
    orange = (235, 120, 20)
    name = "smoke_orange.png"
    path = os.path.join(d.out_dir, name)
    # Larger than Claude reads, so the launcher has to scale it down: 2000 x 3000 pixels.
    write_png(path, 2000, 3000, orange)
    # A fixed day after the three photos of the wallpaper step, so it is the newest of them, and
    # a day the step can look for in the picker's descriptions of its photos.
    stamp = calendar.timegm(time.strptime(PICTURE_DAY + " 12:00", "%Y-%m-%d %H:%M"))
    os.utime(path, (stamp, stamp))
    d.adb("push", path, f"/sdcard/Pictures/{name}")
    d.sh(f"touch -t {PICTURE_DAY.replace('-', '')}1200 /sdcard/Pictures/{name}")
    d.log(f"the emulator's clock: {d.sh('date').strip()}")
    d.sh(f"content call --uri content://media --method scan_file --arg /sdcard/Pictures/{name}")
    d.sh(f"am broadcast -a android.intent.action.MEDIA_SCANNER_SCAN_FILE -d file:///sdcard/Pictures/{name}")
    try:
        d.wait_until(lambda: name in d.sh("content query --uri content://media/external/images/media --projection _display_name"),
                     "Android to list the test picture", timeout=40)
    except Failed:
        raise Skipped("this emulator did not take the test picture into its gallery")

    words = "make this my wallpaper"
    sizes = []

    def looks(request):
        pictures = request.pictures
        if [label for label, _ in pictures] != ["Picture P1:"]:
            raise AssertionError(f"the request holds these pictures: {[label for label, _ in pictures]}")
        size = fake_claude.jpeg_size(pictures[0][1])
        sizes.append(size)
        if size is None:
            raise AssertionError("the picture is not a JPEG")
        width, height = size
        # 2000 x 3000 scaled to at most 1.15 megapixels: about 875 x 1313. Not the 720 x 1280 test photos.
        if max(size) > 1568 or width * height > 1_150_000 or abs(width / height - 2 / 3) > 0.02 or height < 1200:
            raise AssertionError(f"the picture arrived at {width} x {height}")
        if "The user attached picture P1 to this request." not in request.first_text:
            raise AssertionError(f"the text does not name the picture: {request.first_text[-300:]}")
        if request.user_request != words:
            raise AssertionError(f"the request reads {request.user_request!r}")
        return fake_claude.tool("use_picture_as_wallpaper", {"picture": "P1", "target": "home"})

    def queued(request):
        result = str(request.tool_results[0][1])
        if "Queued" not in result:
            raise AssertionError(f"the launcher told Claude: {result}")
        return fake_claude.text("It is orange. Apply makes it your wallpaper.")

    fake.expect(looks, queued)
    panel = d.open_panel(new_chat=True)
    if panel.attach is None:
        raise Failed("the panel has no button to attach a picture")
    d.tap(panel.attach)
    pick_photo(d, PICTURE_LABELS)
    panel = d.wait_panel(lambda p: len(p.pictures) == 1, "the chosen picture in the panel", timeout=40)
    d.shot("claude-picture-attached")
    d.ask(words)
    panel = d.wait_panel(lambda p: p.apply is not None and not p.busy, "the proposal for the picture", timeout=60)
    claude.check()
    d.log(f"the picture reached Claude at {sizes[0][0]} x {sizes[0][1]} pixels")
    if "[Picture P1]" not in panel.conversation:
        raise Failed(f"the chat does not show that a picture went with the request: {panel.conversation[-200:]}")
    if panel.pictures:
        raise Failed("the picture is still waiting in the panel after it was sent")
    if not any("your picture P1" in line for line in panel.preview):
        raise Failed(f"the preview shows {panel.preview}")
    d.shot("claude-picture-proposal")
    d.tap(panel.apply)
    d.wait_panel(lambda p: "The new wallpaper appears in a moment" in p.conversation, "the note that the wallpaper follows")

    home = d.go_home()
    cells = free_cells(home)
    if d.pixels() is None or not cells:
        d.log("the screen cannot be read as a picture here, so the wallpaper's colour was not checked")
    else:
        def orange_behind_the_icons():
            screen = d.pixels()
            return screen is not None and any(close_to(pixel(screen, x, y), orange) for x, y in cells)

        try:
            d.wait_until(orange_behind_the_icons, "the attached picture as the wallpaper", timeout=40)
        except Failed:
            screen = d.pixels()
            seen = [pixel(screen, x, y) for x, y in cells[:6]] if screen else []
            raise Failed(f"the wallpaper is not the attached picture. Colours at free places: {seen}, wanted about {orange}")
        d.shot("claude-picture-wallpaper")

    # The next request: the picture goes along again, and one chosen and taken off again does not.
    def follow_up(request):
        labels = [label for label, _ in request.pictures]
        if labels != ["Picture P1:"]:
            raise AssertionError(f"the follow-up holds these pictures: {labels}")
        text = request.first_text
        if "Shown above again from earlier in this chat: P1." not in text or "The user attached" in text:
            raise AssertionError(f"the follow-up describes its pictures so: {text[-300:]}")
        if f"User: {words} [attached P1]" not in text:
            raise AssertionError("the earlier request is not in the chat with its picture")
        return fake_claude.text("It was orange.")

    fake.expect(follow_up)
    panel = d.open_panel()
    if "[Picture P1]" not in panel.conversation:
        raise Failed("the chat with the picture is gone after a trip to the home screen")
    d.tap(panel.attach)
    pick_photo(d, PICTURE_LABELS)
    panel = d.wait_panel(lambda p: len(p.pictures) == 1, "the picture chosen a second time", timeout=40)
    d.tap(panel.pictures[0])
    d.wait_panel(lambda p: not p.pictures, "the panel without the picture after a tap on it")
    d.ask("what colour was it")
    d.wait_panel(lambda p: "It was orange." in p.conversation and not p.busy, "the answer to the follow-up", timeout=60)
    claude.check()
    if fake.chats and len(fake.chats[-1].pictures) != 1:
        raise Failed("the picture taken off again went to Claude anyway")


def step_claude_rebuild(d, claude):
    """Android builds the home screen anew while the panel is open, as it does when the dark theme
    or the system colours change. The chat, words not sent yet, a running request, a proposal and
    the Undo button have to be there afterwards."""
    fake = claude.need()
    home = d.go_home()
    before = arrangement(home)
    on_home = home.names()
    original = d.night_mode()
    light, dark = ("no", "yes")
    if original not in (light, dark):
        d.sh(f"cmd uimode night {light}")
        time.sleep(6)
    base = dark if original == dark else light
    other = light if base == dark else dark
    process = d.sh(f"pidof {APP_ID}").strip()
    try:
        # A chat and a few words that were typed and not sent.
        first_words = "remember the word lighthouse"
        fake.expect(fake_claude.text("Noted."))
        d.open_panel(new_chat=True)
        d.ask(first_words)
        d.wait_panel(lambda p: not p.busy and "Noted." in p.conversation, "the first answer")
        d.type_text("half")
        d.wait_panel(lambda p: p.typed.lower() == "half", "words typed and not sent")
        d.rebuild_home(other)
        panel = d.wait_panel(lambda p: "Noted." in p.conversation,
                             "the panel open again with the chat after the home screen was rebuilt", timeout=40)
        d.shot("claude-after-rebuild")
        if first_words not in panel.conversation.lower():
            raise Failed(f"after the rebuild the chat lacks the request: {panel.conversation[-300:]}")
        if panel.typed.lower() != "half":
            raise Failed(f"after the rebuild the input field holds {panel.typed!r} instead of the words typed before")
        if panel.busy or panel.apply is not None:
            raise Failed("after the rebuild the panel is busy or shows a proposal nobody asked for")
        # The field takes keys right away, without a tap on it.
        for _ in range(4):
            d.sh("input keyevent KEYCODE_DEL")
        d.wait_panel(lambda p: p.typed == "", "the delete key to empty the field after the rebuild, without a tap on it")

        # A request that is still running when the home screen is rebuilt.
        fake.expect(fake_claude.text("Lighthouse.", delay=25.0))
        d.type_text("which word")
        d.sh("input keyevent KEYCODE_ENTER")
        d.wait_panel(lambda p: p.busy and p.typed == "", "the second request on its way")
        d.rebuild_home(base)
        panel = d.wait_panel(lambda p: True, "the panel open again after the second rebuild", timeout=40)
        if not panel.busy:
            d.log("the answer came before the home screen was rebuilt, so a request running through a rebuild was not tried")
        panel = d.wait_panel(lambda p: not p.busy and "Lighthouse." in p.conversation,
                             "the answer to the request that ran through the rebuild", timeout=90)
        said = panel.conversation.lower()
        places = [said.find(part) for part in (first_words, "noted.", "which word", "lighthouse.")]
        if -1 in places or places != sorted(places):
            raise Failed(f"after the second rebuild the chat is out of order or incomplete: {panel.conversation[-400:]}")
        if panel.conversation.count("Lighthouse.") != 1:
            raise Failed(f"the answer shows {panel.conversation.count('Lighthouse.')} times")
        if first_words not in fake.chats[-1].first_text.lower():
            raise Failed("the request sent after the rebuild does not know the chat before it")
        claude.check()

        # A proposal nobody decided about yet, then Apply on the new screen.
        picked = {}
        fake.expect(*one_more_app(on_home, picked))
        d.ask("put one more app on the first page")
        panel = d.wait_panel(lambda p: p.apply is not None and not p.busy, "Claude's proposal with the Apply button")
        preview = panel.preview
        d.rebuild_home(other)
        panel = d.wait_panel(lambda p: p.apply is not None, "the proposal with its Apply button after the rebuild", timeout=40)
        d.shot("claude-proposal-after-rebuild")
        if panel.preview != preview:
            raise Failed(f"after the rebuild the preview shows {panel.preview} instead of {preview}")
        behind = Home(d.dump())
        if behind.valid and behind.page_icon(picked["name"]) is not None:
            raise Failed("the rebuild carried the proposal out before Apply was tapped")
        d.tap(panel.apply)
        d.wait_panel(lambda p: p.undo is not None and "Done." in p.conversation and p.apply is None,
                     "the note 'Done.' with the Undo button")
        d.wait_home(lambda h: h.page_icon(picked["name"]), f"{picked['name']} on the first page after Apply")

        # The Undo button is still there after one more rebuild, and takes the change back.
        d.rebuild_home(base)
        panel = d.wait_panel(lambda p: p.undo is not None, "the Undo button after the rebuild", timeout=40)
        d.tap(panel.undo)
        d.wait_panel(lambda p: p.undo is None and "Taken back." in p.conversation, "the note 'Taken back.'")
        after = arrangement(d.go_home())
        if after != before:
            raise Failed(f"Undo after a rebuild did not bring the arrangement back: {after} instead of {before}")
        claude.check()
        now = d.sh(f"pidof {APP_ID}").strip()
        if now != process:
            raise Failed(f"the launcher's process was started anew (process {process} before, {now} after), "
                         "so the chat was kept by luck or not at all")
        crashes = d.own_crashes()
        if crashes:
            raise Failed("the launcher crashed while its home screen was rebuilt:\n" + crashes[0])
    finally:
        if d.night_mode() != original:
            d.sh(f"cmd uimode night {original}")
            time.sleep(6)


def step_claude_focus(d, claude):
    """A focus time made by chat hides its app and gives it back, and a muddled setting changes nothing."""
    fake = claude.need()
    home = d.go_home()
    before = arrangement(home)
    on_page = [n.desc for n in home.page_icons()]
    picked = {}

    def muddled(request):
        # Values of the wrong kind, and an explicit null where a text could be.
        return fake_claude.tool("change_launcher_settings",
                                {"show_app_names": "maybe", "columns": "five", "icon_color": None, "icon_pack": None})

    def told_so(request):
        results = request.tool_results
        if len(results) != 1 or "No setting" not in str(results[0][1]):
            raise AssertionError(f"the launcher answered a change of nothing with {results}")
        return fake_claude.text("There is nothing to change.")

    fake.expect(muddled, told_so)
    d.open_panel(new_chat=True)
    d.ask("change something")
    panel = d.wait_panel(lambda p: not p.busy and "There is nothing to change." in p.conversation,
                         "the answer to a change of nothing")
    claude.check()
    if panel.apply is not None or panel.preview:
        raise Failed(f"a change of nothing got a preview: {panel.preview}")

    # A focus time that runs now, whatever the emulator's clock says, also across midnight.
    hour = int(d.sh("date +%H").strip() or 12)
    start, end = f"{(hour - 2) % 24:02d}:00", f"{(hour + 3) % 24:02d}:00"

    def make_focus(request):
        section = request.first_text.split("Home screen:")[1].split("Dock:")[0]
        found = re.findall(r'^  i\d+ app "([^"]+)" \((a\d+)\) at ', section, re.M)
        names = [name for name, _ in found]
        for name, ref in found:
            if name in on_page and names.count(name) == 1 and on_page.count(name) == 1:
                picked["name"], picked["ref"] = name, ref
                # One ref that does not exist and days that are no days come along.
                return fake_claude.tool("set_focus_time", {
                    "name": "Quiet", "start": start, "end": end, "apps": [ref, "a99999"],
                    "days": [1, 2, 3, 4, 5, 6, 7, 7, 0, "x"], "replaces": None})
        raise AssertionError(f"the state lists none of the apps on the first page: {on_page}")

    fake.expect(make_focus, fake_claude.text("I would hide it for a while."))
    d.ask("hide one app for a few hours")
    panel = d.wait_panel(lambda p: p.apply is not None and not p.busy, "the proposal of a focus time")
    d.shot("claude-focus-proposal")
    claude.check()
    wanted = f"Focus time Quiet, {start}-{end}, hides 1 app"
    if panel.preview != [wanted]:
        raise Failed(f"the preview shows {panel.preview} instead of '{wanted}'")
    behind = Home(d.dump())
    if behind.valid and behind.page_icon(picked["name"]) is None:
        raise Failed("the focus time hid its app before Apply was tapped")
    d.tap(panel.apply)
    d.wait_panel(lambda p: "Done." in p.conversation and p.apply is None, "the note 'Done.'")
    d.wait_home(lambda h: h if h.page_icon(picked["name"]) is None else None,
                f"the first page without {picked['name']} while its focus time runs")
    d.shot("claude-focus-running")
    home = d.open_drawer()
    if not home.drawer_icons():
        raise Failed("the app list is empty while a focus time runs")
    search = next(n for n in home.drawer.walk() if n.cls == "android.widget.EditText")
    d.tap(search)
    time.sleep(1.5)
    d.type_text(picked["name"])

    def searched(h):
        field = next((n for n in h.drawer.walk() if n.cls == "android.widget.EditText"), None) if h.drawer else None
        return h if field is not None and field.text.lower() == picked["name"].lower() else None

    listed = [n.desc for n in d.wait_home(searched, f"'{picked['name']}' in the search field of the app list").drawer_icons()]
    if picked["name"] in listed:
        raise Failed(f"{picked['name']} is in the app list while its focus time hides it")

    def delete_focus(request):
        state = request.first_text
        entry = re.search(r'^  (f\d+) "Quiet" ' + re.escape(f"{start}-{end}") + r" days \[1, 2, 3, 4, 5, 6, 7\] on, apps: (\S+)$",
                          state, re.M)
        if entry is None:
            raise AssertionError("the state does not list the focus time 'Quiet' with its time, days and app: "
                                 + state.split("Focus times:")[1][:300])
        if "," in entry.group(2):
            raise AssertionError(f"the focus time holds more than the one app: {entry.group(2)}")
        if "applied the proposal" not in state:
            raise AssertionError("the next request does not say that the focus time was applied")
        return fake_claude.tool("delete_focus_time", {"focus": entry.group(1)})

    fake.expect(delete_focus, fake_claude.text("I would end it."))
    d.open_panel()
    d.ask("end it again")
    panel = d.wait_panel(lambda p: p.apply is not None and not p.busy, "the proposal to delete the focus time")
    claude.check()
    if panel.preview != ["Delete the focus time Quiet"]:
        raise Failed(f"the preview shows {panel.preview}")
    d.tap(panel.apply)
    d.wait_panel(lambda p: p.conversation.count("Done.") >= 2 and p.apply is None, "the second note 'Done.'")
    d.wait_home(lambda h: h.page_icon(picked["name"]), f"{picked['name']} back on the first page")
    after = arrangement(d.go_home())
    if after != before:
        raise Failed(f"the home screen after the focus time differs: {after} instead of {before}")

    def nothing_left(request):
        if "Focus times:\n  none" not in request.first_text:
            raise AssertionError("the deleted focus time is still in the state")
        return fake_claude.text("No focus times.")

    fake.expect(nothing_left)
    d.open_panel()
    d.ask("which focus times are there")
    d.wait_panel(lambda p: not p.busy and "No focus times." in p.conversation, "the answer about focus times")
    claude.check()


def step_claude_focus_folder(d, claude):
    """A focus time reaches into a folder, hides the folder once all of it is hidden, and Undo brings it all back."""
    fake = claude.need()
    home = d.go_home()
    before = arrangement(home)
    on_home = home.names()
    room = bool(free_cells(home))
    title = "Pair"
    pair = []
    hour = int(d.sh("date +%H").strip() or 12)
    start, end = f"{(hour - 2) % 24:02d}:00", f"{(hour + 3) % 24:02d}:00"

    def queued(count, words):
        def answer(request):
            results = request.tool_results
            if len(results) != count or any("Queued" not in str(r[1]) or r[2] for r in results):
                raise AssertionError(f"the launcher answered {count} tool calls with {results}")
            return fake_claude.text(words)
        return answer

    def proposal(words, preview, done):
        """Asks, compares the preview, applies, and waits for the note that it is done."""
        d.ask(words)
        panel = d.wait_panel(lambda p: p.apply is not None and not p.busy, f"the proposal for '{words}'")
        claude.check()
        if panel.preview != preview:
            raise Failed(f"the preview for '{words}' shows {panel.preview} instead of {preview}")
        d.tap(panel.apply)
        d.wait_panel(lambda p: p.conversation.count("Done.") >= done and p.apply is None, f"the note 'Done.' number {done}")

    def in_folder(what):
        """Opens the folder from the page and says which apps it shows."""
        now = d.go_home()
        icon = now.page_icon(title)
        if icon is None:
            raise Failed(f"the folder {title} is not on the first page {what}. On the page: {sorted(now.names())}")
        d.tap(icon)
        d.wait_home(lambda h: h if h.folder_icons() else None, f"the open folder {what}")
        time.sleep(1.0)
        return sorted(n.desc for n in Home(d.dump()).folder_icons())

    # Two apps that are nowhere on the home screen go into a new folder.
    def make_folder(request):
        free = unplaced_apps(request.first_text, on_home)
        if len(free) < 2:
            raise AssertionError(f"the state lists fewer than two apps that are not on the home screen: {free}")
        pair[:] = free[:2]
        return fake_claude.tool("arrange_home", {
            "summary": "two apps into a folder", "pages": [[{"folder": title, "apps": [ref for ref, _ in pair]}]]})

    fake.expect(make_folder, queued(1, "I would put them into a folder."))
    d.open_panel(new_chat=True)
    proposal("put two apps into a folder", ["Rearrange the home screen: two apps into a folder"], 1)
    d.wait_home(lambda h: h.page_icon(title), f"the folder {title} on the first page")
    first, second = pair[0][1], pair[1][1]
    moved = moved_by(before, arrangement(d.go_home()), title)
    if room and moved:
        raise Failed(f"the page had a free cell, and still the new folder moved what was there: {moved}")
    shown = in_folder("after it was made")
    if shown != sorted([first, second]):
        raise Failed(f"the folder shows {shown} instead of {first} and {second}")
    d.shot("claude-folder-made")

    # A focus time for one of the two: the folder stays and shows the other.
    def hide_first(request):
        inside = folder_children(request.first_text, title)
        if inside is None or [name for _, name in inside] != [first, second]:
            raise AssertionError(f"the state lists the folder with {inside} instead of {first} and {second}")
        ref = next((ref for ref, name in installed_apps(request.first_text) if name == first), None)
        if ref is None:
            raise AssertionError(f"{first} is no longer among the installed apps of the state")
        return fake_claude.tool("set_focus_time", {"name": "First", "start": start, "end": end, "apps": [ref]})

    fake.expect(hide_first, queued(1, "I would hide the first one."))
    d.open_panel()
    proposal("hide the first of them for a few hours", [f"Focus time First, {start}-{end}, hides 1 app"], 2)
    shown = in_folder(f"while a focus time hides {first}")
    if shown != [second]:
        raise Failed(f"the folder shows {shown} while a focus time hides {first}; it should show {second} alone")
    d.shot("claude-folder-half-hidden")

    # A second focus time for the other one, named by its place in the folder: the folder goes too.
    def hide_second(request):
        inside = folder_children(request.first_text, title)
        if inside is None or [name for _, name in inside] != [first, second]:
            raise AssertionError(f"with one app hidden the state lists the folder with {inside}")
        if not re.search(r'^  f\d+ "First" ' + re.escape(f"{start}-{end}") + r" days \[1, 2, 3, 4, 5, 6, 7\] on, apps: \S+$",
                         current_state(request.first_text), re.M):
            raise AssertionError("the state does not list the focus time 'First'")
        return fake_claude.tool("set_focus_time", {"name": "Second", "start": start, "end": end, "apps": [inside[1][0]]})

    fake.expect(hide_second, queued(1, "I would hide the other one too."))
    d.open_panel()
    proposal("hide the other one too", [f"Focus time Second, {start}-{end}, hides 1 app"], 3)
    d.wait_home(lambda h: h if h.page_icon(title) is None else None,
                f"the first page without the folder {title} while focus times hide all of it")
    hidden = arrangement(d.go_home())
    d.shot("claude-folder-hidden")
    if hidden != before:
        raise Failed(f"with the folder hidden the home screen differs from before it was made: {hidden} instead of {before}")

    # Taking back the last change ends the second focus time alone.
    fake.expect(fake_claude.tool("undo_last_change"), queued(1, "I would take that back."))
    d.open_panel()
    proposal("take that back", ["Take back the last change"], 4)
    shown = in_folder("after the second focus time was taken back")
    if shown != [second]:
        raise Failed(f"after one step back the folder shows {shown} instead of {second} alone")

    # Two steps back in one go: the first focus time and the folder.
    def twice(request):
        state = current_state(request.first_text)
        if '"Second"' in state.split("Focus times:")[1] or '"First"' not in state.split("Focus times:")[1]:
            raise AssertionError("after one step back the state does not list exactly the focus time 'First': "
                                 + state.split("Focus times:")[1][:300])
        return fake_claude.tools([("undo_last_change", {}), ("undo_last_change", {})])

    fake.expect(twice, queued(2, "I would take the rest back."))
    d.open_panel()
    proposal("take the rest back too", ["Take back the last change", "Take back the last change"], 5)
    d.wait_home(lambda h: h if h.page_icon(title) is None else None, f"the first page without the folder {title}")
    after = arrangement(d.go_home())
    if after != before:
        raise Failed(f"taking everything back left the home screen different: {after} instead of {before}")

    def all_gone(request):
        state = current_state(request.first_text)
        times = state.split("Focus times:")[1]
        if '"First"' in times or '"Second"' in times:
            raise AssertionError("a focus time is left after everything was taken back: " + times[:300])
        if folder_children(state, title) is not None:
            raise AssertionError(f"the folder {title} is still in the state")
        left = [name for name in (first, second) if name not in [n for _, n in unplaced_apps(state, on_home)]]
        if left:
            raise AssertionError(f"still on the home screen after everything was taken back: {left}")
        return fake_claude.text("Nothing is left of it.")

    fake.expect(all_gone)
    d.open_panel()
    d.ask("what is left of it")
    d.wait_panel(lambda p: not p.busy and "Nothing is left of it." in p.conversation, "the answer about what is left")
    claude.check()


def step_notifications(d, claude):
    """The cleanup: what it counts, what teaches the filter, a rule made by chat, and asking Claude."""
    fake = claude.need()
    d.sh(f"cmd notification allow_listener {CLEANUP_SERVICE}")
    d.wait_until(d.listener_bound, "Android to connect the cleanup to the notifications", timeout=40)
    d.open_settings()
    d.setting_switch("Clean up notifications", True)
    seen, swiped, opened, learned = d.cleanup_counts()
    d.shot("settings-cleanup-running")
    d.log(f"cleanup at the start: {seen} seen, {swiped} swiped away, {opened} opened, learned from {learned}")

    # One notification swiped away counts and teaches.
    d.post_notification("smoke_digest", "Weekly digest", "Ten new stories for you")
    d.wait_until(lambda: "|smoke_digest|" in d.active_notifications(), "the test notification to show")
    d.swipe_notification_away("smoke_digest", "Weekly digest")
    now = d.cleanup_counts()
    d.log(f"after one swipe: {now}")
    if now[0] < seen + 1:
        raise Failed(f"the cleanup did not see the notification: {now[0]} seen, before {seen}")
    if now[1] != swiped + 1:
        raise Failed(f"a notification swiped away was not counted: {now[1]} swiped away, before {swiped}")
    if now[3] != learned + 1:
        raise Failed(f"the filter did not learn from a notification swiped away: learned from {now[3]}, before {learned}")
    d.shot("settings-cleanup-counted")

    # A login code swiped away counts as swiped but teaches nothing.
    d.post_notification("smoke_code", "Your login code", "Use 482913 to sign in")
    d.wait_until(lambda: "|smoke_code|" in d.active_notifications(), "the notification with a code to show")
    d.swipe_notification_away("smoke_code", "Your login code")
    after_code = d.cleanup_counts()
    if after_code[1] != swiped + 2 or after_code[3] != learned + 1:
        raise Failed(f"after swiping a login code away the settings say {after_code}")

    # A rule made by chat removes what it names, and never a login code.
    fake.expect(
        fake_claude.tool("add_notification_rule", {"action": "remove", "text_contains": "flash sale", "note": "flash sales"}),
        fake_claude.text("I would remove flash sales from now on."))
    d.open_panel(new_chat=True)
    d.ask("remove flash sale notifications")
    panel = d.wait_panel(lambda p: p.apply is not None and not p.busy, "the proposal for a notification rule")
    if not any("flash sales" in line for line in panel.preview):
        raise Failed(f"the preview shows {panel.preview}")
    d.tap(panel.apply)
    d.wait_panel(lambda p: "Done." in p.conversation, "the note 'Done.' after the rule")
    claude.check()
    d.go_home()
    d.post_notification("smoke_sale", "Flash sale", "Up to 70 percent off today")
    d.wait_until(lambda: "|smoke_sale|" not in d.active_notifications(), "the rule to remove the flash sale", timeout=20)
    d.post_notification("smoke_sale_code", "Flash sale login", "Your code is 482913")
    d.post_notification("smoke_bus", "Bus delay", "Line 7 is ten minutes late")
    time.sleep(6)
    showing = d.active_notifications()
    if "|smoke_sale_code|" not in showing:
        raise Failed("a notification with a login code was removed by a rule")
    if "|smoke_bus|" not in showing:
        raise Failed("a notification no rule names was removed")
    if fake.of_kind("notification"):
        raise Failed("notifications were sent to Claude although that is switched off")

    d.open_settings()
    if d.setting_value("Rules") != "1":
        raise Failed(f"the settings count {d.setting_value('Rules')} rules instead of 1")
    claude.rule_made = True
    if d.setting_value("Removed in the last 24 hours") != "1":
        raise Failed(f"the settings count {d.setting_value('Removed in the last 24 hours')} removed notifications instead of 1")
    d.tap(d.settings_find(lambda n: n.text == "Removed in the last 24 hours" and n.pkg == APP_ID, "the row of removed notifications"))
    d.wait_node(lambda n: "Flash sale" in n.text and "Up to 70 percent off today" in n.text, "the removed flash sale in the list")
    d.shot("settings-removed")
    d.sh("input keyevent KEYCODE_BACK")
    time.sleep(1)

    # With Claude asked: an offer goes, a message from a person and a login code are never shown to Claude.
    d.setting_switch("Ask Claude about notifications no rule covers", True)
    fake.on_notification = lambda request: "REMOVE" if "Daily deals" in request.first_text else "KEEP"
    d.go_home()
    d.post_notification("smoke_deals", "Daily deals", "Everything must go")
    d.wait_until(lambda: "|smoke_deals|" not in d.active_notifications(), "Claude's answer to remove the offer", timeout=30)
    d.post_notification("smoke_train", "Train update", "Platform 4 instead of 3")
    d.post_notification("smoke_chat", "Family", "See you at eight",
                        style="-S messaging --conversation Family --message 'Anna:See you at eight'")
    d.post_notification("smoke_code_two", "Verification", "Your code is 771204")
    if not fake.wait_for(lambda f: any("Train update" in r.first_text for r in f.of_kind("notification")), timeout=30):
        raise Failed("the notification no rule covers was not shown to Claude")
    time.sleep(5)
    asked = [r.first_text for r in fake.of_kind("notification")]
    showing = d.active_notifications()
    for tag in ("smoke_train", "smoke_chat", "smoke_code_two"):
        if f"|{tag}|" not in showing:
            raise Failed(f"the notification {tag} was removed")
    if not any("Title: Daily deals" in text and "Text: Everything must go" in text for text in asked):
        raise Failed("Claude was not told the title and the text of the offer")
    if any("See you at eight" in text for text in asked):
        raise Failed("a message from a person was sent to Claude")
    if any("771204" in text or "482913" in text for text in asked):
        raise Failed("a login code was sent to Claude")
    if any(r.model != fake_claude.FAST for r in fake.of_kind("notification")):
        raise Failed("notifications were sorted by the larger model")
    claude.check()
    d.open_settings()
    if d.setting_value("Removed in the last 24 hours") != "2":
        raise Failed(f"the settings count {d.setting_value('Removed in the last 24 hours')} removed notifications instead of 2")
    d.setting_switch("Ask Claude about notifications no rule covers", False)
    d.go_home()


def step_claude_after_update(d, claude):
    """After a restart and an update of the app: the key is still stored, Claude answers, the cleanup runs."""
    fake = claude.need()
    d.open_settings()
    if d.setting_value("API key") != "Stored, encrypted on this phone":
        raise Failed(f"after the update the settings say about the key: {d.setting_value('API key')}")
    if not claude.rule_made:
        raise Failed("the step that makes the notification rule did not pass, so this one cannot run")
    if d.setting_value("Rules") != "1":
        raise Failed("the notification rule did not survive the update")

    def remembers_nothing(request):
        if "Earlier in this chat" in request.first_text:
            raise AssertionError("a conversation survived the restart of the app")
        return fake_claude.text("Still here.")

    fake.expect(remembers_nothing)
    d.open_panel()
    d.ask("are you still there")
    d.wait_panel(lambda p: not p.busy and "Still here." in p.conversation, "an answer from Claude after the update")
    claude.check()
    d.go_home()

    # On a phone the cleanup once counted nothing. After an update Android has to connect it again.
    d.wait_until(d.listener_bound, "Android to connect the cleanup again after the update", timeout=60)
    seen = d.cleanup_counts()[0]
    d.post_notification("smoke_after_update", "After the update", "Is anybody listening")
    d.wait_until(lambda: "|smoke_after_update|" in d.active_notifications(), "the test notification to show")
    time.sleep(2)
    now = d.cleanup_counts()[0]
    if now < seen + 1:
        raise Failed(f"after the update the cleanup sees no notifications: {now} seen, before {seen}")
    d.post_notification("smoke_sale_again", "Flash sale", "The rule still holds")
    d.wait_until(lambda: "|smoke_sale_again|" not in d.active_notifications(),
                 "the rule to remove a flash sale after the update", timeout=20)
    d.go_home()
    # The steps that follow test the safety switch in the state they were written for.
    d.sh(f"cmd notification disallow_listener {CLEANUP_SERVICE}")


def main():
    apk, out_dir = sys.argv[1], sys.argv[2]
    os.makedirs(out_dir, exist_ok=True)
    d = Device(out_dir)

    d.adb("wait-for-device", timeout=300)
    d.api = int(d.sh("getprop ro.build.version.sdk").strip() or 0)
    # Single touch events from the shell exist from Android 10 on.
    d.motion_events = d.api >= 29
    size = re.search(r"(\d+)x(\d+)", d.sh("wm size"))
    if size:
        d.width, d.height = int(size.group(1)), int(size.group(2))
    # An override comes last in the output and is the density in use.
    densities = re.findall(r"density: (\d+)", d.sh("wm density"))
    if densities:
        d.density = int(densities[-1])
    d.log(f"Android API {d.api}, screen {d.width}x{d.height} at {d.density} dpi, testing {APP_ID}")
    d.sh("logcat -G 16M")
    d.sh("input keyevent KEYCODE_WAKEUP")
    d.sh("wm dismiss-keyguard")
    d.sh("input keyevent KEYCODE_HOME")
    d.settle()
    d.shot("stock-home-before")

    kept = []
    claude = ClaudeTest()

    def remember_arrangement():
        kept.append(arrangement(d.go_home()))
        d.log(f"arrangement before the safety steps: {kept[0]}")
        if DEBUG_BUILD:
            layout = d.sh(f"run-as {APP_ID} cat files/layout/layout.json")
            with open(os.path.join(out_dir, "layout.json"), "w") as handle:
                handle.write(layout)

    steps = [
        ("Installing changes nothing", lambda: step_install(d, apk), None),
        ("Switch screen opens and shows off", lambda: step_switch_screen(d), OFF),
        ("Switch on, keep, switch off", lambda: step_on_keep_off(d), OFF),
        ("App list, search, start an app, home button", lambda: step_app_list(d), ON),
        ("Drag and drop: app list, page, folder, dock, remove", lambda: step_drag(d), ON),
        ("Widget: add, menu, change size", lambda: step_widget(d), ON),
        ("Settings: grid size, earlier arrangement", lambda: step_settings(d), ON),
        ("Hide an app and show it again", lambda: step_hide(d), ON),
        ("Claude: API key, the bar on the home screen", lambda: step_claude_setup(d, claude), ON),
        ("Claude: request, proposal, Apply, Undo", lambda: step_claude_request(d, claude), ON),
        ("Claude: more requests after one for the larger model", lambda: step_claude_follow_up(d, claude), ON),
        ("Claude: refusals in plain words, New chat", lambda: step_claude_errors(d, claude), ON),
        ("Claude: typing, deleting, sending while Claude answers", lambda: step_claude_typing(d, claude), ON),
        ("Claude: a wallpaper from the photos", lambda: step_claude_wallpaper(d, claude), ON),
        ("Claude: a picture from the photo picker, seen by Claude and made the wallpaper", lambda: step_claude_picture(d, claude), ON),
        ("Claude: the chat stays when Android rebuilds the home screen", lambda: step_claude_rebuild(d, claude), ON),
        ("Claude: a focus time hides an app, a muddled setting changes nothing", lambda: step_claude_focus(d, claude), ON),
        ("Claude: a focus time reaches into a folder and hides it once it is empty", lambda: step_claude_focus_folder(d, claude), ON),
        ("Notifications: counting, learning, a rule, asking Claude", lambda: step_notifications(d, claude), ON),
        ("Arrangement survives a restart and an update", lambda: step_restart_and_update(d, apk), ON),
        ("Claude and the cleanup after the update", lambda: step_claude_after_update(d, claude), ON),
        ("Double tap switches the display off", lambda: step_lock(d), ON),
        ("Arrangement is on record", remember_arrangement, ON),
        ("One crash: Android asks, the launcher stays on", lambda: step_single_crash(d), ON),
        ("'Switch back' in the question", lambda: step_switch_back_button(d), OFF),
        ("Two crashes switch the launcher off", lambda: step_crash_guard(d), OFF),
        ("Three starts without a frame switch the launcher off", lambda: step_startup_guard(d), OFF),
        ("No answer to the question switches back", lambda: step_unanswered(d), OFF),
        ("Quick Settings tile switches on and off", lambda: step_tile(d), OFF),
        ("Arrangement is unchanged after all of that", lambda: step_arrangement_kept(d, kept), OFF),
    ]

    results = []
    for index, (name, run, needs) in enumerate(steps):
        d.log(f"--- {name} (load average {d.load()})")
        started = d.clock()
        try:
            if needs == ON:
                d.ensure_on()
            elif needs == OFF:
                d.ensure_off()
            run()
            results.append((name, "PASS", ""))
            d.log(f"PASS: {name}")
        except Skipped as reason:
            results.append((name, "SKIP", str(reason)))
            d.log(f"SKIP: {name}: {reason}")
        except Exception as error:  # A failed step must not stop the later ones.
            detail = str(error) if isinstance(error, Failed) else traceback.format_exc()
            results.append((name, "FAIL", detail))
            d.log(f"FAIL: {name}: {detail}")
            # What the stand-in for Claude refused, in case the step stopped before it asked.
            if claude.fake is not None:
                for problem in claude.fake.take_problems():
                    d.log(f"the stand-in for Claude: {problem}")
            try:
                d.shot(f"FAIL-step{index + 1}")
                d.log("on screen: " + d.texts(d.dump()))
                # The whole screen as Android describes it, for a closer look afterwards.
                with open(os.path.join(out_dir, f"FAIL-step{index + 1}.xml"), "w", encoding="utf-8") as handle:
                    handle.write(d.last_xml)
                d.log("resumed: " + d.resumed() + ", default home: " + d.default_home())
                for crash in d.own_crashes()[:2]:
                    d.log("crash in the log:\n" + crash)
                # The pictures and the full log are in the files of the run. These lines are for a reader of the plain output.
                for line in d.log_since(started, r"PhoneLauncher|Relaunch all activities|AndroidRuntime: |ANR in"):
                    d.log("device log: " + line)
            except Exception:
                pass
            if index == 0:
                break
            # Back to a known state: whatever is open goes away, failure markers too.
            d.marker("crash_on_start", False)
            d.marker("crash_once", False)
            d.marker("kill_on_start", False)
            d.sh("input keyevent KEYCODE_WAKEUP")
            d.sh("wm dismiss-keyguard")
            d.sh("input keyevent KEYCODE_BACK")
            d.sh("input keyevent KEYCODE_BACK")
            d.sh("input keyevent KEYCODE_HOME")
            time.sleep(2)
            d.dismiss_crash_dialog()

    with open(os.path.join(out_dir, "logcat.txt"), "wb") as handle:
        handle.write(d.adb("logcat", "-d", "-v", "threadtime", timeout=120))

    summary = [f"Android API {d.api}", ""]
    for name, status, detail in results:
        summary.append(f"{status}  {name}")
        if detail:
            summary.append("      " + detail.replace("\n", "\n      "))
    not_run = [name for name, _, _ in steps[len(results):]]
    for name in not_run:
        summary.append(f"NOT RUN  {name}")
    if d.drag_repeats or d.swipe_repeats or d.enter_repeats:
        summary.append("")
    if d.drag_repeats:
        summary.append(f"{d.drag_repeats} drag(s) had to be done again because the long press came late")
    if d.swipe_repeats:
        summary.append(f"{d.swipe_repeats} swipe(s) on a notification left it where it was and had to be done again")
    if d.enter_repeats:
        summary.append(f"{d.enter_repeats} Enter key(s) did not send while Claude was busy and had to be pressed again")
    text = "\n".join(summary)
    print("\n===== SUMMARY =====\n" + text, flush=True)
    with open(os.path.join(out_dir, "summary.txt"), "w") as handle:
        handle.write(text + "\n\n" + "\n".join(d.log_lines) + "\n")

    failed = [name for name, status, _ in results if status == "FAIL"]
    sys.exit(1 if failed or not_run else 0)


if __name__ == "__main__":
    main()
