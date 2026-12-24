#pragma once
// HIND ENGINE - text preparation for the UI: UTF-8 decoding, Arabic letter joining (Presentation Forms-B) and a simple bidi reordering,
// so Arabic and mixed Arabic/English strings are drawn correctly with a plain glyph atlas (no shaping engine needed).
#include <string>
#include <vector>
#include <cstdint>

std::vector<uint32_t> utf8ToCodepoints(const std::string& s);
// Returns the code points in *visual* (left-to-right drawing) order.
std::vector<uint32_t> shapeForDisplay(const std::string& utf8);
