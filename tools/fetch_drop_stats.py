#!/usr/bin/env python3
"""Build the drop-rate library that ships inside the APK.

The app never scrapes anything at runtime. This script is run by the developer,
its output is committed as an asset, and the app only reads that asset.

Usage:
    python3 tools/fetch_drop_stats.py            # fetch, verify, write json + report
    python3 tools/fetch_drop_stats.py --offline  # re-verify the existing json only

Source: https://touken.7moe.com/sally_<era>_<map>.html
Two rates are published per row and both are captured:
    "all nodes"    = drops / every node fought        -> p,  hit, all
    "drop nodes"   = drops / nodes that dropped       -> pc, hc,  ac
"all nodes" is the default caliber shown in the app.
"""

import json
import re
import statistics
import sys
import time
import urllib.request
from datetime import datetime, timedelta, timezone

BASE = "https://touken.7moe.com/sally_{era}_{slot}.html"
OUT_JSON = "tools/data/drop_stats.json"
OUT_REPORT = "tools/data/drop_stats_report.md"
UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/122.0 Safari/537.36"
TZ = timezone(timedelta(hours=8))
MIN_SAMPLE = 1000          # below this a rate is not trustworthy, app marks it
SUM_TOLERANCE = 2.0        # sum of rates per map must stay near 100%

MAP_NAMES = [
    ["函館", "会津", "宇都宮", "鳥羽"],
    ["鳥羽", "江戸", "江戸元禄", "大阪"],
    ["関ヶ原", "本能寺", "越前", "安土"],
    ["長篠", "三方ヶ原", "桶狭間", "京都西陣"],
    ["鎌倉", "博多湾", "墨俣", "厚樫山"],
    ["市中", "三条大橋", "池田屋二階", "池田屋一階"],
    ["江戸新橋", "江戸白金台", "江戸城下", "江戸城内"],
    ["阿弥陀ヶ峰", "上田城", "青野原", "五条"],
]

ROW = re.compile(r"<tr[^>]*>(.*?)</tr>", re.S)
TD = re.compile(r"<td[^>]*>(.*?)</td>", re.S)
TAG = re.compile(r"<[^>]+>")
RATE = re.compile(r'title="(全战斗点掉率|出货战斗点掉率)\s*(\d+)\s*/\s*(\d+)\s*=\s*([\d.]+)%"')


def fetch(url, retries=3):
    last = None
    for i in range(retries):
        try:
            req = urllib.request.Request(url, headers={"User-Agent": UA})
            with urllib.request.urlopen(req, timeout=30) as r:
                return r.read().decode("utf-8", "ignore")
        except Exception as e:                                   # noqa: BLE001
            last = e
            time.sleep(1.5 * (i + 1))
    raise RuntimeError(f"fetch failed: {url}: {last}")


def parse(html):
    """Return rows as dicts; a row without an 'all nodes' title is skipped."""
    out = []
    for tr in ROW.findall(html):
        tds = TD.findall(tr)
        if len(tds) < 5:
            continue
        name = TAG.sub("", tds[0]).strip()
        if not name or len(name) > 14 or name.isdigit():
            continue
        cell = tds[3]                                   # 30-day column
        found = {kind: (int(h), int(a), float(p)) for kind, h, a, p in RATE.findall(cell)}
        if "全战斗点掉率" not in found:
            continue
        h, a, p = found["全战斗点掉率"]
        c = found.get("出货战斗点掉率")
        out.append({
            "n": name, "p": p, "hit": h, "all": a,
            "pc": c[2] if c else None, "hc": c[0] if c else None, "ac": c[1] if c else None,
        })
    return out


