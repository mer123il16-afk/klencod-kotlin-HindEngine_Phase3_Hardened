// Tests of the Lua scripting host and of AI navigation (A* + NavAgent).
#include "Engine.h"
#include "test_common.h"
#include <fstream>
#include <cstdlib>
#include <sys/stat.h>
#include "ScriptHost.h"
#include "TextShaping.h"

static bool ScriptHost_check_ok(const std::string& src) { return ScriptHost::check(src, "t.lua").empty(); }
static V3 wp(Engine& e, int id) { return mtrans(e.worldOf((size_t)e.indexOf(id))); }
static bool has(const std::string& s, const std::string& sub) { return s.find(sub) != std::string::npos; }
static void steps(Engine& e, int n) { for (int i = 0; i < n; i++) e.updatePlay(1.0f / 60); }
static bool ScriptHost_check_ok(const std::string& src);
static const char* kDir = "/tmp/hind_script_assets";

static void writeFile(const std::string& name, const std::string& text) {
    std::ofstream f(std::string(kDir) + "/" + name, std::ios::binary);
    f << text;
}
static int withScript(Engine& e, const std::string& file, V3 pos = V3(0, 0.5f, 0), const char* name = "Obj") {
    int id = e.addObject(T_CUBE, name);
    e.find(id)->pos = pos; e.touch();
    e.addComponent(id, "Script");
    e.setProp(id, 3, "file", file);                      // MeshRenderer(1) BoxCollider(2) Script(3)
    return id;
}

