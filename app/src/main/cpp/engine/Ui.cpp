// HIND ENGINE - screen-space UI: layout, hit testing, button clicks. No GL (Render.cpp draws it).
#include "Engine.h"
#include "ScriptHost.h"
#include <algorithm>

bool Engine::uiRect(size_t i, float& rx, float& ry, float& rw, float& rh) const {
    const UIElement* u = objs[i].ui();
    if (!u || vw < 1 || vh < 1) return false;
    const float s = (float)vh / 720.0f;
    if (u->anchor == 9) {                                         // stretch: x / y are the left / top margins, w / h the right / bottom margins
        rx = u->x * s; ry = u->y * s;
        rw = std::max(0.0f, (float)vw - (u->x + u->w) * s); rh = std::max(0.0f, (float)vh - (u->y + u->h) * s);
        return true;
    }
    const int ax = u->anchor % 3, ay = u->anchor / 3;             // 0 start, 1 centre, 2 end
    rw = u->w * s; rh = u->h * s;
    const float px = ax == 0 ? 0.0f : (ax == 1 ? (float)vw * 0.5f : (float)vw);
    const float py = ay == 0 ? 0.0f : (ay == 1 ? (float)vh * 0.5f : (float)vh);
    rx = px + u->x * s - rw * 0.5f * (float)ax;
    ry = py + u->y * s - rh * 0.5f * (float)ay;
    return true;
}

int Engine::uiAt(float x, float y, bool onlyButtons) const {
    ensureWorld();
    for (size_t i = objs.size(); i-- > 0;) {
        const UIElement* u = objs[i].ui();
        if (!u || !live[i]) continue;
        if (onlyButtons && !(u->kind == 2 && u->interactable)) continue;
        float rx, ry, rw, rh;
        if (uiRect(i, rx, ry, rw, rh) && x >= rx && x <= rx + rw && y >= ry && y <= ry + rh) return (int)i;
    }
    return -1;
}

bool Engine::uiTouch(float x, float y, int action) {
    if (!play) return false;
    if (action == 0) {
        int h = uiAt(x, y, true);
        if (h < 0) return false;
        uiPressed = objs[(size_t)h].id;
        return true;
    }
    if (uiPressed < 0) return false;
    if (action == 1) return true;
    const int id = uiPressed;
    uiPressed = -1;
    int i = indexOf(id);
    if (i < 0 || uiAt(x, y, true) != i) return true;              // released outside the button: no click
    const UIElement* u = objs[(size_t)i].ui();
    const std::string fn = u->onClick;
    if (fn.compare(0, 6, "scene:") == 0) sceneRequest = fn.substr(6);
    else if (!fn.empty() && scripts) {
        if (!scripts->callFunction(id, fn)) logScript(true, "button '" + objs[(size_t)i].name + "': there is no function '" + fn + "' in any script");
        flushDestroy();
    }
    return true;
}

int Engine::addUi(int kind) {
    int id = addObject(T_EMPTY, kind == 1 ? "UI Text" : (kind == 2 ? "UI Button" : "UI Panel"));
    GameObject* o = find(id);
    UIElement* u = o->add(new UIElement());
    u->kind = kind < 0 || kind > 2 ? 0 : kind;
    if (u->kind == 0) { u->w = 300; u->h = 200; }
    if (u->kind == 1) { u->text = "Text"; u->w = 320; u->h = 60; u->alpha = 0.0f; u->fontSize = 34; }
    if (u->kind == 2) { u->text = "Button"; u->w = 240; u->h = 72; u->fontSize = 30; u->color = V3(0.2f, 0.45f, 0.9f); }
    dirty = true;
    return id;
}
