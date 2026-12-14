#!/usr/bin/env python3
"""VoiceNav bridge: Funbit telemetry -> UDP for the Android app + map HTTP server."""
import argparse
import gzip
import json
import math
import os
import re
import socket
import subprocess
import sys
import threading
import time
import urllib.request
from datetime import date
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from urllib.parse import parse_qs, urlparse

HERE = Path(__file__).resolve().parent
ROOT = HERE.parent
PARSER = ROOT / "tools" / "ets2_map_parser.py"
DEFAULT_API = "http://127.0.0.1:25555/api/ets2/telemetry"
MODES = ("rad_cw", "rad_ccw", "unit_cw", "unit_ccw")
FALLBACK_MODE = "unit_ccw"


def to_float(value, default=0.0):
    try:
        result = float(value)
        return result if math.isfinite(result) else default
    except (TypeError, ValueError):
        return default


def to_int(value, default=0):
    try:
        return int(float(value))
    except (TypeError, ValueError):
        return default


def parse_iso_seconds(value):
    """Funbit dates are relative to 0001-01-01T00:00:00Z; convert to seconds."""
    if value is None:
        return 0
    if isinstance(value, (int, float)):
        return max(0, int(value))
    text = str(value).strip()
    if not text:
        return 0
    try:
        return max(0, int(float(text)))
    except ValueError:
        pass
    m = re.match(r"(\d{4})-(\d{2})-(\d{2})[T ](\d{2}):(\d{2}):(\d{2})", text)
    if not m:
        return 0
    try:
        d = date(int(m.group(1)), int(m.group(2)), int(m.group(3)))
        days = d.toordinal() - date(1, 1, 1).toordinal()
    except ValueError:
        return 0
    return max(0, days * 86400 + int(m.group(4)) * 3600 + int(m.group(5)) * 60 + int(m.group(6)))


def convert_heading(raw, mode):
    if mode == "rad_cw":
        deg = raw * 180.0 / 3.14159265
    elif mode == "rad_ccw":
        deg = -raw * 180.0 / 3.14159265
    elif mode == "unit_cw":
        deg = raw * 360.0
    else:
        deg = -raw * 360.0
    return deg % 360.0


class HeadingCalibrator:
    """Auto-detects Funbit heading units/orientation from movement.

    Funbit documentation/SDK store placement.heading in 0..1 counterclockwise;
    rad_* modes are kept for builds that output radians. Fallback is unit_ccw
    until enough forward-motion samples are collected.
    """

    def __init__(self, requested):
        self.forced = requested if requested in MODES else None
        self.mode = self.forced or FALLBACK_MODE
        self.prev = None
        self.prev_speed = 0.0
        self.prev_gear = 0
        self.scores = {m: 0.0 for m in MODES}
        self.counts = {m: 0 for m in MODES}

    def update(self, x, z, raw, speed, gear):
        if self.forced:
            return self.mode
        now = time.time()
        if self.prev is not None:
            ptime, px, pz = self.prev
            dt = now - ptime
            moved = math.hypot(x - px, z - pz)
            if (
                dt > 0.15 and dt < 3.0
                and moved > 2.0
                and speed > 5.0 and self.prev_speed > 5.0
                and gear >= 0 and self.prev_gear >= 0
            ):
                motion = math.degrees(math.atan2(x - px, -(z - pz))) % 360.0
                for m in MODES:
                    err = abs(((convert_heading(raw, m) - motion + 180.0) % 360.0) - 180.0)
                    self.scores[m] += err
                    self.counts[m] += 1
                if sum(self.counts.values()) >= 3:
                    best = min(MODES, key=lambda m: self.scores[m] / self.counts[m])
                    if best != self.mode:
                        self.mode = best
                        print(f"heading mode -> {best}", flush=True)
        self.prev = (now, x, z)
        self.prev_speed = speed
        self.prev_gear = gear
        return self.mode


def build_dashboard(data):
    truck = data.get("truck") or {}
    trailer = data.get("trailer") or {}
    job = data.get("job") or {}
    nav = data.get("navigation") or {}
    game = data.get("game") or {}
    cargo = trailer.get("name") or job.get("cargo") or ""
    return {
        "speedLimit": to_int(nav.get("speedLimit"), 0),
        "fuel": to_float(truck.get("fuel"), 0.0),
        "fuelCapacity": to_float(truck.get("fuelCapacity"), 0.0),
        "gear": to_int(truck.get("displayedGear", truck.get("gear", 0)), 0),
        "odometer": to_float(truck.get("odometer"), 0.0),
        "cargo": str(cargo or ""),
        "cargoMass": to_float(trailer.get("mass"), 0.0),
        "income": to_int(job.get("income"), 0),
        "jobSource": str(job.get("sourceCity") or ""),
        "jobDestination": str(job.get("destinationCity") or ""),
        "navDistance": to_float(nav.get("estimatedDistance"), 0.0),
        "navEta": parse_iso_seconds(nav.get("estimatedTime")),
        "rest": parse_iso_seconds(game.get("nextRestStopTime")),
    }


