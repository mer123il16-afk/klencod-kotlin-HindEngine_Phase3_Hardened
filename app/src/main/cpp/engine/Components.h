#pragma once
// HIND ENGINE - GameObject / Component model.
// Every GameObject owns a Transform (pos/rot/scl, local to its parent) plus any number of Components.
// Components describe themselves through visit(PropVisitor&): the same description drives the Inspector,
// scene saving/loading, prefabs and property editing, so adding a new component later needs no UI/JNI work.
#include <string>
#include <vector>
#include <memory>
#include <cstdint>
#include "MathUtil.h"

struct PropVisitor {
    virtual ~PropVisitor() {}
    virtual void f(const char* key, float& v, float mn, float mx) = 0;
    virtual void b(const char* key, bool& v) = 0;
    virtual void e(const char* key, int& v, const char* options) = 0;   // comma separated option names
    virtual void c(const char* key, V3& v) = 0;                         // colour, 0..1
    virtual void v3(const char* key, V3& v) = 0;
    virtual void s(const char* key, std::string& v, bool readOnly) = 0;
    virtual bool bulk() const { return true; }      // false: the caller does not need the large hidden data (terrain heights...)
};

enum CompType { CT_MESH = 0, CT_MODEL, CT_LIGHT, CT_BOX, CT_PLAYER, CT_RIGID, CT_ANIM, CT_AUDIO, CT_SCRIPT, CT_NAV, CT_TERRAIN, CT_PARTICLES, CT_SPRITE, CT_UI, CT_COUNT };
enum MeshKind { MK_CUBE = 0, MK_SPHERE, MK_PLANE, MK_CYLINDER, MK_CONE, MK_COUNT };
enum LightKind { LK_POINT = 0, LK_SPOT, LK_SUN };

struct Component {
    virtual ~Component() {}
    virtual int type() const = 0;
    virtual const char* name() const = 0;
    virtual void visit(PropVisitor& v) = 0;
    virtual std::unique_ptr<Component> clone() const = 0;
    virtual void onChanged(const std::string&) {}
};

// Draws one of the built-in primitives with a PBR material.
struct MeshRenderer : Component {
    int mesh = MK_CUBE;
    V3 color{0.75f, 0.75f, 0.75f};
    float metallic = 0.0f, roughness = 0.5f;
    bool castShadow = true;
    int type() const override { return CT_MESH; }
    const char* name() const override { return "MeshRenderer"; }
    void visit(PropVisitor& v) override;
    std::unique_ptr<Component> clone() const override { return std::unique_ptr<Component>(new MeshRenderer(*this)); }
};

// Draws an imported glTF/GLB asset. tint / metallic / roughness multiply the asset's own material.
struct ModelRenderer : Component {
    std::string asset;
    V3 tint{1, 1, 1};
    float metallic = 1.0f, roughness = 1.0f;
    bool castShadow = true;
    int type() const override { return CT_MODEL; }
    const char* name() const override { return "ModelRenderer"; }
    void visit(PropVisitor& v) override;
    std::unique_ptr<Component> clone() const override { return std::unique_ptr<Component>(new ModelRenderer(*this)); }
};

struct Light : Component {
    int kind = LK_POINT;
    V3 color{1, 1, 1};
    float intensity = 1.0f, range = 10.0f, angle = 35.0f;
    int type() const override { return CT_LIGHT; }
    const char* name() const override { return "Light"; }
    void visit(PropVisitor& v) override;
    std::unique_ptr<Component> clone() const override { return std::unique_ptr<Component>(new Light(*this)); }
};

// Solid box used by play mode. autoFit = take the bounds of the renderer on the same object.
struct BoxCollider : Component {
    bool enabled = true, autoFit = true;
    V3 center{0, 0, 0}, size{1, 1, 1};
    int type() const override { return CT_BOX; }
    const char* name() const override { return "BoxCollider"; }
    void visit(PropVisitor& v) override;
    void onChanged(const std::string& key) override { if (key == "center" || key == "size") autoFit = false; }
    std::unique_ptr<Component> clone() const override { return std::unique_ptr<Component>(new BoxCollider(*this)); }
};

// Marks the object where the first-person player starts in Play mode and holds the character settings.
struct PlayerController : Component {
    float speed = 4.5f, jumpSpeed = 5.5f, gravity = 14.0f, eyeHeight = 1.65f, radius = 0.3f, height = 1.8f;
    int type() const override { return CT_PLAYER; }
    const char* name() const override { return "PlayerController"; }
    void visit(PropVisitor& v) override;
    std::unique_ptr<Component> clone() const override { return std::unique_ptr<Component>(new PlayerController(*this)); }
};

// Simple rigid body (play mode): gravity, drag, bounce, friction. Collides as an axis-aligned box (no rotation).
struct Rigidbody : Component {
    float mass = 1.0f, drag = 0.05f, bounciness = 0.3f, friction = 0.5f;
    bool useGravity = true, isKinematic = false;
    V3 vel;                                   // runtime only
    int type() const override { return CT_RIGID; }
    const char* name() const override { return "Rigidbody"; }
    void visit(PropVisitor& v) override;
    std::unique_ptr<Component> clone() const override { return std::unique_ptr<Component>(new Rigidbody(*this)); }
};

