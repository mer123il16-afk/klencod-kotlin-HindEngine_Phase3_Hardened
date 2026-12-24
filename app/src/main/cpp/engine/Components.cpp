// HIND ENGINE - component property descriptions and factory.
#include "Components.h"
#include <sstream>
#include <algorithm>
#include <cstdio>
#include <cstdlib>

const char* meshNames() { return "Cube,Sphere,Plane,Cylinder,Cone"; }

void MeshRenderer::visit(PropVisitor& v) {
    v.e("mesh", mesh, "Cube,Sphere,Plane,Cylinder,Cone");
    v.c("color", color);
    v.f("metallic", metallic, 0.0f, 1.0f);
    v.f("roughness", roughness, 0.0f, 1.0f);
    v.b("castShadow", castShadow);
}

void ModelRenderer::visit(PropVisitor& v) {
    v.s("asset", asset, true);
    v.c("tint", tint);
    v.f("metallic", metallic, 0.0f, 1.0f);
    v.f("roughness", roughness, 0.0f, 1.0f);
    v.b("castShadow", castShadow);
}

void Light::visit(PropVisitor& v) {
    v.e("kind", kind, "Point,Spot,Sun");
    v.c("color", color);
    v.f("intensity", intensity, 0.0f, 100.0f);
    v.f("range", range, 0.1f, 500.0f);
    v.f("angle", angle, 1.0f, 89.0f);
}

void BoxCollider::visit(PropVisitor& v) {
    v.b("enabled", enabled);
    v.b("autoFit", autoFit);
    v.v3("center", center);
    v.v3("size", size);
}

void PlayerController::visit(PropVisitor& v) {
    v.f("speed", speed, 0.1f, 50.0f);
    v.f("jumpSpeed", jumpSpeed, 0.0f, 50.0f);
    v.f("gravity", gravity, 0.1f, 100.0f);
    v.f("eyeHeight", eyeHeight, 0.2f, 5.0f);
    v.f("radius", radius, 0.05f, 3.0f);
    v.f("height", height, 0.3f, 6.0f);
}

void Rigidbody::visit(PropVisitor& v) {
    v.f("mass", mass, 0.01f, 1000.0f);
    v.b("useGravity", useGravity);
    v.b("isKinematic", isKinematic);
    v.f("drag", drag, 0.0f, 10.0f);
    v.f("bounciness", bounciness, 0.0f, 1.0f);
    v.f("friction", friction, 0.0f, 1.0f);
}

std::string Animator::encode() const {
    std::string out;
    char b[200];
    for (size_t i = 0; i < keys.size(); i++) {
        const Key& k = keys[i];
        std::snprintf(b, sizeof b, "%.5g %.7g %.7g %.7g %.7g %.7g %.7g %.7g %.7g %.7g", k.t, k.pos.x, k.pos.y, k.pos.z, k.rot.x, k.rot.y, k.rot.z, k.scl.x, k.scl.y, k.scl.z);
        if (i) out += '|';
        out += b;
    }
    return out;
}

void Animator::decode(const std::string& s) {
    keys.clear();
    std::istringstream in(s);
    std::string part;
    while (std::getline(in, part, '|')) {
        Key k;
        float f[10];
        int n = std::sscanf(part.c_str(), "%f %f %f %f %f %f %f %f %f %f", &f[0], &f[1], &f[2], &f[3], &f[4], &f[5], &f[6], &f[7], &f[8], &f[9]);
        if (n != 10) continue;
        bool finite = true;
        for (float x : f) if (!(x == x) || x > 1e12f || x < -1e12f) finite = false;
        if (!finite || f[0] < 0) continue;
        k.t = f[0]; k.pos = V3(f[1], f[2], f[3]); k.rot = V3(f[4], f[5], f[6]);
        k.scl = V3(std::max(0.001f, f[7]), std::max(0.001f, f[8]), std::max(0.001f, f[9]));
        addKey(k);
    }
}

void Animator::addKey(const Key& k) {
    for (auto& e : keys) if (std::fabs(e.t - k.t) < 1e-3f) { e = k; e.t = k.t; return; }
    keys.push_back(k);
    std::sort(keys.begin(), keys.end(), [](const Key& a, const Key& b) { return a.t < b.t; });
}

