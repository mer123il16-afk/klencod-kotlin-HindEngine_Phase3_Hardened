// HIND ENGINE - terrain queries, ray casting and the sculpt / paint brush. No GL here: unit-tested on a PC.
#include "Engine.h"
#include <algorithm>
#include <cmath>

float Engine::terrainHeightAt(float wx, float wz, bool* found) const {
    ensureWorld();
    float best = -1e30f;
    bool any = false;
    for (size_t i = 0; i < objs.size(); i++) {
        const Terrain* t = objs[i].terrain();
        if (!t || !live[i]) continue;
        M4 inv = affineInverse(world[i]);
        V3 l = xformPoint(inv, V3(wx, world[i].m[13], wz));
        float h;
        if (!t->sample(l.x, l.z, h)) continue;
        V3 w = xformPoint(world[i], V3(l.x, h, l.z));
        best = std::max(best, w.y);
        any = true;
    }
    if (found) *found = any;
    return any ? best : 0.0f;
}

// March the ray through the terrain's bounding box and refine the first crossing of the height field.
bool Engine::rayTerrain(size_t i, const V3& ro, const V3& rd, float& tOut) const {
    ensureWorld();
    const Terrain* tr = objs[i].terrain();
    if (!tr) return false;
    M4 inv = affineInverse(world[i]);
    V3 p = xformPoint(inv, ro), d = xformDir(inv, rd);
    const float hx = tr->sizeX * 0.5f, hz = tr->sizeZ * 0.5f, hy = tr->maxHeight * 0.5f + 0.001f, cy = tr->maxHeight * 0.5f;
    float po[3] = {p.x, p.y - cy, p.z}, dd[3] = {d.x, d.y, d.z}, hh[3] = {hx, hy, hz};
    float t0 = 0.0f, t1 = 1e30f;
    for (int k = 0; k < 3; k++) {
        if (std::fabs(dd[k]) < 1e-9f) { if (po[k] < -hh[k] || po[k] > hh[k]) return false; }
        else {
            float a = (-hh[k] - po[k]) / dd[k], b = (hh[k] - po[k]) / dd[k];
            if (a > b) std::swap(a, b);
            t0 = std::max(t0, a); t1 = std::min(t1, b);
            if (t0 > t1) return false;
        }
    }
    auto above = [&](float t, float& gap) {
        float lx = p.x + d.x * t, ly = p.y + d.y * t, lz = p.z + d.z * t, h = 0;
        if (!tr->sample(lx, lz, h)) { gap = 1e9f; return true; }
        gap = ly - h;
        return gap > 0;
    };
    float dl = std::max(1e-6f, vlen(d));
    float step = std::min(tr->sizeX, tr->sizeZ) / (float)tr->curN * 0.5f / dl;
    float gap, t = t0;
    if (!above(t, gap)) { tOut = t; return true; }
    float prev = t;
    for (t = t0 + step; t <= t1 + step; t += step) {
        float tc = std::min(t, t1);
        if (!above(tc, gap)) {
            float a = prev, b = tc;
            for (int k = 0; k < 12; k++) { float m = 0.5f * (a + b); float g; if (above(m, g)) a = m; else b = m; }
            tOut = 0.5f * (a + b);
            return true;
        }
        prev = tc;
        if (tc >= t1) break;
    }
    return false;
}