// Keyframe animation of the owner's local transform (position / rotation / scale), played in Play mode.
struct Animator : Component {
    struct Key { float t; V3 pos, rot, scl; };
    bool loop = true, pingPong = false, playOnStart = true;
    float speed = 1.0f;
    std::vector<Key> keys;                    // sorted by time
    float time = 0; int dir = 1; bool playing = false;   // runtime only
    int type() const override { return CT_ANIM; }
    const char* name() const override { return "Animator"; }
    void visit(PropVisitor& v) override;
    std::unique_ptr<Component> clone() const override { return std::unique_ptr<Component>(new Animator(*this)); }
    float duration() const { return keys.empty() ? 0.0f : keys.back().t; }
    void addKey(const Key& k);                // replaces a key at (almost) the same time
    void sample(float t, V3& pos, V3& rot, V3& scl) const;   // linear interpolation (rotation = euler degrees, lerped)
    std::string encode() const;
    void decode(const std::string& s);
};

// 3D sound emitter. The engine computes gain / stereo pan per frame; the Android side plays the clip.
struct AudioSource : Component {
    std::string clip;
    float volume = 1.0f, minDistance = 1.0f, maxDistance = 25.0f;
    bool loop = false, playOnStart = true, spatial = true;
    int type() const override { return CT_AUDIO; }
    const char* name() const override { return "AudioSource"; }
    void visit(PropVisitor& v) override;
    std::unique_ptr<Component> clone() const override { return std::unique_ptr<Component>(new AudioSource(*this)); }
};

// Lua script attached to a GameObject (file in Assets). Callbacks: onStart(), onUpdate(dt).
struct Script : Component {
    std::string file;
    int type() const override { return CT_SCRIPT; }
    const char* name() const override { return "Script"; }
    void visit(PropVisitor& v) override;
    std::unique_ptr<Component> clone() const override { return std::unique_ptr<Component>(new Script(*this)); }
};

// AI: walks to a target (an object name, or "Player") around obstacles using grid A* path finding.
struct NavAgent : Component {
    std::string target = "Player";
    float speed = 3.0f, stoppingDistance = 0.6f, radius = 0.4f;
    bool enabled = true;
    // runtime
    std::vector<V3> path; size_t pi = 0; float repath = 0; bool hasDest = false; V3 dest; bool arrived = false;
    int type() const override { return CT_NAV; }
    const char* name() const override { return "NavAgent"; }
    void visit(PropVisitor& v) override;
    std::unique_ptr<Component> clone() const override { return std::unique_ptr<Component>(new NavAgent(*this)); }
};

// Height-map terrain: sculpted and painted in the editor, collides with the player and Rigidbodies.
// Centered on the object; supports move / scale / yaw (tilting the object is not used for collision).
struct Terrain : Component {
    int res = 1;                              // 0:32  1:64  2:128 quads per side
    float sizeX = 50.0f, sizeZ = 50.0f, maxHeight = 15.0f, roughness = 0.95f;
    std::vector<uint16_t> h;                  // (n+1)^2 heights, 0..65535 = 0..maxHeight
    std::vector<uint8_t> layer;               // (n+1)^2 paint layers 0 grass, 1 dirt, 2 rock, 3 sand
    int curN = 64;                            // grid size the arrays currently have
    int version = 1;                          // bumped on every edit: the renderer rebuilds its mesh
    Terrain() { ensure(); }
    int n() const { return 32 << res; }
    void ensure();
    void resample(int oldN);
    float at(int ix, int iz) const;           // height in metres at a grid vertex (clamped indices)
    bool sample(float lx, float lz, float& out) const;   // bilinear, local coords; false outside the terrain
    void fillVertices(std::vector<float>& out) const;    // pos(3) normal(3) uv(2) colour(3) per vertex
    std::string encodeH() const;
    std::string encodeL() const;
    void decode(const std::string& hs, const std::string& ls);
    int type() const override { return CT_TERRAIN; }
    const char* name() const override { return "Terrain"; }
    void visit(PropVisitor& v) override;
    void onChanged(const std::string& key) override { if (key == "resolution" && curN != n()) resample(curN); version++; }
    std::unique_ptr<Component> clone() const override { return std::unique_ptr<Component>(new Terrain(*this)); }
};

// CPU particle emitter (fire, smoke, sparks...). Rendered as soft billboards. Simulated in the editor (live preview) and in Play.
struct ParticleSystem : Component {
    struct P { V3 pos, vel; float age, life; };
    int maxParticles = 300;
    float rate = 30.0f, lifetime = 1.5f, speed = 2.0f, spread = 25.0f, gravity = 0.0f, drag = 0.0f;
    float startSize = 0.3f, endSize = 0.05f, startAlpha = 1.0f, endAlpha = 0.0f, duration = 2.0f;
    V3 startColor{1.0f, 0.6f, 0.2f}, endColor{1.0f, 0.1f, 0.0f};
    bool additive = true, loop = true, playOnStart = true;
    // runtime
    std::vector<P> ps; float accum = 0, time = 0; uint32_t rng = 2463534242u;
    int type() const override { return CT_PARTICLES; }
    const char* name() const override { return "ParticleSystem"; }
    void visit(PropVisitor& v) override;
    std::unique_ptr<Component> clone() const override { auto c = new ParticleSystem(*this); c->ps.clear(); c->accum = 0; c->time = 0; return std::unique_ptr<Component>(c); }
};