static void testScripts() {
    SECTION("scripting (Lua)");
    mkdir(kDir, 0755);
    {
        Engine e;
        e.setAssetRoot(kDir);
        writeFile("mover.lua", "local started = 0\nfunction onStart() started = 1; log('hello', 42) end\nfunction onUpdate(dt) self:translate(2*dt, 0, 0) end\n");
        int a = withScript(e, "mover.lua");
        std::string before = e.serialize();
        e.setPlay(true);
        steps(e, 60);
        CHECK(has(e.takeScriptLog(), "I:hello  42\n"));
        CHECK(e.takeScriptLog().empty());                // log is consumed
        CHECK_NEAR(wp(e, a).x, 2, 0.1);                   // 2 units/s for one second
        CHECK(e.serialize() == before);                   // saving during Play stores the original scene
        e.setPlay(false);
        CHECK_NEAR(wp(e, a).x, 0, 1e-5);
        CHECK(e.serialize() == before);
    }
    {   // world API: find, tags, distance, rotation, scale, active, velocity, Time, Input, Player
        Engine e;
        e.setAssetRoot(kDir);
        writeFile("api.lua", R"(
local t = find("Target")
log(t:getName(), t:getTag(), t:exists(), find("Nope") == nil)
log(self:distanceTo(t), self:distanceTo(0, 0.5, 5))
self:setRotation(0, 45, 0); self:setScale(2, 3, 4)
log(self:getRotation()); log(self:getScale())
t:setActive(false)
log(t:isActive(), findWithTag("Boss") ~= nil)
self:lookAt(10, 0, 0)
log(string.format("%.1f", select(2, self:getRotation())))
function onUpdate(dt) log(string.format("%.3f", Time.delta), Input.moveX, Input.moveY, Input.jump); log(Player.getPosition()); self:setVelocity(0, 9, 0) end
)");
        int a = withScript(e, "api.lua");
        int t = e.addObject(T_CUBE, "Target");
        e.find(t)->pos = V3(3, 0.5f, 4); e.setTag(t, "Boss"); e.touch();
        e.addComponent(a, "Rigidbody");
        e.setPlay(true);
        e.ppos = V3(1, 2, 3);
        e.moveInput(0.5f, -1); e.jump();
        steps(e, 1);
        std::string log = e.takeScriptLog();
        CHECK(has(log, "I:Target  Boss  true  true\n"));
        CHECK(has(log, "I:5.0  5.0\n"));                  // sqrt(3^2+4^2)=5 to Target, 5 to (0,0.5,5); Lua prints floats with .0
        CHECK(has(log, "I:0.0  45.0  0.0\n"));
        CHECK(has(log, "I:2.0  3.0  4.0\n"));
        CHECK(has(log, "I:false  false\n"));                // an inactive object can no longer be found
        CHECK(has(log, "I:-90.0\n"));                     // facing +X: yaw -90 with -Z forward
        CHECK(has(log, "I:1.0  2.0  3.0\n") || has(log, "I:1.0  2.0  "));   // Player position (y falls a little during the first frame)
        CHECK(has(log, "I:0.017  0.5  -1.0  true\n"));
        CHECK(e.find(t)->active == false);
        CHECK(e.find(a)->rigid()->vel.y > 5);             // setVelocity reached the Rigidbody
        e.setPlay(false);
        CHECK(e.find(t)->active);                         // restored
    }
    {   // destroy + instantiate + objects with scripts created at run time
        Engine e;
        e.setAssetRoot(kDir);
        writeFile("spawned.lua", "function onStart() log('spawned alive') end\n");
        int proto = withScript(e, "spawned.lua", V3(0, 0.5f, 0), "Proto");
        e.select(proto);
        std::string pf = e.savePrefab(proto);
        writeFile("Bullet.hprefab", pf);
        e.removeSelected();
        writeFile("spawner.lua", "local n = 0\nfunction onUpdate(dt) n = n + 1; if n == 2 then local b = instantiate('Bullet', 5, 1, 5); log('made', b:getName()) end\nif n == 4 then find('victim'):destroy() end end\n");
        int sp = withScript(e, "spawner.lua", V3(0, 0.5f, 0), "Spawner");
        int victim = e.addObject(T_CUBE, "victim");
        (void)sp; (void)victim;
        int before = e.count();
        e.setPlay(true);
        steps(e, 6);
        std::string log = e.takeScriptLog();
        CHECK(has(log, "I:made  Proto\n"));
        CHECK(has(log, "I:spawned alive\n"));             // onStart ran for the object created during Play
        CHECK(e.findByName("victim") < 0);
        CHECK(e.findByName("Proto") > 0);
        CHECK_NEAR(wp(e, e.findByName("Proto")).x, 5, 1e-3);
        e.setPlay(false);
        CHECK(e.count() == before);                       // spawned object gone, destroyed object back
        CHECK(e.findByName("victim") > 0 && e.findByName("Proto") < 0);
        // bad prefab names are refused
        writeFile("evil.lua", "function onStart() instantiate('../secret') end\n");
        withScript(e, "evil.lua", V3(1, 0.5f, 1), "Evil");
        e.setPlay(true); steps(e, 1);
        CHECK(has(e.takeScriptLog(), "E:Evil.onStart: "));
        e.setPlay(false);
    }
    {   // errors never crash the engine and never spam
        Engine e;
        e.setAssetRoot(kDir);
        writeFile("syntax.lua", "function onUpdate( \n");
        writeFile("runtime.lua", "function onUpdate(dt) local x = nil; x.y = 1 end\n");
        writeFile("good.lua", "function onUpdate(dt) self:translate(1,0,0) end\n");
        withScript(e, "syntax.lua", V3(0, 0.5f, 0), "S");
        withScript(e, "runtime.lua", V3(0, 0.5f, 3), "R");
        int g = withScript(e, "good.lua", V3(0, 0.5f, 6), "G");
        withScript(e, "missing.lua", V3(0, 0.5f, 9), "M");
        withScript(e, "../escape.lua", V3(0, 0.5f, 12), "X");
        e.setPlay(true);
        steps(e, 30);
        std::string log = e.takeScriptLog();
        CHECK(has(log, "E:syntax.lua:"));
        CHECK(has(log, "E:R.onUpdate: runtime.lua:1:"));
        CHECK(has(log, "E:Script not found: missing.lua"));
        CHECK(has(log, "E:Script name not allowed: ../escape.lua"));
        size_t count = 0, pos = 0;
        while ((pos = log.find("R.onUpdate", pos)) != std::string::npos) { count++; pos++; }
        CHECK(count == 1);                                 // a failing script is reported once, then skipped
        steps(e, 30);
        CHECK(e.takeScriptLog().empty());                  // not retried every frame
        CHECK_NEAR(wp(e, g).x, 60, 0.5);                  // the healthy script kept running: 1 unit per frame * 60 frames
        e.setPlay(false);
    }
    {   // sandbox + limits
        Engine e;
        e.setAssetRoot(kDir);
        writeFile("hack.lua", "log(os == nil, io == nil, require == nil, load == nil, loadfile == nil, debug == nil, package == nil, collectgarbage == nil)\nlocal ok, err = pcall(function() dofile('x') end)\nlog(ok, err)\n");
        withScript(e, "hack.lua", V3(0, 0.5f, 0), "H");
        e.setPlay(true); steps(e, 1);
        std::string log = e.takeScriptLog();
        CHECK(has(log, "I:true  true  true  true  true  true  true  true\n"));
        CHECK(has(log, "I:false  loading code from files is not allowed\n") || has(log, "loading code from files is not allowed"));
        e.setPlay(false);
        writeFile("loop.lua", "function onUpdate(dt) while true do end end\n");
        writeFile("fine.lua", "function onUpdate(dt) self:translate(0,0,1) end\n");
        withScript(e, "loop.lua", V3(0, 0.5f, 0), "L");
        int f = withScript(e, "fine.lua", V3(5, 0.5f, 5), "F");
        e.setPlay(true); steps(e, 3);
        CHECK(has(e.takeScriptLog(), "instruction limit"));
        CHECK(wp(e, f).z > 5.0f);                          // the engine survived the infinite loop and kept going
        e.setPlay(false);
        writeFile("mem.lua", "function onStart() local t = {} while true do t[#t+1] = string.rep('x', 1000000) end end\n");
        withScript(e, "mem.lua", V3(0, 0.5f, 9), "Mem");
        e.setPlay(true); steps(e, 1);
        CHECK(has(e.takeScriptLog(), "not enough memory"));
        e.setPlay(false);
    }
    {   // two objects sharing one script file keep separate state; save/load keeps the component
        Engine e;
        e.setAssetRoot(kDir);
        writeFile("counter.lua", "local n = 0\nfunction onUpdate(dt) n = n + 1; if n == 3 then log(self:getName(), n) end end\n");
        withScript(e, "counter.lua", V3(0, 0.5f, 0), "One");
        withScript(e, "counter.lua", V3(2, 0.5f, 0), "Two");
        Engine f;
        f.setAssetRoot(kDir);
        CHECK(f.deserialize(e.serialize(), false));
        CHECK(f.find(1)->script() && f.find(1)->script()->file == "counter.lua");
        f.setPlay(true); steps(f, 5);
        std::string log = f.takeScriptLog();
        CHECK(has(log, "I:One  3\n") && has(log, "I:Two  3\n"));
        f.setPlay(false);
        // inactive objects don't run
        f.setActive(1, false);
        f.setPlay(true); steps(f, 5);
        log = f.takeScriptLog();
        CHECK(!has(log, "One") && has(log, "Two"));
        f.setPlay(false);
    }
}