bool Engine::terrainBrushAt(int id, const V3& wh) {
    int i = indexOf(id);
    if (i < 0) return false;
    Terrain* tr = objs[(size_t)i].terrain();
    if (!tr) return false;
    M4 inv = affineInverse(world[(size_t)i]);
    V3 l = xformPoint(inv, wh);
    float scaleXZ = std::max(1e-3f, vlen(V3(world[(size_t)i].m[0], world[(size_t)i].m[1], world[(size_t)i].m[2])));
    float r = std::max(0.05f, brushRadius / scaleXZ);
    int N = tr->curN, w = N + 1;
    float dx = tr->sizeX / (float)N, dz = tr->sizeZ / (float)N;
    int x0 = std::max(0, (int)std::floor((l.x - r + tr->sizeX * 0.5f) / dx)), x1 = std::min(N, (int)std::ceil((l.x + r + tr->sizeX * 0.5f) / dx));
    int z0 = std::max(0, (int)std::floor((l.z - r + tr->sizeZ * 0.5f) / dz)), z1 = std::min(N, (int)std::ceil((l.z + r + tr->sizeZ * 0.5f) / dz));
    float centerH = 0;
    tr->sample(l.x, l.z, centerH);
    bool changed = false;
    std::vector<uint16_t> src = tr->h;                    // smoothing reads the pre-edit heights
    for (int z = z0; z <= z1; z++)
        for (int x = x0; x <= x1; x++) {
            float vx = -tr->sizeX * 0.5f + (float)x * dx, vz = -tr->sizeZ * 0.5f + (float)z * dz;
            float dist = std::sqrt((vx - l.x) * (vx - l.x) + (vz - l.z) * (vz - l.z));
            if (dist > r) continue;
            float f = 1.0f - dist / r;
            f = f * f * (3.0f - 2.0f * f);
            size_t idx = (size_t)z * (size_t)w + (size_t)x;
            float hn = (float)src[idx] / 65535.0f;
            float st = std::max(0.0f, std::min(1.0f, brushStrength));
            if (brushMode == 0) hn += st * 0.01f * f;
            else if (brushMode == 1) hn -= st * 0.01f * f;
            else if (brushMode == 2) {
                auto g = [&](int ix, int iz) { ix = std::max(0, std::min(N, ix)); iz = std::max(0, std::min(N, iz)); return (float)src[(size_t)iz * (size_t)w + (size_t)ix] / 65535.0f; };
                float avg = (g(x - 1, z) + g(x + 1, z) + g(x, z - 1) + g(x, z + 1) + hn) / 5.0f;
                hn += (avg - hn) * std::min(1.0f, f * st);
            } else if (brushMode == 3) hn += (centerH / tr->maxHeight - hn) * std::min(1.0f, f * st * 0.5f);
            else if (brushMode == 4) { if (f > 0.3f) { uint8_t nl = (uint8_t)std::max(0, std::min(3, brushLayer)); if (tr->layer[idx] != nl) { tr->layer[idx] = nl; changed = true; } } continue; }
            hn = std::max(0.0f, std::min(1.0f, hn));
            uint16_t nv = (uint16_t)(hn * 65535.0f + 0.5f);
            if (nv != tr->h[idx]) { tr->h[idx] = nv; changed = true; }
        }
    if (changed) tr->version++;
    brushHit = wh;
    brushHitValid = true;
    return true;
}

bool Engine::terrainBrushScreen(float x, float y) {
    if (!brushOn || play) return false;
    int si = indexOf(sel);
    if (si < 0 || !objs[(size_t)si].terrain()) return false;
    V3 o, d;
    float t;
    if (!rayFromScreen(x, y, o, d) || !rayTerrain((size_t)si, o, d, t)) { brushHitValid = false; return false; }
    return terrainBrushAt(sel, o + d * t);
}

static float hash2(int x, int z, int seed) {
    uint32_t h = (uint32_t)x * 374761393u + (uint32_t)z * 668265263u + (uint32_t)seed * 2246822519u;
    h = (h ^ (h >> 13)) * 1274126177u;
    return (float)((h ^ (h >> 16)) & 0xFFFFFF) / 16777215.0f;
}
static float vnoise(float x, float z, int seed) {
    int xi = (int)std::floor(x), zi = (int)std::floor(z);
    float tx = x - (float)xi, tz = z - (float)zi;
    tx = tx * tx * (3 - 2 * tx); tz = tz * tz * (3 - 2 * tz);
    float a = hash2(xi, zi, seed), b = hash2(xi + 1, zi, seed), c = hash2(xi, zi + 1, seed), d = hash2(xi + 1, zi + 1, seed);
    return (a * (1 - tx) + b * tx) * (1 - tz) + (c * (1 - tx) + d * tx) * tz;
}

bool Engine::terrainGenerate(int id, int seed, float amplitude) {
    GameObject* o = find(id);
    if (!o || !o->terrain()) return false;
    Terrain* tr = o->terrain();
    int N = tr->curN, w = N + 1;
    amplitude = std::max(0.0f, std::min(1.0f, amplitude));
    for (int z = 0; z <= N; z++)
        for (int x = 0; x <= N; x++) {
            float fx = (float)x / (float)N * 4.0f, fz = (float)z / (float)N * 4.0f, a = 1.0f, sum = 0, norm = 0;
            for (int oct = 0; oct < 4; oct++) { sum += vnoise(fx, fz, seed + oct) * a; norm += a; fx *= 2; fz *= 2; a *= 0.5f; }
            float hn = std::max(0.0f, std::min(1.0f, (sum / norm) * amplitude));
            size_t idx = (size_t)z * (size_t)w + (size_t)x;
            tr->h[idx] = (uint16_t)(hn * 65535.0f + 0.5f);
            float rel = amplitude > 1e-4f ? hn / amplitude : 0.0f;
            tr->layer[idx] = rel < 0.30f ? 3 : (rel < 0.62f ? 0 : (rel < 0.8f ? 1 : 2));
        }
    tr->version++;
    return true;
}
