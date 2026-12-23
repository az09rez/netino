#!/usr/bin/env python3
"""
Netino config collector: builds the app's built-in subscription.

  recheck   re-test every config in the list and drop the ones that stopped working (every 2 h)
  discover  recheck, then crawl public sources for new configs and add the ones that pass (daily)

A config is kept only if BOTH tests pass:
  1. Real delay: an HTTP request through the config itself (Xray core on the runner), which proves
     the protocol, keys and transport work - not just that a port is open.
  2. Reachability from Iran: TCP connect to the server from check-host.net's nodes in Iran (the domain
     is resolved inside Iran, so servers whose IP or domain is filtered there fail); Globalping's Iran
     probes answer what check-host couldn't. Both are free APIs that rate-limit shared runner IPs, so
     requests are paced and 429s waited out.
The list is ordered by the TCP latency measured from Iran. Exception: when no Iran check could answer,
a few configs from lists maintained for Iran are published as "unverified" (ranked last, dropped if
still unverified after UNVERIFIED_HOURS) so a rate-limited run doesn't leave the list empty.

Standard library only; needs `xray` and `curl`.
"""
import argparse
import base64
import concurrent.futures as cf
import hashlib
import html
import json
import os
import random
import re
import socket
import ssl
import subprocess
import sys
import tempfile
import threading
import time
import urllib.error
import urllib.parse
import urllib.request
from datetime import datetime, timezone
from pathlib import Path

SCHEMES = ("vless", "vmess", "trojan", "ss")
LINK_RE = re.compile(r"(?:vless|vmess|trojan|ss)://[^\s<>\"'`]+")
UA = "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0 Safari/537.36"
TEST_URL = "https://www.gstatic.com/generate_204"

MAX_PER_SOURCE = 20000
MAX_NEW_TESTS = 3000      # new candidates tested per discovery run
MAX_IR_CHECKS = 200       # new configs sent to the Iran check per discovery run
MAX_KEEP = 50             # size of the published list (the best Iran pings are kept)
BATCH = 250
CURL_WORKERS = 48
MAX_UNVERIFIED = 15       # configs from Iran lists published while no Iran check could answer for them
UNVERIFIED_HOURS = 48     # ... and dropped if still unverified after this long


def log(*a):
    print(*a, file=sys.stderr, flush=True)


def http_get(url, timeout=30, headers=None):
    req = urllib.request.Request(url, headers={"User-Agent": UA, **(headers or {})})
    with urllib.request.urlopen(req, timeout=timeout) as r:
        return r.read(16 * 1024 * 1024).decode("utf-8", "ignore")


def b64decode(s):
    s = re.sub(r"\s+", "", s)
    s += "=" * (-len(s) % 4)
    for fn in (base64.b64decode, base64.urlsafe_b64decode):
        try:
            return fn(s).decode("utf-8", "ignore")
        except Exception:
            pass
    return None


# ---------------------------------------------------------------- sources

def read_sources(path):
    """
    [(source, kind)]: "iran" = a list maintained for use inside Iran, "near" = servers in countries close
    to Iran (low latency), "" = anything else.
    """
    out = []
    for l in (l.strip() for l in Path(path).read_text().splitlines()):
        if not l or l.startswith("#"):
            continue
        kind, _, rest = l.partition(" ")
        out.append((rest.strip(), kind) if kind in ("iran", "near") and rest else (l, ""))
    return out


def fetch_source(src):
    url = f"https://t.me/s/{src[3:]}" if src.startswith("tg:") else src
    text = http_get(url)
    if src.startswith("tg:"):
        text = html.unescape(re.sub(r"<br\s*/?>", "\n", text))
    elif "://" not in text[:5000]:
        text = b64decode(text) or text
    links = LINK_RE.findall(text)
    # Telegram posts often glue punctuation to the end of a link
    return [l.rstrip(".,;)]}") for l in links][:MAX_PER_SOURCE]


def crawl(sources):
    """[(link, kind)] from every source; failing sources are skipped."""
    links = []
    with cf.ThreadPoolExecutor(8) as ex:
        futs = {ex.submit(fetch_source, src): (src, kind) for src, kind in sources}
        for f in cf.as_completed(futs):
            src, kind = futs[f]
            try:
                got = f.result()
                log(f"  {len(got):6d}  {'[' + kind + '] ' if kind else ''}{src}")
                links += [(l, kind) for l in got]
            except Exception as e:
                log(f"  failed  {src}: {e}")
    return links


