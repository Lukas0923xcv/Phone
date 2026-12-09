"""
Checks the emulator test itself, without an emulator: its reading of the screen against made-up
dumps, and its patience against a made-up phone that loses taps and swipes the way a busy
emulator does. A mistake in the test script otherwise only shows after half an hour of emulator time.

Run: python3 ci/smoke_selftest.py
"""
import importlib.util
import os
import sys
import time
import xml.etree.ElementTree as ET

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
spec = importlib.util.spec_from_file_location(
    "smoke_test", sys.argv[1] if len(sys.argv) > 1 else os.path.join(HERE, "smoke_test.py"))
smoke = importlib.util.module_from_spec(spec)
spec.loader.exec_module(smoke)

P = smoke.APP_ID

def n(cls, bounds, pkg=P, text="", desc="", rid="", children="", clickable="false"):
    return (f'<node index="0" text="{text}" resource-id="{rid}" class="{cls}" package="{pkg}" '
            f'content-desc="{desc}" checked="false" clickable="{clickable}" enabled="true" bounds="{bounds}">{children}</node>')

icon = lambda name, b: n("android.view.View", b, desc=name)
page = n("android.view.ViewGroup", "[0,140][1080,2030]", children=
         icon("Maps", "[275,455][534,770]") + icon("Photos", "[534,455][793,770]") +
         n("android.appwidget.AppWidgetHostView", "[21,1400][1059,2030]", children=n("android.widget.TextView", "[30,1410][500,1500]", text="Search")))
workspace = n("android.view.ViewGroup", "[0,140][1080,2030]", children=page)
dock = n("android.view.ViewGroup", "[21,2100][1059,2310]", children=
         icon("Phone", "[21,2100][280,2310]") + icon("Chrome", "[540,2100][799,2310]"))
drawer = n("android.widget.LinearLayout", "[0,0][1080,2400]", children=
           n("android.widget.EditText", "[42,160][1038,286]", text="Search apps") +
           n("android.widget.GridView", "[0,300][1080,2337]", children=
             icon("Calendar", "[21,310][280,562]") + icon("Camera", "[280,310][539,562]") + icon("Clock", "[539,310][798,562]")))
indicator = n("android.view.View", "[0,2040][1080,2087]")
layer_children = workspace + n("android.widget.TextView", "[100,1100][980,1300]", text="Swipe up for all apps.") + indicator + dock

def tree(extra=""):
    layer = n("android.widget.FrameLayout", "[0,0][1080,2400]", children=layer_children + extra)
    content = n("android.widget.FrameLayout", "[0,0][1080,2400]", rid="android:id/content", children=layer)
    decor = n("android.widget.FrameLayout", "[0,0][1080,2400]", children=n("android.widget.LinearLayout", "[0,0][1080,2400]", children=content))
    root = ET.fromstring(f'<hierarchy rotation="0">{decor}</hierarchy>')
    nodes = []
    for element in root.findall("node"):
        nodes.extend(smoke.Node(element, None).walk())
    return nodes

home = smoke.Home(tree())
assert home.valid and home.drawer is None and home.folder is None
assert [i.desc for i in home.page_icons()] == ["Maps", "Photos"], home.page_icons()
assert [i.desc for i in home.dock_icons()] == ["Phone", "Chrome"]
assert len(home.widgets()) == 1
assert home.names() == {"Maps", "Photos", "Phone", "Chrome"}
assert home.has_text("Swipe up for all apps.")
c = smoke.cell_center(home.page, 1, 1)
assert home.page_icon("Maps").contains(c), c
spot = smoke.empty_spot(home)
assert not any(ch.contains(spot) for ch in home.page.children), spot
print("empty spot", spot, "cell(1,1)", c)
a = smoke.arrangement(home)
assert a["dock"] == ["Phone", "Chrome"] and len(a["widgets"]) == 1 and a["page"][0][0] == "Maps"

home = smoke.Home(tree(drawer))
assert home.valid and home.drawer is not None
assert [i.desc for i in home.drawer_icons()] == ["Calendar", "Camera", "Clock"]
assert [i.desc for i in home.page_icons()] == ["Maps", "Photos"]

# Keeping clear of the system bars. The made-up dock ends 90 pixels above the bottom edge: clear
# of a gesture handle (42 pixels), inside a bar with three buttons (126 pixels).
assert smoke.bar_problems(home, 2400, 420, three_buttons=False) == []
found = smoke.bar_problems(home, 2400, 420, three_buttons=True)
assert len(found) == 2 and found[0].startswith("the dock end at y=2310") and found[1].startswith("the app list end at y=2337"), found
high = n("android.view.ViewGroup", "[0,10][1080,2030]", children=n("android.view.ViewGroup", "[0,10][1080,2030]"))
under = n("android.widget.LinearLayout", "[0,0][1080,2400]", children=
          n("android.widget.EditText", "[42,20][1038,146]", text="Search apps") +
          n("android.widget.GridView", "[0,160][1080,2400]", children=icon("Calendar", "[21,170][280,422]")))
layer = n("android.widget.FrameLayout", "[0,0][1080,2400]", children=high + dock + under)
bad = []
for element in ET.fromstring('<hierarchy rotation="0">' + n("android.widget.FrameLayout", "[0,0][1080,2400]", rid="android:id/content", children=layer) + '</hierarchy>').findall("node"):
    bad.extend(smoke.Node(element, None).walk())
found = smoke.bar_problems(smoke.Home(bad), 2400, 420, three_buttons=False)
assert [f.split(" at ")[0] for f in found] == ["the pages start", "the search field of the app list start", "the app list end"], found

# The two colour checks, on made-up screens of 1080 by 2400 points.
def picture(base, marks=()):
    data = bytearray(bytes(base) * (1080 * 2400))
    for (x, y), colour in marks:
        data[(y * 1080 + x) * 4:(y * 1080 + x) * 4 + 4] = bytes(colour)
    return 1080, 2400, bytes(data)

light = (246, 247, 251, 255)
plain = picture(light)
assert smoke.pixel(plain, 500, 500) == light[:3]
assert smoke.shows_through(plain, home) == []
# One point of the Chrome icon in the dock differs by a shade: the list is not opaque.
assert smoke.shows_through(picture(light, [((669, 2205), (240, 244, 250, 255))]), home) == ["Chrome"]
# The same point under an app of the list proves nothing.
covering = smoke.Home(tree(n("android.widget.LinearLayout", "[0,0][1080,2400]", children=
    n("android.widget.EditText", "[42,160][1038,286]", text="Search apps") +
    n("android.widget.GridView", "[0,300][1080,2337]", children=icon("Chrome", "[540,2100][799,2310]")))))
assert smoke.shows_through(picture(light, [((669, 2205), (240, 244, 250, 255))]), covering) == []
assert smoke.contrast(plain, 140) == 0
assert smoke.contrast(picture(light, [((900, 60), (255, 255, 255, 255))]), 140) < 100
assert smoke.contrast(picture(light, [((900, 60), (27, 27, 31, 255))]), 140) > 200
assert smoke.contrast(picture((27, 28, 32, 255), [((900, 60), (255, 255, 255, 255))]), 140) > 200

class RawDevice(smoke.Device):
    def __init__(self, answer):
        super().__init__("/tmp")
        self.answer = answer
    def adb(self, *args, timeout=90):
        return self.answer

body = bytes(light) * (4 * 2)
assert RawDevice(smoke.struct.pack("<III", 4, 2, 1) + body).pixels() == (4, 2, body)
assert RawDevice(smoke.struct.pack("<IIII", 4, 2, 1, 0) + body).pixels() == (4, 2, body)
assert RawDevice(smoke.struct.pack("<III", 4, 2, 22) + body).pixels() is None
assert RawDevice(b"").pixels() is None
assert RawDevice(smoke.struct.pack("<III", 4, 2, 1) + body[:-4]).pixels() is None

folder = n("android.widget.FrameLayout", "[0,0][1080,2400]", children=
           n("android.widget.LinearLayout", "[250,1000][830,1400]", children=
             n("android.widget.TextView", "[280,1010][800,1090]", text="Folder") +
             n("android.widget.ScrollView", "[280,1100][800,1380]", children=
               n("android.view.ViewGroup", "[280,1100][800,1380]", children=
                 icon("Maps", "[280,1100][540,1380]") + icon("Photos", "[540,1100][800,1380]")))))
home = smoke.Home(tree(folder))
assert home.valid and home.folder is not None and [i.desc for i in home.folder_icons()] == ["Maps", "Photos"]

# The switch screen is not a home screen.
switch = n("android.widget.FrameLayout", "[0,0][1080,2400]", rid="android:id/content", children=
           n("android.widget.ScrollView", "[0,0][1080,2400]", children=n("android.widget.LinearLayout", "[0,0][1080,2400]",
             children=n("android.widget.Switch", "[63,400][1017,570]", text="Use Phone Launcher as home screen"))))
nodes = []
for element in ET.fromstring(f'<hierarchy rotation="0">{switch}</hierarchy>').findall("node"):
    nodes.extend(smoke.Node(element, None).walk())
assert not smoke.Home(nodes).valid

# The widget picker.
row = lambda label, size, b: n("android.widget.LinearLayout", b, clickable="true", children=
      n("android.widget.ImageView", "[0,0][10,10]") + n("android.widget.LinearLayout", "[0,0][10,10]", children=
        n("android.widget.TextView", "[0,0][10,10]", text=label) + n("android.widget.TextView", "[0,0][10,10]", text=size)))
picker = n("android.widget.FrameLayout", "[0,0][1080,2400]", rid="android:id/content", children=
           n("android.widget.ScrollView", "[0,0][1080,2400]", children=n("android.widget.LinearLayout", "[0,0][1080,2400]", children=
             n("android.widget.TextView", "[0,0][10,10]", text="Widgets") +
             n("android.widget.TextView", "[0,0][10,10]", text="Calendar") + row("Schedule", "3 × 2 cells", "[42,400][1038,650]") +
             n("android.widget.TextView", "[0,0][10,10]", text="Chrome") + row("Chrome search", "4 × 1 cells", "[42,800][1038,1050]") +
             row("Dino", "2 × 2 cells", "[42,1050][1038,1300]"))))
