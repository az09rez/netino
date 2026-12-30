#!/usr/bin/env python3
"""
Drives the real (release) app on an Android emulator, as a user would: introduction, adding servers, connecting,
traffic, switching, disconnecting, cancelling, a dead server, Android killing the app, and every screen in both
languages. Servers are Xray on this machine (10.0.2.2 from the emulator), whose log shows what really went through.

  apptest.py <app.apk> <xray> <output folder>

Prints PASS / FAIL per step; each step ends with a screenshot in the output folder.
"""
import json
import re
import subprocess
import sys
import time
import traceback
import urllib.parse
import xml.etree.ElementTree as ET
from pathlib import Path

import uiautomator2 as u2

APK, XRAY, OUT = Path(sys.argv[1]), sys.argv[2], Path(sys.argv[3])
PKG = "com.netino.vpn"
UUID = "b831381d-6324-4d53-ad4f-8cda48b30811"
RES = Path(__file__).resolve().parents[2] / "app/src/main/res"
OUT.mkdir(parents=True, exist_ok=True)
ACCESS = OUT / "xray-access.log"
results = []


def sh(cmd, timeout=30):
    r = subprocess.run(["adb", "shell", cmd], capture_output=True, text=True, timeout=timeout, errors="replace")
    return (r.stdout + r.stderr).strip()


def strings(folder):
    out = {}
    for e in ET.parse(RES / folder / "strings.xml").getroot().iter("string"):
        out[e.get("name")] = "".join(e.itertext()).replace("\\'", "'").replace('\\"', '"').replace("\\n", "\n")
    return out


TEXT = {"en": strings("values"), "fa": strings("values-fa")}
lang = "en"


def t(key):
    return TEXT[lang][key]


def until(what, cond, timeout=30, every=0.5):
    end = time.time() + timeout
    while True:
        v = cond()
        if v:
            return v
        if time.time() > end:
            raise AssertionError(f"{what}: not within {timeout} s")
        time.sleep(every)


def tap(text=None, desc=None, timeout=15):
    sel = d(text=text) if text else d(description=desc)
    if not sel.wait(timeout=timeout):
        raise AssertionError(f"nothing to tap: {text or desc}")
    sel.click()


def keyboard_up():
    return "mInputShown=true" in sh("dumpsys input_method | grep -o 'mInputShown=[a-z]*'")


def keyboard_gone(timeout=10):
    """Waits for the keyboard and its closing animation; on a slow emulator they can keep part of the page covered."""
    end = time.time() + timeout
    while keyboard_up() and time.time() < end:
        time.sleep(0.5)
    time.sleep(0.8)


def on_screen(text):
    """Where [text] is in the screen's dump, or None. On the emulator the selector queries (wait, exists) sometimes
    miss a button for 15 s and more while the dump already shows it, so the DNS leak step goes by the dump."""
    for n in ET.fromstring(d.dump_hierarchy()).iter("node"):
        a = n.attrib
        if a.get("package") == PKG and a.get("text") == text:
            x1, y1, x2, y2 = map(int, re.findall(r"\d+", a["bounds"]))
            if x2 > x1 and y2 > y1:
                return (x1 + x2) // 2, (y1 + y2) // 2
    return None


def scroll_to(text, times=8):
    """Scrolls the page until [text] shows; the swipe stays inside the list's own bounds."""
    for _ in range(times):
        if on_screen(text):
            return True
        lists = [n.attrib["bounds"] for n in ET.fromstring(d.dump_hierarchy()).iter("node")
                 if n.attrib.get("package") == PKG and n.attrib.get("scrollable") == "true"]
        boxes = [tuple(map(int, re.findall(r"\d+", b))) for b in lists]
        boxes = [b for b in boxes if b[3] - b[1] > 200]
        if boxes:
            x1, y1, x2, y2 = max(boxes, key=lambda b: b[3] - b[1])
            x, h = (x1 + x2) // 2, y2 - y1
            d.swipe(x, y1 + h * 0.8, x, y1 + h * 0.3, duration=0.3)
        else:
            d.swipe_ext("up", 0.4)
        time.sleep(1)
    return bool(on_screen(text))


