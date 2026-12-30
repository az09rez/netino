#!/usr/bin/env python3
"""
Netino on an Android TV emulator, driven only by the remote (D-pad, OK, Back): no taps anywhere. Checks that the app is
on the TV's home row with its banner, walks the introduction, connects and disconnects with OK, goes through every tab
on the side rail, comes back with Back, and imports a server sent "from the phone" (an HTTP form post from the shell,
as the phone's browser would send it). Servers are Xray on this machine (10.0.2.2 from the emulator).

  tvtest.py <app.apk> <xray> <output folder>

Prints PASS / FAIL per step; each step ends with a screenshot in the output folder.
"""
import glob
import json
import os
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


TEXT = strings("values")


def t(key):
    return TEXT[key]


def until(what, cond, timeout=30, every=0.5):
    end = time.time() + timeout
    while True:
        v = cond()
        if v:
            return v
        if time.time() > end:
            raise AssertionError(f"{what}: not within {timeout} s")
        time.sleep(every)


def shot(name):
    d.screenshot(str(OUT / f"{len(list(OUT.glob('*.png'))) + 1:02d}-{re.sub('[^A-Za-z0-9]+', '-', name)}.png"))


def nodes():
    return list(ET.fromstring(d.dump_hierarchy()).iter("node"))


def focused():
    """The texts and descriptions of what the remote is on (the focused node and everything inside it)."""
    for n in nodes():
        a = n.attrib
        if a.get("package") == PKG and a.get("focused") == "true":
            words = []
            for m in n.iter("node"):
                for k in ("text", "content-desc"):
                    if m.attrib.get(k):
                        words.append(m.attrib[k])
            return words
    return None


def on_screen(text=None, desc=None):
    for n in nodes():
        a = n.attrib
        if a.get("package") == PKG and ((text and a.get("text") == text) or (desc and a.get("content-desc") == desc)):
            return True
    return False


KEYCODES = {"dpad_center": 23, "dpad_up": 19, "dpad_down": 20, "dpad_left": 21, "dpad_right": 22, "back": 4,
            "up": 19, "down": 20, "left": 21, "right": 22}


def key(name, wait=0.7):
    """A remote's button, as the system's own input sends it."""
    sh(f"input keyevent {KEYCODES[name]}")
    time.sleep(wait)


def view_focus():
    """Which Android view has the focus (the Compose view must, or the remote's keys go nowhere) and the touch mode."""
    top = sh("dumpsys activity top", timeout=40)
    views = [l.strip()[:160] for l in top.splitlines() if re.search(r"\{[0-9a-f]+ \S+ \S?F", l)][:4]
    touch = sh("dumpsys window | grep -m2 -i touchmode")
    return f"touch mode: {touch} | focusable views: {views}"


def focus_to(label, path=("down",) * 8 + ("right",) * 4 + ("up",) * 10 + ("left",) * 4 + ("down",) * 4):
    """Moves the remote's focus until it is on [label], trying the directions in [path] one press at a time."""
    for direction in ("",) + tuple(path):
        if direction:
            key(direction, 0.6)
        f = focused() or []
        if any(w == label for w in f):
            return True
    raise AssertionError(f"the remote couldn't reach '{label}' (on: {focused()})")


def explain():
    try:
        texts = re.findall(r'(?:text|content-desc)="([^"]+)"', d.dump_hierarchy())
        print("  | screen: " + " / ".join(dict.fromkeys(texts))[:700])
        print(f"  | focused: {focused()}")
        print(f"  | {view_focus()}")
        for l in sh("dumpsys activity top", timeout=40).splitlines():
            if "AndroidComposeView" in l:
                print("  | view: " + l.strip()[:200])
        print(f"  | pid {sh(f'pidof {PKG}')}, VPN up: {vpn_up()}, window: {sh('dumpsys window | grep -m1 mCurrentFocus')}")
        log = subprocess.run(["adb", "logcat", "-d", "-b", "main,system,crash"], capture_output=True, text=True, errors="replace", timeout=60).stdout
        lines = [l for l in log.splitlines() if re.search("netino|AndroidRuntime|FATAL", l, re.I)]
        for l in lines[-25:]:
            print("  | " + l[6:260])
    except Exception as e:
        print(f"  | {e}")


