#!/usr/bin/env python3
"""
Rough picture of an Android layout, drawn in a browser, so a layout can be looked at without a phone.

It reads the real layout XML and the real resources (colours, strings, shape / selector / vector drawables)
and draws LinearLayout, FrameLayout, scroll views, TextView, ImageView, View and <include>. It is an
APPROXIMATION made for catching big mistakes (a panel that is too tall, a row that overflows, a missing icon):
fonts, ripples, elevation and the custom views are only sketched.

usage: layout_preview.py <layout-name> <out.png> [--w 360] [--h 780] [--show id,id] [--hide id,id]
                         [--selected id,id] [--disabled id,id] [--text id=Text;id2=Text] [--surface-only]
Needs python3 with playwright (any Chromium).
"""
import argparse, os, re, sys, html
import xml.etree.ElementTree as ET

ANDROID = "{http://schemas.android.com/apk/res/android}"
APP = "{http://schemas.android.com/apk/res-auto}"
RES = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "app", "src", "main", "res")


def A(el, name, default=None):
    return el.get(ANDROID + name, default)


class Res:
    def __init__(self):
        self.colors, self.strings, self.styles = {}, {}, {}
        for f in os.listdir(os.path.join(RES, "values")):
            if not f.endswith(".xml"):
                continue
            root = ET.parse(os.path.join(RES, "values", f)).getroot()
            for c in root.findall("color"):
                self.colors[c.get("name")] = c.text.strip()
            for s in root.findall("string"):
                self.strings[s.get("name")] = (s.text or "").replace("\\'", "'").replace("\\n", "\n")
            for st in root.findall("style"):
                self.styles[st.get("name")] = (st.get("parent"), {i.get("name").replace("android:", ""): (i.text or "").strip() for i in st.findall("item")})

    def style_attrs(self, ref):
        """@style/A.B -> merged {attr: value}, parents first (explicit parent, else the name without its last .part)."""
        name = ref.split("/")[-1]
        if name not in self.styles:
            return {}
        parent, items = self.styles[name]
        if parent is None and "." in name:
            parent = name.rsplit(".", 1)[0]
        merged = self.style_attrs(parent) if parent else {}
        merged.update(items)
        return merged

    def read(self, kind, name):
        p = os.path.join(RES, kind, name + ".xml")
        return ET.parse(p).getroot() if os.path.exists(p) else None


R = Res()


def css_color(value, states=frozenset()):
    """'#AARRGGBB' / '@color/x' / colour selector -> css colour."""
    if value is None:
        return None
    value = value.strip()
    if value.startswith("@color/"):
        name = value[7:]
        root = R.read("color", name)
        if root is not None:  # colour state list
            for item in root.findall("item"):
                if item_matches(item, states):
                    return css_color(A(item, "color"), states)
            return None
        return css_color(R.colors.get(name), states)
    if value.startswith("@android:color/"):
        return {"transparent": "transparent", "white": "#fff", "black": "#000"}.get(value.split("/")[1])
    m = re.fullmatch(r"#([0-9a-fA-F]{8})", value)
    if m:
        h = m.group(1)
        a, r, g, b = (int(h[i:i + 2], 16) for i in (0, 2, 4, 6))
        return f"rgba({r},{g},{b},{a / 255:.3f})"
    m = re.fullmatch(r"#([0-9a-fA-F]{6})", value)
    if m:
        return "#" + m.group(1)
    return None


def item_matches(item, states):
    for key, want in item.attrib.items():
        if key.startswith(ANDROID + "state_"):
            state = key[len(ANDROID) + 6:]
            if (state in states) != (want == "true"):
                return False
    return True


def dp(v, default=0.0):
    if v is None:
        return default
    m = re.fullmatch(r"(-?[0-9.]+)(dp|dip|sp|px)?", v.strip())
    return float(m.group(1)) if m else default