def tap_on_screen(text, timeout=20):
    xy = until(f"'{text}' on the screen", lambda: on_screen(text), timeout, 1)
    for _ in range(5):   # a page still scrolling would move it away from under the tap
        time.sleep(0.7)
        now = on_screen(text)
        if now == xy:
            break
        xy = now or xy
    d.click(*xy)


def shot(name):
    d.screenshot(str(OUT / f"{len(list(OUT.glob('*.png'))) + 1:02d}-{re.sub('[^A-Za-z0-9]+', '-', name)}.png"))


def explain():
    """What was going on, in the job's log: the screen's texts, the server's last connections, the system about the app."""
    try:
        texts = re.findall(r'(?:text|content-desc)="([^"]+)"', d.dump_hierarchy())
        print("  | screen: " + " / ".join(dict.fromkeys(texts))[:2000])
        if ACCESS.exists():
            for l in ACCESS.read_text(errors="replace").splitlines()[-4:]:
                print("  | server: " + l)
        print(f"  | pid {sh(f'pidof {PKG}')}, VPN up: {vpn_up()}, keyboard up: {keyboard_up()}, time {sh('date +%T')}")
        log = subprocess.run(["adb", "logcat", "-d", "-b", "main,system,crash"], capture_output=True, text=True, errors="replace", timeout=60).stdout
        skip = ("uiautomator", "InputDispatcher", "BLASTBuffer", "InsetsController", "WindowManager", "ViewRootImpl", "OpenGLRenderer", "ImeTracker", "TaskSnapshot",
                "AppWidgetService", "AiAiEcho", "ConnectivityService", "GnssNetwork", "WifiNetworkFactory")
        lines = [l for l in log.splitlines() if re.search("netino|AndroidRuntime|Vpn", l, re.I) and not any(w in l for w in skip)]
        for l in lines[-30:]:
            print("  | " + l[6:260])
    except Exception as e:
        print(f"  | {e}")


def layout():
    """Every node with a text, a description or a scroll, with where it is: what the screen really had."""
    try:
        for n in ET.fromstring(d.dump_hierarchy()).iter("node"):
            a = n.attrib
            if a.get("package") == PKG and (a.get("text") or a.get("content-desc") or a.get("scrollable") == "true"):
                print(f"  | node {a.get('bounds')} {a.get('class', '').split('.')[-1]} enabled={a.get('enabled')} "
                      f"scroll={a.get('scrollable')} text={a.get('text', '')[:60]!r} desc={a.get('content-desc', '')[:60]!r}", flush=True)
    except Exception as e:
        print(f"  | layout: {e}")


def open_app():
    sh(f"am start -n {PKG}/.ui.MainActivity")


def step(name):
    """Runs a step; a failure is recorded and the next ones still run."""
    def wrap(fn):
        start = time.time()
        try:
            detail = fn() or ""
            results.append((True, name, detail))
        except Exception as e:
            if not isinstance(e, AssertionError):
                traceback.print_exc()
            results.append((False, name, f"{e.__class__.__name__}: {e}"))
        ok, _, detail = results[-1]
        if not ok:
            explain()
        print(f"{'PASS' if ok else 'FAIL'} {name} ({time.time() - start:.0f} s): {detail}", flush=True)
        try:
            shot(name)
            if not ok:
                (OUT / f"screen-{re.sub('[^A-Za-z0-9]+', '-', name)}.xml").write_text(d.dump_hierarchy())
        except Exception as e:
            print(f"  no screenshot: {e}", flush=True)
        return fn
    return wrap


# ---------------------------------------------------------------- the servers (Xray on this machine)

def start_xray():
    def inbound(tag, port, proto):
        return {"tag": tag, "listen": "0.0.0.0", "port": port, "protocol": proto,
                "settings": {"clients": [{"id": UUID}], **({"decryption": "none"} if proto == "vless" else {})}}
    cfg = {"log": {"loglevel": "warning", "access": str(ACCESS)},
           "inbounds": [inbound("one", 10001, "vless"), inbound("two", 10002, "vmess")],
           "outbounds": [{"tag": "out", "protocol": "freedom", "settings": {"domainStrategy": "UseIPv4"}}]}
    path = OUT / "xray-server.json"
    path.write_text(json.dumps(cfg))
    return subprocess.Popen([XRAY, "run", "-c", str(path)], stdout=open(OUT / "xray-server.log", "w"), stderr=subprocess.STDOUT)


