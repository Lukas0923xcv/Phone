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

import math
import os
import re
import struct
import subprocess
import sys
import time
import traceback
import xml.etree.ElementTree as ET

NAMESPACE = "io.github.lukas0923xcv.phonelauncher"
# The debug build unless SMOKE_APP_ID names another one. The release build has no ".debug" at the end.
APP_ID = os.environ.get("SMOKE_APP_ID", NAMESPACE + ".debug")
# Only the debug build can be told to fail on purpose, and only its files can be read from the shell.
DEBUG_BUILD = APP_ID.endswith(".debug")
SWITCH_SCREEN = f"{APP_ID}/{NAMESPACE}.safety.SwitchActivity"
TILE = f"{APP_ID}/{NAMESPACE}.safety.SwitchTileService"
LOCK_SERVICE = f"{APP_ID}/{NAMESPACE}.home.LockService"
LABEL = "Phone Launcher"

# The grid of a fresh install.
COLUMNS = 4
ROWS = 6

# While something is dragged, the pages give up a strip of this height at the top for the bar
# that removes an item. The same number as DRAG_STRIP_DP in HomeActivity.
DRAG_STRIP_DP = 60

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

    def drag(self, start, end):
        """Touch and hold at start, then move to end and let go."""
        (x1, y1), (x2, y2) = start, end
        if self.motion_events:
            out = self.sh(f"input motionevent DOWN {x1} {y1}")
            if "rror" in out or "sage" in out:
                self.log("this Android has no 'input motionevent', falling back to 'input draganddrop'")
                self.motion_events = False
        if self.motion_events:
            # Hold still until the long press has fired for certain, then move in a few steps.
            time.sleep(0.9)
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
        home = self.open_drawer()
        names = [n.desc for n in home.drawer_icons()]
        sources = [n for n in home.drawer_icons()
                   if n.desc not in taken and names.count(n.desc) == 1
                   and distance(n.center(), target) > 300 and n.box[3] < self.height * 0.8]
        if not sources:
            raise Failed(f"found no app in the list to drag. Visible: {names}")
        source = sources[0]
        self.log(f"dragging {source.desc} from the app list at {source.center()} to {target}")
        self.drag(source.center(), self.drop_point(home, target))
        self.wait_home(
            lambda h: h if h.drawer is None and h.page_icon(source.desc) is not None else None,
            f"{source.desc} on the home screen after the drag")
        return source.desc

    def open_home_menu(self, entry):
        home = self.go_home()
        self.long_press(empty_spot(home))
        self.tap(self.wait_node(lambda n: n.text == entry and n.pkg == APP_ID,
                                f"the entry '{entry}' in the menu of the home screen"))

    def open_settings(self):
        self.open_home_menu("Launcher settings")
        self.wait_until(lambda: "SettingsActivity" in self.resumed(), "the launcher settings to open")
        # The screen keeps its scroll position between visits. Start from the top.
        x = self.width // 2
        for _ in range(2):
            self.sh(f"input swipe {x} {int(self.height * 0.3)} {x} {int(self.height * 0.8)} 150")
        time.sleep(1)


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

    # Move within the page.
    target = cell_center(home.page, 0, 3)
    d.drag(home.page_icon(first).center(), d.drop_point(home, target))
    home = d.wait_home(
        lambda h: h if h.page_icon(first) is not None and h.page_icon(first).contains(target) else None,
        f"{first} in the cell it was dragged to")

    # One app dropped onto another makes a folder.
    d.drag(home.page_icon(second).center(), d.drop_point(home, home.page_icon(first).center()))
    home = d.wait_home(
        lambda h: h if h.page_icon("Folder") and not h.page_icon(first) and not h.page_icon(second) else None,
        "a folder in place of the two apps")
    d.shot("folder-created")
    d.tap(home.page_icon("Folder"))
    home = d.wait_home(lambda h: h if len(h.folder_icons()) == 2 else None, "the open folder with both apps")
    d.shot("folder-open")

    # Out of the folder again, into the top row, which lies right below the bar that removes
    # an item. A folder with one app left turns back into that app.
    target = cell_center(home.page, 2, 0)
    child = next(n for n in home.folder_icons() if n.desc == second)
    d.drag(child.center(), d.drop_point(home, target))
    home = d.wait_home(
        lambda h: h if h.folder is None and h.page_icon(first) and not h.page_icon("Folder")
        and h.page_icon(second) is not None and h.page_icon(second).contains(target) else None,
        "both apps back on the page, without the folder")

    # Dock to page, then page to the freed dock slot.
    dock_before = home.dock_icons()
    if dock_before:
        mover = dock_before[-1]
        slot = mover.center()
        target = cell_center(home.page, 3, 1)
        d.drag(slot, d.drop_point(home, target))
        home = d.wait_home(
            lambda h: h if len(h.dock_icons()) == len(dock_before) - 1 and h.page_icon(mover.desc) is not None
            and h.page_icon(mover.desc).contains(target) else None,
            f"{mover.desc} moved from the dock to the page")
        d.drag(home.page_icon(second).center(), slot)
        home = d.wait_home(
            lambda h: h if any(n.desc == second for n in h.dock_icons()) and not h.page_icon(second) else None,
            f"{second} in the dock")
        d.shot("dock-changed")

    # Dropped on the bar at the top, an icon leaves the home screen. Undo brings it back.
    spot = home.page_icon(first).center()
    d.drag(spot, (d.width // 2, home.workspace.box[1] + 60))
    undo = d.wait_node(lambda n: n.text == "Undo" and n.pkg == APP_ID, "the Undo button after a removal", timeout=6)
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
        ("Arrangement survives a restart and an update", lambda: step_restart_and_update(d, apk), ON),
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
            try:
                d.shot(f"FAIL-step{index + 1}")
                d.log("on screen: " + d.texts(d.dump()))
                # The whole screen as Android describes it, for a closer look afterwards.
                with open(os.path.join(out_dir, f"FAIL-step{index + 1}.xml"), "w", encoding="utf-8") as handle:
                    handle.write(d.last_xml)
                d.log("resumed: " + d.resumed() + ", default home: " + d.default_home())
                for crash in d.own_crashes()[:2]:
                    d.log("crash in the log:\n" + crash)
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
    text = "\n".join(summary)
    print("\n===== SUMMARY =====\n" + text, flush=True)
    with open(os.path.join(out_dir, "summary.txt"), "w") as handle:
        handle.write(text + "\n\n" + "\n".join(d.log_lines) + "\n")

    failed = [name for name, status, _ in results if status == "FAIL"]
    sys.exit(1 if failed or not_run else 0)


if __name__ == "__main__":
    main()