static bool insideInflated(const V3& p, const V3& c, const V3& e, float r) {
    return std::fabs(p.x - c.x) < e.x + r - 1e-3f && std::fabs(p.z - c.z) < e.z + r - 1e-3f;
}

static void testNav() {
    SECTION("navigation / AI");
    std::vector<V3> path;
    {
        Engine e;
        CHECK(e.findPath(V3(0, 0, 0), V3(10, 0, 0), 0.4f, {}, path));
        CHECK(path.size() == 2 && path.front().x == 0 && std::fabs(path.back().x - 10) < 1e-4);   // open ground: straight line
    }
    {   // a wall in the way
        Engine e;
        int w = e.addObject(T_CUBE, "Wall");
        e.find(w)->pos = V3(0, 1, 0); e.find(w)->scl = V3(10, 2, 0.5f); e.touch();
        CHECK(e.findPath(V3(0, 0, -4), V3(0, 0, 4), 0.4f, {}, path));
        CHECK(path.size() >= 3);
        bool bad = false;
        for (size_t i = 0; i + 1 < path.size(); i++)             // no segment may cross the (inflated) wall
            for (int k = 0; k <= 40; k++) {
                V3 p = path[i] + (path[i + 1] - path[i]) * (k / 40.0f);
                if (insideInflated(p, V3(0, 1, 0), V3(5, 1, 0.25f), 0.4f)) bad = true;
            }
        CHECK(!bad);
        float maxX = 0;
        for (auto& p : path) maxX = std::max(maxX, std::fabs(p.x));
        CHECK(maxX >= 5.3f);                                      // it walks round the end of the wall
        float len = 0;
        for (size_t i = 0; i + 1 < path.size(); i++) len += vlen(path[i + 1] - path[i]);
        CHECK(len < 8 + 2 * 6.5f);                                // and not an absurd detour
        // the target's own collider doesn't block reaching it
        int t = e.addObject(T_CUBE, "T");
        e.find(t)->pos = V3(0, 0.5f, 4); e.touch();
        CHECK(e.findPath(V3(0, 0, -4), V3(0, 0, 4), 0.4f, {t}, path));
        CHECK(std::fabs(path.back().z - 4) < 1e-3f);
        // low obstacles can be stepped over, tall ones block
        int low = e.addObject(T_CUBE, "Low");
        e.find(low)->pos = V3(20, 0.1f, 0); e.find(low)->scl = V3(1, 0.2f, 10); e.touch();
        CHECK(e.findPath(V3(15, 0, 0), V3(25, 0, 0), 0.4f, {}, path) && path.size() == 2);
    }
    {   // a fully enclosed goal cannot be reached
        Engine e;
        const V3 pos[4] = {V3(0, 1, 3), V3(0, 1, -3), V3(3, 1, 0), V3(-3, 1, 0)};
        const V3 scl[4] = {V3(7, 2, 1), V3(7, 2, 1), V3(1, 2, 7), V3(1, 2, 7)};
        for (int i = 0; i < 4; i++) { int w = e.addObject(T_CUBE, "W"); e.find(w)->pos = pos[i]; e.find(w)->scl = scl[i]; }
        e.touch();
        CHECK(!e.findPath(V3(10, 0, 10), V3(0, 0, 0), 0.4f, {}, path));
        CHECK(path.empty());
    }
    {   // agent walks to a named target around a wall, never entering the wall
        Engine e;
        int w = e.addObject(T_CUBE, "Wall");
        e.find(w)->pos = V3(0, 1, 0); e.find(w)->scl = V3(8, 2, 0.5f); e.touch();
        int goal = e.addObject(T_CUBE, "Goal");
        e.find(goal)->pos = V3(0, 0.5f, 5); e.touch();
        int ag = e.addObject(T_CUBE, "Agent");
        e.find(ag)->pos = V3(0, 0.5f, -5); e.find(ag)->scl = V3(0.6f, 1, 0.6f); e.touch();
        CHECK(e.addComponent(ag, "NavAgent"));
        CHECK(e.setProp(ag, 3, "target", "Goal"));
        CHECK(e.setProp(ag, 3, "speed", "4"));
        std::string d = e.describe(ag);
        CHECK(has(d, "COMP\t3\tNavAgent\t1") && has(d, "P\ttarget\ts\tGoal\t0\t0\trw"));
        e.setPlay(true);
        bool crossed = false;
        for (int i = 0; i < 60 * 8; i++) {
            e.updatePlay(1.0f / 60);
            V3 p = wp(e, ag);
            if (insideInflated(p, V3(0, 1, 0), V3(4, 1, 0.25f), 0.0f)) crossed = true;
        }
        CHECK(!crossed);
        V3 p = wp(e, ag);
        CHECK(std::sqrt((p.x) * (p.x) + (p.z - 5) * (p.z - 5)) <= 0.8f);   // within stopping distance (+ tolerance)
        CHECK(e.find(ag)->nav()->arrived);
        e.setPlay(false);
        CHECK_NEAR(wp(e, ag).z, -5, 1e-4);                                  // restored after Play
    }
    {   // chase the Player; stop/resume; missing target; Lua moveTo; physics-driven agent
        Engine e;
        e.setAssetRoot(kDir);
        int ag = e.addObject(T_CUBE, "Chaser");
        e.find(ag)->pos = V3(-6, 0.5f, 0); e.touch();
        e.addComponent(ag, "NavAgent");
        int ghost = e.addObject(T_CUBE, "Lost");
        e.find(ghost)->pos = V3(6, 0.5f, 6); e.touch();
        e.addComponent(ghost, "NavAgent");
        e.setProp(ghost, 3, "target", "Nobody");
        e.setPlay(true);
        e.ppos = V3(6, 0, 0);
        steps(e, 60 * 5);
        CHECK(wp(e, ag).x > 4);                            // followed the Player
        CHECK_NEAR(wp(e, ghost).x, 6, 1e-4);               // unknown target: stays
        e.ppos = V3(-6, 0, 0);
        steps(e, 60 * 5);
        CHECK(wp(e, ag).x < -4);                           // follows when the Player moves
        e.setPlay(false);
        e.setProp(ag, 3, "enabled", "0");
        e.setPlay(true); e.ppos = V3(6, 0, 0); steps(e, 60);
        CHECK_NEAR(wp(e, ag).x, -6, 1e-4);                 // disabled agents don't move
        e.setPlay(false);
        // Lua control
        e.setProp(ag, 3, "enabled", "1");
        writeFile("agent.lua", "function onStart() self:moveTo(0, 8) end\nfunction onUpdate(dt) if self:hasArrived() then log('arrived') self:stopAgent() end end\n");
        e.addComponent(ag, "Script");
        e.setProp(ag, 4, "file", "agent.lua");
        e.setPlay(true); e.ppos = V3(50, 0, 50);
        steps(e, 60 * 8);
        CHECK(has(e.takeScriptLog(), "I:arrived\n"));
        CHECK(std::fabs(wp(e, ag).z - 8) < 1.0f && std::fabs(wp(e, ag).x) < 1.0f);
        e.setPlay(false);
        // agent with a dynamic Rigidbody: velocity driven, gravity still applies, still arrives
        Engine r;
        int a2 = r.addObject(T_CUBE, "Rb");
        r.find(a2)->pos = V3(0, 0.5f, 0); r.touch();
        r.addComponent(a2, "NavAgent"); r.addComponent(a2, "Rigidbody");
        r.setPlay(true); r.ppos = V3(8, 0, 0);
        steps(r, 60 * 6);
        CHECK(wp(r, a2).x > 6 && std::fabs(wp(r, a2).y - 0.5f) < 0.05f);
        r.setPlay(false);
    }
}