def build():
    maps, warnings = {}, []
    for era in range(1, 9):
        for slot in range(1, 5):
            key = f"{era}-{slot}"
            drops = parse(fetch(BASE.format(era=era, slot=slot)))
            time.sleep(0.35)
            live = [d for d in drops if d["p"] > 0]
            live.sort(key=lambda d: -d["p"])
            rest = [d for d in drops if d["p"] <= 0]
            rest.sort(key=lambda d: d["n"])
            drops = live + rest
            sample = int(statistics.median([d["all"] for d in live])) if live else 0
            total = round(sum(d["p"] for d in live), 2)
            if not live:
                status = "no_data"
                warnings.append(f"{key} {MAP_NAMES[era-1][slot-1]}: no 30-day data at all")
            elif sample < MIN_SAMPLE:
                status = "thin"
            else:
                status = "full"
            if live and abs(total - 100) > SUM_TOLERANCE:
                warnings.append(f"{key} {MAP_NAMES[era-1][slot-1]}: rates sum to {total}%")
            maps[key] = {
                "name": MAP_NAMES[era - 1][slot - 1],
                "status": status,
                "sample": sample,
                "rateSum": total,
                "liveCount": len(live),
                "drops": drops,
            }
    return maps, warnings


def diff(old, new):
    lines = []
    old_names = {d["n"]: (k, d["p"]) for k, m in old.get("maps", {}).items() for d in m["drops"]}
    new_names = {d["n"]: (k, d["p"]) for k, m in new.items() for d in m["drops"]}
    added = sorted(set(new_names) - set(old_names))
    gone = sorted(set(old_names) - set(new_names))
    if added:
        lines.append("new swords: " + ", ".join(f"{n} ({new_names[n][0]})" for n in added))
    if gone:
        lines.append("lost swords: " + ", ".join(f"{n} ({old_names[n][0]})" for n in gone))
    moved = []
    for n in sorted(set(new_names) & set(old_names)):
        a, b = old_names[n][1], new_names[n][1]
        if abs(a - b) >= 0.5:
            moved.append(f"{n} {a}%→{b}%")
    if moved:
        lines.append("moved >=0.5pp: " + ", ".join(moved[:40]))
    return lines


def main():
    offline = "--offline" in sys.argv
    now = datetime.now(TZ)
    try:
        old = json.load(open(OUT_JSON, encoding="utf-8"))
    except Exception:                                            # noqa: BLE001
        old = {}
    if offline:
        maps = old.get("maps", {})
        warnings = old.get("warnings", [])
    else:
        maps, warnings = build()
    all_swords = {d["n"] for m in maps.values() for d in m["drops"]}
    zero_only = {d["n"] for m in maps.values() for d in m["drops"] if d["p"] <= 0} - {d["n"] for m in maps.values() for d in m["drops"] if d["p"] > 0}
    doc = {
        "schema": 1,
        "version": now.strftime("%Y-%m-%d"),
        "fetchedAt": now.strftime("%Y-%m-%d %H:%M"),
        "source": "touken.7moe.com player reports, 30-day rolling window",
        "caliber": "all_nodes",
        "minSample": MIN_SAMPLE,
        "counts": {
            "maps": len(maps),
            "entries": sum(len(m["drops"]) for m in maps.values()),
            "swords": len(all_swords),
            "zeroOnly": len(zero_only),
        },
        "warnings": warnings,
        "maps": maps,
    }
    if not offline and old:
        doc["changes"] = diff(old, maps)
    else:
        doc["changes"] = old.get("changes", []) if offline else []
    json.dump(doc, open(OUT_JSON, "w", encoding="utf-8"), ensure_ascii=False, indent=1)

    rep = [f"# drop stats {doc['version']}", "",
           f"maps {doc['counts']['maps']} / entries {doc['counts']['entries']} / swords {doc['counts']['swords']}",
           "", "## status"]
    for k, m in maps.items():
        rep.append(f"- {k} {m['name']}: {m['liveCount']} live of {len(m['drops'])}, sample {m['sample']}, sum {m['rateSum']}%, {m['status']}")
    rep += ["", "## warnings"] + ([f"- {w}" for w in warnings] or ["- none"])
    rep += ["", "## changes"] + ([f"- {c}" for c in doc["changes"]] or ["- none"])
    open(OUT_REPORT, "w", encoding="utf-8").write("\n".join(rep) + "\n")
    print("\n".join(rep[:12]))
    print(f"...\nwritten {OUT_JSON} and {OUT_REPORT}")
    print(f"warnings: {len(warnings)}")


if __name__ == "__main__":
    main()
