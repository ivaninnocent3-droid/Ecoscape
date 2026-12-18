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
5. **Spawn**: if the origin isn't already land, a smooth bump (radius ≈ 1200 blocks, wrapping through the seam) raises it to landness 0.6. The origin continent makes this rare.
6. **Coastline detail**: `detail_strength` (default 0.25) × the vanilla noise `ecoscape:continent_detail` (wrapped by Exotic Worlds; also the period probe).
7. **Profile** (`ContinentalnessProfile`): landness → vanilla continentalness.
   - The coastline at landness 0 is -0.11.
   - Ocean runs to -0.455 at -0.45, and deep ocean to -1.04 at -2.8, which is also the floor.
   - Inland: near 0.03 at 0.12, mid to 0.3 at 1.0, far 0.8 at 2.2 and 1.0 at 3.5.
   - **No mushroom fields**: continentalness never drops below -1.04. They could come back later as a rare island type.

All lattices have whole cells per period, and coordinates are wrapped as integers, so values repeat **exactly** on looping axes.

`ecoscape:overworld` noise settings are vanilla's overworld built by vanilla's own `NoiseRouterData.registerTerrainNoises` with this continents function, under `ecoscape:overworld/*` names. The generated JSON was checked to be identical to vanilla's apart from those names, so vanilla's terrain splines, erosion, caves, aquifers and biomes all work on top of the new continents.

Tuning without code: `land_fraction` (default 0.25), `finite_continents`, `continent_spacing`, `continent_chance`, `island_chance`, `ocean_gap` and `detail_strength` are optional fields of `data/ecoscape/worldgen/density_function/overworld/continents.json`, so a datapack can override them.

Cost per column (cached with vanilla's `cache`):
- about 13 gradient-noise lookups;
- a scan of a handful of nearby sites and island cells;
- one vanilla noise.

There is no calibration pass: the land share comes from the radii (about 17–21% land on an 8192 torus and 12–19% infinite, before the detail noise).

Tests (`ContinentFieldTest`):
- exact periodicity of the noise and the field;
- continuity across the seam;
- finite worlds: exactly 3 continents (flood fill with wrap, at least 1% of the lap each) on 4096, 8192 and 16384 laps over 12 seeds, each, with the ocean gap between them;
- finite worlds still have small islands;
- infinite worlds: many separate continents, the gap between them and a sensible land share;
- spawn on land for 40 seeds;
- determinism;
- monotone profile with no mushroom band.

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