def step(name):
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
    def inbound(tag, port):
        return {"tag": tag, "listen": "0.0.0.0", "port": port, "protocol": "vless",
                "settings": {"clients": [{"id": UUID}], "decryption": "none"}}
    cfg = {"log": {"loglevel": "warning", "access": str(ACCESS)},
           "inbounds": [inbound("one", 10001), inbound("phone", 10003)],
           "outbounds": [{"tag": "out", "protocol": "freedom", "settings": {"domainStrategy": "UseIPv4"}}]}
    path = OUT / "xray-server.json"
    path.write_text(json.dumps(cfg))
    return subprocess.Popen([XRAY, "run", "-c", str(path)], stdout=open(OUT / "xray-server.log", "w"), stderr=subprocess.STDOUT)


def vless(name, port):
    return f"vless://{UUID}@10.0.2.2:{port}?type=tcp&security=none#{urllib.parse.quote(name)}"


def seen(tag, target):
    text = ACCESS.read_text(errors="replace") if ACCESS.exists() else ""
    return sum(1 for l in text.splitlines() if f"[{tag} " in l and target in l)


def vpn_up():
    return "VPN CONNECTED" in sh("dumpsys connectivity") or "type: VPN" in sh("dumpsys connectivity | grep -i 'type: vpn'")


def fetch(host="connectivitycheck.gstatic.com"):
    out = sh(f"printf 'GET /generate_204 HTTP/1.1\\r\\nHost: {host}\\r\\nConnection: close\\r\\n\\r\\n' | nc -w 10 {host} 80", timeout=40)
    return out.splitlines()[0].strip() if out else ""


def traffic(tag):
    before = seen(tag, "1.1.1.1:80")
    until("a page through the tunnel", lambda: "204" in fetch(), 40)
    fetch("1.1.1.1")
    until(f"the request in server '{tag}' log", lambda: seen(tag, "1.1.1.1:80") > before, 15)


def in_front():
    return PKG in sh("dumpsys window | grep -E 'mCurrentFocus|mFocusedApp'")


def aapt():
    sdk = os.environ.get("ANDROID_HOME") or os.environ.get("ANDROID_SDK_ROOT") or ""
    tools = sorted(glob.glob(os.path.join(sdk, "build-tools", "*", "aapt")))
    return tools[-1] if tools else None


# ---------------------------------------------------------------- the run

xray = start_xray()
subprocess.run(["adb", "install", "-r", str(APK)], check=True)
sh(f"appops set {PKG} ACTIVATE_VPN allow")
sh(f"pm grant {PKG} android.permission.POST_NOTIFICATIONS")
sh("settings put global hide_error_dialogs 1")
try:
    until("the emulator settles", lambda: float(sh("cat /proc/loadavg").split()[0]) < 6, 120, 5)
except (AssertionError, ValueError, IndexError) as e:
    print(f"starting anyway: {e}")
print("device:", sh("getprop ro.build.characteristics"), sh("getprop ro.product.cpu.abilist"),
      "| leanback:", "android.software.leanback" in sh("pm list features"),
      "| touch:", "android.hardware.touchscreen" in sh("pm list features"), flush=True)
sh("logcat -c")
d = u2.connect()
d.jsonrpc.setConfigurator({"waitForIdleTimeout": 0, "waitForSelectorTimeout": 0})