// 2D sprite: an image drawn on a quad in the XY plane (unlit, alpha blended, sorted by sortOrder then depth).
struct SpriteRenderer : Component {
    std::string image;
    V3 color{1, 1, 1};
    float alpha = 1.0f, pixelsPerUnit = 100.0f, sortOrder = 0.0f;
    bool flipX = false, flipY = false;
    int filter = 0;                           // 0 smooth, 1 pixel (nearest)
    int type() const override { return CT_SPRITE; }
    const char* name() const override { return "SpriteRenderer"; }
    void visit(PropVisitor& v) override;
    std::unique_ptr<Component> clone() const override { return std::unique_ptr<Component>(new SpriteRenderer(*this)); }
};

// Screen-space UI element (HUD, menus): panel, text or button. Laid out on a virtual 720-unit-high screen, independent of the object's Transform.
struct UIElement : Component {
    int kind = 0;                             // 0 panel, 1 text, 2 button
    int anchor = 4;                           // 0 TopLeft 1 Top 2 TopRight 3 Left 4 Center 5 Right 6 BottomLeft 7 Bottom 8 BottomRight 9 Stretch (x,y = left/top margin, w,h = right/bottom margin)
    float x = 0, y = 0, w = 220, h = 70;
    V3 color{0.15f, 0.17f, 0.25f};
    float alpha = 0.9f, fontSize = 28.0f, fill = 1.0f;
    std::string text, onClick;
    V3 textColor{1, 1, 1};
    int align = 1;                            // 0 left 1 centre 2 right
    bool interactable = true;
    int type() const override { return CT_UI; }
    const char* name() const override { return "UIElement"; }
    void visit(PropVisitor& v) override;
    std::unique_ptr<Component> clone() const override { return std::unique_ptr<Component>(new UIElement(*this)); }
};

// Scene-wide look: sky, fog, exposure, ambient light and bloom. Saved in the scene file ("ENV" line).
struct Environment {
    V3 skyTop{0.12f, 0.28f, 0.65f}, skyBottom{0.55f, 0.65f, 0.78f};
    bool fog = false;
    float fogDensity = 0.018f;
    V3 fogColor{0.77f, 0.83f, 0.9f};
    float exposure = 1.0f, ambient = 0.9f;
    bool camera2D = false;                    // orthographic camera looking down -Z (2D games)
    float orthoSize = 5.0f;                   // half the visible height in world units (2D play camera)
    bool bloom = true;
    float bloomThreshold = 0.75f, bloomIntensity = 0.6f;
    void visit(PropVisitor& v);
};

std::unique_ptr<Component> makeComponent(const std::string& typeName);
const char* meshNames();   // "Cube,Sphere,..."

struct GameObject {
    int id = 0;
    std::string name, tag = "Untagged";
    int parent = 0;          // 0 = scene root
    bool active = true;
    V3 pos, rot, scl{1, 1, 1};   // local transform
    std::vector<std::unique_ptr<Component>> comps;

    GameObject() {}
    GameObject(GameObject&&) = default;
    GameObject& operator=(GameObject&&) = default;
    GameObject clone() const;

    Component* get(int type) const {
        for (auto& c : comps) if (c->type() == type) return c.get();
        return nullptr;
    }
    MeshRenderer* mesh() const { return static_cast<MeshRenderer*>(get(CT_MESH)); }
    ModelRenderer* model() const { return static_cast<ModelRenderer*>(get(CT_MODEL)); }
    Light* light() const { return static_cast<Light*>(get(CT_LIGHT)); }
    BoxCollider* box() const { return static_cast<BoxCollider*>(get(CT_BOX)); }
    PlayerController* player() const { return static_cast<PlayerController*>(get(CT_PLAYER)); }
    Rigidbody* rigid() const { return static_cast<Rigidbody*>(get(CT_RIGID)); }
    Animator* anim() const { return static_cast<Animator*>(get(CT_ANIM)); }
    AudioSource* audio() const { return static_cast<AudioSource*>(get(CT_AUDIO)); }
    Script* script() const { return static_cast<Script*>(get(CT_SCRIPT)); }
    SpriteRenderer* sprite() const { return static_cast<SpriteRenderer*>(get(CT_SPRITE)); }
    UIElement* ui() const { return static_cast<UIElement*>(get(CT_UI)); }
    NavAgent* nav() const { return static_cast<NavAgent*>(get(CT_NAV)); }
    Terrain* terrain() const { return static_cast<Terrain*>(get(CT_TERRAIN)); }
    ParticleSystem* particles() const { return static_cast<ParticleSystem*>(get(CT_PARTICLES)); }
    template <class T> T* add(T* c) { comps.emplace_back(c); return c; }
};
