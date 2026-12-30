export interface NavSection {
  value: string
  label: string
}

export interface ShowcaseItem {
  id: string
  badge: string
  badgeColor: string
  title: string
  desc: string
  img: string
  caption: string
}

export interface ShotItem {
  cat: 'notes' | 'tools' | 'browse'
  src: string
  title: string
}

export interface FaqItem {
  value: string
  title: string
  content: string
}

export interface DownloadMirror {
  id: string
  name: string
  prefix: string
  ping?: string
  defaultBadge: string
}

export interface SeriesApp {
  name: string
  enName: string
  tagline: string
  url: string
}

export const SUITE_HUB_URL = 'https://cndichengyu.github.io/apple-suite/'

export const REPO_URL = 'https://github.com/cndichengyu/memo-notes'
export const RELEASES_URL = `${REPO_URL}/releases`
export const ISSUES_URL = `${REPO_URL}/issues`
export const LICENSE_URL = `${REPO_URL}/blob/main/LICENSE`
export const DEFAULT_VERSION = 'v1.9.0'
export const DEFAULT_APK_NAME = 'memo-notes-v1.9.0.apk'
export const DEFAULT_APK_URL = `${REPO_URL}/releases/download/${DEFAULT_VERSION}/${DEFAULT_APK_NAME}`
export const DEFAULT_APK_SIZE = '29.4 MB'

export const DOWNLOAD_MIRRORS: readonly DownloadMirror[] = [
  { id: 'gh-proxy-org', name: '高速线路 1', prefix: 'https://gh-proxy.org/', ping: 'https://gh-proxy.org/', defaultBadge: '测速中' },
  { id: 'gh-proxy-com', name: '高速线路 2', prefix: 'https://gh-proxy.com/', ping: 'https://gh-proxy.com/', defaultBadge: '测速中' },
  { id: 'hk-gh-proxy', name: '高速线路 3', prefix: 'https://hk.gh-proxy.org/', ping: 'https://hk.gh-proxy.org/', defaultBadge: '测速中' },
  { id: 'gh-ddlc', name: '高速线路 4', prefix: 'https://gh.ddlc.top/', ping: 'https://gh.ddlc.top/', defaultBadge: '测速中' },
  { id: 'github', name: 'GitHub 官方直链', prefix: '', defaultBadge: '海外直连' },
]

export const SERIES_APPS: readonly SeriesApp[] = [
  { name: '图书', enName: 'Folio Books', tagline: '拟真卷页与静心排版精装书阅读器', url: 'https://cndichengyu.github.io/folio-books/' },
  { name: '地图', enName: 'Atlas Maps', tagline: '三维矢量视效与液态玻璃地图导航', url: 'https://cndichengyu.github.io/atlas-maps/' },
  { name: '输入法', enName: 'iOS Keyboard', tagline: '原汁原味 iOS 触感反馈与双拼键盘', url: 'https://cndichengyu.github.io/ios-keyboard/' },
  { name: '天气', enName: 'Atmos Weather', tagline: '实时天象粒子与通透气象仪表盘', url: 'https://cndichengyu.github.io/atmos-weather/' },
  { name: '播客', enName: 'Wave Podcasts', tagline: 'iOS 26 液态玻璃与开放 RSS 原生播客', url: 'https://cndichengyu.github.io/wave-podcasts/' },
]

export const NAV_SECTIONS: readonly NavSection[] = [
  { value: 'showcase', label: '交互体验' },
  { value: 'features', label: '核心特性' },
  { value: 'gallery', label: '界面图集' },
  { value: 'darkmode', label: '深色模式' },
  { value: 'download', label: '下载' },
  { value: 'faq', label: '常见问题' },
]

export const SHOWCASE_ITEMS: readonly ShowcaseItem[] = [
  {
    id: 'rich',
    badge: 'Aa',
    badgeColor: '#F08A24',
    title: '精致富文本排版',
    desc: '标题、小标题、副标题、正文与等宽字体；五色文字与柔和同色系高亮底色。',
    img: 'images/note-star.png',
    caption: '多级标题、粗体、橙色高亮、清单勾选与清爽渐变表情自然混排',
  },
  {
    id: 'panel',
    badge: 'B',
    badgeColor: '#AF52DE',
    title: '原生手感 Aa 格式面板',
    desc: '替代输入法位置丝滑展开，不打断输入焦点，随时切换格式与 5 色调色盘。',
    img: 'images/format-panel.png',
    caption: '键盘位置原地弹出 Aa 格式面板，段落、字符样式、高亮、列表与缩进一触即达',
  },
  {
    id: 'media',
    badge: '⊞',
    badgeColor: '#00B5AD',
    title: '图片、长截图、表格与清单',
    desc: '长截图高清保留、双击贴合屏幕宽度与惯性滑动，支持无损保存相册、原图分享与全屏表格编辑。',
    img: 'images/note-travel.png',
    caption: '正文内嵌高分图片、可编辑网格表格、勾选清单与块引用竖线',
  },
  {
    id: 'sketch',
    badge: '✎',
    badgeColor: '#FF2D55',
    title: '随手画两笔的涂鸦板',
    desc: '矢量笔画顺滑跟手，自动按笔迹范围裁边保存为无损插图嵌入当前段落。',
    img: 'images/sketch.png',
    caption: '内置全屏手绘涂鸦画板，支持 6 色画笔、橡皮擦、撤销重做，完成后自动裁边插回正文',
  },
  {
    id: 'gallery',
    badge: '◫',
    badgeColor: '#007AFF',
    title: '文件夹、画廊视图与高亮检索',
    desc: '置顶与日期自动分组、长按多选与批量分享、全文搜索直达正文高亮与上一个/下一个精准跳转。',
    img: 'images/gallery.png',
    caption: '列表与画廊卡片一键切换，长按即刻进入多选，配合自定义文件夹、左滑操作与全文高亮搜索',
  },
]

