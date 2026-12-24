// Fuzz / robustness test: random and mutated inputs must never crash, hang or corrupt memory (build with -fsanitize=address,undefined).
#include "Engine.h"
#include "ScriptHost.h"
#include "TextShaping.h"
#include <cstdio>
#include <cstdlib>
#include <random>
#include <string>
#include <vector>
#include <chrono>

static std::mt19937 rng(12345);
static int R(int n) { return n <= 0 ? 0 : (int)(rng() % (unsigned)n); }

static std::string mutate(const std::string& base) {
    std::string s = base;
    int n = 1 + R(8);
    for (int i = 0; i < n && !s.empty(); i++) {
        size_t p = (size_t)R((int)s.size());
        switch (R(8)) {
            case 0: s[p] = (char)R(256); break;
            case 1: s.erase(p, (size_t)(1 + R(20))); break;
            case 2: s.insert(p, std::string((size_t)(1 + R(6)), (char)R(256))); break;
            case 3: { size_t q = (size_t)R((int)s.size()); s.insert(p, s.substr(q, (size_t)(1 + R(30)))); break; }
            case 4: s.insert(p, "\t"); break;
            case 5: s.insert(p, "\n"); break;
            case 6: s.insert(p, "-999999999999"); break;
            case 7: s.insert(p, "nan"); break;
        }
    }
    return s;
}

static const char* kScene =
    "HIND_SCENE\t2\nCAM\t35\t25\t12\t0\t0.5\t0\nENV\tskyTop=0.1,0.2,0.3\texposure=1.2\tcamera2D=1\n"
    "G\t1\t0\t1\t0,0.5,0\t0,0,0\t1,1,1\tCube\tUntagged\nC\t1\tMeshRenderer\tmesh=0\tcolor=1,0.5,0\nC\t1\tBoxCollider\nC\t1\tRigidbody\tmass=2\n"
    "G\t2\t1\t1\t1,0,0\t10,20,30\t2,2,2\tChild%2C\tTag\nC\t2\tLight\tkind=1\tangle=40\nC\t2\tAnimator\t_keys=0 0 0 0 0 0 0 1 1 1|1 5 0 0 0 90 0 1 1 1\nC\t2\tSpriteRenderer\timage=a.png\n"
    "G\t3\t0\t1\t0,0,0\t0,0,0\t1,1,1\tUI\tUntagged\nC\t3\tUIElement\tkind=2\ttext=%D9%85%D8%B1%D8%AD%D8%A8%D8%A7\tonClick=scene:X\n"
    "G\t4\t0\t1\t0,0,0\t0,0,0\t1,1,1\tFx\tUntagged\nC\t4\tParticleSystem\trate=500\nC\t4\tNavAgent\ttarget=Cube\nC\t4\tAudioSource\tclip=x.wav\nC\t4\tPlayerController\n"
    "G\t5\t0\t1\t0,0,0\t0,0,0\t1,1,1\tT\tUntagged\nC\t5\tTerrain\tresolution=0\t_h=00ff\t_l=0123\n";

int main() {
    auto t0 = std::chrono::steady_clock::now();
    int runs = 0;
    // ---- scene files
    for (int it = 0; it < 4000; it++) {
        Engine e;
        e.onSurfaceChanged(320, 200);
        std::string sc = mutate(kScene);
        if (e.deserialize(sc, true)) {
            e.tree(); e.names(); e.serialize();
            for (auto& o : e.objs) e.describe(o.id);
            e.select(e.objs.empty() ? -1 : e.objs[(size_t)R((int)e.objs.size())].id);
            if (R(3) == 0) e.duplicateSelected();
            if (R(3) == 0) e.removeSelected();
            if (R(2) == 0 && !e.objs.empty()) e.setParent(e.objs[0].id, e.objs.back().id);
            e.setPlay(true);
            e.moveInput((float)R(3) - 1, (float)R(3) - 1);
            for (int k = 0; k < 20; k++) { e.updatePlay(1.0f / 60); e.updateParticles(1.0f / 60); }
            e.pick((float)R(320), (float)R(200));
            e.uiTouch((float)R(320), (float)R(200), 0); e.uiTouch((float)R(320), (float)R(200), 2);
            e.audioState();
            e.setPlay(false);
            e.serialize();
        }
        runs++;
    }
    // ---- prefabs
    for (int it = 0; it < 2000; it++) { Engine e; std::string pf = "HIND_PREFAB\t1\n" + std::string(kScene).substr(std::string(kScene).find("G\t1")); e.instantiatePrefab(mutate(pf)); e.tree(); e.serialize(); runs++; }
    // ---- property setters with random keys / values on every component
    {
        Engine e;
        const char* comps[] = {"MeshRenderer", "ModelRenderer", "Light", "BoxCollider", "PlayerController", "Rigidbody", "Animator", "AudioSource", "Script", "NavAgent", "Terrain", "ParticleSystem", "SpriteRenderer", "UIElement"};
        int id = e.addObject(T_EMPTY, "X");
        for (auto c : comps) e.addComponent(id, c);
        std::string d = e.describe(id);
        std::vector<std::string> keys;
        size_t pos = 0;
        while ((pos = d.find("\nP\t", pos)) != std::string::npos) { pos += 3; keys.push_back(d.substr(pos, d.find('\t', pos) - pos)); }
        const char* vals[] = {"", "0", "-1", "1e39", "nan", "inf", "1,2", "1,2,3", "a,b,c", "9999999999999999999", "%", "\xff\xfe", "true", "\t", "x=y", "1,2,3,4,5"};
        for (int it = 0; it < 40000; it++) {
            std::string v = R(3) == 0 ? mutate("0.5,0.5,0.5") : vals[R(16)];
            e.setProp(id, R(20) - 2, keys[(size_t)R((int)keys.size())], v);
            e.setEnvProp(keys[(size_t)R((int)keys.size())], v);
            runs++;
        }
        for (int it = 0; it < 200; it++) { e.setPlay(true); for (int k = 0; k < 5; k++) e.updatePlay(0.016f); e.setPlay(false); }
        e.serialize();
    }
    // ---- text shaping + font
    for (int it = 0; it < 30000; it++) {
        std::string s;
        int n = R(40);
        for (int i = 0; i < n; i++) { int k = R(6); if (k == 0) s += (char)R(256); else if (k == 1) s += "\xD8\xA7"; else if (k == 2) s += "\xD9\x84"; else if (k == 3) s += (char)('a' + R(26)); else if (k == 4) s += " "; else s += "\xD9\x8E"; }
        std::vector<uint32_t> v = shapeForDisplay(s);
        (void)v;
        runs++;
    }
    // ---- Lua static check
    for (int it = 0; it < 3000; it++) { std::string src = mutate("function onUpdate(dt) local x = {1,2,3}; for i=1,3 do self:translate(i,0,0) end if x[1] then log('a') end end"); ScriptHost::check(src, "f.lua"); runs++; }
    double secs = std::chrono::duration<double>(std::chrono::steady_clock::now() - t0).count();
    std::printf("fuzz: %d runs in %.1f s - no crash\n", runs, secs);
    return 0;
}
