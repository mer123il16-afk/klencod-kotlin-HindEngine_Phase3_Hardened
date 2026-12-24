// Logic tests of the HIND ENGINE scene core (no GL context needed).
#include "Engine.h"
#include "test_common.h"
#include <sstream>
#include <cstdlib>

static V3 wpos(Engine& e, int id) { return mtrans(e.worldOf((size_t)e.indexOf(id))); }
static bool contains(const std::string& s, const std::string& sub) { return s.find(sub) != std::string::npos; }

static void testMath() {
    SECTION("math");
    srand(7);
    for (int k = 0; k < 200; k++) {
        auto rnd = [](float a, float b) { return a + (b - a) * (float)rand() / (float)RAND_MAX; };
        V3 p(rnd(-9, 9), rnd(-9, 9), rnd(-9, 9)), r(rnd(-80, 80), rnd(-179, 179), rnd(-179, 179)), s(rnd(0.2f, 4), rnd(0.2f, 4), rnd(0.2f, 4));
        M4 m = trsMatrix(p, r, s);
        M4 inv = affineInverse(m);
        M4 id = mul(m, inv);
        bool ok = true;
        for (int i = 0; i < 16; i++) if (std::fabs(id.m[i] - ((i % 5 == 0) ? 1.f : 0.f)) > 1e-3f) ok = false;
        CHECK(ok);
        V3 p2, r2, s2;
        decomposeTRS(m, p2, r2, s2);
        M4 m2 = trsMatrix(p2, r2, s2);
        bool same = true;
        for (int i = 0; i < 16; i++) if (std::fabs(m.m[i] - m2.m[i]) > 2e-3f * (1 + std::fabs(m.m[i]))) same = false;
        CHECK(same);
        // normal matrix == old formula R * S^-1 (columns of R divided by scale)
        float nm[9];
        normalMat3(m, nm);
        R3 R = rotMat(r);
        float want[9] = {R.m[0][0] / s.x, R.m[1][0] / s.x, R.m[2][0] / s.x, R.m[0][1] / s.y, R.m[1][1] / s.y,
                         R.m[2][1] / s.y, R.m[0][2] / s.z, R.m[1][2] / s.z, R.m[2][2] / s.z};
        bool nok = true;
        for (int i = 0; i < 9; i++) if (std::fabs(nm[i] - want[i]) > 1e-3f) nok = false;
        CHECK(nok);
    }
    // gimbal case
    M4 g = trsMatrix(V3(1, 2, 3), V3(90, 30, 0), V3(1, 1, 1));
    V3 p, r, s;
    decomposeTRS(g, p, r, s);
    M4 g2 = trsMatrix(p, r, s);
    bool ok = true;
    for (int i = 0; i < 16; i++) if (std::fabs(g.m[i] - g2.m[i]) > 1e-3f) ok = false;
    CHECK(ok);
}

static void testHierarchy() {
    SECTION("hierarchy");
    Engine e;
    int a = e.addObject(T_EMPTY, "A");
    int b = e.addObject(T_CUBE, "B");
    int c = e.addObject(T_SPHERE, "C");
    e.find(a)->pos = V3(10, 0, 0); e.find(a)->rot = V3(0, 90, 0); e.find(a)->scl = V3(2, 2, 2); e.touch();
    e.find(b)->pos = V3(0, 0, 3); e.touch();
    V3 before = wpos(e, b);
    CHECK(e.setParent(b, a));
    V3 after = wpos(e, b);
    CHECK_NEAR(before.x, after.x, 1e-3); CHECK_NEAR(before.y, after.y, 1e-3); CHECK_NEAR(before.z, after.z, 1e-3);
    // local position is now expressed in A's space: (0,0,3) world -> A(10,0,0) rot90 scale2
    CHECK(e.parentOf(b) == a);
    CHECK(!e.setParent(a, b));         // cycle: A under its own child
    CHECK(!e.setParent(a, a));
    CHECK(!e.setParent(a, 9999));
    CHECK(e.setParent(c, b));
    CHECK(e.isDescendant(c, a));
    CHECK(!e.isDescendant(a, c));
    // moving the parent moves children
    V3 cb = wpos(e, c);
    e.find(a)->pos = V3(10, 5, 0); e.touch();
    V3 ca = wpos(e, c);
    CHECK_NEAR(ca.y - cb.y, 5, 1e-3);
    // inactive parent => child not live
    e.setActive(a, false);
    CHECK(!e.liveAt((size_t)e.indexOf(c)));
    e.setActive(a, true);
    CHECK(e.liveAt((size_t)e.indexOf(c)));
    // tree order + depth
    std::string t = e.tree();
    CHECK(contains(t, std::to_string(c) + "\t2\t" + std::to_string(b)));
    // duplicate whole subtree
    e.select(a);
    int d = e.duplicateSelected();
    CHECK(d > 0 && e.count() == 6);
    auto sub = e.subtree(d);
    CHECK(sub.size() == 3);
    CHECK(e.getName(d) == "A +");
    // duplicates are independent
    e.find(d)->pos = V3(0, 0, 0); e.touch();
    CHECK_NEAR(wpos(e, c).x, ca.x, 1e-3);
    // delete subtree
    e.select(d);
    e.removeSelected();
    CHECK(e.count() == 3);
    e.select(a);
    e.removeSelected();
    CHECK(e.count() == 0);
}

static void testPickAndDrag() {
    SECTION("pick + drag");
    Engine e;
    e.onSurfaceChanged(800, 450);
    int p = e.addObject(T_EMPTY, "P");
    int c = e.addObject(T_CUBE, "C");
    e.find(p)->pos = V3(4, 0, 0); e.find(p)->scl = V3(2, 2, 2); e.find(p)->rot = V3(0, 45, 0); e.touch();
    e.setParent(c, p);
    e.find(c)->pos = V3(0, 0.5f, 0); e.touch();
    e.target = wpos(e, c); e.dist = 8; e.yaw = 20; e.pitch = 25;
    // project the cube centre to the screen and pick it
    V3 eye, f, r, u;
    e.camBasis(eye, f, r, u);
    V3 w = wpos(e, c), d = w - eye;
    float th = std::tan(e.fov * kDeg * 0.5f), asp = 800.f / 450.f;
    float zc = dot(d, f);
    float nx = dot(d, r) / (zc * th * asp), ny = dot(d, u) / (zc * th);
    float sx = (nx + 1) * 0.5f * 800, sy = (1 - ny) * 0.5f * 450;
    CHECK(e.pick(sx, sy) == c);
    CHECK(e.pick(5, 5) != c);
    // MOVE tool drags a parented, scaled object in world space
    e.select(c);
    e.setTool(TOOL_MOVE); e.setAxis(0);
    V3 w0 = wpos(e, c);
    CHECK(e.beginDrag(sx, sy));
    e.drag(sx + 40, sy, 40, 0);
    e.endDrag();
    V3 w1 = wpos(e, c);
    CHECK(vlen(w1 - w0) > 0.1f);
    CHECK_NEAR(w1.y, w0.y, 1e-3);   // free move stays on the horizontal plane
    // axis-locked move
    e.setAxis(1);
    CHECK(e.beginDrag(sx + 40, sy));
    V3 w2a = wpos(e, c);
    e.drag(sx + 60, sy + 5, 20, 5);
    V3 w2 = wpos(e, c);
    e.endDrag();
    CHECK_NEAR(w2.z, w2a.z, 1e-3);
    // focus
    e.focusSelected();
    V3 tc = e.target;
    V3 cc = wpos(e, c);
    CHECK(vlen(tc - cc) < 1.0f);
}

