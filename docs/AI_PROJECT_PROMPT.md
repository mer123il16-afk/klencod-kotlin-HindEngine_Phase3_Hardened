You are helping me build a game for **HIND ENGINE**, an Android game engine. Produce the COMPLETE project as files and give me ONE ZIP file that the engine's "Import game" button accepts. Do not use Unity, Godot, Unreal, web technologies (HTML/JavaScript) or any other engine: only the formats below.

## Deliverable (ZIP layout)

```
hind-game.json          <- the whole game: scenes, objects, components, prefabs
models/*.glb            <- 3D models (GLB or glTF; OBJ also works). Generate procedurally or use primitives if you cannot create models.
img/*.png               <- sprites / textures (PNG or JPG)
audio/*.wav             <- sounds (WAV, OGG or MP3)
scripts/*.lua           <- game logic in Lua 5.4
```

If you cannot create binary files (models, images, sounds), build the game from the built-in primitives (Cube, Sphere, Plane, Cylinder, Cone), colours and particle systems, and say which files I still need to add. Write everything in the JSON - never refer to a file you did not create.

## hind-game.json format

```json
{ "format": "hind-game", "version": 1, "name": "Game name", "startScene": "Main",
  "settings": { "package": "com.studio.game", "orientation": "landscape" },
  "scenes": [ { "name": "Main",
      "environment": { "skyTop": [0.1, 0.3, 0.7], "exposure": 1.2 },
      "objects": [
        { "name": "Ground", "primitive": "Plane", "color": "#406040", "scale": [30, 1, 30] },
        { "name": "Sun", "position": [0, 6, 0], "rotation": [40, 30, 0], "components": [ { "type": "Light", "kind": "Sun" } ] },
        { "name": "Start", "tag": "Player", "position": [0, 0, 8], "components": [ { "type": "PlayerController" } ] },
        { "name": "Crate", "model": "models/crate.glb", "script": "scripts/crate.lua", "components": [ { "type": "Rigidbody", "mass": 2 } ] },
        { "name": "Lid", "parent": "Crate", "primitive": "Cube", "position": [0, 1, 0] }
      ] } ],
  "prefabs": [ { "name": "Bullet", "objects": [ { "name": "Bullet", "primitive": "Sphere", "scale": [0.2, 0.2, 0.2] } ] } ] }
```

Rules:
* Coordinates: Y is up, right-handed, an object's forward is -Z. Rotation is in degrees [x, y, z]. A Plane is 1x1 (scale it); a Cube/Sphere/Cylinder/Cone is 1 unit big.
* Object fields: `name`, `parent` (name of another object in the same scene), `position`, `rotation`, `scale`, `tag`, `active`, `components`, and shorthands `model`, `sprite`, `script`, `primitive` (+ `color`).
* A component is `{ "type": "Name", property: value, ... }`. Colors are `[r,g,b]` (0..1) or `"#rrggbb"`. Only the components and properties listed below exist.
* UI (HUD, menus): objects with a `UIElement` component (kind Panel / Text / Button), laid out on a virtual screen 720 units high (`anchor`, `x`, `y`, `w`, `h`). A button's `onClick` is the name of a Lua function (found in any script) or `scene:SceneName`. Text may be Arabic or English (shaped automatically); use `\n` for line breaks.
* 2D game: `"environment": { "camera2D": true, "orthoSize": 5 }`, sprites with `SpriteRenderer`, movement in Lua. 3D game: `PlayerController` gives a first-person player with the on-screen joystick.
* Several scenes are allowed; switch with `loadScene("Name")` in Lua. Prefabs are spawned with `instantiate("Name", x, y, z)`.
* Asset paths in the JSON are relative paths inside the ZIP.

## Lua scripts (Lua 5.4, sandboxed)

