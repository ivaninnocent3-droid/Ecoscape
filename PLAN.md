# Ecoscape plan

Ecoscape generates the terrain for the Eco mods: continents, oceans, coasts, climate and rivers. Ecohaven decorates that terrain and Ecology simulates the animals on it. Ecoscape depends on neither of them.

Last updated: 2026-12-18.

## Goals

1. **Two world types** on the create-world screen:
   - **Ecoscape**: an infinite world. Needs nothing but Fabric API.
   - **Finite**: the same world type with Exotic Worlds' **World Shape** set to **Toroidal**, so walking off the east edge brings you back in from the west. Needs [Exotic Worlds](https://modrinth.com/mod/exotic-worlds). Dedicated servers use the `ecoscape:ecoscape_finite` preset instead (see Presets).
2. **Deliberate geography**: a deterministic continent and ocean map, real continental shelves and deep oceans, climate bands, then rivers and lakes.
3. **Variety on every continent**: each continent gets a spread of biomes and structures. New biomes come later, through Biolith.
4. **The same terrain code in both world types.** The finite world is not a special case bolted on afterwards.

## Decisions

| Decision | Choice | Why |
|---|---|---|
| World type vs replacing the overworld | A selectable world type (finite via Exotic Worlds' World Shape screen; a finite preset for servers) | Normal worlds can't break while Ecoscape is being built, and it's easy to compare against vanilla. |
| Finite world | Supported from the start, finite world type only | Retrofitting wrapping later would mean rewriting the continent map. |
| How to wrap | Optional dependency on Exotic Worlds | It already does the runtime side: entities crossing the edge, client packets, distances, maps, Distant Horizons. Writing that ourselves would be most of a mod in itself. |
| Finite world shape and size | Torus only, 1024 chunks (16384 blocks) by default (was 512 until 2026-12-19) | Room for several continents; at 17.5 m/block (real-data terrain) continents need this much room to look real (prototype). | Cylinders aren't designed for (see below). |
| Climate | Torus: bands by latitude. Infinite: large climate regions spread sensibly, no repeating bands | A finite world can be a "planet"; an infinite one shouldn't repeat equators every N blocks. |
| Terrain engine | Vanilla `minecraft:noise` chunk generator, Ecoscape density functions in its noise router | Keeps vanilla caves, aquifers, surface rules and structures, and works with Exotic Worlds, Ecohaven and other mods. |

## How the finite world works

### What Exotic Worlds does and doesn't do

Exotic Worlds (Fabric and NeoForge, one jar, mod id `exotic_worlds`, supports Minecraft 26.3, PolyForm Shield licence) stores the world shape in the chunk generator under an `exotic_worlds:shape` field. It then:

- makes every **vanilla** noise in the noise router periodic over the world width, resizing its frequencies so a whole number of cells fits one lap;
- folds the biome climate sampler and the structure grid the same way;
- handles crossing the edge, distances to the nearest copy, and client rendering.

It does **not** make other mods' custom density functions periodic. Its docs say such terrain "stops in a cliff at the world's edge". It only handles a few terrain mods (Lithostitched, Tectonic) through its own compat code.

So:

- **Vanilla density functions in Ecoscape's router wrap automatically** (`minecraft:noise`, `shifted_noise`, splines over them, and so on).
- **Every Ecoscape density function type must be periodic itself**, with the period Exotic Worlds chose. In the infinite world type it has no period.

### The periodicity contract

`WorldPeriod` (x and z period in blocks, 0 = that axis doesn't loop) is the single source of truth. Every Ecoscape density function:

1. learns its `WorldPeriod` when it is compiled (see below);
2. gives exactly the same value at `x` and `x + period.x()` (and the same for z), for every input;
3. builds any lattice (continent cells, plate grids, river grids) with a whole number of cells per period: `cells = max(1, round(period / targetCellSize))`, `cellSize = period / cells`, and lattice coordinates taken modulo `cells` when hashing.

In the infinite world the period is `NONE`. The same code then runs with an unbounded lattice.

### Getting the period from Exotic Worlds

Exotic Worlds' public API (`com.exoticworlds.api.v2`) has no "give me the width" call for density functions, but it calls a **noise moment** (`NoiseMomentV2`) on every feature attached to the world's shape, each time a vanilla noise is compiled onto the loop. The moment carries the world geometry (`getGeometry().getSpans()`).

Ecoscape uses that:

1. `ExoticWorldsCompat` registers a no-op feature, `PeriodProbeFeature`, and attaches it to the torus and cylinder shapes in the overworld.
2. Each Ecoscape density function has a vanilla `minecraft:noise` child that reads an Ecoscape noise (`ecoscape:continent_detail`). It needs that noise anyway, for coastline detail.
3. In `compileSampler`, the function opens a `PeriodCapture` (thread-local), compiles that child, and closes the capture.
4. While the child compiles, Exotic Worlds calls the probe's noise moment on the same thread. The probe sees an `ecoscape:` noise and records the spans into the open capture. It changes nothing about the noise.
5. Closing the capture gives the `WorldPeriod`: the one recorded, or `NONE` (no Exotic Worlds, or a world that doesn't loop).

Only the public API is used. If Exotic Worlds ever stops calling the moment there, the fallback is a small Ecoscape-owned mixin. All the Exotic Worlds-specific code stays in `compat/exoticworlds/`, which is only class-loaded after `FabricLoader.isModLoaded("exotic_worlds")`.

### Build setup

- `compileOnly` and dev `localRuntime` on `maven.modrinth:exotic-worlds:1.5.5+mc26.3`. Their documented API artifact (`com.exoticworlds:exotic-worlds-api` on their GitHub Maven branch) isn't published yet. Switch to it when it is.
- `fabric.mod.json`: `suggests` Exotic Worlds; `breaks` versions older than 1.5.5, which is the API version this was written against.
- Never copy Exotic Worlds code (PolyForm Shield licence). Calling its API is fine.

### Presets

| Preset | Listed on the create-world screen | Overworld | Nether | End |
|---|---|---|---|---|
| `ecoscape:ecoscape` | yes | Ecoscape terrain | vanilla | vanilla |
| `ecoscape:ecoscape_finite` | no, servers only | Ecoscape terrain, torus 1024 chunks (16384 blocks) | torus 128 chunks (1:8) | torus 688 chunks |

**Singleplayer:** pick **Ecoscape**, then on Exotic Worlds' **World Shape** screen pick **Toroidal**, size **1024 chunks** typed into the size field (the Huge preset is only 512; the field accepts 16 to 3 749 998), with **Compact biomes** off (Ecoscape owns climate). Exotic Worlds' create-world screen strips any shape a world type carries (`ShapedDimensions.stripShapes` in `WorldShapes.applyAtCreation`) and applies the World Shape selection, which defaults to infinite. So a finite preset listed on that screen would silently create an infinite world. That's why `ecoscape_finite` isn't listed.

**Dedicated server:** `level-type=ecoscape\:ecoscape_finite` in `server.properties` before the first start. On servers Exotic Worlds keeps the preset's shape (`keepChosenShape`). The preset copies Exotic Worlds' "huge" sizes, sets `climate_compression: false` and `guaranteed_land: false` (the continent map guarantees land itself), and is only loaded when Exotic Worlds is installed (`fabric:load_conditions`, `fabric:all_mods_loaded: exotic_worlds`).

Exotic Worlds' startup seam check logs `[ew/world-loop] periodicity_ok` or a warning for each looping level. Every milestone should be checked against that line in a finite world.

## Terrain design

### Continent map (milestone 1)

Implemented as `ecoscape:continent_map` (`ContinentMapFunction`), registered as `ecoscape:overworld/continents`.

The map is made of **continents with wide oceans between them, plus small islands**.

1. **Continent sites** (`ContinentField`):
   - **Finite world** (both axes loop): exactly `finite_continents` (default 3). One sits at the origin. Each of the others is the best of 1024 seeded candidates, chosen to be as far as possible from the ones already placed, with distance measured through the seam. Radius = √(land share × lap area / (count × π)), ±20%, capped so neighbours keep the ocean gap.
   - **Infinite world**: a jittered lattice of `continent_spacing` (default 8192). Each cell holds a continent with chance `continent_chance` (default 0.8); the cell at the origin always does. On a cylinder the lattice has a whole number of cells per lap.
2. **Shape**:
   - The base is the distance to the centre plus 2 seeded lobes. It is evaluated at a domain-warped point and broken up by four octaves of fractal periodic gradient noise (`PeriodicGradientNoise`, 1600–200 blocks), so coasts get bays, peninsulas and offshore fragments.
   - Inland relief raises the interior to far-inland continentalness.
3. **Ocean between continents**: landness is also limited by the distance to the bisector between the nearest two continents. The limit is `ocean_gap` (default 1200 blocks) plus a ragged noise margin of up to 700, so borders never show straight cuts.
   - In a small finite world the gap shrinks to at most 30% of the distance between the closest two continents, so all of them still fit.
4. **Islands**: a 768-block lattice. Each cell holds an island with chance `island_chance` (default 0.12), radius 40–160, warped outline. Islands are evaluated without the domain warp and can appear anywhere, also between continents.
   - **Special island types** (`IslandType`, built 2026-12-18). Mushroom is the only type for now; more will be added later.
     - **Random ones:** a lattice island whose centre lies in deep ocean (continent landness ≤ -2) becomes a special type with that type's chance (mushroom 4%). The cheap roll comes first; only a hit pays for the deep-ocean check.
     - **Guaranteed ones:** each type sets a count per finite world (mushroom 1) and per region of an infinite world (mushroom 1 per 2 × 2 continent cells, i.e. 16384 blocks square; cached per region). Each is placed at the deepest of 2048 (finite) or 64 (region) seeded candidates, away from the edges and from other guaranteed islands. Ordinary islands keep 150 blocks of open water from them.
     - **Size:** radius 130–240 blocks.
     - **Effect:** `islandInfluence(type, x, z)` gives 0…1 (1 inside, falling to 0 over the outer half of the radius, warped). The continent map pulls continentalness towards -1.2 by that amount, which puts the island in vanilla's mushroom band: land from about -1.09, mushroom-fields biome below -1.05.
     - **Adding a type:** a constant in `IslandType` plus its effect where the influence is read.
5. **Mountain ranges** (built 2026-12-18): every continent gets one, so mountains are guaranteed.
   - **Shape:** a curved band (quadratic Bézier) through the interior, 0.9–1.2 continent radii long (roughly 1000–1400 visible blocks on an 8192 world). Half-width 170–270 blocks with ±35% noise; full strength out to 0.6 of the half-width, gone at 1.6.
   - **Fading:** it fades over the last 15% at each end, and towards the coast (from landness 0.6 down to 0.1). It is also cut where the ocean gap cuts the land.
   - **Effect:** `mountains(x, z)` gives its strength. It lifts landness by up to 1.2, so the range sits on far-inland continentalness, and `ecoscape:terrain_erosion` (below) turns it into low erosion.
   - **Size:** previewed at 10–13% of the land on an 8192 torus.
6. **Spawn**: if the origin isn't already land, a smooth bump (radius ≈ 1200 blocks, wrapping through the seam) raises it to landness 0.6. The origin continent makes this rare.
7. **Coastline detail**: `detail_strength` (default 0.25) × the vanilla noise `ecoscape:continent_detail` (wrapped by Exotic Worlds; also the period probe).
8. **Profile** (`ContinentalnessProfile`): landness → vanilla continentalness.
   - The coastline at landness 0 is -0.11.
   - Ocean runs to -0.455 at -0.45, and deep ocean to -1.04 at -2.8, which is also the floor.
   - Inland: near 0.03 at 0.12, mid to 0.3 at 1.0, far 0.8 at 2.2 and 1.0 at 3.5.
   - The profile never drops below -1.04, so open oceans don't fill with mushroom fields. Mushroom islands now come only from the special island type above (down to -1.2).

All lattices have whole cells per period, and coordinates are wrapped as integers, so values repeat **exactly** on looping axes.

### Terrain (built 2026-12-18)

`ecoscape:overworld` noise settings are vanilla's overworld with Ecoscape's own functions under `ecoscape:overworld/*`. Vanilla's terrain splines, caves, aquifers and biome table still work on top.

`EcoscapeRouterFunctions.registerTerrain` is vanilla's `registerTerrainNoises` rebuilt line for line, with these changes:

- **Erosion:** `ecoscape:overworld/erosion` = `ecoscape:terrain_erosion` (`TerrainErosionFunction`).
  - **Flatter:** vanilla's erosion noise becomes `clamp(0.8 e + 0.2)`. Mountain erosion (below -0.375) only remains where the noise is below about -0.72, so hills and mountains outside ranges cover roughly a third of vanilla's area.
  - **Ranges:** the continent map's range strength pulls erosion to -0.85. It finds the continent field by unwrapping the compiled `continents` reference (vanilla's `CachingDensitySampler`), so it never holds a second copy of the settings.
  - **Why -0.85:** checked offline against vanilla's offset spline, -0.85 on far-inland continentalness keeps even valleys at y 90–105 and lets peaks reach y 250 before jaggedness.
  - **Datapack fields:** `flatten_scale`, `flatten_bias` and `range_erosion` are optional.
- **Ridges:** `ecoscape:overworld/ridges` and `ridges_folded` are vanilla's ridge noise. The router uses them, so biome weirdness matches the terrain.
- **Scale:** erosion, ridges and the jagged-peaks noise are 1.25× wider than vanilla (xz scale 0.2 and 1200). Terrain above sea level is 1.15× taller: `ecoscape:overworld/height` is vanilla's offset spline alone, and offset = -0.50375 + height + 0.15 × max(height, 0). Peaks rise from about y 250 to about y 280, under the 320 limit.
- **Unchanged:** temperature and vegetation are still vanilla's (milestone 3).
- **Map:** `/ecoscape map` shades mountainous land (erosion below -0.375) grey to white. Mushroom islands show purple.

Periodicity: the erosion and ridge noises are vanilla `minecraft:noise` functions, which Exotic Worlds wraps. The range and island fields are periodic like the rest of `ContinentField`. Check `periodicity_ok` in the log in-game.

Tuning without code: `land_fraction` (default 0.25), `finite_continents`, `continent_spacing`, `continent_chance`, `island_chance`, `ocean_gap` and `detail_strength` are optional fields of `data/ecoscape/worldgen/density_function/overworld/continents.json`, so a datapack can override them.

Cost per column (cached with vanilla's `cache`):
- about 13 gradient-noise lookups;
- a scan of a handful of nearby sites and island cells;
- one vanilla noise.

There is no calibration pass: the land share comes from the radii (about 17–21% land on an 8192 torus and 12–19% infinite, before the detail noise).

Tests (`ContinentFieldTest`, 13):
- exact periodicity of the noise and the field;
- continuity across the seam;
- finite worlds: exactly 3 continents (flood fill with wrap, at least 1% of the lap each) on 4096, 8192 and 16384 laps over 12 seeds, each, with the ocean gap between them;
- finite worlds still have small islands;
- infinite worlds: many separate continents, the gap between them and a sensible land share;
- spawn on land for 40 seeds;
- determinism;
- monotone profile with no mushroom band;
- mountain strength and island influence repeat exactly over the period;
- every finite continent has a range (peak ≥ 0.95, at least 250 000 blocks² at strength ≥ 0.7; 48 continents measured: min 343k, median 820k before the final narrowing), at least 95% of it on land;
- one guaranteed mushroom island per finite world (laps 4096, 8192 and 16384, 12 seeds), in deep ocean, with full influence at its centre;
- a mushroom island in every infinite region checked.

### Coasts: bays, beaches and cliffs (built 2026-12-19, not tested in-game)

The user rejected built structures. Cliffs are made from **cliff styles**: recipes written as numbers in JSON, plus a block-detail pass that adds slabs, stairs, lips and rubble.

**Every coast is beach or cliff** (user, 2026-12-19: grass never meets the sea; estuaries come with rivers). `worldgen/coast/CoastPlan` decides per column, and both the terrain and the block pass use it.
- `CoastField.cliffness(x,z)`: a noise at 1200/500 blocks minus 0.45 × the bay strength. At or above `CLIFF` (0.5) the coast is cliff, below it beach. Measured along the coastlines of 3 seeds: about 39% cliff (target 40%, user agreed 60/40).
- **Bays** (`CoastField.bay` / `withBays`, applied in `ContinentField.continentLandness` after the shape noise):
  - bay noise at 520/220 blocks, threshold 0.08;
  - up to 2.5 landness cut near the coast, fading out by landness 1.8; landness near coasts rises about 0.005 per block (median), so bays reach roughly 100–600 blocks in;
  - water inside a bay is held at landness -0.15 (shallow) and never deepened beyond that, so the cut stays monotone;
  - `ContinentField.seaward` looks 250 blocks downhill and only cuts where the sea lies that way, so dips inland don't become lakes. A few lagoons behind narrow land remain, which is realistic.
  - Because bays lower cliffness, bays end in beaches and the headlands between them tend to be cliffs.
  - Previews of seed 7 show coves, inlets and bays of 100–400 blocks.
- **Beaches** (`CoastPlan`): the profile runs from 40 blocks out (sea floor 0.14 down per block, handing back to the natural floor over the last 15) to the back of the beach (`beachWidth` 10–24 blocks, rising to sea+3.5). Behind it, higher ground is cut back to a 0.6 slope that steepens further in, so hills meet the beach rather than the sea. Low ground just behind is raised to the beach over 10 blocks. Rock is filled only 8 blocks under the profile.
- **Sand** (`RockDetail.sand`): beach columns out to 40 blocks at sea and up to 12 behind the beach, top ≤ sea+4: 4 sand over 2 sandstone, replacing soil, gravel, clay and plain rock.
- **Biomes are not changed.** Vanilla's beach biome needs coast-band continentalness and depends on the weirdness slice too, so it can't be forced from here; the sand pass makes the blocks right. A beach-biome option (e.g. via Biolith) is for later.
- Mushroom islands are not shaped: their continentalness is below the profile.

**Cliff styles.** `styles(x,z)` picks a style per jittered 1000-block cell from the weighted styles and blends neighbouring cells over 80 blocks. `CoastField` belongs to `ContinentField` (`coast()`), so it is periodic.

**Shape** (`density/CoastCliffFunction`, `ecoscape:coast_cliffs`, which wraps `overworld/base_density` as `final_density`):
- It runs only on columns near the coast (landness -0.6…1.0).
- Distance to the coastline is estimated from the continentalness gradient (probes at +4 x and +4 z).
- Seaward of the face it carves open from about sea−4 all the way up, so high ground can't hang over the sea. Landward it fills rock up to the cliff top, which stays level for `height + 12` blocks, then falls back to the normal terrain over `2.5·height`.
- Height: at least 3 blocks above sea, rising from 35% to 100% of the style's height as cliffness goes from 0.5 to 0.85.
- There is a per-column plan cache (thread-local, 1024 slots).

**Face** (`CoastField.Column`):
- height between min and max;
- lean (`steepness`);
- `roughness` noise;
- an undercut bell near the waterline;
- `ledges` × `ledge_depth`;
- layer recesses: soft layers (low `hardness`) are cut back;
- sea `caves`;
- the top shape (SHARP / ROUNDED / CRUMBLING).

Rock types shape it:
- **sedimentary:** flat or gently folded beds (1.5-block fold), and soft beds recess;
- **igneous:** vertical `jointing`, plus `columns` for basalt-column faces (quantised to 2 blocks);
- **metamorphic:** beds tilted by `dip` degrees and folded.

The layers start 8 blocks below sea level and repeat.

**Blocks** (`RockDetail`, feature `ecoscape:rock_detail`, RAW_GENERATION in every overworld biome; does nothing outside Ecoscape worlds; writes only inside its own chunk):
- On coastal cliff columns (cliffness ≥ 0.25, water within 14):
  - exposed base rock (stone, granite, diorite, andesite, tuff, deepslate) and the block behind it are recoloured to the layer block;
  - sand on cliff tops becomes grass/dirt;
  - step edges get stairs facing a single solid neighbour, otherwise slabs (waterlogged in water);
  - overhang lips are added above sea+2;
  - rubble is added at the foot.
- **Mountains and other rocky ground:** only the step slabs/stairs (`INLAND_DETAIL`).
- Rocks without their own slab or stairs use a family stand-in (`RockBlocks.FAMILY`):
  - calcite → polished diorite;
  - deepslate → cobbled deepslate;
  - basalt → polished deepslate;
  - packed mud → mud brick;
  - dripstone → tuff.

**Built-in styles** (`CliffStyles.DEFAULTS`; retuned 2026-12-19 for the user's "taller, sharper, steeper": heights 20–45, steepness 0.88–1.0, all sharp tops except mudstone; JSON defaults min 20, max 45, steepness 0.95):
- `ecoscape:chalk`: sedimentary; calcite/diorite; 28–45 high.
- `ecoscape:layered_sandstone`: sedimentary.
- `ecoscape:banded_mudstone`: sedimentary; tuff/stone/packed mud/andesite; crumbling top.
- `ecoscape:granite_headland`: igneous; jointing 0.7.
- `ecoscape:basalt_columns`: igneous; smooth basalt; columns.
- `ecoscape:slate`: metamorphic; dip 35°.

**Datapack format:** `data/<namespace>/ecoscape/cliff_styles/<name>.json`. The style id is the file id, and a file with an existing id replaces that style. `{"disabled": true}` removes a style. Changes apply on `/reload`. Every field except `layers` is optional:

```json
{
  "rock": "sedimentary",          // sedimentary | igneous | metamorphic
  "weight": 1,                    // 0–1000, share among styles
  "min_height": 12, "max_height": 24,   // blocks above sea, 4–80
  "steepness": 0.85,              // 0–1, 1 = vertical
  "ledges": 2, "ledge_depth": 1.5,
  "undercut": 2.0,                // blocks cut in at the waterline
  "caves": 0.2, "roughness": 0.3, // 0–1
  "layers": [ {"block": "minecraft:sandstone", "thickness": 3, "hardness": 0.8},
              {"block": "minecraft:smooth_sandstone", "thickness": 1, "hardness": 0.4} ],
  "dip": 0.0,                     // degrees, metamorphic tilt
  "jointing": 0.0, "columns": false,     // igneous
  "top": "sharp",                 // sharp | rounded | crumbling
  "detail": {"slabs": 0.5, "stairs": 0.4, "lips": 0.3, "rubble": 0.5}
}
```

(The `//` comments only explain the fields: leave them out of real files.)

**Preview:** `/ecoscape cliff` lists the styles. `/ecoscape cliff <style>` builds an 80-block strip in front of the player with sea level at their feet, using the same shape code and detail pass, so edit the JSON, `/reload`, rebuild. The strip is real blocks: use a creative test world.

**Next, agreed order (2026-12-19):** depth (shallow off beaches, deeper off cliffs), then stacks, stumps and arches, then rock lines and pools. Estuaries wait for rivers. Not planned yet: matching beach/stony-shore biomes. Offline cross-sections could not be drawn (the block classes need the Fabric loader), so the shapes are tuned by reasoning only.

In-game tests:
1. Coasts are sandy beaches or cliffs of about 20–45 blocks, never grass at the water. Bays and coves have beaches at their heads, with cliffs on the headlands. Lagoons are rare.
2. Strata colours follow the style, and the styles blend at cell borders.
3. There are no floating rock slivers and no chunk-edge seams in the detail pass.
4. Mountain steps get slabs and stairs.
5. Datapack override + `/reload` + `/ecoscape cliff`.
6. Worldgen speed is acceptable.

### Later milestones

| # | Milestone | Notes |
|---|---|---|
| 0 | Skeleton | World types, Exotic Worlds compat and period capture, density function registration, datagen pipeline. **Built; not yet tested in-game.** |
| 1 | Continent map → continentalness | See above. `ecoscape:overworld` noise settings. Debug command `/ecoscape map [radius]` (op) writes a PNG of the whole lap (finite world) or ±radius around the player (infinite, default 8192) to `<game dir>/ecoscape/maps/`. **Built and unit-tested; not yet tested in-game.** |
| 2 | Shelves, deep ocean, per-continent terrain character | Continental shelf width per coast, trenches, erosion/ridges biased per continent (old worn continents vs young mountainous ones). |
| 3 | Climate | **Finite (torus):** temperature from "latitude" along z, which must wrap, so `cos(2πz / period.z)` gives equator → pole → equator per lap, plus noise so bands aren't straight lines. **Infinite:** no bands. Large, smooth temperature regions (thousands of blocks) so hot and cold areas always meet through temperate ones, never desert beside snow; tied to the continent map so each continent gets a spread of climates. **Both:** humidity from distance to ocean (wet coasts, drier interiors) plus noise. Feeds the router's `temperature` / `vegetation`. |
| 4 | Rivers and lakes | River network traced from the continent map (downhill from inland to coast), carved through the router. Lakes in basins. Riverbank decoration is Ecohaven's job. |
| 5 | Biome and structure variety per continent | Make sure each continent has a spread of climates and key structures. New biomes through Biolith (Exotic Worlds has Biolith compat). |
| 6 | Coastal landforms | Giant's-Causeway-style basalt columns and similar placed landforms. |
| 7 | Exploration progression | Locked continents, Nether Star shrine, Worldseeker Compass, frontier currents/wind. **Undecided** whether this lives in Ecoscape or its own mod. |

### Ideas under discussion (from the user, 2026-12-18)

Not decided or scheduled yet. Discuss each before building it.

1. **Rare island types, some of them guaranteed.** *System built 2026-12-18, mushroom only (guaranteed). Other types later, user to choose.*
   - *Notes:* the island lattice already exists, so types would be a per-island roll. Candidates: mushroom island (vanilla's mushroom band, continentalness below -1.05), volcanic, basalt columns, atoll ring, archipelago cluster, sea-stack island.
   - *Guarantees:* finite worlds could place guaranteed islands the way continent sites are placed (far from land). Infinite worlds would need a per-region guarantee.
   - *Biomes:* any type with its own biomes needs Biolith or our own biome choice.
2. **Coastline generation and realism.**
   - *Direction settled (2026-12-18). Design approach chosen:*
     - **Cliff recipes:** numbers in JSON (datapack-overridable), not built structures and not drawn images. The user ruled out in-game building.
     - **Block detail:** the user wants it more complex than plain stone, with slabs, stairs and similar where suitable. That needs a block-detail pass after the terrain, because the terrain shape itself only makes full blocks.
     - **Preview:** a dev command to rebuild a test strip of coast after `/reload`.
     - *Built 2026-12-19 (cliffs, styles, detail pass, preview), then bays, beach-or-cliff coasts and taller cliffs: see "Coasts" above.*
   - **More beaches** where land meets the sea smoothly, and **cliffs** elsewhere, more detailed and realistic.
     - *Notes:* a "cliffiness" field along the coast. Gentle coasts get a wide, flat transition; steep coasts get a sharp continentalness step plus a cliff-face density with ledges or strata and undercuts.
     - *Biomes:* vanilla already picks beach for high-erosion coasts and stony shore for low-erosion ones. Driving erosion from the same field would keep shape and biome in agreement.
   - **Geological formations: stacks, stumps, arches and similar.**
     - *Notes:* stacks and stumps can be simple column shapes in the density function in shallow water off cliff coasts, which is chunk-safe. Arches need a 3D shape carved through a headland: harder, but also density-based.
   - **Relatively shallow water before the continental shelf.**
     - *Notes:* a shelf plateau in the continentalness profile, held shallow out to a shelf width, then a steep drop. Overlaps milestone 2.
   - **Rock lines and rock pools in shallow areas.**
     - *Notes:* rock lines (reef ridges, skerries) could be terrain shape. Rock pools are small decoration. Minecraft has no tides, so pools would sit on rocky shore platforms. Which mod owns the decoration is still open (Ecohaven decorates any terrain).
   - **User feedback, 2026-12-19 (after the first cliff build).** User agreed: 60/40 beach/cliff, heights 20–45, estuaries with rivers, build in order. Bays, beach-or-cliff coasts and taller cliffs are BUILT; depth, then formations, then rock lines/pools are next:
     - *Beaches common, and bays*: the coastline only has large-scale bends now. Plan: a bay field carving coves and bays of about 150–600 blocks into the land. Bays get beaches at their head; cliffs go on headlands (convex coast). Cliffness then follows coast shape as well as noise.
     - *Taller, sharper, steeper cliffs*: plan: heights about 20–45 blocks, steepness near vertical, sharp tops by default, shorter fall-back behind the top. Existing styles retuned.
     - *Never grass meeting the sea*: every coast column becomes BEACH, CLIFF or (later) ESTUARY. Beaches: a guaranteed sand strip from the waterline to a few blocks above sea, about 8–20 blocks wide, by a surface pass. Erosion is biased so vanilla also picks the beach biome there; cliff coasts pick stony shore. Estuaries need rivers (milestone 4), so they come with rivers.
     - *Stacks, stumps, arches*: density shapes off cliff headlands. Stacks are noisy columns up to cliff height, 5–60 blocks out. Stumps are worn stacks near the waterline. Arches are a stack still joined to the headland with a sea tunnel cut through.
     - *Shallow water off beaches, deeper off cliffs*: plan: a shelf in the depth profile. Beaches stay about 2–8 deep for 100–250 blocks, then drop to the shelf. Cliffs drop to 10–20 at the foot.
     - *Rock lines and pools*: plan: a wave-cut rock platform at sea level in front of cliffs, with ridges along the rock bands (rock lines) and water-filled hollows (pools); occasional rock lines/skerries off sand beaches. Done in Ecoscape's detail pass, since the shape and the rock bands live here.
3. **Terrain: fewer hilly areas, but guaranteed mountains somewhere on the map.** *Built 2026-12-18 (one range per continent; flatter erosion elsewhere).*
   - *Notes:* bias erosion toward flatter terrain in general.
   - *Mountains:* add deliberate mountain ranges as a field (a ridge line through a continent, lowering erosion and raising the peaks-and-valleys value), with at least one guaranteed. Fits milestone 2's per-continent character.
4. **Realistic terrain, but not too large in scale.**
   - *Settled:* not oversized, but slightly larger than vanilla. Done as 1.25× horizontal and 1.15× vertical (see Terrain).

### New direction: a world heightmap from real elevation data (decided 2026-12-19)

The user judged the noise-based coasts (bays, beach/cliff classification) not realistic enough and asked for a data-driven approach. Decided:
- **Real pieces + erosion:** the large shapes (coastline outlines, bays, mountain ranges, valleys) come from pieces of real elevation data, fitted to our continent layout, rotated/flipped/blended, with a light erosion pass to join them.
- **Finite worlds first.** Infinite worlds come later (regions with blended edges).
- **Scale:** 15–20 m per block horizontally (working value 17.5 m), heights stretched upward so cliffs and hills don't come out flat.

Plan:
1. Collect samples of real coastlines and mountains and show the user preview maps (no worldgen changes yet).
2. Build the heightmap at world creation (finite worlds: one value every 8 blocks, about 1000 × 1000 for an 8192 lap) and drive terrain height from it.
3. Rebuild the coast work on the true map: real distance to the coast, coast exposure decides beach or cliff, then depth, formations, and rivers/estuaries from traced water flow.
   - Kept: cliff styles, the block-detail pass, the preview command.
   - Replaced: the noise bays and the gradient-based coast distance.

**Step 1 done (2026-12-19): sample previews.**
- 15 tiles fetched to the scratchpad (`dem/tiles`); `dem/preview.py` renders regions at one pixel per 8 blocks (140 m).
- Regions: Cornwall, Brittany (Crozon), Skye, Algarve, Corsica, Mallorca, Bernese Alps, Aquitaine.
- Trial height stretch: `blocks = 220 × (1 − e^(−m/1400))`, so 100 m → 15 blocks, 1000 m → 112, 4460 m (Alps) → 211.
- Observations:
  - Real data gives rias/estuaries (Cornwall), sea lochs (Skye), a lagoon and dune coast (Aquitaine), and drowned valleys, all at a believable size.
  - Lowland coasts stay low: Cornwall's median is 16 blocks above sea.
- **Scale fact:** at 17.5 m/block an 8192 lap is 143 km across. With 25% land that is about 5100 km², so each of the 3 continents is about Skye-sized (1700 km²). Mallorca (3640 km²) and Corsica (8700 km²) are bigger than one continent.

**Step 2, prototype (2026-12-19, user: regions with styles per continent, whole continent from real pieces).** `dem/proto.py` in the scratchpad (Python + numba). It builds one continent from a guide (`ecoscape-preview/GuideDump.java` dumps landness + mountains at 8-block cells).

How it works:
- **Library:** 6 styles, each with 1–3 real source areas: rias (Cornwall, Brittany, Galicia), highland (Skye, Kyle, Mull), mediterranean (Corsica, Sardinia, Mallorca), cliffs (Algarve/Vicentina, Normandy, Dorset), dunes (Aquitaine, Médoc, Landes), alpine (Alps).
  - Land heights use the stretch above. Source sea cells use a placeholder sea floor (−3·√distance, to −60), so joins through water are smooth.
- **Regions:** 3–5 on the main continent (about one per 2.5 million blocks²), from warped Voronoi cells; the mountain range is `alpine`.
- **Quilting:** 96-cell pieces (768 blocks) with 24-cell overlap, raster order.
  - 300 random windows × 8 orientations per slot, from the slot's style; on region borders, from both styles.
  - Cost = overlap SSD/100 + 4 × outline mismatch (both blurred 6 cells) + 2 × shortfall under the range's target height (up to 160 blocks).
  - One of the best 3 is picked. Joins are cut along the minimum-error path (Efros–Freeman) and feathered 3 cells.
- **Finish:** sea floor recomputed from the final land, then 400k erosion droplets.
- **Timing:** about 23 s for an 8192-lap continent, 84 s at 16384 (Python, one thread).

Results:
- The 16384 continent (17.5 million blocks²) looks like a believable real island: sea lochs and headlands in the north, a central massif, rias and islets in the south.
- The 8192 continent has too few pieces: it is dominated by smooth lowland and keeps the guide's straight edges.
- **Weak points:** too few sources per style (repetition, straight coasts from the cliffs/dunes sources); the range becomes a broad massif rather than a chain; region borders can still be abrupt; the sea floor is a placeholder.

**Step 2b, prototype round 2 (2026-12-19, user: use 16384 and do another round).** Default finite size is now 1024 chunks. Changes:
- **Library:** 5–6 sources per style (34 areas, 66 tiles).
  - Added: Kerry, Pembrokeshire, north Brittany; Harris, Sutherland, Connemara; west Crete, Mani; Seven Sisters, Clare, Nazaré; Vendée, west Jutland; Pyrenees, Dolomites.
- **Height stretch** changed to `0.85·m/17.5 + 30·(1 − e^(−m/400))`, i.e. about true scale with low ground lifted: 100 m → 11, 1000 m → 76, 2000 m → 127, 4460 m → 247 blocks. The old curve flattened summits.
- **Costs:**
  - overlap SSD divided by (100 + variance of the existing terrain there), so rough coasts aren't out-scored by smooth pieces;
  - outline weight 3.5, blur 8;
  - a height envelope (45 blocks, rising to 200 within about 1500 blocks of the range) penalises excess height;
  - a range target up to 170 blocks.
- **Pools:** on region borders, pieces come from both styles at ≥ 15%. Slots with ≥ 10% range cells may use alpine pieces (the range is narrower than a piece).
- **Final soft cap** by distance from the range: `50 + 70·wide + 160·near` blocks, eased in over the top 25 blocks, so mountain blocks step down through foothills.
- **Timing:** about 150 s per 16384 continent in Python.

Result: seed 3 gives a real Alpine chain with snow peaks, valleys and foothills, sea lochs in the north and islands in the south. Remaining issues:
- broad lowland regions (dunes style) are flat and plain;
- occasional straight seams and N–S streaks from erosion on smooth slopes;
- the guide's small islands are mostly ignored.

**Step 3, ported into the mod (2026-12-19, user: "Port it into the mod and fix the mountain edges").** Package `worldgen/relief/`:
- **Mountain-edge fix ("ramped joins"), replacing the soft cap.** Across every join between pieces, the jump is the height difference minus the local slope. A Poisson solve (FFT on the torus) turns those jumps into a step field S. Then `e += blur_σ(S) − S` with σ 30 cells, so each step becomes a slope about 1000 blocks wide. Applied before the 3-cell feather. Seen in the prototype and in the mod's own renders: the massifs now rise from foothills.
- **`tools/relief/`:**
  - `sources.py`: the 32 areas;
  - `fetch_tiles.py`;
  - `export_library.py` writes `src/main/resources/ecoscape/relief/library.bin.gz` (4.5 MB, 1 byte per cell in blocks). Attribution is in `ATTRIBUTION.txt` next to it and in `fabric.mod.json`. The data is not CC0.
- **`ReliefLibrary`** loads the file once per JVM and precomputes the sea floor, blurred outline masks and candidate windows.
- **`ReliefBuilder`** is the prototype in Java, periodic over the torus, with cells of 8 blocks:
  1. the guide (`ContinentField.sample`: landness and mountains in one evaluation);
  2. regions (wrapped flood fill; centres on every landmass ≥ 8000 cells; warped Voronoi);
  3. quilting with seams on all filled sides, including the wrap;
  4. ramped joins, then feathering;
  5. droplet erosion (wrapping);
  6. the sea floor.

  It is deterministic: one sequential RNG, and candidate scoring is parallel by index. A 16384 world builds in about 8 s.
- **`ReliefMap`:**
  - bicubic height, plus derived landness (distance to the coast; low shores within 40 blocks dip into the coast band so they get beaches; sea depth) and erosion (local relief);
  - cached in memory and in `<game dir>/ecoscape/relief/<key>.bin.gz`;
  - used when the world is finite, both axes are ≥ 1536 blocks and the library is present; `-Decoscape.noRelief=true` turns it off.
- **Wiring:**
  - `ContinentMapFunction` owns the map (`reliefOf`) and outputs relief continentalness, with mushroom pull.
  - `ecoscape:relief` (`ReliefFunction`) has modes height / factor (6 lowland → 3.5 mountain) / jaggedness 0 / erosion / weirdness (moved out of the |w| < 0.05 river band). It wraps the noise functions as `fallback` and compiles to them where there is no map (infinite worlds).
  - `CoastCliffFunction` passes through, and `RockDetailFeature` uses `CoastPlan.NONE` (inland detail only).
- **Tests:** `ReliefTest` (FFT, ramp, an 8192 build: deterministic, ≥ 85% outline agreement, continuous across the edge).
- **Round 2: natural hills and valleys** (2026-12-19; the user found the terrain unnatural). Measured as the median height range over 136 blocks, built map vs real sources:
  - Before: highland and mediterranean came out at about half their real relief (12 vs 28/23), and dunes and cliffs (genuinely flat) covered half the land.
  - Cause: selection, not the joins or erosion (those cost 10–20%). The 45-block envelope and "best 3 of 3200" picked the smoothest, lowest pieces.
  - Fixes:
    - `ENVELOPE_BASE` 100 (the range lift is now +100);
    - pick among the best 16;
    - a hilliness term `W_ROUGH 2 × max(0, 1 − slope/median slope of the drawn windows)²`, using `Source.windowSlope`;
    - a new inland style `hills` (Welsh Marches, Tuscany, Black Forest, Scottish Borders, Ardennes, Devon);
    - `cliffs`/`dunes` are now coastal-only styles, in a band 24 cells (192 blocks) wide along each region's coast (`COAST_BAND`). Each region gets an inland style plus a coastal style (cliffs, dunes or its own; `hills` always gets a coastal one).
  - After: highland 26–28, mediterranean 23–31, hills 15–20 (real 13), and all styles are at or above their sources.
  - `ReliefBuilder.Stage` allows stage-by-stage diagnostics. `BUILD_VERSION` is now 2.
  - Still to judge in-game:
    - no detail below about 16 blocks (bicubic between 8-block cells; then local-relief exaggeration and detail noise, ideas C/D);
    - some erosion streaks on smooth slopes.
- **Round 3: flow-based erosion** (2026-12-19, user: "it'll help with rivers"). `FlowErosion` replaces the droplets, which left parallel grooves: about one drop per 8 cells, parallel paths on smooth slopes, possibly a grid bias.
  - Each pass:
    - a priority flood from the coast (hollows filled for routing only, so it gives a drainage order);
    - every land cell drains into its steepest lower neighbour (8 neighbours);
    - drainage area is summed downstream;
    - an implicit stream-power update `h = (h + F·h_r)/(1+F)`, `F = K·√area/d`, `K = 0.1`, 5 passes. It never raises a cell, and land stays ≥ 0.6.
  - Then:
    - `widenValleys` spreads the cut sideways (2 × the blurred cut), so channels become V valleys rather than 1-cell trenches;
    - `grade` makes every stream (area ≥ 200 cells ≈ 4 km² real; one cell is 140 m square) descend to the sea, lowering only (hollows on streams are cut through; lakes later, deliberately).
  - Results on seed 1 and seed 3:
    - 99.9% of stream cells descend;
    - land is lowered by 4–5 blocks on average and rivers by about 11;
    - relief rose (highland 31 vs real 28);
    - a build takes about 11 s.
  - `Result.drainage` (area per cell) is the starting point for rivers. It isn't cached on disk yet.
  - `ReliefTest` also checks that ≥ 99% of streams descend. `BUILD_VERSION` is now 3.
  - Data artefact: the dune sources (Landes) show forestry-parcel stripes, because the DSM includes canopy.
- **In-game test 1** (2026-12-19, user): "feels more natural". Remaining quirks: floating islands and big cave openings in hills.
  - Causes:
    - Above the surface, vanilla's density falls by only `factor`/128 per block (`noiseGradientDensity`), so with factor 3.5–6 the base 3D noise lifts blobs about 10 blocks;
    - vanilla's entrance noise, cheese caverns and noodle caves open onto slopes.
  - Fix: `ReliefShapeFunction` (`ecoscape:relief_shape`, finite relief worlds only; otherwise it compiles to its input). It wraps the cave choice (with `terrain` = sloped cheese, inside the interpolation) and the noodle caves:
    - nothing solid more than 3 blocks above the relief surface;
    - below it, the terrain density is used and is solid from 3 blocks down;
    - caves fade in between 6 and 12 blocks down;
    - entrance patches (periodic noise, cell 160, smoothstep 0.42–0.6, about a tenth of the land) keep vanilla caves.
  - Carvers (cave and canyon carvers in the biomes) are separate and not covered. If openings remain, they are the likely source.
  - Tests: `ReliefShapeFunctionTest`.
- **In-game test 2** (user): much preferred. Vanilla rivers still appeared.
  - Cause: when a 3D function uses a 2D one, the optimiser wraps it in a `SliceFunction` sampler (`DfRewriteRule.SLICE_UNIFORM_AXES`), and `fieldOf`/`reliefOf` only looked through `CachingDensitySampler`. Some relief functions (the weirdness remap among them) therefore fell back to vanilla. The log showed "'continents' is not a continent map" for terrain_erosion and coast_cliffs.
  - Fix: `ContinentMapFunction.find` walks any record wrapper's `DensitySampler` components (depth 8). `ReliefFunction` now warns if it ever falls back.
- **Rivers and lakes** (2026-12-19, user: 3× width, keep rapids, lakes now):
  - **Lakes:** `FlowErosion.lakes` takes connected hollows (filled − ground > 0.05) of ≥ 8 cells and ≥ 2.5 blocks deep, above sea level + 2, with the level at the spill height. `grade` no longer cuts through them. About 50 per 16384 world, median about 65 blocks across. At 1.5 deep there were 100–130, many of them puddle strings.
  - **`RiverNetwork`** (built in `ReliefMap` from the final heights, so cached maps get the same network):
    - rivers where ≥ 200 cells drain, outside lakes;
    - width 3 × 2.5 m·√km² / 17.5, clamped 1–24; depth 1 + w/5, at most 5;
    - water level `floor(e − 1)`, min-propagated downstream, at least the level of the lake a river runs into, 0 at the sea;
    - course points smoothed over ±2 cells along the river, then Catmull-Rom with meander swing `(2 + 0.8w)·flat²·noise(56)`, a point every 0.5 blocks (about 430 000 per world), in 16-block buckets;
    - `column(x, z, sea)` gives water top, bed top, bank cap and levee. Banks are a smoothstep from water top + 1 up to the natural ground over 2 (steep) to 2w ≤ 16 (flat) blocks; levees reach the water top within 0.6 of the bank. Lakes: water where the natural ground is below the water top within 1 cell of the hollow, with a rim (levee) at 2 cells. About 2–3 µs per lookup.
    - Self-check `risingSteps` is 0.
  - **`ecoscape:rivers` (`RiverFunction`):** final density wrapper, per block, with a per-thread column cache (4096). It carves the channel (air from the bed up) and caps the banks; levees and rims raise solid ground up to 6 blocks deep only.
  - **`ecoscape:river_water` (`RiverWaterFeature`, RAW_GENERATION after rock detail):**
    - fills air from the water top down to 48 blocks;
    - bed materials: gravel in steep streams; sand, gravel and clay in lowland rivers; sand and mud at channel edges; mud, clay and gravel in lakes;
    - schedules a fluid tick on top water next to air, so steps flow as riffles and falls;
    - vanilla's freeze step makes ice in cold biomes.
  - There is no river biome (no fish or squid in rivers yet) and no estuaries (coast work).
  - `BUILD_VERSION` is now 4. Tests: `risingSteps == 0`, channels have a bed below the water, river water ≥ sea level.
- **In-game test 3** (2026-12-20, user): asked for beaches as real biomes and real cliffs ("normal biome on top and then sheer drops"). Bug: a cave biome (ore veins showing) in the open, in mountains.
  - **Cause of the bug:** in entrance patches `ReliefShapeFunction` lifted the seal completely, so vanilla's cheese caverns and 3D-noise hollows opened to the sky. Ground in such a pit lies 30+ blocks below the relief surface, and vanilla's biome depth (from the relief offset) picks dripstone/lush caves from about 26 blocks down. Rivers were ruled out (measured: no channel or bank more than 15 blocks below the relief surface).
  - **Fix:** the seal (terrain solid from 3 blocks down, caves from 6–12) now holds everywhere. In entrance patches only vanilla's entrance tunnels (`entrances` = `overworld/caves/entrances` × 5, a new optional field) cut through it. Noodles still open in patches.
  - **Coasts on the relief (`coast/ReliefCoast`):** the old noise-world coast code (`CoastPlan`, `CoastField` cliff styles, `RockDetail`) now runs on relief worlds, driven by the relief:
    - the coastline is the relief's smoothed signed coast distance (cells blurred r 1), ± 3 blocks of wobble (noise 24);
    - cliffness = 0.5 + 0.4 × (`(coastTop − 4)/3` + 0.8 × regional noise (±1) + 2.4 × (0.5 − land share ±48 blocks) − 3 × river-near); `coastTop` = the highest land within ±24 blocks, blurred. Coastal land is low at this scale (median 3 blocks, 90th percentile 7.7), so height leans rather than decides;
    - cliff height = max(coastTop + 3, 14 ± 6), clamped 10–50 (`CoastField.column(..., height)`, ±15% along the coast). Fixed-height cliffs stay level for 6 + 0.4 h, then taper over 1.5 h (noise worlds keep h + 12 and 2.5 h);
    - result on seed 1 (16384): 37% of the coastline is cliff, mostly 10–20 blocks (mean 15), some 20–40. River mouths and bays get beaches.
  - **Biomes:** `ContinentMapFunction` takes landness from `ReliefCoast.landness`. On beaches it is −0.06 (mid coast band) to the back of the beach, then d/500 over 10 blocks. Cliff tops get max(0.005, d/500), never the coast band. At sea the old depth formula applies. `ReliefFunction` erosion → 0.25 and weirdness → the low slice (0.07–0.25) by `beachness`, which is vanilla's band where the coast is always beach (snowy beach / desert by temperature). `ReliefMap` erosion now uses the land-only local range, so the cliff drop doesn't count as rugged land. `ReliefMap.landness` (the low-shore dip) was removed.
  - Tests: `ReliefTest` checks the cliff share (0.2–0.6), cliff tops out of the coast band, beaches in it with beachness 1, and cliffs ≥ 10. `ReliefShapeFunctionTest` checks that caverns stay sealed in patches and entrance tunnels open.
  - Previews (scratch): `CoastCheck` (stats + shaded map), `CliffSection` (vertical section).
- **In-game test 4** (2026-12-20, user): "bays don't look natural", "a strip of grass before the sea". Checked against the save itself (a Python region reader in the scratchpad `worldscan/`; the relief rebuilt from the world seed matches it: 98% land/water agreement, 3.6 blocks mean height difference). Findings:
  - **Grass strip:** in 26.3 `#minecraft:dirt` no longer holds grass (it is `#grass_blocks`), so `RockDetail.sand` stopped at the first grass block and the beach's seaward shelf (d −7…0, level with the water, ocean biome) kept vanilla's grass. Now `#substrate_overworld` (also in `RiverWaterFeature`). The beach biome also reaches 20 blocks out over the shallows (coast-band landness, fading by 30).
  - **Ponds ringed by beaches:** basins below sea level cut off from the ocean (0.7% of the land area in that world). `ReliefBuilder.fillEnclosedSea` raises sea patches < 5000 cells that aren't connected to the rest to 1 block. `BUILD_VERSION` is 5.
  - **Uniform sand everywhere:** beach width now follows exposure: sea share within ±112 blocks (`ReliefMap.seaShare`), full width at ≥ 0.45, a quarter of it at ≤ 0.15 (inlets, channels).
  - **Cliff feet:** underwater soil in front of cliffs becomes gravel with 25% stone (`RockDetail.seabed`). Ecohaven's `WoodlandSurfaceFeature` was turning that dirt into patched grass under water; it now skips columns with fluid above.
  - Most grass-banked water found inland is lowland rivers, which is right.
  - Answer to "is it real data?": the heights are real (Copernicus pieces fitted to the procedural continent outline); the outline itself is procedural; beach/cliff choice and the sea floor are rules (the DEM has no sea or shore types).
- **Shore transitions** (2026-12-20, user: "the beach should continue in front of the cliff", "a transition between beach and land: dunes or a bank"):
  - **One character per profile:** cliffness, cliff height and the back-shore are read at the nearest coastline point (`ReliefCoast.anchor`: the column moved `d` down the coast-distance gradient). Before, they were read at the column, where the coast top grows inland, so beaches turned into cliffs and dunes into banks partway up (7% of beach profiles switched; the test now allows < 5%, and it is near 0).
  - **Foot beach:** where cliffness is just past the cliff threshold (0.5 … 0.7), the beach carries on in front of the face, narrowing to nothing; the face starts behind it. `RockDetail` sands it. (Replaced by foreshores after in-game test 5.)
  - **Back-shore** (`CoastPlan.Shore`, `backSurface`): dunes (low coast, the usual case, 85% of beach coast in the test world) are a band 10–22 blocks wide behind the beach, rising from the beach top to the land with a hummocky crest 2–6 blocks high (higher on open coasts), sand with sparse dry grass and dead bushes. A bank (coastal land ≥ ~6 blocks, or next to a cliff) is a steep rise of 1.5 + 0.35 × height blocks; next to cliffs it reaches the lowest cliff top, then tapers back to the land; its face is coarse dirt/dirt. The beach biome runs through the dunes and stops within 2 blocks of a bank.
  - Fix: tall dry grass is a single block in 26.3 (setting a double-plant half crashed feature placement).
- **In-game test 5** (2026-12-20, user, world seed 6025279513943397242). Four issues; checked against the save (`worldscan/`, scratch `RiverCheck`, `RiverMap`, `LakeStats`, `CutCheck`, `Shade`):
  - **Rivers stopping and starting ~100 blocks later:** they ran into "lakes" that were dry. A lake was any hollow ≥ 2.5 deep at its deepest; lowland valleys a couple of blocks below their outlet became huge branching lakes (the two biggest 6300 and 4000 cells, mean depth 2, right behind the coast) with water about 2 blocks above the map's ground, and the terrain's detail (about 1 block above the map on average, rougher) left 71% of them dry. Rivers aren't traced through lakes, so they vanished. Also why some "ended before the sea".
    - Lakes now need ≥ 6 deep at the deepest and ≥ 2.5 mean (16 lakes in that world instead of 82), and their bed is carved (at the map's ground, at least a block under the water), so planned water always shows.
    - Shallower hollows are **breached** like a river cuts a sill (`FlowErosion.breachHollows`): from each hollow's lowest cell, the least-cost path (ground above the pit to dig, × a smooth noise so flat crossings wander) to lower ground or the sea, lowered to a steady descent. 3 rounds before the erosion passes (erosion deepens whatever path water takes; across a filled flat those were straight lines it cut into straight valleys) and 3 after; what is left is filled to a plain. `BUILD_VERSION` 6.
    - **Rho8 routing** (diagonal steps count 2 − ρ, ρ per cell): breaks D8's straight N–S/E–W/45° channels.
  - **Streams cutting too much / rivers all one shape:** measured against the map, channels sit only 1.5–2.5 blocks down; the walls came from the bank: a fixed 2-block smoothstep on slopes down to the map's ground, while the real ground (with detail) stands higher. Banks are now a side slope that only trims what stands above it, out to where it clears the detail (+3): about 45° for small streams on steep ground (a gully), down to 0.12 for big lowland rivers (a floodplain); reach 2–16 blocks. Width varies along the course: × (0.8 + 0.4 flatness) × (1 ± 0.25 noise), depth the other way.
  - **Junctions:** meanders moved the curve's samples, so a tributary aimed at the main river's unswung course (up to ~20 blocks off). The meander now moves the course points, so tributaries end on the main river; a tributary also keeps its own width to the junction (it used to flare to the main river's).
  - **Estuaries:** rivers ≥ 3 wide flare over their last 12 cells (t², up to 2.5× at the mouth, half-width ≤ 20), water at sea level, a block deeper, flat banks; mud/sand beds and mud flats on the banks within 4 blocks (`Column.estuary`, `mudflat`). The channel stops at the coastline.
  - **Coasts (user: "the coastline is continuous apart from estuaries, with beaches in front most of the time, or rocks, or just the sea"):** every coast keeps its land edge (dunes, bank or cliff) and gets a **foreshore** in front: beach, rock platform (`Shore.rockShare`; rises 1 block, 4–12 wide, rock mix + boulders, stony shore biome via `ReliefCoast.shoreErosion`), or open water (cliffs only). Chosen per stretch from a 350-block noise read at the coastline point, blended so widths change gradually; exposed coasts get more rock/open water; river mouths are always beach. In the test world: cliffs 46% beach / 39% rocks / 15% open, low coasts 87% beach / 13% rocks (70% beach overall). Dunes only behind sand.
- **In-game test 6** (2026-12-20, user, world seed 6801359285028051627): rivers continuous now; "no actual estuaries, the river stops just before the sea"; "banks have two banks, a normal one and a wider one higher up".
  - **Sand bar at the mouth** (in the save: a 2–4 block strip at y 63 across the estuary): the bank's levee (ground kept up to the water's top, a block above the water) ran around the channel's end in the shallows. No levees in estuaries or where the ground is already under the water. The mouth's channel also runs on until the map is 2.5 below sea level (through the shore's dry edge).
  - **Estuaries longer:** last 20 cells (~160 blocks), flare t^1.5 to 3× the width.
  - **Double bank:** the bank slope stopped at its 16-block reach where the land needed more, leaving a trimmed bench and a step up to untrimmed ground. The profile now curves upward (water + 1 + slope·off + curve·off², the curve fitted so it meets the terrain plus detail at the reach). Also: the breach/grade cuts after erosion are widened like the erosion's (then graded again), so rivers don't sit in one-cell trenches. `BUILD_VERSION` 7.
- **Rock pools biome** (2026-12-24, user: "a lot of rocks in the water, half way in the water, sometimes lines of rocks like in real life; realistic stone, and ores that are found there"; a first version, to be worked on later):
  - **Biome** `ecoscape:rock_pools` (hand-written JSON: stony shore's settings and feature order, plus `ecoscape:rock_pools` after the amethyst geode; water `#3d8fd1`; tags `#minecraft:is_overworld`, `#c:is_stony_shores`). One biome for every climate (temperature 0.2).
  - **Placement:** the presets' biome source is now `ecoscape:coast_biomes` (`biome/CoastBiomeSource`), which wraps the multi-noise source and lays coast biomes over it from the relief's coast plan (climate parameters can't say "rock foreshore"). Rock pools where the foreshore is ≥ 50% rock (`ReliefCoast.rockPools`): the platform and up to ~18 blocks out to sea, with ragged ends and outer edge, between 24 below and 16 above sea level (caves keep their biomes). About 21% of the coastline in the test world; 0.4 µs a column, memoised per quart column per chunk. Noise worlds (no relief map) are unchanged.
  - **Feature** `coast/RockPoolsFeature` (local modifications, its columns only): the platform and shallow floor turned to the region's rock (`ReliefCoast.geology`, 900-block noise: slate = deepslate/tuff, grey = stone/andesite, granite, limestone = calcite/diorite/stone) with sand and gravel pockets on deeper floor; **rock lines** in about half the stretches (the upturned edges of the beds: parallel reefs along `ReliefCoast.strike`, stepped to 15° (a smooth angle swings far-off lines round), spaced 5–9 blocks by rock type, warped, broken, standing 0–2 above the water); **boulders** (2.5% of shallow columns, radius 1–2, tops at the water's surface or 1–2 above); **pools** in the platform above the water (1–2 deep, only where every side holds the water, some seagrass); exposed **ores** in the rock: copper (slate 2.2%, granite 2.5%, grey 1.2%: Cornish/Irish shores) and iron (limestone 1.5%, others ~0.6–1%), deepslate variants in slate.
  - Ecohaven's coastal exposure counts `#c:is_stony_shores` as shore.
  - Not tested in-game. Later: per-climate variants, wrack/kelp/limpet-ish detail, tide-line colouring, better ends of rock stretches.
- **In-game test 7** (2026-12-24, user, world seed -4278072437857745616, at (140, 91)): "a smaller stream should merge more nicely with the larger one, and they should compound so the result is slightly larger; why the cross?"
  - **The cross:** two side streams (from the north-west and from the east) flowed into the same main-river cell from opposite banks, and both curves ended on that cell's course point, so they read as one stream crossing the other. Side streams now end a little way down the main river's next segment (`JOIN_AT`: the largest at 0.45, others at 0.9), heading the way it flows: they join angled downstream and opposite ones are staggered.
  - **Not compounding:** width comes from the drainage area, and the junction cell's area already counts the side stream, so the main river's segment above the junction widened to it (over 8 blocks upstream) and nothing changed where the stream joined (2 → 2.5 blocks here). The main river now keeps its inflow's width until the first side stream joins its segment, then widens over a fifth of a segment (`widenAt`, `JOIN_WIDEN`).
  - **Straight streams:** on an even slope the routing runs exactly along a grid row (the eastern stream, 40–70 blocks dead straight). Every course point now also swings by a wiggle of up to 2.5 blocks (28-block noise), independent of flatness. No `BUILD_VERSION` change (rivers are rebuilt from the cached heights).
- **In-game test 8** (2026-12-24, user, world seed -3540520240546426252, at (-1163, -182)): "the rock pools generate before the sea, and the river beds just before the sea are weirdly patterned; they should just become sand".
  - **Rock pools inland:** the sea there is a long, narrow, winding inlet (a drowned valley, 20–40 blocks wide) with the estuary at its end. The rock foreshore from both sides (4–12 block platforms rising a block above the water) filled most of it, so the terrain was a dry stone platform at sea level and the rock pools biome carpeted it, 50 × 100 blocks. Rock platforms need waves: the foreshore's rock share now becomes beach as the relief's sea share at the coastline point falls from 0.35 to 0.2 (`ROCK_SHELTERED`, `ROCK_EXPOSED_SPAN`; open coasts are 0.4–0.6, that inlet 0.14). Sheltered inlets get sand; the stony shore and rock pools biomes follow.
  - **Patterned estuary beds:** the bed was a per-block mix of sand, mud, gravel and clay. Estuary beds are now sand, and the mud flats on their banks plain mud.
- **In-game test 9** (2026-12-24, user, world seed 1532598952012296876, at (47, -740)): "the rock pools should appear in the sea, not in place of the beaches; the rivers still don't merge nicely into the sea, there are random grass bits and oddly placed sand in the river; the river should become a lot wider with a smooth rounded coastline, very wide at the end like in real life".
  - **Rock pools in the sea:** rocky stretches keep their beach on land (`ReliefCoast.landForeshore`: the rock share becomes beach for the terrain, the stony-shore erosion and the beach biome), and the rock pools biome covers only the sea in front, from the waterline (d < 0) to ~18 blocks out (`foreshore` still says where the shore is rocky). `RockPoolsFeature` works on underwater columns only (beach sand stays); platform pools removed (there is no platform); boulders 2.5% → 4.5% of columns.
  - **Grass in the estuary:** planned water columns stayed dry because vanilla's grass patches had grown short grass on the channel floor and the fill stopped at the first non-air block. `RiverWaterFeature` now treats replaceable plants as air (and the grass block under them becomes the bed).
  - **Wide mouths** (`relief/EstuaryMouths`, run first in the `ReliefMap` constructor): every river ≥ 3 blocks wide reaching the sea gets a funnel of sea carved into the heights before the coast is traced, so the coastline, beaches and river all follow it (the sand across the channel was the coast's beach crossing it). Width: the estuary's mouth (river × 3, ≤ 40) at its head, opening quadratically to 10 × the river's width (≥ head + 24, ≤ 200) at the coast over 1.5 × that width (5–30 cells, stopping where the valley floor passes 8 blocks), then out to sea towards the open water (sea cells within 8 cells, 70%, river direction 30%) opening by another half (a bay), so headlands are cut back without spits. 1–3 blocks deep (deepened in test 10); banks rise 2 blocks per cell over 4 cells (beaches, then a gentle slope). Mouth cells count as river for `riverNear` (beaches, no cliffs/rocks). The cache stores the heights from before the carve (no `BUILD_VERSION` change). The test mouth now opens from ~25 to ~100 blocks.
- **In-game test 10** (2026-12-24, user, world seed -1133112763776613575, at (991, -960) and (1735, -1380)): "the rivers sometimes go straight one after another; there was sort of an island where the sea should be".
  - **Island and dry sand in the mouth:** the funnel's floor was only 0.3–2 blocks below sea level (`SEA − 0.05 − 1…3` at the middle, near 0.45 towards the edges). Sea level 63 fills water up to y 62, and the terrain's detail adds about ±3, so most of the funnel stood dry at 57–62 (beach sand) with grass islands at 62–64. The floor now shelves down 0.6 blocks per block in from the edge to 4 (head) … 8 (coast) blocks deep; the test spots are now 3–7.5 down.
  - **Parallel rivers:** on a flat valley floor the routing ran two or three streams down neighbouring grid rows (8 blocks apart) for hundreds of blocks. `FlowErosion.mergeParallel` (after routing, in `RiverNetwork` and `EstuaryMouths`): a stream cell next to another stream, or within 3 cells of one at least twice its size with no ground more than 1.5 blocks above both between them, flows into it when that lies further down the routing order (no loops; own course 5 cells down excluded), largest/nearest first; areas recounted. The doubled channel at the test spot is one river, and the stream alongside joins it at an angle.
- **In-game test 11** (2026-12-24, user, world seed -5237065701602618380, at (357, 1583) and (246, 1680)): "the rivers don't actually link up nicely before the sea, this small stream is still really small near the sea and doesn't connect; at the top of mountains there are dripstone caves out in the open".
  - **Rivers stopping short of the sea:** the plan was right (river water 3–6 blocks past the coastline), but `CoastPlan`'s offshore shelf (`sea level + 0.14 × d`, out to 40 blocks) filled the sea floor up to it. A narrow bay or funnel mouth is never more than 7–12 blocks from a shore, so its whole floor was filled to y 61–62: flat sand at sea level across the bay tip, stranding the rivers (a pond behind a sand bar, a stream ending in a waterfall onto sand). Under water the beach and cliff-foot profiles are now at most `SHELF_OVER_RELIEF` (1.5) blocks above the relief map's own floor (`Shore.natural`); the cut above the profile also trims the terrain detail there. Offline: the bay tip at (250…290, 1540…1582) is 3–5 deep to the river channels instead of y 62 sand.
  - **Dripstone caves on peaks:** vanilla's top slide fades terrain out from y 240 to 256; the relief map's peaks reach y 295 (about 1% of land is above 241), so they were cut flat (stone plateaus with steps) about 25+ blocks below where the relief put them, and the depth the relief height implies made those surfaces "underground": cave biomes (15,000 columns in that world, at y 207–258). Relief worlds now use a top slide from y 304 to 320 (`RELIEF_TOP_SLIDE_START` 16, amplified's), noise worlds keep vanilla's, through the new `ecoscape:relief_choice` density function (compiles only the branch for the world).
- **In-game test 12** (2026-12-24, user, world seed 3589322500638715245, at (639, -853) and (622, -1116)): "the river still cuts off at some points; the sea in the second image is patchy, which looks unnatural, it should be just sand".
  - **River cut off below a lake:** the lake's outlet arm was a diagonal chain of single cells just under the lake's level, with higher ground between them, so the lake's water (only where the ground is under it) left a dry ridge and puddles, and lake cells were never river cells: the outflow started at the first cell past the lake, 35 blocks on. Lake cells on the flow path (area ≥ `STREAM_AREA`) are now river cells too, with the lake's water as their level (fixed: neither lowered from upstream nor from their ground). Under the lake the lake's column wins, so the channel only shows where the ground stands above the lake's water. A river leaving a lake from a wet cell also gets a straight lead-in from that cell's centre (`lakeUp`), closing the half-cell gap every outlet had.
  - **Patchy bed:** the "sea" was a wide river at y 70, its bed a per-block mix of mud, gravel, clay and sand (and vanilla's dirt where the roll kept it). `RiverWaterFeature.bed` is now sand everywhere (rivers, lakes, estuaries); mud flats on estuary banks are unchanged.
- **In-game test 13** (2026-12-24, user, world seed -2021169246318441306, at (875, -2464)): "a slight raised wall of sand here; estuary sides should get the normal biome ground instead of mud".
  - **Sand wall in the estuary:** not the plan (its bed there is 56–59) but vanilla's aquifers: inside the carved channel, below the land's preliminary surface, neighbouring aquifer cells pick different water levels and a thin barrier is left solid between them (here along x 889–890 and z -2437, up to y 60–62, with water or air pockets under it; the surface rule made its top sand). `RiverWaterFeature` now turns any natural block above the column's planned bed (`Column.floorTop`) into water, so barriers (and terrain detail above a lake's bed) go.
  - **Mud flats removed:** estuary banks keep the biome's own ground (the `mudflat` pass is gone; `Column.mudflat` is still computed but unused).
- **In-game test 14** (2026-12-24, user, world seed 5153657749823883247, at (711, 89, 145) and (939, -937)): "another exposed dripstone cave; the river merging with the sea is still a bit off, with a weird kink".
  - **Dripstone caves on valley sides:** river banks trim the ground (`Column.capTop`) 8–10 blocks under the relief surface on steep valley sides, but the biome depth came from the untrimmed relief height, so those surfaces read as underground (600 columns at y 82–90 there). The router's depth (read only by biomes and aquifers) is now `ecoscape:overworld/biome_depth`: in relief worlds the depth of the height after river trims (`ReliefFunction` mode `biome_height`: the relief height lowered to `min(capTop, floorTop)`), elsewhere the terrain's depth (`ReliefChoiceFunction`). Terrain shaping still uses the untrimmed depth.
  - **Kink at the mouth:** the funnel is carved along the river's course on the uncarved map, but the rivers were routed again on the carved map; on a flat valley floor (0.5–1 above sea for kilometres) that routing took another way across it and met the funnel from its side, leaving the funnel's end as a dead-end lobe with a sand spit. Rivers now keep the uncarved routing (`EstuaryMouths.Result.pin`, applied by `FlowErosion.pin`, which rebuilds the order and recounts areas): cells that became sea are where they end. Offline: the river runs into the funnel's head, in line with it.
- **In-game test 15** (2026-12-25, user, world seed 5825787034913288285, at (1237, -2197)): "places like this are slightly too flat, a bit dull, they should be a bit more hilly; biomes like windswept gravelly hills should surely be hilly".
  - **Why:** the quilted real terrain is smooth at 8-block cells where it is gentle, and biome erosion comes from the local relief (`0.6 − range/45`), so the flattest ground got vanilla's windswept erosion band (0.45–0.55) and stood flat (that spot: 5.6 above sea, erosion 0.49).
  - **Hills** (`relief/Hills`, in `ReliefMap`'s constructor before the mouths, coasts and rivers, so all of them follow it; the cache still stores the quilted heights): two-octave periodic noise (220 and 95 blocks), normalised so the amplitude is a typical hill height; amplitude by flatness (none at erosion ≤ 0.2, full from 0.42): 5 blocks, plus up to 7 in the windswept band; varied over ~1100-block patches (×0.55…1); faded near the coast (3–11 cells), along river valleys (drainage ≥ 1000 cells on the pre-hill heights, 2–6 cells) and within 1–5 blocks of sea level; hollows half as deep as hills are high, never below 1.5. Biome erosion is still computed from the pre-hill relief, so biomes don't move and windswept ones get the tallest hills. Offline (that world): RMS added height 0.4 blocks in rugged country, 2–3 in the flattest bands (averaged over the faded coasts and valleys); shaded relief shows rolling hills on the plain.
- **Next:**
  1. in-game test of rivers, lakes, estuary mouths and foreshores (new world: the relief map and coast changed);
  2. in-game test of the rock pools biome (new world: the preset's biome source changed);
  3. stacks, stumps and arches; a shallow shelf.

Data: Copernicus GLO-90 (free, attribution required: "© DLR e.V. 2010-2014 and © Airbus Defence and Space GmbH 2014-2018 provided under COPERNICUS by the European Union and ESA"), fetched from the OpenTopography mirror (`opentopography.s3.sdsc.edu/raster/COP90/COP90_hh/`). Land only (the sea is 0), so the sea floor would be ours, from distance to the coast and coast type.

## Rules for the code

- Deterministic per seed: sorted maps, seeded randoms (`CompileContext.createRandom`), no `Map.of` iteration order.
- Every density function obeys the periodicity contract and has a test that checks `f(x) == f(x + period)`.
- Bounded worldgen: fixed work per column, no neighbouring-chunk scans.
- Data-driven where possible: noise settings and noises generated by datagen, overridable by datapacks.
- Records validate their inputs in compact constructors.

## Settled questions

- Default finite size: 1024 chunks (16384 blocks), since 2026-12-19 (was 512).
- Torus only. A cylinder picked on Exotic Worlds' World Shape screen isn't designed or tested for: the period capture still handles it, so seams line up, but climate falls back to the infinite-world behaviour.
- Climate in the infinite world: spread about sensibly, no repeating bands (milestone 3).

## Open questions

- Exploration progression: in Ecoscape or its own mod (milestone 7).