def vless(name, port):
    return f"vless://{UUID}@10.0.2.2:{port}?type=tcp&security=none#{urllib.parse.quote(name)}"


def add(link):
    sh(f"am start -n {PKG}/.ui.MainActivity -a android.intent.action.SEND -t text/plain --es android.intent.extra.TEXT '{link}'")
    time.sleep(2)


def seen(tag, target):
    """Connections to [target] that went through server [tag]."""
    text = ACCESS.read_text(errors="replace") if ACCESS.exists() else ""
    return sum(1 for l in text.splitlines() if f"[{tag} " in l and target in l)


def vpn_up():
    return "VPN CONNECTED" in sh("dumpsys connectivity") or "type: VPN" in sh("dumpsys connectivity | grep -i 'type: vpn'")


def fetch(host="connectivitycheck.gstatic.com"):
    """An HTTP request by another app (the shell), so it goes wherever the phone's traffic goes."""
    out = sh(f"printf 'GET /generate_204 HTTP/1.1\\r\\nHost: {host}\\r\\nConnection: close\\r\\n\\r\\n' | nc -w 10 {host} 80", timeout=40)
    return out.splitlines()[0].strip() if out else ""


def traffic(tag):
    """Traffic gets through, and through server [tag]."""
    before = seen(tag, "1.1.1.1:80")
    # By name (DNS inside the tunnel), then by address (easy to find in the server's log)
    until("a page through the tunnel", lambda: "204" in fetch(), 40)
    fetch("1.1.1.1")
    until(f"the request in server '{tag}' log", lambda: seen(tag, "1.1.1.1:80") > before, 15)


def connected(timeout=45):
    until("the app says it is connected", lambda: d(text=t("status_connected")).exists, timeout)
    until("Android has the VPN", vpn_up, 10)


def off(timeout=15):
    until("the app says it is off", lambda: d(text=t("status_disconnected")).exists, timeout)
    until("the VPN is gone", lambda: not vpn_up(), 12)


def home():
    tap(text=t("tab_home"))


def notification():
    """Netino's connection notification: (title, text), or ("", "") if there is none."""
    out = sh("dumpsys notification --noredact", timeout=30)
    for block in out.split("NotificationRecord(")[1:]:
        if f"pkg={PKG}" not in block or "↓" not in block:
            continue
        title = re.search(r"android\.title=\S+ \((.*)\)$", block, re.M)
        text = re.search(r"android\.text=\S+ \((.*)\)$", block, re.M)
        return (title.group(1) if title else "", text.group(1) if text else "")
    return ("", "")


def bps(value):
    """'1.2 Mbps' / '800 Kbps' / '0 bps' -> bits per second."""
    m = re.match(r"\s*([\d.]+)\s*([MK]?)bps", value)
    return float(m.group(1)) * {"M": 1e6, "K": 1e3}.get(m.group(2), 1) if m else -1


def pick(name):
    """Servers tab, then the server's row: selects it, or switches to it while connected."""
    tap(text=t("tab_servers"))
    for _ in range(6):
        if d(text=name).wait(timeout=3):
            break
        d.swipe_ext("up", 0.6)
    tap(text=name)
    home()


# ---------------------------------------------------------------- the run

xray = start_xray()
subprocess.run(["adb", "install", "-r", str(APK)], check=True)
sh(f"appops set {PKG} ACTIVATE_VPN allow")
sh(f"pm grant {PKG} android.permission.POST_NOTIFICATIONS")
# A slow emulator's own apps (launcher, Play services) may hang after boot, and their dialogs would cover the app. Netino's
# own hangs and crashes are read from the system log at the end.
sh("settings put global hide_error_dialogs 1")
sh("am broadcast -a android.intent.action.CLOSE_SYSTEM_DIALOGS")
try:
    until("the emulator settles", lambda: float(sh("cat /proc/loadavg").split()[0]) < 6, 120, 5)
except (AssertionError, ValueError, IndexError) as e:
    print(f"starting anyway: {e}")
