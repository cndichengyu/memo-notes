"""
把微软 Fluent Emoji Color（MIT 许可）的矢量 SVG 渲染并打包成 CBDT/CBLC 彩色位图字体，供安卓端做表情回退字体。

用法（建议在移动硬盘上的虚拟环境里跑，见 tools/emoji/README.md）：
  python -I build_emoji_font.py <fluentui-emoji/assets> <工作目录> <输出.ttf>

字体结构：
  * cmap(格式 4/12)：只收录“默认就显示成表情”的单个码位，以及拼序列要用的组件
    （ZWJ、键帽 U+20E3、肤色、发型组件）。
  * cmap(格式 14)：默认按文字显示的字符（©、♥、数字……）只有后面跟 U+FE0F 才映射到表情，
    普通文字不受影响。
  * GSUB ccmp 连字：肤色、ZWJ 组合、键帽等多码位序列。
  * CBDT/CBLC：一个 84ppem 的位图层级，96×96 PNG（由 Color SVG 渲染，pngquant 压缩）。
"""
import io
import json
import os
import struct
import subprocess
import sys
from concurrent.futures import ThreadPoolExecutor

import resvg_py
from PIL import Image, ImageDraw
from fontTools.feaLib.builder import addOpenTypeFeaturesFromString
from fontTools.fontBuilder import FontBuilder
from fontTools.pens.ttGlyphPen import TTGlyphPen
from fontTools.ttLib import TTFont
from fontTools.ttLib.tables.DefaultTable import DefaultTable

HERE = os.path.dirname(os.path.abspath(__file__))
SIZE = 96            # 位图边长（像素），高清屏幕标题与正文均保持锐利
PPEM = 84            # 位图对应的字号：表情宽 96/84 ≈ 1.14em，比汉字略大，接近 iOS 观感
SIDE = 1             # 左右各留 1px
ADV_PX = SIZE + 2 * SIDE
BEARING_Y = 79       # 位图顶部在基线上方 79px（≈0.94em），中心约 0.37em，与汉字视觉中心对齐
UPEM = 2048
ASC, DESC = 1900, -500   # 与 Roboto 一致，避免改变行高

TONES = {"1f3fb": "Light", "1f3fc": "Medium-Light", "1f3fd": "Medium", "1f3fe": "Medium-Dark", "1f3ff": "Dark"}
TONE_COLORS = {0x1F3FB: (247, 215, 196), 0x1F3FC: (238, 192, 158), 0x1F3FD: (198, 143, 106),
               0x1F3FE: (141, 93, 59), 0x1F3FF: (90, 58, 38)}
ZWJ, VS16, KEYCAP = 0x200D, 0xFE0F, 0x20E3
HAIR = (0x1F9B0, 0x1F9B1, 0x1F9B2, 0x1F9B3)


def collect(root):
    """返回 [(码位元组(含 FE0F), svg 路径)]"""
    out = []
    for name in sorted(os.listdir(root)):
        d = os.path.join(root, name)
        mp = os.path.join(d, "metadata.json")
        if not os.path.isfile(mp):
            continue
        m = json.load(open(mp, encoding="utf-8"))
        tones = m.get("unicodeSkintones")
        for s in (tones or [m["unicode"]]):
            parts = s.split()
            if tones:
                tone = next((TONES[c] for c in parts if c in TONES), "Default")
                sub = os.path.join(d, tone, "Color")
            else:
                sub = os.path.join(d, "Color")
            files = sorted(f for f in os.listdir(sub) if f.endswith(".svg"))
            if len(files) != 1:
                raise SystemExit(f"{sub}: 期望 1 个 svg，实际 {files}")
            out.append((tuple(int(c, 16) for c in parts), os.path.join(sub, files[0])))
    return out


def emoji_presentation(cps):
    """调用 JDK 21 的 Character.isEmojiPresentation；JDK 不认识的新字符（≥U+1F000）按表情处理"""
    src = "\n".join(f"{c:x}" for c in sorted(cps)) + "\n"
    r = subprocess.run(["java", os.path.join(HERE, "EmojiProps.java")], input=src, capture_output=True, text=True, check=True)
    res = {}
    for line in r.stdout.split("\n"):
        if not line.strip():
            continue
        h, pres, defined = line.split()
        cp = int(h, 16)
        res[cp] = pres == "1" or (defined == "0" and cp >= 0x1F000)
    return res