class Bridge:
    def __init__(self, args, maps):
        self.api = args.api
        self.udp_port = args.udp_port
        self.http_port = args.http_port or (args.udp_port + 2)
        self.interval = max(0.05, args.interval)
        self.radius = args.radius
        self.maps = maps
        self.cache = Path(args.cache).expanduser()
        self.cache.mkdir(parents=True, exist_ok=True)
        self.map_out = self.cache / "ets2_map.json"
        self.map_lock = threading.Lock()
        self.calibrator = HeadingCalibrator(args.heading_mode)
        self.last_x = 0.0
        self.last_z = 0.0
        targets = [("255.255.255.255", args.udp_port)]
        targets.extend((host, args.udp_port) for host in args.udp_host)
        self.targets = list(dict.fromkeys(targets))
        self.sock = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
        self.sock.setsockopt(socket.SOL_SOCKET, socket.SO_BROADCAST, 1)
        try:
            self.sock.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
        except OSError:
            pass
        self.udp_bound = False
        try:
            self.sock.bind(("", args.udp_port))
            self.udp_bound = True
        except OSError as exc:
            print(f"UDP {args.udp_port} busy ({exc}); sending from ephemeral port, discovery responses disabled", flush=True)
        self.sock.setblocking(False)

    def poll_discovery(self):
        if not self.udp_bound:
            return
        while True:
            try:
                data, addr = self.sock.recvfrom(4096)
            except BlockingIOError:
                return
            except OSError:
                return
            try:
                msg = json.loads(data.decode("utf-8", "ignore"))
            except Exception:
                continue
            if isinstance(msg, dict) and msg.get("voicenav") == "discover":
                target = (addr[0], addr[1])
                if target not in self.targets:
                    self.targets.append(target)
                try:
                    self.sock.sendto(json.dumps({"voicenav": "pong"}).encode("utf-8"), addr)
                    print(f"discovery from {addr[0]}:{addr[1]} (unicast telemetry enabled)", flush=True)
                except OSError:
                    pass

    def send(self, obj):
        payload = json.dumps(obj, separators=(",", ":"), ensure_ascii=False).encode("utf-8")
        for host, port in self.targets:
            try:
                self.sock.sendto(payload, (host, port))
            except OSError as exc:
                print(f"UDP send {host}:{port} failed: {exc}", flush=True)

    def build_map(self, x, z):
        if not self.maps:
            return None, "map is not configured; run bridge with --map (base first, mods after)"
        if not PARSER.exists():
            return None, f"map parser not found: {PARSER}"
        with self.map_lock:
            cmd = [
                sys.executable, str(PARSER),
                "--x", f"{x:.2f}", "--z", f"{z:.2f}",
                "--radius", str(self.radius),
                "--out", str(self.map_out),
                "--cache", str(self.cache),
            ]
            for path in self.maps:
                cmd.extend(["--map", str(path)])
            try:
                proc = subprocess.run(cmd, capture_output=True, text=True, timeout=180)
            except Exception as exc:
                return None, f"map parser error: {exc}"
            if proc.returncode != 0:
                message = (proc.stderr or proc.stdout or "").strip()
                return None, f"map parser failed: {message[:600]}"
            try:
                return self.map_out.read_bytes(), None
            except OSError as exc:
                return None, f"map output read failed: {exc}"


class MapHandler(BaseHTTPRequestHandler):
    bridge = None
    server_version = "VoiceNavBridge/1.0"

    def do_GET(self):
        parsed = urlparse(self.path)
        if parsed.path in ("/map.json", "/ets2_map.json"):
            qs = parse_qs(parsed.query)
            try:
                x = float(qs.get("x", [self.bridge.last_x])[0])
                z = float(qs.get("z", [self.bridge.last_z])[0])
            except (TypeError, ValueError, IndexError):
                self._respond(400, b"bad x/z", "text/plain; charset=utf-8")
                return
            data, error = self.bridge.build_map(x, z)
            if error:
                print(f"map {x:.1f},{z:.1f}: {error}", flush=True)
                self._respond(503, error.encode("utf-8"), "text/plain; charset=utf-8")
                return
            self._respond(200, data, "application/json")
        elif parsed.path in ("/", "/health"):
            body = json.dumps({"ok": True, "maps": len(self.bridge.maps)}).encode("utf-8")
            self._respond(200, body, "application/json")
        else:
            self._respond(404, b"not found", "text/plain; charset=utf-8")

    def _respond(self, code, body, content_type):
        payload = bytes(body)
        headers = {}
        if code == 200 and "gzip" in self.headers.get("Accept-Encoding", ""):
            payload = gzip.compress(payload)
            headers["Content-Encoding"] = "gzip"
        self.send_response(code)
        self.send_header("Content-Type", content_type)
        self.send_header("Content-Length", str(len(payload)))
        self.send_header("Cache-Control", "no-store")
        self.send_header("Access-Control-Allow-Origin", "*")
        for key, value in headers.items():
            self.send_header(key, value)
        self.end_headers()
        try:
            self.wfile.write(payload)
        except (BrokenPipeError, ConnectionResetError):
            pass

    def log_message(self, fmt, *args):
        print("http:", fmt % args, flush=True)