// ---- 2D: sprites, orthographic camera, Lua Camera / loadScene, Lua syntax check
static void writeBmp(const std::string& path, int w, int h, bool leftRedRightBlue) {
    int rowBytes = (w * 3 + 3) & ~3;
    std::vector<unsigned char> b(54 + (size_t)rowBytes * (size_t)h, 0);
    auto u32 = [&](size_t o, uint32_t v) { for (int i = 0; i < 4; i++) b[o + (size_t)i] = (unsigned char)(v >> (8 * i)); };
    b[0] = 'B'; b[1] = 'M';
    u32(2, (uint32_t)b.size()); u32(10, 54); u32(14, 40); u32(18, (uint32_t)w); u32(22, (uint32_t)h);
    b[26] = 1; b[28] = 24; u32(34, (uint32_t)(rowBytes * h));
    for (int y = 0; y < h; y++)
        for (int x = 0; x < w; x++) {
            size_t o = 54 + (size_t)(h - 1 - y) * (size_t)rowBytes + (size_t)x * 3;   // bottom-up rows, BGR
            bool left = x < w / 2;
            unsigned char r = (leftRedRightBlue ? (left ? 255 : 0) : 200), g = leftRedRightBlue ? 0 : 200, bl = (leftRedRightBlue ? (left ? 0 : 255) : 200);
            b[o] = bl; b[o + 1] = g; b[o + 2] = r;
        }
    std::ofstream f(path, std::ios::binary);
    f.write((const char*)b.data(), (std::streamsize)b.size());
}

