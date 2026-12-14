#!/usr/bin/env python3
"""ETS2 map parser -> ets2_map.json (x/z meters, 30 km sector window, incremental cache)."""
import argparse, hashlib, json, math, os, re, struct, time
from pathlib import Path

SECTOR = 4000
VALID_TYPES = {1,2,3,4,5,6,7,8,9,11,12,13,14,15,18,19,21,22,23,28,34,35,36,37,38,39,40,41,42,43,44,45,46,47,48,49}
POI_TYPES = {7: "service", 12: "city", 14: "parking", 22: "garage", 35: "fuel"}
TOKEN_CHARS = "\0" + "0123456789" + "abcdefghijklmnopqrstuvwxyz" + "_"
SECTOR_RE = re.compile(r"sec([+-]\d{4})([+-]\d{4})\.base$", re.I)


def u32(data, off):
    return struct.unpack_from("<I", data, off)[0]


def parse_nodes(data):
    """Return (nodes, nodes_start). nodes: (uid, x, z, backward_item_uid, forward_item_uid)."""
    n = len(data)
    if n < 28:
        return [], 0
    v_candidates = []
    for v in range(0, (n - 20) // 8 + 1):
        pos = n - 8 * v - 4
        if pos < 20:
            break
        if u32(data, pos) == v:
            v_candidates.append(v)
    best = None
    for v in v_candidates:
        nodes_end = n - 8 * v - 4
        candidates = []
        for count in range(0, (nodes_end - 20) // 56 + 1):
            pos = nodes_end - 4 - 56 * count
            if pos < 20:
                break
            if u32(data, pos) == count:
                candidates.append((count, pos))
        for count, pos in sorted(candidates, reverse=True):
            off = pos + 4
            nodes = []
            ok = True
            for _ in range(count):
                if off + 56 > nodes_end:
                    ok = False
                    break
                uid, x, y, z, qw, qx, qy, qz, bw, fw, flags = struct.unpack_from("<Qiii4fQQI", data, off)
                if abs(x) > 20_000_000 or abs(y) > 20_000_000 or abs(z) > 20_000_000:
                    ok = False
                    break
                nodes.append((uid, x / 256.0, z / 256.0, bw, fw))
                off += 56
            if ok:
                if best is None or count > best[0]:
                    best = (count, nodes, pos + 4)
                break
    if best:
        return best[1], best[2]
    return [], 0


def find_header(data, uid, nodes_start):
    """Find an item's k-DOP header by its UID; return (uid_pos, item_type) or (None, None)."""
    needle = struct.pack("<Q", uid)
    pos = data.find(needle, 20, nodes_start)
    while pos >= 0:
        if pos >= 4 and pos + 57 <= len(data) and u32(data, pos - 4) in VALID_TYPES:
            # настоящий заголовок item отличается от ссылки на UID правдоподобными k-DOP bounds
            vals = struct.unpack_from("<10f", data, pos + 8)
            if all(math.isfinite(v) and abs(v) <= 2_000_000 for v in vals) and all(vals[i] <= vals[i + 5] + 0.5 for i in range(5)):
                return pos, u32(data, pos - 4)
        pos = data.find(needle, pos + 1, nodes_start)
    return None, None


def decode_token(value):
    if not value:
        return ""
    out = []
    while value:
        out.append(TOKEN_CHARS[value % 38])
        value //= 38
    return "".join(out)


def parse_sector(path):
    data = path.read_bytes()
    nodes, nodes_start = parse_nodes(data)
    if not nodes:
        return {"nodes": [], "items": [], "names": [], "overlays": []}
    item_uids = set()
    for _, _, _, bw, fw in nodes:
        if bw:
            item_uids.add(bw)
        if fw:
            item_uids.add(fw)
    items, names, overlays = [], [], []
    for uid in item_uids:
        pos, typ = find_header(data, uid, nodes_start)
        if pos is None:
            continue
        items.append([uid, typ])
        if typ in (12, 22):  # City / Garage: token of the city name follows the k-dop header
            token = decode_token(struct.unpack_from("<Q", data, pos + 53)[0])
            if token:
                names.append([uid, token])
        elif typ == 18:  # MapOverlay: байт 0 k-DOP flags = тип; 1 = стоянка/зона отдыха
            if struct.unpack_from("<I", data, pos + 48)[0] & 0xFF == 1:
                overlays.append([uid, decode_token(struct.unpack_from("<Q", data, pos + 53)[0])])
    return {
        "nodes": [[uid, x, z, bw, fw] for uid, x, z, bw, fw in nodes],
        "items": items,
        "names": names,
        "overlays": overlays,
    }


def find_map_dir(raw):
    p = Path(raw).expanduser()
    if not p.exists():
        raise SystemExit(f"map path not found: {p}")
    if any(p.glob("*.base")):
        return p.resolve()
    dirs = {}
    for f in p.rglob("*.base"):
        dirs[f.parent] = dirs.get(f.parent, 0) + 1
    if not dirs:
        raise SystemExit(f"no .base sectors under: {p}")
    return sorted(dirs, key=lambda d: (d.name.lower() != "europe", -dirs[d], str(d)))[0].resolve()


def collect_layers(map_paths):
    layers = []
    for raw in map_paths:
        d = find_map_dir(raw)
        sectors = {}
        for f in sorted(d.glob("*.base")):
            m = SECTOR_RE.search(f.name)
            if m:
                sectors[f"{int(m.group(1))}:{int(m.group(2))}"] = f
        layers.append((d, sectors))
    return layers


def read_json(path, default):
    try:
        return json.loads(Path(path).read_text(encoding="utf-8"))
    except Exception:
        return default


def write_json(path, obj):
    path = Path(path)
    path.parent.mkdir(parents=True, exist_ok=True)
    tmp = path.with_suffix(path.suffix + ".tmp")
    tmp.write_text(json.dumps(obj, ensure_ascii=False, separators=(",", ":")), encoding="utf-8")
    os.replace(tmp, path)


def fingerprint(path):
    st = path.stat()
    return f"{st.st_size}:{st.st_mtime_ns}"


def update_cache(target, layer_files, cache_dir):
    cache_dir = Path(cache_dir)
    sectors_dir = cache_dir / "sectors"
    sectors_dir.mkdir(parents=True, exist_ok=True)
    index = read_json(cache_dir / "index.json", {})
    if index.get("version") != 2:
        index = {"version": 2, "sectors": {}}
    entries = index.setdefault("sectors", {})
    selected = {}
    for key in target:
        for _, layer in reversed(layer_files):
            if key in layer:
                selected[key] = layer[key]
                break
    sector_data = {}
    parsed_new = 0
    for key, path in selected.items():
        fp = fingerprint(path)
        entry = entries.get(key)
        cached_path = cache_dir / entry["file"] if entry and entry.get("file") else None
        if entry and entry.get("source") == str(path) and entry.get("fingerprint") == fp and cached_path and cached_path.exists():
            data = read_json(cached_path, None)
            if data is not None:
                sector_data[key] = data
                continue
        raw = path.read_bytes()
        digest = hashlib.sha1(raw).hexdigest()
        data = parse_sector(path)
        rel = Path("sectors") / f"{key.replace(':', '_')}_{digest[:12]}.json"
        write_json(cache_dir / rel, data)
        entries[key] = {"source": str(path), "fingerprint": fp, "hash": digest, "file": rel.as_posix()}
        sector_data[key] = data
        parsed_new += 1
    write_json(cache_dir / "index.json", index)
    return sector_data, parsed_new, len(selected)


def build_output(center, radius, sector_data, layers):
    nodes = {}
    item_nodes = {}
    types = {}
    names = {}
    overlay_uids = set()
    for key in sorted(sector_data):
        data = sector_data[key]
        for uid, x, z, bw, fw in data.get("nodes", []):
            nodes[uid] = (x, z)
            for it in (bw, fw):
                if it:
                    item_nodes.setdefault(it, set()).add(uid)
        for uid, typ in data.get("items", []):
            types[uid] = typ
        for uid, token in data.get("names", []):
            names[uid] = token
        for uid, _token in data.get("overlays", []):
            overlay_uids.add(uid)
    edges = []
    links = []
    used_nodes = set()
    for item_uid, typ in types.items():
        ns = [n for n in item_nodes.get(item_uid, ()) if n in nodes]
        if typ == 3:
            if len(ns) != 2 or ns[0] == ns[1]:
                continue
            ax, az = nodes[ns[0]]
            bx, bz = nodes[ns[1]]
            length = math.hypot(bx - ax, bz - az)
            edges.append((ns[0], ns[1], round(length, 1)))
            used_nodes.update(ns)
        elif typ == 4:
            # Внутренние связи префаба: дороги в ETS2 соединяются через префабы (перекрёстки, стоянки, заправки).
            if len(ns) < 2:
                continue
            for i in range(len(ns)):
                for j in range(i + 1, len(ns)):
                    a, b = ns[i], ns[j]
                    ax, az = nodes[a]
                    bx, bz = nodes[b]
                    length = math.hypot(bx - ax, bz - az)
                    links.append((a, b, round(length, 1)))
                    used_nodes.add(a)
                    used_nodes.add(b)
    node_ids = sorted(used_nodes)
    node_index = {uid: i for i, uid in enumerate(node_ids)}
    nodes_out = [[round(nodes[uid][0], 2), round(nodes[uid][1], 2)] for uid in node_ids]
    roads_out = sorted([[node_index[a], node_index[b], length] for a, b, length in edges])
    links_out = sorted([[node_index[a], node_index[b], length] for a, b, length in links])
    pois, city_items = [], []
    for item_uid, typ in types.items():
        if typ not in POI_TYPES and not (typ == 18 and item_uid in overlay_uids):
            continue
        ns = [n for n in item_nodes.get(item_uid, ()) if n in nodes]
        if not ns:
            continue
        x = sum(nodes[n][0] for n in ns) / len(ns)
        z = sum(nodes[n][1] for n in ns) / len(ns)
        name = names.get(item_uid, "")
        display = name.replace("_", " ").title() if name else ""
        if typ == 12:
            city_items.append((display or "Город", x, z))
        elif typ == 7:
            pois.append(["service", "Сервис", round(x, 2), round(z, 2)])
        elif typ == 14:
            pois.append(["parking", "Стоянка", round(x, 2), round(z, 2)])
        elif typ == 18:
            pois.append(["parking", "Стоянка", round(x, 2), round(z, 2)])
        elif typ == 35:
            pois.append(["fuel", "Заправка", round(x, 2), round(z, 2)])
        elif typ == 22:
            pois.append(["garage", ("Гараж — " + display) if display else "Гараж", round(x, 2), round(z, 2)])
    grouped = {}
    for display, x, z in city_items:
        grouped.setdefault(display, []).append((x, z))
    cities_out = []
    for display, arr in grouped.items():
        x = round(sum(a[0] for a in arr) / len(arr), 2)
        z = round(sum(a[1] for a in arr) / len(arr), 2)
        cities_out.append([display, x, z])
        pois.append(["city", display, x, z])
    cities_out.sort()
    pois.sort(key=lambda p: (p[0], p[1]))
    xs = [n[0] for n in nodes_out] + [p[2] for p in pois]
    zs = [n[1] for n in nodes_out] + [p[3] for p in pois]
    bounds = [min(xs), min(zs), max(xs), max(zs)] if xs and zs else [center[0], center[1], center[0], center[1]]
    return {
        "version": 2,
        "center": [round(center[0], 2), round(center[1], 2)],
        "radius": radius,
        "generated_at": int(time.time()),
        "maps": [str(d) for d, _ in layers],
        "sector_window": [min(int(k.split(":")[0]) for k in sector_data), min(int(k.split(":")[1]) for k in sector_data), max(int(k.split(":")[0]) for k in sector_data), max(int(k.split(":")[1]) for k in sector_data)] if sector_data else [],
        "bounds": [round(v, 2) for v in bounds],
        "nodes": nodes_out,
        "roads": roads_out,
        "links": links_out,
        "pois": pois,
        "cities": cities_out,
        "stats": {"nodes": len(nodes_out), "roads": len(roads_out), "links": len(links_out), "pois": len(pois), "cities": len(cities_out), "sectors": len(sector_data)},
    }


def main():
    ap = argparse.ArgumentParser(description="ETS2 map -> JSON for VoiceNav")
    ap.add_argument("--map", action="append", required=True, help="extracted map dir or extraction root; later --map overrides earlier")
    ap.add_argument("--x", type=float, required=True, help="truck game X (meters)")
    ap.add_argument("--z", type=float, required=True, help="truck game Z (meters)")
    ap.add_argument("--radius", type=float, default=30000.0)
    ap.add_argument("--out", default="ets2_map.json")
    ap.add_argument("--cache", default=".ets2cache")
    args = ap.parse_args()
    layers = collect_layers(args.map)
    half = max(1, int(args.radius // SECTOR))
    sx, sz = int(math.floor(args.x / SECTOR)), int(math.floor(args.z / SECTOR))
    target = [f"{i}:{j}" for i in range(sx - half, sx + half + 1) for j in range(sz - half, sz + half + 1)]
    sector_data, parsed_new, selected = update_cache(target, layers, args.cache)
    out = build_output((args.x, args.z), args.radius, sector_data, layers)
    write_json(args.out, out)
    print("map:", out["stats"], "cache_new:", parsed_new, "files:", selected, "out:", args.out)


if __name__ == "__main__":
    main()