static const char* kV1Scene =
    "HIND_SCENE\t1\n"
    "CAM\t35\t25\t12\t0\t0.5\t0\n"
    "O\t1\t2\t0\t0\t0\t0\t0\t0\t40\t1\t40\t0.45\t0.5\t0.45\t0\t0.9\tGround\n"
    "O\t2\t0\t0\t0.5\t0\t0\t0\t0\t1\t1\t1\t1\t0.45\t0.1\t0\t0.5\tCube\n"
    "O\t3\t1\t2\t0.5\t0\t0\t0\t0\t1\t1\t1\t0.75\t0.78\t0.85\t0.95\t0.2\tSphere\n"
    "O\t4\t8\t0\t6\t0\t40\t30\t0\t1\t1\t1\t1\t0.94\t0.85\t0\t0.5\tSun\t\t1.5\t10\t35\n"
    "O\t5\t7\t1\t4\t1\t0\t0\t0\t1\t1\t1\t1\t0.95\t0.85\t0\t0.5\tSpot\t\t6\t15\t42\n"
    "O\t6\t5\t3\t0\t3\t0\t0\t0\t1\t1\t1\t1\t1\t1\t1\t1\tTruck\ttruck.glb\t1\t10\t35\n";

static void testSceneIO() {
    SECTION("scene files");
    Engine e;
    CHECK(e.deserialize(kV1Scene, true));
    CHECK(e.count() == 6);
    CHECK_NEAR(e.yaw, 35, 1e-4); CHECK_NEAR(e.dist, 12, 1e-4);
    // phase-1/2 objects migrated to components, nothing lost
    const GameObject* ground = e.find(1);
    CHECK(ground && ground->mesh() && ground->mesh()->mesh == MK_PLANE && !ground->box() && !ground->mesh()->castShadow);
    CHECK_NEAR(ground->scl.x, 40, 1e-4);
    const GameObject* sph = e.find(3);
    CHECK(sph && sph->mesh() && sph->mesh()->mesh == MK_SPHERE && sph->box());
    CHECK_NEAR(sph->mesh()->metallic, 0.95, 1e-4); CHECK_NEAR(sph->pos.x, 2, 1e-4);
    const GameObject* sun = e.find(4);
    CHECK(sun && sun->light() && sun->light()->kind == LK_SUN && !sun->box());
    CHECK_NEAR(sun->light()->intensity, 1.5, 1e-4); CHECK_NEAR(sun->rot.x, 40, 1e-4);
    const GameObject* spot = e.find(5);
    CHECK(spot && spot->light() && spot->light()->kind == LK_SPOT && std::fabs(spot->light()->angle - 42) < 1e-4);
    const GameObject* truck = e.find(6);
    CHECK(truck && truck->model() && truck->model()->asset == "truck.glb" && truck->box());
    CHECK(e.missingModels().size() == 1);
    CHECK(e.typeCode(6) == T_MODEL && e.typeCode(4) == T_LSUN && e.typeCode(2) == T_CUBE);

    // v2 round trip is stable
    std::string s1 = e.serialize();
    CHECK(s1.compare(0, 12, "HIND_SCENE\t2") == 0);
    Engine e2;
    CHECK(e2.deserialize(s1, true));
    CHECK(e2.serialize() == s1);
    CHECK(e2.count() == 6);

    // names with tabs / separators survive
    int id = e2.addObject(T_EMPTY, "a=b,c%d");
    e2.setTag(id, "My Tag");
    std::string s2 = e2.serialize();
    Engine e3;
    CHECK(e3.deserialize(s2, false));
    CHECK(e3.getName(id) == "a=b,c%d");
    CHECK(e3.find(id)->tag == "My Tag");

    // hierarchy + inactive flag persist
    int ch = e3.addObject(T_CUBE, "child");
    e3.setParent(ch, id);
    e3.setActive(id, false);
    Engine e4;
    CHECK(e4.deserialize(e3.serialize(), false));
    CHECK(e4.parentOf(ch) == id);
    CHECK(!e4.isActive(id));
    CHECK(!e4.liveAt((size_t)e4.indexOf(ch)));

    // damaged files
    Engine bad;
    CHECK(!bad.deserialize("garbage", true));
    CHECK(!bad.deserialize("", true));
    std::string dmg = "HIND_SCENE\t2\nG\t1\t2\t1\t0,0,0\t0,0,0\t1,1,1\tA\tUntagged\nG\t2\t1\t1\t0,0,0\t0,0,0\t1,1,1\tB\tUntagged\n"
                      "G\t3\t77\t1\t0,0,0\t0,0,0\t1,1,1\tC\tUntagged\nG\t3\t0\t1\t0,0,0\t0,0,0\t1,1,1\tdup\tUntagged\n"
                      "C\t1\tFutureComponent\tx=1\nC\t1\tMeshRenderer\tmesh=99\tcolor=2,2,2\tmetallic=nan\nC\t55\tLight\tkind=1\n";
    CHECK(bad.deserialize(dmg, false));
    CHECK(bad.count() == 4);                  // all kept, duplicate id re-numbered
    CHECK(bad.parentOf(3) == 0);              // unknown parent -> root
    bool cycleBroken = bad.parentOf(1) == 0 || bad.parentOf(2) == 0;
    CHECK(cycleBroken);
    bad.tree();                               // must terminate
    const GameObject* g1 = bad.find(1);
    CHECK(g1 && g1->mesh() && g1->mesh()->mesh == MK_CONE);      // clamped to the last mesh kind
    CHECK(g1->mesh()->color.x == 1.0f);                           // clamped colour
    CHECK(std::isfinite(g1->mesh()->metallic));
    std::vector<int> ids;
    for (auto& o : bad.objs) ids.push_back(o.id);
    std::sort(ids.begin(), ids.end());
    CHECK(std::adjacent_find(ids.begin(), ids.end()) == ids.end());
}