void Animator::sample(float t, V3& pos, V3& rot, V3& scl) const {
    if (keys.empty()) return;
    if (t <= keys.front().t || keys.size() == 1) { pos = keys.front().pos; rot = keys.front().rot; scl = keys.front().scl; return; }
    if (t >= keys.back().t) { pos = keys.back().pos; rot = keys.back().rot; scl = keys.back().scl; return; }
    size_t i = 1;
    while (i < keys.size() && keys[i].t < t) i++;
    const Key &a = keys[i - 1], &b = keys[i];
    float u = (t - a.t) / std::max(1e-6f, b.t - a.t);
    pos = a.pos + (b.pos - a.pos) * u;
    rot = a.rot + (b.rot - a.rot) * u;
    scl = a.scl + (b.scl - a.scl) * u;
}

void Animator::visit(PropVisitor& v) {
    v.b("loop", loop);
    v.b("pingPong", pingPong);
    v.b("playOnStart", playOnStart);
    v.f("speed", speed, 0.05f, 10.0f);
    char info[64];
    std::snprintf(info, sizeof info, "%d keys / %.2f s", (int)keys.size(), duration());
    std::string shown = info;
    v.s("keys", shown, true);
    std::string data = encode();               // hidden property ("_" prefix): the real data, saved with the scene
    std::string before = data;
    v.s("_keys", data, true);
    if (data != before) decode(data);
}

void AudioSource::visit(PropVisitor& v) {
    v.s("clip", clip, false);
    v.f("volume", volume, 0.0f, 1.0f);
    v.b("loop", loop);
    v.b("playOnStart", playOnStart);
    v.b("spatial", spatial);
    v.f("minDistance", minDistance, 0.1f, 100.0f);
    v.f("maxDistance", maxDistance, 1.0f, 500.0f);
}

void Script::visit(PropVisitor& v) { v.s("file", file, false); }

void NavAgent::visit(PropVisitor& v) {
    v.b("enabled", enabled);
    v.s("target", target, false);
    v.f("speed", speed, 0.1f, 30.0f);
    v.f("stoppingDistance", stoppingDistance, 0.05f, 20.0f);
    v.f("radius", radius, 0.05f, 3.0f);
}

// ------------------------------------------------------------ Terrain
void Terrain::ensure() {
    curN = n();
    size_t cnt = (size_t)(curN + 1) * (size_t)(curN + 1);
    if (h.size() != cnt) h.assign(cnt, 0);
    if (layer.size() != cnt) layer.assign(cnt, 0);
}

float Terrain::at(int ix, int iz) const {
    int w = curN + 1;
    ix = std::max(0, std::min(curN, ix)); iz = std::max(0, std::min(curN, iz));
    return (float)h[(size_t)iz * (size_t)w + (size_t)ix] / 65535.0f * maxHeight;
}

bool Terrain::sample(float lx, float lz, float& out) const {
    float fx = (lx + sizeX * 0.5f) / sizeX * (float)curN, fz = (lz + sizeZ * 0.5f) / sizeZ * (float)curN;
    if (!(fx >= 0) || !(fz >= 0) || fx > (float)curN || fz > (float)curN) return false;
    int x0 = std::min(curN - 1, (int)fx), z0 = std::min(curN - 1, (int)fz);
    float tx = fx - (float)x0, tz = fz - (float)z0;
    float a = at(x0, z0), b = at(x0 + 1, z0), c = at(x0, z0 + 1), d = at(x0 + 1, z0 + 1);
    out = (a * (1 - tx) + b * tx) * (1 - tz) + (c * (1 - tx) + d * tx) * tz;
    return true;
}

void Terrain::resample(int oldN) {
    if (oldN < 1 || h.size() != (size_t)(oldN + 1) * (size_t)(oldN + 1)) { ensure(); return; }
    std::vector<uint16_t> oh = h;
    std::vector<uint8_t> ol = layer;
    int nn = n();
    h.assign((size_t)(nn + 1) * (size_t)(nn + 1), 0);
    layer.assign(h.size(), 0);
    for (int z = 0; z <= nn; z++)
        for (int x = 0; x <= nn; x++) {
            float fx = (float)x / (float)nn * (float)oldN, fz = (float)z / (float)nn * (float)oldN;
            int x0 = std::min(oldN - 1, (int)fx), z0 = std::min(oldN - 1, (int)fz);
            float tx = fx - (float)x0, tz = fz - (float)z0;
            auto g = [&](int ix, int iz) { return (float)oh[(size_t)iz * (size_t)(oldN + 1) + (size_t)ix]; };
            float v = (g(x0, z0) * (1 - tx) + g(x0 + 1, z0) * tx) * (1 - tz) + (g(x0, z0 + 1) * (1 - tx) + g(x0 + 1, z0 + 1) * tx) * tz;
            h[(size_t)z * (size_t)(nn + 1) + (size_t)x] = (uint16_t)std::max(0.0f, std::min(65535.0f, v + 0.5f));
            layer[(size_t)z * (size_t)(nn + 1) + (size_t)x] = ol[(size_t)std::min(oldN, (int)(fz + 0.5f)) * (size_t)(oldN + 1) + (size_t)std::min(oldN, (int)(fx + 0.5f))];
        }
    curN = nn;
}

