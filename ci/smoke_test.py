#!/usr/bin/env python3
"""
Smoke test for the debug build on an Android emulator, driven through adb.

Usage: smoke_test.py <apk> <output directory>

The test installs the app and walks through the safety switch: on, the
question whether to keep it, off, the crash guard, the unanswered question and
the Quick Settings tile. It also checks the basics of the home screen. Every
step leaves screenshots in the output directory. Exit code 0 means every step
passed.
"""

import os
import re
import subprocess
import sys
import time
import traceback
import xml.etree.ElementTree as ET

APP_ID = "io.github.lukas0923xcv.phonelauncher.debug"
NAMESPACE = "io.github.lukas0923xcv.phonelauncher"
SWITCH_SCREEN = f"{APP_ID}/{NAMESPACE}.safety.SwitchActivity"
TILE = f"{APP_ID}/{NAMESPACE}.safety.SwitchTileService"
LABEL = "Phone Launcher"


class Failed(Exception):
    pass


class Device:
    def __init__(self, out_dir):
        self.out_dir = out_dir
        self.shot_count = 0
        self.api = 0
        self.width = 1080
        self.height = 2400
        self.stock_home = ""
        self.stock_package = ""
        self.log_lines = []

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

    # what is on the screen

    def dump(self):
        for _ in range(4):
            out = self.sh("uiautomator dump /sdcard/smoke_ui.xml 2>&1")
            if "dumped to" in out:
                xml = self.adb("exec-out", "cat", "/sdcard/smoke_ui.xml").decode("utf-8", "replace")
                try:
                    return [Node(element) for element in ET.fromstring(xml).iter("node")]
                except ET.ParseError:
                    pass
            time.sleep(1)
        return []

    def texts(self, nodes):
        seen = []
        for node in nodes:
            for value in (node.text, node.desc):
                if value and value not in seen:
                    seen.append(value)
        return " | ".join(seen)[:1500]

    def tap(self, node):
        x, y = node.center()
        self.sh(f"input tap {x} {y}")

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

    def dismiss_not_responding(self, nodes):
        # Slow emulators show "isn't responding" for system apps. "Wait" keeps the test going.
        for node in nodes:
            if node.rid == "android:id/aerr_wait":
                self.log("dismissing a 'not responding' dialog")
                self.tap(node)
                time.sleep(1)
                return

    def dismiss_crash_dialog(self):
        for node in self.dump():
            if node.rid == "android:id/aerr_close" or node.text.lower() == "close app":
                self.log("closing Android's crash dialog")
                self.tap(node)
                time.sleep(1)
                return True
        return False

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
                        r"mResumedActivity: ActivityRecord\{[^}]*? u\d+ ([^ }]+)"):
            match = re.search(pattern, out)
            if match:
                return match.group(1)
        return ""

    def marker(self, name, present):
        if present:
            self.sh(f"run-as {APP_ID} sh -c 'mkdir -p files && touch files/{name}'")
        else:
            self.sh(f"run-as {APP_ID} rm -f files/{name}")

    def own_crashes(self):
        """Stack traces of crashes of this app that are in the log right now."""
        out = self.sh("logcat -d -b crash -v brief", timeout=60)
        blocks = out.split("FATAL EXCEPTION")
        return [block[:1500] for block in blocks[1:] if APP_ID in block]

    # the launcher's own screens

    def open_switch_screen(self):
        self.sh(f"am start -W -n {SWITCH_SCREEN}")
        return self.wait_node(lambda n: n.cls == "android.widget.Switch" and n.pkg == APP_ID, "the switch")

    def switch_on(self):
        switch = self.open_switch_screen()
        if switch.checked:
            raise Failed("the switch is already on")
        self.tap(switch)
        if self.api >= 29:
            item = self.wait_node(
                lambda n: n.text == LABEL and "permissioncontroller" in n.pkg,
                "Phone Launcher in Android's question about the home app")
            self.tap(item)
            time.sleep(0.7)
            button = self.wait_node(
                lambda n: n.text.lower() == "set as default" and n.enabled,
                "the button 'Set as default'")
            self.tap(button)
        else:
            item = self.wait_node(
                lambda n: n.text == LABEL and n.pkg != APP_ID,
                "Phone Launcher in Android's home app settings")
            self.tap(item)
            time.sleep(1)
            self.sh("input keyevent KEYCODE_BACK")
        self.wait_until(lambda: APP_ID in self.default_home(), "Phone Launcher to become the home app")
        self.wait_until(lambda: APP_ID in self.resumed(), "the new home screen to come to the front")

    def keep(self):
        self.wait_node(lambda n: n.text == "Keep Phone Launcher?", "the question whether to keep the launcher")
        button = self.wait_node(lambda n: n.text.lower() == "keep" and n.cls.endswith("Button"), "the Keep button")
        self.tap(button)
        self.wait_until(
            lambda: not any(n.text == "Keep Phone Launcher?" for n in self.dump()),
            "the question to close")

    def force_off(self):
        """Brings the phone back to the stock home screen without relying on the launcher's own UI."""
        self.marker("crash_on_start", False)
        self.marker("kill_on_start", False)
        if self.stock_home and self.default_home() != self.stock_home:
            self.sh(f"cmd package set-home-activity {self.stock_home}")
            time.sleep(2)
        self.sh("input keyevent KEYCODE_HOME")
        time.sleep(2)
        self.dismiss_crash_dialog()

    def notice(self, fragment, what):
        """Opens the switch screen and waits for the notice that explains why the launcher switched itself off."""
        self.open_switch_screen()
        return self.wait_node(lambda n: "switched itself off" in n.text and fragment in n.text, what)


