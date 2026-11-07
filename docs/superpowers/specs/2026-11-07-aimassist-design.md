# AimAssist — design

## Intent

Port the feel of Vape's **AimAssist** "Simple" mode to Baseline: a light,
opt-in magnetic pull that only runs while the attack button is held, aims
horizontally by default, and moves the camera through real mouse input.
Rewrite the behavior; do not copy Vape's code.

This adds aim automation to a client whose README currently says aiming
stays fully manual. AimAssist is opt-in and off by default; TBot's own aim
stays manual, and the README gets one paragraph explaining the difference.

## Goals

- The camera turns through vanilla's own mouse path, so sensitivity,
  smoothing and per-frame feel are exactly vanilla's.
- Defaults match Vape: horizontal speed 5/10, vertical off, require mouse
  down on, max angle 90° off crosshair, distance 5.
- Target selection reuses `TargetFilter` and never aims at a filtered entity.
- A dead zone and velocity smoothing mean the crosshair settles instead of
  snapping or oscillating.
- Works on 1.21.11, 26.1.2, 26.2 and 26.3 without per-version source forks.
- Game tests prove pull, dead zone, filters and vertical gating.
- CI proves the result passes Paper 26.3 + GrimAC 2.3.74. No server is run
  on this development machine.

## Non-goals

- Vape's "Adaptive" mode, its target-priority modes, item whitelists,
  block-break checks, strafe boost or closest-point-on-hitbox aiming.
- Silent rotations, packet rewriting, or any managed-rotation layer.
- Clicking, TBot changes, or "aim while swimming/mining" special cases.
- Making AimAssist work while a screen is open or the window is unfocused.

## Constraints

- `MouseHandler.handleAccumulatedMovement()` and `accumulatedDX`/`DY` exist
  with the same names in 1.21.11 and all 26.x versions (verified from the
  mappings/jars). `turnPlayer` reads those fields, multiplies by the
  sensitivity scale and calls `LocalPlayer.turn`.
- `handleAccumulatedMovement` also routes mouse movement to an open screen,
  so our delta must never be added while a screen is open or the window is
  inactive, or it will move the cursor / apply later as a jump.
- No new dependency. The module uses `TargetFilter`, `Slider`, `Toggle`,
  `Events` and one mixin.

## Approaches considered

| | How | Verdict |
|---|---|---|
| **A. Mouse-delta mixin** | Add to `accumulatedDX/DY` at the head of `handleAccumulatedMovement`. Module contributes raw mouse steps. | **Chosen.** Same path as a real mouse, sensitivity-correct, smooth at frame rate, smallest module code. |
| B. Set yaw/pitch per tick | `setYRot`/`setXRot` from a tick event. | Rejected: ignores sensitivity and vanilla smoothing, 20 Hz steps, easiest to look robotic. |
| C. Inject at `LocalPlayer.turn` | Add at the entity-turn call. | Rejected: still needs a trigger and duplicates the sensitivity math. |

## Module

`src/main/java/com/baseline/client/modules/AimAssist.java`,
`Category.COMBAT`, registered in `Modules.java`.

Settings:

| Setting | Default | Range |
|---|---|---|
| Horizontal speed | 5 | 1–10 |
| Aim vertically | off | — |
| Vertical speed (visible when vertical is on) | 5 | 1–10 |
| Require mouse down | on | — |
| Max angle | 90° | 5–180° |
| Distance | 5 | 1–8 |
| `TargetFilter` settings | existing defaults | — |

Per frame, while enabled:

1. Bail out unless there is a player and level, no screen is open, the
   window is active and the mouse is grabbed. If "Require mouse down" is on,
   require the vanilla attack binding to be down.
2. Pick the valid target with the smallest absolute yaw difference among
   entities passing `TargetFilter`, inside `Distance`, inside `Max angle`,
   alive, and not the player. Keep the current target while it remains valid
   so the crosshair does not jitter between two equally close targets.
3. Predict the aim point by the target's velocity over roughly 1.5 ticks;
   aim at the centre of the target's bounding box, not its feet.
4. Compute yaw error. Outside a 4° dead zone, add acceleration toward the
   target proportional to `Horizontal speed` and the error, with a small
   random component. Inside the dead zone, apply no new acceleration and
   damp the existing velocity.
5. Convert the resulting angular velocity to raw mouse steps (Vape's
   accumulator quantized to whole steps, leftover carried to the next
   frame), and clamp the per-frame contribution so a target change cannot
   produce a snap.
6. If "Aim vertically" is on, do the same for pitch with `Vertical speed`.
   Positive `accumulatedDY` looks down. Vertical off means pitch is never
   touched.

