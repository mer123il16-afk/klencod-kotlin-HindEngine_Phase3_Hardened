// HIND ENGINE - particle simulation (CPU) and presets. Rendering is in Render.cpp.
#include "Engine.h"
#include <algorithm>
#include <cmath>

namespace {
float rnd(uint32_t& s) {                      // xorshift32 in [0,1)
    s ^= s << 13; s ^= s >> 17; s ^= s << 5;
    return (float)(s & 0xFFFFFF) / 16777216.0f;
}
}  // namespace

void Engine::updateParticles(float dt) {
    if (dt <= 0) return;
    if (dt > 0.1f) dt = 0.1f;
    ensureWorld();
    for (size_t i = 0; i < objs.size(); i++) {
        ParticleSystem* ps = objs[i].particles();
        if (!ps) continue;
        const bool active = live[i];
        // simulate the particles that exist
        const float damp = 1.0f / (1.0f + ps->drag * dt);
        for (size_t k = 0; k < ps->ps.size();) {
            auto& p = ps->ps[k];
            p.age += dt;
            if (p.age >= p.life) { p.pos = ps->ps.back().pos; p = ps->ps.back(); ps->ps.pop_back(); continue; }
            p.vel.y -= ps->gravity * dt;
            p.vel = p.vel * damp;
            p.pos = p.pos + p.vel * dt;
            k++;
        }
        if (!active || (play && !ps->playOnStart)) continue;
        const size_t cap = (size_t)std::max(1, std::min(ps->maxParticles, particleCap));
        while (ps->ps.size() > cap) ps->ps.pop_back();
        if (ps->loop || ps->time < ps->duration) ps->accum += ps->rate * dt;
        ps->time += dt;
        if (ps->accum > 1000) ps->accum = 1000;
        V3 origin = mtrans(world[i]);
        V3 axis = vnorm(xformDir(world[i], V3(0, 1, 0)));
        V3 pa = std::fabs(axis.y) > 0.9f ? V3(1, 0, 0) : V3(0, 1, 0);
        V3 u = vnorm(cross(axis, pa)), v = cross(axis, u);
        while (ps->accum >= 1.0f) {
            ps->accum -= 1.0f;
            if (ps->ps.size() >= cap) continue;
            float th = ps->spread * kDeg * std::sqrt(rnd(ps->rng)), ph = rnd(ps->rng) * 2.0f * kPi;
            V3 dir = axis * std::cos(th) + (u * std::cos(ph) + v * std::sin(ph)) * std::sin(th);
            float sp = ps->speed * (0.8f + 0.4f * rnd(ps->rng));
            ParticleSystem::P p;
            p.pos = origin; p.vel = dir * sp; p.age = 0; p.life = ps->lifetime * (0.8f + 0.4f * rnd(ps->rng));
            ps->ps.push_back(p);
        }
    }
}

int Engine::particleCount() const {
    int n = 0;
    for (auto& o : objs) if (const ParticleSystem* p = o.particles()) n += (int)p->ps.size();
    return n;
}

int Engine::addPreset(const std::string& name) {
    int id = addObject(T_EMPTY, name == "fire" ? "Fire" : name == "smoke" ? "Smoke" : name == "sparks" ? "Sparks" : "Particles");
    if (name != "fire" && name != "smoke" && name != "sparks") { removeObject(id); return -1; }
    GameObject* o = find(id);
    ParticleSystem* p = o->add(new ParticleSystem());
    if (name == "fire") {
        p->rate = 45; p->lifetime = 1.1f; p->speed = 1.6f; p->spread = 18; p->gravity = -0.6f; p->drag = 0.3f;
        p->startSize = 0.55f; p->endSize = 0.05f; p->startColor = V3(1.0f, 0.65f, 0.15f); p->endColor = V3(0.9f, 0.1f, 0.0f);
        p->startAlpha = 0.9f; p->endAlpha = 0.0f; p->additive = true;
    } else if (name == "smoke") {
        p->rate = 12; p->lifetime = 3.2f; p->speed = 0.7f; p->spread = 14; p->gravity = -0.12f; p->drag = 0.4f;
        p->startSize = 0.5f; p->endSize = 1.8f; p->startColor = V3(0.35f, 0.35f, 0.37f); p->endColor = V3(0.6f, 0.6f, 0.62f);
        p->startAlpha = 0.55f; p->endAlpha = 0.0f; p->additive = false; p->maxParticles = 200;
    } else {
        p->rate = 70; p->lifetime = 0.8f; p->speed = 5.5f; p->spread = 55; p->gravity = 9.0f;
        p->startSize = 0.09f; p->endSize = 0.02f; p->startColor = V3(1.0f, 0.9f, 0.35f); p->endColor = V3(1.0f, 0.4f, 0.05f);
        p->startAlpha = 1.0f; p->endAlpha = 0.0f; p->additive = true;
    }
    p->rng ^= (uint32_t)id * 2654435761u;
    dirty = true;
    return id;
}