static void testPrefab() {
    SECTION("prefabs");
    Engine e;
    int root = e.addObject(T_EMPTY, "Tree");
    int trunk = e.addObject(T_CYLINDER, "Trunk");
    int top = e.addObject(T_CONE, "Top");
    e.setParent(trunk, root); e.setParent(top, trunk);
    e.find(root)->pos = V3(7, 1, 9); e.find(root)->scl = V3(2, 2, 2); e.find(trunk)->pos = V3(0, 1, 0);
    e.find(top)->pos = V3(0, 1, 0); e.touch();
    std::string pf = e.savePrefab(root);
    CHECK(pf.compare(0, 13, "HIND_PREFAB\t1") == 0);
    CHECK(e.savePrefab(9999).empty());
    int before = e.count();
    e.target = V3(-3, 0, 4);
    int r1 = e.instantiatePrefab(pf);
    int r2 = e.instantiatePrefab(pf);
    CHECK(r1 > 0 && r2 > 0 && r1 != r2);
    CHECK(e.count() == before + 6);
    CHECK(e.subtree(r1).size() == 3 && e.subtree(r2).size() == 3);
    V3 p = wpos(e, r1);
    CHECK_NEAR(p.x, -3, 1e-3); CHECK_NEAR(p.z, 4, 1e-3); CHECK_NEAR(p.y, 1, 1e-3);
    // scale of the root is preserved: the cone tip stack is 2x as tall as the local offsets
    auto s = e.subtree(r1);
    V3 topP = wpos(e, s[2]);
    CHECK_NEAR(topP.y - p.y, 4, 1e-3);
    // ids are unique and instances independent
    e.find(r1)->pos = V3(50, 50, 50); e.touch();
    CHECK(wpos(e, r2).x < 40);
    CHECK(e.instantiatePrefab("nope") == -1);
    CHECK(e.instantiatePrefab("HIND_PREFAB\t1\n") == -1);
    // a prefab of a nested child keeps its world rotation / scale
    int ch = e.addObject(T_CUBE, "Nested");
    e.setParent(ch, root);
    e.find(ch)->scl = V3(1, 1, 1);                    // local scale 1 under a scale-2 root => world scale 2
    e.find(root)->rot = V3(0, 90, 0); e.touch();
    std::string pf2 = e.savePrefab(ch);
    Engine f;
    int n = f.instantiatePrefab(pf2);
    CHECK(n > 0);
    CHECK_NEAR(f.find(n)->scl.x, 2, 1e-3);
    CHECK_NEAR(std::fabs(f.find(n)->rot.y), 90, 1e-2);
}

static void testInspector() {
    SECTION("components / inspector");
    Engine e;
    int c = e.addObject(T_CUBE, "Box");
    std::string d = e.describe(c);
    CHECK(contains(d, "GO\t" + std::to_string(c) + "\tBox\tUntagged\t1\t0\t"));
    CHECK(contains(d, "COMP\t0\tTransform\t0"));
    CHECK(contains(d, "COMP\t1\tMeshRenderer\t1"));
    CHECK(contains(d, "P\tmesh\te\t0\t0\t4\tCube,Sphere,Plane,Cylinder,Cone"));
    CHECK(contains(d, "COMP\t2\tBoxCollider\t1"));
    CHECK(e.describe(777).empty());

    CHECK(e.setProp(c, 0, "pos", "1.5,2,-3"));
    CHECK_NEAR(e.find(c)->pos.z, -3, 1e-6);
    CHECK(e.setProp(c, 0, "scl", "-1,0,5"));
    CHECK_NEAR(e.find(c)->scl.x, 0.001, 1e-6); CHECK_NEAR(e.find(c)->scl.z, 5, 1e-6);
    CHECK(!e.setProp(c, 0, "pos", "1,2"));            // malformed
    CHECK(!e.setProp(c, 0, "pos", "a,b,c"));
    CHECK(!e.setProp(c, 0, "pos", "1,2,inf"));
    CHECK(!e.setProp(c, 0, "bogus", "1,2,3"));
    CHECK(e.setProp(c, 1, "metallic", "7"));          // clamped to range
    CHECK_NEAR(e.find(c)->mesh()->metallic, 1, 1e-6);
    CHECK(!e.setProp(c, 1, "metallic", "abc"));
    CHECK(e.setProp(c, 1, "mesh", "3"));
    CHECK(e.find(c)->mesh()->mesh == MK_CYLINDER);
    CHECK(e.setProp(c, 1, "color", "0.1,0.2,0.3"));
    CHECK(e.setProp(c, 1, "castShadow", "0"));
    CHECK(!e.find(c)->mesh()->castShadow);
    CHECK(!e.setProp(c, 1, "nonexistent", "1"));
    CHECK(!e.setProp(c, 9, "x", "1"));
    CHECK(!e.setProp(c, -1, "x", "1"));
    // collider auto-fit turns off once the size is edited by hand
    CHECK(e.find(c)->box()->autoFit);
    CHECK(e.setProp(c, 2, "size", "2,3,4"));
    CHECK(!e.find(c)->box()->autoFit);
    // add / remove
    CHECK(!e.addComponent(c, "BoxCollider"));          // already there
    CHECK(!e.addComponent(c, "NoSuchComponent"));
    CHECK(e.addComponent(c, "PlayerController"));
    CHECK(e.addComponent(c, "Light"));
    CHECK(!e.addComponent(c, "ModelRenderer"));        // one renderer per object
    CHECK(e.removeComponent(c, "BoxCollider"));
    CHECK(!e.removeComponent(c, "BoxCollider"));
    CHECK(!e.removeComponent(c, "Transform"));
    CHECK(e.removeComponent(c, "MeshRenderer"));
    CHECK(e.typeCode(c) == T_LPOINT);                  // light component remains
    int em = e.addObject(T_EMPTY, "Pivot");
    CHECK(e.typeCode(em) == T_EMPTY);
    CHECK(e.addComponent(em, "MeshRenderer"));
    CHECK(e.typeCode(em) == T_CUBE);
    CHECK(!e.setProp(em, 1, "mesh", "x"));
    // read-only string
    int mdl = e.addObject(T_EMPTY, "M");
    CHECK(e.addComponent(mdl, "ModelRenderer"));
    CHECK(!e.setProp(mdl, 1, "asset", "hack.glb"));
    // legacy 17-float view
    float p[17];
    int l = e.addObject(T_LSPOT, "Spot");
    CHECK(e.getProps(l, p));
    CHECK_NEAR(p[14], 6, 1e-5); CHECK_NEAR(p[15], 15, 1e-5); CHECK_NEAR(p[16], 35, 1e-5);
    p[14] = 500; p[16] = 120; p[0] = 3;
    CHECK(e.setProps(l, p));
    CHECK_NEAR(e.find(l)->light()->intensity, 100, 1e-5);
    CHECK_NEAR(e.find(l)->light()->angle, 89, 1e-5);
    CHECK_NEAR(e.find(l)->pos.x, 3, 1e-5);
    CHECK(!e.getProps(4242, p));
    // names / tags
    e.setName(l, "A\tB\nC");
    CHECK(e.getName(l) == "ABC");
    e.setTag(l, "");
    CHECK(e.find(l)->tag == "Untagged");
}

