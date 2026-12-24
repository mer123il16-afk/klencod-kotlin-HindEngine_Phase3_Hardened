#pragma once
// HIND ENGINE - UI font: bakes a glyph atlas from a TrueType file (Latin, Arabic presentation forms, digits, punctuation).
// CPU only; Render.cpp uploads the bitmap. Text is laid out from the code points returned by shapeForDisplay().
#include <string>
#include <vector>
#include <cstdint>

class UiFont {
public:
    static constexpr float kBakeSize = 48.0f;
    bool load(const std::string& path);
    bool ready() const { return !atlas.empty(); }
    struct Glyph { float x0, y0, x1, y1, u0, v0, u1, v1, advance; bool ok; };
    Glyph glyph(uint32_t cp) const;                       // positions relative to the pen / baseline at kBakeSize
    float width(const std::vector<uint32_t>& cps, float size) const;
    std::vector<uint8_t> atlas;                           // aw * ah, one byte per pixel
    int aw = 1024, ah = 1024;
    std::string path;
private:
    struct Range { uint32_t first, count; int firstChar; };
    std::vector<Range> ranges;
    std::vector<unsigned char> packed;                    // stbtt_packedchar storage
    int slot(uint32_t cp) const;
};