class Node:
    def __init__(self, element):
        self.text = element.get("text", "")
        self.desc = element.get("content-desc", "")
        self.cls = element.get("class", "")
        self.pkg = element.get("package", "")
        self.rid = element.get("resource-id", "")
        self.checked = element.get("checked") == "true"
        self.enabled = element.get("enabled") == "true"
        numbers = [int(value) for value in re.findall(r"-?\d+", element.get("bounds", ""))]
        self.box = tuple(numbers) if len(numbers) == 4 else (0, 0, 0, 0)

    def center(self):
        left, top, right, bottom = self.box
        return (left + right) // 2, (top + bottom) // 2


def is_icon(node):
    return node.pkg == APP_ID and node.cls == "android.view.View" and node.desc != ""


# The steps. Each one starts with the launcher switched off and leaves it off.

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
    d.shot("keep-question")
    d.keep()
    d.shot("home-first-run")
    icons = [n.desc for n in d.dump() if is_icon(n)]
    d.log(f"icons on the home screen after the first run: {icons}")
    if not icons:
        raise Failed("the dock is empty after the first run")

    switch = d.open_switch_screen()
    d.shot("switch-screen-on")
    if not switch.checked:
        raise Failed("the switch shows off while the launcher is the home app")
    d.tap(switch)
    d.wait_until(lambda: d.default_home() == d.stock_home, "the previous home app to be the default again")
    if any(APP_ID in candidate for candidate in d.home_candidates()):
        raise Failed("still offered as a home app after switching off")
    d.sh("input keyevent KEYCODE_HOME")
    d.wait_until(lambda: d.stock_package in d.resumed(), "the previous home screen to come to the front")
    time.sleep(1)
    d.shot("stock-home-after-off")


def step_home_basics(d):
    d.switch_on()
    d.keep()
    d.sh(f"input swipe {d.width // 2} {int(d.height * 0.6)} {d.width // 2} {int(d.height * 0.25)} 200")
    search = d.wait_node(lambda n: n.pkg == APP_ID and n.cls == "android.widget.EditText", "the search field of the app list")
    time.sleep(1)
    d.shot("app-list")
    apps = [n.desc for n in d.dump() if is_icon(n)]
    d.log(f"{len(apps)} apps visible in the list: {apps}")
    if len(apps) < 5:
        raise Failed("the app list shows fewer than five apps")

    d.tap(search)
    time.sleep(1.5)
    d.sh("input text sett")
    target = d.wait_node(lambda n: is_icon(n) and n.desc == "Settings", "Settings in the search result")
    d.shot("app-search")
    d.tap(target)
    d.wait_until(lambda: "com.android.settings" in d.resumed(), "the Settings app to open")
    d.sh("input keyevent KEYCODE_HOME")
    d.wait_until(lambda: APP_ID in d.resumed(), "the home button to bring Phone Launcher back")
    time.sleep(1.5)
    if any(n.pkg == APP_ID and n.cls == "android.widget.EditText" for n in d.dump()):
        raise Failed("the app list is still open after the home button")
    d.shot("home-after-app")

    crashes = d.own_crashes()
    if crashes:
        raise Failed("the launcher crashed during normal use:\n" + crashes[0])

    switch = d.open_switch_screen()
    d.tap(switch)
    d.wait_until(lambda: d.default_home() == d.stock_home, "the previous home app to be the default again")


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
    d.marker(marker, False)
    d.log(f"home button pressed {presses} times until the launcher was off")
    if d.default_home() != d.stock_home:
        raise Failed(f"the launcher was still the home app after {seconds} seconds of failing starts")
    d.dismiss_crash_dialog()
    d.sh("input keyevent KEYCODE_HOME")
    d.wait_until(lambda: d.stock_package in d.resumed(), "the previous home screen to come to the front")
    time.sleep(1)