sh("logcat -c")
d = u2.connect()
d.jsonrpc.setConfigurator({"waitForIdleTimeout": 0, "waitForSelectorTimeout": 0})


@step("introduction")
def _():
    open_app()
    assert d(text=t("intro_skip")).wait(timeout=60), "the introduction didn't open"
    shot("welcome")
    tap(text=t("intro_skip"))
    tap(text=t("intro_start"))
    assert d(text=t("tab_servers")).wait(timeout=15), "the home screen didn't open"


@step("add servers")
def _():
    add(vless("CI one", 10001))
    vm = json.dumps({"v": "2", "ps": "CI two", "add": "10.0.2.2", "port": "10002", "id": UUID, "aid": "0", "scy": "auto", "net": "tcp", "tls": ""})
    import base64
    add("vmess://" + base64.b64encode(vm.encode()).decode())
    add(vless("CI dead", 9))
    pick("CI one")
    assert d(text="CI one").wait(timeout=5), "the chosen server isn't on the home screen"


@step("home: big button, two boxes under it, the list by category under them")
def _():
    home()
    box = {}
    for key in ("cd_connect", "fastest_connect", "warp_home"):
        assert d(description=t(key)).wait(timeout=5), f"no '{t(key)}' button on home"
        b = d(description=t(key)).info["bounds"]
        box[key] = b
    big, fast, warp = box["cd_connect"], box["fastest_connect"], box["warp_home"]
    assert fast["top"] > big["bottom"] and warp["top"] > big["bottom"], f"the two boxes aren't under the big button: {box}"
    assert abs(fast["top"] - warp["top"]) < 10 and abs(fast["bottom"] - warp["bottom"]) < 10, f"the two boxes aren't side by side: {box}"
    assert big["right"] - big["left"] > (fast["right"] - fast["left"]) * 0.7, f"the connect button isn't the big one: {box}"
    assert d(text=t("scope_all")).exists, "no category chips"
    assert d(text="CI two").wait(timeout=5), "the server list isn't on home"
    assert d(text="CI two").info["bounds"]["top"] > fast["bottom"], "the list isn't under the buttons"
    # A category closed on the servers tab still shows its servers on home
    tap(text=t("tab_servers"))
    tap(text=t("manual_servers"))
    assert d(text="CI two").wait_gone(timeout=5), "the servers tab's section didn't close"
    home()
    assert d(text="CI two").wait(timeout=5), "closing it on the servers tab hid it on home"
    tap(text=t("tab_servers"))
    tap(text=t("manual_servers"))
    assert d(text="CI two").wait(timeout=5), "the servers tab's section didn't open again"
    home()


@step("connect")
def _():
    tap(desc=t("cd_connect"))
    connected()
    traffic("one")


@step("exit address and quality")
def _():
    until("the exit address card", lambda: d(text=t("exit_title")).exists, 10)
    until("the address", lambda: d(textMatches=r"\d+\.\d+\.\d+\.\d+|[0-9a-f:]{6,}").exists, 40)
    return d(textMatches=r"\d+\.\d+\.\d+\.\d+|[0-9a-f:]{6,}").get_text()[:4] + "…"


