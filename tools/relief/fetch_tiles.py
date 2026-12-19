"""Download the Copernicus GLO-90 tiles every source in sources.py needs.

Usage: python fetch_tiles.py <tile folder>
Tiles that are all sea don't exist on the server; those are skipped (the exporter treats them as sea).
"""
import os
import sys
import urllib.error
import urllib.request

from sources import SOURCES, TILE_URL, tile_name, tiles_for


def main():
    folder = sys.argv[1]
    os.makedirs(folder, exist_ok=True)
    wanted = sorted({t for entries in SOURCES.values() for _, *box in entries for t in tiles_for(box)})
    for lat, lon in wanted:
        name = tile_name(lat, lon)
        path = os.path.join(folder, name)
        if os.path.exists(path) and os.path.getsize(path) > 0:
            continue
        try:
            with urllib.request.urlopen(TILE_URL.format(name=name), timeout=120) as response:
                data = response.read()
            with open(path, "wb") as f:
                f.write(data)
            print(f"{name}: {len(data)} bytes")
        except urllib.error.HTTPError as e:
            print(f"{name}: not available ({e.code}), treated as sea")


if __name__ == "__main__":
    main()
