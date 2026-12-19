"""The real places Ecoscape's relief library is cut from, by style, and the shared constants.

Each source is (name, lat_min, lat_max, lon_min, lon_max) in degrees. Tiles are Copernicus GLO-90 1x1 degree DEMs.
Data: (c) DLR e.V. 2010-2014 and (c) Airbus Defence and Space GmbH 2014-2018 provided under COPERNICUS by the
European Union and ESA; all rights reserved. Free to use and redistribute with this attribution.
"""
import math

import numpy as np

M_PER_BLOCK = 17.5          # horizontal scale: metres per block
CELL_BLOCKS = 8             # one library cell = 8 blocks
CELL_M = CELL_BLOCKS * M_PER_BLOCK
TILE_URL = "https://opentopography.s3.sdsc.edu/raster/COP90/COP90_hh/{name}"

# Style "alpine" is special: Ecoscape uses it along mountain ranges. Every other style can be a region's style.
SOURCES = {
    "rias": [("cornwall", 50.0, 50.75, -5.75, -4.0), ("brittany", 48.0, 48.75, -5.0, -4.0),
             ("brittany_n", 48.4, 49.0, -4.0, -2.5), ("galicia", 42.0, 43.6, -9.0, -8.0),
             ("kerry", 51.4, 52.3, -10.6, -9.3), ("pembroke", 51.55, 52.1, -5.4, -4.6)],
    "highland": [("skye", 57.0, 57.75, -7.0, -6.0), ("kyle", 57.0, 58.0, -6.0, -5.0),
                 ("mull", 56.0, 57.0, -7.0, -5.0), ("harris", 57.6, 58.3, -7.3, -6.3),
                 ("sutherland", 57.8, 58.6, -5.6, -4.6), ("connemara", 53.2, 53.7, -10.3, -9.3)],
    "mediterranean": [("corsica", 41.35, 43.0, 8.5, 9.6), ("sardinia", 39.0, 41.3, 8.0, 10.0),
                      ("mallorca", 39.25, 40.0, 2.3, 3.5), ("crete_w", 35.1, 35.7, 23.5, 25.0),
                      ("mani", 36.3, 37.1, 21.9, 22.7)],
    "cliffs": [("algarve", 36.95, 38.0, -9.0, -7.4), ("normandy", 49.4, 50.0, 0.0, 1.0),
               ("dorset", 50.4, 50.8, -3.0, -1.8), ("sussex", 50.7, 51.0, -0.3, 1.0),
               ("clare", 52.6, 53.2, -9.8, -9.0), ("nazare", 39.3, 40.0, -9.5, -8.8)],
    "dunes": [("aquitaine", 44.0, 45.0, -2.0, -1.0), ("medoc", 45.0, 46.0, -1.7, -1.0),
              ("landes", 43.4, 44.0, -1.6, -1.0), ("vendee", 46.3, 47.0, -2.3, -1.5),
              ("jutland", 55.5, 57.0, 8.0, 9.0)],
    # Rolling inland hill country: regions away from the coast.
    "hills": [("welsh_marches", 52.0, 52.6, -3.4, -2.6), ("tuscany", 43.0, 43.6, 11.0, 11.8),
              ("black_forest", 47.8, 48.6, 7.9, 8.6), ("borders", 55.3, 55.8, -3.3, -2.4),
              ("ardennes", 49.9, 50.4, 5.4, 6.2), ("devon", 50.5, 51.1, -4.2, -3.3)],
    "alpine": [("alps_w", 45.0, 47.0, 7.0, 8.0), ("alps_e", 46.0, 47.0, 8.0, 9.0),
               ("pyrenees", 42.4, 43.0, -1.0, 2.0), ("dolomites", 46.2, 47.0, 11.0, 13.0)],
}


def tile_name(lat, lon):
    return (f"Copernicus_DSM_30_{'N' if lat >= 0 else 'S'}{abs(lat):02d}_00_"
            f"{'E' if lon >= 0 else 'W'}{abs(lon):03d}_00_DEM.tif")


def tiles_for(box):
    lat0, lat1, lon0, lon1 = box
    return [(la, lo) for la in range(math.floor(lat0), math.ceil(lat1))
            for lo in range(math.floor(lon0), math.ceil(lon1))]


def blocks(m):
    """Height stretch: metres above sea to blocks above sea. 0.85 x true scale plus up to 30 blocks of lift on low
    ground: 100 m -> 11, 1000 m -> 76, 2000 m -> 127, 4460 m -> 247 (y 310 with sea level 63)."""
    m = np.maximum(m, 0.0)
    return 0.85 * m / M_PER_BLOCK + 30.0 * (1.0 - np.exp(-m / 400.0))