std::string Terrain::encodeH() const {
    static const char* hx = "0123456789abcdef";
    std::string s;
    s.reserve(h.size() * 4);
    for (uint16_t v : h) { s += hx[(v >> 12) & 15]; s += hx[(v >> 8) & 15]; s += hx[(v >> 4) & 15]; s += hx[v & 15]; }
    return s;
}

std::string Terrain::encodeL() const {
    std::string s;
    s.reserve(layer.size());
    for (uint8_t v : layer) s += (char)('0' + (v & 3));
    return s;
}

void Terrain::decode(const std::string& hs, const std::string& ls) {
    size_t cnt = (size_t)(n() + 1) * (size_t)(n() + 1);
    auto hv = [](char ch) { return ch >= '0' && ch <= '9' ? ch - '0' : (ch >= 'a' && ch <= 'f' ? ch - 'a' + 10 : (ch >= 'A' && ch <= 'F' ? ch - 'A' + 10 : 0)); };
    if (hs.size() != cnt * 4 || ls.size() != cnt) { ensure(); return; }     // wrong size (damaged file): flat terrain
    h.assign(cnt, 0);
    layer.assign(cnt, 0);
    for (size_t i = 0; i < cnt; i++) {
        h[i] = (uint16_t)((hv(hs[i * 4]) << 12) | (hv(hs[i * 4 + 1]) << 8) | (hv(hs[i * 4 + 2]) << 4) | hv(hs[i * 4 + 3]));
        layer[i] = (uint8_t)(std::max(0, std::min(3, ls[i] - '0')));
    }
    curN = n();
}

void Terrain::fillVertices(std::vector<float>& out) const {
    static const float pal[4][3] = {{0.28f, 0.50f, 0.20f}, {0.45f, 0.33f, 0.20f}, {0.50f, 0.50f, 0.52f}, {0.78f, 0.70f, 0.45f}};
    int N = curN, w = N + 1;
    float dx = sizeX / (float)N, dz = sizeZ / (float)N;
    out.assign((size_t)w * (size_t)w * 11, 0.0f);
    for (int z = 0; z <= N; z++)
        for (int x = 0; x <= N; x++) {
            float* o = &out[((size_t)z * (size_t)w + (size_t)x) * 11];
            float hl = at(x - 1, z), hr = at(x + 1, z), hd = at(x, z - 1), hu = at(x, z + 1);
            float nx = hl - hr, ny = 2.0f * std::min(dx, dz), nz = hd - hu;
            float len = std::sqrt(nx * nx + ny * ny + nz * nz);
            o[0] = -sizeX * 0.5f + (float)x * dx; o[1] = at(x, z); o[2] = -sizeZ * 0.5f + (float)z * dz;
            o[3] = nx / len; o[4] = ny / len; o[5] = nz / len;
            o[6] = (float)x / (float)N * 8.0f; o[7] = (float)z / (float)N * 8.0f;
            const float* c = pal[layer[(size_t)z * (size_t)w + (size_t)x] & 3];
            o[8] = c[0]; o[9] = c[1]; o[10] = c[2];
        }
}

void Terrain::visit(PropVisitor& v) {
    v.e("resolution", res, "32,64,128");
    v.f("sizeX", sizeX, 5.0f, 1000.0f);
    v.f("sizeZ", sizeZ, 5.0f, 1000.0f);
    v.f("maxHeight", maxHeight, 1.0f, 200.0f);
    v.f("roughness", roughness, 0.0f, 1.0f);
    if (!v.bulk()) return;
    std::string hs = encodeH(), ls = encodeL();
    const std::string h0 = hs, l0 = ls;
    v.s("_h", hs, true);
    v.s("_l", ls, true);
    if (hs != h0 || ls != l0) decode(hs, ls);
    else if (curN != n()) resample(curN);               // resolution loaded without data
}