static void testPlay() {
    SECTION("play mode");
    Engine e;
    int ground = e.addObject(T_PLANE, "G");
    (void)ground;
    int box = e.addObject(T_CUBE, "Box");
    e.find(box)->pos = V3(0, 1, -3); e.find(box)->scl = V3(2, 2, 2); e.touch();   // spans x -1..1, y 0..2, z -4..-2
    e.target = V3(0, 0, 0); e.yaw = 0; e.dist = 10;
    e.setPlay(true);
    CHECK(e.play);
    // start: camera is at yaw 0 looking toward -Z; fall to the ground
    e.ppos = V3(0, 3, 0);
    e.pyaw = 0;
    for (int i = 0; i < 120; i++) e.updatePlay(1.0f / 60);
    CHECK_NEAR(e.ppos.y, 0, 1e-4);
    CHECK(e.onGround);
    // walk forward (-Z) into the box: must be stopped by the wall (box front face z=-2, radius .3)
    e.moveInput(0, 1);
    for (int i = 0; i < 240; i++) e.updatePlay(1.0f / 60);
    CHECK(e.ppos.z > -2.0f - 0.3f - 1e-3f);
    CHECK(e.ppos.z < -1.5f);
    // disabled collider no longer solid
    e.setPlay(false);
    e.setProp(box, 2, "enabled", "0");
    e.setPlay(true);
    e.ppos = V3(0, 0, 0); e.pyaw = 0; e.moveInput(0, 1);
    for (int i = 0; i < 240; i++) e.updatePlay(1.0f / 60);
    CHECK(e.ppos.z < -4.5f);
    e.setPlay(false);
    // inactive object not solid, active one is; parent transform moves the collider
    e.setProp(box, 2, "enabled", "1");
    int holder = e.addObject(T_EMPTY, "Holder");
    e.setParent(box, holder);
    e.find(holder)->pos = V3(20, 0, 0); e.touch();   // box (kept world pos) now at x=0: moving holder moves it to x=20
    e.setPlay(true);
    e.ppos = V3(20, 0, 0); e.pyaw = 0; e.moveInput(0, 1);
    for (int i = 0; i < 240; i++) e.updatePlay(1.0f / 60);
    CHECK(e.ppos.z > -4.5f);      // blocked by the moved box
    e.setPlay(false);
    e.setActive(holder, false);
    e.setPlay(true);
    e.ppos = V3(20, 0, 0); e.pyaw = 0; e.moveInput(0, 1);
    for (int i = 0; i < 240; i++) e.updatePlay(1.0f / 60);
    CHECK(e.ppos.z < -4.5f);      // inactive parent: no collision
    e.setPlay(false);
    // standing on the box + jump
    e.setActive(holder, true);
    e.find(holder)->pos = V3(0, 0, 0); e.touch();
    e.setPlay(true);
    e.ppos = V3(0, 5, -3); e.moveInput(0, 0);
    for (int i = 0; i < 180; i++) e.updatePlay(1.0f / 60);
    CHECK_NEAR(e.ppos.y, 2, 1e-3);
    e.jump();
    e.updatePlay(1.0f / 60);
    CHECK(e.ppos.y > 2.0f && !e.onGround);
    e.setPlay(false);

    // PlayerController: spawn pose + custom settings, its own object is not solid
    Engine g;
    int st = g.addObject(T_EMPTY, "Start");
    g.addComponent(st, "PlayerController");
    g.addComponent(st, "BoxCollider");               // must be ignored for the player itself
    g.find(st)->pos = V3(5, 0, 5); g.find(st)->rot = V3(0, 90, 0); g.touch();
    CHECK(g.setProp(st, 1, "speed", "10"));
    CHECK(g.setProp(st, 1, "eyeHeight", "2"));
    g.setPlay(true);
    CHECK_NEAR(g.ppos.x, 5, 1e-4); CHECK_NEAR(g.ppos.z, 5, 1e-4);
    V3 eye, f, r, u;
    g.camBasis(eye, f, r, u);
    CHECK_NEAR(eye.y, 2, 1e-4);
    CHECK_NEAR(f.x, -1, 1e-3);                      // rot.y 90 turns the forward (-Z) to -X
    g.moveInput(0, 1);
    for (int i = 0; i < 60; i++) g.updatePlay(1.0f / 60);
    CHECK_NEAR(g.ppos.x, 5 - 10, 0.3);              // ~10 units in 1 s
    g.setPlay(false);
    // stopped play mode restores editor camera
    CHECK(!g.play);
}

static void testEnvironment() {
    SECTION("environment");
    Engine e;
    std::string d = e.describeEnv();
    CHECK(contains(d, "P\tskyTop\tc\t0.12,0.28,0.65"));
    CHECK(contains(d, "P\tbloom\tb\t1"));
    CHECK(e.setEnvProp("fog", "1"));
    CHECK(e.setEnvProp("fogDensity", "5"));            // clamped to 0.2
    CHECK_NEAR(e.env.fogDensity, 0.2, 1e-6);
    CHECK(e.setEnvProp("skyTop", "0.9,0.1,0.1"));
    CHECK(e.setEnvProp("exposure", "1.7"));
    CHECK(!e.setEnvProp("exposure", "x"));
    CHECK(!e.setEnvProp("nothing", "1"));
    e.addObject(T_CUBE, "C");
    std::string s1 = e.serialize();
    CHECK(contains(s1, "\nENV\t"));
    Engine f;
    CHECK(f.deserialize(s1, true));
    CHECK(f.env.fog && std::fabs(f.env.exposure - 1.7f) < 1e-5 && std::fabs(f.env.skyTop.x - 0.9f) < 1e-5);
    CHECK(f.serialize() == s1);
    // a scene without ENV (older file) resets to defaults instead of keeping the previous scene's look
    CHECK(f.deserialize(kV1Scene, true));
    CHECK(!f.env.fog && std::fabs(f.env.exposure - 1.0f) < 1e-6);
    // damaged ENV values are clamped / ignored
    CHECK(f.deserialize("HIND_SCENE\t2\nENV\texposure=99\tbloomIntensity=nan\tskyTop=7,-1,0.5\tfogDensity=abc\n", true));
    CHECK_NEAR(f.env.exposure, 4.0, 1e-6);
    CHECK_NEAR(f.env.bloomIntensity, 0.6, 1e-6);
    CHECK(f.env.skyTop.x == 1.0f && f.env.skyTop.y == 0.0f);
    // undo/redo snapshots carry the environment
    Engine g;
    g.setEnvProp("exposure", "2");
    std::string snap = g.serialize();
    g.setEnvProp("exposure", "0.5");
    CHECK(g.deserialize(snap, false));
    CHECK_NEAR(g.env.exposure, 2.0, 1e-6);
}

static void runSteps(Engine& e, int n) { for (int i = 0; i < n; i++) e.updatePlay(1.0f / 60); }

static int dynCube(Engine& e, V3 pos, float mass = 1, float bounce = 0.0f) {
    int id = e.addObject(T_CUBE, "Body");
    e.find(id)->pos = pos; e.touch();
    e.addComponent(id, "Rigidbody");
    e.find(id)->rigid()->bounciness = bounce;
    e.find(id)->rigid()->mass = mass;
    return id;
}

static void testHostileScenes() {
    SECTION("hostile scene files");
    std::string big = "HIND_SCENE\t2\n";
    for (int i = 1; i <= 250000; i++) big += "G\t" + std::to_string(i) + "\t0\t1\t0,0,0\t0,0,0\t1,1,1\tN\tUntagged\n";
    Engine e;
    CHECK(e.deserialize(big, false));
    CHECK(e.count() == 200000);                          // capped, not 250000 and not a crash
    std::string deep = "HIND_SCENE\t2\n";
    for (int i = 1; i <= 5000; i++) deep += "G\t" + std::to_string(i) + "\t" + std::to_string(i - 1) + "\t1\t0,0,0\t0,0,0\t1,1,1\tD\tUntagged\n";
    Engine d;
    CHECK(d.deserialize(deep, false) && d.count() == 5000);
    d.ensureWorld(); d.tree(); d.serialize();             // a 5000-deep parent chain must not overflow the stack
    CHECK(d.subtree(1).size() == 5000);
    std::string chain = "HIND_SCENE\t2\n";
    for (int i = 1; i <= 150000; i++) chain += "G\t" + std::to_string(i) + "\t" + std::to_string(i - 1) + "\t1\t0,1,0\t0,0,0\t1,1,1\tC\tUntagged\n";
    Engine c;
    CHECK(c.deserialize(chain, false));
    c.ensureWorld(); c.tree(); c.pick(1, 1);              // 150000-deep chain: no stack overflow
    CHECK(c.count() == 150000);
}