CDN_NETS = ("ws", "grpc", "httpupgrade", "xhttp", "splithttp", "h2", "http")


def dpi_fragile(c):
    """
    What Iran's 2026 filtering (protocol allowlist + ML-based DPI) identifies and blocks quickly:
      - anything without TLS: Shadowsocks, and VLESS / VMess / Trojan in plaintext (incl. ws on port 80)
      - plain TLS over raw TCP without XTLS-Vision ("TLS in TLS" is fingerprinted)
    Kept: VLESS/Trojan + Reality, and TLS over CDN transports (ws, grpc, httpupgrade, xhttp, h2).
    """
    x = c["x"]
    if c["proto"] == "ss":
        return True
    sec = x.get("security")
    if sec == "reality":
        return False
    if sec != "tls":
        return True
    net = x.get("network") or "tcp"
    return net not in CDN_NETS and "vision" not in (x.get("flow") or "")


def tier(c, kind):
    """0 = from a list maintained for Iran, 1 = Reality, 2 = TLS over CDN / other."""
    if kind == "iran":
        return 0
    return 1 if c["x"].get("security") == "reality" else 2


# ---------------------------------------------------------------- latency estimate from Iran

CF_RANGES = ["173.245.48.0/20", "103.21.244.0/22", "103.22.200.0/22", "103.31.4.0/22", "141.101.64.0/18",
             "108.162.192.0/18", "190.93.240.0/20", "188.114.96.0/20", "197.234.240.0/22", "198.41.128.0/17",
             "162.158.0.0/15", "104.16.0.0/13", "104.24.0.0/14", "172.64.0.0/13", "131.0.72.0/22"]


def _in_cf(ip):
    import ipaddress
    try:
        a = ipaddress.ip_address(ip)
        return any(a in ipaddress.ip_network(r) for r in CF_RANGES)
    except ValueError:
        return False


def behind_cdn(c):
    """True if the address is a Cloudflare IP (directly or via DNS): Iran's TCP check then only reaches the edge."""
    a = c["address"]
    if not is_ip(a):
        try:
            a = socket.gethostbyname(a)
        except Exception:
            return False
    return _in_cf(a)


CDN_PENALTY = 150   # edge -> origin is unknown; this keeps CDN configs from outranking a genuinely close server
MAX_EST_MS = 260    # nothing slower than this from Iran is published


def estimate(e):
    """Estimated latency from Iran: the measured TCP time, plus a penalty when that only reached a CDN edge."""
    if e.get("ir") is None:
        return MAX_EST_MS if e.get("unverified") else None
    return e["ir"] + (CDN_PENALTY if e.get("cdn") else 0)


# ---------------------------------------------------------------- parsing (mirrors the app's LinkParser)

def split_host_port(s):
    if s.startswith("["):
        host, _, rest = s[1:].partition("]")
        port = rest[1:] if rest.startswith(":") else ""
    else:
        host, _, port = s.rpartition(":")
    try:
        p = int(port)
    except ValueError:
        return None
    return (host, p) if host and 0 < p < 65536 else None


def udecode(s):
    return urllib.parse.unquote(s.replace("+", "%2B"))


def parse(link):
    scheme = link.split("://", 1)[0].lower()
    try:
        if scheme == "vmess":
            return parse_vmess(link)
        if scheme in ("vless", "trojan"):
            return parse_std(link, scheme)
        if scheme == "ss":
            return parse_ss(link)
    except Exception:
        return None
    return None


def parse_vmess(link):
    o = json.loads(b64decode(link[8:]) or "{}")
    f = lambda k: str(o.get(k, "") or "")
    hp = (f("add"), int(f("port") or 0))
    if not hp[0] or not 0 < hp[1] < 65536 or not f("id"):
        return None
    tls = f("tls")
    x = dict(uuid=f("id"), alterId=int(f("aid") or 0), method=f("scy") or "auto", network=f("net") or "tcp",
             headerType=f("type"), host=f("host"), path=f("path"), serviceName=f("path"),
             security="" if tls == "none" else tls, sni=f("sni"), alpn=f("alpn"), fingerprint=f("fp"))
    return dict(proto="vmess", address=hp[0], port=hp[1], x=x)


