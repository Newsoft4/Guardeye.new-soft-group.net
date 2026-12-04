#!/usr/bin/env python3
"""Builds the app's on-device IP location table (android/app/src/main/assets/geo/ipv4.csv).

Input: an IP-to-country CSV you are licensed to ship, with one IPv4 range per row.
Output rows: startIp,endIp,countryCode,city,operator

    python3 tools/build_geo_table.py country.csv [--start-col 0 --end-col 1 --country-col 2]
                                                 [--city-col N] [--operator-col N]

Column numbers start at 0. CHECK THE COLUMN ORDER OF YOUR FILE; the defaults assume
"start,end,country". A country-level table keeps the app small; a city-level table can add
tens of megabytes. Respect the database's licence, including any attribution it requires
(add it to the app's About screen).
"""
import argparse
import csv
import ipaddress
from pathlib import Path

OUT = Path(__file__).resolve().parent.parent / "android/app/src/main/assets/geo/ipv4.csv"

ap = argparse.ArgumentParser()
ap.add_argument("source")
ap.add_argument("--start-col", type=int, default=0)
ap.add_argument("--end-col", type=int, default=1)
ap.add_argument("--country-col", type=int, default=2)
ap.add_argument("--city-col", type=int, default=-1)
ap.add_argument("--operator-col", type=int, default=-1)
ap.add_argument("--out", default=str(OUT))
a = ap.parse_args()


def clean(row, col):
    return row[col].replace(",", " ").strip() if 0 <= col < len(row) else ""


rows = []
with open(a.source, newline="", encoding="utf-8") as f:
    for row in csv.reader(f):
        try:
            start = ipaddress.ip_address(row[a.start_col].strip())
            end = ipaddress.ip_address(row[a.end_col].strip())
        except (ValueError, IndexError):
            continue
        if start.version != 4 or end.version != 4 or int(end) < int(start):
            continue
        rows.append((int(start), int(end), clean(row, a.country_col), clean(row, a.city_col), clean(row, a.operator_col)))

rows.sort()
merged = []
for r in rows:  # join neighbouring ranges that carry the same answer, to keep the file small
    if merged and merged[-1][2:] == r[2:] and merged[-1][1] + 1 == r[0]:
        merged[-1] = (merged[-1][0], r[1]) + r[2:]
    else:
        merged.append(r)

out = Path(a.out)
with open(out, "w", encoding="utf-8") as f:
    f.write("# startIp,endIp,countryCode,city,operator. Built by tools/build_geo_table.py\n")
    for s, e, cc, city, op in merged:
        f.write(f"{ipaddress.ip_address(s)},{ipaddress.ip_address(e)},{cc},{city},{op}\n")
print(f"{len(merged)} ranges written to {out} ({out.stat().st_size / 1e6:.2f} MB)")