static void testPhysics() {
    SECTION("physics");
    {   // falls and rests on the ground
        Engine e;
        int b = dynCube(e, V3(0, 5, 0));
        e.setPlay(true);
        runSteps(e, 240);
        CHECK_NEAR(wpos(e, b).y, 0.5, 0.02);
        CHECK(std::fabs(e.find(b)->rigid()->vel.y) < 0.2f);
        e.setPlay(false);
        CHECK_NEAR(e.find(b)->pos.y, 5, 1e-6);           // scene restored after Play
    }
    {   // bounciness
        Engine e;
        int b = dynCube(e, V3(0, 6, 0), 1, 0.8f);
        e.setPlay(true);
        float maxAfter = 0; bool hit = false;
        for (int i = 0; i < 400; i++) {
            e.updatePlay(1.0f / 60);
            float y = wpos(e, b).y;
            if (y < 0.55f) hit = true;
            if (hit && y > maxAfter) maxAfter = y;
        }
        CHECK(hit && maxAfter > 1.5f && maxAfter < 5.5f);   // bounces up, but lower than the drop height
        e.setPlay(false);
    }
    {   // lands on a static platform, not on the ground
        Engine e;
        int plat = e.addObject(T_CUBE, "Platform");
        e.find(plat)->pos = V3(0, 1, 0); e.find(plat)->scl = V3(4, 2, 4); e.touch();   // top at y = 2
        int b = dynCube(e, V3(0.5f, 6, 0.5f));
        e.setPlay(true);
        runSteps(e, 300);
        CHECK_NEAR(wpos(e, b).y, 2.5, 0.03);
        e.setPlay(false);
    }
    {   // two dynamic boxes stack
        Engine e;
        int lo = dynCube(e, V3(0, 0.5f, 0));
        int hi = dynCube(e, V3(0.1f, 4, 0), 1);
        e.setPlay(true);
        runSteps(e, 300);
        CHECK_NEAR(wpos(e, lo).y, 0.5, 0.05);
        CHECK_NEAR(wpos(e, hi).y - wpos(e, lo).y, 1.0, 0.05);
        e.setPlay(false);
    }
    {   // kinematic / no gravity / inactive / point body
        Engine e;
        int k = dynCube(e, V3(0, 5, 0));
        e.setProp(k, 3, "isKinematic", "1");
        int fl = dynCube(e, V3(3, 5, 0));
        e.setProp(fl, 3, "useGravity", "0");
        int off = dynCube(e, V3(6, 5, 0));
        e.setActive(off, false);
        int pt = e.addObject(T_EMPTY, "Point");
        e.find(pt)->pos = V3(9, 4, 0); e.touch();
        e.addComponent(pt, "Rigidbody");
        e.setPlay(true);
        runSteps(e, 120);
        CHECK_NEAR(wpos(e, k).y, 5, 1e-4);
        CHECK_NEAR(wpos(e, fl).y, 5, 0.01);
        CHECK_NEAR(e.find(off)->pos.y, 5, 1e-6);
        CHECK_NEAR(wpos(e, pt).y, 0, 0.02);
        e.setPlay(false);
    }
    {   // parented body falls in world space; heavy body pushes the light one less than vice versa
        Engine e;
        int par = e.addObject(T_EMPTY, "Par");
        e.find(par)->pos = V3(10, 3, 0); e.touch();
        int b = dynCube(e, V3(10, 8, 0));
        e.setParent(b, par);
        e.setPlay(true);
        runSteps(e, 300);
        CHECK_NEAR(wpos(e, b).y, 0.5, 0.05);
        CHECK_NEAR(wpos(e, b).x, 10, 0.01);
        e.setPlay(false);
        CHECK_NEAR(wpos(e, b).y, 8, 1e-3);
        Engine m;
        int heavy = dynCube(m, V3(0, 0.5f, 0), 100);
        int light = dynCube(m, V3(0.8f, 0.5f, 0), 1);
        m.find(heavy)->rigid()->useGravity = false; m.find(light)->rigid()->useGravity = false;
        m.setPlay(true);
        runSteps(m, 2);
        float dh = std::fabs(wpos(m, heavy).x - 0), dl = std::fabs(wpos(m, light).x - 0.8f);
        CHECK(dl > dh * 20);                     // the light body gets pushed ~100x further
        m.setPlay(false);
    }
    {   // saving during Play never stores the simulated state
        Engine e;
        int b = dynCube(e, V3(0, 5, 0));
        std::string before = e.serialize();
        e.setPlay(true);
        runSteps(e, 120);
        CHECK(wpos(e, b).y < 4);
        CHECK(e.serialize() == before);
        e.setPlay(false);
        CHECK(e.serialize() == before);
    }
    {   // the player can't walk through a resting body
        Engine e;
        int b = dynCube(e, V3(0, 0.5f, -3));
        e.find(b)->scl = V3(2, 1, 2); e.touch();
        e.setPlay(true);
        e.ppos = V3(0, 0, 0); e.pyaw = 0; e.moveInput(0, 1);
        runSteps(e, 300);
        CHECK(e.ppos.z > -3 + 1 + 0.3f - 0.05f);
        e.setPlay(false);
    }
}

