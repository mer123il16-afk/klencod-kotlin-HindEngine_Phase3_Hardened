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