@step("on the TV home row, with its banner")
def _():
    out = sh("cmd package query-activities --brief -a android.intent.action.MAIN -c android.intent.category.LEANBACK_LAUNCHER")
    assert f"{PKG}/" in out, f"Netino isn't a TV launcher app: {out[-400:]}"
    tool = aapt()
    if tool:
        badging = subprocess.run([tool, "dump", "badging", str(APK)], capture_output=True, text=True, errors="replace").stdout
        assert "leanback-launchable-activity" in badging, "no leanback-launchable-activity in the APK"
        assert re.search(r"banner='[^']+'", badging), "no banner in the APK"
        for feature in ("android.hardware.touchscreen", "android.hardware.camera", "android.hardware.screen.portrait"):
            assert not re.search(rf"uses-feature: name='{re.escape(feature)}'\s*$", badging, re.M), f"{feature} is required"
        return "launcher activity and banner"
    return "launcher activity (aapt not found for the banner check)"


@step("introduction with the remote")
def _():
    sh(f"am start -a android.intent.action.MAIN -c android.intent.category.LEANBACK_LAUNCHER -n {PKG}/.ui.MainActivity")
    until("the introduction", lambda: on_screen(text=t("intro_skip")) or on_screen(text=t("intro_next")), 60, 1)
    shot("welcome")
    until("the remote on the intro's main button", lambda: t("intro_next") in (focused() or []), 10, 1)
    for _ in range(6):
        if on_screen(text=t("intro_start")):
            break
        key("dpad_center", 1.5)
    focus_to(t("intro_start"))
    key("dpad_center", 2)
    until("home with the side rail", lambda: on_screen(text=t("tab_servers")), 15, 1)


@step("remote starts on the connect button")
def _():
    sh(f"am start -n {PKG}/.ui.MainActivity -a android.intent.action.SEND -t text/plain --es android.intent.extra.TEXT '{vless('TV one', 10001)}'")
    until("the server on home", lambda: on_screen(text="TV one"), 15, 1)
    sh(f"am force-stop {PKG}")
    sh(f"am start -a android.intent.action.MAIN -c android.intent.category.LEANBACK_LAUNCHER -n {PKG}/.ui.MainActivity")
    until("the remote on the connect button", lambda: t("cd_connect") in (focused() or []), 25, 1)


@step("OK on a server in the list connects through it")
def _():
    # Netino's own free list is on the emulator too: TV one is picked with the remote, which connects to it
    focus_to("TV one", path=("right",) * 3 + ("down",) * 14 + ("up",) * 4)
    key("dpad_center", 1)
    until("the app says it is connected", lambda: on_screen(text=t("status_connected")), 45, 1)
    until("Android has the VPN", vpn_up, 10)
    traffic("one")


@step("the connect button disconnects, and OK on it connects again")
def _():
    focus_to(t("cd_disconnect"), path=("left",) + ("up",) * 14 + ("right",) + ("up",) * 8)
    key("dpad_center", 1)
    until("the app says it is off", lambda: on_screen(text=t("status_disconnected")), 20, 1)
    until("the VPN is gone", lambda: not vpn_up(), 12)
    assert t("cd_connect") in (focused() or []), f"the remote left the connect button: {focused()}"
    key("dpad_center", 1)
    until("connected again", lambda: on_screen(text=t("status_connected")), 45, 1)
    traffic("one")
    key("dpad_center", 1)
    until("off again", lambda: on_screen(text=t("status_disconnected")), 20, 1)


@step("every tab from the side rail")
def _():
    focus_to(t("tab_home"), path=("left",) * 6 + ("up",) * 4)
    key("dpad_down")
    assert t("tab_servers") in (focused() or []), f"down from Home isn't Servers: {focused()}"
    key("dpad_center", 1.5)
    until("the servers tab", lambda: on_screen(desc=t("add_server")), 10, 1)
    shot("servers")
    for tab in ("tab_usage", "tab_settings"):
        focus_to(t(tab), path=("left",) * 6 + ("down",) * 3 + ("up",) * 4)
        key("dpad_center", 1.5)
        shot(tab)
        assert in_front(), f"Netino isn't in front after {tab}"


