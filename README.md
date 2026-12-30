<div align="center">

<img src="docs/images/icon.png" width="108" height="108" alt="备忘录图标" />

# 备忘录 · Memo Notes

一款 iOS 风格的安卓原生富文本备忘录  
**富文本 · 清单 · 表格 · 手绘 · 隐私笔记 · 液态玻璃 · WebDAV 同步**

[![Android](https://img.shields.io/badge/Android-8.0%2B-3DDC84?logo=android&logoColor=white)](https://github.com/cndichengyu/memo-notes/releases/latest)
[![Kotlin](https://img.shields.io/badge/Kotlin-2.5.0-7F52FF?logo=kotlin&logoColor=white)](https://kotlinlang.org/)
[![Jetpack Compose](https://img.shields.io/badge/Jetpack%20Compose-Foundation-4285F4?logo=jetpackcompose&logoColor=white)](https://developer.android.com/compose)
[![License: GPL v3](https://img.shields.io/badge/License-GPLv3-blue.svg)](LICENSE)
[![Website](https://img.shields.io/badge/Website-官网预览-E3A80F)](https://cndichengyu.github.io/memo-notes/)
[![Release](https://img.shields.io/github/v/release/cndichengyu/memo-notes?label=Download%20APK&color=f5b800)](https://github.com/cndichengyu/memo-notes/releases/latest)

</div>

<p align="center">
  <img src="docs/images/hero.png" width="100%" alt="备忘录主视觉预览" />
</p>

## 简介

**备忘录（Memo Notes）** 是一款追求原生性能与细腻手感的 Android 备忘录应用。参考 iOS 备忘录的视觉层次与交互习惯，采用 **Kotlin + Jetpack Compose + 原生 EditText 富文本引擎 + 本地 SQLite** 独立实现，默认纯本地离线存储，同时支持在设置中可选开启 **WebDAV 双向云同步**（坚果云 / Nextcloud / Alist / 自建 NAS），无官方服务器、无统计、无广告。

---

## 下载安装

官网与应用内更新均内置**国内多节点自动测速 + 4 线程分片高速下载**，国内用户推荐优先使用下方高速加速线路（或前往 [官网](https://cndichengyu.github.io/memo-notes/) 自动测速下载）：

- **[国内高速线路 1（推荐）](https://gh-proxy.org/https://github.com/cndichengyu/memo-notes/releases/download/v1.9.0/memo-notes-v1.9.0.apk)**
- **[国内高速线路 2](https://gh-proxy.com/https://github.com/cndichengyu/memo-notes/releases/download/v1.9.0/memo-notes-v1.9.0.apk)**
- **[国内高速线路 3](https://hk.gh-proxy.org/https://github.com/cndichengyu/memo-notes/releases/download/v1.9.0/memo-notes-v1.9.0.apk)**
- **[国内高速线路 4](https://gh.ddlc.top/https://github.com/cndichengyu/memo-notes/releases/download/v1.9.0/memo-notes-v1.9.0.apk)**
- **[GitHub 官方直链 (memo-notes-v1.9.0.apk)](https://github.com/cndichengyu/memo-notes/releases/download/v1.9.0/memo-notes-v1.9.0.apk)** · [查看全部 Releases 版本](https://github.com/cndichengyu/memo-notes/releases/latest)

- **系统要求**：Android 8.0（API 26）及以上
- **字体与表情**：内置字体与 Fluent 渐变表情依赖 Android 10（API 29）的自定义字体回退接口，应用内支持随时切换为系统自带字体或系统自带表情；Android 8 / 9 设备自动使用系统默认样式
- **隐私与网络说明**：无官方服务器、无账号体系、无统计与广告；网络权限仅在用户主动配置并开启 WebDAV 同步，或手动点击/主动开启「应用内检查更新」时使用，默认完全离线。支持为敏感备忘录开启本地隐私笔记保护与清脆触感的指纹/人脸解锁，未开启时首页自动隐藏入口

---

## 界面预览

### 富文本与编辑体验

| 富文本排版 | `Aa` 格式面板 | 图片、表格与引用 | 等宽与混排列表 |
| :---: | :---: | :---: | :---: |
| <img src="docs/images/note-star.png" width="210" alt="富文本排版" /> | <img src="docs/images/format-panel.png" width="210" alt="格式面板" /> | <img src="docs/images/note-travel.png" width="210" alt="图文与表格" /> | <img src="docs/images/note-meeting.png" width="210" alt="会议纪要与等宽字体" /> |

### 手绘、清单与更多场景

| 手绘涂鸦板 | 涂鸦插图效果 | 待办清单 | 读书笔记与引用 |
| :---: | :---: | :---: | :---: |
| <img src="docs/images/sketch.png" width="210" alt="手绘涂鸦板" /> | <img src="docs/images/note-sketch.png" width="210" alt="手绘插图效果" /> | <img src="docs/images/note-todo.png" width="210" alt="待办清单" /> | <img src="docs/images/note-reading.png" width="210" alt="读书笔记" /> |

### 文件夹、画廊视图与搜索

| 文件夹管理 | 画廊卡片视图 | 左滑快捷操作 | 全文搜索高亮 |
| :---: | :---: | :---: | :---: |
| <img src="docs/images/folders.png" width="210" alt="文件夹管理" /> | <img src="docs/images/gallery.png" width="210" alt="画廊视图" /> | <img src="docs/images/swipe.png" width="210" alt="左滑操作" /> | <img src="docs/images/search.png" width="210" alt="全文搜索" /> |

<details>
<summary>展开查看更多截图（列表视图、排序菜单、更多笔记排版）</summary>
<br />

| 日期分组列表 | 视图与排序菜单 | 列表混排与重点着色 | 下划线与删除线 |
| :---: | :---: | :---: | :---: |
| <img src="docs/images/list.png" width="210" alt="列表视图" /> | <img src="docs/images/menu.png" width="210" alt="视图与排序菜单" /> | <img src="docs/images/note-recipe.png" width="210" alt="食谱笔记" /> | <img src="docs/images/note-goals.png" width="210" alt="年度目标" /> |

</details>

### 深色模式

跟随系统深浅色主题自动切换，文字对比度、高亮底色、表格与画板墨色均独立适配：

<p align="center">
  <img src="docs/images/dark.png" width="100%" alt="深色模式预览" />
</p>

---

## 功能特性

- **丰富的富文本编辑**
  - 5 种段落样式：标题、小标题、副标题、正文、等宽字体
  - 字符格式：粗体、斜体、下划线、删除线，以及紫 / 粉 / 橙 / 绿 / 蓝五色文字与背景高亮
  - 列表与排版：项目符号、短横线、自动编号列表、可点击勾选清单、块引用与多级缩进（最多 8 级）
  - 快捷输入：行首输入 `- `、`* ` 或 `1. ` 自动转换为对应列表
  - 编辑辅助：快照级撤销 / 重做、实时自动保存（停顿 0.6 秒、连续输入每 10 秒保底落盘与切后台自动保存）、备忘录内查找高亮并支持**上一个 / 下一个**循环跳转定位、自动识别并打开链接；支持接收其他应用通过系统分享发来的 HTML 富文本、Markdown、纯文本、表格与单/多张图片，同时支持外部剪贴板 HTML 富文本粘贴与带 HTML 格式的双向分享
  - 顺滑编辑转场：底栏与键盘悬浮工具栏平滑上抬形变、`Aa` 格式面板与五色调色板弹性展开收起、插入/更多菜单双向液态绽放回缩，键盘与格式面板互切无跳动
- **图片、表格与手绘**
  - **图片附件与长截图全屏看图**：支持从相册选择或拍照插入，长截图自动保留原始清晰宽度（支持最高 16384px 高清分片解码不发糊）；点按进入沉浸深色全屏看图，支持**双击精准放大至屏幕贴合宽度**、一键「满宽 / 全览」顶部对齐、双指定点缩放、惯性滑动浏览、多图左右切换、**原图无损保存至系统相册**、**一键保存全部图片**与**系统原图分享**；编辑页右上角「更多」菜单亦可一键导出整篇笔记的全部插图
  - **可编辑表格**：正文中内嵌表格卡片，点按进入全屏表格编辑器，支持自由增删行列
  - **手绘涂鸦**：内置全屏手绘画板，提供 6 色画笔、橡皮擦及撤销 / 重做，完成后自动裁边并插回正文
- **清爽高效的组织方式**
  - 自定义文件夹新建、重命名与删除，支持置顶备忘录
  - 列表按时间自动分组（置顶 / 今天 / 昨天 / 前 7 天 / 前 30 天 / 按月），支持列表与画廊双视图切换
  - 支持按编辑日期、创建日期、标题排序；支持左滑快捷置顶 / 移动 / 删除；列表与画廊双视图均支持**长按直接进入多选模式**，可一键全选、批量移动、删除、置顶、移入隐私笔记，或将多篇备忘录智能合并分享（含富文本 HTML，超大批量自动导出为标准 Markdown 文件）
  - 内置「最近删除」回收站，30 天后自动清理，并自动回收未引用的附件图片
  - 全文搜索实时高亮匹配关键词，从全局搜索点击命中备忘录自动展开正文查找栏高亮全部命中并平滑滚至首处结果，配合**上一个 / 下一个**按钮逐处定位
- **全格式导入导出与本地/云端定期自动备份（防数据丢失）**
  - **支持导入导出 MD / TXT / JSON / ZIP**：全库可一键导出完整无损 JSON 备份（含文件夹、富文本与图片）、按文件夹归档的 Markdown ZIP（含 `assets/` 图片）或纯文本 TXT ZIP；编辑页「更多」菜单支持单篇导出 `.md` / `.txt` / `.json`；支持多选导入 `.md` / `.txt` / `.json` / `.zip`，自动兼容常见第三方便签软件导出的 JSON 结构批量迁移
  - **本地定期自动备份更新**：支持按 **每 6 小时 / 每天 / 每 3 天 / 每周** 自动生成滚动快照（自动保留最近 3 / 5 / 10 份并同步更新最新副本），默认同步写入公共 `Documents/MemoNotes/Backups/`（卸载应用不丢）并支持自定义 SAF 本机备份目录，应用内随时浏览快照一键合并或覆盖还原
  - **WebDAV 云端还原与定期历史快照**：支持从 WebDAV 同步目录（原生无损 / 开放 Markdown 双模式）一键合并或覆盖还原全部备忘录与图片；并支持开启 **云端定期自动备份快照**（独立保存至 `/<同步目录>/backups/`，与实时同步隔离，防止误删同步导致云端数据一并丢失）
- **WebDAV 双向云同步（可选 · 原生无损 / 开放 Markdown 双模式）**
  - 在「设置 → 云端同步 → WebDAV 同步」中按需配置，内置 **坚果云 / Nextcloud / Alist & NAS / 自定义** 快捷预设，支持实时测试连接与友好中文错误诊断
  - **原生无损模式**：完整保留多级富文本、五色文字/高亮、手绘涂鸦、置顶与回收站状态，支持删除墓碑双向传播，适合安卓多设备同步与云盘备份
  - **开放 Markdown 跨端互通模式**：按文件夹自动生成标准 `.md` 文件与 `assets/` 图片目录，实现标题、勾选清单、引用、高亮与 GFM 表格的双向转换，并兼容 Obsidian 双链图片 `![[...]]` 与 YAML Frontmatter；可直接在 **iPhone / iPad / Mac** 上配合 Obsidian（Remotely Save）、Taio、1Writer、Typora 或网盘客户端双向编辑同一套笔记，无需登录 Apple ID 零风控
  - 支持基于 ETag 的增量快速跳过，外部删除同步过的 `.md` 默认安全移入「最近删除」（30 天可恢复）；双端并发修改同一篇笔记时自动保留较新版本并另存「同步冲突副本」，绝不静默丢稿
  - 凭据密码采用 Android Keystore（AES-256-GCM）本地加密存储；开启后支持首页一键同步、启动与编辑保存后自动增量同步，并在首页、设置页与 WebDAV 面板同步展示实时进度条与百分比；隐私笔记默认不上传（可按需开启）
- **隐私笔记与本地保护**
  - 未开启隐私笔记保护时首页自动隐藏入口，保持列表纯粹；在「设置 → 隐私笔记」启用或将任意备忘录移入隐私笔记后自动显现，并支持验证身份后随时关闭并重新隐藏
  - 支持两种保护模式自由切换：**手机开屏解锁**（直接调用安卓系统指纹、人脸与锁屏密码，无需额外记密码）或 **独立隐私密码**（随机盐 + PBKDF2WithHmacSHA256 本地校验，同样支持指纹/人脸快捷解锁）
  - 专为线性马达调校清脆短促触感（优先调用 Android 11+ `PRIMITIVE_CLICK` 硬件原语与 `USAGE_HARDWARE_FEEDBACK` 通道），解锁成功、验证失败与手动锁定反馈干脆利落不拖尾
  - 与普通文件夹和全局搜索彻底隔离，回收站中自动隐藏锁定笔记的标题、预览与缩略图
  - 查看已解锁隐私笔记时自动开启防截屏（`FLAG_SECURE`），支持一键立即锁定，切入后台自动重新上锁
- **应用内高速检查更新与一键升级**
  - 在「设置 → 应用更新」中可随时手动检查最新版本，或按需开启「启动时自动检查更新」（默认关闭，零后台联网）；支持官网 `version.json`、jsDelivr CDN 与 GitHub Releases 多源检测，国内访问顺畅不限流
  - 内置国内多节点并发测速选优与 **4 线程 HTTP Range 分片并发高速下载**，实时展示当前加速线路、下载进度条与网速，节点异常时自动无感降级或切换备用线路
  - 下载完成后自动执行 PK 魔数 + 精确字节数 + SHA-256 完整性校验并引导系统安装器一键升级，升级后自动清理旧缓存包
  - 每次版本升级后首次打开自动弹窗展示本次**更新内容**与**请开发者喝杯咖啡 ☕**入口（支持微信 / 支付宝一键切换与高清收款码保存至相册），关闭后本版不再重复打扰，也可随时在「设置 → 应用更新 → 查看本版更新内容」中回顾
- **iOS 风格桌面小组件**
  - 内置**备忘录列表（4×2 可缩放）**与**快速便签（2×2 可缩放）**两款原生桌面小组件，经典金色顶栏，自动跟随系统深浅色切换
  - 支持选择绑定任意文件夹或固定单篇备忘录（完整呈现 `☑ / ☐` 勾选清单），桌面一键新建或直达单篇编辑；备忘录内容变化或云端同步后自动实时刷新，严格过滤隐私笔记与回收站内容
- **平板横屏与折叠屏多栏自适应**
  - 大屏横屏（`≥ 960dp`）自动切换为 iPadOS 风格**三栏布局**（文件夹边栏 + 备忘录列表 + 实时编辑区），支持侧栏折叠与全屏专注写作；中小平板与折叠屏（`680–959dp`）自适应**双栏大师-详情布局**
  - 编辑区自动保持居中舒适阅读行宽，格式面板与设置/更新等弹窗大屏居中限宽，支持自由分屏与横竖屏旋转无缝保留草稿
- **GPU 高帧率渲染与全链路多线程流畅引擎（全局默认开启）**
  - 完整接入 Android 原生高刷 API：自动识别当前物理分辨率及 LTPO 可变刷新率下的 90Hz / 120Hz / 144Hz 峰值档位（`Display.Mode.getAlternativeRefreshRates`、`preferredDisplayModeId`），Android 15+ 启用触控瞬时高刷拉升（`setFrameRateBoostOnTouchEnabled`）与 `REQUESTED_FRAME_RATE_CATEGORY_HIGH`，覆盖主界面、编辑器与全部独立弹窗窗口
  - 全链路 GPU 硬件合成：推入/返回转场自动启用 GPU 离屏纹理合成；Liquid Glass 具备单透镜 GPU 帧缓存与零重组动画读取；手绘画板支持 O(1) 贝塞尔增量路径与 GPU 缓存图层；画廊/列表缩略图与看图优先采用 API 28+ `Bitmap.Config.HARDWARE` 硬件位图直通显存并支持首屏异步预取
  - 三路隔离多线程调度：多核计算池、独立图像解码池与 IO 调度器分离，将内置字体并行映射、系统等宽字体扫描、WebDAV Keystore 凭据加解密、日期分组计算、单事务批量操作与多选分享全部移出主线程，配合 SQLite WAL 内存映射调优，滑动、编辑与大批量管理丝滑不掉帧
- **Liquid Glass 液态玻璃质感（设置中一键开关）**
  - 参照苹果 iOS 26 与 `bilalgursen/liquid-glass` 光学与弹簧物理常数原生实现：Android 13+ 采用系统硬件高斯模糊 + AGSL 实时光学折射着色器，支持边缘向内弯曲、RGB 棱镜色散、菲涅耳反光与 1.25dp 左上/右下高光棱线
  - 完整复现果冻按压膨胀与水滴异相回弹、按住微拖橡皮筋拉伸（体积守恒）、随指尖滑动的内部光斑、胶囊组整体联动、按钮锚点液态菜单绽放、悬浮编辑工具栏、搜索栏、弹窗按钮以及可横向拖动的透明玻璃开关，全应用玻璃控件跟手手感完全统一
  - Android 8–12 设备自动平滑回退到高光玻璃质感，同样保留果冻弹性与光波动画
- **精心调校的字体与高清渐变表情（支持切换系统自带）**
  - 中文采用 **HarmonyOS Sans SC**（常规 + 半粗），英文与数字采用 **Inter** 可变字体，等宽段落使用系统等宽字体
  - 内置基于 **Microsoft Fluent Emoji Color** 矢量 SVG 渲染构建的高清 CBDT/CBLC 彩色位图字体（`MemoEmoji.ttf`，96×96），Fluent 未涵盖的多人 ZWJ 组合与国旗表情自动无感回退到系统表情
  - 首页左上角「设置」中可实时切换 **内置字体 / 系统自带字体** 与 **内置渐变表情 / 系统自带表情**，带排版预览，切换后即时生效无需重启
  - 字体文件在 APK 中以未压缩形式存储，运行时直接内存映射（`mmap`），启动快、内存占用低

---

## 技术实现

| 模块 | 实现方案 |
| :--- | :--- |
| 语言与 UI | Kotlin 2.5.0 · Jetpack Compose（仅依赖 Foundation，无 Material3 依赖）· 自定义推入转场与预测性返回手势 |
| 富文本引擎 | 原生 `EditText` + 自定义 Span（`RichEditText` / `ParaSpan` / `RichCharSpan` / 图片与表格 `ReplacementSpan`），兼顾长文输入性能与精细排版 |
| 文档序列化 | 轻量二进制编码 `DocCodec`，直接读写文本、段落属性、字符样式区间与附件偏移 |
| 本地存储 | Android 原生 `SQLiteOpenHelper`（开启 WAL 模式）+ 协程 Flow 响应式查询，支持跨设备 `sync_id` 与删除墓碑 |
| 云端同步 | 基于 OkHttp 自研 RFC 4918 WebDAV 客户端，提供原生无损与开放 Markdown 双模式双向增量合并引擎，实时进度回传，Android Keystore AES-256-GCM 加密本地凭据 |
| 应用内更新 | 官网 `version.json` / jsDelivr CDN / GitHub Releases 多源检测，国内节点并发测速选优 + 4 线程 HTTP Range 分片并发下载、SHA-256 校验与 `FileProvider` 系统安装器引导 |
| 视觉质感 | 可选开启 Liquid Glass 液态玻璃引擎：Android 13+ 采用硬件高斯模糊 `RenderEffect` 串联 AGSL 实时折射着色器 + 单透镜 GPU 帧缓存 + 果冻弹簧与光波物理 |
| 渲染与并发 | 全局硬件加速 + Android 原生 90/120/144Hz 高刷 API（`alternativeRefreshRates` / `REQUESTED_FRAME_RATE_CATEGORY_HIGH` / `setFrameRateBoostOnTouchEnabled`）+ 三路隔离多核线程池 + API 28+ 硬件位图缓存 |
| 小组件与大屏 | 原生 `AppWidgetProvider` + `RemoteViewsService` 双桌面小组件（自动深浅色与数据实时同步）· `BoxWithConstraints` iPadOS 风格三栏/双栏平板横屏自适应 |
| 表情字体构建 | `tools/emoji/` 提供基于 `fonttools`、`pillow`、`resvg-py`、`uharfbuzz`、`pngquant` 的完整构建与塑形验证脚本 |

### 目录结构

```text
app/src/main/
├── assets/
│   ├── emoji/          # MemoEmoji.ttf（Fluent Color 矢量渲染位图字体）及 MIT 许可
│   └── fonts/          # HarmonyOS Sans SC、Inter 字体文件及对应许可
└── java/com/memo/notes/
    ├── backup/         # MD/TXT/JSON/ZIP 全格式导入导出（DataTransfer）、本地与云端定期快照管理（BackupManager）与定时服务（BackupJobService）
    ├── core/           # 多核隔离线程池（AppExecutors）与原生 GPU / 120Hz 高刷渲染控制器（GpuRenderer）
    ├── doc/            # 文档模型（NoteDoc）、二进制编解码（DocCodec）、双向 Markdown 编解码（MarkdownCodec）与富文本分享解析（RichTextImporter）
    ├── data/           # SQLite WAL 内存映射数据库、单事务批量 Repository、图片附件存储与清理
    ├── editor/         # RichEditText、Span 绘制、并行字体回退（AppFonts）、GPU 硬件位图缓存（ImageCache）
    ├── security/       # 隐私笔记本地密码哈希、生物识别解锁与防截屏控制
    ├── sync/           # WebDAV 客户端、Keystore 凭据异步加密、原生与开放 Markdown 双向同步引擎
    ├── update/         # 应用内高速多源更新引擎（AppUpdateManager）与版本更新弹窗控制（AppChangelog）
    ├── widget/         # 桌面列表/快速便签小组件、RemoteViewsService、实时刷新与配置页
    └── ui/
        ├── Haptics.kt  # 线性马达清脆触感原语封装
        ├── TabletLayout.kt # 平板横屏 / 折叠屏三栏与双栏自适应工作区
        ├── folders/    # 文件夹页、同步进度卡片、更新横幅与隐私笔记入口
        ├── notes/      # 备忘录列表、画廊视图、搜索页
        ├── editor/     # 编辑页、格式面板、表格编辑器、GPU 增量手绘画板、图片查看器
        ├── components/ # 玻璃质感悬浮栏、进度条、设置/WebDAV/更新/更新后弹窗/赞赏/隐私面板、矢量图标
        └── theme/      # 浅色 / 深色配色体系
tools/
├── env.example.sh      # 命令行构建环境变量模板
└── emoji/              # Fluent Color 表情字体生成与校验脚本（见 tools/emoji/README.md）
```

---

## 从源码构建

### 环境要求

- **JDK 21**
- **Android SDK**（`compileSdk 37` minor 2、`targetSdk 36`、`minSdk 26`）
- **Gradle 9.9.2**（已内置 Gradle Wrapper，无需手动安装）

### 构建步骤

可以直接使用最新版 Android Studio 打开项目构建，也可以通过命令行编译：

```bash
git clone https://github.com/cndichengyu/memo-notes.git
cd memo-notes

# 可选：按本机 SDK 路径配置环境变量
cp tools/env.example.sh tools/env.sh
# 编辑 tools/env.sh 后执行
source tools/env.sh

# 编译正式版 APK
./gradlew assembleRelease
```

编译产物位于 `app/build/outputs/apk/release/app-release.apk`。

> **提示**：
> - `release` 构建已启用 R8 混淆与资源压缩；默认使用本地 debug 签名方便直接安装测试，如需上架分发请配置自己的 `signingConfig`。
> - 仅在 `debug` 构建中包含一个 `DemoSeedActivity`，可用于向空数据库填充演示备忘录（`adb shell am start -n com.memo.notes/.DemoSeedActivity`，注意会清空当前调试数据）；`release` 构建不包含此入口。
> - 如需重新生成表情字体，请参阅 [tools/emoji/README.md](tools/emoji/README.md)。

---

## 开源许可与致谢

- 本项目源代码基于 [**GNU General Public License v3.0 (GPL-3.0)**](LICENSE) 开源。
- 随应用打包的第三方字体与表情资源分别遵循其原始许可，许可原文均保留于 `app/src/main/assets/` 对应目录下：
  - **HarmonyOS Sans SC** — 版权归华为终端有限公司所有，遵循 [HarmonyOS Sans Fonts License Agreement](app/src/main/assets/fonts/LICENSE-HarmonyOS-Sans.txt)（未修改原文件，随本应用一并分发）
  - **Inter** — 遵循 [SIL Open Font License 1.1](app/src/main/assets/fonts/LICENSE-Inter.txt)
  - **Fluent Emoji Color** — 基于 [microsoft/fluentui-emoji](https://github.com/microsoft/fluentui-emoji)，遵循 [MIT License](app/src/main/assets/emoji/LICENSE-fluentui-emoji.txt)
  - **Liquid Glass 光学与物理参数** — 参照 [bilalgursen/liquid-glass](https://github.com/bilalgursen/liquid-glass)（MIT License）移植并面向 Android 原生渲染管线适配

---

## 请开发者喝杯咖啡 ☕

完全免费、开源、默认纯本地离线、无任何广告。如果「备忘录」让你的日常记录更加顺手舒心，欢迎随心请开发者喝杯咖啡（应用内「设置 → 请开发者喝杯咖啡」也支持一键保存高清收款码到相册）：

<p align="center">
  <table>
    <tr>
      <td align="center" width="220">
        <img src="docs/images/qr_wechat.png" width="180" alt="微信支付（首选）" /><br/>
        <strong>微信支付（首选）</strong>
      </td>
      <td align="center" width="220">
        <img src="docs/images/qr_alipay.png" width="180" alt="支付宝" /><br/>
        <strong>支付宝</strong>
      </td>
    </tr>
  </table>
</p>

---

## Star History

<a href="https://www.star-history.com/?repos=cndichengyu%2Fmemo-notes&type=date&legend=top-left">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="https://api.star-history.com/chart?repos=cndichengyu/memo-notes&type=date&theme=dark&legend=top-left" />
    <source media="(prefers-color-scheme: light)" srcset="https://api.star-history.com/chart?repos=cndichengyu/memo-notes&type=date&legend=top-left" />
    <img alt="Star History Chart" src="https://api.star-history.com/chart?repos=cndichengyu/memo-notes&type=date&legend=top-left" />
  </picture>
</a>

---

同系列作品：[地图 · Atlas Maps](https://cndichengyu.github.io/atlas-maps/) · [图书 · Folio Books](https://cndichengyu.github.io/folio-books/) · [输入法 · iOS Keyboard](https://cndichengyu.github.io/ios-keyboard/) · [天气 · Atmos Weather](https://cndichengyu.github.io/atmos-weather/)
