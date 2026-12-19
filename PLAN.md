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
| Finite world shape and size | Torus only, 512 chunks (8192 blocks) by default | Room for several continents. Cylinders aren't designed for (see below). |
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
| `ecoscape:ecoscape_finite` | no, servers only | Ecoscape terrain, torus 512 chunks (8192 blocks) | torus 64 chunks (1:8) | torus 688 chunks |

**Singleplayer:** pick **Ecoscape**, then on Exotic Worlds' **World Shape** screen pick **Toroidal**, size **Huge** (512 chunks), with **Compact biomes** off (Ecoscape owns climate). Exotic Worlds' create-world screen strips any shape a world type carries (`ShapedDimensions.stripShapes` in `WorldShapes.applyAtCreation`) and applies the World Shape selection, which defaults to infinite. So a finite preset listed on that screen would silently create an infinite world. That's why `ecoscape_finite` isn't listed.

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

### Coast cliffs (built 2026-12-19, not tested in-game)

The user rejected built structures. Cliffs are made from **cliff styles**: recipes written as numbers in JSON, plus a block-detail pass that adds slabs, stairs, lips and rubble.

**Where cliffs go.** `worldgen/coast/CoastField.cliffness(x,z)` is a noise at 1200/500 blocks, which makes cliffs on about 45% of coasts; the rest stay gentle or beach. `styles(x,z)` picks a style per jittered 1000-block cell from the weighted styles and blends neighbouring cells over 80 blocks. `CoastField` belongs to `ContinentField` (`coast()`), so it is periodic.

**Shape** (`density/CoastCliffFunction`, `ecoscape:coast_cliffs`, which wraps `overworld/base_density` as `final_density`):
- It runs only on columns near the coast (landness -0.6…1.0, cliffness ≥ 0.02) and skips mushroom islands.
- Distance to the coastline is estimated from the continentalness gradient (probes at +4 x and +4 z).
- Seaward of the face it carves open down to about sea−4. Landward it fills rock up to the cliff top, which falls back to the normal terrain over `4.5·height + 16` blocks.
- Strength fades with cliffness and close to the coastline.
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

**Built-in styles** (`CliffStyles.DEFAULTS`):
- `ecoscape:chalk`: sedimentary; calcite/diorite; rounded top.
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

**Not done (discuss first):** stacks, stumps and arches; the shallow shelf; rock lines and pools; matching beach/stony-shore biomes to cliffness. Offline cross-sections could not be drawn (the block classes need the Fabric loader), so the shapes are tuned by reasoning only.

In-game tests:
1. Coasts alternate between gentle shores and cliffs of about 12–30 blocks.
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
     - *Built 2026-12-19 (cliffs, styles, detail pass, preview): see "Coast cliffs" above. The rest of this item is still open.*
   - **More beaches** where land meets the sea smoothly, and **cliffs** elsewhere, more detailed and realistic.
     - *Notes:* a "cliffiness" field along the coast. Gentle coasts get a wide, flat transition; steep coasts get a sharp continentalness step plus a cliff-face density with ledges or strata and undercuts.
     - *Biomes:* vanilla already picks beach for high-erosion coasts and stony shore for low-erosion ones. Driving erosion from the same field would keep shape and biome in agreement.
   - **Geological formations: stacks, stumps, arches and similar.**
     - *Notes:* stacks and stumps can be simple column shapes in the density function in shallow water off cliff coasts, which is chunk-safe. Arches need a 3D shape carved through a headland: harder, but also density-based.
   - **Relatively shallow water before the continental shelf.**
     - *Notes:* a shelf plateau in the continentalness profile, held shallow out to a shelf width, then a steep drop. Overlaps milestone 2.
   - **Rock lines and rock pools in shallow areas.**
     - *Notes:* rock lines (reef ridges, skerries) could be terrain shape. Rock pools are small decoration. Minecraft has no tides, so pools would sit on rocky shore platforms. Which mod owns the decoration is still open (Ecohaven decorates any terrain).
3. **Terrain: fewer hilly areas, but guaranteed mountains somewhere on the map.** *Built 2026-12-18 (one range per continent; flatter erosion elsewhere).*
   - *Notes:* bias erosion toward flatter terrain in general.
   - *Mountains:* add deliberate mountain ranges as a field (a ridge line through a continent, lowering erosion and raising the peaks-and-valleys value), with at least one guaranteed. Fits milestone 2's per-continent character.
4. **Realistic terrain, but not too large in scale.**
   - *Settled:* not oversized, but slightly larger than vanilla. Done as 1.25× horizontal and 1.15× vertical (see Terrain).

## Rules for the code

- Deterministic per seed: sorted maps, seeded randoms (`CompileContext.createRandom`), no `Map.of` iteration order.
- Every density function obeys the periodicity contract and has a test that checks `f(x) == f(x + period)`.
- Bounded worldgen: fixed work per column, no neighbouring-chunk scans.
- Data-driven where possible: noise settings and noises generated by datagen, overridable by datapacks.
- Records validate their inputs in compact constructors.

## Settled questions

- Default finite size: 512 chunks (8192 blocks).
- Torus only. A cylinder picked on Exotic Worlds' World Shape screen isn't designed or tested for: the period capture still handles it, so seams line up, but climate falls back to the infinite-world behaviour.
- Climate in the infinite world: spread about sensibly, no repeating bands (milestone 3).

## Open questions

- Exploration progression: in Ecoscape or its own mod (milestone 7).