@step("Back goes home first, then leaves")
def _():
    key("back", 1.5)
    until("home again", lambda: on_screen(desc=t("cd_connect")), 10, 1)
    assert in_front(), "Back on another tab left the app"


@step("send from the phone")
def _():
    focus_to(t("tab_servers"), path=("left",) * 6 + ("down",) * 3 + ("up",) * 3)
    key("dpad_center", 1.5)
    focus_to(t("add_server"), path=("right",) * 10 + ("up",) * 3 + ("right",) * 4)
    key("dpad_center", 2)
    focus_to(t("add_from_phone"), path=("down",) * 4 + ("left",) * 3 + ("up",) * 4)
    key("dpad_center", 2)
    url = until("the page's address", lambda: next((n.attrib["text"] for n in nodes()
                                                    if re.match(r"http://[\d.]+:\d+/[0-9a-f]+/$", n.attrib.get("text", ""))), None), 15, 1)
    shot("from phone")
    m = re.match(r"http://([\d.]+):(\d+)(/[0-9a-f]+/)$", url)
    host, port, path = m.groups()
    # What the phone's browser sends: the form, URL-encoded, from another device on the network
    body = "t=" + urllib.parse.quote(vless("From phone", 10003), safe="")
    req = f"POST {path} HTTP/1.1\\r\\nHost: {host}:{port}\\r\\nContent-Type: application/x-www-form-urlencoded\\r\\nContent-Length: {len(body)}\\r\\nConnection: close\\r\\n\\r\\n{body}"
    # printf: the URL-encoded body's % signs are literal
    page = sh(f"printf '{req.replace('%', '%%')}' | nc -w 10 {host} {port}", timeout=30)
    assert "200 OK" in page.splitlines()[0], f"the page didn't take it: {page[:200]}"
    until("the dialog counts it", lambda: on_screen(text=t("from_phone_received").replace("%1$s", "1")), 10, 1)
    shot("from phone, received")
    # A wrong path is refused
    bad = sh(f"printf 'GET /nope/ HTTP/1.0\\r\\n\\r\\n' | nc -w 10 {host} {port}", timeout=30)
    assert "404" in bad.splitlines()[0], f"a wrong path wasn't refused: {bad[:120]}"
    key("back", 1.5)
    key("back", 1.5)
    until("the sent server in the list", lambda: on_screen(text="From phone"), 15, 1)


@step("Persian: right to left, rail on the right")
def _():
    sh(f"am force-stop {PKG}")
    sh(f"cmd locale set-app-locales {PKG} --user 0 --locales fa")
    sh(f"am start -n {PKG}/.ui.MainActivity")
    fa = strings("values-fa")
    until("Persian home", lambda: on_screen(text=fa["tab_servers"]), 15, 1)
    time.sleep(2)
    shot("persian home")
    width = d.info["displayWidth"]
    rail = next(n.attrib["bounds"] for n in nodes() if n.attrib.get("text") == fa["tab_servers"])
    x1 = int(re.findall(r"\d+", rail)[0])
    assert x1 > width / 2, f"the rail isn't on the right in Persian: {rail}"
    # The remote: right (toward the rail) reaches it
    focus_to(fa["tab_home"], path=("right",) * 6 + ("up",) * 4)
    sh(f"cmd locale set-app-locales {PKG} --user 0 --locales en")


log = subprocess.run(["adb", "logcat", "-d", "-b", "crash"], capture_output=True, text=True, errors="replace").stdout
crashes = [l for l in log.splitlines() if PKG in l or "FATAL" in l]
if crashes:
    results.append((False, "no crashes", crashes[0][:300]))
    print("FAIL no crashes:\n" + "\n".join(crashes[:20]))
xray.terminate()
failed = [r for r in results if not r[0]]
print(f"\n{len(results) - len(failed)}/{len(results)} passed")
sys.exit(1 if failed else 0)