def step_crash_guard(d):
    d.switch_on()
    d.keep()
    fail_until_off(d, "crash_on_start", 120)
    d.shot("stock-home-after-crashes")
    d.notice("crashed 3 times", "the notice about three crashes")
    d.shot("notice-crashes")
    d.tap(d.wait_node(lambda n: n.text.lower() == "show crash details", "the button 'Show crash details'"))
    d.wait_node(lambda n: "crash requested by the test marker file" in n.text, "the stack trace of the crash")
    d.shot("crash-details")
    d.tap(d.wait_node(lambda n: n.text.lower() == "close", "the Close button"))


def step_startup_guard(d):
    d.switch_on()
    d.keep()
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


def step_tile(d):
    d.switch_on()
    d.keep()
    d.sh(f"cmd statusbar add-tile {TILE}")
    time.sleep(4)
    d.sh(f"cmd statusbar click-tile {TILE}")
    d.wait_until(lambda: d.default_home() == d.stock_home,
                 "the Quick Settings tile to switch the launcher off", timeout=30)
    d.wait_until(lambda: d.stock_package in d.resumed(), "the previous home screen to come to the front")
    d.sh("cmd statusbar expand-settings")
    time.sleep(2)
    d.shot("quick-settings")
    d.sh("cmd statusbar collapse")


def main():
    apk, out_dir = sys.argv[1], sys.argv[2]
    os.makedirs(out_dir, exist_ok=True)
    d = Device(out_dir)

    d.adb("wait-for-device", timeout=300)
    d.api = int(d.sh("getprop ro.build.version.sdk").strip() or 0)
    size = re.search(r"(\d+)x(\d+)", d.sh("wm size"))
    if size:
        d.width, d.height = int(size.group(1)), int(size.group(2))
    d.log(f"Android API {d.api}, screen {d.width}x{d.height}")
    d.sh("input keyevent KEYCODE_WAKEUP")
    d.sh("wm dismiss-keyguard")
    d.sh("input keyevent KEYCODE_HOME")
    time.sleep(5)
    d.shot("stock-home-before")

    steps = [
        ("Installing changes nothing", lambda: step_install(d, apk)),
        ("Switch screen opens and shows off", lambda: step_switch_screen(d)),
        ("Switch on, keep, switch off", lambda: step_on_keep_off(d)),
        ("App list, search, start an app, home button", lambda: step_home_basics(d)),
        ("'Switch back' in the question", lambda: step_switch_back_button(d)),
        ("Three crashes switch the launcher off", lambda: step_crash_guard(d)),
        ("Three starts without a frame switch the launcher off", lambda: step_startup_guard(d)),
        ("No answer to the question switches back", lambda: step_unanswered(d)),
        ("Quick Settings tile switches off", lambda: step_tile(d)),
    ]

    results = []
    for index, (name, run) in enumerate(steps):
        d.log(f"--- {name}")
        try:
            run()
            results.append((name, "PASS", ""))
            d.log(f"PASS: {name}")
        except Exception as error:  # A failed step must not stop the later ones.
            detail = str(error) if isinstance(error, Failed) else traceback.format_exc()
            results.append((name, "FAIL", detail))
            d.log(f"FAIL: {name}: {detail}")
            try:
                d.shot(f"FAIL-step{index + 1}")
                d.log("on screen: " + d.texts(d.dump()))
                d.log("resumed: " + d.resumed() + ", default home: " + d.default_home())
            except Exception:
                pass
            if index == 0:
                break
            d.force_off()

    with open(os.path.join(out_dir, "logcat.txt"), "wb") as handle:
        handle.write(d.adb("logcat", "-d", "-v", "threadtime", timeout=120))

    summary = [f"Android API {d.api}", ""]
    for name, status, detail in results:
        summary.append(f"{status}  {name}")
        if detail:
            summary.append("      " + detail.replace("\n", "\n      "))
    not_run = [name for name, _ in steps[len(results):]]
    for name in not_run:
        summary.append(f"SKIP  {name}")
    text = "\n".join(summary)
    print("\n===== SUMMARY =====\n" + text, flush=True)
    with open(os.path.join(out_dir, "summary.txt"), "w") as handle:
        handle.write(text + "\n\n" + "\n".join(d.log_lines) + "\n")

    failed = [name for name, status, _ in results if status != "PASS"]
    sys.exit(1 if failed or not_run else 0)


if __name__ == "__main__":
    main()