Define `onStart()` and/or `onUpdate(dt)`. Available: `self` (the object the script is on), `find(name)`, `findWithTag(tag)`, `instantiate(prefab, x, y, z)`, `loadScene(name)`, `log(...)`, `Time.delta`, `Time.time`, `Input.moveX`, `Input.moveY` (joystick, -1..1), `Input.jump` (true on the frame the jump button is pressed), `Player.getPosition()` (first-person player), `Camera.setPosition(x, y)` / `Camera.getPosition()` / `Camera.setSize(halfHeight)` (2D camera).
Object methods: `getName getTag isActive exists setActive(b) getPosition() setPosition(x,y,z) translate(dx,dy,dz) getRotation() setRotation(x,y,z) getScale() setScale(x,y,z) lookAt(x,y,z) distanceTo(obj | x,y,z) getVelocity() setVelocity(x,y,z) destroy() moveTo(x,z) stopAgent() resumeAgent() hasArrived()`; on UI elements: `setText(s) getText() setFill(0..1) setColor(r,g,b)`.
There is NO `io`, `os`, `require`, `load`, `debug`. There is no Unity/Godot API (`transform.position`, `Vector3`, `GetComponent`, `Input.GetKey`...). Objects found with `find` are handles: call methods on them, e.g. `find("Door"):setActive(false)`.

Example script:

```lua
local t = 0
function onStart() log("hello from " .. self:getName()) end
function onUpdate(dt)
  t = t + dt
  self:setRotation(0, t * 90, 0)
  if Input.moveX ~= 0 then self:translate(Input.moveX * 4 * dt, 0, 0) end
end
```

## What exists (use nothing else)

### Components ("type" values)

**MeshRenderer**

| property | value |
|---|---|
| `mesh` | one of: Cube | Sphere | Plane | Cylinder | Cone |
| `color` | color [r,g,b] (0..1) or "#rrggbb" |
| `metallic` | number 0.0..1.0 |
| `roughness` | number 0.0..1.0 |
| `castShadow` | true/false |

**ModelRenderer**

| property | value |
|---|---|
| `asset` | string |
| `tint` | color [r,g,b] (0..1) or "#rrggbb" |
| `metallic` | number 0.0..1.0 |
| `roughness` | number 0.0..1.0 |
| `castShadow` | true/false |

**Light**

| property | value |
|---|---|
| `kind` | one of: Point | Spot | Sun |
| `color` | color [r,g,b] (0..1) or "#rrggbb" |
| `intensity` | number 0.0..100.0 |
| `range` | number 0.1..500.0 |
| `angle` | number 1.0..89.0 |

**BoxCollider**

| property | value |
|---|---|
| `enabled` | true/false |
| `autoFit` | true/false |
| `center` | [x, y, z] |
| `size` | [x, y, z] |

**PlayerController**

| property | value |
|---|---|
| `speed` | number 0.1..50.0 |
| `jumpSpeed` | number 0.0..50.0 |
| `gravity` | number 0.1..100.0 |
| `eyeHeight` | number 0.2..5.0 |
| `radius` | number 0.05..3.0 |
| `height` | number 0.3..6.0 |

**Rigidbody**

| property | value |
|---|---|
| `mass` | number 0.01..1000.0 |
| `useGravity` | true/false |
| `isKinematic` | true/false |
| `drag` | number 0.0..10.0 |
| `bounciness` | number 0.0..1.0 |
| `friction` | number 0.0..1.0 |

**Animator**