nodes = []
for element in ET.fromstring(f'<hierarchy rotation="0">{picker}</hierarchy>').findall("node"):
    nodes.extend(smoke.Node(element, None).walk())
rows = smoke.widget_rows(nodes)
assert [(g, w, s) for g, w, s, _ in rows] == [("Calendar", "Schedule", "3 × 2 cells"), ("Chrome", "Chrome search", "4 × 1 cells"), ("Chrome", "Dino", "2 × 2 cells")], rows
best = sorted(rows, key=smoke.widget_rank)[0]
assert best[1] == "Chrome search"

# Where a drop has to go while the pages are drawn smaller.
class FakeDevice(smoke.Device):
    def __init__(self, screens):
        super().__init__("/nonexistent")
        self.screens = list(screens)
        self.taps = []
    def dump(self):
        return self.screens.pop(0) if self.screens else []
    def tap(self, target):
        self.taps.append(target.text if isinstance(target, smoke.Node) else target)
    def log(self, text):
        pass

home = smoke.Home(tree())
device = FakeDevice([])
device.density = 420
left, top, right, bottom = home.workspace.box
strip = int(60 * 420 / 160 + 0.5)
assert device.drop_point(home, ((left + right) // 2, bottom)) == ((left + right) // 2, bottom)
x, y = device.drop_point(home, (left, top))
assert y == top + strip and left < x < left + 60, (x, y)
# The centre of every cell stays inside its own cell after the mapping back that the launcher does.
scale = (bottom - top - strip) / (bottom - top)
for col in range(smoke.COLUMNS):
    for row in range(smoke.ROWS):
        px, py = device.drop_point(home, smoke.cell_center(home.page, col, row))
        back = ((left + right) / 2 + (px - (left + right) / 2) / scale, bottom + (py - bottom) / scale)
        assert int((back[0] - left) * smoke.COLUMNS / (right - left)) == col, (col, row, back)
        assert int((back[1] - top) * smoke.ROWS / (bottom - top)) == row, (col, row, back)
        assert py > top + strip - 1, (col, row, py)

# Android's question about the home app, as a plain list and with a suggestion in its title.
def screen(*parts):
    nodes = []
    root = ET.fromstring(f'<hierarchy rotation="0">{"".join(parts)}</hierarchy>')
    for element in root.findall("node"):
        nodes.extend(smoke.Node(element, None).walk())
    return nodes

def button(text, enabled):
    return (f'<node index="0" text="{text}" resource-id="" class="android.widget.Button" package="android" '
            f'content-desc="" checked="false" clickable="true" enabled="{enabled}" bounds="[0,0][10,10]"></node>')

title = n("android.widget.TextView", "[0,0][10,10]", pkg="android", text="Select a Home app")
ours = n("android.widget.TextView", "[0,0][10,10]", pkg="android", text="Phone Launcher")
other = n("android.widget.TextView", "[0,0][10,10]", pkg="android", text="Pixel Launcher")
device = FakeDevice([screen(title, ours, other, button("JUST ONCE", "false"), button("ALWAYS", "false")),
                     screen(title, ours, other, button("JUST ONCE", "true"), button("ALWAYS", "true"))])
assert device.answer_home_question("always") and device.taps == ["Phone Launcher", "ALWAYS"], device.taps
suggestion = n("android.widget.TextView", "[0,0][10,10]", pkg="android", text="Use Phone Launcher as Home")
device = FakeDevice([screen(suggestion, other, button("Just once", "true"), button("Always", "true"))])
assert device.answer_home_question("just once") and device.taps == ["Just once"], device.taps
device = FakeDevice([screen(n("android.widget.TextView", "[0,0][10,10]", pkg="com.android.settings", text="Phone Launcher"))])
assert not device.answer_home_question("always") and device.taps == []
print("self-test OK")


# Switching on, on a made-up phone that loses taps and questions the way a busy emulator does.
class Clock:
    def __init__(self):
        self.now = 1000.0
    def time(self):
        return self.now
    def sleep(self, seconds):
        self.now += seconds
    def strftime(self, fmt):
        return "00:00:00"

clock = Clock()
smoke.time = clock

PC = "com.google.android.permissioncontroller"
SETTINGS = "com.android.settings"
STOCK = "stock.pkg/.Home"
OURS = P + "/" + smoke.NAMESPACE + ".HomeAlias"

def node(cls, text="", pkg=P, rid="", checked=False, enabled=True):
    return (f'<node index="0" text="{text}" resource-id="{rid}" class="{cls}" package="{pkg}" content-desc="" '
            f'checked="{str(checked).lower()}" clickable="true" enabled="{str(enabled).lower()}" bounds="[0,0][10,10]"></node>')

class SimPhone(smoke.Device):
    def __init__(self, api, lose_taps=0, question_fails=0, remembered=False, lose_keep=0):
        super().__init__("/nonexistent")
        self.api = api
        self.stock_home = STOCK
        self.stock_package = "stock.pkg"
        self.screen = "stock"
        self.checked = False
        self.picked = False
        self.alias = False
        self.default = STOCK
        self.lose_taps = lose_taps
        self.question_fails = question_fails
        self.remembered = remembered
        self.lose_keep = lose_keep
        self.lose_off_taps = 0
        self.panel = False
        self.events = []

    def log(self, text):
        self.events.append("log: " + text)

    def shot(self, name):
        pass

    def turn_on(self):
        self.checked = True
        self.alias = True
        if self.api < 29 and self.remembered:
            self.default = OURS
            self.screen = "keep"
        elif self.api >= 29:
            self.picked = False
            self.screen = "question"
        else:
            self.screen = "settings1"

    def abandon(self):
        self.checked = False
        self.alias = False
        self.screen = "switch"

    def sh(self, command, timeout=90):
        clock.sleep(0.2)
        if "am start" in command:
            if self.screen in ("stock", "home", "keep"):
                self.screen = "switch"
                self.checked = self.alias
        elif "KEYCODE_BACK" in command:
            self.events.append("back")
            if self.screen == "question":
                self.abandon()
            elif self.screen == "settings2":
                self.screen = "settings1"
            elif self.screen == "settings1":
                if self.default == OURS:
                    self.remembered = True
                    self.screen = "keep"
                else:
                    self.abandon()
            elif self.screen == "switch":
                self.screen = "home" if self.default == OURS else "stock"
        elif "KEYCODE_HOME" in command:
            if self.screen != "keep":
                self.screen = "home" if self.default == OURS else "stock"
        elif "set-home-activity" in command:
            self.remembered = False
        elif "expand-settings" in command:
            self.panel = True
        elif "statusbar collapse" in command:
            self.panel = False
        elif "click-tile" in command:
            self.events.append("tile")
            if not self.panel:
                # Android 8 holds the tap back while the panel is closed.
                return ""
            self.panel = False
            if self.default == OURS:
                self.default = STOCK
                self.alias = False
                self.screen = "stock"
            else:
                self.turn_on()
        elif command == "uptime":
            return " 10:00:00 up 5 min,  0 users,  load average: 0.50, 0.40, 0.30"
        return ""

    def default_home(self):
        clock.sleep(0.1)
        return self.default

    def home_candidates(self):
        return [STOCK, OURS] if self.alias else [STOCK]

    def resumed(self):
        return {"stock": STOCK, "switch": smoke.SWITCH_SCREEN, "question": PC + "/.RequestRoleActivity",
                "settings1": SETTINGS + "/.DefaultApps", "settings2": SETTINGS + "/.HomeApps",
                "keep": OURS, "home": OURS}[self.screen]

    def dump(self):
        clock.sleep(1.0)
        if self.screen == "home":
            return tree()
        parts = {
            "stock": [node("android.widget.TextView", "Stock home", pkg="stock.pkg")],
            "switch": [node("android.widget.Switch", "Use Phone Launcher as home screen", checked=self.checked)],
            "question": [node("android.widget.TextView", "Pixel Launcher", pkg=PC),
                         node("android.widget.TextView", "Phone Launcher", pkg=PC),
                         node("android.widget.Button", "Cancel", pkg=PC),
                         node("android.widget.Button", "Set as default", pkg=PC, enabled=self.picked)],
            "settings1": [node("android.widget.TextView", "Home app", pkg=SETTINGS)],
            "settings2": [node("android.widget.TextView", "Pixel Launcher", pkg=SETTINGS),
                          node("android.widget.TextView", "Phone Launcher", pkg=SETTINGS)],
            "keep": [node("android.widget.TextView", "Keep Phone Launcher?"),
                     node("android.widget.Button", "SWITCH BACK"), node("android.widget.Button", "KEEP")],
        }[self.screen]
        return screen(*parts)

    def tap(self, target):
        clock.sleep(0.2)
        name = target.text
        self.events.append("tap " + name)
        if self.screen == "switch" and target.cls == "android.widget.Switch":
            if self.checked:
                if self.lose_off_taps > 0:
                    self.lose_off_taps -= 1
                else:
                    self.checked = False
                    self.alias = False
                    self.default = STOCK
            elif self.lose_taps > 0:
                self.lose_taps -= 1
            else:
                self.turn_on()
        elif self.screen == "question" and name == "Phone Launcher":
            self.picked = True
        elif self.screen == "question" and name == "Set as default":
            assert self.picked, "confirmed the question before Phone Launcher was picked"
            if self.question_fails > 0:
                self.question_fails -= 1
                self.abandon()
            else:
                self.default = OURS
                self.screen = "keep"
        elif self.screen == "settings1" and name == "Home app":
            self.screen = "settings2"
        elif self.screen == "settings2" and name == "Phone Launcher":
            self.default = OURS
        elif self.screen == "keep" and name == "KEEP":
            if self.lose_keep > 0:
                self.lose_keep -= 1
            else:
                self.screen = "home"

def taps(phone):
    return [e for e in phone.events if not e.startswith("log")]

def logs(phone):
    return [e for e in phone.events if e.startswith("log")]

# Android 14, nothing goes wrong.
phone = SimPhone(34)
phone.switch_on()
assert taps(phone) == ["tap Use Phone Launcher as home screen", "tap Phone Launcher", "tap Set as default"], taps(phone)
assert phone.screen == "keep" and not logs(phone), phone.events
phone.keep()
assert phone.screen == "home" and taps(phone)[-1] == "tap KEEP"

# The first tap on the switch is lost.
phone = SimPhone(34, lose_taps=1)
phone.switch_on()
assert phone.screen == "keep" and len(logs(phone)) == 1 and "attempt 1 of 3" in logs(phone)[0] and "switch off" in logs(phone)[0], phone.events

# Android's question gives up once.
phone = SimPhone(34, question_fails=1)
phone.switch_on()
assert phone.screen == "keep" and len(logs(phone)) == 1 and "went away" in logs(phone)[0], phone.events

# It gives up every time.
phone = SimPhone(34, question_fails=5)
try:
    phone.switch_on()
    raise AssertionError("three failed attempts passed as a success")
except smoke.Failed as error:
    assert "three times" in str(error), error
assert len(logs(phone)) == 3 and phone.default == STOCK

# Android 8, first time: through the settings and back.
phone = SimPhone(26)
phone.switch_on()
assert taps(phone) == ["tap Use Phone Launcher as home screen", "tap Home app", "tap Phone Launcher", "back", "back"], taps(phone)
assert phone.screen == "keep"
phone.keep()

# Android 8, later: the home app at once, and no back button on the new home screen.
phone.switch_off()
assert phone.default == STOCK and phone.remembered
phone.events = []
phone.switch_on()
assert taps(phone) == ["tap Use Phone Launcher as home screen"], taps(phone)
assert phone.screen == "keep"

# A lost tap on Keep.
phone = SimPhone(34, lose_keep=1)
phone.switch_on_and_keep()
assert phone.screen == "home" and taps(phone)[-2:] == ["tap KEEP", "tap KEEP"], taps(phone)

# The tile step: on through the tile (on Android 8 through the settings), then off through the tile.
for api in (26, 34):
    phone = SimPhone(api, remembered=True)
    smoke.step_tile(phone)
    assert phone.default == STOCK and not phone.alias and taps(phone).count("tile") == 2, phone.events
    if api == 26:
        assert "tap Home app" in taps(phone), taps(phone)

# Settling: calm from the start, it takes well under a minute.
phone = SimPhone(34)
before = clock.time()
phone.settle()
assert 15 <= clock.time() - before < 60, clock.time() - before

# The crash dialog of Android 8 has no "Close app".
class CrashPhone(SimPhone):
    def __init__(self):
        super().__init__(26)
        self.dialog = True
    def dump(self):
        clock.sleep(1.0)
        if self.dialog:
            return screen(node("android.widget.TextView", "Phone Launcher has stopped", pkg="android"),
                          node("android.widget.Button", "Open app again", pkg="android", rid="android:id/aerr_restart"))
        return screen(node("android.widget.TextView", "Stock home", pkg="stock.pkg"))
    def sh(self, command, timeout=90):
        if "KEYCODE_BACK" in command:
            self.dialog = False
        return super().sh(command, timeout)

phone = CrashPhone()
assert phone.dismiss_crash_dialog() and "back" in taps(phone) and not any("tap" in e for e in taps(phone)), phone.events
assert not phone.dismiss_crash_dialog()
# Switching off: a lost tap is repeated, and a switch that will not go off fails.
phone = SimPhone(34)
phone.switch_on_and_keep()
phone.events = []
phone.lose_off_taps = 1
phone.switch_off()
assert phone.default == STOCK and len(logs(phone)) == 1 and "attempt 1 of 3" in logs(phone)[0], phone.events
phone = SimPhone(34)
phone.switch_on_and_keep()
phone.lose_off_taps = 9
try:
    phone.switch_off()
    raise AssertionError("a switch that stays on passed as switched off")
except smoke.Failed as error:
    assert "three taps" in str(error), error

# "Isn't responding": wait twice, then close the app. Never for Phone Launcher itself.
def anr(title):
    return screen(node("android.widget.TextView", title, pkg="android"),
                  node("android.widget.Button", "Close app", pkg="android", rid="android:id/aerr_close"),
                  node("android.widget.Button", "Wait", pkg="android", rid="android:id/aerr_wait"))

phone = SimPhone(34)
for _ in range(3):
    phone.dismiss_not_responding(anr("Pixel Launcher isn&apos;t responding"))
assert taps(phone) == ["tap Wait", "tap Wait", "tap Close app"], taps(phone)
phone.dismiss_not_responding(anr("Pixel Launcher isn&apos;t responding"))
assert taps(phone)[-1] == "tap Wait"
try:
    phone.dismiss_not_responding(anr("Phone Launcher isn&apos;t responding"))
    raise AssertionError("an unresponsive Phone Launcher went unnoticed")
except smoke.Failed as error:
    assert "Phone Launcher isn't responding" in str(error), error
phone.dismiss_not_responding(screen(node("android.widget.TextView", "Stock home", pkg="stock.pkg")))
print("switch-on self-test OK")


# The Claude panel as the test reads it.
def panel_screen(conversation, typed="", buttons=(), busy=False, preview=()):
    parts = [n("android.widget.Button", "[700,900][1000,1000]", text="New chat")]
    # Android writes a line break inside a text as a character reference.
    parts.append(n("android.widget.ScrollView", "[40,1000][1040,1600]", children=
                   n("android.widget.TextView", "[40,1000][1040,1600]", text=conversation.replace("\n", "&#10;"))))
    for line in preview:
        parts.append(n("android.widget.TextView", "[60,1620][1000,1680]", text="\u2022 " + line))
    for label in buttons:
        parts.append(n("android.widget.Button", "[60,1700][400,1800]", text=label))
    if busy:
        parts.append(n("android.widget.TextView", "[60,1820][900,1880]", text="Claude is working on it"))
    parts.append(n("android.widget.EditText", "[40,1900][880,2020]", text=typed or smoke.INPUT_HINT))
    parts.append(n("android.widget.ImageButton", "[900,1900][1040,2020]", desc="Send"))
    return tree(n("android.widget.FrameLayout", "[0,0][1080,2400]", children="".join(parts)))

panel = smoke.Panel(panel_screen("tidy up\nHere is a proposal.", buttons=("Apply", "Cancel"), preview=("Move Camera to the dock",)))
assert panel.is_open and panel.apply is not None and panel.cancel is not None and panel.undo is None
assert panel.preview == ["Move Camera to the dock"] and not panel.busy and panel.typed == ""
assert panel.conversation == "tidy up\nHere is a proposal."
assert panel.after("TIDY UP").strip() == "Here is a proposal."
assert panel.after("never said") == ""
panel = smoke.Panel(panel_screen("", typed="half a sent", busy=True))
assert panel.is_open and panel.busy and panel.typed == "half a sent" and panel.apply is None and panel.conversation == ""
panel = smoke.Panel(panel_screen("a\nDone.", buttons=("Undo",)))
assert panel.undo is not None and panel.apply is None and panel.new_chat is not None
# The home screen without the panel, and a text field of another app, are no open panel.
assert not smoke.Panel(tree()).is_open
foreign = n("android.widget.EditText", "[0,0][10,10]", pkg="com.other", text="x") + n("android.widget.ImageButton", "[0,0][10,10]", pkg="com.other", desc="Send")
assert not smoke.Panel(tree(foreign)).is_open
# The last time the user said something counts, not the first.
panel = smoke.Panel(panel_screen("again\nfirst answer\nagain\nsecond answer"))
assert panel.after("again").strip() == "second answer"

# Swiping a notification away, on a made-up shade.
SHELL = "com.android.shell"

class Shade(smoke.Device):
    """A notification shade. lose: swipes that do nothing. slow: seconds Android takes to remove after a swipe.

    full_width: the row goes only when the finger moved more than the screen is wide, as on the
    Android 14 emulator, where a slow finger lifts without speed and the menu behind the row stays
    visible until the row has moved its whole width. edge_ends: a swipe that ends beyond the edge
    of the screen does nothing, for an emulator that would drop such a touch.
    """
    def __init__(self, lose=0, slow=0, stuck=False, late_shade=0, gone_by_itself=False, needs_millis=0, logged="",
                 full_width=False, edge_ends=False):
        super().__init__("/nonexistent")
        self.lose = lose
        self.full_width = full_width
        self.edge_ends = edge_ends
        # What Android's own log holds, and when the screen was last read.
        self.logged = logged
        self.read_at = None
        # A phone so slow that a swipe shorter than this arrives as too few points to count.
        self.needs_millis = needs_millis
        self.millis = []
        self.slow = slow
        self.stuck = stuck
        self.late_shade = late_shade
        self.showing = not gone_by_itself
        self.expanded = False
        self.leaving_at = None
        self.swipes = []
        self.put_back = 0
        self.events = []

    def log(self, text):
        self.events.append(text)

    def tick(self):
        if self.leaving_at is not None and clock.time() >= self.leaving_at:
            self.showing = False
            self.leaving_at = None

    def sh(self, command, timeout=90):
        self.tick()
        if command == "cmd statusbar expand-notifications":
            self.expanded = True
        elif command == "cmd statusbar collapse":
            # Closing the shade while the row is still sliding out puts the notification back.
            if self.leaving_at is not None:
                self.leaving_at = None
                self.put_back += 1
            self.expanded = False
        elif command == "cmd notification list":
            return "0|com.android.shell|2020|smoke_tag|2000\n" if self.showing else ""
        elif command.startswith("date +"):
            return "12-09 05:00:00.000\n"
        elif command.startswith("logcat -d"):
            assert "-t '12-09 05:00:00.000'" in command, command
            return self.logged
        elif command.startswith("input swipe "):
            x1, y1, x2, y2, millis = [int(v) for v in command.split()[2:]]
            # The shade was left alone for a while after it was read.
            assert self.read_at is not None and clock.time() - self.read_at >= smoke.SHADE_REST_SECONDS, command
            self.swipes.append((x1, x2))
            self.millis.append(millis)
            assert y1 == y2 == 610, command
            # Not from the edge of the screen, where a swipe means "back" with gesture navigation.
            assert 60 < x1 < self.width - 60, command
            # Far enough for the row to count as moved, or quick enough to be thrown out.
            counts = (abs(x2 - x1) >= self.width * 0.6 or millis <= 300) and millis >= self.needs_millis
            if self.full_width:
                counts = counts and abs(x2 - x1) > self.width
            if self.edge_ends and not 0 <= x2 < self.width:
                counts = False
            if self.expanded and self.showing and not self.stuck and counts:
                if self.lose > 0:
                    self.lose -= 1
                else:
                    self.leaving_at = clock.time() + self.slow
                    self.tick()
        return ""

    def dump(self):
        self.tick()
        self.read_at = clock.time()
        if not self.expanded or not self.showing:
            return tree()
        if self.late_shade > 0:
            self.late_shade -= 1
            return tree()
        row = n("android.widget.FrameLayout", "[0,500][1080,720]", pkg="com.android.systemui", children=
                n("android.widget.TextView", "[180,580][700,640]", pkg=SHELL, text="Weekly digest"))
        return tree(row)

shade = Shade()
shade.swipe_notification_away("smoke_tag", "Weekly digest")
assert not shade.showing and len(shade.swipes) == 1 and not shade.expanded and shade.put_back == 0
# The first try carries the finger twice the width of the screen, past its right edge.
assert shade.swipes == [(129, 2289)], shade.swipes

# Android 14: a row moved less than its whole width springs back. The first try already moves it further.
shade = Shade(full_width=True)
shade.swipe_notification_away("smoke_tag", "Weekly digest")
assert not shade.showing and len(shade.swipes) == 1 and shade.swipe_repeats == 0, shade.swipes
# The same from the other side, when the first try is lost.
shade = Shade(full_width=True, lose=1)
shade.swipe_notification_away("smoke_tag", "Weekly digest")
assert not shade.showing and shade.swipes == [(129, 2289), (950, -1209)], shade.swipes
# The tries of run 48236681890, which all ended at the edge, fail on this shade as they failed on the Android 14 emulator.
current = smoke.NOTIFICATION_SWIPES
smoke.NOTIFICATION_SWIPES = tuple((origin, 0.995 if origin < 0.5 else 0.005, millis)
                                  for origin, millis in [(0.12, 1500), (0.88, 1500), (0.12, 900), (0.88, 900),
                                                         (0.12, 2500), (0.88, 2500), (0.12, 3500), (0.88, 4500)])
shade = Shade(full_width=True)
try:
    shade.swipe_notification_away("smoke_tag", "Weekly digest")
    raise AssertionError("swipes that end at the edge must not take the row away on this shade")
except smoke.Failed:
    pass
finally:
    smoke.NOTIFICATION_SWIPES = current
assert len(shade.swipes) == 8 and shade.showing, shade.swipes
# An emulator that drops a touch beyond the edge of the screen still gets a try that ends at the edge, as the third.
shade = Shade(edge_ends=True)
shade.swipe_notification_away("smoke_tag", "Weekly digest")
assert not shade.showing and shade.swipes == [(129, 2289), (950, -1209), (129, 1074)], shade.swipes
assert shade.swipe_repeats == 2 and any("went at swipe 3, from x=129 over 1500 ms" in line for line in shade.events), shade.events

# A swipe that does nothing is followed by one from the other side.
shade = Shade(lose=1)
shade.swipe_notification_away("smoke_tag", "Weekly digest")
assert not shade.showing and len(shade.swipes) == 2
assert shade.swipes[1][0] > 900 and shade.swipes[1][1] < 0, shade.swipes

# Android takes its time to remove the notification. The shade stays open until it is gone.
shade = Shade(slow=6)
shade.swipe_notification_away("smoke_tag", "Weekly digest")
assert not shade.showing and len(shade.swipes) == 1 and shade.put_back == 0, (shade.swipes, shade.put_back)

# The shade is not drawn yet when the test first looks.
shade = Shade(late_shade=1)
shade.swipe_notification_away("smoke_tag", "Weekly digest")
assert not shade.showing and len(shade.swipes) == 1

# A notification that is gone already needs no swipe.
shade = Shade(gone_by_itself=True)
shade.swipe_notification_away("smoke_tag", "Weekly digest")
assert shade.swipes == [] and not shade.expanded

# One that will not go fails after every kind of swipe was tried from both sides, with what the shade showed.
shade = Shade(stuck=True)
try:
    shade.swipe_notification_away("smoke_tag", "Weekly digest")
    raise AssertionError("a notification that stays must fail the step")
except smoke.Failed as error:
    assert "could not be swiped away" in str(error) and "Weekly digest" in str(error), str(error)
assert len(shade.swipes) == len(smoke.NOTIFICATION_SWIPES) == 8 and not shade.expanded
assert [start < end for start, end in shade.swipes] == [True, False, True, True, False, False, True, True], shade.swipes
assert shade.millis == [1500, 1500, 1500, 2500, 2500, 1500, 3500, 900], shade.millis
# Every try starts near a side and crosses most of the width: the row has to end far from its place.
assert [start for start, _ in shade.swipes] == [129, 950, 129, 129, 950, 950, 129, 129], shade.swipes
assert all(abs(end - start) >= shade.width * 0.75 for start, end in shade.swipes), shade.swipes
# Six tries end beyond the edge, at least twice the width from where they start, and two end at the edge.
beyond = [(start, end) for start, end in shade.swipes if not 0 <= end < shade.width]
assert len(beyond) == 6 and all(abs(end - start) >= shade.width * 1.99 for start, end in beyond), beyond
assert [(start, end) for start, end in shade.swipes if 0 <= end < shade.width] == [(129, 1074), (950, 5)], shade.swipes
# Both sides get a try beyond the edge within the first two.
assert shade.swipes[0][1] > shade.width and shade.swipes[1][1] < 0, shade.swipes
# Each try that did nothing says where the finger went, what the row did and what Android's log said.
stayed = [line for line in shade.events if "left the notification" in line]
assert len(stayed) == 8 and all("its row lies where it was" in line and "Weekly digest" in line for line in stayed), stayed
assert "from x=129 to x=2289 over 1500 ms" in stayed[0] and "from x=950 to x=-1209 over 1500 ms" in stayed[1], stayed[:2]
assert all(line.endswith("Android's log names no cause") for line in stayed), stayed[0]
# Lines of Android's log that may explain a swipe that did nothing are passed on, and other lines are not.
shade = Shade(lose=1, logged=(
    "12-09 05:00:01.100 I/Choreographer( 900): Skipped 47 frames!  The application may be doing too much work on its main thread.\n"
    "12-09 05:00:01.200 D/WifiService( 500): scan results\n"
    "12-09 05:00:01.300 W/InputDispatcher( 500): Dropping event because the window is gone\n"))
shade.swipe_notification_away("smoke_tag", "Weekly digest")
stayed = [line for line in shade.events if "left the notification" in line]
assert len(stayed) == 1 and "Android's log meanwhile: " in stayed[0], stayed
assert "Skipped 47 frames" in stayed[0] and "Dropping event" in stayed[0] and "WifiService" not in stayed[0], stayed[0]

# Three lost swipes in a row are still survived.
shade = Shade(lose=3)
shade.swipe_notification_away("smoke_tag", "Weekly digest")
assert not shade.showing and len(shade.swipes) == 4
assert shade.swipe_repeats == 3 and any("went at swipe 4" in line for line in shade.events), shade.events

# Every try is slow enough for the row to follow the finger, and none takes its start from the title.
assert all(millis >= 800 and isinstance(origin, float) for origin, _, millis in smoke.NOTIFICATION_SWIPES)
# A phone that needs a slower swipe than the first ones gets one, and the summary can say how many did nothing.
shade = Shade(needs_millis=3000)
shade.swipe_notification_away("smoke_tag", "Weekly digest")
assert not shade.showing and shade.millis == [1500, 1500, 1500, 2500, 2500, 1500, 3500] and shade.swipe_repeats == 6, (shade.millis, shade.swipe_repeats)
assert sum("left the notification" in line for line in shade.events) == 6, shade.events
# One swipe that works is not counted and not logged.
shade = Shade()
shade.swipe_notification_away("smoke_tag", "Weekly digest")
assert shade.swipe_repeats == 0 and shade.events == [] and shade.millis == [1500], (shade.events, shade.millis)
# The banner of a new notification is waited out before the shade opens.
started = clock.time()
shade = Shade()
shade.swipe_notification_away("smoke_tag", "Weekly digest")
assert clock.time() - started >= smoke.HEADS_UP_SECONDS

# Lines of the device's log, and how often Android rebuilt the app's screens.
class Logged(smoke.Device):
    def __init__(self, text):
        super().__init__("/nonexistent")
        self.text = text
        self.asked = []

    def sh(self, command, timeout=90):
        self.asked.append(command)
        if command.startswith("date "):
            return "12-08 22:38:07.000\n"
        return self.text

device_log = "\n".join([
    "12-08 22:38:08.100 I/ActivityThread( 4321): Relaunch all activities: handleApplicationInfoChanged",
    "12-08 22:38:08.300 W/PhoneLauncher( 4321): cannot set the wallpaper",
    "12-08 22:38:09.000 I/chatty  ( 1000): uid=1000 system_server expire 4 lines",
    "12-08 22:38:10.500 I/ActivityThread( 4321): Relaunch all activities: handleApplicationInfoChanged",
])
device = Logged(device_log)
since = device.clock()
assert since == "12-08 22:38:07.000"
assert device.rebuilds_since(since) == 2
found = device.log_since(since, r"PhoneLauncher|Relaunch all activities")
assert len(found) == 3 and "cannot set the wallpaper" in found[1], found
assert any("-t '12-08 22:38:07.000'" in command for command in device.asked), device.asked
assert Logged("").rebuilds_since(since) == 0
assert len(Logged("\n".join(["x PhoneLauncher y"] * 90)).log_since(since, "PhoneLauncher")) == 40

class Broken(smoke.Device):
    def __init__(self):
        super().__init__("/nonexistent")
    def sh(self, command, timeout=90):
        raise RuntimeError("adb went away")

assert Broken().log_since(since, "anything") == []
print("notification and panel self-test OK")


# Drags, on a made-up phone whose long press comes late the way it does on a busy emulator.
class DragPhone(smoke.Device):
    """late: drags whose long press comes too late, so the move opens the notifications and moves nothing.
    astray: drags that drop the item one row too low."""
    def __init__(self, late=0, astray=0, in_list=()):
        super().__init__("/nonexistent")
        self.late = late
        self.astray = astray
        self.icons = {"Maps": (405, 612), "Photos": (663, 612)}
        self.in_list = list(in_list)
        self.list_open = False
        self.shade = False
        self.drags = []
        self.events = []

    def log(self, text):
        self.events.append(text)

    def sh(self, command, timeout=90):
        if command == "cmd statusbar collapse":
            self.shade = False
        elif command == "input keyevent KEYCODE_HOME":
            self.list_open = False
        elif command.startswith("input swipe ") and not self.shade:
            # The swipe up from the dock.
            self.list_open = True
        return ""

    def drag(self, start, end, hold=smoke.DRAG_HOLD):
        self.drags.append((start, end, hold))
        if self.late > 0:
            self.late -= 1
            self.shade = True
            return
        if self.list_open:
            name = next(name for name, at in self.listed() if smoke.distance(at, start) < 12)
            self.in_list.remove(name)
            self.list_open = False
        else:
            name = next(name for name, at in self.icons.items() if smoke.distance(at, start) < 12)
        if self.astray > 0:
            self.astray -= 1
            end = (end[0], end[1] + 315)
        self.icons[name] = end

    def listed(self):
        return [(name, (150 + 259 * index, 436)) for index, name in enumerate(self.in_list)]

    def dump(self):
        if self.shade:
            row = n("android.widget.FrameLayout", "[0,500][1080,720]", pkg="com.android.systemui", children=
                    n("android.widget.TextView", "[180,580][700,640]", pkg="com.android.systemui", text="Internet"))
            nodes = []
            for element in ET.fromstring(f'<hierarchy rotation="0">{row}</hierarchy>').findall("node"):
                nodes.extend(smoke.Node(element, None).walk())
            return nodes
        icons = "".join(icon(name, f"[{x - 129},{y - 157}][{x + 130},{y + 158}]") for name, (x, y) in self.icons.items())
        pages = n("android.view.ViewGroup", "[0,140][1080,2030]", children=
                  n("android.view.ViewGroup", "[0,140][1080,2030]", children=icons))
        extra = ""
        if self.list_open:
            extra = n("android.widget.LinearLayout", "[0,0][1080,2400]", children=
                      n("android.widget.EditText", "[42,160][1038,286]", text="Search apps") +
                      n("android.widget.GridView", "[0,300][1080,2337]", children="".join(
                          icon(name, f"[{x - 129},{y - 126}][{x + 130},{y + 126}]") for name, (x, y) in self.listed())))
        layer = n("android.widget.FrameLayout", "[0,0][1080,2400]", children=pages + dock + extra)
        content = n("android.widget.FrameLayout", "[0,0][1080,2400]", rid="android:id/content", children=layer)
        nodes = []
        for element in ET.fromstring(f'<hierarchy rotation="0">{content}</hierarchy>').findall("node"):
            nodes.extend(smoke.Node(element, None).walk())
        return nodes

def move(phone, name, target):
    def plan():
        home = phone.go_home()
        return home.page_icon(name).center(), target
    return phone.drag_until(
        plan, lambda h: h if h.page_icon(name) is not None and h.page_icon(name).contains(target) else None,
        f"{name} in its new cell")

# A drag that works is done once, with the usual hold.
phone = DragPhone()
home = move(phone, "Maps", (405, 1242))
assert home.page_icon("Maps").contains((405, 1242))
assert len(phone.drags) == 1 and phone.drags[0][2] == smoke.DRAG_HOLD and phone.drag_repeats == 0
assert not any("did not arrive" in line for line in phone.events), phone.events

# A long press that comes late: the notifications are closed again and the drag is repeated, holding longer.
phone = DragPhone(late=1)
home = move(phone, "Maps", (405, 1242))
assert home.page_icon("Maps").contains((405, 1242)) and not phone.shade
assert len(phone.drags) == 2 and phone.drags[1][2] > phone.drags[0][2], phone.drags
assert phone.drags[0][0] == phone.drags[1][0], "the repeat starts where the first try did"
assert phone.drag_repeats == 1
assert sum("did not arrive" in line for line in phone.events) == 1, phone.events

# Twice late is still survived, the third try holds longest.
phone = DragPhone(late=2)
move(phone, "Maps", (405, 1242))
assert [round(hold, 1) for _, _, hold in phone.drags] == [1.2, 2.0, 2.8], phone.drags
assert phone.drag_repeats == 2

# A drag that never starts fails the step, with what was on the screen.
phone = DragPhone(late=99)
try:
    move(phone, "Maps", (405, 1242))
    raise AssertionError("a drag that never starts must fail the step")
except smoke.Failed as error:
    assert "Maps in its new cell" in str(error) and "Internet" in str(error), str(error)
assert len(phone.drags) == smoke.DRAG_TRIES

# An item dropped in the wrong cell is a fault of the launcher. It is not dragged to the right one quietly.
phone = DragPhone(astray=1)
try:
    move(phone, "Maps", (405, 1242))
    raise AssertionError("a drop in the wrong cell must fail the step")
except smoke.Failed as error:
    assert "ended in the wrong place" in str(error) and "(405, 612)" in str(error), str(error)
assert len(phone.drags) == 1, phone.drags

# A run in which many drags need a repeat fails, even though each of them arrives in the end.
phone = DragPhone()
targets = [(405, 1242), (405, 927), (405, 1557), (405, 612), (405, 1242)]
try:
    for target in targets:
        phone.late = 1
        move(phone, "Maps", target)
    raise AssertionError("more late long presses than allowed must fail the run")
except smoke.Failed as error:
    assert "did not start at the first try" in str(error), str(error)
assert phone.drag_repeats == smoke.MAX_DRAG_REPEATS + 1

# Out of the app list: a repeat opens the list again and takes the same app, not the next one.
phone = DragPhone(late=1, in_list=["Calendar", "Clock", "Camera"])
taken = {"Maps", "Photos", "Phone", "Chrome"}
added = phone.add_from_list((405, 1242), taken)
assert added == "Calendar" and "Calendar" in phone.icons and phone.in_list == ["Clock", "Camera"], (added, phone.in_list)
assert len(phone.drags) == 2 and phone.drags[0][0] == phone.drags[1][0], phone.drags
taken.add(added)
assert phone.add_from_list((663, 1242), taken) == "Clock"
assert len(phone.drags) == 3

# A drop that only shows once the notifications are closed again counts as arrived, without a second drag.
class SlowPhone(DragPhone):
    def drag(self, start, end, hold=smoke.DRAG_HOLD):
        super().drag(start, end, hold)
        self.shade = True

phone = SlowPhone()
home = move(phone, "Maps", (405, 1242))
assert home.page_icon("Maps").contains((405, 1242)) and len(phone.drags) == 1 and phone.drag_repeats == 0

# The summary names repeated drags, so a run that needed them does not look like one that did not.
assert "drag_repeats" in open(smoke.__file__, encoding="utf-8").read().split("===== SUMMARY =====")[0].split("results = []")[1]
print("drag self-test OK")

# Telling a rebuilt home screen from the one before, on made-up answers of Android.
TOP = """TASK 10159:io.github.lukas0923xcv.phonelauncher.debug id=7 userId=0
  ACTIVITY io.github.lukas0923xcv.phonelauncher.debug/io.github.lukas0923xcv.phonelauncher.HomeAlias 3a8f21c pid=4321
    Local Activity {instance} State:
      mResumed=true mStopped=false mFinished=false
      mChangingConfigurations=false
    Local FragmentActivity 77aa11 State:
"""
OTHER_APP = """TASK 10100:com.android.settings id=9 userId=0
  ACTIVITY com.android.settings/.Settings 5b1c2d3 pid=999
    Local Activity 1111111 State:
      mResumed=false
"""

class Themed(smoke.Device):
    """A phone that rebuilds the home screen some looks after the dark theme was switched, or never."""
    def __init__(self, night="no", rebuild_after=2, top=TOP, answers=True):
        super().__init__("/nonexistent")
        self.night = night
        self.rebuild_after = rebuild_after
        self.top = top
        self.answers = answers
        self.instance = 0xabc100
        self.looks_left = None
        self.events = []
        self.switched = []

    def log(self, text):
        self.events.append(text)

    def sh(self, command, timeout=90):
        if command == "cmd uimode night":
            return f"Night mode: {self.night}\n" if self.answers else "Unknown command\n"
        if command.startswith("cmd uimode night "):
            wanted = command.split()[-1]
            self.switched.append(wanted)
            if wanted != self.night and self.rebuild_after is not None:
                self.looks_left = self.rebuild_after
            self.night = wanted
            return ""
        if command == "dumpsys activity top":
            if self.looks_left is not None:
                self.looks_left -= 1
                if self.looks_left <= 0:
                    self.looks_left = None
                    self.instance += 1
            return OTHER_APP + self.top.replace("{instance}", format(self.instance, "x"))
        return ""

phone = Themed()
assert phone.night_mode() == "no" and Themed(night="yes").night_mode() == "yes" and Themed(night="auto").night_mode() == "auto"
assert Themed(answers=False).night_mode() == ""
# The object of this launcher's home screen, not the one of another app in the list.
assert phone.home_instance() == "abc100", phone.home_instance()
assert Themed(top=TOP.replace(".HomeAlias", ".home.HomeActivity")).home_instance() == "abc100"
# Another screen of the launcher on top, or none at all, is no home screen.
assert Themed(top=TOP.replace(".HomeAlias", ".settings.SettingsActivity")).home_instance() == ""
assert Themed(top="").home_instance() == ""
assert Themed(top=TOP.replace("phonelauncher.debug/", "otherlauncher/")).home_instance() == ""

# The switch is followed until the new screen is there.
phone = Themed(rebuild_after=3)
assert phone.rebuild_home("yes") == "abc101" and phone.switched == ["yes"]
assert any("abc100 became abc101" in line for line in phone.events), phone.events
assert phone.rebuild_home("no") == "abc102" and phone.switched == ["yes", "no"]
# A phone that does not rebuild fails the step and does not hang.
phone = Themed(rebuild_after=None)
try:
    phone.rebuild_home("yes")
    raise AssertionError("a home screen that stays the same object must fail the step")
except smoke.Failed as error:
    assert "did not build the home screen anew" in str(error), str(error)
# Switching to the theme that is on already rebuilds nothing, which fails as well.
phone = Themed(night="yes")
try:
    phone.rebuild_home("yes")
    raise AssertionError("no rebuild must fail the step")
except smoke.Failed:
    pass
# Without a home screen on top there is nothing to compare with.
phone = Themed(top="")
try:
    phone.rebuild_home("yes")
    raise AssertionError("an unknown home screen must fail the step")
except smoke.Failed as error:
    assert "does not tell" in str(error) and phone.switched == [], str(error)
print("rebuild self-test OK")

# The Claude steps about arranging and focus times, on a made-up launcher that keeps a home
# screen, a chat and a history, and describes itself to Claude in the launcher's own words.
import collections
import copy

fake_claude = smoke.fake_claude
QUEUED = "Queued. The user sees it in a preview and applies it."


class MadeUpLauncher(smoke.Device):
    """
    What the launcher does with a request, as far as these steps look. The flaws it can be given
    are the ones the steps are there to catch: shows_hidden (a folder shows an app a focus time
    hides), keeps_folder (a folder stays though all of it is hidden), pushes (a new icon takes the
    cell of one that was there), one_step_back (two steps back in one go undo only one).
    """
    def __init__(self, shows_hidden=False, keeps_folder=False, pushes=False, one_step_back=False, hour="23"):
        super().__init__("/nonexistent")
        self.shows_hidden, self.keeps_folder, self.pushes, self.one_step_back = shows_hidden, keeps_folder, pushes, one_step_back
        self.hour = hour
        self.installed = ["Calendar", "Camera", "Chrome", "Clock", "Maps", "Phone", "Photos"]
        self.items = [{"name": "Maps", "cell": (1, 1)}, {"name": "Photos", "cell": (2, 1)}]
        self.dock = ["Phone", "Chrome"]
        self.focus = []
        self.history = []
        self.exchanges = []
        self.lines = []
        self.preview = []
        self.pending = []
        self.typed = ""
        self.panel = False
        self.open = None
        self.ids = 0
        self.script = collections.deque()
        self.problems = []
        self.events = []
        self.shots = []
        self.undoable = False
        self.chats = []
        self.previews = []

    # The stand-in for Claude, as the steps use it.
    def need(self):
        self.script.clear()
        self.chats = []
        return self

    def expect(self, *answers):
        self.script.extend(answers)

    def check(self):
        problems, self.problems = self.problems, []
        if problems:
            raise smoke.Failed("the stand-in for Claude refused or missed something: " + "; ".join(problems))

    def log(self, text):
        self.events.append(text)

    def shot(self, name):
        self.shots.append(name)

    # What is on the screen.
    def hidden(self):
        return {name for entry in self.focus for name in entry["apps"]}

    def box(self, cell):
        col, row = cell
        return f"[{21 + 259 * col},{140 + 315 * row}][{280 + 259 * col},{455 + 315 * row}]"

    def shown_in(self, item):
        return [name for name in item["children"] if self.shows_hidden or name not in self.hidden()]

    def visible(self, item):
        if "children" not in item:
            return item["name"] not in self.hidden()
        return self.keeps_folder or any(name not in self.hidden() for name in item["children"])

    def dump(self):
        icons = "".join(icon(item["name"], self.box(item["cell"])) for item in self.items if self.visible(item))
        made_page = n("android.view.ViewGroup", "[0,140][1080,2030]", children=icons)
        made_dock = n("android.view.ViewGroup", "[21,2100][1059,2310]", children="".join(
            icon(name, f"[{21 + 259 * slot},2100][{280 + 259 * slot},2310]") for slot, name in enumerate(self.dock)))
        parts = [n("android.view.ViewGroup", "[0,140][1080,2030]", children=made_page), made_dock,
                 n("android.widget.TextView", "[60,2040][1020,2090]", text="Ask Claude")]
        if self.open is not None:
            folder = next(item for item in self.items if item["name"] == self.open)
            parts.append(n("android.widget.FrameLayout", "[0,0][1080,2400]", children="".join(
                icon(name, f"[{200 + 220 * index},900][{400 + 220 * index},1150]") for index, name in enumerate(self.shown_in(folder)))))
        if self.panel:
            inside = [n("android.widget.Button", "[700,900][1000,1000]", text="New chat"),
                      n("android.widget.ScrollView", "[40,1000][1040,1600]", children=n(
                          "android.widget.TextView", "[40,1000][1040,1600]", text="\n\n".join(self.lines).replace("\n", "&#10;")))]
            inside += [n("android.widget.TextView", "[60,1620][1000,1680]", text="• " + line) for line in self.preview]
            if self.pending:
                inside += [n("android.widget.Button", "[60,1700][400,1800]", text="Apply"),
                           n("android.widget.Button", "[420,1700][760,1800]", text="Cancel")]
            elif self.undoable:
                inside.append(n("android.widget.Button", "[60,1700][400,1800]", text="Undo"))
            inside += [n("android.widget.EditText", "[40,1900][880,2020]", text=self.typed or smoke.INPUT_HINT),
                       n("android.widget.ImageButton", "[900,1900][1040,2020]", desc="Send")]
            parts.append(n("android.widget.FrameLayout", "[0,0][1080,2400]", children="".join(inside)))
        layer = n("android.widget.FrameLayout", "[0,0][1080,2400]", children="".join(parts))
        content = n("android.widget.FrameLayout", "[0,0][1080,2400]", rid="android:id/content", children=layer)
        nodes = []
        for element in ET.fromstring(f'<hierarchy rotation="0">{content}</hierarchy>').findall("node"):
            nodes.extend(smoke.Node(element, None).walk())
        return nodes

    def sh(self, command, timeout=90):
        if command in ("input keyevent KEYCODE_HOME", "input keyevent KEYCODE_BACK"):
            self.panel, self.open = False, None
        elif command == "date +%H":
            return self.hour + "\n"
        elif command.startswith("input text '"):
            self.typed += command[len("input text '"):-1].replace("%s", " ")
        elif command.startswith("input keyevent KEYCODE_DEL"):
            self.typed = self.typed[:max(0, len(self.typed) - command.count("KEYCODE_DEL"))]
        return ""

    def tap(self, target):
        if not isinstance(target, smoke.Node):
            return
        if target.text == "Ask Claude":
            self.panel = True
        elif target.text == "New chat":
            self.lines, self.exchanges, self.preview, self.pending = [], [], [], []
        elif target.desc == "Send":
            self.send()
        elif target.text == "Apply":
            self.apply()
        elif target.text == "Undo":
            self.items, self.focus = self.history.pop()
            self.undoable = False
            self.lines.append("Taken back.")
        elif any(item["name"] == target.desc and "children" in item for item in self.items):
            self.open = target.desc

    # What Claude is told.
    def state(self):
        self.refs = {}
        out = ["Now: Wednesday 2026-12-09 05:00", "Phone language: English",
               "Grid: 4 columns x 6 rows per page, 4 dock slots. A position is x,y.", "", "Home screen:", "Page 1:"]
        number = 0

        def ref_of(name):
            nonlocal number
            number += 1
            self.refs[f"i{number}"] = name
            return f"i{number}"

        for item in sorted(self.items, key=lambda item: (item["cell"][1], item["cell"][0])):
            place = f"at {item['cell'][0]},{item['cell'][1]}"
            if "children" in item:
                number += 1
                inside = ", ".join(f'{ref_of(name)} "{name}"' for name in item["children"])
                out.append(f'  i{number - len(item["children"])} folder "{item["name"]}" containing: {inside} {place}')
            else:
                out.append(f'  {ref_of(item["name"])} app "{item["name"]}" (a{self.installed.index(item["name"])}) {place}')
        out.append("Dock:")
        for slot, name in enumerate(self.dock):
            out.append(f'  {ref_of(name)} app "{name}" (a{self.installed.index(name)}) in slot {slot}')
        out += ["", "Installed apps (refs a...; apps on the home screen also have i-refs above):"]
        for index, name in enumerate(self.installed):
            self.refs[f"a{index}"] = name
            out.append(f'  a{index} "{name}"')
        out += ["", "Launcher settings: icon size 56 (40-72), app names on.", "", "Notification rules:", "  none", "Focus times:"]
        if not self.focus:
            out.append("  none")
        for entry in self.focus:
            apps = ", ".join("com." + name.lower() for name in entry["apps"])
            out.append(f'  f{entry["id"]} "{entry["name"]}" {entry["time"]} days [1, 2, 3, 4, 5, 6, 7] on, apps: {apps}')
        return "\n".join(out) + "\n"

    def send(self):
        words, self.typed = self.typed, ""
        self.lines.append(words)
        first = ""
        if self.exchanges:
            first = "Earlier in this chat, oldest first. Refs from back then may be out of date.\n"
            for said, reply, notes in self.exchanges:
                first += f"User: {said}\nYou: {reply}\n" + "".join(f"({note})\n" for note in notes) + "\n"
        first += "Current state of the phone:\n" + self.state() + "\nThe user's request: " + words
        messages = [{"role": "user", "content": first}]
        actions, reply = [], ""
        for _ in range(6):
            if not self.script:
                self.problems.append("no answer was scripted for a request")
                break
            answer = self.script.popleft()
            tools = [{"name": name} for name in ("arrange_home", "set_focus_time", "undo_last_change", "use_stronger_model")]
            request = fake_claude.Request({}, {"model": fake_claude.FAST, "messages": messages, "tools": tools})
            self.chats.append(request)
            if callable(answer):
                try:
                    answer = answer(request)
                except AssertionError as error:
                    self.problems.append(str(error))
                    break
            if not answer.calls:
                reply = answer.words
                break
            results = [{"type": "tool_result", "tool_use_id": f"t{index}", "content": self.handle(name, arguments, actions)}
                       for index, (name, arguments) in enumerate(answer.calls)]
            messages = messages + [{"role": "assistant", "content": []}, {"role": "user", "content": results}]
        if reply:
            self.lines.append(reply)
        self.exchanges.append((words, reply, []))
        self.pending = actions
        self.preview = [text for text, _ in actions]
        self.previews.append(self.preview)
        self.undoable = False

    def handle(self, name, arguments, actions):
        if name == "arrange_home":
            entries = [entry for entries in arguments.get("pages", []) for entry in entries]
            unknown = [ref for entry in entries for ref in ([entry] if isinstance(entry, str) else entry["apps"]) if ref not in self.refs]
            if unknown:
                return "Unknown refs: " + ", ".join(unknown)
            made = [{"name": self.refs[entry]} if isinstance(entry, str)
                    else {"name": entry["folder"], "children": [self.refs[ref] for ref in entry["apps"]]} for entry in entries]
            actions.append((f"Rearrange the home screen: {arguments['summary']}", lambda: self.arrange(made)))
        elif name == "set_focus_time":
            apps = [self.refs[ref] for ref in arguments["apps"] if ref in self.refs]
            if not apps:
                return "No known app refs. A focus time needs at least one app."
            self.ids += 1
            entry = {"id": self.ids, "name": arguments["name"], "time": f"{arguments['start']}-{arguments['end']}", "apps": apps}
            plural = "app" if len(apps) == 1 else "apps"
            actions.append((f"Focus time {entry['name']}, {entry['time']}, hides {len(apps)} {plural}", lambda: self.focus.append(entry)))
        elif name == "undo_last_change":
            if not self.history:
                return "There is nothing to undo."
            actions.append(("Take back the last change", None))
        else:
            return "Unknown tool."
        return QUEUED

    def free_cell(self):
        taken = {item["cell"] for item in self.items}
        return next((col, row) for row in range(6) for col in range(4) if (col, row) not in taken)

    def arrange(self, made):
        for item in made:
            if self.pushes:
                first = self.items[0]
                item["cell"], first["cell"] = first["cell"], self.free_cell()
            else:
                item["cell"] = self.free_cell()
            self.items.append(item)

    def apply(self):
        actions, self.pending, self.preview = self.pending, [], []
        self.undoable = any(run is not None for _, run in actions)
        if self.undoable:
            self.history.append(copy.deepcopy((self.items, self.focus)))
        back = 0
        for _, run in actions:
            if run is not None:
                run()
            elif self.history and not (self.one_step_back and back):
                self.items, self.focus = self.history.pop()
                back += 1
        self.lines.append("Done.")
        self.exchanges[-1][2].append("The user applied the proposal.")
        if self.open is not None and not any(item["name"] == self.open for item in self.items):
            self.open = None


phone = MadeUpLauncher()
smoke.step_claude_focus_folder(phone, phone)
assert phone.items == [{"name": "Maps", "cell": (1, 1)}, {"name": "Photos", "cell": (2, 1)}], phone.items
assert phone.focus == [] and phone.history == [] and not phone.script and not phone.problems
assert phone.shots == ["claude-folder-made", "claude-folder-half-hidden", "claude-folder-hidden"], phone.shots
assert phone.lines.count("Done.") == 5 and phone.lines[-1] == "Nothing is left of it.", phone.lines
# The focus times ran around the hour of the made-up clock, across midnight.
assert phone.previews[1] == ["Focus time First, 21:00-02:00, hides 1 app"], phone.previews
assert phone.previews[4] == ["Take back the last change", "Take back the last change"], phone.previews
assert MadeUpLauncher(hour="").sh("date +%H") == "\n"

# Each flaw the step is there to catch fails it, with words that say which.
for flaw, words in (("shows_hidden", "it should show Camera alone"), ("keeps_folder", "without the folder Pair"),
                    ("pushes", "still the new folder moved what was there"), ("one_step_back", "without the folder Pair")):
    phone = MadeUpLauncher(**{flaw: True})
    try:
        smoke.step_claude_focus_folder(phone, phone)
        raise AssertionError(f"a launcher with the flaw '{flaw}' passed the step")
    except smoke.Failed as error:
        assert words in str(error), (flaw, str(error))

# The request for one more app, on the same launcher: Apply, nothing else moves, Undo with the panel's button.
phone = MadeUpLauncher()
smoke.step_claude_request(phone, phone)
assert phone.items == [{"name": "Maps", "cell": (1, 1)}, {"name": "Photos", "cell": (2, 1)}], phone.items
assert phone.lines[-2:] == ["Done.", "Taken back."] and phone.history == [], phone.lines
assert phone.previews == [["Rearrange the home screen: Calendar on the first page"]], phone.previews
phone = MadeUpLauncher(pushes=True)
try:
    smoke.step_claude_request(phone, phone)
    raise AssertionError("a launcher that pushes an icon away for a new one passed the step")
except smoke.Failed as error:
    assert "still the new app moved what was there" in str(error) and "Maps" in str(error), str(error)

# A failed step left a word in the input field, which keeps it through New chat. Run 48255362785
# on Android 16 lost seven steps to that. The next step deletes it first and says so.
phone = MadeUpLauncher()
phone.typed = "Test"
smoke.step_claude_request(phone, phone)
assert any("words left in the input field: 'Test'" in e for e in phone.events), phone.events
assert phone.typed == "" and phone.lines[-2:] == ["Done.", "Taken back."], (phone.typed, phone.lines)
assert not any("Test" in line for line in phone.lines), phone.lines
phone = MadeUpLauncher()
smoke.step_claude_request(phone, phone)
assert not any("words left" in e for e in phone.events), phone.events

# Reading the launcher's description of the phone.
told = MadeUpLauncher()
told.items.append({"name": "Pair", "children": ["Calendar", "Camera"], "cell": (0, 0)})
state = "Earlier in this chat.\n  a9 \"Ghost\"\n\nCurrent state of the phone:\n" + told.state() + "\nThe user's request: tidy up"
assert smoke.installed_apps(state)[:2] == [("a0", "Calendar"), ("a1", "Camera")] and len(smoke.installed_apps(state)) == 7
assert smoke.folder_children(state, "Pair") == [("i2", "Calendar"), ("i3", "Camera")], smoke.folder_children(state, "Pair")
assert smoke.folder_children(state, "Other") is None
# Clock is the only app that is neither on a page, in the dock nor in a folder.
assert smoke.unplaced_apps(state, {"Maps", "Photos", "Phone", "Chrome", "Pair"}) == [("a3", "Clock")], smoke.unplaced_apps(state, set())
assert smoke.unplaced_apps(state, set()) == [("a3", "Clock")]
before = {"page": [("Maps", (1, 1, 2, 2))], "dock": ["Phone"], "widgets": []}
assert smoke.moved_by(before, {"page": [("Maps", (1, 1, 2, 2)), ("New", (0, 0, 1, 1))], "dock": ["Phone"], "widgets": []}, "New") == []
assert len(smoke.moved_by(before, {"page": [("Maps", (3, 3, 4, 4)), ("New", (1, 1, 2, 2))], "dock": ["Chrome"], "widgets": []}, "New")) == 2

print("made-up launcher self-test OK")

# Pictures: the panel's button and previews, and Android's photo picker in its different forms.
def screen_of(*parts):
    root = ET.fromstring(f'<hierarchy rotation="0">{"".join(parts)}</hierarchy>')
    nodes = []
    for element in root.findall("node"):
        nodes.extend(smoke.Node(element, None).walk())
    return nodes

def picture_panel(previews):
    parts = [n("android.widget.Button", "[700,900][1000,1000]", text="New chat"),
             n("android.widget.ScrollView", "[40,1000][1040,1600]", children=n("android.widget.TextView", "[40,1000][1040,1600]", text="hi"))]
    for i in range(previews):
        parts.append(n("android.widget.ImageView", f"[{40 + i * 170},1700][{190 + i * 170},1850]", desc="Remove this picture", clickable="true"))
    parts.append(n("android.widget.ImageButton", "[0,1900][120,2020]", desc="Attach a picture"))
    parts.append(n("android.widget.EditText", "[120,1900][880,2020]", text=smoke.INPUT_HINT))
    parts.append(n("android.widget.ImageButton", "[900,1900][1040,2020]", desc="Send"))
    return smoke.Panel(tree(n("android.widget.FrameLayout", "[0,0][1080,2400]", children="".join(parts))))

with_two = picture_panel(2)
assert with_two.is_open and with_two.attach is not None and len(with_two.pictures) == 2
assert with_two.pictures[0].box[0] < with_two.pictures[1].box[0]
assert picture_panel(0).pictures == [] and smoke.Panel(tree()).attach is None

MEDIA = "com.google.android.providers.media.module"
# Android 13 and 14: a cell names the photo, its picture sits inside it.
old_picker = screen_of(n("android.widget.FrameLayout", "[0,0][1080,2400]", pkg=MEDIA, children=
    n("android.widget.TextView", "[0,200][540,300]", pkg=MEDIA, desc="Photos", text="Photos") +
    n("android.widget.TextView", "[540,200][1080,300]", pkg=MEDIA, desc="Albums", text="Albums") +
    n("android.widget.TextView", "[40,320][400,380]", pkg=MEDIA, text="Today") +
    n("android.widget.FrameLayout", "[362,400][718,756]", pkg=MEDIA, desc="Photo taken on Jun 12, 2026", clickable="true", children=
      n("android.widget.ImageView", "[366,404][714,752]", pkg=MEDIA)) +
    n("android.widget.FrameLayout", "[0,400][356,756]", pkg=MEDIA, desc="Photo taken on Dec 9, 2026", clickable="true", children=
      n("android.widget.ImageView", "[4,404][352,752]", pkg=MEDIA)) +
    n("android.widget.FrameLayout", "[0,762][356,1118]", pkg=MEDIA, desc="Photo taken on Jun 11, 2026", clickable="true", children=
      n("android.widget.ImageView", "[4,766][352,1114]", pkg=MEDIA))))
cells = smoke.photo_cells(old_picker, 1080)
assert [c.desc for c in cells] == ["Photo taken on Dec 9, 2026", "Photo taken on Jun 12, 2026", "Photo taken on Jun 11, 2026"], [c.desc for c in cells]

# Android 15 and 16: one drawn element per photo, in another package, next to buttons that are no photos.
NEW = "com.android.photopicker"
new_picker = screen_of(n("android.view.View", "[0,0][1080,2400]", pkg=NEW, children=
    n("android.view.View", "[940,120][1060,240]", pkg=NEW, desc="Profile", clickable="true") +
    n("android.view.View", "[0,260][1080,2300]", pkg=NEW, desc="Photos grid") +
    n("android.view.View", "[2,300][268,566]", pkg=NEW, desc="Photo, 9 Dec 2026", clickable="true") +
    n("android.view.View", "[272,300][538,566]", pkg=NEW, desc="Photo, 12 Jun 2026", clickable="true") +
    n("android.widget.Button", "[700,2300][1040,2380]", pkg=NEW, text="Done")))
cells = smoke.photo_cells(new_picker, 1080)
assert [c.desc for c in cells] == ["Photo, 9 Dec 2026", "Photo, 12 Jun 2026"], [c.desc for c in cells]

# The files app as the way out: plain pictures without words. The launcher's own previews never count.
DOCS = "com.google.android.documentsui"
files = screen_of(n("android.widget.FrameLayout", "[0,0][1080,2400]", pkg=DOCS, children=
    n("android.widget.ImageView", "[20,400][520,900]", pkg=DOCS) +
    n("android.widget.TextView", "[20,910][520,960]", pkg=DOCS, text="smoke_orange.png")) +
    n("android.widget.ImageView", "[40,1700][190,1850]", desc="Remove this picture"))
cells = smoke.photo_cells(files, 1080)
assert len(cells) == 1 and cells[0].pkg == DOCS
assert smoke.photo_cells(tree(), 1080) == []

class Picker(smoke.Device):
    """Android's photo picker on a made-up phone. confirm: it wants a tap on Done after the photo."""
    def __init__(self, screen, confirm=False, late=0):
        super().__init__("/nonexistent")
        self.screen = screen
        self.confirm = confirm
        self.late = late
        self.taps = []
        self.chosen = False
        self.events = []
    def log(self, text):
        self.events.append(text)
    def shot(self, name):
        self.events.append("shot " + name)
    def sh(self, command, timeout=90):
        if command.startswith("input tap "):
            self.taps.append(tuple(int(v) for v in command.split()[2:]))
        return ""
    def dump(self):
        if self.late > 0:
            self.late -= 1
            return tree()
        return self.screen if not self.chosen else tree()

picker = Picker(old_picker, late=3)
smoke.pick_photo(picker)
assert picker.taps == [(178, 578)], picker.taps
confirming = Picker(new_picker)
smoke.pick_photo(confirming)
assert confirming.taps == [(135, 433), (870, 2340)], confirming.taps
assert any("wants a confirmation: 'Done'" in e for e in confirming.events), confirming.events
try:
    smoke.pick_photo(Picker(screen_of(n("android.widget.FrameLayout", "[0,0][1080,2400]", pkg=MEDIA, children=
        n("android.widget.TextView", "[40,320][1000,380]", pkg=MEDIA, text="No photos yet")))))
    raise AssertionError("a picker without photos must fail the step")
except smoke.Failed as error:
    assert "found no photo" in str(error) and MEDIA in str(error) and "No photos yet" in str(error), str(error)

# What run 48249057418 met on Android 13 and 14: the test picture is not the first photo of the grid.
# The step looks for its date instead of trusting the order.
def grid(pkg, descs):
    cells = ""
    for i, desc in enumerate(descs):
        left, top = (i % 3) * 362, 1409 + (i // 3) * 362
        cells += n("android.widget.FrameLayout", f"[{left},{top}][{left + 355},{top + 355}]", pkg=pkg, desc=desc, clickable="true",
                   children=n("android.widget.ImageView", f"[{left + 4},{top + 4}][{left + 351},{top + 351}]", pkg=pkg))
    return screen_of(n("android.widget.FrameLayout", "[0,1000][1080,2400]", pkg=pkg, children=cells))

dated = ["Photo taken on Jun 12, 2026, 12:00:00 PM", "Photo taken on Jun 20, 2026, 12:00:00 PM",
         "Photo taken on Jun 11, 2026, 12:00:00 PM", "Photo taken on Jun 10, 2026, 12:00:00 PM"]
wanted = Picker(grid(MEDIA, dated))
smoke.pick_photo(wanted, smoke.PICTURE_LABELS)
assert wanted.taps == [(539, 1586)], wanted.taps
assert any("Jun 20, 2026" in e and "Jun 12, 2026" in e for e in wanted.events), wanted.events
assert not any("so the first one is taken" in e for e in wanted.events), wanted.events

# The picker of Android 13 and 14 as run 48261823704 logged it: a tile with words, and inside it a
# card, a frame and the picture. For the newest photo those three are one pixel shorter than the
# tile. The old rule (drop what lies in a node at least as wide) let tile and picture drop each other.
def real_tile(left, top, desc, short):
    bottom = top + 355
    inner = f"[{left},{top}][{left + 354},{bottom - (1 if short else 0)}]"
    return n("android.widget.FrameLayout", f"[{left},{top}][{left + 354},{bottom}]", pkg=MEDIA, desc=desc, clickable="true", children=
             n("androidx.cardview.widget.CardView", inner, pkg=MEDIA, children=
               n("android.widget.FrameLayout", inner, pkg=MEDIA, children=n("android.widget.ImageView", inner, pkg=MEDIA))))

logged = screen_of(n("android.widget.FrameLayout", "[0,0][1080,2400]", pkg=MEDIA, children=
    n("androidx.recyclerview.widget.RecyclerView", "[0,1262][1080,2337]", pkg=MEDIA, children=
      n("android.widget.TextView", "[0,1262][1080,1409]", pkg=MEDIA, text="Recent") +
      real_tile(0, 1409, "Photo taken on Jun 20, 2026, 12:00:00 PM", short=True) +
      real_tile(362, 1409, "Photo taken on Jun 12, 2026, 12:00:00 PM", short=False) +
      real_tile(725, 1409, "Photo taken on Jun 11, 2026, 12:00:00 PM", short=False) +
      real_tile(0, 1772, "Photo taken on Jun 10, 2026, 12:00:00 PM", short=False))))
cells = smoke.photo_cells(logged, 1080)
assert [c.desc[15:27] for c in cells] == ["Jun 20, 2026", "Jun 12, 2026", "Jun 11, 2026", "Jun 10, 2026"], [c.desc for c in cells]
taken = Picker(logged)
smoke.pick_photo(taken, smoke.PICTURE_LABELS)
assert taken.taps == [(177, 1586)], taken.taps
first = Picker(logged)
smoke.pick_photo(first)
assert first.taps == [(177, 1586)], first.taps

# A tile without words around its picture with words: the tile is tapped, the words inside it count.
wrapped = screen_of(n("android.widget.FrameLayout", "[0,1000][1080,2400]", pkg=MEDIA, children=
    n("android.widget.ImageView", "[0,1405][359,1768]", pkg=MEDIA, clickable="true", children=
      n("android.view.View", "[2,1409][357,1764]", pkg=MEDIA, desc=dated[1]))))
cells = smoke.photo_cells(wrapped, 1080)
assert [c.box for c in cells] == [(0, 1405, 359, 1768)], [c.box for c in cells]
inside = Picker(wrapped)
smoke.pick_photo(inside, smoke.PICTURE_LABELS)
assert inside.taps == [(179, 1586)], inside.taps
assert not any("so the first one is taken" in e for e in inside.events), inside.events

# The newer picker writes the day first.
newer = Picker(grid(NEW, ["Photo, 12 Jun 2026", "Photo, 11 Jun 2026", "Photo, 20 Jun 2026"]))
smoke.pick_photo(newer, smoke.PICTURE_LABELS)
assert newer.taps == [(901, 1586)], newer.taps

class Clock:
    """Time that passes only when the code under test waits, so a 15-second wait takes none."""
    def __init__(self):
        self.now = 1_000_000.0
    def time(self):
        return self.now
    def sleep(self, seconds):
        self.now += seconds

real_time = smoke.time
smoke.time = Clock()
try:
    # The picker takes the test picture in a little later: the step waits for it.
    class Syncing(Picker):
        def __init__(self, before, after, dumps):
            super().__init__(before)
            self.after = after
            self.dumps = dumps
        def dump(self):
            self.dumps -= 1
            if self.dumps < 0:
                self.screen = self.after
            return super().dump()
    syncing = Syncing(grid(MEDIA, dated[:1] + dated[2:]), grid(MEDIA, dated), dumps=6)
    smoke.pick_photo(syncing, smoke.PICTURE_LABELS)
    assert syncing.taps == [(539, 1586)], syncing.taps

    # Never there: after 15 seconds the first photo, and the log says so.
    started = smoke.time.time()
    missing = Picker(grid(MEDIA, dated[:1] + dated[2:]))
    smoke.pick_photo(missing, smoke.PICTURE_LABELS)
    assert missing.taps == [(177, 1586)], missing.taps
    waited = smoke.time.time() - started
    assert 15 <= waited <= 20, waited
    assert any("so the first one is taken" in e for e in missing.events), missing.events
    assert any(e.startswith("the picker around its photos: ") and "Jun 12" in e for e in missing.events), missing.events
finally:
    smoke.time = real_time

# A pushed file carries the day the step gives it, and the pickers describe that day in these words.
assert time.strftime("%b %d, %Y", time.strptime(smoke.PICTURE_DAY, "%Y-%m-%d")) in smoke.PICTURE_LABELS
assert time.strftime("%d %b %Y", time.strptime(smoke.PICTURE_DAY, "%Y-%m-%d")) in smoke.PICTURE_LABELS
assert smoke.PICTURE_DAY > "2026-06-12"

print("picture self-test OK")

