# HIND Project formats (importer reference)

HIND ENGINE imports a game from **one ZIP file**. It analyses the archive, shows a preview (type, scenes, assets, needed systems, problems, what can't be converted) and only then imports it as a new project that you can open, run, edit and export.

## 1. What can be imported

| Input | How it is treated |
|---|---|
| **HIND Project Package** (`.hpp` / `.zip` with `hind.manifest.json`) | Native format. Manifest is validated (format version, minimum engine version, SHA-256 of every asset). |
| **HIND project folder** (`scenes/*.hscene`, `assets/*`) | Native layout without a manifest. |
| **`hind-game.json`** (+ assets) | A plain JSON description of a whole game - the format meant for AI assistants. See section 3. |
| **Unity** project (text-serialised `.unity` scenes + `.meta` files) | Converted: hierarchy, transforms (left- to right-handed), primitives, GLB/glTF/OBJ meshes by GUID, material colour/metallic/smoothness, lights, Rigidbody/Rigidbody2D, BoxCollider(2D) (other colliders -> fitted box), AudioSource, SpriteRenderer, orthographic camera. **Not converted:** C# scripts, Animator/Animation, UI/Canvas, particle systems, terrains, shaders, nested prefab instances, FBX. |
| **Godot 4** project (text `.tscn`) | Converted: node tree + transforms, primitive meshes, GLB instances, simple materials, lights, RigidBody3D/StaticBody3D with box/sphere shapes, 3D audio, Sprite2D, Camera2D. Label / Button / Panel / ColorRect controls -> UI elements. **Not converted:** GDScript (and button signals), shaders, animations, layout containers, TextureRect, TileMaps, particles, instanced sub-scenes, binary `.scn`. |
| **Unreal** project | Not convertible (`.uasset` / `.umap` are proprietary binary). Standard files found next to them (GLB, PNG, WAV...) are imported as loose assets. |
| **HTML5 / JavaScript** game | The code can't run in HIND ENGINE (no WebView by design). Its images / models / sounds are imported as loose assets. |
| **Loose files** (models, images, sounds, Lua) | A starting scene is assembled automatically (see 5). |

Nothing from another engine "just runs": it is converted, and everything that could not be converted is listed in the preview.

## 2. HIND Project Package (HPP)

A ZIP file:

```
hind.manifest.json
project.cfg                 (optional: key=value lines)
scenes/<Name>.hscene
assets/<files>              (models .glb, images, sounds, .lua scripts, .hprefab prefabs, data)
```

`hind.manifest.json`:

```json
{
  "format": "hind-project-package",
  "formatVersion": 1,
  "engine": { "name": "HIND ENGINE", "version": "0.3.5", "minVersion": "0.3.5", "scriptApi": 1 },
  "project": { "name": "My Game", "description": "", "author": "", "source": "hind" },
  "startScene": "Main",
  "scenes": [ { "name": "Main", "file": "scenes/Main.hscene", "objects": 12 } ],
  "assets":  [ { "path": "assets/ship.glb", "type": "model", "size": 1234, "sha256": "..." } ],
  "dependencies": { "components": ["MeshRenderer", "Script"], "features": ["scripting"], "scriptApi": 1 },
  "settings": { "orientation": "landscape", "package": "com.studio.game", "appName": "My Game", "versionName": "1.0", "versionCode": "1", "dimension": "3D" },
  "generator": "HIND ENGINE"
}
```

* `minVersion` is computed from the components the game uses; a newer package is refused by an older engine.
* Every asset hash is checked on import (a modified / corrupted file is reported).
* Asset names are flat (`assets/<name>`); scenes refer to them by that name.

## 3. `hind-game.json`

Put it at the root of the ZIP (or one folder deep) next to the asset files. Asset references may be written as relative paths (`models/ship.glb`) - the importer links them to the imported files (also by file name, case-insensitively when unambiguous).

```json
{
  "format": "hind-game", "version": 1,
  "name": "Crate Runner", "description": "", "author": "",
  "startScene": "Main",
  "settings": { "package": "com.studio.crate", "orientation": "landscape", "versionName": "1.0", "versionCode": 1 },
  "scenes": [
    { "name": "Main",
      "environment": { "skyTop": [0.1, 0.3, 0.7], "exposure": 1.2, "fog": true },
      "objects": [
        { "name": "Ground", "primitive": "Plane", "color": "#406040", "scale": [30, 1, 30] },
        { "name": "Sun", "position": [0, 6, 0], "rotation": [40, 30, 0], "components": [ { "type": "Light", "kind": "Sun" } ] },
        { "name": "Start", "tag": "Player", "position": [0, 0, 8], "components": [ { "type": "PlayerController", "speed": 6 } ] },
        { "name": "Crate", "model": "models/crate.glb", "script": "scripts/crate.lua", "position": [2, 0.5, 0],
          "components": [ { "type": "Rigidbody", "mass": 2 } ] },
        { "name": "Lid", "parent": "Crate", "primitive": "Cube", "position": [0, 1, 0] }
      ] }
  ],
  "prefabs": [ { "name": "Bullet", "objects": [ { "name": "Bullet", "primitive": "Sphere", "scale": [0.2, 0.2, 0.2] } ] } ]
}
```

Object fields: `name`, `parent` (name of another object of the same scene), `position`, `rotation` (degrees, Y-up, right-handed, -Z is forward), `scale`, `tag`, `active`, `components`, and the shorthands `model` (adds ModelRenderer + BoxCollider), `sprite` (SpriteRenderer), `script` (Script), `primitive` + `color` (MeshRenderer, plus BoxCollider except for Plane).

A component is `{ "type": "<Name>", <properties directly> }` (or `"props": {...}`). Values are validated: numbers are clamped to their range (reported as info), unknown components are errors, unknown properties are ignored with a warning. See `COMPONENTS_REFERENCE.md` for every component and property.

2D games: set `"environment": { "camera2D": true, "orthoSize": 5 }` and use `SpriteRenderer` (+ `Rigidbody`/`BoxCollider`, `Script`). The camera looks down -Z; scripts move it with `Camera.setPosition(x, y)`.

Prefabs are stored as `assets/<name>.hprefab`; scripts spawn them with `instantiate("<name>", x, y, z)`.

## 3b. UI (HUD and menus)

Create objects with a `UIElement` component: `kind` Panel / Text / Button, `anchor` (TopLeft ... BottomRight, Stretch), offsets `x`,`y`, size `w`,`h` on a virtual screen 720 units high (scaled to every phone), `color`/`alpha`, `text` (Arabic is shaped and ordered automatically), `fontSize`, `textColor`, `align`, `fill` (0..1, for bars). A button's `onClick` is a Lua function name (searched in the button's script, then in all scripts) or `scene:SceneName`. In play mode a touch on a button is consumed by the UI (the camera does not move). Unity `Canvas` UI is not converted; Godot `Label/Button/Panel/ColorRect` are.