@step("notification: download under ↓, upload under ↑")
def _():
    # Another app downloads through the tunnel: the notification must show it as download
    dl = subprocess.Popen(["adb", "shell", "printf 'GET /100mb.test HTTP/1.0\\r\\nHost: cachefly.cachefly.net\\r\\n\\r\\n' | "
                           "timeout 20 nc -w 10 cachefly.cachefly.net 80 > /dev/null"], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    samples = []
    try:
        end = time.time() + 20
        while time.time() < end and dl.poll() is None:
            time.sleep(2)
            title, text = notification()
            m = re.match(r"↓ (.*?) · ↑ (.*?) · ", text)
            if m:
                samples.append((bps(m.group(1)), bps(m.group(2)), text))
    finally:
        dl.kill()
        # Killing adb on this side leaves nc running on the phone: stop it, or it keeps the tunnel busy for the next steps
        sh("pkill -x nc; pkill -f cachefly")
        until("the download stops", lambda: not sh("pidof nc"), 10)
    assert samples, f"no speed in the notification: {notification()}"
    down, up, text = max(samples)
    best_up = max(samples, key=lambda x: x[1])
    if down < 200e3 and best_up[1] < 200e3:
        return f"the download didn't get going ({text}); nothing to compare"
    assert down > 4 * up, f"while downloading the notification shows more upload than download: {text}"
    return text


@step("switch server while connected")
def _():
    pick("CI two")
    connected()
    traffic("two")


@step("switch again and again while pages are loading")
def _():
    # Each switch restarts the tunnel engine in the same process, with connections still being opened: hev before
    # 2.19 kept them in its lists and aborted the app a little later
    pid = sh(f"pidof {PKG}")
    load = subprocess.Popen(["adb", "shell", "while true; do for i in 1 2 3 4 5 6 7 8; do (echo | nc -w 1 1.1.1.1 80 >/dev/null 2>&1 &); done; sleep 0.2; done"],
                            stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    try:
        for i in range(10):
            pick("CI one" if i % 2 == 0 else "CI two")
            connected()
    finally:
        load.terminate()
        sh("pkill -f 'nc -w 1 1.1.1.1'")
    time.sleep(5)
    assert sh(f"pidof {PKG}") == pid, "the app was restarted"
    traffic("two")


@step("disconnect")
def _():
    tap(desc=t("cd_disconnect"))
    off()
    before = len(ACCESS.read_text().splitlines())
    assert "204" in fetch(), "no internet after disconnecting"
    assert len(ACCESS.read_text().splitlines()) == before, "traffic still went to the server"


@step("cancel right after connecting")
def _():
    for _ in range(3):
        tap(desc=t("cd_connect"))
        tap(desc=t("cd_disconnect"), timeout=5)
        until("off after one tap", lambda: d(text=t("status_disconnected")).exists, 5)
    time.sleep(6)
    off(1)


@step("cancel a search")
def _():
    tap(desc=t("fastest_connect"))
    tap(desc=t("cd_disconnect"), timeout=5)
    until("off after one tap", lambda: d(text=t("status_disconnected")).exists, 5)
    time.sleep(6)
    off(1)


@step("reconnect right after disconnecting")
def _():
    pick("CI one")
    for _ in range(2):
        tap(desc=t("cd_connect"))
        connected()
        tap(desc=t("cd_disconnect"))
    tap(desc=t("cd_connect"))
    connected()
    traffic("one")


@step("Android kills the app: the VPN comes back")
def _():
    subprocess.run(["adb", "root"], capture_output=True)
    subprocess.run(["adb", "wait-for-device"], timeout=60)
    pid = sh(f"pidof {PKG}")
    assert pid, "the app isn't running"
    sh("input keyevent KEYCODE_HOME")
    time.sleep(2)
    print(f"  killing {pid} at {sh('date +%T')} as {sh('whoami')}")
    sh(f"kill -9 {pid}")
    until("the process ends", lambda: sh(f"pidof {PKG}") != pid, 10)
    until("the VPN comes back", lambda: sh(f"pidof {PKG}") not in ("", pid) and vpn_up(), 90, 2)
    traffic("one")
    open_app()
    connected()


@step("app updated while connected: the VPN comes back")
def _():
    # Reinstalling the same APK is an update to Android: it stops the app without a word, like a real update
    pid = sh(f"pidof {PKG}")
    assert vpn_up(), "not connected before the update"
    r = subprocess.run(["adb", "install", "-r", str(APK)], capture_output=True, text=True, timeout=180)
    assert "Success" in r.stdout, f"reinstall failed: {r.stdout} {r.stderr}"
    until("the VPN comes back", lambda: sh(f"pidof {PKG}") not in ("", pid) and vpn_up(), 90, 2)
    traffic("one")
    open_app()
    connected()


@step("dead server: moves to one that works")
def _():
    open_app()
    pick("CI dead")
    if not vpn_up():
        tap(desc=t("cd_connect"))
    connected()
    until("traffic flows again", lambda: "204" in fetch(), 150, 3)
    connected()
    # The whole list is on home now, so the name is read from the notification's title
    until("the notification names the server", lambda: notification()[0], 10)
    assert "CI dead" not in notification()[0], f"still on the dead server: {notification()[0]}"
    tap(desc=t("cd_disconnect"))
    off()


PAGES = ["settings_general", "smart_connection", "anti_censorship", "routing_sharing", "settings_auto", "privacy_security", "settings_backup", "national_title"]


def tour():
    open_app()
    for tab in ("tab_home", "tab_servers", "tab_usage", "tab_settings"):
        tap(text=t(tab))
        time.sleep(1)
        shot(f"{lang}-{tab}")
    for page in PAGES:
        if not d(text=t(page)).wait(timeout=3):
            d.swipe_ext("up", 0.5)
        tap(text=t(page))
        assert d(description=t("back")).wait(timeout=5), f"{page} didn't open"
        time.sleep(0.7)
        shot(f"{lang}-{page}")
        d.press("back")
        time.sleep(0.7)
    home()
    tap(desc=t("finder"))
    assert d(text=t("finder_start")).wait(timeout=5), "the server finder didn't open"
    time.sleep(1)
    shot(f"{lang}-finder")
    d.press("back")


def search_for(text, title):
    """Types into the settings search; the setting called [title] must be the first result."""
    box = d(className="android.widget.EditText")
    assert box.wait(timeout=5), "no search box"
    box.set_text(text)
    assert d(text=title).wait(timeout=5), f"'{text}' didn't find '{title}'"


def settings_search():
    open_app()
    tap(text=t("tab_settings"))
    # A step that failed may have left a settings page open: Back to the categories, so one failure isn't two
    for _ in range(3):
        if d(className="android.widget.EditText").wait(timeout=2):
            break
        d.press("back")
        time.sleep(0.7)
        if not d(text=t("tab_settings")).exists:
            open_app()
            tap(text=t("tab_settings"))
    # What people type, in both languages whatever the app's own is -> the setting
    for i, (text, key) in enumerate([
        ("dns", "secure_dns"), ("دی ان اس", "secure_dns"),
        ("وای فای", "auto_off_wifi"), ("كيل سوييچ", "kill_switch"),
        ("mtu", "wg_mtu"), ("offline", "offline_share"),
    ]):
        search_for(text, t(key))
        if i in (0, 2):
            shot(f"{lang}-search-{key}")
        tap(text=t(key))
        # The page's title and Back button may already be scrolled away: the search box going is what shows it opened
        assert d(className="android.widget.EditText").wait_gone(timeout=5), f"{key}: no page opened"
        # Wherever the row is on a long page, it is scrolled to
        assert d(text=t(key)).wait(timeout=5), f"{key} isn't in view on its page"
        if i in (0, 5):
            shot(f"{lang}-found-{key}")
        d.press("back")
        assert d(text=t(key)).wait(timeout=5), "Back didn't return to the results"
    # Results outside the settings pages
    search_for("split", t("split_tunnel"))
    tap(text=t("split_tunnel"))
    assert d(text=t("mode_off_desc")).wait(timeout=10), "the split tunnel screen didn't open"
    d.press("back")
    assert d(text=t("split_tunnel")).wait(timeout=5), "Back from split tunnel lost the search"
    search_for("zzzz", t("settings_search_none").replace("%1$s", "zzzz"))
    d.press("back")
    if d(className="android.widget.EditText").get_text() == "zzzz":   # the first Back only closed the keyboard
        d.press("back")
    assert d(text=t("settings_general")).wait(timeout=5), "clearing the search didn't bring the categories back"
    home()


@step("share a category")
def _():
    open_app()
    tap(text=t("tab_servers"))
    mine = t("manual_servers")
    assert d(text=mine).wait(timeout=5), "no 'My servers' section"
    # A long press on the header opens its menu, like ⋮
    d(text=mine).long_click()
    assert d(text=t("share")).wait(timeout=5), "the long press didn't open the menu with Share"
    assert d(text=t("delete")).exists, "'My servers' can't be deleted"
    tap(text=t("share"))
    assert d(text=t("share_title").replace("%1$s", mine)).wait(timeout=5), "the share dialog didn't open"
    assert d(text=t("share_as_text")).exists and d(text=t("share_as_file")).exists, "no text / file choices"
    assert not d(text=t("share_sub_link")).exists, "'My servers' has no subscription link"
    shot("share-dialog")
    tap(text=t("close"))
    # Netino's own list: shared or deleted nowhere
    builtin = t("builtin_sub")
    for _ in range(6):
        if d(text=builtin).wait(timeout=2):
            break
        d.swipe_ext("up", 0.6)
    if d(text=builtin).exists:
        tap(desc=t("section_options").replace("%1$s", builtin))
        assert d(text=t("test_real")).wait(timeout=5), "no menu"
        assert not d(text=t("share")).exists and not d(text=t("delete")).exists, "Netino's own list can be shared or deleted"
        d.press("back")
        return "Netino's list: no share, no delete"
    return "Netino's list didn't load; only 'My servers' checked"


@step("DNS leak test: apps' DNS goes through the tunnel")
def _():
    open_app()
    pick("CI one")
    tap(desc=t("cd_connect"))
    connected()
    tap(text=t("tab_settings"))
    search_for("dns leak", t("dns_leak_test"))
    tap(text=t("dns_leak_test"))
    assert d(className="android.widget.EditText").wait_gone(timeout=5), "the privacy page didn't open"
    # The search scrolls to the card's text; the button is under it and may still be below the screen's edge.
    # Found by the screen's dump, not a selector: see on_screen
    keyboard_gone()
    if not scroll_to(t("dns_leak_start")):
        layout()
    tap_on_screen(t("dns_leak_start"))
    outcomes = {"ok": t("dns_leak_ok"), "leak": t("dns_leak_found").split("%")[0],
                "none seen": t("dns_leak_none_seen"), "no answer": t("dns_leak_no_answer")}

    def outcome():   # by the dump too: the selectors can miss a result that is on the screen
        texts = [n.attrib.get("text", "") for n in ET.fromstring(d.dump_hierarchy()).iter("node") if n.attrib.get("package") == PKG]
        return next((k for k, v in outcomes.items() if any(x.startswith(v) for x in texts)), None)
    got = until("a result", outcome, 60, 1)
    shot("dns-leak")
    # The test service is outside: its silence isn't the app's fault, a leak is
    assert got != "leak", "DNS servers in Iran answered the tunnel's DNS"
    d.press("back")
    if d(className="android.widget.EditText").exists:
        d.press("back")
    home()
    tap(desc=t("cd_disconnect"))
    off()
    return got


step("settings search, English")(settings_search)
step("every screen, English")(tour)


@step("every screen, Persian")
def _():
    global lang
    sh(f"cmd locale set-app-locales {PKG} --user 0 --locales fa")
    lang = "fa"
    sh(f"am start -n {PKG}/.ui.MainActivity")
    assert d(text=t("tab_servers")).wait(timeout=15), "the app isn't in Persian"
    tour()


step("settings search, Persian")(settings_search)


@step("delete a category")
def _():
    open_app()
    tap(text=t("tab_servers"))
    mine = t("manual_servers")
    assert d(text=mine).wait(timeout=5), "no 'My servers' section"
    tap(desc=t("section_options").replace("%1$s", mine))
    tap(text=t("delete"))
    before, after = t("delete_category_q").replace("%1$s", mine).split("%2$s")
    assert d(textMatches=f"\\Q{before}\\E.+\\Q{after}\\E").wait(timeout=5), "no confirmation that names the category"
    tap(text=t("delete"))
    until("its servers are gone", lambda: not d(text="CI one").exists and not d(text="CI two").exists, 5)


@step("no crash")
def _():
    log = subprocess.run(["adb", "logcat", "-d", "-b", "main,system,crash"], capture_output=True, text=True, errors="replace").stdout
    (OUT / "logcat.txt").write_text(log)
    lines = log.splitlines()
    bad = [i for i, l in enumerate(lines) if ("FATAL EXCEPTION" in l or "Fatal signal" in l) and PKG in "\n".join(lines[i:i + 4])]
    bad += [i for i, l in enumerate(lines) if f"ANR in {PKG}" in l]
    assert not bad, "\n".join(lines[bad[0]:bad[0] + 15])


xray.terminate()
failed = [r for r in results if not r[0]]
print(f"{len(results) - len(failed)} of {len(results)} passed")
sys.exit(1 if failed else 0)