static void testAnimator() {
    SECTION("animation");
    Engine e;
    int c = e.addObject(T_CUBE, "Mover");
    CHECK(!e.animAddKey(c, 0));                          // no Animator yet
    e.addComponent(c, "Animator");
    e.find(c)->pos = V3(0, 1, 0);
    CHECK(e.animAddKey(c, 0));
    e.find(c)->pos = V3(10, 1, 0); e.find(c)->rot = V3(0, 90, 0); e.find(c)->scl = V3(2, 2, 2);
    CHECK(e.animAddKey(c, 2));
    CHECK(!e.animAddKey(c, -1));
    CHECK(!e.animAddKey(9999, 1));
    e.animAddKey(c, 1);                                  // inserted in the middle, list stays sorted
    CHECK(e.find(c)->anim()->keys.size() == 3 && e.find(c)->anim()->keys[1].t == 1);
    e.find(c)->anim()->keys[1].pos = V3(5, 3, 0);
    e.animAddKey(c, 2.0004f);                            // same time (within 1ms): replaces, no duplicate
    CHECK(e.find(c)->anim()->keys.size() == 3);
    // interpolation
    V3 p, r, s;
    e.find(c)->anim()->sample(0.5f, p, r, s);
    CHECK_NEAR(p.x, 2.5, 1e-3); CHECK_NEAR(p.y, 2, 1e-3);
    e.find(c)->anim()->sample(99, p, r, s);
    CHECK_NEAR(p.x, 10, 1e-3); CHECK_NEAR(r.y, 90, 1e-3); CHECK_NEAR(s.x, 2, 1e-3);
    // inspector: info visible, data hidden
    std::string d = e.describe(c);
    CHECK(contains(d, "P\tkeys\ts\t3 keys / 2.00 s"));
    CHECK(!contains(d, "_keys"));
    // saved with the scene and restored
    std::string sc = e.serialize();
    CHECK(contains(sc, "_keys="));
    Engine f;
    CHECK(f.deserialize(sc, false));
    CHECK(f.find(c)->anim()->keys.size() == 3);
    CHECK(f.serialize() == sc);
    // loop
    f.find(c)->pos = V3(0, 1, 0); f.touch();
    f.setPlay(true);
    runSteps(f, 30);                                     // 0.5 s
    CHECK_NEAR(wpos(f, c).x, 2.5, 0.1);
    runSteps(f, 120);                                    // t = 2.5 -> wraps to 0.5
    CHECK_NEAR(wpos(f, c).x, 2.5, 0.2);
    f.setPlay(false);
    CHECK_NEAR(f.find(c)->pos.x, 0, 1e-5);               // restored
    // no loop: stops on the last key
    f.setProp(c, 3, "loop", "0");
    f.setPlay(true);
    runSteps(f, 300);
    CHECK_NEAR(wpos(f, c).x, 10, 1e-3);
    f.setPlay(false);
    // ping-pong, no loop: forward then back, stops at the start
    f.setProp(c, 3, "pingPong", "1");
    f.setPlay(true);
    runSteps(f, 60 * 2 + 30);                            // 2 s forward + 0.5 s back
    CHECK(wpos(f, c).x > 5 && wpos(f, c).x < 9);
    runSteps(f, 120);
    CHECK_NEAR(wpos(f, c).x, 0, 1e-3);
    f.setPlay(false);
    // playOnStart off: stays still
    f.setProp(c, 3, "playOnStart", "0");
    f.setPlay(true);
    runSteps(f, 60);
    CHECK_NEAR(wpos(f, c).x, 0, 1e-5);
    f.setPlay(false);
    // clear + junk data
    CHECK(f.animClear(c) && f.find(c)->anim()->keys.empty());
    Engine g;
    CHECK(g.deserialize("HIND_SCENE\t2\nG\t1\t0\t1\t0,0,0\t0,0,0\t1,1,1\tA\tUntagged\nC\t1\tAnimator\t_keys=1 2 3|x y z|-5 0 0 0 0 0 0 1 1 1|2 0 0 0 0 0 0 0 0 0|nan 0 0 0 0 0 0 1 1 1\tspeed=999\n", false));
    Animator* a = g.find(1)->anim();
    CHECK(a && a->keys.size() == 1 && std::fabs(a->keys[0].t - 2) < 1e-6);   // only the one valid key survives
    CHECK(a->keys[0].scl.x >= 0.001f);
    CHECK_NEAR(a->speed, 10, 1e-6);
}

static void testAudio() {
    SECTION("audio");
    Engine e;
    int s = e.addObject(T_EMPTY, "Speaker");
    e.addComponent(s, "AudioSource");
    CHECK(e.audioVoices().empty());                       // editor mode: silent
    CHECK(e.setProp(s, 1, "clip", "boom.wav"));
    CHECK(e.setProp(s, 1, "minDistance", "1"));
    CHECK(e.setProp(s, 1, "maxDistance", "11"));
    e.find(s)->pos = V3(3, 1.65f, 0); e.touch();
    e.setPlay(true);
    e.ppos = V3(0, 0, 0); e.pyaw = 0;
    auto v = e.audioVoices();
    CHECK(v.size() == 1 && v[0].clip == "boom.wav");
    CHECK(v[0].right > v[0].left * 5);                    // source on the right => right channel louder
    CHECK(v[0].left + v[0].right > 0.5f);
    float loud = v[0].right;
    e.find(s)->pos = V3(-3, 1.65f, 0); e.touch();
    v = e.audioVoices();
    CHECK(v[0].left > v[0].right * 5 && std::fabs(v[0].left - loud) < 0.02f);   // mirrored
    e.find(s)->pos = V3(0, 1.65f, -3); e.touch();          // straight ahead: centred
    v = e.audioVoices();
    CHECK(std::fabs(v[0].left - v[0].right) < 1e-3f);
    // distance attenuation: linear between min and max
    e.find(s)->pos = V3(0, 1.65f, -1); e.touch();
    float atMin = e.audioVoices()[0].left;
    e.find(s)->pos = V3(0, 1.65f, -6); e.touch();
    float mid = e.audioVoices()[0].left;
    e.find(s)->pos = V3(0, 1.65f, -12); e.touch();
    float far_ = e.audioVoices()[0].left;
    CHECK_NEAR(atMin, 1.0, 1e-3); CHECK_NEAR(mid, 0.5, 0.01); CHECK_NEAR(far_, 0, 1e-6);
    // non spatial, volume, flags
    e.setProp(s, 1, "spatial", "0"); e.setProp(s, 1, "volume", "0.4");
    v = e.audioVoices();
    CHECK_NEAR(v[0].left, 0.4, 1e-4); CHECK_NEAR(v[0].right, 0.4, 1e-4);
    e.setProp(s, 1, "playOnStart", "0");
    CHECK(e.audioVoices().empty());
    e.setProp(s, 1, "playOnStart", "1"); e.setProp(s, 1, "clip", "");
    CHECK(e.audioVoices().empty());
    e.setProp(s, 1, "clip", "a.wav"); e.setActive(s, false);
    CHECK(e.audioVoices().empty());
    e.setActive(s, true);
    std::string st = e.audioState();
    CHECK(contains(st, std::to_string(s) + "\ta.wav\t0.4\t0.4\t0"));
    e.setPlay(false);
    CHECK(e.audioVoices().empty());
}