static void test2D() {
    SECTION("2D: sprites + orthographic camera");
    mkdir(kDir, 0755);
    writeBmp(std::string(kDir) + "/hero.bmp", 64, 32, true);
    Engine e;
    e.setAssetRoot(kDir);
    e.onSurfaceChanged(800, 450);
    int s = e.addObject(T_EMPTY, "Hero");
    CHECK(e.addComponent(s, "SpriteRenderer"));
    CHECK(e.setProp(s, 1, "image", "hero.bmp"));
    CHECK(e.setProp(s, 1, "pixelsPerUnit", "32"));
    e.find(s)->pos = V3(3, 2, 0); e.touch();
    int iw = 0, ih = 0;
    CHECK(e.spriteDims("hero.bmp", iw, ih) && iw == 64 && ih == 32);
    CHECK(!e.spriteDims("nope.png", iw, ih) && !e.spriteDims("", iw, ih));
    V3 c, h;
    CHECK(e.localBounds(*e.find(s), c, h) && std::fabs(h.x - 1.0f) < 1e-5 && std::fabs(h.y - 0.5f) < 1e-5);    // 64x32 px at 32 px/unit = 2 x 1
    e.addComponent(s, "BoxCollider");
    V3 wc, we;
    CHECK(e.colliderBox((size_t)e.indexOf(s), wc, we) && std::fabs(we.x - 1.0f) < 1e-4 && std::fabs(we.y - 0.5f) < 1e-4);   // auto-fit uses the sprite size
    CHECK(has(e.describe(s), "COMP\t1\tSpriteRenderer\t1") && has(e.describe(s), "P\tfilter\te\t0\t0\t1\tSmooth,Pixel"));
    CHECK(e.typeCode(s) == T_EMPTY);
    // camera2D settings + ortho picking
    CHECK(e.setEnvProp("camera2D", "1") && e.setEnvProp("orthoSize", "4"));
    e.yaw = 0; e.pitch = 0; e.dist = 10; e.target = V3(0, 0, 0);           // editor ortho half-height = dist * 0.4 = 4
    V3 o, d;
    CHECK(e.rayFromScreen(400, 225, o, d) && std::fabs(o.x) < 1e-4 && std::fabs(o.y) < 1e-4 && d.z < -0.99f);   // centre ray: straight through the target
    CHECK(e.rayFromScreen(800, 225, o, d) && std::fabs(o.x - 4.0f * 800.0f / 450.0f) < 1e-3);                  // right edge = half-height * aspect
    float sx = 400 + 3.0f / (4.0f * 800.0f / 450.0f) * 400.0f, sy = 225 - 2.0f / 4.0f * 225.0f;
    CHECK(e.pick(sx, sy) == s);                                             // sprite centre (3,2)
    CHECK(e.pick(sx + 150, sy) != s);
    e.pan(100, 0);                                                           // pan moves by the ortho scale, not the perspective one
    CHECK_NEAR(e.target.x, -100.0f * 2.0f * 4.0f / 450.0f, 1e-3);
    // play camera: fixed looking down -Z at cam2dPos, size from the environment; Lua can move it
    e.target = V3(0, 0, 0);
    e.setPlay(true);
    V3 eye, f, r, u;
    e.camBasis(eye, f, r, u);
    CHECK(eye.x == 0 && eye.y == 0 && f.z == -1 && r.x == 1);
    CHECK_NEAR(e.orthoHalf(), 4.0, 1e-6);
    e.setPlay(false);
    writeFile("cam.lua", "function onStart() Camera.setPosition(5, -2); Camera.setSize(7); log(Camera.getPosition()) end\nfunction onUpdate(dt) if Time.time > 0.05 then loadScene('Level2') end end\n");
    withScript(e, "cam.lua", V3(0, 0, 0), "Cam");
    e.setPlay(true);
    CHECK(has(e.takeScriptLog(), "I:5.0  -2.0\n"));
    CHECK_NEAR(e.cam2dPos.x, 5, 1e-6); CHECK_NEAR(e.orthoHalf(), 7, 1e-6);
    steps(e, 10);
    CHECK(e.takeSceneRequest() == "Level2" && e.takeSceneRequest().empty());
    e.setPlay(false);
    CHECK_NEAR(e.env.orthoSize, 4, 1e-6);                                   // the script's change to the scene is undone with Play
    writeFile("badscene.lua", "function onStart() loadScene('../etc') end\n");
    withScript(e, "badscene.lua", V3(1, 0, 0), "Bad");
    e.setPlay(true);
    CHECK(has(e.takeScriptLog(), "E:Bad.onStart: ") && e.takeSceneRequest().empty());
    e.setPlay(false);
    // static Lua syntax check (no execution)
    CHECK(ScriptHost_check_ok("function f() return 1 end"));
    CHECK(!ScriptHost_check_ok("function f( return end"));
    // sprites save/load
    Engine f2;
    f2.setAssetRoot(kDir);
    CHECK(f2.deserialize(e.serialize(), true) && f2.find(s)->sprite()->image == "hero.bmp" && f2.env.camera2D && f2.serialize() == e.serialize());
}

