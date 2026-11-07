# XRay — world-render design

## Intent

Replace the HUD-box XRay with Vape's approach: hide every block that is not
an enabled ore inside the client's chunk mesher, so ores are drawn as real
block geometry through the void. The meshes are cached, so the per-frame cost
stops growing with the number of ores. That is the fix for ~8 fps while
standing on the ground with many ores in range.

## Goals

- Ore blocks are visible through walls, with no per-frame cost that scales
  with the ore count.
- Normal mode draws the ore blocks the server sent (unchanged behaviour).
- Seed mode draws the ores re-generated from the world seed even where the
  server sent fake stone (Paper anti-xray), and still drops positions the
  client shows as air or liquid (dug out).
- Terrain, fluids and block entities are hidden while XRay is on.
- Fullbright while on; the player's gamma is restored on disable.
- One shared source for 1.21.11, 26.1.2, 26.2 and 26.3: one mixin, no
  per-version `compat` code.
- The existing seed-mode game tests keep passing; new checks cover the
  decision function and the gamma save/restore.

## Non-goals

- Translucent ores (Vape's default 60/255). That needs per-version mesher
  vertex hooks and is a follow-up.
- ESP boxes, tracers, `Range`, `Max shown`, style/fill settings.
- Hiding entities; changing collision, lighting, or anything the server sent.
- Sodium/Iris support. The development phone runs vanilla rendering.

## Constraints (verified from the four jars)

- `SectionCompiler.compile` reads `RenderSectionRegion.getBlockState` and
  `getBlockEntity`. `VisGraph.setOpaque` is fed the same state, so returning
  air for non-ores also removes section occlusion; without that, buried ore
  sections stay culled and "through walls" would not work.
- `RenderSectionRegion.getBlockState(BlockPos)` has the same signature in all
  four versions. Fluids are rendered from `BlockState.getFluidState()` and
  block entities are reached only when `state.hasBlockEntity()`, so returning
  air for non-ores hides both without extra hooks.
- Meshing runs on worker threads. The ore cache must be concurrent.
- `ClientLevel.setSectionDirtyWithNeighbors(int,int,int)` and
  `setSectionRangeDirty(int,int,int,int,int,int)` are public in all four
  versions and take section coordinates, so no `compat` split is needed.
- `Options.gamma()` is `OptionInstance<Double>` in all four, but
  `OptionInstance.set` runs the slider's validator (0 to 1) and keeps the
  old value for 10, so fullbright writes the field through an accessor.

## Approaches considered

| | How | Verdict |
|---|---|---|
| A | One mixin on `RenderSectionRegion.getBlockState`; ores come from the real state (normal) or the seed simulation (seed); fullbright via gamma; chunk repaint through `ClientLevel` dirty calls | Chosen. One hook, constant per-frame cost. |
| B | A plus translucent ore vertices | Deferred. Two extra hooks per version family. |
| C | Keep HUD boxes, make each cheaper | Rejected: still O(ores) per frame. |

## Decisions

- Normal mode's mesher hook, gamma handling, repaint and README text come
  from the supplied `dist/xray-world` patch (commit authored by difnaila).
  Seed mode is extended here.
- `XRay.override(BlockState real, BlockPos pos)` returns the state the mesher
  should use, or `null` for "use the real one". A `volatile` static `active`
  field gates it, set on enable and cleared on disable.
- Normal mode: enabled ore → real state; everything else → air.
- Seed mode: a per-chunk `pos → OreKind` map is built whenever a simulated or
  vein result lands; positions outside it become air, positions inside it
  become that ore's display state, unless the real block is air or liquid.
  The maps are published as an immutable snapshot so mesher threads can read
  them while the client thread keeps filling the source maps.
- Seed mode falls back to the untouched world until the simulation is loaded
  (missing seed, unsupported dimension, or still loading).
- When a chunk's result lands, its sections are marked dirty so the mesh
  repaints. Enabling the module, toggling an ore or switching modes repaints
  the loaded sections once through `ClientLevel.setSectionRangeDirty`.
- Gamma 10 on enable, restored on disable.
- `Range`/`Max shown` are deleted; the scan radius becomes the render
  distance.

## Left to the builder

- Whether the per-chunk map is a `Long2ByteMap` and how the display state is
  picked for deepslate/nether variants.
- Exact mixin injection style (`@Inject` at RETURN, cancellable).
