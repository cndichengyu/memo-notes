"""用 HarfBuzz（安卓同款排版引擎）检查表情序列能否合成单个字形。用法：python -I check_shaping.py 字体.ttf"""
import sys
import uharfbuzz as hb
from fontTools.ttLib import TTFont

path = sys.argv[1]
blob = hb.Blob.from_file_path(path)
font = hb.Font(hb.Face(blob))
order = TTFont(path).getGlyphOrder()
cases = {
    "笑脸": "😀", "红心(带FE0F)": "❤️", "红心(无FE0F)": "❤", "点赞浅肤色": "👍🏻",
    "一家人": "👨‍👩‍👧", "键帽1": "1️⃣", "火焰心": "❤️‍🔥", "女医生": "👩‍⚕️",
    "红发女": "👩‍🦰", "普通数字1": "1", "版权符号": "©", "国旗(无)": "🇨🇳", "举手女浅肤色": "🙋🏻‍♀️",
    "铅笔": "📝", "红叉": "❌", "感叹号": "❗",
}
for name, text in cases.items():
    buf = hb.Buffer()
    buf.add_str(text)
    buf.guess_segment_properties()
    hb.shape(font, buf, {})
    gids = [i.codepoint for i in buf.glyph_infos]
    visible = [g for g, p in zip(gids, buf.glyph_positions) if p.x_advance > 0]
    print(f"{name:12s} {text!r:20s} -> {[order[g] for g in gids]}  可见字形 {len(visible)}")