def parse_std(link, proto):
    rest = link.split("://", 1)[1]
    main = rest.split("#", 1)[0]
    query = {}
    if "?" in main:
        main, qs = main.split("?", 1)
        for part in qs.split("&"):
            if "=" in part:
                k, v = part.split("=", 1)
                query[k] = udecode(v)
    main = main.rstrip("/")
    if "@" not in main:
        return None
    user, hostport = main.rsplit("@", 1)
    hp = split_host_port(hostport)
    if not hp or not user:
        return None
    q = query.get
    sec = q("security") or ("tls" if proto == "trojan" else "")
    x = dict(uuid=udecode(user), encryption=q("encryption") or "none", flow=q("flow", ""), network=q("type") or "tcp",
             security="" if sec == "none" else sec, sni=q("sni") or q("peer", ""), alpn=q("alpn", ""),
             fingerprint=q("fp", ""), publicKey=q("pbk", ""), shortId=q("sid", ""), spiderX=q("spx", ""),
             host=q("host", ""), path=q("path", ""), headerType=q("headerType", ""), serviceName=q("serviceName", ""),
             mode=q("mode", ""), allowInsecure=q("allowInsecure") == "1" or q("insecure") == "1")
    if x["security"] == "reality" and not x["publicKey"]:
        return None
    return dict(proto=proto, address=hp[0], port=hp[1], x=x)


def parse_ss(link):
    raw = link[5:]
    main = raw.split("#", 1)[0].split("?", 1)[0].rstrip("/")
    if "@" not in main:
        main = b64decode(main) or ""
    if "@" not in main:
        return None
    userinfo, hostport = main.rsplit("@", 1)
    creds = udecode(userinfo) if ":" in userinfo else (b64decode(userinfo) or "")
    hp = split_host_port(hostport)
    if not hp or ":" not in creds:
        return None
    method, password = creds.split(":", 1)
    return dict(proto="ss", address=hp[0], port=hp[1], x=dict(method=method, uuid=password))


def key_of(c):
    x = c["x"]
    return "|".join(str(v) for v in (c["proto"], c["address"].lower(), c["port"], x.get("uuid"), x.get("network"),
                                      x.get("path"), x.get("host"), x.get("sni"), x.get("security"), x.get("publicKey")))


# ---------------------------------------------------------------- Xray outbound (mirrors XrayConfigBuilder)

def outbound(c, tag):
    # Flat "settings" (address, port, user fields directly in settings): Xray 26.12.22 removed the old
    # settings.vnext[] / settings.servers[] layout; the flat one also works on older Xray (tested on 26.11.9)
    x, a, p = c["x"], c["address"], c["port"]
    proto = c["proto"]
    settings = {"address": a, "port": p}
    if proto == "vmess":
        settings.update(id=x["uuid"], security=x.get("method") or "auto")
    elif proto == "vless":
        settings.update(id=x["uuid"], encryption=x.get("encryption") or "none")
        if x.get("flow"):
            settings["flow"] = x["flow"]
    elif proto == "trojan":
        settings["password"] = x["uuid"]
        if x.get("flow"):
            settings["flow"] = x["flow"]
    else:
        settings.update(method=x["method"], password=x["uuid"])
    out = {"tag": tag, "protocol": "shadowsocks" if proto == "ss" else proto, "settings": settings}
    if proto != "ss":
        out["streamSettings"] = stream(c)
    return out