State (target, velocity, accumulators) resets on disable, world change,
screen open and target loss. Nothing is restored on disable because the
player's rotation was never written directly.

The implementation keeps Vape's behavior shape but uses Baseline's own
structure: one module, a per-frame `Events.MouseTurn`, and velocity math
written from the angle error rather than Vape's force/buffer pipeline.

## Hook

New `MouseHandlerMixin` in `src/main/java/com/baseline/client/mixin/`,
listed in `baseline.mixins.json`.

```java
@Inject(method = "handleAccumulatedMovement", at = @At("HEAD"))
private void baseline$aimAssist(CallbackInfo ci)
{
    MouseHandler self = (MouseHandler)(Object)this;
    Events.MouseTurn turn = Baseline.events().post(new Events.MouseTurn());
    self.accumulatedDX += turn.dx();
    self.accumulatedDY += turn.dy();
}
```

The fields are `@Shadow`ed. Posting at the head of
`handleAccumulatedMovement` is deliberate: vanilla only calls `turnPlayer`
when an accumulated delta is non-zero, so adding the delta inside
`turnPlayer` would do nothing on frames where the user's mouse is still.

`Events.MouseTurn` is a small mutable event with `add(dx, dy)`, `dx()`,
`dy()`, so the module owns all policy and the mixin stays a two-line pipe.

## Tests

Add `testAimAssist()` to `BaselineClientTest`, run with `BASELINE_ONLY=aim`
and included in the `combat` group so the remote CI job runs it.

Checks, all against the integrated test server:

1. **Pull:** place a target ~35° off crosshair, enable with require-mouse-
   down off and max angle 90, wait ~15 ticks; the yaw difference shrinks by
   a meaningful amount and the final angle is finite.
2. **Dead zone:** once inside ~4°, the yaw stops changing noticeably.
3. **Max angle:** a target ~120° behind produces no rotation.
4. **Require mouse down:** with the setting on and the attack binding up,
   no rotation; with it held, rotation happens.
5. **TargetFilter:** hostiles off means a zombie causes no rotation.
6. **Vertical:** off leaves pitch unchanged; on moves pitch toward a target
   above/below.

The tests read `player.getYRot()` / `getXRot()` from the client after real
frames, so they exercise the mixin, not just the module.

## CI: Paper + GrimAC

New job in `.github/workflows/ci.yml` (26.3 only, because Grim reports its
own version support and 26.3 is what the existing Paper notes target).

1. Install JDK 21 + 25, Gradle cache, xvfb, Mesa GL, Mesa Vulkan and
   `libvulkan1`.
2. Download pinned artifacts:
   - Paper 26.3 build 244:
     `https://fill-data.papermc.io/v1/objects/9601f9a26a2a52a0f2c807cf1abf691f96ee4fb287878313b601cebc2c51eabf/paper-26.3-244.jar`
   - GrimAC 2.3.74, the latest stable release and the one that declares
     26.3 support (GPL-3.0-or-later, source at
     `https://github.com/GrimAnticheat/Grim`):
     `https://cdn.modrinth.com/data/LJNGWSvH/versions/baDrVvfo/grimac-bukkit-2.3.74.jar`
     (Modrinth also has 2.3.75 dev builds; the README used one. Pin the
     stable release so CI does not change under us.)
3. Create a server directory with `eula=true`, `online-mode=false`,
   `enable-rcon=true`, RCON password, flat world, spawn protection off.
   Grim's default `alerts.print-to-console` is already `true`.
4. Start Paper in the background, wait for `Done (` in the log.
5. Run the existing remote test path:
   `BASELINE_SERVER=127.0.0.1:25565 BASELINE_RCON_PASSWORD=... BASELINE_ONLY=combat VERSIONS=26.3 JOBS=1 ./scripts/test-all.sh`.
6. Fail if the baseline results contain a fail, or if the Paper log contains
   a Grim alert (a line with `failed` and a `(x` violation count from the
   `alerts-format` message).
7. Always upload `build/test-all.log`, the baseline results file, the Paper
   `logs/latest.log`, and the screenshots; stop the server.

## Risks / open items for the builder

- The exact `MouseHandler` field names are stable, but verify the 1.21.11
  mixin applies after remapping; if not, add a per-version accessor rather
  than forking the module.
- `handleAccumulatedMovement` runs before the window-active check, so the
  module's gate is required, not optional.
- Grim has no strong aim check today; this job is mainly a regression guard
  that real mouse-delta aiming does not break its movement/packet checks.
- The remote `combat` group is slower than a dedicated `aim` group. If CI
  time becomes a problem, run `BASELINE_ONLY=aim` in the Grim job instead of
  `combat`; the AimAssist checks are self-contained.