## 4. Scripts (Lua 5.4)

Callbacks: `onStart()`, `onUpdate(dt)`. API: `self`, `find(name)`, `findWithTag(tag)`, `instantiate(prefab, x, y, z)`, `loadScene(name)`, `log(...)`, `Time.delta`, `Time.time`, `Input.moveX`, `Input.moveY`, `Input.jump`, `Player.getPosition()`, `Camera.setPosition(x, y)` / `getPosition()` / `setSize(halfHeight)`; object methods `getName getTag isActive exists setActive getPosition setPosition translate getRotation setRotation getScale setScale lookAt distanceTo getVelocity setVelocity destroy moveTo stopAgent resumeAgent hasArrived`.
UI elements: `setText getText setFill setColor`. No `io`, `os`, `debug`, `require`, `load`. Each call is limited to 2 million instructions; memory to 32 MB.

The importer checks every script with the real Lua parser, flags calls to methods that don't exist, code written for other engines (Unity/Godot/LOVE API), blocked libraries, `loadScene` / `instantiate` / `find` targets that don't exist.

## 5. Loose files (no scene)

If the archive has no scene description, the importer builds `Main`: 3D = ground + sun + Player Start + every model on a grid; 2D (images only) = every image as a sprite with an orthographic camera. An audio file called `*music*`, `*bgm*`, `*theme*` or `*ambient*` becomes a looping `Music` object; a script called `main/game/init/start/manager/boot.lua` is attached to a `GameManager` object; other scripts attach to an object with the same name. Every automatic decision is listed in the preview.

OBJ (+MTL colours/textures) and glTF (external `.bin` / images) are converted into self-contained GLB files.

## 6. Limits and safety

Entries that would write outside the project (`../`, absolute paths), junk files and zip bombs are rejected and reported. The unpacked size is limited, as are the number of files and the size of each file. Models with Draco / meshopt / Basis compression are reported (the engine can't decode them). Animations and skins inside model files are reported (they are not played).

## 7. Export

* **HIND package (.hpp)**: editor -> Settings -> Project & export. Contains the manifest, scenes, assets and settings; opens on any HIND ENGINE of the same or a newer version.
* **Android project (.zip)**: a complete Gradle project (engine sources + your game under `app/src/main/assets/game`) with your package name, title, version, orientation and icon, launching the game directly. Build it with `gradle assembleRelease` or push it to GitHub (the bundled workflow builds an installable APK). The editor itself cannot compile an APK on the phone (that needs the Android SDK and NDK).
* **Run as a game**: runs the project full screen (the same runtime that an exported app uses).
