"""Cut the relief library from the tiles and write it as Ecoscape's resource.

Usage: python export_library.py <tile folder> <output .bin.gz>
       (output normally src/main/resources/ecoscape/relief/library.bin.gz)
Needs numpy, tifffile and imagecodecs.

Format (gzip, big-endian, as Java's DataInputStream reads it):
    int magic 0x4543524C ("ECRL"), int version 1, float metres per block, int cell blocks, int source count, then per
    source: UTF style, UTF name, int width, int height, width*height bytes row by row (north first):
    0 = sea, 1..254 = height above sea in blocks (stretched, see sources.blocks), 255 = no data.
"""
import gzip
import math
import os
import struct
import sys

import numpy as np
import tifffile

from sources import CELL_BLOCKS, CELL_M, M_PER_BLOCK, SOURCES, blocks, tile_name, tiles_for

MAGIC = 0x4543524C
VERSION = 1


def region(folder, box):
    """Heights in metres on a CELL_M grid (local equirectangular), NaN where there is no data, 0 for absent tiles
    (all sea)."""
    lat0, lat1, lon0, lon1 = box
    latc = (lat0 + lat1) / 2
    kx = 111320 * math.cos(math.radians(latc))
    nx, ny = int((lon1 - lon0) * kx / CELL_M), int((lat1 - lat0) * 110574 / CELL_M)
    xs = lon0 + (np.arange(nx) + 0.5) * CELL_M / kx
    ys = lat1 - (np.arange(ny) + 0.5) * CELL_M / 110574
    lon, lat = np.meshgrid(xs, ys)
    out = np.zeros((ny, nx), np.float32)
    for la, lo in tiles_for(box):
        m = (lat >= la) & (lat < la + 1) & (lon >= lo) & (lon < lo + 1)
        path = os.path.join(folder, tile_name(la, lo))
        if not m.any() or not os.path.exists(path):
            continue
        t = tifffile.imread(path).astype(np.float32)
        rows, cols = t.shape
        r = (la + 1 - lat[m]) * rows - 0.5
        c = (lon[m] - lo) * cols - 0.5
        r0 = np.clip(np.floor(r).astype(int), 0, rows - 2)
        c0 = np.clip(np.floor(c).astype(int), 0, cols - 2)
        fr = np.clip(r - r0, 0, 1)
        fc = np.clip(c - c0, 0, 1)
        out[m] = (t[r0, c0] * (1 - fr) * (1 - fc) + t[r0 + 1, c0] * fr * (1 - fc)
                  + t[r0, c0 + 1] * (1 - fr) * fc + t[r0 + 1, c0 + 1] * fr * fc)
    return out


def encode(h):
    land = h > 0.5
    b = np.where(land, np.clip(np.rint(blocks(h)), 1, 254), 0).astype(np.uint8)
    b[np.isnan(h)] = 255
    return b


def main():
    folder, output = sys.argv[1], sys.argv[2]
    os.makedirs(os.path.dirname(os.path.abspath(output)), exist_ok=True)
    count = sum(len(v) for v in SOURCES.values())
    cells = 0
    with gzip.open(output, "wb", compresslevel=9) as f:
        f.write(struct.pack(">iifii", MAGIC, VERSION, M_PER_BLOCK, CELL_BLOCKS, count))
        for style, entries in SOURCES.items():
            for name, *box in entries:
                data = encode(region(folder, box))
                ny, nx = data.shape
                for text in (style, name):
                    raw = text.encode("utf-8")
                    f.write(struct.pack(">H", len(raw)) + raw)
                f.write(struct.pack(">ii", nx, ny))
                f.write(data.tobytes())
                cells += nx * ny
                print(f"{style:14s} {name:12s} {nx:5d} x {ny:5d}  land {np.mean((data > 0) & (data < 255)) * 100:3.0f}%")
    print(f"{count} sources, {cells / 1e6:.1f} million cells, {os.path.getsize(output) / 1e6:.1f} MB")


if __name__ == "__main__":
    main()