static void testTerrain() {
    SECTION("terrain");
    Engine e;
    int t = e.addObject(T_TERRAIN, "Terrain");
    Terrain* tr = e.find(t)->terrain();
    CHECK(tr && tr->curN == 64 && tr->h.size() == 65 * 65 && e.typeCode(t) == T_TERRAIN);
    std::string d = e.describe(t);
    CHECK(contains(d, "COMP\t1\tTerrain\t1") && contains(d, "P\tresolution\te\t1\t0\t2\t32,64,128") && !contains(d, "_h"));
    CHECK_NEAR(e.terrainHeightAt(0, 0), 0, 1e-6);
    // sampling: a hand-made hill
    int N = tr->curN;
    tr->h[(size_t)(N / 2) * 65 + (size_t)(N / 2)] = 65535;                 // single vertex at full height (15 m)
    float hs;
    CHECK(tr->sample(0, 0, hs) && std::fabs(hs - 15) < 1e-3);
    CHECK(tr->sample(50.0f / 64.0f * 0.5f, 0, hs) && std::fabs(hs - 7.5f) < 0.05f);   // half way to the neighbour: bilinear = 7.5
    CHECK(!tr->sample(26, 0, hs) && !tr->sample(0, -26, hs));
    // offset + scale in world space
    e.find(t)->pos = V3(10, 2, 0); e.find(t)->scl = V3(1, 2, 1); e.touch();
    bool found = false;
    CHECK_NEAR(e.terrainHeightAt(10, 0, &found), 2 + 30, 1e-2);
    CHECK(found);
    e.terrainHeightAt(100, 100, &found);
    CHECK(!found);
    e.find(t)->pos = V3(0, 0, 0); e.find(t)->scl = V3(1, 1, 1); e.touch();
    tr->h[(size_t)(N / 2) * 65 + (size_t)(N / 2)] = 0;

    // brush
    e.setBrush(true, 0, 4.0f, 1.0f, 0);
    int v0 = tr->version;
    CHECK(e.terrainBrushAt(t, V3(0, 0, 0)));
    CHECK(tr->version > v0);
    float c1 = tr->at(N / 2, N / 2);
    CHECK(c1 > 0.05f);
    CHECK_NEAR(tr->at(N / 2 + 20, N / 2), 0, 1e-6);                        // far from the brush: untouched
    for (int i = 0; i < 40; i++) e.terrainBrushAt(t, V3(0, 0, 0));
    float peak = tr->at(N / 2, N / 2);
    CHECK(peak > 1.0f && peak < tr->maxHeight + 1e-3f);
    e.setBrush(true, 2, 4.0f, 1.0f, 0);                                    // smooth lowers the peak, keeps it positive
    for (int i = 0; i < 20; i++) e.terrainBrushAt(t, V3(0, 0, 0));
    CHECK(tr->at(N / 2, N / 2) < peak && tr->at(N / 2, N / 2) > 0);
    e.setBrush(true, 1, 4.0f, 1.0f, 0);                                    // lower never goes below 0
    for (int i = 0; i < 400; i++) e.terrainBrushAt(t, V3(0, 0, 0));
    CHECK_NEAR(tr->at(N / 2, N / 2), 0, 1e-3);
    e.setBrush(true, 4, 3.0f, 1.0f, 3);                                    // paint sand
    e.terrainBrushAt(t, V3(5, 0, 5));
    int sx = N / 2 + (int)std::lround(5.0f / (50.0f / 64.0f));
    CHECK(tr->layer[(size_t)sx * 65 + (size_t)sx] == 3 && tr->layer[0] == 0);
    CHECK(!e.terrainBrushAt(9999, V3(0, 0, 0)));
    int cube = e.addObject(T_CUBE, "NotTerrain");
    CHECK(!e.terrainBrushAt(cube, V3(0, 0, 0)));
    // flatten pulls neighbours to the height under the brush centre
    tr->h[(size_t)(N / 2) * 65 + (size_t)(N / 2) + 2] = 40000;
    e.setBrush(true, 3, 6.0f, 1.0f, 0);
    float before = tr->at(N / 2 + 2, N / 2);
    for (int i = 0; i < 30; i++) e.terrainBrushAt(t, V3(0, 0, 0));
    CHECK(tr->at(N / 2 + 2, N / 2) < before * 0.3f);

    // save / load keeps heights and paint exactly; resolution change keeps the shape
    e.terrainGenerate(t, 7, 0.8f);
    std::string sc = e.serialize();
    CHECK(contains(sc, "_h=") && contains(sc, "_l="));
    Engine f;
    CHECK(f.deserialize(sc, false));
    CHECK(f.find(t)->terrain()->h == e.find(t)->terrain()->h && f.find(t)->terrain()->layer == e.find(t)->terrain()->layer);
    CHECK(f.serialize() == sc);
    float mid = f.find(t)->terrain()->at(32, 32);
    CHECK(f.setProp(f.find(t)->id, 1, "resolution", "2"));
    Terrain* t2 = f.find(t)->terrain();
    CHECK(t2->curN == 128 && t2->h.size() == 129 * 129);
    CHECK_NEAR(t2->at(64, 64), mid, 0.3);
    CHECK(f.setProp(t, 1, "resolution", "0"));
    CHECK(f.find(t)->terrain()->curN == 32 && std::fabs(f.find(t)->terrain()->at(16, 16) - mid) < 0.5);
    // generator: varied heights, several layers, deterministic per seed
    Engine g;
    int gt = g.addObject(T_TERRAIN, "G");
    g.terrainGenerate(gt, 3, 0.7f);
    Terrain* gtr = g.find(gt)->terrain();
    uint16_t mn = 65535, mx = 0;
    bool l[4] = {false, false, false, false};
    for (size_t i = 0; i < gtr->h.size(); i++) { mn = std::min(mn, gtr->h[i]); mx = std::max(mx, gtr->h[i]); l[gtr->layer[i]] = true; }
    CHECK(mx - mn > 8000 && (int)l[0] + (int)l[1] + (int)l[2] + (int)l[3] >= 3);
    std::vector<uint16_t> a = gtr->h;
    g.terrainGenerate(gt, 3, 0.7f);
    CHECK(gtr->h == a);
    g.terrainGenerate(gt, 4, 0.7f);
    CHECK(gtr->h != a);
    CHECK(!g.terrainGenerate(9999, 1, 1));
    // damaged data: wrong length -> flat terrain, never a crash
    Engine bad;
    CHECK(bad.deserialize("HIND_SCENE\t2\nG\t1\t0\t1\t0,0,0\t0,0,0\t1,1,1\tT\tUntagged\nC\t1\tTerrain\tresolution=1\t_h=ffff00\t_l=012\n", false));
    CHECK(bad.find(1)->terrain()->h.size() == 65 * 65 && bad.find(1)->terrain()->h[100] == 0);
    CHECK(bad.deserialize("HIND_SCENE\t2\nG\t1\t0\t1\t0,0,0\t0,0,0\t1,1,1\tT\tUntagged\nC\t1\tTerrain\tresolution=2\n", false));
    CHECK(bad.find(1)->terrain()->h.size() == 129 * 129);
    // vertex data: flat terrain has up normals, a slope tilts them; 11 floats per vertex
    std::vector<float> vtx;
    Terrain flat;
    flat.fillVertices(vtx);
    CHECK(vtx.size() == 65 * 65 * 11 && std::fabs(vtx[4] - 1) < 1e-5);
    for (int z = 0; z <= 64; z++) for (int x = 0; x <= 64; x++) flat.h[(size_t)z * 65 + (size_t)x] = (uint16_t)(x * 1000);
    flat.fillVertices(vtx);
    size_t mid2 = ((size_t)32 * 65 + 32) * 11;
    CHECK(vtx[mid2 + 3] < -0.1f && vtx[mid2 + 4] > 0 && vtx[mid2 + 4] < 1);
}