def resolve_maps(args):
    maps = list(args.maps)
    if not maps:
        env = os.environ.get("VOICENAV_MAPS", "").strip()
        if env:
            maps = [p for p in env.split(os.pathsep) if p]
    if not maps:
        candidates = [
            ROOT / "ets2map",
            ROOT / "maps",
            ROOT / "tmp" / "ets2map",
            Path.cwd() / "ets2map",
            Path.cwd() / "maps",
        ]
        for candidate in candidates:
            if candidate.exists():
                maps = [str(candidate)]
                print(f"map source auto-detected: {candidate}", flush=True)
                break
    return maps


def parse_args():
    ap = argparse.ArgumentParser(description="VoiceNav bridge: Funbit ETS2 telemetry + map HTTP server")
    ap.add_argument("--api", default=os.environ.get("VOICENAV_API", DEFAULT_API), help="Funbit telemetry JSON URL")
    ap.add_argument("--udp-port", type=int, default=int(os.environ.get("VOICENAV_UDP_PORT", "30000")))
    ap.add_argument("--http-port", type=int, default=0, help="map HTTP port (default: udp-port + 2)")
    ap.add_argument("--http-host", default="0.0.0.0")
    ap.add_argument("--udp-host", action="append", default=[], help="extra unicast target(s) for telemetry")
    ap.add_argument("--interval", type=float, default=0.5)
    ap.add_argument("--radius", type=float, default=30000.0)
    ap.add_argument("--map", dest="maps", action="append", default=[], help="extracted map dir; repeat for mods, later overrides earlier")
    ap.add_argument("--cache", default=str(ROOT / ".ets2cache"), help="parser cache directory")
    ap.add_argument("--heading-mode", choices=("auto",) + MODES, default=os.environ.get("VOICENAV_HEADING_MODE", "auto"))
    return ap.parse_args()


def start_map_http(bridge, host):
    MapHandler.bridge = bridge
    try:
        httpd = ThreadingHTTPServer((host, bridge.http_port), MapHandler)
    except OSError as exc:
        print(f"map HTTP server failed on {host}:{bridge.http_port}: {exc}", flush=True)
        return None
    threading.Thread(target=httpd.serve_forever, name="map-http", daemon=True).start()
    print(f"map HTTP: http://<pc-ip>:{bridge.http_port}/map.json?x=..&z=..", flush=True)
    return httpd


def main():
    args = parse_args()
    maps = resolve_maps(args)
    bridge = Bridge(args, maps)
    httpd = start_map_http(bridge, args.http_host)
    if not maps:
        print("no maps configured: telemetry works, /map.json returns 503; pass --map or set VOICENAV_MAPS", flush=True)
    print(f"bridge: api={args.api} udp={args.udp_port} map_http={bridge.http_port} interval={bridge.interval} heading={args.heading_mode}", flush=True)
    print(f"maps: {maps}", flush=True)
    last_error = 0.0
    last_status = 0.0
    try:
        while True:
            bridge.poll_discovery()
            try:
                with urllib.request.urlopen(args.api, timeout=2) as response:
                    data = json.loads(response.read().decode("utf-8", "ignore"))
            except Exception as exc:
                now = time.time()
                if now - last_error > 5.0:
                    print(f"telemetry error: {exc}", flush=True)
                    last_error = now
                time.sleep(bridge.interval)
                continue
            game = data.get("game") or {}
            if game.get("connected") is False:
                now = time.time()
                if now - last_status > 10.0:
                    print("telemetry: game not connected", flush=True)
                    last_status = now
                time.sleep(bridge.interval)
                continue
            truck = data.get("truck") or {}
            placement = truck.get("placement") or {}
            x = to_float(placement.get("x"), float("nan"))
            z = to_float(placement.get("z"), float("nan"))
            if not (math.isfinite(x) and math.isfinite(z)):
                now = time.time()
                if now - last_error > 5.0:
                    print("telemetry: no truck.placement x/z", flush=True)
                    last_error = now
                time.sleep(bridge.interval)
                continue
            raw_heading = to_float(placement.get("heading"), 0.0)
            speed = to_float(truck.get("speed"), 0.0)
            dashboard = build_dashboard(data)
            mode = bridge.calibrator.update(x, z, raw_heading, speed, dashboard["gear"])
            heading = convert_heading(raw_heading, mode)
            bridge.last_x = x
            bridge.last_z = z
            message = {
                "x": round(x, 3),
                "z": round(z, 3),
                "heading": round(heading, 3),
                "speed": round(max(0.0, speed), 3),
                "dashboard": dashboard,
            }
            bridge.send(message)
            now = time.time()
            if now - last_status > 5.0:
                print(f"telemetry x={x:.1f} z={z:.1f} heading={heading:.1f} ({mode}) speed={speed:.1f}", flush=True)
                last_status = now
            time.sleep(bridge.interval)
    except KeyboardInterrupt:
        print("stopping", flush=True)
    finally:
        try:
            bridge.sock.close()
        except OSError:
            pass
        if httpd is not None:
            httpd.shutdown()


if __name__ == "__main__":
    main()
