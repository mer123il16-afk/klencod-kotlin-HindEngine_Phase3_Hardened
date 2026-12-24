#include "TextShaping.h"
#include <algorithm>
#include "ArabicTable.inc"

std::vector<uint32_t> utf8ToCodepoints(const std::string& s) {
    std::vector<uint32_t> out;
    for (size_t i = 0; i < s.size();) {
        unsigned char c = (unsigned char)s[i];
        uint32_t cp; int n;
        if (c < 0x80) { cp = c; n = 1; }
        else if ((c >> 5) == 6) { cp = c & 0x1F; n = 2; }
        else if ((c >> 4) == 14) { cp = c & 0x0F; n = 3; }
        else if ((c >> 3) == 30) { cp = c & 0x07; n = 4; }
        else { out.push_back(0xFFFD); i++; continue; }
        if (i + (size_t)n > s.size()) { out.push_back(0xFFFD); break; }
        bool ok = true;
        for (int k = 1; k < n; k++) { unsigned char cc = (unsigned char)s[i + (size_t)k]; if ((cc & 0xC0) != 0x80) { ok = false; break; } cp = (cp << 6) | (cc & 0x3F); }
        out.push_back(ok ? cp : 0xFFFD);
        i += (size_t)(ok ? n : 1);
    }
    return out;
}

namespace {
const ArabicForm* formOf(uint32_t c) {
    for (const auto& f : kArabicForms) if (f.base == c) return &f;
    return nullptr;
}
bool isDiacritic(uint32_t c) { return (c >= 0x064B && c <= 0x065F) || c == 0x0670; }
bool joinsNext(uint32_t c) { const ArabicForm* f = formOf(c); return f && f->ini != 0; }                 // dual-joining letters connect to the following letter
bool joinsPrev(uint32_t c) { const ArabicForm* f = formOf(c); return f && f->fin != 0; }                 // letters that have a final form connect to the previous one
bool isRTLChar(uint32_t c) { return (c >= 0x0600 && c <= 0x06FF) || (c >= 0x0750 && c <= 0x077F) || (c >= 0xFB50 && c <= 0xFDFF) || (c >= 0xFE70 && c <= 0xFEFF) || (c >= 0x0590 && c <= 0x05FF); }
bool isLTRChar(uint32_t c) { return (c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') || (c >= 0xC0 && c <= 0x24F); }
}  // namespace

std::vector<uint32_t> shapeForDisplay(const std::string& utf8) {
    std::vector<uint32_t> in = utf8ToCodepoints(utf8);
    std::vector<uint32_t> cps;
    for (uint32_t c : in) if (!isDiacritic(c)) cps.push_back(c);            // tashkeel is dropped (no mark positioning in a plain atlas)
    bool anyRtl = false;
    for (uint32_t c : cps) if (isRTLChar(c)) { anyRtl = true; break; }
    if (!anyRtl) return cps;

    // 1. contextual forms + lam-alef ligatures (logical order)
    std::vector<uint32_t> sh;
    for (size_t i = 0; i < cps.size(); i++) {
        uint32_t c = cps[i];
        const ArabicForm* f = formOf(c);
        if (!f) { sh.push_back(c == 0x060C ? 0x060C : c); continue; }
        bool prevJoins = false;
        if (!sh.empty()) { size_t j = i; while (j > 0 && cps[j - 1] == 0x0640) j--; if (j > 0) prevJoins = joinsNext(cps[j - 1]); }   // previous logical letter connects forward
        // previous letter's joining must also consider that it itself was part of a ligature (lam-alef never joins forward)
        if (!sh.empty() && prevJoins) { bool lastWasLig = false; for (const auto& l : kArabicLigs) if (sh.back() == l.iso || sh.back() == l.fin) lastWasLig = true; if (lastWasLig) prevJoins = false; }
        if (c == 0x0644 && i + 1 < cps.size()) {                           // lam followed by alef: one ligature glyph
            uint32_t n = cps[i + 1];
            const ArabicLig* lig = nullptr;
            for (const auto& l : kArabicLigs) if (l.a == c && l.b == n) { lig = &l; break; }
            if (lig) { sh.push_back(prevJoins && lig->fin ? lig->fin : lig->iso); i++; continue; }
        }
        bool nextJoins = false;
        if (i + 1 < cps.size() && joinsNext(c)) { uint32_t n = cps[i + 1]; nextJoins = joinsPrev(n); }
        uint32_t g;
        if (prevJoins && nextJoins && f->med) g = f->med;
        else if (prevJoins && f->fin) g = f->fin;
        else if (nextJoins && f->ini) g = f->ini;
        else g = f->iso ? f->iso : c;
        sh.push_back(g);
    }

    // 2. bidi: direction of each character (neutrals take the direction of their surroundings, else the paragraph's)
    bool paraRtl = false;
    for (uint32_t c : sh) { if (isRTLChar(c)) { paraRtl = true; break; } if (isLTRChar(c)) break; }
    std::vector<int> dir(sh.size());                                      // 1 = RTL, 0 = LTR
    for (size_t i = 0; i < sh.size(); i++) dir[i] = isRTLChar(sh[i]) ? 1 : (isLTRChar(sh[i]) ? 0 : -1);
    for (size_t i = 0; i < sh.size(); i++) if (dir[i] == -1) {
        int l = -1, r = -1;
        for (size_t k = i; k-- > 0;) if (dir[k] != -1) { l = dir[k]; break; }
        for (size_t k = i + 1; k < sh.size(); k++) if (dir[k] != -1) { r = dir[k]; break; }
        dir[i] = (l != -1 && l == r) ? l : (paraRtl ? 1 : 0);
    }
    // Arabic-Indic digits read left-to-right inside RTL text
    for (size_t i = 0; i < sh.size(); i++) if (sh[i] >= 0x0660 && sh[i] <= 0x0669) dir[i] = 0;
    // 3. visual order: for an RTL paragraph reverse everything, then restore left-to-right runs
    std::vector<uint32_t> out = sh;
    if (paraRtl) {
        std::reverse(out.begin(), out.end());
        std::vector<int> d2(dir.rbegin(), dir.rend());
        for (size_t i = 0; i < out.size();) {
            if (d2[i] == 0) { size_t j = i; while (j < out.size() && d2[j] == 0) j++; std::reverse(out.begin() + (long)i, out.begin() + (long)j); i = j; } else i++;
        }
    } else {
        for (size_t i = 0; i < out.size();) {
            if (dir[i] == 1) { size_t j = i; while (j < out.size() && dir[j] == 1) j++; std::reverse(out.begin() + (long)i, out.begin() + (long)j); i = j; } else i++;
        }
    }
    return out;
}