def stream(c):
    x = c["x"]
    net = x.get("network") or "tcp"
    net = "h2" if net == "http" else net
    path = x.get("path") or "/"
    # CDN configs often set only the SNI; the Host header needs the domain too (same as the app)
    host = x.get("host") or (x.get("sni", "") if not is_ip(x.get("sni", "")) else "")
    s = {"network": net}
    if net == "ws":
        s["wsSettings"] = {"path": path, **({"host": host} if host else {})}
    elif net == "grpc":
        s["grpcSettings"] = {"serviceName": x.get("serviceName") or x.get("path", ""), "multiMode": x.get("mode") == "multi"}
    elif net == "httpupgrade":
        s["httpupgradeSettings"] = {"path": path, **({"host": host} if host else {})}
    elif net in ("xhttp", "splithttp"):
        s["xhttpSettings"] = {"path": path, "mode": x.get("mode") or "auto", **({"host": host} if host else {})}
    elif net == "h2":
        s["httpSettings"] = {"path": path, **({"host": [h.strip() for h in host.split(",")]} if host else {})}
    elif net == "kcp":
        s["kcpSettings"] = {"header": {"type": x.get("headerType") or "none"}, **({"seed": x["path"]} if x.get("path") else {})}
    elif net in ("tcp", "raw") and x.get("headerType") == "http":
        s["tcpSettings"] = {"header": {"type": "http", "request": {"path": [path], "headers": {"Host": [host or c["address"]]}}}}
    sec = x.get("security", "")
    if sec == "tls":
        t = {"serverName": x.get("sni") or host.split(",")[0].strip() or c["address"], "fingerprint": x.get("fingerprint") or "chrome"}
        # Xray 26 rejects "allowInsecure"; such configs are pinned to the certificate the server presents
        if c.get("pin"):
            t["pinnedPeerCertSha256"] = c["pin"]
        if x.get("alpn"):
            t["alpn"] = [v.strip() for v in x["alpn"].split(",")]
        s["security"], s["tlsSettings"] = "tls", t
    elif sec == "reality":
        s["security"] = "reality"
        s["realitySettings"] = {"serverName": x.get("sni", ""), "fingerprint": x.get("fingerprint") or "chrome",
                                "publicKey": x.get("publicKey", ""), "shortId": x.get("shortId", ""), "spiderX": x.get("spiderX", "")}
    else:
        s["security"] = "none"
    return s


# ---------------------------------------------------------------- certificate pins for allowInsecure configs

def is_ip(s):
    return bool(s) and (":" in s or all(ch.isdigit() or ch == "." for ch in s))


def cert_pin(c):
    x = c["x"]
    sni = x.get("sni") or x.get("host", "").split(",")[0].strip() or c["address"]
    ctx = ssl.create_default_context()
    ctx.check_hostname = False
    ctx.verify_mode = ssl.CERT_NONE
    try:
        with socket.create_connection((c["address"], c["port"]), timeout=6) as raw:
            with ctx.wrap_socket(raw, server_hostname=None if is_ip(sni) else sni) as t:
                return hashlib.sha256(t.getpeercert(binary_form=True)).hexdigest()
    except Exception:
        return None


def add_pins(configs):
    insecure = [c for c in configs if c["x"].get("security") == "tls" and c["x"].get("allowInsecure")]
    with cf.ThreadPoolExecutor(32) as ex:
        for c, pin in zip(insecure, ex.map(cert_pin, insecure)):
            c["pin"] = pin
    log(f"  certificate pins: {sum(1 for c in insecure if c.get('pin'))}/{len(insecure)} insecure-TLS configs")


# ---------------------------------------------------------------- real delay through Xray

def xray_config(items, base_port):
    return {
        "log": {"loglevel": "none"},
        "inbounds": [{"tag": f"in{i}", "listen": "127.0.0.1", "port": base_port + i, "protocol": "socks",
                      "settings": {"udp": False}} for i in range(len(items))],
        "outbounds": [outbound(c, f"out{i}") for i, c in enumerate(items)],
        "routing": {"rules": [{"type": "field", "inboundTag": [f"in{i}"], "outboundTag": f"out{i}"} for i in range(len(items))]},
    }


def xray_accepts(xray, items, workdir):
    path = Path(workdir, "check.json")
    path.write_text(json.dumps(xray_config(items, 20000)))
    r = subprocess.run([xray, "run", "-test", "-c", str(path)], capture_output=True, timeout=60)
    if r.returncode != 0 and len(items) == 1 and not REJECTED:
        # Show once why Xray refuses a config, so a breaking Xray release is visible in the log
        REJECTED.append(1)
        lines = (r.stdout + r.stderr).decode(errors="replace").strip().splitlines()
        log(f"  xray rejected a config: {lines[-1][:400] if lines else r.returncode}")
    return r.returncode == 0


REJECTED = []


def valid_subset(xray, items, workdir):
    """Xray refuses the whole file if one outbound is malformed: bisect until only valid ones remain."""
    if not items:
        return []
    if xray_accepts(xray, items, workdir):
        return items
    if len(items) == 1:
        return []
    mid = len(items) // 2
    return valid_subset(xray, items[:mid], workdir) + valid_subset(xray, items[mid:], workdir)


