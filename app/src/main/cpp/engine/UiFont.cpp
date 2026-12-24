#include "UiFont.h"
#define STB_TRUETYPE_IMPLEMENTATION
#include "stb_truetype.h"
#include <cstdio>
#include <cstring>

bool UiFont::load(const std::string& p) {
    path = p;
    atlas.clear(); ranges.clear(); packed.clear();
    FILE* f = std::fopen(p.c_str(), "rb");
    if (!f) return false;
    std::fseek(f, 0, SEEK_END);
    long n = std::ftell(f);
    std::fseek(f, 0, SEEK_SET);
    if (n <= 0 || n > 32L * 1024 * 1024) { std::fclose(f); return false; }
    std::vector<unsigned char> ttf((size_t)n);
    size_t got = std::fread(ttf.data(), 1, (size_t)n, f);
    std::fclose(f);
    if (got != (size_t)n) return false;
    const struct { uint32_t first, count; } rs[] = {{32, 95}, {160, 96}, {0x060C, 1}, {0x061F, 1}, {0x0660, 10}, {0xFE70, 141}, {0x2013, 2}, {0x2022, 1}, {0x20AC, 1}};
    int total = 0;
    for (auto& r : rs) { ranges.push_back({r.first, r.count, total}); total += (int)r.count; }
    packed.assign((size_t)total * sizeof(stbtt_packedchar), 0);
    atlas.assign((size_t)aw * (size_t)ah, 0);
    stbtt_pack_context pc;
    if (!stbtt_PackBegin(&pc, atlas.data(), aw, ah, 0, 1, nullptr)) { atlas.clear(); return false; }
    std::vector<stbtt_pack_range> pr;
    for (auto& r : ranges) {
        stbtt_pack_range x;
        std::memset(&x, 0, sizeof x);
        x.font_size = kBakeSize; x.first_unicode_codepoint_in_range = (int)r.first; x.num_chars = (int)r.count;
        x.chardata_for_range = reinterpret_cast<stbtt_packedchar*>(packed.data()) + r.firstChar;
        pr.push_back(x);
    }
    int ok = stbtt_PackFontRanges(&pc, ttf.data(), 0, pr.data(), (int)pr.size());
    stbtt_PackEnd(&pc);
    if (!ok) { atlas.clear(); return false; }
    return true;
}

int UiFont::slot(uint32_t cp) const {
    for (auto& r : ranges) if (cp >= r.first && cp < r.first + r.count) return r.firstChar + (int)(cp - r.first);
    return -1;
}

UiFont::Glyph UiFont::glyph(uint32_t cp) const {
    int s = slot(cp);
    if (s < 0) { s = slot('?'); if (s < 0) return {0, 0, 0, 0, 0, 0, 0, 0, kBakeSize * 0.5f, false}; }
    const stbtt_packedchar* pcs = reinterpret_cast<const stbtt_packedchar*>(packed.data());
    float x = 0, y = 0;
    stbtt_aligned_quad q;
    stbtt_GetPackedQuad(pcs, aw, ah, s, &x, &y, &q, 0);
    return {q.x0, q.y0, q.x1, q.y1, q.s0, q.t0, q.s1, q.t1, pcs[s].xadvance, cp != ' '};
}

float UiFont::width(const std::vector<uint32_t>& cps, float size) const {
    float w = 0;
    for (uint32_t c : cps) w += glyph(c).advance;
    return w * size / kBakeSize;
}