def gradient_css(g, states):
    angle = int(A(g, "angle", "0")) % 360
    css_angle = {0: 90, 45: 45, 90: 0, 135: 315, 180: 270, 225: 225, 270: 180, 315: 135}.get(angle, 90)
    cols = [css_color(A(g, "startColor")), css_color(A(g, "centerColor")), css_color(A(g, "endColor"))]
    cols = [c for c in cols if c]
    if A(g, "type", "linear") == "radial":
        return f"radial-gradient(circle, {', '.join(cols)})"
    return f"linear-gradient({css_angle}deg, {', '.join(cols)})"


def shape_css(root, states):
    css = []
    kind = A(root, "shape", "rectangle")
    solid = root.find("solid")
    if root.find("gradient") is not None:
        css.append("background:" + gradient_css(root.find("gradient"), states))
    elif solid is not None:
        css.append("background:" + (css_color(A(solid, "color"), states) or "transparent"))
    stroke = root.find("stroke")
    if stroke is not None:
        css.append(f"border:{dp(A(stroke, 'width'))}px solid {css_color(A(stroke, 'color'), states)}")
    corners = root.find("corners")
    if kind == "oval":
        css.append("border-radius:50%")
    elif corners is not None:
        r = A(corners, "radius")
        if r:
            css.append(f"border-radius:{dp(r)}px")
        else:
            tl, tr = dp(A(corners, "topLeftRadius")), dp(A(corners, "topRightRadius"))
            bl, br = dp(A(corners, "bottomLeftRadius")), dp(A(corners, "bottomRightRadius"))
            css.append(f"border-radius:{tl}px {tr}px {br}px {bl}px")
    return ";".join(css)


def drawable_css(ref, states):
    """Background drawable -> css declarations."""
    if ref is None:
        return ""
    if ref.startswith("@color/") or ref.startswith("#"):
        return "background:" + (css_color(ref, states) or "transparent")
    if not ref.startswith("@drawable/"):
        return ""
    root = R.read("drawable", ref[10:])
    if root is None:
        return ""
    tag = root.tag
    if tag == "shape":
        return shape_css(root, states)
    if tag == "selector":
        for item in root.findall("item"):
            if item_matches(item, states):
                inner = item.find("*")
                if inner is not None and inner.tag == "shape":
                    return shape_css(inner, states)
                if A(item, "drawable"):
                    return drawable_css(A(item, "drawable"), states)
        return ""
    if tag == "ripple":
        item = root.find("item")
        inner = item.find("*") if item is not None else None
        if inner is not None and inner.tag == "shape":
            return shape_css(inner, states)
        return ""
    if tag == "layer-list":
        parts = []
        for item in root.findall("item"):
            inner = item.find("*")
            if inner is not None and inner.tag == "shape":
                parts.append(shape_css(inner, states))
        return parts[-1] if parts else ""
    return ""


def vector_svg(name, w, h, tint, states):
    root = R.read("drawable", name)
    if root is None:
        return f"<div style='width:{w};height:{h};background:#f0f'></div>"
    if root.tag == "selector":
        for item in root.findall("item"):
            if item_matches(item, states):
                return vector_svg(A(item, "drawable")[10:], w, h, tint, states)
        return ""
    if root.tag != "vector":
        return ""
    vw, vh = A(root, "viewportWidth", "24"), A(root, "viewportHeight", "24")
    paths = []
    for p in root.iter("path"):
        fill = css_color(A(p, "fillColor"))
        stroke = css_color(A(p, "strokeColor"))
        if tint:
            fill = tint if fill else None
            stroke = tint if stroke else None
        attrs = [f'd="{A(p, "pathData")}"', f'fill="{fill or "none"}"']
        if stroke:
            attrs.append(f'stroke="{stroke}" stroke-width="{A(p, "strokeWidth", "1")}"')
            cap = A(p, "strokeLineCap")
            if cap:
                attrs.append(f'stroke-linecap="{cap}"')
        if A(p, "fillType") == "evenOdd":
            attrs.append('fill-rule="evenodd"')
        paths.append("<path " + " ".join(attrs) + "/>")
    return f'<svg viewBox="0 0 {vw} {vh}" style="width:{w};height:{h};display:block" preserveAspectRatio="xMidYMid meet">{"".join(paths)}</svg>'