def curl_delay(port):
    best = None
    for _ in range(2):
        try:
            r = subprocess.run(["curl", "-s", "-o", "/dev/null", "-w", "%{http_code} %{time_total}", "-x",
                                f"socks5h://127.0.0.1:{port}", "--connect-timeout", "8", "-m", "10", TEST_URL],
                               capture_output=True, text=True, timeout=15)
            code, t = r.stdout.split()
            if code == "204":
                ms = int(float(t) * 1000)
                best = ms if best is None else min(best, ms)
        except Exception:
            pass
        if best is None:
            break   # first try failed: don't spend a second one
    return best


def wait_port(port, timeout=10):
    end = time.time() + timeout
    while time.time() < end:
        with socket.socket() as s:
            if s.connect_ex(("127.0.0.1", port)) == 0:
                return True
        time.sleep(0.2)
    return False


def real_delays(xray, configs):
    """Returns {key: delay_ms} for every config whose request through Xray succeeded."""
    result = {}
    with tempfile.TemporaryDirectory() as wd:
        for start in range(0, len(configs), BATCH):
            items = valid_subset(xray, configs[start:start + BATCH], wd)
            if not items:
                continue
            path = Path(wd, "run.json")
            path.write_text(json.dumps(xray_config(items, 20000)))
            proc = subprocess.Popen([xray, "run", "-c", str(path)], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
            try:
                if not wait_port(20000 + len(items) - 1):
                    log("  xray did not start")
                    continue
                with cf.ThreadPoolExecutor(CURL_WORKERS) as ex:
                    for c, ms in zip(items, ex.map(curl_delay, [20000 + i for i in range(len(items))])):
                        if ms is not None:
                            result[c["key"]] = ms
            finally:
                proc.kill()
                proc.wait()
            log(f"  real delay: {min(start + BATCH, len(configs))}/{len(configs)} tested, {len(result)} working")
    return result


# ---------------------------------------------------------------- reachability from Iran

class Throttle:
    """
    Serialises a free API's requests [gap] seconds apart and waits out HTTP 429 / 5xx (Retry-After, else
    exponential backoff). GitHub runners share IPs, so being rate-limited is normal, not an error: past
    [budget] seconds of waiting in one run the API is given up and its answers become "unknown".
    """

    def __init__(self, name, gap, budget):
        self.name, self.gap, self.budget = name, gap, budget
        self.lock = threading.Lock()
        self.next_at = 0.0
        self.waited = 0.0
        self.given_up = False
        self.requests = 0
        self.limited = 0

    def call(self, fn):
        for attempt in range(6):
            if self.given_up:
                raise GaveUp(self.name)
            with self.lock:
                pause = self.next_at - time.time()
                if pause > 0:
                    time.sleep(pause)
                self.next_at = time.time() + self.gap
                self.requests += 1
            try:
                return fn()
            except urllib.error.HTTPError as e:
                if e.code != 429 and e.code < 500:
                    raise
                retry = e.headers.get("Retry-After") if e.headers else None
                delay = float(retry) if retry and retry.isdigit() else min(15 * 2 ** attempt, 120)
                with self.lock:
                    self.limited += 1
                    self.waited += delay
                    if self.waited > self.budget and not self.given_up:
                        self.given_up = True
                        log(f"  {self.name}: still rate-limited after {int(self.waited)} s of waiting; giving up for this run")
                    self.next_at = max(self.next_at, time.time() + delay)
        raise GaveUp(self.name)

    def summary(self):
        return f"{self.name}: {self.requests} requests, {self.limited} rate-limited, {int(self.waited)} s waited" + \
            (", gave up" if self.given_up else "")


class GaveUp(Exception):
    pass


def http_json(url, data=None, timeout=20):
    body = json.dumps(data).encode() if data is not None else None
    req = urllib.request.Request(url, data=body, headers={"User-Agent": UA, "Accept": "application/json",
                                                         **({"Content-Type": "application/json"} if body else {})})
    with urllib.request.urlopen(req, timeout=timeout) as r:
        return json.loads(r.read(4 * 1024 * 1024).decode("utf-8", "ignore"))


class CheckHost:
    """TCP connect from check-host.net's nodes in Iran (the domain is resolved inside Iran too)."""
    API = "https://check-host.net"

    def __init__(self):
        self.t = Throttle("check-host", gap=1.5, budget=900)
        self.nodes = []
        try:
            data = self.t.call(lambda: http_json(f"{self.API}/nodes/hosts"))
            for name, info in data.get("nodes", {}).items():
                loc = info.get("location", []) if isinstance(info, dict) else []
                if loc and str(loc[0]).lower() == "ir":
                    self.nodes.append(name)
        except Exception as e:
            log(f"  check-host nodes unavailable: {e}")
        log(f"  check-host Iran nodes: {self.nodes or 'none'}")

    def check(self, targets):
        """{(host, port): (ms, verdict)} for every target it could answer. Submit all, then collect: 2 requests per target."""
        if not self.nodes:
            return {}
        pending = {}
        for host, port in targets:
            target = f"[{host}]:{port}" if ":" in host else f"{host}:{port}"
            q = urllib.parse.urlencode([("host", target)] + [("node", n) for n in self.nodes])
            try:
                rid = self.t.call(lambda: http_json(f"{self.API}/check-tcp?{q}")).get("request_id")
                if rid:
                    pending[(host, port)] = rid
            except GaveUp:
                break
            except Exception as e:
                log(f"  check-host {target}: {e}")
        out = {}
        for round_ in range(3):
            if not pending:
                break
            time.sleep(10)   # results take a few seconds; submitting took long enough for most of them already
            for hp, rid in list(pending.items()):
                try:
                    res = self.t.call(lambda: http_json(f"{self.API}/check-result/{rid}"))
                except GaveUp:
                    return out
                except Exception:
                    continue
                done = all(res.get(n) is not None for n in self.nodes)
                if done or round_ == 2:
                    out[hp] = self._verdict(res)
                    del pending[hp]
        return out

    def _verdict(self, res):
        times, answered = [], 0
        for n in self.nodes:
            v = res.get(n)
            if not isinstance(v, list) or not v:
                continue
            answered += 1
            first = v[0]
            if isinstance(first, dict) and first.get("time") is not None:
                times.append(int(float(first["time"]) * 1000))
        if times:
            return max(1, min(times)), "ok"
        return None, "blocked" if answered else "unknown"


class Globalping:
    """TCP ping from Globalping probes in Iran (volunteer probes; used for what check-host couldn't answer)."""
    API = "https://api.globalping.io/v1"

    def __init__(self):
        self.t = Throttle("globalping", gap=1.0, budget=600)
        self.probes = 0
        try:
            probes = self.t.call(lambda: http_json(f"{self.API}/probes"))
            self.probes = sum(1 for p in probes if p.get("location", {}).get("country") == "IR")
        except Exception as e:
            log(f"  globalping probes unavailable: {e}")
        log(f"  globalping Iran probes: {self.probes}")

    def check(self, targets, limit=100):
        """Anonymous use allows a few hundred probe-tests an hour: at most [limit] targets, 2 probes each."""
        if not self.probes:
            return {}
        pending = {}
        for host, port in list(targets)[:limit]:
            body = {"type": "ping", "target": host, "locations": [{"country": "IR"}], "limit": min(2, self.probes),
                    "measurementOptions": {"packets": 2, "protocol": "TCP", "port": port}}
            try:
                mid = self.t.call(lambda: http_json(f"{self.API}/measurements", data=body)).get("id")
                if mid:
                    pending[(host, port)] = mid
            except GaveUp:
                break
            except Exception as e:
                log(f"  globalping {host}:{port}: {e}")
        out = {}
        for round_ in range(3):
            if not pending:
                break
            time.sleep(8)
            for hp, mid in list(pending.items()):
                try:
                    m = self.t.call(lambda: http_json(f"{self.API}/measurements/{mid}"))
                except GaveUp:
                    return out
                except Exception:
                    continue
                if m.get("status") == "in-progress" and round_ < 2:
                    continue
                del pending[hp]
                mins, answered = [], 0
                for r in m.get("results", []):
                    res = r.get("result", {})
                    if res.get("status") != "finished":
                        continue
                    answered += 1
                    st = res.get("stats") or {}
                    if st.get("min") is not None and (st.get("loss") or 0) < 100:
                        mins.append(int(st["min"]))
                out[hp] = (max(1, min(mins)), "ok") if mins else (None, "blocked" if answered else "unknown")
        return out


class IranCheck:
    """
    Reachability from Iran, by (host, port): each address is checked once per run (many configs share one CDN
    IP), with check-host first and Globalping for what it couldn't answer. "unknown" = no answer from either.
    """

    def __init__(self):
        self.ch = CheckHost()
        self.gp = Globalping()

    def check_all(self, configs):
        targets = list(dict.fromkeys((c["address"], c["port"]) for c in configs))
        got = self.ch.check(targets)
        rest = [t for t in targets if got.get(t, (None, "unknown"))[1] == "unknown"]
        if rest:
            got.update({t: v for t, v in self.gp.check(rest).items() if v[1] != "unknown"})
        counts = {}
        for t in targets:
            v = got.get(t, (None, "unknown"))[1]
            counts[v] = counts.get(v, 0) + 1
        log(f"  Iran check: {len(targets)} addresses for {len(configs)} configs -> {counts}")
        log(f"  {self.ch.t.summary()}; {self.gp.t.summary()}")
        return {c["key"]: got.get((c["address"], c["port"]), (None, "unknown")) for c in configs}


# ---------------------------------------------------------------- output

def rename(link, name):
    if link.startswith("vmess://"):
        o = json.loads(b64decode(link[8:]))
        o["ps"] = name
        return "vmess://" + base64.b64encode(json.dumps(o, ensure_ascii=False).encode()).decode()
    return link.split("#", 1)[0] + "#" + urllib.parse.quote(name)


def write_output(out, entries):
    # Lowest estimated latency from Iran first; lists maintained for Iran / close countries get a small bonus
    for e in entries:
        e["est"] = estimate(e)
    entries[:] = [e for e in entries if e["est"] is not None and e["est"] <= MAX_EST_MS]
    # Unverified ones (no Iran check could answer) always come after every verified one
    entries.sort(key=lambda e: (bool(e.get("unverified")), e["est"] - (40 if e.get("tier") == 0 else 0) - (20 if e.get("near") else 0)))
    entries[:] = entries[:MAX_KEEP]
    lines = []
    for i, e in enumerate(entries, 1):
        ping = "IR ?" if e.get("unverified") else f"IR ~{e['est']}ms"
        mark = " | IR-list" if e.get("tier") == 0 else (" | CDN" if e.get("cdn") else "")
        lines.append(rename(e["link"], f"Netino {i:02d} | {e['proto'].upper()} | {ping}{mark}"))
    plain = "\n".join(lines) + "\n"
    out.mkdir(parents=True, exist_ok=True)
    (out / "sub_plain.txt").write_text(plain)
    (out / "sub.txt").write_text(base64.b64encode(plain.encode()).decode() + "\n")
    now = datetime.now(timezone.utc).strftime("%Y-%m-%d %H:%M UTC")
    (out / "state.json").write_text(json.dumps({"updated": now, "configs": entries}, indent=1, ensure_ascii=False))
    unverified = sum(1 for e in entries if e.get("unverified"))
    (out / "README.md").write_text(
        f"# Netino built-in subscription\n\nUpdated {now} — {len(entries)} configs, each passing a real-delay test "
        "and a TCP check from Iran (check-host.net, or Globalping's Iran probes)"
        + (f"; {unverified} from lists maintained for Iran are not verified from Iran yet (marked `IR ?`)" if unverified else "")
        + ". Generated by `.github/workflows/configs.yml` on the main branch.\n\n"
        "Subscription link: `https://raw.githubusercontent.com/az09rez/netino/configs/sub.txt`\n")


# ---------------------------------------------------------------- main

def test(xray, configs, ir, ir_limit=None):
    """Real delay first (cheap, local), then the Iran check for the ones that work."""
    add_pins(configs)
    delays = real_delays(xray, configs)
    # Configs from Iran-maintained lists always get their Iran check, then the fastest of the rest
    working = sorted((c for c in configs if c["key"] in delays), key=lambda c: (not c.get("kind"), delays[c["key"]]))
    if ir_limit is not None:
        working = working[:ir_limit]
    log(f"  Iran check for {len(working)} configs")
    verdicts = ir.check_all(working)
    return delays, working, verdicts


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("mode", choices=["recheck", "discover"])
    ap.add_argument("--xray", default="xray")
    ap.add_argument("--sources", default=str(Path(__file__).with_name("sources.txt")))
    ap.add_argument("--out", default="out")
    args = ap.parse_args()
    out = Path(args.out)

    # Sanity: without internet on the runner every config would look dead and the list would be wiped
    if subprocess.run(["curl", "-s", "-o", "/dev/null", "-m", "10", TEST_URL]).returncode != 0:
        sys.exit("runner has no internet access; keeping the current list")

    state_file = out / "state.json"
    old = json.loads(state_file.read_text())["configs"] if state_file.exists() else []
    ir = IranCheck()
    now = int(time.time())

    # 1. re-test the current list; a config that fails either test is removed
    existing = []
    for e in old:
        c = parse(e["link"])
        if c and not dpi_fragile(c):
            c.update(key=key_of(c), link=e["link"], added=e.get("added", now),
                     kind="iran" if e.get("tier") == 0 else ("near" if e.get("near") else ""))
            existing.append(c)
    log(f"recheck: {len(existing)} configs")
    delays, working, verdicts = test(args.xray, existing, ir)
    kept = []
    for c in working:
        ms, verdict = verdicts.get(c["key"], (None, "unknown"))
        if verdict == "blocked":
            continue
        prev = next((e for e in old if e["link"] == c["link"]), {})
        # Unknown this time: keep what was known; an unverified one only for so long
        unverified = verdict != "ok" and prev.get("unverified", False)
        if unverified and now - c["added"] > UNVERIFIED_HOURS * 3600:
            continue
        kept.append(dict(link=c["link"], key=c["key"], proto=c["proto"], added=c["added"], checked=now,
                         delay=delays[c["key"]], ir=ms if ms is not None else prev.get("ir"), tier=tier(c, c["kind"]),
                         near=c["kind"] == "near", cdn=behind_cdn(c), unverified=unverified))
    log(f"recheck: kept {len(kept)}/{len(existing)}")

    # 2. daily: crawl, test and add new configs
    if args.mode == "discover":
        log("crawling sources")
        links = crawl(read_sources(args.sources))
        known = {e["key"] for e in kept}
        fresh = {}
        fragile = 0
        for l, kind in links:
            c = parse(l)
            if not c:
                continue
            if dpi_fragile(c):
                fragile += 1
                continue
            c["key"] = key_of(c)
            if c["key"] in known:
                continue
            if c["key"] in fresh:
                if kind == "iran" or (kind == "near" and fresh[c["key"]]["kind"] == ""):
                    fresh[c["key"]]["kind"] = kind
            else:
                c.update(link=l, added=now, kind=kind)
                fresh[c["key"]] = c
        # Every config from Iran / near-Iran lists is tested; the rest is sampled
        iran_first = [c for c in fresh.values() if c["kind"]]
        others = [c for c in fresh.values() if not c["kind"]]
        random.shuffle(others)
        candidates = (iran_first + others)[:MAX_NEW_TESTS]
        log(f"discover: {len(links)} links, {fragile} DPI-fragile skipped, {len(fresh)} new unique "
            f"({len(iran_first)} from Iran / near-Iran lists), testing {len(candidates)}")
        delays, working, verdicts = test(args.xray, candidates, ir, ir_limit=MAX_IR_CHECKS)
        added = unverified = 0
        room = MAX_UNVERIFIED - sum(1 for e in kept if e.get("unverified"))
        for c in working:
            ms, verdict = verdicts.get(c["key"], (None, "unknown"))
            # New configs need a positive answer from Iran; without any answer, only a few from lists kept for Iran
            if verdict == "ok":
                added += 1
            elif verdict == "unknown" and c["kind"] == "iran" and unverified < room:
                unverified += 1
            else:
                continue
            kept.append(dict(link=c["link"], key=c["key"], proto=c["proto"], added=now, checked=now,
                             delay=delays[c["key"]], ir=ms, tier=tier(c, c["kind"]), near=c["kind"] == "near", cdn=behind_cdn(c),
                             unverified=verdict != "ok"))
        log(f"discover: added {added} verified from Iran, {unverified} unverified from Iran lists")

    # Losing everything at once points at the runner or the network, not at every server dying together
    if len(old) >= 10 and not kept:
        sys.exit("every config failed at once (more likely a runner/network problem); keeping the current list")
    write_output(out, kept)
    log(f"published {len(kept)} configs")


if __name__ == "__main__":
    main()