static void testTerrainInPlay() {
    SECTION("terrain: pick, player, bodies");
    Engine e;
    e.onSurfaceChanged(800, 450);
    int t = e.addObject(T_TERRAIN, "T");
    Terrain* tr = e.find(t)->terrain();
    for (int z = 0; z <= 64; z++) for (int x = 0; x <= 64; x++) tr->h[(size_t)z * 65 + (size_t)x] = (uint16_t)(65535.0f * 0.2f);   // plateau at 3 m
    tr->version++;
    e.select(t);
    e.yaw = 0; e.pitch = 50; e.dist = 20; e.target = V3(0, 3, 0);
    // brush needs the toggle; the ray finds the plateau, not the y = 0 plane
    CHECK(!e.terrainBrushScreen(400, 225));
    e.setBrush(true, 4, 2.0f, 1.0f, 2);
    CHECK(e.terrainBrushScreen(400, 225));
    CHECK_NEAR(e.brushHit.y, 3.0, 0.05);
    CHECK(vlen(V3(e.brushHit.x, 0, e.brushHit.z)) < 0.5f);
    e.setBrush(false, 4, 2.0f, 1.0f, 2);
    CHECK(!e.terrainBrushScreen(400, 225));
    // picking: the terrain is selectable, but an object standing on it wins when it is in front
    e.select(-1);
    int cube = e.addObject(T_CUBE, "OnHill");
    e.find(cube)->pos = V3(0, 3.5f, 0); e.touch();
    V3 eye, f, r, u; e.camBasis(eye, f, r, u);
    V3 w = V3(0, 3.5f, 0), dd = w - eye;
    float th = std::tan(e.fov * kDeg * 0.5f), asp = 800.f / 450.f, zc = dot(dd, f);
    float sx = (dot(dd, r) / (zc * th * asp) + 1) * 0.5f * 800, sy = (1 - dot(dd, u) / (zc * th)) * 0.5f * 450;
    CHECK(e.pick(sx, sy) == cube);
    int terrainHits = 0;
    for (float px = 40; px < 760; px += 60) for (float py = 60; py < 420; py += 60) if (e.pick(px, py) == t) terrainHits++;
    CHECK(terrainHits > 5);
    e.removeObject(cube);
    // the player stands on the plateau and keeps its height while walking
    e.setPlay(true);
    e.ppos = V3(0, 10, 0); e.pyaw = 0; e.moveInput(0, 0);
    runSteps(e, 120);
    CHECK_NEAR(e.ppos.y, 3.0, 0.05);
    e.moveInput(0, 1);
    runSteps(e, 60);
    CHECK_NEAR(e.ppos.y, 3.0, 0.05);
    e.ppos = V3(40, 10, 0);                          // outside the terrain: back to the y = 0 ground
    e.moveInput(0, 0);
    runSteps(e, 120);
    CHECK_NEAR(e.ppos.y, 0.0, 0.05);
    e.setPlay(false);
    // rigid bodies come to rest on the terrain
    int b = e.addObject(T_CUBE, "Ball");
    e.find(b)->pos = V3(2, 9, 2); e.touch();
    e.addComponent(b, "Rigidbody");
    e.find(b)->rigid()->bounciness = 0;
    e.setPlay(true);
    runSteps(e, 300);
    CHECK_NEAR(wpos(e, b).y, 3.5, 0.05);
    e.setPlay(false);
}

static void testParticles() {
    SECTION("particles");
    Engine e;
    int id = e.addPreset("fire");
    CHECK(id > 0 && e.find(id)->particles() && e.typeCode(id) == T_EMPTY);
    CHECK(e.addPreset("nonsense") == -1 && e.count() == 1);
    ParticleSystem* ps = e.find(id)->particles();
    CHECK(ps->additive && ps->rate > 10);
    CHECK(contains(e.describe(id), "COMP\t1\tParticleSystem\t1"));
    CHECK(contains(e.describe(id), "P\tadditive\tb\t1"));
    e.find(id)->pos = V3(0, 1, 0); e.touch();
    ps->rate = 40; ps->lifetime = 1.0f; ps->speed = 2; ps->spread = 0; ps->gravity = 0; ps->drag = 0; ps->maxParticles = 1000;
    for (int i = 0; i < 30; i++) e.updateParticles(1.0f / 60);              // 0.5 s
    CHECK(ps->ps.size() >= 17 && ps->ps.size() <= 23);                      // 40/s * 0.5 s = 20
    float maxY = 0;
    for (auto& p : ps->ps) maxY = std::max(maxY, p.pos.y);
    CHECK(maxY > 1.0f + 0.7f && maxY < 1.0f + 1.3f);                        // moved ~2 m/s * <=0.5 s straight up (spread 0)
    for (int i = 0; i < 120; i++) e.updateParticles(1.0f / 60);
    CHECK(ps->ps.size() >= 36 && ps->ps.size() <= 44);                      // steady state: rate * lifetime
    for (auto& p : ps->ps) CHECK(p.age < p.life);
    // cap: engine-wide cap and per system limit
    e.particleCap = 10;
    for (int i = 0; i < 60; i++) e.updateParticles(1.0f / 60);
    CHECK(ps->ps.size() <= 10);
    e.particleCap = 2000;
    ps->maxParticles = 5;
    for (int i = 0; i < 60; i++) e.updateParticles(1.0f / 60);
    CHECK(ps->ps.size() <= 5);
    ps->maxParticles = 1000;
    // direction follows the emitter; gravity sign; drag
    e.find(id)->rot = V3(90, 0, 0); e.touch();
    ps->ps.clear(); ps->accum = 0;
    for (int i = 0; i < 20; i++) e.updateParticles(1.0f / 60);
    float z = 0, y = 0;
    for (auto& p : ps->ps) { z += p.vel.z; y += p.vel.y; }
    CHECK(z > 0 && std::fabs(y) < 0.01f * z);                               // Rx(90) turns +Y into +Z
    e.find(id)->rot = V3(0, 0, 0); e.touch();
    ps->gravity = 20.0f; ps->ps.clear();
    for (int i = 0; i < 90; i++) e.updateParticles(1.0f / 60);
    float vy = 0;
    for (auto& p : ps->ps) vy += p.vel.y;
    CHECK(vy / (float)ps->ps.size() < 0);                                   // positive gravity pulls down
    ps->gravity = -5.0f; ps->drag = 5.0f; ps->ps.clear();
    for (int i = 0; i < 120; i++) e.updateParticles(1.0f / 60);
    float vmax = 0;
    for (auto& p : ps->ps) vmax = std::max(vmax, vlen(p.vel));
    CHECK(vmax < 2.2f);                                                      // drag limits the speed
    // one-shot, inactive, play-on-start
    ps->gravity = 0; ps->drag = 0; ps->loop = false; ps->duration = 0.5f; ps->ps.clear(); ps->time = 0; ps->accum = 0;
    for (int i = 0; i < 300; i++) e.updateParticles(1.0f / 60);
    CHECK(ps->ps.empty());                                                  // emitted for 0.5 s only, all dead after 5 s
    ps->loop = true; ps->ps.clear();
    e.setActive(id, false);
    for (int i = 0; i < 30; i++) e.updateParticles(1.0f / 60);
    CHECK(ps->ps.empty());
    e.setActive(id, true);
    ps->playOnStart = false;
    e.setPlay(true);
    for (int i = 0; i < 30; i++) e.updateParticles(1.0f / 60);
    CHECK(e.particleCount() == 0);
    e.setPlay(false);
    // save / clone keep settings but never the runtime particles
    for (int i = 0; i < 30; i++) e.updateParticles(1.0f / 60);
    std::string sc = e.serialize();
    CHECK(!contains(sc, "age"));
    Engine f;
    CHECK(f.deserialize(sc, false));
    CHECK(f.particleCount() == 0 && f.find(id)->particles()->rate == 40 && f.serialize() == sc);
    e.select(id);
    int dup = e.duplicateSelected();
    CHECK(dup > 0 && e.find(dup)->particles()->ps.empty());
    for (const char* name : {"smoke", "sparks"}) {
        int pid = e.addPreset(name);
        CHECK(pid > 0 && !e.find(pid)->particles()->additive == (std::string(name) == "smoke"));
    }
    CHECK(e.setProp(id, 1, "startColor", "0,1,0") && e.find(id)->particles()->startColor.y == 1.0f);
    CHECK(e.setProp(id, 1, "maxParticles", "77.8") && e.find(id)->particles()->maxParticles == 77);
}

int g_fail = 0, g_pass = 0;
void runLogicTests() {
    testMath();
    testHierarchy();
    testPickAndDrag();
    testSceneIO();
    testPrefab();
    testInspector();
    testPlay();
    testEnvironment();
    testHostileScenes();
    testPhysics();
    testAnimator();
    testAudio();
    testTerrain();
    testTerrainInPlay();
    testParticles();
}