class Ctx:
    def __init__(self, a):
        self.show = set(filter(None, (a.show or "").split(",")))
        self.hide = set(filter(None, (a.hide or "").split(",")))
        self.selected = set(filter(None, (a.selected or "").split(",")))
        self.disabled = set(filter(None, (a.disabled or "").split(",")))
        self.text = {"timecode": "00:00:03:12 / 00:00:10:00", "frameCounter": "103/300", "projectTitle": "Untitled Project",
                     "projectMeta": "1920 × 1080 · 30 fps", "resolutionPill": "1080P", "layerName": "photo_001.jpg"}
        self.text.update(dict(kv.split("=", 1) for kv in (a.text or "").split(";") if "=" in kv))
        self.states_override = {}


def view_id(el):
    v = A(el, "id")
    return v.split("/")[-1] if v else None


def size(v, axis_parent=None):
    if v in ("match_parent", "fill_parent"):
        return "match"
    if v == "wrap_content":
        return "wrap"
    return dp(v)


def gravity_set(g):
    return set((g or "").replace("|", " ").split())


def render(el, ctx, parent_kind=None, parent_orient="horizontal", override=None):
    tag = el.tag.split(".")[-1]
    attrs = {}
    if el.get("style"):
        attrs = {ANDROID + k: v for k, v in R.style_attrs(el.get("style")).items()}
    attrs.update(el.attrib)
    if override:
        attrs.update(override)
    el2 = ET.Element(el.tag, attrs)
    el2.extend(list(el))
    el = el2

    if el.tag == "include":
        name = el.get("layout").split("/")[-1]
        inner = R.read("layout", name)
        ov = {k: v for k, v in el.attrib.items() if k.startswith(ANDROID + "layout_") or k == ANDROID + "id" or k == ANDROID + "visibility"}
        return render(inner, ctx, parent_kind, parent_orient, ov)

    vid = view_id(el)
    states = set()
    if vid in ctx.selected:
        states.add("selected")
    if vid in ctx.disabled or A(el, "enabled") == "false":
        pass
    else:
        states.add("enabled")
    st = frozenset(states)

    vis = A(el, "visibility", "visible")
    if vid in ctx.show:
        vis = "visible"
    if vid in ctx.hide:
        vis = "gone"
    if vis == "gone":
        return ""

    lw, lh = size(A(el, "layout_width", "wrap_content")), size(A(el, "layout_height", "wrap_content"))
    weight = float(A(el, "layout_weight", "0"))
    css = ["box-sizing:border-box", "position:relative", "min-width:0", "min-height:0"]
    lg = gravity_set(A(el, "layout_gravity"))

    # margins
    m = dp(A(el, "layout_margin"))
    mt, mb = dp(A(el, "layout_marginTop"), m), dp(A(el, "layout_marginBottom"), m)
    ms = dp(A(el, "layout_marginStart", A(el, "layout_marginLeft")), m)
    me = dp(A(el, "layout_marginEnd", A(el, "layout_marginRight")), m)
    css.append(f"margin:{mt}px {me}px {mb}px {ms}px")
    # padding
    p = dp(A(el, "padding"))
    pt, pb = dp(A(el, "paddingTop"), p), dp(A(el, "paddingBottom"), p)
    ps = dp(A(el, "paddingStart", A(el, "paddingLeft")), p)
    pe = dp(A(el, "paddingEnd", A(el, "paddingRight")), p)
    css.append(f"padding:{pt}px {pe}px {pb}px {ps}px")

    # size inside the parent
    def axis(sz, is_main):
        prop = "width" if (is_main == (parent_orient == "horizontal")) else "height"
        out = []
        if sz == "match":
            out.append(f"{prop}:100%")
        elif sz == "wrap":
            pass
        else:
            out.append(f"{prop}:{sz}px")
            out.append(f"min-{prop}:{sz}px")
            out.append(f"max-{prop}:{sz}px")
        return out

    if parent_kind == "linear":
        main_is_w = parent_orient == "horizontal"
        main, cross = (lw, lh) if main_is_w else (lh, lw)
        if weight > 0:
            css.append(f"flex:{weight} 1 0px")
            css += axis(cross, False)
        else:
            css += axis(main, True)
            css += axis(cross, False)
            css.append("flex:0 0 auto" if main != "match" else "flex:0 1 auto")
        if cross == "match":
            css.append("align-self:stretch")
            css = [c for c in css if not c.startswith("width:100%") and not c.startswith("height:100%")] if True else css
            if weight == 0 and main == "match":
                css.append("flex:1 1 0px" if main_is_w else "flex:1 1 0px")
        if cross != "match":
            if "center_vertical" in lg and main_is_w or "center_horizontal" in lg and not main_is_w or "center" in lg:
                css.append("align-self:center")
            elif ("bottom" in lg and main_is_w) or (("end" in lg or "right" in lg) and not main_is_w):
                css.append("align-self:flex-end")
        if main == "match" and weight == 0:
            css = [c for c in css if not c.startswith("flex:")]
            css.append("flex:1 1 0px")
    elif parent_kind == "frame":
        css.append("grid-area:1/1")
        css += axis(lw, True) if parent_orient == "horizontal" else []
        w_css = [] if lw == "wrap" else ([f"width:100%"] if lw == "match" else [f"width:{lw}px", f"min-width:{lw}px"])
        h_css = [] if lh == "wrap" else ([f"height:100%"] if lh == "match" else [f"height:{lh}px", f"min-height:{lh}px"])
        css = [c for c in css if not c.startswith(("width", "height", "min-width", "min-height", "max-width", "max-height"))]
        css += w_css + h_css
        css.append("justify-self:" + ("end" if ({"end", "right"} & lg) else "center" if ({"center_horizontal", "center"} & lg) else "start"))
        css.append("align-self:" + ("end" if "bottom" in lg else "center" if ({"center_vertical", "center"} & lg) else "start"))
    else:
        css += axis(lw, True) if lw != "match" else ["width:100%"]
        css += axis(lh, False) if lh != "match" else ["height:100%"]

    bg = A(el, "background")
    css.append(drawable_css(bg, st))
    if A(el, "alpha"):
        css.append(f"opacity:{A(el, 'alpha')}")
    if vis == "invisible":
        css.append("visibility:hidden")
    if A(el, "minHeight"):
        css.append(f"min-height:{dp(A(el, 'minHeight'))}px")
    if A(el, "minWidth"):
        css.append(f"min-width:{dp(A(el, 'minWidth'))}px")
    ds = f' data-id="{vid}"' if vid else ""

    kids = [k for k in el if isinstance(k.tag, str)]
    name = el.tag

    if name in ("LinearLayout",):
        orient = A(el, "orientation", "horizontal")
        g = gravity_set(A(el, "gravity"))
        css.append("display:flex;align-items:flex-start")
        css.append("flex-direction:" + ("row" if orient == "horizontal" else "column"))
        if orient == "horizontal":
            if "center_vertical" in g or "center" in g:
                css.append("align-items:center")
            if "bottom" in g:
                css.append("align-items:flex-end")
            if "center_horizontal" in g or "center" in g:
                css.append("justify-content:center")
            if "end" in g or "right" in g:
                css.append("justify-content:flex-end")
        else:
            if "center_horizontal" in g or "center" in g:
                css.append("align-items:center")
            if "end" in g or "right" in g:
                css.append("align-items:flex-end")
            if "center_vertical" in g or "center" in g:
                css.append("justify-content:center")
            if "bottom" in g:
                css.append("justify-content:flex-end")
        inner = "".join(render(k, ctx, "linear", orient) for k in kids)
        return f'<div{ds} style="{";".join(c for c in css if c)}">{inner}</div>'

    if name in ("FrameLayout", "ScrollView", "HorizontalScrollView"):
        css.append("display:grid;grid-template-columns:minmax(0,1fr);grid-template-rows:minmax(0,1fr)")
        if name != "FrameLayout":
            css.append("overflow:hidden")
        inner = "".join(render(k, ctx, "frame", "horizontal") for k in kids)
        return f'<div{ds} style="{";".join(c for c in css if c)}">{inner}</div>'

    if name == "TextView" or name == "EditText":
        text = ctx.text.get(vid) or A(el, "text", A(el, "hint", ""))
        if text.startswith("@string/"):
            text = R.strings.get(text[8:], text)
        size_sp = dp(A(el, "textSize"), 14)
        color = css_color(A(el, "textColor", "@color/vyra_text"), st) or "#f4f1ff"
        css.append(f"font-size:{size_sp}px;color:{color};line-height:1.2;font-family:Roboto,'Noto Sans',sans-serif")
        ts = A(el, "textStyle")
        ff = A(el, "fontFamily", "")
        if ts and "bold" in ts:
            css.append("font-weight:700")
        elif "medium" in ff:
            css.append("font-weight:500")
        if A(el, "letterSpacing"):
            css.append(f"letter-spacing:{A(el, 'letterSpacing')}em")
        if A(el, "textAllCaps") == "true":
            text = text.upper()
        g = gravity_set(A(el, "gravity"))
        css.append("display:flex")
        css.append("align-items:" + ("center" if ({"center", "center_vertical"} & g) else "flex-start"))
        css.append("justify-content:" + ("center" if ({"center", "center_horizontal"} & g) else "flex-end" if ({"end", "right"} & g) else "flex-start"))
        if A(el, "maxLines") == "1" or A(el, "singleLine") == "true":
            css.append("overflow:hidden;white-space:nowrap")
        else:
            css.append("white-space:pre-wrap")
        return f'<div{ds} style="{";".join(c for c in css if c)}"><span>{html.escape(text)}</span></div>'

    if name == "ImageView":
        src = A(el, "src", "")
        tint = css_color(A(el, "tint"), st)
        w = "100%" if lw == "match" else (f"{lw}px" if lw != "wrap" else "24px")
        h = "100%" if lh == "match" else (f"{lh}px" if lh != "wrap" else "24px")
        if lw != "wrap" and lw != "match" and not (weight > 0 and lw == 0):
            w = f"{max(lw - ps - pe, 0)}px"
        if weight > 0 and lw == 0:
            w = "100%"
        if lh != "wrap" and lh != "match" and not (weight > 0 and lh == 0):
            h = f"{max(lh - pt - pb, 0)}px"
        if weight > 0 and lh == 0:
            h = "100%"
        svg = vector_svg(src[10:], w, h, tint, st) if src.startswith("@drawable/") else ""
        return f'<div{ds} style="{";".join(c for c in css if c)}">{svg}</div>'

    if name == "View":
        return f'<div{ds} style="{";".join(c for c in css if c)}"></div>'

    if name == "SeekBar":
        css.append("display:flex;align-items:center")
        return (f'<div{ds} style="{";".join(c for c in css if c)}"><div style="position:relative;height:4px;flex:1;background:#2d2250;border-radius:2px">'
                '<div style="width:42%;height:4px;background:#8b5cf6;border-radius:2px"></div>'
                '<div style="position:absolute;left:42%;top:-7px;width:18px;height:18px;border-radius:50%;background:#a855f7"></div></div></div>')

    if name.endswith("ChipRow"):
        labels = ctx.text.get(vid, "Opacity,X,Y,Scale,Width,Height,Turns,Degrees,Pivot X,Pivot Y").split(",")
        css.append("display:flex")
        chips = []
        for i, lab in enumerate(labels):
            sel = frozenset({"selected", "enabled"}) if i == 0 else frozenset({"enabled"})
            c = drawable_css("@drawable/bg_chip", sel)
            col = "#fff" if i == 0 else "#a79fc4"
            chips.append(f'<div style="height:36px;padding:0 14px;margin-right:6px;display:flex;align-items:center;font-size:14px;font-weight:500;color:{col};{c}">{html.escape(lab)}</div>')
        return f'<div{ds} style="{";".join(c for c in css if c)}">{"".join(chips)}</div>'

    if name.endswith("TimelineView"):
        css.append("overflow:hidden;background:#0d0919")
        ticks = "".join(f'<div style="position:absolute;left:{20 + i * 56}px;top:4px;font-size:9px;color:#6e6690">0:{i:02d}<div style="position:absolute;left:0;top:12px;width:1px;height:6px;background:#6e6690"></div></div>' for i in range(7))
        lane = (lambda top, left, w, col: f'<div style="position:absolute;top:{top}px;left:{left}px;width:{w}px;height:34px;border-radius:8px;background:{col};border:1px solid #8b5cf6"></div>')
        return (f'<div{ds} style="{";".join(c for c in css if c)}">{ticks}{lane(26, 20, 150, "#3b2a78")}{lane(26, 176, 110, "#2a2a6e")}{lane(64, 60, 130, "#3b2a78")}'
                '<div style="position:absolute;left:112px;top:8px;bottom:4px;width:2px;background:#a855f7"></div></div>')

    if name == "SurfaceView":
        css.append("background:#000")
        return f'<div{ds} style="{";".join(c for c in css if c)}"><div style="position:absolute;inset:8% 0;background:linear-gradient(135deg,#27195a,#102a5c)"></div></div>'

    # custom views of the new editor and anything unknown: a labelled box
    label = name.split(".")[-1]
    css.append("display:flex;align-items:center;justify-content:center;font-size:11px;color:#a79fc4;outline:1px dashed #6e6690")
    return f'<div{ds} style="{";".join(c for c in css if c)}">{label}</div>'


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("layout")
    ap.add_argument("out")
    ap.add_argument("--w", type=int, default=360)
    ap.add_argument("--h", type=int, default=780)
    ap.add_argument("--show")
    ap.add_argument("--hide")
    ap.add_argument("--selected")
    ap.add_argument("--disabled")
    ap.add_argument("--text")
    ap.add_argument("--scale", type=float, default=2.0)
    a = ap.parse_args()
    ctx = Ctx(a)
    root = R.read("layout", a.layout)
    body = render(root, ctx, "frame", "vertical")
    bar = css_color("@color/vyra_bg_top")
    page = f"""<!doctype html><html><head><meta charset=utf-8><style>
    html,body{{margin:0;background:#222;font-family:Roboto,'Noto Sans',sans-serif}}
    .phone{{width:{a.w}px;height:{a.h}px;position:relative;overflow:hidden;
      background:linear-gradient(180deg,#170c33,#0a0714 40%,#05030a);display:grid;grid-template-columns:minmax(0,1fr);grid-template-rows:minmax(0,1fr)}}
    .status{{position:absolute;left:0;right:0;top:0;height:24px;background:{bar};z-index:9}}
    .nav{{position:absolute;left:0;right:0;bottom:0;height:48px;background:#05030a;z-index:9}}
    .content{{position:absolute;left:0;right:0;top:24px;bottom:48px;display:grid;grid-template-columns:minmax(0,1fr);grid-template-rows:minmax(0,1fr)}}
    </style></head><body><div class=phone><div class=status></div><div class=content>{body}</div><div class=nav></div></div></body></html>"""
    tmp = a.out + ".html"
    open(tmp, "w").write(page)
    from playwright.sync_api import sync_playwright
    with sync_playwright() as pw:
        b = pw.chromium.launch()
        pg = b.new_page(viewport={"width": a.w, "height": a.h}, device_scale_factor=a.scale)
        pg.goto("file://" + os.path.abspath(tmp))
        pg.screenshot(path=a.out)
        b.close()
    os.remove(tmp)


if __name__ == "__main__":
    main()
