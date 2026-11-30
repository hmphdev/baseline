# Baseline

Fabric client for Minecraft **1.21.11, 26.1.x, 26.2 and 26.3**. Every
version is built from one codebase, and each version gets its own jar.

Modules: **TBot** (trigger bot), **AttributeSwap** (same-tick item swap),
**JumpReset** (jump on the knockback tick), **WebAura** (cobweb where your
crosshair already points), **AntiWeb** (breaks webs put on you),
**Drain** (1.21.11: steals the water a webbed target places to escape)
and ESP
(**PlayerESP**, **MobESP**, **ItemESP**, **ChestESP**), **XRay** (ores
through walls, optionally worked out from the world seed),
**EnchantCracker** (shows every enchantment each table button gives),
**Nametags**
(hides name tags: only yours, or everyone's), plus a click GUI and a HUD.

All random timing (TBot's click intervals, jitter after a full charge and
reaction delay; AttributeSwap's swap-back and shield retry delays) is drawn
from a bell curve cut to its range, not a flat spread: most values sit near
a typical delay and the edges are rare, the way human timing looks.

WebAura never rotates you. It only clicks the exact block and face under your
crosshair, from the hotbar (no inventory clicks), never in a tick with an
attack, and never switches back in the same tick as the click. Anti-cheats
re-cast every placement after your next movement packet; "Movement-safe" does
the same cast first, from where you will be, and skips clicks that would miss
or be out of reach.

Webs are timed for when they land, not when you click: other players are
drawn 3 ticks behind the server (measured), the click needs your ping to
arrive, and the server places it a tick later. WebAura only fires when the
target's path, walked with block collision, puts it in the cell at that
moment, so it never webs the spot someone just left.

Head webbing works the same way: hit someone towards a wall, then look at
the wall beside their head (never through them, the click is still your
real crosshair). For a target you just hit, WebAura follows the knockback
with block collision to where they get pinned, so the web goes into that
cell while they are still flying into it.

AntiWeb breaks a web you are stuck in when your crosshair is on it. With
your eyes inside a web (a head web) the crosshair is always on it, so no
aiming is needed. It only holds the real attack key, so the mining is
vanilla's own (speed, delay, swing, and 26.3's punch packet), after
switching to the fastest hotbar tool. Webs you placed yourself, by hand or
with WebAura, are never broken, so a web bubble stays up.

Drain (1.21.11) is the web-fight water counter: the moment a trapped
target places water to escape, it is scooped with an empty bucket (the
water ends up in yours) or replaced with a cobweb. It never rotates: a
fluid-only ray finds the source the way a bucket sees it, while the
clicks stay on the real crosshair block — vanilla's own use cascade, not
synthesized packets. The first click waits a human reaction time drawn
from a bell curve after the water appears, and only water whose flow
would reach a web that holds a target is touched, so your own web trap
stays up.

JumpReset never moves the player itself. It taps the real jump key in the
normal input step on the tick the knockback arrives, so vanilla does the jump
(ground check, jump delay, sprint push) exactly like a player pressing space
at that moment. It only jumps when that helps: sprinting and pushed backwards.

ESP draws on the HUD: each target's world box is projected to a 2D frame
(with optional fill, health bar, label and tracer), using the same camera
matrices the world was drawn with. Entity ESPs can also use the game's own
glow outline, visible through walls. ChestESP rescans loaded chunks twice a
second instead of every frame.

XRay shows ores through walls. Normally it redraws the world with only the
ore blocks the server sent (the chunk mesher is told everything else is air,
so the ores are real cached geometry and the cost does not grow with their
number) and turns on fullbright; the player's gamma is put back on disable.
On Paper with anti-xray the ore blocks the server sent are mostly hidden or
fake. With
**World seed** on it ignores them and draws the ores re-generated for
each chunk from the seed instead, the same way (typed in, or your own
singleplayer world's):
- Ore features use vanilla's own worldgen data and placement code, in
  vanilla's order with the same random seeds; the vein shapes are re-done
  without touching the world. Blocks are read from your copy of the
  terrain, with every ore (real or fake) read as the stone it replaced.
- The big copper and iron veins come from vanilla's terrain pass itself,
  run on a scratch chunk on a background thread.
- Ores that have been dug out (air or liquid now) are left out.
- Measured against a generated world: diamonds, gold, redstone, lapis, iron
  and copper 99-100% exact, coal about 97% found; almost nothing is ever
  shown where there is no ore (coal <1%, diamonds 0). Misses come from
  neighbouring chunks whose decoration order the seed doesn't decide.
  Against Paper with anti-xray in fake-ore mode: the server sent ~57,000
  "diamond ore" blocks (none of 40 sampled real); every one of 60 sampled
  seed-mode diamonds and 60 iron were real.
- Overworld and Nether, vanilla generation only (no custom datapacks).
- Cost: about 1 ms per chunk, once per chunk, at most ~2 ms per tick
  (nearest chunks first), veins off the main thread; only the nearest
  "Max shown" ores are drawn.

EnchantCracker shows, next to the enchanting table, everything each button
will put on the item (the table itself only hints one enchantment). The
offers come from the player's 32-bit enchantment seed; the server already
sends the client its low 16 bits (a menu data slot, sent as a short), the
three costs and the three hints. The other 16 bits are found by replaying
all 65,536 options through vanilla's own cost and enchantment selection
code, with the bookshelves counted around the table. If several seeds still
fit, putting another item in narrows them down (the seed only changes when
you enchant). Nothing is sent; the table is used normally.

Paper shares one random generator between all entities, so the seed after
an enchant can't be predicted (no "drop items until the roll is good"). The
current seed isn't protected by that, so this works on Paper too: tested on
Paper 26.3, 8 of 8 rounds (sword, pickaxe, book, bow, chestplate, axe,
fishing rod, helmet; 4-15 bookshelves) gave exactly the predicted
enchantments, and every cracked seed equalled the player's real `XpSeed`
read over RCON. Only a server plugin that rerolls the seed on every offer
(Paper's `PrepareItemEnchantEvent` API) would stop it.

Nametags hides name tags on your screen only (nothing is sent; others still
see your name). "Everyone" hides every player's, plus named mobs' with
"Named mobs" on. "Only you" hides your own, which vanilla already never draws
in first or third person; it only shows up when the camera is on another
entity (spectating) or a mod draws it.

The HUD (module list and watermark) has a **Scale** (50-200% of the game's
GUI scale) and a **Position** (any screen corner). **Auto fit** shrinks the
list when it would run off the screen, so it fits even at a big GUI scale
on a small display, and **Crisp text** rounds the size to whole screen
pixels so the font stays sharp. In the top-right corner the list starts
below vanilla's effect icons. The watermark can show FPS and ping.

### Paper servers

Stock Paper (`unsupported-settings.update-equipment-on-player-actions: true`
in `paper-global.yml`) applies your held item the moment you change slot,
and resets your attack charge when the item type changes. There, an
attack-tick swap to a different item type lands at almost no charge.
Turn on AttributeSwap's **Paper mode** on such servers: attack-tick swaps
then only happen between items of the same type (e.g. two diamond swords
with different enchants, which keeps the full charge), while aim swaps,
mace and spear dives and the shield axe still happen. Servers that turn
that Paper setting off behave like vanilla, so leave Paper mode off there.

## Using it

| | |
|---|---|
| Open the GUI | `Right Shift` (click the "GUI key" label bottom-right to change it) |
| Toggle a module | left-click it |
| Show settings | right-click it |
| Bind a key | expand the module, click **Bind**, press a key (Esc/Backspace clears) |
| Sliders | click or drag; options cycle with left/right click |
| Help | hover anything for a moment to see what it does |

The config is saved to `.minecraft/config/baseline.json`. Keys are stored by
name, so one config works on every supported version.

## Building

Requires JDK 25 (Gradle and 26.x) and JDK 21 (1.21.11). Gradle picks both up
automatically.

```bash
./gradlew build                      # all versions → build/libs/
./gradlew :26.3:build                # one version
./gradlew :1.21.11:runClient         # play-test a version
```

### In-game tests

`src/gametest` boots the real client with an integrated server and checks
the modules end to end. Run every version at once with:

```bash
./scripts/test-all.sh
```

It starts one game per version side by side (about 5 minutes for all four,
against about 12.5 one after another) and prints each version's results.
The tests wait in game ticks, so a single version is as fast as it gets;
side by side, the games share the CPU, which is why the script caps the
test framerate at 5 (`BASELINE_FPS`) and each game's heap at 1536 MB
(`-PtestHeap=`). `JOBS=2` runs two at a time on machines with less than
~12 GB free; `VERSIONS="26.3"` and `BASELINE_ONLY=xray|enchant|web|...`
narrow it down.

- TBot alone, and jump-crit timing.
- AttributeSwap: Simple swap (sword damage, stick takes the wear), Smart
  enchant pick (Sharpness), mace dive smash, shield hold, shield breaker
  (axe in, knock-out seen, sword resumes) and stun slam (axe, then mace).
- While aiming: holds the stronger weapon, axe for shields, and dives
  (mace and spear→mace) still swap on the hit tick.
- Spear swap-out (1.21.11 only): holding the spear, a golem past every
  normal weapon's reach (4.3 > 3.05) is still hit with the swapped-in
  sword's Sharpness V, and the sword takes the wear while the spear does
  not. Both trigger modes.
- JumpReset: a zombie hits the player with real knockback; checks the jump
  lands on that tick, reduces pushback, never jumps when not sprinting and
  never leaves the jump key stuck.
- WebAura: webs a target's cell under the crosshair and the server-side
  post-move re-cast agrees; skips a max-reach click; skips a click that a
  sideways push would break (and shows that same click failing the re-cast
  when Movement-safe is off); head web: a husk hit into a wall, the player
  aims at the wall beside its head, and the web lands in the cell it gets
  pinned in before it lands (nothing is placed without the hit); arrival
  time: no web behind a target walking out of the cell, a web that lands on
  one walking in; a target raised half a block counts two layers up.
- AntiWeb: an opponent's head web is broken with the sword and the slot
  switches back; your own head web (a real right-click) is left alone, and
  is broken once "Skip own webs" is off; a web an opponent puts back where
  yours just broke is treated as theirs.
- Paper mode: no swap to another item type in the attack tick, but a
  same-type Sharpness swap still lands the boosted hit.
- ESP: a point straight ahead projects onto the crosshair (and one to the
  right lands right of it); a box straddling the camera (melee range) is
  clipped, not dropped; ChestESP finds a chest, a double chest (one
  box) and an ender chest; MobESP's glow outlines a hostile in red and
  stops when disabled.
- HUD: in every corner, at 100% and 200%, the list stays on screen (Auto
  fit shrinks 200% to fit) and starts below vanilla's effect icons.
- Nametags: with the camera on another entity, off shows your tag and a
  named mob's, "Only you" hides just yours, "Everyone" hides players' and,
  with "Named mobs", the mob's too.
- XRay (own world, fixed seed): normal mode finds exactly the chunk's ore
  blocks; seed mode's ores are compared block by block with the server's
  real world over ~45 chunks, per ore, and a mined ore disappears. With
  `BASELINE_ONLY=xray` against a Paper server (anti-xray on), seed-mode
  diamonds and iron are checked on the server over RCON.
- EnchantCracker: 8 rounds on a real table (right click, shift-click the
  item and lapis in, press a button): the cracked seed must equal the
  player's real seed on the server and the item must end up with exactly
  the predicted enchantments. Also runs against a Paper server
  (`BASELINE_ONLY=enchant` with `BASELINE_SERVER`), seed checked over RCON.
- Gauss: TBot and AttributeSwap timings are bell curves (centred, inside
  their bounds), not flat.
- ClickGui: spamming the scroll wheel either way stops at the ends and
  scrolling back returns the panels to where they started.
- Screenshots of the GUI, HUD (each corner) and ESP.

Vanilla only lets axes disable *player* shields, so the shield tests
emulate the knock-out on the shield-holding husk (server stops its block
and plays the break sound). Everything on the client side is real.

AttributeSwap's Trigger defaults to **On hit**. "While aiming" swaps early,
so the next hit uses the swapped item's own attributes and the charge resets.

**Spear swap-out** is the "reach swap" tech: you hold the spear yourself, and
on the attack tick the mod swaps from it to the best other weapon. The
server range-checks the hit with the start-of-tick item — the spear (4.5
blocks on 1.21.11, vs 3.05 for other weapons) — while the hit lands with the
swapped weapon's enchantments and takes its durability wear. It works on the
hit tick in every Trigger mode (a pre-swap would drop the reach) and for any
attack, manual or TBot. The toggle sits under Spear reach (which does the
reverse: swap *to* a spear when the target is beyond normal reach); on
Paper servers it is skipped like other cross-type attack-tick swaps.

```bash
xvfb-run -a ./gradlew :1.21.11:runClientGameTest   # headless
```

26.3 renders through SDL. On a headless Linux box, install `mesa-vulkan-drivers`
and run with `VK_ICD_FILENAMES=/usr/share/vulkan/icd.d/lvp_icd.json`.

Screenshots land in `versions/<mc>/build/run/clientGameTest/screenshots/`.

#### Against a real server (e.g. Paper + GrimAC)

The same scenarios can run against a real server: commands go over RCON,
everything else is read from the client, and the anti-cheat's log is the
judge. Enable RCON and turn off the whitelist (`online-mode=false`), then:

```bash
BASELINE_SERVER=127.0.0.1:25565 BASELINE_RCON_PASSWORD=<password> \
  ./gradlew :26.3:runClientGameTest
```

`BASELINE_ONLY=combat`, `move` or `web` runs one group. Checks that need
server internals (raising a mob's shield, the server-side re-cast) are
skipped there. Against Paper 26.3 with GrimAC 2.3.75: no Grim flags; every
check passes except the plain cross-type swaps (Simple, Smart iron→diamond),
which Paper patches (see "Paper servers"); Paper mode passes.

### CI

`.github/workflows/ci.yml`, on every push and pull request:
- **Build jars**: all four versions; the jars are an artifact of the run.
- **In-game tests**: one runner per version (xvfb, software OpenGL and
  Vulkan); results, log and screenshots are kept as artifacts.
- **Release**: pushing a tag `v*` (e.g. `git tag v0.1.0 && git push origin
  v0.1.0`) publishes a GitHub release with the jars, once every version's
  tests passed.

## Layout

```
src/main/java/com/baseline/client/
  Baseline.java        entrypoint, wires services together
  Modules.java         ← the one list of registered modules
  module/              Module base class, categories, manager
  setting/             Toggle, Slider, Choice (auto-rendered + auto-saved)
  event/               EventBus + every event the hooks fire
  mixin/               the only places that touch vanilla code
  combat/              reusable combat services (see below)
  modules/             the features themselves
  gui/                 click GUI, HUD, theme
  config/              JSON persistence
  compat/Canvas.java   drawing interface implemented per version

versions/<mc>/                       per-version build settings + shims
versions/<mc>/src/.../compat/        Compat: screen, keys, HUD, swing
versions/shared-26/src/.../compat/   code shared by all 26.x versions
branding/                            logo sources (SVG) + renders (PNG)
```

### Combat services (reuse these in new modules)

| Class | What it gives you |
|---|---|
| `TargetFilter` | Ready-made "who to attack" settings (players, mobs, teams, bots) |
| `ShieldWatch` | Who's blocking, for how long, from which angle, and confirmed knock-outs (`Baseline.shields()`) |
| `Weapons` | Item kind (sword/axe/mace/spear/…), shield-breaker check, reach per item, enchant levels |
| `Reach` | Hitbox distance, next-tick reach, ping |
| `Descent` | Predicts landing tick and remaining fall (mace timing) |
| `HitValue` | What an item adds to a hit when swapped in |
| `AttackAssist` | Interface that lets attackers (TBot, future auras) and helpers (AttributeSwap) cooperate without knowing each other |

## Adding a module

1. Create `modules/MyModule.java`:

   ```java
   public final class MyModule extends Module
   {
       private final Slider speed = add(new Slider("Speed", "How fast.", 1, 0, 5, 0.1));
       private final Toggle fancy = add(new Toggle("Fancy", "Be fancy.", false));

       public MyModule()
       {
           super("MyModule", "One-line description.", Category.COMBAT);
       }

       @Override
       protected void onEnable()
       {
           // listeners added here are removed automatically on disable
           listen(Events.InputPhase.class, e -> tick());
       }

       private void tick() { /* ... */ }
   }
   ```

2. Add one line to `Modules.java`: `m.register(new MyModule());`

That's all. The GUI, keybinds and config pick it up automatically. Use
`visibleWhen(...)` on a setting to hide it unless another setting is on.

New categories go in `module/Category.java`, and the GUI makes a panel for
each one. If a module needs a game hook that no event covers yet, add a
record to `event/Events.java` and fire it from a mixin. Modules never
inject into vanilla code themselves.

## Adding a Minecraft version

1. `versions/<mc>/gradle.properties`, copied from the closest version. Set
   `minecraft_version`, `minecraft_range`, `fabric_api_version`,
   `java_version`, `obfuscated` and optionally `shared_src`.
2. `versions/<mc>/src/main/java/com/baseline/client/compat/Compat.java`,
   copied from the closest version.
3. `./gradlew :<mc>:build`. Compile errors point at whatever Mojang
   renamed. Fix them in `Compat` (or a new shim), not in shared code.
4. `./gradlew :<mc>:runClientGameTest`.

Known per-version differences already handled:

| Change | Versions |
|---|---|
| Rendering is `GuiGraphics` → `GuiGraphicsExtractor` ("extract" methods) | 26.1+ |
| `Minecraft.screen` → `Minecraft.gui.screen()` | 26.2+ |
| `options.hideGui` → `gui.hud.isHidden()` | 26.2+ |
| GLFW → SDL input, `KEYSYM` → `KEYBOARD` | 26.3 |
| Swing packet removed (server derives swing from the attack) | 26.3 |
| Unobfuscated game: no mappings, no remap step | 26.1+ |