// ---- UI: text shaping, layout, buttons, Lua
static std::vector<uint32_t> vis(const std::string& s) { return shapeForDisplay(s); }
static int addUiEl(Engine& e, int kind, const char* name) { int id = e.addUi(kind); e.setName(id, name); return id; }

static void testUi() {
    SECTION("UI: Arabic shaping, layout, buttons");
    typedef std::vector<uint32_t> V;
    CHECK(vis("سلام") == (V{0xFEE1, 0xFEFC, 0xFEB3}));                    // meem | lam-alef (joined to seen) | seen: right-to-left visual order
    CHECK(vis("بيت") == (V{0xFE96, 0xFEF4, 0xFE91}));                     // teh final, yeh medial, beh initial
    CHECK(vis("ببب") == (V{0xFE90, 0xFE92, 0xFE91}));
    CHECK(vis("مدرسة") == (V{0xFE94, 0xFEB3, 0xFEAD, 0xFEAA, 0xFEE3}));   // right-joining letters (dal, reh) break the connection
    CHECK(vis("سَلام") == vis("سلام"));                                    // diacritics are dropped
    CHECK(vis("hello") == (V{'h', 'e', 'l', 'l', 'o'}));
    CHECK(vis("abc سلام") == (V{'a', 'b', 'c', ' ', 0xFEE1, 0xFEFC, 0xFEB3}));         // LTR paragraph: the Arabic word is reversed in place
    CHECK(vis("سلام abc") == (V{'a', 'b', 'c', ' ', 0xFEE1, 0xFEFC, 0xFEB3}));         // RTL paragraph: runs swap sides, English keeps its order
    CHECK(vis("سلام 123") == (V{'1', '2', '3', ' ', 0xFEE1, 0xFEFC, 0xFEB3}));
    CHECK(vis("").empty());
    CHECK(utf8ToCodepoints("a\xC3\xA9\xE2\x82\xAC").size() == 3 && utf8ToCodepoints("\xFF\xC3").size() == 2);   // invalid UTF-8 never crashes
    CHECK(utf8ToCodepoints("\xF0\x9F\x98\x80")[0] == 0x1F600);

    const char* fontEnv = std::getenv("HIND_FONT");
    UiFont font;
    CHECK(fontEnv && font.load(fontEnv) && font.ready());
    CHECK(font.glyph('A').ok && font.glyph(0xFEB3).ok && font.glyph(0xFEFC).ok && font.glyph(' ').advance > 5);
    CHECK(font.width(vis("WWWW"), 44) > font.width(vis("iiii"), 44) * 2);
    CHECK(!UiFont().load("/nonexistent.ttf"));

    Engine e;
    e.setFontPath(fontEnv ? fontEnv : "");
    e.onSurfaceChanged(1280, 720);
    int p = addUiEl(e, 0, "P");
    UIElement* u = e.find(p)->ui();
    auto rect = [&](int id, float& x, float& y, float& w, float& h) { return e.uiRect((size_t)e.indexOf(id), x, y, w, h); };
    float x, y, w, h;
    u->anchor = 0; u->x = 10; u->y = 20; u->w = 100; u->h = 50;
    CHECK(rect(p, x, y, w, h) && x == 10 && y == 20 && w == 100 && h == 50);
    u->anchor = 4; u->x = 0; u->y = 0; u->w = 200; u->h = 100;
    CHECK(rect(p, x, y, w, h) && x == 540 && y == 310);
    u->anchor = 8; u->x = -10; u->y = -10; u->w = 100; u->h = 50;
    CHECK(rect(p, x, y, w, h) && x == 1170 && y == 660);                    // bottom-right corner, 10 units in
    u->anchor = 1; u->x = 0; u->y = 5; u->w = 300; u->h = 40;
    CHECK(rect(p, x, y, w, h) && x == 490 && y == 5);
    u->anchor = 9; u->x = 10; u->y = 20; u->w = 30; u->h = 40;
    CHECK(rect(p, x, y, w, h) && x == 10 && y == 20 && w == 1240 && h == 660);    // stretch: margins
    e.onSurfaceChanged(640, 360);                                            // half-size screen: everything scales by vh / 720
    u->anchor = 0; u->x = 10; u->y = 20; u->w = 100; u->h = 50;
    CHECK(rect(p, x, y, w, h) && x == 5 && y == 10 && w == 50 && h == 25);
    CHECK(e.addUi(1) > 0 && e.find(e.sel)->ui()->kind == 1 && e.find(e.sel)->ui()->text == "Text" && e.typeCode(e.sel) == T_EMPTY);
    CHECK(has(e.describe(p), "COMP\t1\tUIElement\t1") && has(e.describe(p), "P\tanchor\te\t0\t0\t9\tTopLeft,Top,TopRight,Left,Center,Right,BottomLeft,Bottom,BottomRight,Stretch"));
    // saved with the scene, Arabic text and commas / equals signs survive
    e.setProp(p, 1, "text", "مرحبا, عالم=1");
    Engine f;
    CHECK(f.deserialize(e.serialize(), false) && f.find(p)->ui()->text == "مرحبا, عالم=1" && f.serialize() == e.serialize());
    // editor picking: the UI is on top of everything
    e.onSurfaceChanged(1280, 720);
    u->anchor = 4; u->x = 0; u->y = 0; u->w = 200; u->h = 100;
    u = e.find(p)->ui();                                                    // (the object vector may have moved)
    e.select(-1);
    CHECK(e.pick(640, 320) == p && e.sel == p && e.pick(10, 10) != p);   // (the later "UI Text" covers the centre: topmost wins)

    // ---- buttons + Lua (play mode)
    mkdir(kDir, 0755);
    e.setAssetRoot(kDir);
    Engine g;
    g.setAssetRoot(kDir);
    g.onSurfaceChanged(1280, 720);
    writeFile("hud.lua", R"(
clicks = 0
function startGame() clicks = clicks + 1; log('started', clicks); find('Label'):setText('Clicked ' .. clicks); find('Bar'):setFill(0.25); find('Label'):setColor(1, 0, 0) end
function onUpdate(dt) find('Bar'):setFill(5) end
)");
    int mgr = g.addObject(T_EMPTY, "Manager"); g.addComponent(mgr, "Script"); g.setProp(mgr, 1, "file", "hud.lua");
    int btn = addUiEl(g, 2, "Play");
    int lbl = addUiEl(g, 1, "Label");
    int bar = addUiEl(g, 0, "Bar");
    int btn2 = addUiEl(g, 2, "Level");
    int btn3 = addUiEl(g, 2, "Broken");
    UIElement* b = g.find(btn)->ui(); b->anchor = 0; b->x = 100; b->y = 100; b->w = 200; b->h = 80; b->onClick = "startGame";
    g.find(lbl)->ui()->anchor = 0; g.find(lbl)->ui()->y = 300;
    UIElement* b2 = g.find(btn2)->ui(); b2->anchor = 0; b2->x = 400; b2->y = 100; b2->w = 200; b2->h = 80; b2->onClick = "scene:Level2";
    UIElement* b3 = g.find(btn3)->ui(); b3->anchor = 0; b3->x = 700; b3->y = 100; b3->w = 100; b3->h = 80; b3->onClick = "doesNotExist";
    (void)b3;
    CHECK(!g.uiTouch(150, 130, 0));                                         // not in play mode: the UI does not eat touches
    g.setPlay(true);
    CHECK(!g.uiTouch(1000, 600, 0));                                        // empty area: not consumed (camera look goes on)
    CHECK(g.uiTouch(150, 130, 0) && g.uiPressed == btn && g.uiTouch(160, 135, 1));
    CHECK(g.uiTouch(150, 130, 2) && g.uiPressed == -1);
    std::string log = g.takeScriptLog();
    CHECK(has(log, "I:started  1\n"));
    CHECK(g.find(lbl)->ui()->text == "Clicked 1" && g.find(lbl)->ui()->textColor.x == 1.0f && g.find(lbl)->ui()->textColor.y == 0.0f);   // setText / setColor
    CHECK_NEAR(g.find(bar)->ui()->fill, 0.25, 1e-6);
    steps(g, 1);
    CHECK_NEAR(g.find(bar)->ui()->fill, 1.0, 1e-6);                          // setFill clamps
    CHECK(g.uiTouch(150, 130, 0) && g.uiTouch(900, 600, 2));                 // released outside the button: consumed but no click
    CHECK(g.takeScriptLog().empty());
    b->interactable = false;
    CHECK(!g.uiTouch(150, 130, 0));
    b->interactable = true;
    g.setActive(btn, false);
    CHECK(!g.uiTouch(150, 130, 0));                                          // hidden buttons can't be pressed
    g.setActive(btn, true);
    CHECK(g.uiTouch(450, 130, 0) && g.uiTouch(450, 130, 2) && g.takeSceneRequest() == "Level2");
    CHECK(g.uiTouch(720, 130, 0) && g.uiTouch(720, 130, 2));
    CHECK(has(g.takeScriptLog(), "E:button 'Broken': there is no function 'doesNotExist'"));
    // overlapping buttons: the one drawn last (on top) gets the click
    b2->x = 100; b2->y = 100; b2->w = 200; b2->h = 80; b2->onClick = "scene:Top";
    CHECK(g.uiTouch(150, 130, 0) && g.uiTouch(150, 130, 2) && g.takeSceneRequest() == "Top");
    g.setPlay(false);
    CHECK(g.find(lbl)->ui()->text == "Text" && g.find(bar)->ui()->fill == 1.0f);   // everything the script changed is undone
    // Lua methods on objects without a UI element are harmless
    writeFile("nonui.lua", "function onStart() self:setText('x'); log(self:getText() == ''); self:setFill(0.5) end\n");
    int plain = g.addObject(T_CUBE, "Plain"); g.addComponent(plain, "Script"); g.setProp(plain, 3, "file", "nonui.lua");
    g.setPlay(true);
    CHECK(has(g.takeScriptLog(), "I:true"));
    g.setPlay(false);
}

void runScriptTests() {
    testUi();
    test2D();
    testScripts();
    testNav();
}
