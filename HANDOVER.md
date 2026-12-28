# Handover: Minecraft 26.4 port with tilted hitboxes

Branch `port-26`. `main` is the original Fabric 1.21.1 mod and is untouched. Delete this file before merging.

**State: builds and runs on Fabric and NeoForge.** Hitboxes and the older features were tested in a real single-player game on each loader (see "Tests in the game").

## Build

- JDK **25** for both loaders. The Gradle wrapper is 9.9.4. `gradlew` isn't executable in git, so use `sh gradlew`.
- Fabric: `sh gradlew :fabric:build`, jar in `fabric/build/libs/`
- NeoForge: `sh gradlew :neoforge:build`, jar in `neoforge/build/libs/`
- Maths tests: `sh gradlew :fabric:test`
- Run the game: `sh gradlew :fabric:runClient`. NeoForge has no run config; the tests ran the built jar from a launcher.
- Versions are in `versions/26.4.1.properties`: Minecraft 26.4.1, Fabric Loader 0.20.1, Fabric API 0.170.1+26.4.1, NeoForge 26.4.1.7-beta. `-Pmc=X` picks another file in `versions/`.
- GitHub Actions only runs by hand now (`workflow_dispatch`).

Why 26.4.1: it's the newest release and Fabric API supports it. NeoForge for 26.4 and 26.3 is still beta; its newest non-beta lines are 26.2 and 26.1.2. Older 26.x versions aren't attempted, and at least block sounds (`getSounds` / `BlockSoundSet`) looked new, so expect some differences there.

Minecraft 26.x isn't obfuscated: Mojang names, no mappings, and no remapping plugin.

## Tests in the game

`autotest/` is a separate, test-only mod; its one jar loads on both loaders and must never be published. Build it with `sh gradlew :autotest:build`, put it in `mods/` beside the real jar (and Fabric API on Fabric), and start the game. It makes a flat world, plays by itself and logs `OGTEST PASS|FAIL`. `-Doffgridtest=hitbox`, `features` or `reach` runs one part of it.

It judges hitboxes against the matrix the block is drawn with and vanilla's own shape and ray code, not against this mod's maths.

Bugs it found, now fixed: clicking a door opened only one half (also on `main`); sneaking didn't stop at an edge whose side wall leans out below it.

## Layout

- `common/src/main/java`: the whole mod. Both loader projects compile it straight into their jar.
- `fabric/`, `neoforge/`: entry points and metadata only.
- `common/src/test/java`: collision maths tests.

## How the tilted collision works

Vanilla only collides upright boxes, so off-grid blocks are hidden from its entity collision (`canBeCollidedWith` is false) and handled by our own code.

- `OffGridBlockEntity` syncs a rotation and an origin. A point `p` in block space is in the world at `position + origin + rotation * p`, the same as the BlockDisplay. `getBoundingBox()` is just the upright box around that, for finding nearby entities. Shapes are cached until the block or rotation changes.
- `TiltedBox`: exact moving-box test against a rotated box (separating axes, 15 directions, over time), plus an exact ray test.
- `BlockShapes`: turns a block's own shape into boxes (stairs are several). Fence and wall collision is cut from 1.5 blocks to the visible height.
- `MoveSolver`: vanilla's order (up/down, then the longer horizontal axis, then stepping up), plus walking up and down slopes to 60 degrees at full speed, and sliding along angled walls. Has no Minecraft types in it.
- `TiltedCollisions`: connects it to the game. `EntityMixin` wraps `Entity.collide`; with no off-grid block near, vanilla runs untouched. This was chosen partly because Lithium replaces vanilla's entity collision internals.
- `ProjectileUtilMixin`: crosshair and projectiles hit the real faces.
- `PlayerMixin`: sneaking at edges, standing up under blocks, keeping container screens open.
- `ServerGamePacketListenerImplMixin`: stops the "flying" kick while standing on off-grid blocks.
- `OffGridBlockEntityRenderer`: draws the turned outline on the block you aim at.

Limits: players and mobs still have upright boxes themselves, so on a slope the uphill edge of the box touches first. Mobs don't path-find around off-grid blocks (they didn't before). Slopes over 60 degrees count as walls.

## Changed on purpose

- Off-grid blocks use the player's block reach (4.5 in survival) for aiming, using, placing against and breaking, instead of entity reach (3). The server allows 1 block extra, as it does for normal blocks. Other entities are unchanged. See `OffGridReach`.
- Beds place two halves, like doors. In 26.4 `BedBlock` has no block entity, so each half is drawn separately. Checked in game: both halves show.
- Anvils now get a hidden real block, because their screen needs one to stay open.
- Placing on an off-grid block pushes out along its real face. Placing on normal blocks is the same as before.
- Blocks saved by the 1.21.1 version get their tilt from the saved yaw and pitch. Untested.

## Left to do

1. A dedicated server hasn't been tried (needs the EULA accepted): rubber-banding, the flying kick, and two players at once.
2. Worlds saved by the 1.21.1 version haven't been loaded.
3. Nether portals put you on a new platform at the matching coordinates, not back at the portal you left, as on `main`.
4. Rewrite the Modrinth description: it still says collision is upright, 1.21.1 and Fabric only.
5. Publishing on Modrinth and merging into `main` both wait for the owner's yes.

## Features that must keep working

Free placement and rotation; crafting tables, anvils, chests, furnaces, hoppers, droppers (open, work, keep contents after a reload, drop items when broken); doors, beds (skip the night), cake, levers, buttons; redstone dust, repeaters, comparators, observers, lamps; pistons and sticky pistons at any angle, with slime and honey; minecarts on off-grid rails, straight and curved; nether portals (light, travel both ways, go out when the frame breaks); light from glowing blocks; sand and gravel not falling; one item dropped per block, including doors and beds.

## What to test for hitbox accuracy

Use a full block, slab, stairs, fence, carpet, door, bed, chest and cactus, each placed at several yaw and pitch angles.

- The outline sits exactly on the edges of the drawn block at every angle.
- Aim just inside and just outside a tilted corner: it's targeted only when the crosshair is on the block.
- Measure it: for many random rotations, compare the hit point with the surface worked out from the display's own transform. Aim for under 0.001 blocks.
- Walk into tilted walls: you stop at the face, with no invisible corners, and slide along it.
- Walk up and down slopes around 15, 30, 45 and 55 degrees without hopping. Around 70 degrees should stop you.
- Drop items and mobs, and shoot arrows, onto tilted faces.
- Sneak to the edge of a tilted block; crouch under one and try to stand.
- Rails, torches, flowers and redstone don't block movement.
- After a piston moves a tilted block, its hitbox still lines up.
- On a dedicated server: no rubber-banding, and no flying kick after standing still for 5 seconds.
- Speed: about 200 tilted blocks and 50 mobs in one area, compared with the same scene without them.