def make_bitmap(task):
    src, dst = task
    if src is None:
        return dst
    if src.endswith(".svg"):
        png_bytes = resvg_py.svg_to_bytes(svg_path=src, width=SIZE, height=SIZE)
        img = Image.open(io.BytesIO(png_bytes)).convert("RGBA")
        if img.size != (SIZE, SIZE):
            canvas = Image.new("RGBA", (SIZE, SIZE), (0, 0, 0, 0))
            img.thumbnail((SIZE, SIZE), Image.LANCZOS)
            canvas.paste(img, ((SIZE - img.width) // 2, (SIZE - img.height) // 2), img)
            canvas.save(dst, optimize=True)
        else:
            with open(dst, "wb") as f:
                f.write(png_bytes)
    else:
        Image.open(src).convert("RGBA").resize((SIZE, SIZE), Image.LANCZOS).save(dst, optimize=True)
    return dst


def tone_swatch(cp, dst):
    big = Image.new("RGBA", (SIZE * 4, SIZE * 4), (0, 0, 0, 0))
    ImageDraw.Draw(big).rounded_rectangle((24, 24, SIZE * 4 - 24, SIZE * 4 - 24), radius=56, fill=TONE_COLORS[cp] + (255,))
    big.resize((SIZE, SIZE), Image.LANCZOS).save(dst, optimize=True)


def quantize(paths):
    """pngquant 有损压缩（质量 65-88，视觉接近无损且体积减小约 30%），压不动的保持原样"""
    chunk = 200
    def run(batch):
        subprocess.run(["pngquant", "--quality=65-88", "--speed=1", "--strip", "--force", "--ext", ".png", "--skip-if-larger"] + batch, check=False)
    with ThreadPoolExecutor(max_workers=os.cpu_count() or 4) as ex:
        list(ex.map(run, [paths[i:i + chunk] for i in range(0, len(paths), chunk)]))


def build_cbdt_cblc(first_gid, pngs):
    """一个位图层级、一个 IndexSubTable（格式 1 + 图像格式 17：小度量 + PNG）"""
    cbdt = bytearray(struct.pack(">HH", 3, 0))
    offsets = []
    for data in pngs:
        offsets.append(len(cbdt))
        # SmallGlyphMetrics: height, width, bearingX, bearingY, advance
        cbdt += struct.pack(">BBbbB", SIZE, SIZE, SIDE, BEARING_Y, ADV_PX)
        cbdt += struct.pack(">I", len(data)) + data
    offsets.append(len(cbdt))
    last_gid = first_gid + len(pngs) - 1

    image_data_offset = offsets[0]
    sub = struct.pack(">HHI", 1, 17, image_data_offset)
    sub += b"".join(struct.pack(">I", o - image_data_offset) for o in offsets)
    array = struct.pack(">HHI", first_gid, last_gid, 8)
    index_tables = array + sub

    def line_metrics():
        # ascender, descender, widthMax, caretSlopeNum, caretSlopeDen, caretOffset,
        # minOriginSB, minAdvanceSB, maxBeforeBL, minAfterBL, pad1, pad2
        return struct.pack(">bbBbbbbbbbbb", BEARING_Y, BEARING_Y - SIZE, ADV_PX, 1, 0, 0,
                           SIDE, SIDE, BEARING_Y, BEARING_Y - SIZE, 0, 0)

    header = struct.pack(">HHI", 3, 0, 1)
    size_rec = struct.pack(">IIII", 8 + 48, len(index_tables), 1, 0)
    size_rec += line_metrics() + line_metrics()
    size_rec += struct.pack(">HHBBBb", first_gid, last_gid, PPEM, PPEM, 32, 1)
    assert len(size_rec) == 48
    return bytes(cbdt), header + size_rec + index_tables


def main():
    root, work, out = sys.argv[1], sys.argv[2], sys.argv[3]
    bmp_dir = os.path.join(work, f"color_bmp{SIZE}_q88")
    os.makedirs(bmp_dir, exist_ok=True)

    entries = collect(root)
    keyed = {}
    for cps, png in entries:
        key = tuple(c for c in cps if c != VS16)
        keyed.setdefault(key, png)
    singles = {k[0] for k in keyed if len(k) == 1}
    all_cps = {c for k in keyed for c in k} | singles
    pres = emoji_presentation(all_cps)

    # ---- 字形表：空白组件在前，位图字形连续排在后面
    glyph_order = [".notdef", "zwj", "kcap"]
    cmap, uvs = {ZWJ: "zwj", KEYCAP: "kcap"}, []
    keycap_bases = sorted({k[0] for k in keyed if len(k) == 2 and k[1] == KEYCAP})
    for b in keycap_bases:
        g = f"kb{b:04x}"
        glyph_order.append(g)
        uvs.append((b, VS16, g))
    for h in HAIR:
        if h not in singles:
            g = f"comp{h:x}"
            glyph_order.append(g)
            cmap[h] = g
    blank_count = len(glyph_order)

    bitmaps = []          # (glyph, src png 或 None, 目标文件)
    for cp in sorted(TONE_COLORS):
        if cp not in singles:
            g = f"tone{cp:x}"
            glyph_order.append(g)
            cmap[cp] = g
            dst = os.path.join(bmp_dir, f"{g}.png")
            if not os.path.exists(dst):
                tone_swatch(cp, dst)
            bitmaps.append((g, None, dst))

    name_of = {}
    for i, key in enumerate(sorted(keyed, key=lambda k: (len(k), k))):
        g = f"e{i}"
        name_of[key] = g
        glyph_order.append(g)
        bitmaps.append((g, keyed[key], os.path.join(bmp_dir, f"{'_'.join(f'{c:x}' for c in key)}.png")))
        if len(key) == 1:
            cp = key[0]
            if pres.get(cp, True):
                cmap[cp] = g
                uvs.append((cp, VS16, None))      # 默认变体
            else:
                uvs.append((cp, VS16, g))         # 只有带 FE0F 才显示成表情

    # ---- 生成 / 压缩位图（已存在的跳过，方便反复构建）
    todo = [(src, dst) for _, src, dst in bitmaps if src is not None and not os.path.exists(dst)]
    if todo:
        print(f"缩放 {len(todo)} 张图片到 {SIZE}px …", flush=True)
        with ThreadPoolExecutor(max_workers=os.cpu_count() or 4) as ex:
            list(ex.map(make_bitmap, todo))
        quantize([dst for _, dst in todo])

    # ---- 连字
    glyph_for = dict(cmap)
    for cp, vs, g in uvs:
        if g is not None:
            glyph_for.setdefault(cp, g)
    rules, skipped = [], []
    for key, g in name_of.items():
        if len(key) < 2:
            continue
        comps = [glyph_for.get(c) for c in key]
        if None in comps:
            skipped.append(key)
            continue
        rules.append(f"    sub {' '.join(comps)} by {g};")
    fea = "languagesystem DFLT dflt;\nfeature ccmp {\n" + "\n".join(rules) + "\n} ccmp;\n"

    # ---- 组装字体
    fb = FontBuilder(UPEM, isTTF=True)
    fb.setupGlyphOrder(glyph_order)
    fb.setupCharacterMap(cmap, uvs=uvs)
    empty = TTGlyphPen(None).glyph()
    fb.setupGlyf({g: empty for g in glyph_order})
    adv = round(ADV_PX / PPEM * UPEM)
    fb.setupHorizontalMetrics({g: ((0, 0) if i < blank_count else (adv, 0)) for i, g in enumerate(glyph_order)})
    fb.setupHorizontalHeader(ascent=ASC, descent=DESC)
    fb.setupNameTable({"familyName": "Memo Emoji", "styleName": "Regular",
                       "copyright": "Emoji artwork: Microsoft Fluent Emoji (MIT License)"})
    fb.setupOS2(version=4, usWeightClass=400, sTypoAscender=ASC, sTypoDescender=DESC, sTypoLineGap=0,
                usWinAscent=ASC, usWinDescent=-DESC, fsSelection=0x40 | 0x80)
    fb.setupPost(keepGlyphNames=True)
    addOpenTypeFeaturesFromString(fb.font, fea)

    first_gid = blank_count
    pngs = [open(dst, "rb").read() for _, _, dst in bitmaps]
    assert [g for g, _, _ in bitmaps] == glyph_order[first_gid:]
    cbdt, cblc = build_cbdt_cblc(first_gid, pngs)
    for tag, data in (("CBDT", cbdt), ("CBLC", cblc)):
        t = DefaultTable(tag)
        t.data = data
        fb.font[tag] = t
    fb.font["post"].formatType = 3.0      # 发布版不带字形名，省空间
    fb.font.save(out)

    # ---- 自检：重新读入，让 fontTools 完整解析 CBDT/CBLC/GSUB/cmap
    f = TTFont(out)
    strike = f["CBLC"].strikes[0]
    n_bitmaps = sum(len(st.names) for st in strike.indexSubTables)
    assert n_bitmaps == len(bitmaps), (n_bitmaps, len(bitmaps))
    _ = f["CBDT"].strikeData
    lig_count = sum(len(v) for lk in f["GSUB"].table.LookupList.Lookup for st in lk.SubTable
                    for v in getattr(st, "ExtSubTable", st).ligatures.values())
    print(f"字形 {len(glyph_order)}（位图 {len(bitmaps)}），cmap {len(cmap)}，变体选择 {len(uvs)}，连字 {lig_count}，"
          f"跳过序列 {len(skipped)}，文件 {os.path.getsize(out) / 1e6:.1f} MB")
    if skipped:
        print("跳过：", [" ".join(f"{c:x}" for c in k) for k in skipped[:20]])


if __name__ == "__main__":
    main()