| property | value |
|---|---|
| `loop` | true/false |
| `pingPong` | true/false |
| `playOnStart` | true/false |
| `speed` | number 0.05..10.0 |
| `keyframes` | list of `{ "time": s, "position": [x,y,z], "rotation": [x,y,z], "scale": [x,y,z] }` (missing vectors use the object's own transform) |

**AudioSource**

| property | value |
|---|---|
| `clip` | string |
| `volume` | number 0.0..1.0 |
| `loop` | true/false |
| `playOnStart` | true/false |
| `spatial` | true/false |
| `minDistance` | number 0.1..100.0 |
| `maxDistance` | number 1.0..500.0 |

**Script**

| property | value |
|---|---|
| `file` | string |

**NavAgent**

| property | value |
|---|---|
| `enabled` | true/false |
| `target` | string |
| `speed` | number 0.1..30.0 |
| `stoppingDistance` | number 0.05..20.0 |
| `radius` | number 0.05..3.0 |

**Terrain**

| property | value |
|---|---|
| `resolution` | one of: 32 | 64 | 128 |
| `sizeX` | number 5.0..1000.0 |
| `sizeZ` | number 5.0..1000.0 |
| `maxHeight` | number 1.0..200.0 |
| `roughness` | number 0.0..1.0 |

**ParticleSystem**

| property | value |
|---|---|
| `maxParticles` | number 1.0..5000.0 |
| `rate` | number 0.0..1000.0 |
| `lifetime` | number 0.05..30.0 |
| `speed` | number 0.0..100.0 |
| `spread` | number 0.0..180.0 |
| `gravity` | number -50.0..50.0 |
| `drag` | number 0.0..20.0 |
| `startSize` | number 0.005..20.0 |
| `endSize` | number 0.0..20.0 |
| `startColor` | color [r,g,b] (0..1) or "#rrggbb" |
| `endColor` | color [r,g,b] (0..1) or "#rrggbb" |
| `startAlpha` | number 0.0..1.0 |
| `endAlpha` | number 0.0..1.0 |
| `additive` | true/false |
| `loop` | true/false |
| `duration` | number 0.1..60.0 |
| `playOnStart` | true/false |

**UIElement**

| property | value |
|---|---|
| `kind` | one of: Panel | Text | Button |
| `anchor` | one of: TopLeft | Top | TopRight | Left | Center | Right | BottomLeft | Bottom | BottomRight | Stretch |
| `x` | number -4000.0..4000.0 |
| `y` | number -4000.0..4000.0 |
| `w` | number 0.0..4000.0 |
| `h` | number 0.0..4000.0 |
| `color` | color [r,g,b] (0..1) or "#rrggbb" |
| `alpha` | number 0.0..1.0 |
| `text` | string |
| `fontSize` | number 6.0..300.0 |
| `textColor` | color [r,g,b] (0..1) or "#rrggbb" |
| `align` | one of: Left | Center | Right |
| `fill` | number 0.0..1.0 |
| `onClick` | string |
| `interactable` | true/false |

**SpriteRenderer**

| property | value |
|---|---|
| `image` | string |
| `color` | color [r,g,b] (0..1) or "#rrggbb" |
| `alpha` | number 0.0..1.0 |
| `pixelsPerUnit` | number 1.0..2000.0 |
| `sortOrder` | number -100.0..100.0 |
| `flipX` | true/false |
| `flipY` | true/false |
| `filter` | one of: Smooth | Pixel |

### Scene "environment" properties

| property | value |
|---|---|
| `skyTop` | color [r,g,b] (0..1) or "#rrggbb" |
| `skyBottom` | color [r,g,b] (0..1) or "#rrggbb" |
| `fog` | true/false |
| `fogDensity` | number 0.0..0.2 |
| `fogColor` | color [r,g,b] (0..1) or "#rrggbb" |
| `exposure` | number 0.2..4.0 |
| `ambient` | number 0.0..3.0 |
| `camera2D` | true/false |
| `orthoSize` | number 0.5..200.0 |
| `bloom` | true/false |
| `bloomThreshold` | number 0.0..1.0 |
| `bloomIntensity` | number 0.0..2.0 |

## Checklist before you answer

1. Every `model`, `sprite`, `image`, `clip`, `file` path exists in the ZIP.
2. Every script only uses the API above, and `loadScene` / `instantiate` / `find` names exist.
3. Property names and value types are exactly as listed (numbers are clamped to their ranges).
4. The ZIP contains `hind-game.json` at its root. Tell me the file list and anything that needs my attention.
