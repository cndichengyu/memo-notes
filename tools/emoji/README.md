# 表情字体（MemoEmoji.ttf）

苹果表情是苹果的版权素材，只授权在苹果设备上使用，不能打包进安卓应用。
这里改用微软 **Fluent Emoji 3D**（MIT 许可，<https://github.com/microsoft/fluentui-emoji>），
做成 CBDT 彩色位图字体，放在字体回退链第一位；Fluent 没有的表情（国旗、多人组合等）自动交给系统表情。

产物：`app/src/main/assets/emoji/MemoEmoji.ttf`（约 10MB）和许可证 `LICENSE-fluentui-emoji.txt`。
构建时用的 Fluent 仓库提交：`1ffb34c752ecf5d402f04cfb4b392c77f57c54bc`。

## 重新生成

下载和中间文件都放在 `$WORK` 目录（项目外，任意位置）：

```bash
WORK=~/android-dev   # 改成你自己的目录

# 1. 只下载 3D 图片和元数据（约 120MB）
mkdir -p $WORK/emoji-src && cd $WORK/emoji-src
git clone --depth 1 --filter=blob:none --sparse https://github.com/microsoft/fluentui-emoji.git
cd fluentui-emoji && git sparse-checkout set --no-cone '/assets/**/3D/*.png' '/assets/**/metadata.json'

# 2. 工具：Python 虚拟环境（fonttools、pillow、uharfbuzz）+ pngquant + JDK 21
python3 -m venv $WORK/emoji-tools/venv
$WORK/emoji-tools/venv/bin/pip install fonttools pillow uharfbuzz
brew install pngquant

# 3. 构建并用 HarfBuzz 自检
source tools/env.sh   # 见 tools/env.example.sh
PY=$WORK/emoji-tools/venv/bin/python
$PY -I tools/emoji/build_emoji_font.py $WORK/emoji-src/fluentui-emoji/assets \
    $WORK/emoji-tools/work app/src/main/assets/emoji/MemoEmoji.ttf
$PY -I tools/emoji/check_shaping.py app/src/main/assets/emoji/MemoEmoji.ttf
```

参数（在 `build_emoji_font.py` 顶部）：位图 72×72、63ppem（表情约 1.14 倍字高），行高指标与 Roboto 一致。