// ------------------------------------------------------------ ParticleSystem
void ParticleSystem::visit(PropVisitor& v) {
    float mp = (float)maxParticles;
    v.f("maxParticles", mp, 1.0f, 5000.0f);
    maxParticles = (int)mp;
    v.f("rate", rate, 0.0f, 1000.0f);
    v.f("lifetime", lifetime, 0.05f, 30.0f);
    v.f("speed", speed, 0.0f, 100.0f);
    v.f("spread", spread, 0.0f, 180.0f);
    v.f("gravity", gravity, -50.0f, 50.0f);
    v.f("drag", drag, 0.0f, 20.0f);
    v.f("startSize", startSize, 0.005f, 20.0f);
    v.f("endSize", endSize, 0.0f, 20.0f);
    v.c("startColor", startColor);
    v.c("endColor", endColor);
    v.f("startAlpha", startAlpha, 0.0f, 1.0f);
    v.f("endAlpha", endAlpha, 0.0f, 1.0f);
    v.b("additive", additive);
    v.b("loop", loop);
    v.f("duration", duration, 0.1f, 60.0f);
    v.b("playOnStart", playOnStart);
}

std::unique_ptr<Component> makeComponent(const std::string& n) {
    if (n == "UIElement") return std::unique_ptr<Component>(new UIElement());
    if (n == "SpriteRenderer") return std::unique_ptr<Component>(new SpriteRenderer());
    if (n == "Terrain") return std::unique_ptr<Component>(new Terrain());
    if (n == "ParticleSystem") return std::unique_ptr<Component>(new ParticleSystem());
    if (n == "Script") return std::unique_ptr<Component>(new Script());
    if (n == "NavAgent") return std::unique_ptr<Component>(new NavAgent());
    if (n == "Rigidbody") return std::unique_ptr<Component>(new Rigidbody());
    if (n == "Animator") return std::unique_ptr<Component>(new Animator());
    if (n == "AudioSource") return std::unique_ptr<Component>(new AudioSource());
    if (n == "MeshRenderer") return std::unique_ptr<Component>(new MeshRenderer());
    if (n == "ModelRenderer") return std::unique_ptr<Component>(new ModelRenderer());
    if (n == "Light") return std::unique_ptr<Component>(new Light());
    if (n == "BoxCollider") return std::unique_ptr<Component>(new BoxCollider());
    if (n == "PlayerController") return std::unique_ptr<Component>(new PlayerController());
    return nullptr;
}

GameObject GameObject::clone() const {
    GameObject o;
    o.id = id; o.name = name; o.tag = tag; o.parent = parent; o.active = active;
    o.pos = pos; o.rot = rot; o.scl = scl;
    for (auto& c : comps) o.comps.push_back(c->clone());
    return o;
}

void SpriteRenderer::visit(PropVisitor& v) {
    v.s("image", image, false);
    v.c("color", color);
    v.f("alpha", alpha, 0.0f, 1.0f);
    v.f("pixelsPerUnit", pixelsPerUnit, 1.0f, 2000.0f);
    v.f("sortOrder", sortOrder, -100.0f, 100.0f);
    v.b("flipX", flipX);
    v.b("flipY", flipY);
    v.e("filter", filter, "Smooth,Pixel");
}

void UIElement::visit(PropVisitor& v) {
    v.e("kind", kind, "Panel,Text,Button");
    v.e("anchor", anchor, "TopLeft,Top,TopRight,Left,Center,Right,BottomLeft,Bottom,BottomRight,Stretch");
    v.f("x", x, -4000.0f, 4000.0f);
    v.f("y", y, -4000.0f, 4000.0f);
    v.f("w", w, 0.0f, 4000.0f);
    v.f("h", h, 0.0f, 4000.0f);
    v.c("color", color);
    v.f("alpha", alpha, 0.0f, 1.0f);
    v.s("text", text, false);
    v.f("fontSize", fontSize, 6.0f, 300.0f);
    v.c("textColor", textColor);
    v.e("align", align, "Left,Center,Right");
    v.f("fill", fill, 0.0f, 1.0f);
    v.s("onClick", onClick, false);
    v.b("interactable", interactable);
}

void Environment::visit(PropVisitor& v) {
    v.c("skyTop", skyTop);
    v.c("skyBottom", skyBottom);
    v.b("fog", fog);
    v.f("fogDensity", fogDensity, 0.0f, 0.2f);
    v.c("fogColor", fogColor);
    v.f("exposure", exposure, 0.2f, 4.0f);
    v.f("ambient", ambient, 0.0f, 3.0f);
    v.b("camera2D", camera2D);
    v.f("orthoSize", orthoSize, 0.5f, 200.0f);
    v.b("bloom", bloom);
    v.f("bloomThreshold", bloomThreshold, 0.0f, 1.0f);
    v.f("bloomIntensity", bloomIntensity, 0.0f, 2.0f);
}