export const GALLERY_FILTER_OPTIONS = [
  { value: 'all', label: '全部（16）' },
  { value: 'notes', label: '富文本笔记' },
  { value: 'tools', label: '编辑与手绘' },
  { value: 'browse', label: '列表与管理' },
] as const

export const SHOTS: readonly ShotItem[] = [
  { cat: 'notes', src: 'images/note-star.png', title: '富文本排版与高亮' },
  { cat: 'tools', src: 'images/format-panel.png', title: 'Aa 格式面板' },
  { cat: 'notes', src: 'images/note-travel.png', title: '图片、表格与清单' },
  { cat: 'notes', src: 'images/note-meeting.png', title: '会议纪要与等宽代码' },
  { cat: 'tools', src: 'images/sketch.png', title: '手绘涂鸦板' },
  { cat: 'tools', src: 'images/note-sketch.png', title: '涂鸦插图效果' },
  { cat: 'notes', src: 'images/note-todo.png', title: '待办清单与着色' },
  { cat: 'notes', src: 'images/note-reading.png', title: '读书笔记与块引用' },
  { cat: 'notes', src: 'images/note-recipe.png', title: '项目符号与编号混排' },
  { cat: 'notes', src: 'images/note-goals.png', title: '删除线与下划线' },
  { cat: 'browse', src: 'images/folders.png', title: '文件夹管理' },
  { cat: 'browse', src: 'images/list.png', title: '按日期分组列表' },
  { cat: 'browse', src: 'images/gallery.png', title: '画廊卡片视图' },
  { cat: 'browse', src: 'images/menu.png', title: '视图与排序菜单' },
  { cat: 'browse', src: 'images/swipe.png', title: '左滑快捷操作' },
  { cat: 'browse', src: 'images/search.png', title: '全文搜索高亮' },
]

export const FAQ_ITEMS: FaqItem[] = [
  {
    value: 'size',
    title: '为什么安装包大小在 29 MB 左右？',
    content: '应用本身十分精简，主要体积来自随包内置的精美中英文字体（HarmonyOS Sans 与 Inter）以及一整套高清渐变表情资源。内置资源可做到即装即用、无需联网下载，同时你也可以在设置中随时切换为手机系统自带字体或系统表情。',
  },
  {
    value: 'android',
    title: '支持哪些安卓版本？老机型可以使用吗？',
    content: '最低支持 Android 8.0 及以上系统。内置字体、渐变表情与指纹/人脸解锁需要 Android 10 及以上系统支持；Liquid Glass 实时光学折射需要 Android 13 及以上系统（低版本自动回退到高光玻璃质感）。Android 8 / 9 机型同样可以正常使用全部编辑、管理与密码隐私笔记功能。',
  },
  {
    value: 'privacy',
    title: '应用会上传我的备忘录吗？支持跨软件迁移、定期备份和云端还原吗？',
    content: '应用默认完全离线运行，没有官方服务器、账号登录、广告或统计追踪。内置完整的「备份与导入导出」功能，支持导入导出 Markdown、TXT 与 JSON（兼容常见第三方便签迁移），支持本地定期自动备份更新（防卸载与误删丢失）；如需多设备同步，可在设置中配置自己的 WebDAV 网盘（坚果云、Nextcloud、Alist 与家庭 NAS），支持实时双向同步、一键从 WebDAV 还原数据及云端定期历史快照。隐私笔记默认仅留在本机，未开启时首页自动隐藏。',
  },
  {
    value: 'apple',
    title: '可以和 iPhone、iPad 或 Mac 跨端同步笔记吗？',
    content: '可以。在 WebDAV 设置中切换为「开放 Markdown」格式后，应用会按你的文件夹结构生成标准的 Markdown 笔记和图片目录。你在 iPhone、iPad 或 Mac 上用 Obsidian、Taio、1Writer、Typora 等工具连接同一个坚果云或网盘目录，即可双向同步文字、清单、表格与图片，无需提供 Apple ID 密码，安全稳妥。',
  },
  {
    value: 'fonts',
    title: '为什么内置的是 HarmonyOS Sans、Inter 和 Fluent Emoji？',
    content: '苹果的苹方字体与 Apple Color Emoji 受版权保护，仅授权在苹果设备上使用。为了在开源项目中兼顾合规与接近的清爽观感，我们选用了允许随应用免费分发的华为 HarmonyOS Sans、开源的 Inter 字体，以及开源的 Microsoft Fluent Color 表情，同时支持一键切换回系统自带字体与表情。',
  },
]
