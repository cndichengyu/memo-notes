<script setup lang="ts">
import { computed, nextTick, onMounted, onUnmounted, ref, watch } from 'vue'
import {
  GlassAccordion,
  GlassButton,
  GlassCard,
  GlassLayer,
  GlassSwitch,
  GlassTabBar,
  GlassTabs,
  sweepFrom,
  sweepPage,
} from '@thegw/liquidglass-vue'
import {
  DEFAULT_APK_NAME,
  DEFAULT_APK_SIZE,
  DEFAULT_APK_URL,
  DEFAULT_VERSION,
  DOWNLOAD_MIRRORS,
  FAQ_ITEMS,
  GALLERY_FILTER_OPTIONS,
  ISSUES_URL,
  LICENSE_URL,
  NAV_SECTIONS,
  RELEASES_URL,
  REPO_URL,
  SERIES_APPS,
  SHOTS,
  SHOWCASE_ITEMS,
  type SeriesApp,
} from './data'

const seriesApps = ref<SeriesApp[]>([...SERIES_APPS])

async function syncSeriesApps() {
  const sources = [
    'https://cndichengyu.github.io/apple-suite/apps.json',
    'https://fastly.jsdelivr.net/gh/cndichengyu/apple-suite@main/docs/apps.json',
    'https://cdn.jsdelivr.net/gh/cndichengyu/apple-suite@main/docs/apps.json',
  ]
  const bucket = Math.floor(Date.now() / 300000)
  for (const base of sources) {
    try {
      const res = await fetch(`${base}?v=${bucket}`, { cache: 'no-cache' })
      if (!res.ok) continue
      const data = await res.json()
      if (Array.isArray(data?.apps) && data.apps.length > 0) {
        const filtered = data.apps
          .filter((a: { id?: string; url?: string }) => a?.url && a.id !== 'memo-notes')
          .map((a: { name?: string; enName?: string; url: string }) => ({
            name: a.name || a.enName || '',
            enName: a.enName || a.name || '',
            url: a.url,
          }))
        if (filtered.length > 0) {
          seriesApps.value = filtered
          return
        }
      }
    } catch {}
  }
}

// 主题状态（与 @thegw/liquidglass-vue 的 html.dark 完整联动）
const themeKey = 'memo-theme'
const dark = ref(document.documentElement.classList.contains('dark'))
let themeSwitching = false

const pillOptics = {
  borderColor: '#ffffff',
  borderAlpha: 0.85,
  borderWidth: 1,
  dark: {
    tintColor: '#1F222B',
    tint: 0.68,
    borderColor: '#ffffff',
    borderAlpha: 0.42,
  },
}

function refreshAllGlass() {
  for (const host of document.querySelectorAll<HTMLElement>('[data-glass-host]')) {
    host.dispatchEvent(new Event('glass-refresh'))
  }
}

function applyTheme(isDark: boolean) {
  document.documentElement.classList.toggle('dark', isDark)
  document.documentElement.setAttribute('data-theme', isDark ? 'dark' : 'light')
  try { localStorage.setItem(themeKey, isDark ? 'dark' : 'light') } catch {}
  void nextTick(() => {
    refreshAllGlass()
    window.requestAnimationFrame(refreshAllGlass)
  })
}

watch(dark, (v) => applyTheme(v), { immediate: true })

function toggleThemeWithSweep(event?: MouseEvent) {
  if (themeSwitching || document.documentElement.hasAttribute('data-sweep')) return
  themeSwitching = true
  const nextDark = !dark.value
  const change = () => {
    dark.value = nextDark
    themeSwitching = false
    return nextTick()
  }
  const el = event?.currentTarget
  if (el instanceof HTMLElement && sweepPage({
    ...sweepFrom(el, 'center'),
    work: Promise.resolve(),
    change,
  })) {
    return
  }
  void change()
}

// 顶部悬浮液态玻璃导航栏状态 + 滚动自动跟随高亮
const activeNav = ref<string | null>('showcase')
const mobileNavItems = [
  { value: 'showcase', label: '体验' },
  { value: 'features', label: '特性' },
  { value: 'gallery', label: '图集' },
  { value: 'download', label: '下载' },
] as const

let scrollLockUntil = 0

function scrollToSection(id: string) {
  activeNav.value = id
  scrollLockUntil = Date.now() + 700
  const target = document.getElementById(id)
  if (target) {
    target.scrollIntoView({ behavior: 'smooth', block: 'start' })
  }
}

function scrollToTop() {
  scrollLockUntil = Date.now() + 600
  window.scrollTo({ top: 0, behavior: 'smooth' })
}

// Hero 三屏联动焦点
type PhoneSlot = 'left' | 'center' | 'right'
const phoneOrder = ref<Record<'list' | 'star' | 'travel', PhoneSlot>>({
  list: 'left',
  star: 'center',
  travel: 'right',
})

function focusPhone(key: 'list' | 'star' | 'travel') {
  const cur = phoneOrder.value[key]
  if (cur === 'center') return
  const centerKey = (Object.keys(phoneOrder.value) as Array<'list' | 'star' | 'travel'>).find(
    (k) => phoneOrder.value[k] === 'center',
  )
  if (!centerKey) return
  phoneOrder.value = {
    ...phoneOrder.value,
    [key]: 'center',
    [centerKey]: cur,
  }
}

// 交互式功能导览
const activeShowcase = ref(0)
const previewSwitching = ref(false)
const displayedShowcase = ref(0)

function selectShowcase(index: number) {
  if (index === activeShowcase.value) return
  activeShowcase.value = index
  previewSwitching.value = true
  window.setTimeout(() => {
    displayedShowcase.value = index
    previewSwitching.value = false
  }, 130)
}

// 界面图集筛选 + 全屏灯箱
const galleryFilter = ref<string | null>('all')
const filteredShots = computed(() => {
  const f = galleryFilter.value ?? 'all'
  return f === 'all' ? SHOTS : SHOTS.filter((s) => s.cat === f)
})

const lightboxIdx = ref<number | null>(null)
const lightboxShot = computed(() =>
  lightboxIdx.value === null ? null : filteredShots.value[lightboxIdx.value] ?? null,
)

function openLightbox(index: number) {
  lightboxIdx.value = index
  document.body.style.overflow = 'hidden'
}

function closeLightbox() {
  lightboxIdx.value = null
  document.body.style.overflow = ''
}

function stepLightbox(delta: number) {
  if (lightboxIdx.value === null || !filteredShots.value.length) return
  const n = filteredShots.value.length
  lightboxIdx.value = (lightboxIdx.value + delta + n) % n
}

function onKeydown(e: KeyboardEvent) {
  if (lightboxIdx.value === null) return
  if (e.key === 'Escape') closeLightbox()
  else if (e.key === 'ArrowLeft') stepLightbox(-1)
  else if (e.key === 'ArrowRight') stepLightbox(1)
}

// FAQ 液态玻璃手风琴（默认展开第一条）
const openFaqs = ref<string[]>(['size'])

// 请开发者喝杯咖啡赞赏渠道（默认微信首选）
const payChannel = ref<'wechat' | 'alipay'>('wechat')

// 自动同步最新版本 + 国内多节点自动测速优选
const version = ref(DEFAULT_VERSION)
const apkName = ref(DEFAULT_APK_NAME)
const rawApkUrl = ref(DEFAULT_APK_URL)
const apkSize = ref(DEFAULT_APK_SIZE)

const selectedMirrorIdx = ref(0)
const mirrorMenuOpen = ref(false)
const mirrorDropdownRef = ref<HTMLElement | null>(null)
const mirrorLatencies = ref<Record<number, string>>(
  Object.fromEntries(DOWNLOAD_MIRRORS.map((m, idx) => [idx, m.defaultBadge])),
)
const mirrorBtnLabel = ref('切换下载节点')
const autoPickedInfo = ref<{ name: string; ms: number } | null>(null)

function mirrorUrl(idx: number): string {
  const m = DOWNLOAD_MIRRORS[idx] ?? DOWNLOAD_MIRRORS[0]
  return `${m.prefix}${rawApkUrl.value}`
}

const activeMirror = computed(() => DOWNLOAD_MIRRORS[selectedMirrorIdx.value] ?? DOWNLOAD_MIRRORS[0])
const activeDownloadUrl = computed(() => mirrorUrl(selectedMirrorIdx.value))

const mirrorStatusText = computed(() => {
  const m = activeMirror.value
  if (autoPickedInfo.value && autoPickedInfo.value.name === m.name) {
    return `已优选最快国内节点：${m.name} (${autoPickedInfo.value.ms}ms) · ${apkSize.value} · 免费开源无广告`
  }
  const lat = mirrorLatencies.value[selectedMirrorIdx.value]
  if (m.prefix === '') {
    return `当前下载线路：${m.name} · ${apkSize.value} · 免费开源无广告`
  }
  if (lat && lat.endsWith('ms')) {
    return `当前下载节点：${m.name} (${lat}) · ${apkSize.value} · 免费开源无广告`
  }
  return `正在自动优选最快国内节点 · ${apkSize.value} · 免费开源无广告`
})

function selectMirror(idx: number, closeMenu = true) {
  selectedMirrorIdx.value = idx
  const m = DOWNLOAD_MIRRORS[idx]
  if (m) mirrorBtnLabel.value = m.prefix ? m.name : 'GitHub 直链'
  if (closeMenu) mirrorMenuOpen.value = false
}

function toggleMirrorMenu(e: MouseEvent) {
  e.stopPropagation()
  mirrorMenuOpen.value = !mirrorMenuOpen.value
}

function onDocClick(e: MouseEvent) {
  if (!mirrorMenuOpen.value) return
  const el = mirrorDropdownRef.value
  if (el && e.target instanceof Node && !el.contains(e.target)) {
    mirrorMenuOpen.value = false
  }
}

function downloadApk(url: string = activeDownloadUrl.value) {
  const a = document.createElement('a')
  a.href = url
  a.rel = 'noopener noreferrer'
  document.body.appendChild(a)
  a.click()
  a.remove()
}

function openExternal(url: string) {
  window.open(url, '_blank', 'noopener,noreferrer')
}

let sectionObserver: IntersectionObserver | null = null

function probeDownloadMirrors() {
  let picked = false
  DOWNLOAD_MIRRORS.forEach((m, idx) => {
    if (!m.ping) return
    const t0 = performance.now()
    const ctrl = new AbortController()
    const timer = window.setTimeout(() => ctrl.abort(), 3200)
    fetch(m.ping, { mode: 'no-cors', cache: 'no-store', signal: ctrl.signal })
      .then(() => {
        window.clearTimeout(timer)
        const ms = Math.max(12, Math.round(performance.now() - t0))
        mirrorLatencies.value = { ...mirrorLatencies.value, [idx]: `${ms}ms` }
        if (!picked) {
          picked = true
          selectedMirrorIdx.value = idx
          mirrorBtnLabel.value = m.name
          autoPickedInfo.value = { name: m.name, ms }
        }
      })
      .catch(() => {
        window.clearTimeout(timer)
        mirrorLatencies.value = { ...mirrorLatencies.value, [idx]: '较慢' }
      })
  })
}

async function syncLatestVersion() {
  try {
    const res = await fetch(`./version.json?t=${Date.now()}`, { cache: 'no-store' })
    if (res.ok) {
      const data = await res.json()
      if (data?.versionName) {
        version.value = data.tag || `v${String(data.versionName).replace(/^v/i, '')}`
        if (data.apkName) apkName.value = data.apkName
        if (data.apkUrl) rawApkUrl.value = data.apkUrl
        if (data.apkSize) apkSize.value = `${(data.apkSize / 1e6).toFixed(1)} MB`
        return
      }
    }
  } catch {}

  try {
    const res = await fetch('https://api.github.com/repos/cndichengyu/memo-notes/releases/latest', {
      headers: { Accept: 'application/vnd.github+json' },
    })
    if (!res.ok) return
    const rel = await res.json()
    if (!rel?.tag_name) return
    version.value = rel.tag_name
    const apk = (rel.assets || []).find((a: { name?: string }) => /\.apk$/i.test(a.name || ''))
    if (apk?.browser_download_url) {
      rawApkUrl.value = apk.browser_download_url
      if (apk.name) apkName.value = apk.name
      if (apk.size) apkSize.value = `${(apk.size / 1e6).toFixed(1)} MB`
    }
  } catch {}
}

onMounted(() => {
  window.addEventListener('keydown', onKeydown)
  document.addEventListener('click', onDocClick)

  // 监听滚动同步顶部悬浮 GlassTabBar 液态透镜
  const sectionIds = NAV_SECTIONS.map((s) => s.value)
  sectionObserver = new IntersectionObserver(
    (entries) => {
      if (Date.now() < scrollLockUntil) return
      const visible = entries
        .filter((e) => e.isIntersecting)
        .sort((a, b) => b.intersectionRatio - a.intersectionRatio)
      if (visible[0]?.target.id) {
        activeNav.value = visible[0].target.id
      }
    },
    { rootMargin: '-28% 0px -52% 0px', threshold: [0.1, 0.35, 0.6] },
  )
  for (const id of sectionIds) {
    const el = document.getElementById(id)
    if (el) sectionObserver.observe(el)
  }

  probeDownloadMirrors()
  void syncLatestVersion()
  void syncSeriesApps()
})

onUnmounted(() => {
  window.removeEventListener('keydown', onKeydown)
  document.removeEventListener('click', onDocClick)
  sectionObserver?.disconnect()
  document.body.style.overflow = ''
})
</script>

<template>
  <div class="page-shell" id="top">
    <!-- 背景柔和光晕：让顶部液态玻璃栏与所有玻璃卡片实时折射出通透质感 -->
    <div class="ambient-canvas" aria-hidden="true">
      <div class="ambient-orb orb-gold" />
      <div class="ambient-orb orb-sky" />
      <div class="ambient-orb orb-rose" />
    </div>

    <!-- 顶部悬浮 Liquid Glass 导航栏 -->
    <header class="floating-header" data-sweep-above>
      <div class="nav-inner">
        <a href="#top" class="brand-pill" data-glass-host="" aria-label="备忘录首页" @click.prevent="scrollToTop">
          <GlassLayer :tint="0.64" :blur="8" :pull="true" :optics="pillOptics" />
          <img src="images/icon.png" alt="备忘录图标" class="brand-icon" width="30" height="30" />
          <span class="brand-name">备忘录</span>
          <span class="brand-ver">{{ version }}</span>
        </a>

        <div class="nav-center">
          <GlassTabBar
            v-model="activeNav"
            :items="NAV_SECTIONS"
            label="主导航"
            mode="text"
            inline
            :collapse-on-scroll="false"
            :tint="0.62"
            :blur="8"
            @update:model-value="scrollToSection"
          />
        </div>

        <div class="nav-actions">
          <GlassButton
            class="glass-circle-btn"
            :aria-label="dark ? '切换浅色模式' : '切换深色模式'"
            :title="dark ? '切换浅色模式' : '切换深色模式'"
            @click="toggleThemeWithSweep"
          >
            <svg v-if="dark" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.9" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
              <circle cx="12" cy="12" r="4" />
              <path d="M12 2v2M12 20v2M4.93 4.93l1.41 1.41M17.66 17.66l1.41 1.41M2 12h2M20 12h2M6.34 17.66l-1.41 1.41M19.07 4.93l-1.41 1.41" />
            </svg>
            <svg v-else viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.9" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
              <path d="M21 12.79A9 9 0 1 1 11.21 3 7 7 0 0 0 21 12.79z" />
            </svg>
          </GlassButton>

          <GlassButton
            class="glass-circle-btn"
            aria-label="访问 GitHub 仓库"
            title="GitHub 开源仓库"
            @click="openExternal(REPO_URL)"
          >
            <svg viewBox="0 0 24 24" fill="currentColor" aria-hidden="true">
              <path d="M12 2C6.477 2 2 6.484 2 12.017c0 4.425 2.865 8.18 6.839 9.504.5.092.682-.217.682-.483 0-.237-.008-.868-.013-1.703-2.782.605-3.369-1.343-3.369-1.343-.454-1.158-1.11-1.466-1.11-1.466-.908-.62.069-.608.069-.608 1.003.07 1.53 1.032 1.53 1.032.892 1.53 2.341 1.088 2.91.832.092-.647.35-1.088.636-1.338-2.22-.253-4.555-1.113-4.555-4.951 0-1.093.39-1.988 1.029-2.688-.103-.253-.446-1.272.098-2.65 0 0 .84-.27 2.75 1.026A9.564 9.564 0 0 1 12 6.844a9.59 9.59 0 0 1 2.504.337c1.909-1.296 2.747-1.027 2.747-1.027.546 1.379.202 2.398.1 2.651.64.7 1.028 1.595 1.028 2.688 0 3.848-2.339 4.695-4.566 4.943.359.309.678.92.678 1.855 0 1.338-.012 2.419-.012 2.747 0 .268.18.58.688.482A10.019 10.019 0 0 0 22 12.017C22 6.484 17.522 2 12 2z" />
            </svg>
          </GlassButton>

          <GlassButton
            material="tinted"
            class="btn-gold-glass nav-dl-btn"
            @click="downloadApk()"
          >
            高速下载
          </GlassButton>
        </div>
      </div>
    </header>

    <!-- 移动端底部液态玻璃导航栏 -->
    <div class="mobile-dock" data-sweep-above>
      <GlassTabBar
        v-model="activeNav"
        :items="mobileNavItems"
        label="页面导航"
        mode="text"
        inline
        :collapse-on-scroll="false"
        :tint="0.64"
        :blur="9"
        @update:model-value="scrollToSection"
      />
    </div>

    <main>
      <!-- Hero 主视觉区 -->
      <section class="hero">
        <div class="container hero-grid">
          <div class="hero-copy">
            <div class="eyebrow-pill" data-glass-host="">
              <GlassLayer :tint="0.64" :blur="6" :pull="false" :swell="false" :optics="pillOptics" />
              <span class="eyebrow-dot" />
              <span>安卓原生体验 · 本地优先 · 支持 WebDAV · 免费开源</span>
            </div>

            <h1 class="hero-title">
              把熟悉的好手感，<br />
              <span class="title-accent">完整带到安卓。</span>
            </h1>

            <p class="hero-desc">
              <strong>备忘录（Memo Notes）</strong> 是一款参考 iOS 视觉层次与交互细节打造的安卓原生富文本备忘录。全面适配 <strong>120Hz 高刷流畅渲染</strong>、<strong>桌面小组件</strong>与<strong>平板横屏多栏分屏</strong>，支持多级排版、勾选清单、内嵌表格、手绘涂鸦、隐私笔记锁、<strong>WebDAV 原生与开放 Markdown 双模式同步</strong>（可与 iPhone / Mac 跨端互通）、可选 <strong>Liquid Glass 液态玻璃</strong>质感与高清渐变表情，默认本地离线，无广告无追踪。
            </p>

            <div class="hero-cta">
              <GlassButton
                material="tinted"
                size="lg"
                icon-position="start"
                class="btn-gold-glass hero-cta-btn"
                @click="downloadApk()"
              >
                <template #icon>
                  <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.1" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
                    <path d="M21 15v4a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-4" />
                    <polyline points="7 10 12 15 17 10" />
                    <line x1="12" y1="15" x2="12" y2="3" />
                  </svg>
                </template>
                免费高速下载 · {{ version }}
              </GlassButton>

              <div ref="mirrorDropdownRef" class="mirror-dropdown" :class="{ open: mirrorMenuOpen }">
                <GlassButton
                  material="clear"
                  size="lg"
                  icon-position="end"
                  class="btn-clear-glass hero-cta-btn mirror-trigger-btn"
                  :aria-expanded="mirrorMenuOpen"
                  aria-controls="hero-mirror-menu"
                  @click="toggleMirrorMenu"
                >
                  {{ mirrorBtnLabel }}
                  <template #icon>
                    <svg
                      class="mirror-chevron"
                      :class="{ 'is-open': mirrorMenuOpen }"
                      viewBox="0 0 24 24"
                      fill="none"
                      stroke="currentColor"
                      stroke-width="2.2"
                      stroke-linecap="round"
                      stroke-linejoin="round"
                      aria-hidden="true"
                    >
                      <polyline points="6 9 12 15 18 9" />
                    </svg>
                  </template>
                </GlassButton>

                <div id="hero-mirror-menu" class="mirror-menu" role="menu">
                  <div class="mirror-menu-title">自动测速国内加速线路 · {{ apkSize }}</div>
                  <a
                    v-for="(m, idx) in DOWNLOAD_MIRRORS"
                    :key="m.id"
                    class="mirror-item"
                    :class="{ active: selectedMirrorIdx === idx }"
                    role="menuitem"
                    :href="mirrorUrl(idx)"
                    rel="noopener noreferrer"
                    @click="selectMirror(idx)"
                  >
                    <span>{{ m.name }}</span>
                    <em class="ms-val">{{ mirrorLatencies[idx] }}</em>
                  </a>
                </div>
              </div>
            </div>

            <p class="hero-status" aria-live="polite">
              <i class="dot-live" />
              <span>{{ mirrorStatusText }}</span>
            </p>

            <ul class="hero-facts" aria-label="应用概览">
              <li><strong>Android 8.0+</strong><span>系统要求</span></li>
              <li><strong>{{ apkSize }}</strong><span>含字体与高清表情</span></li>
              <li><strong>WebDAV 同步</strong><span>个人网盘 · 无官方云</span></li>
              <li><strong>免费开源</strong><span>无广告 · 永久免费</span></li>
            </ul>
          </div>

          <div class="hero-stage" aria-label="应用三屏联动展示">
            <div class="phone-trio">
              <figure
                class="device-frame"
                :class="`device-${phoneOrder.list}`"
                @click="focusPhone('list')"
              >
                <img src="images/list.png" alt="按置顶与时间分组的备忘录列表" loading="eager" />
              </figure>
              <figure
                class="device-frame"
                :class="`device-${phoneOrder.star}`"
                @click="focusPhone('star')"
              >
                <img src="images/note-star.png" alt="富文本排版、彩色高亮与高清表情效果" loading="eager" />
              </figure>
              <figure
                class="device-frame"
                :class="`device-${phoneOrder.travel}`"
                @click="focusPhone('travel')"
              >
                <img src="images/note-travel.png" alt="图文混排、可编辑表格与勾选清单" loading="eager" />
              </figure>
            </div>
            <p class="stage-hint">点击左右屏幕可切换焦点视图</p>
          </div>
        </div>
      </section>

      <!-- 交互式功能导览 -->
      <section class="section showcase-section" id="showcase">
        <div class="container">
          <div class="section-head">
            <p class="kicker">INTERACTIVE PREVIEW</p>
            <h2>从速记到长文，每一处交互都顺手</h2>
            <p class="section-sub">点击下方场景，直观查看编辑器、格式面板、表格手绘与检索管理的真实界面。</p>
          </div>

          <div class="refract-stage">
            <div class="refract-ribbon" aria-hidden="true" />
            <GlassCard class="showcase-glass-card" :blur="10" :tint="0.68">
              <div class="showcase-grid">
                <div class="showcase-tabs" role="tablist" aria-label="核心场景预览">
                  <button
                    v-for="(item, idx) in SHOWCASE_ITEMS"
                    :key="item.id"
                    type="button"
                    class="showcase-tab"
                    :class="{ 'is-active': activeShowcase === idx }"
                    role="tab"
                    :aria-selected="activeShowcase === idx"
                    @click="selectShowcase(idx)"
                  >
                    <span class="tab-badge" :style="{ '--badge-c': item.badgeColor }">{{ item.badge }}</span>
                    <span class="tab-body">
                      <strong>{{ item.title }}</strong>
                      <span>{{ item.desc }}</span>
                    </span>
                  </button>
                </div>

                <div class="showcase-preview">
                  <div class="preview-phone">
                    <img
                      :src="SHOWCASE_ITEMS[displayedShowcase].img"
                      :alt="SHOWCASE_ITEMS[displayedShowcase].title"
                      :class="{ 'is-switching': previewSwitching }"
                    />
                  </div>
                  <p class="preview-caption">{{ SHOWCASE_ITEMS[displayedShowcase].caption }}</p>
                </div>
              </div>
            </GlassCard>
          </div>
        </div>
      </section>

      <!-- Bento 核心特性（全部采用液态玻璃卡片） -->
      <section class="section" id="features">
        <div class="container">
          <div class="section-head">
            <p class="kicker">FEATURES</p>
            <h2>为日常记录打磨的每一处细节</h2>
            <p class="section-sub">去掉云账号、订阅弹窗与臃肿框架，把精力全部留给排版、质感与流畅度。</p>
          </div>

          <div class="refract-stage">
            <div class="refract-ribbon" aria-hidden="true" />
            <div class="bento-grid">
              <!-- 卡片 1：富文本色板 -->
              <GlassCard class="bento-glass-card bento-span-4" :blur="8" :tint="0.68">
                <div class="bento-top">
                  <span class="bento-tag">富文本编辑</span>
                  <h3>全套格式与行首快捷语法</h3>
                  <p>
                    支持标题、小标题、副标题、正文与等宽 5 档段落样式，以及粗体、斜体、下划线、删除线、块引用和多级缩进。行首输入 <code>- </code>、<code>* </code>、<code>1. </code> 或 <code>[] </code> 即可自动转为列表，支持随时撤销重做与备忘录内查找。
                  </p>
                </div>
                <div class="highlight-demo" aria-label="五种文字高亮配色示例">
                  <span class="hl-chip hl-purple">紫色高亮</span>
                  <span class="hl-chip hl-pink">粉色高亮</span>
                  <span class="hl-chip hl-orange">橙色重点</span>
                  <span class="hl-chip hl-mint">薄荷标注</span>
                  <span class="hl-chip hl-blue">蓝色摘录</span>
                </div>
              </GlassCard>

              <!-- 卡片 2：WebDAV 同步与隐私笔记 -->
              <GlassCard class="bento-glass-card bento-span-2" :blur="8" :tint="0.68">
                <div>
                  <div class="bento-icon-wrap" style="--ic-bg: rgba(52, 199, 89, 0.16); --ic-fg: #28A745;">
                    <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
                      <path d="M12 22s8-4 8-10V5l-8-3-8 3v7c0 6 8 10 8 10z" />
                      <polyline points="9 12 11 14 15 10" />
                    </svg>
                  </div>
                  <h3>WebDAV 云同步 + 隐私笔记锁</h3>
                  <p>
                    默认纯本地离线，也可接入<strong>坚果云、Nextcloud、Alist 与家庭 NAS</strong>双向同步，支持<strong>原生无损</strong>与<strong>开放 Markdown 跨端互通</strong>（可与 iPhone / Mac 双向编辑），并实时显示同步进度。隐私笔记支持清脆触感的指纹、人脸或独立密码解锁，默认仅留本机，未开启时首页自动隐藏。
                  </p>
                </div>
              </GlassCard>

              <!-- 卡片 3：字体与渐变表情 -->
              <GlassCard class="bento-glass-card bento-span-3" :blur="8" :tint="0.68">
                <div>
                  <div class="bento-icon-wrap" style="--ic-bg: rgba(227, 168, 15, 0.16); --ic-fg: #D49600;">
                    <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
                      <circle cx="12" cy="12" r="10" />
                      <path d="M8 14s1.5 2 4 2 4-2 4-2" />
                      <line x1="9" y1="9" x2="9.01" y2="9" />
                      <line x1="15" y1="9" x2="15.01" y2="9" />
                    </svg>
                  </div>
                  <h3>精致字体与高清渐变表情</h3>
                  <p>
                    内置 <strong>HarmonyOS Sans</strong>、<strong>Inter</strong> 字体与清爽锐利的 <strong>Fluent 渐变表情</strong>；设置中支持一键实时切换为手机系统自带字体与系统表情，随心所选。
                  </p>
                </div>
              </GlassCard>

              <!-- 卡片 4：液态玻璃（内置真可拖拽体验的透明玻璃开关） -->
              <GlassCard class="bento-glass-card bento-span-3" :blur="8" :tint="0.68">
                <div>
                  <div class="bento-icon-wrap" style="--ic-bg: rgba(0, 122, 255, 0.15); --ic-fg: #007AFF;">
                    <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
                      <polygon points="13 2 3 14 12 14 11 22 21 10 12 10 13 2" />
                    </svg>
                  </div>
                  <h3>轻快原生与统一液态玻璃手感</h3>
                  <p>
                    设置中一键开启 <strong>Liquid Glass 液态玻璃</strong>：全界面统一的跟手果冻拉伸、随指滑动高光、丝滑编辑面板过渡与透明玻璃开关；同时支持通过系统分享直接接收其他应用的富文本与图片。
                  </p>
                </div>
                <div class="bento-switch-box">
                  <GlassSwitch
                    v-model="dark"
                    label="深色外观"
                    description="拖动或点击透明玻璃开关"
                    color="#34C759"
                    :theme="dark ? 'dark' : 'light'"
                    size="md"
                    label-side="left"
                  />
                </div>
              </GlassCard>

              <!-- 卡片 5：清爽组织与手势 -->
              <GlassCard class="bento-glass-card bento-span-6" :blur="8" :tint="0.68">
                <div class="bento-split">
                  <div class="bento-top">
                    <span class="bento-tag">组织与效率</span>
                    <h3>轻盈悬浮交互与完整管理体验</h3>
                    <p>
                      自定义文件夹、置顶备忘录、列表与画廊双视图切换、按日期或标题排序、左滑快捷置顶移动删除、批量多选、保留 30 天的「最近删除」回收站，以及顺滑跟手的侧滑返回手势。
                    </p>
                  </div>
                  <div class="mini-pair">
                    <img src="images/swipe.png" alt="左滑快捷操作" loading="lazy" />
                    <img src="images/search.png" alt="全文搜索关键词高亮" loading="lazy" />
                  </div>
                </div>
              </GlassCard>
            </div>
          </div>
        </div>
      </section>

      <!-- 全量界面图集（采用 GlassTabs 液态滑动分段控件） -->
      <section class="section gallery-section" id="gallery">
        <div class="container">
          <div class="section-head">
            <p class="kicker">SCREENSHOTS</p>
            <h2>更多真实界面截图</h2>
            <p class="section-sub">全部截图直接来自真机与模拟器运行画面，点击任意卡片可放大浏览。</p>
          </div>

          <div class="filter-wrap">
            <GlassTabs
              v-model="galleryFilter"
              :options="GALLERY_FILTER_OPTIONS"
              label="截图分类筛选"
              size="lg"
            />
          </div>

          <div class="shot-grid">
            <figure
              v-for="(shot, i) in filteredShots"
              :key="shot.src"
              class="shot-card"
              @click="openLightbox(i)"
            >
              <div class="shot-frame">
                <img :src="shot.src" :alt="shot.title" loading="lazy" />
              </div>
              <figcaption>{{ shot.title }}</figcaption>
            </figure>
          </div>
        </div>
      </section>

      <!-- 深色模式专属展区 -->
      <section class="dark-showcase" id="darkmode">
        <div class="container">
          <div class="dark-head">
            <p class="kicker kicker-gold">DARK MODE</p>
            <h2>夜幕之下，同样通透克制</h2>
            <p class="dark-sub">
              完整适配系统深浅色切换：纯黑 OLED 底色、柔和提亮的五色高亮底纹、自动反转的表格网格与手绘画板墨色，以及实时同步的状态栏对比度，夜间记录不刺眼。
            </p>
          </div>
          <div class="dark-banner">
            <img src="images/dark.png" alt="备忘录深色模式四屏预览" loading="lazy" />
          </div>
        </div>
      </section>

      <!-- 下载区与液态玻璃 FAQ -->
      <section class="section download-section" id="download">
        <div class="container">
          <div class="refract-stage">
            <div class="refract-ribbon" aria-hidden="true" />
            <GlassCard class="download-glass-card" :blur="10" :tint="0.68">
              <div class="download-inner">
                <div class="dl-left">
                  <img src="images/icon.png" alt="备忘录图标" class="dl-icon" width="76" height="76" />
                  <div>
                    <div class="dl-title-row">
                      <h2>立即下载 备忘录</h2>
                      <span class="dl-badge">{{ version }}</span>
                    </div>
                    <p class="dl-meta">Android 8.0+ · 约 {{ apkSize }} · 支持应用内高速更新 · 开源无广告</p>
                    <div class="dl-mirrors" role="group" aria-label="选择高速下载线路">
                      <span class="dl-mirrors-label">下载节点</span>
                      <button
                        v-for="(m, idx) in DOWNLOAD_MIRRORS"
                        :key="m.id"
                        type="button"
                        class="dl-mirror-chip"
                        :class="{ active: selectedMirrorIdx === idx }"
                        @click="selectMirror(idx, false)"
                      >
                        <span>{{ m.prefix ? m.name : 'GitHub 直链' }}</span>
                        <em v-if="mirrorLatencies[idx]?.endsWith('ms')" class="chip-ms">{{ mirrorLatencies[idx] }}</em>
                      </button>
                    </div>
                  </div>
                </div>
                <div class="dl-actions">
                  <GlassButton
                    material="tinted"
                    size="lg"
                    icon-position="start"
                    class="btn-gold-glass hero-cta-btn"
                    @click="downloadApk()"
                  >
                    <template #icon>
                      <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.1" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
                        <path d="M21 15v4a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-4" />
                        <polyline points="7 10 12 15 17 10" />
                        <line x1="12" y1="15" x2="12" y2="3" />
                      </svg>
                    </template>
                    高速下载 {{ apkName }}
                  </GlassButton>
                  <GlassButton
                    material="clear"
                    size="md"
                    class="btn-clear-glass"
                    @click="openExternal(RELEASES_URL)"
                  >
                    查看全部版本与更新日志
                  </GlassButton>
                </div>
              </div>
            </GlassCard>
          </div>

          <div class="faq-wrap" id="faq">
            <h3 class="faq-heading">常见问题</h3>
            <div class="faq-accordion-host">
              <GlassAccordion
                v-model="openFaqs"
                variant="tiles"
                :multiple="true"
                :items="FAQ_ITEMS"
                :tint="0.72"
                :blur="8"
              />
            </div>
          </div>

          <!-- 请开发者喝杯咖啡（微信首选 / 支付宝切换） -->
          <div class="support-wrap" id="support">
            <div class="refract-stage">
              <div class="refract-ribbon" aria-hidden="true" />
              <GlassCard class="support-glass-card" :blur="10" :tint="0.70">
                <div class="support-grid">
                  <div class="support-copy">
                    <p class="kicker">独立开发 · 开源无广告</p>
                    <h3>请开发者喝杯咖啡 ☕</h3>
                    <p class="support-desc">
                      备忘录（Memo Notes）由个人独立打磨并长期开源维护，默认纯本地离线、零广告零追踪，持续跟进富文本排版、液态玻璃手感与跨端同步体验。如果它让你的日常记录更加顺手舒心，欢迎随心请作者喝杯咖啡。
                    </p>
                    <div class="pay-seg" role="tablist" aria-label="选择赞赏方式">
                      <button
                        type="button"
                        role="tab"
                        class="pay-tab"
                        :class="{ 'is-active is-wechat': payChannel === 'wechat' }"
                        :aria-selected="payChannel === 'wechat'"
                        @click="payChannel = 'wechat'"
                      >
                        微信支付（首选）
                      </button>
                      <button
                        type="button"
                        role="tab"
                        class="pay-tab"
                        :class="{ 'is-active is-alipay': payChannel === 'alipay' }"
                        :aria-selected="payChannel === 'alipay'"
                        @click="payChannel = 'alipay'"
                      >
                        支付宝赞赏
                      </button>
                    </div>
                    <p class="pay-note">
                      {{ payChannel === 'wechat' ? '打开微信「扫一扫」即可随心赞赏，感谢每一份鼓励。' : '打开支付宝「扫一扫」即可随心赞赏，感谢每一份鼓励。' }}
                    </p>
                  </div>

                  <div class="qr-stage">
                    <div class="qr-card" :class="payChannel === 'wechat' ? 'qr-wechat' : 'qr-alipay'">
                      <span class="qr-badge">
                        {{ payChannel === 'wechat' ? '微信扫一扫 · 请喝咖啡' : '支付宝扫一扫 · 请喝咖啡' }}
                      </span>
                      <div class="qr-img-box">
                        <img
                          :src="payChannel === 'wechat' ? 'images/qr_wechat.png' : 'images/qr_alipay.png'"
                          :alt="payChannel === 'wechat' ? '微信收款码' : '支付宝收款码'"
                          width="196"
                          height="196"
                          loading="lazy"
                        />
                      </div>
                      <span class="qr-hint">
                        {{ payChannel === 'wechat' ? '打开微信「扫一扫」' : '打开支付宝「扫一扫」' }}
                      </span>
                    </div>
                  </div>
                </div>
              </GlassCard>
            </div>
          </div>
        </div>
      </section>
    </main>

    <!-- 页脚 -->
    <footer class="footer">
      <div class="container footer-inner">
        <div class="footer-top">
          <div class="footer-brand">
            <img src="images/icon.png" alt="" width="24" height="24" />
            <span><strong>备忘录 · Memo Notes</strong> — 代码基于 GPL-3.0 协议开源</span>
          </div>
          <div class="footer-series" aria-label="同系列作品">
            <span class="footer-series-label">同系列</span>
            <a
              v-for="app in seriesApps"
              :key="app.url"
              :href="app.url"
              :title="`${app.name} · ${app.enName}`"
              target="_blank"
              rel="noopener noreferrer"
            >
              {{ app.name }}
            </a>
          </div>
        </div>
        <div class="footer-links">
          <a :href="REPO_URL" target="_blank" rel="noopener noreferrer">GitHub 仓库</a>
          <a :href="RELEASES_URL" target="_blank" rel="noopener noreferrer">版本发布</a>
          <a :href="ISSUES_URL" target="_blank" rel="noopener noreferrer">问题反馈</a>
          <a :href="LICENSE_URL" target="_blank" rel="noopener noreferrer">GPL-3.0 许可</a>
        </div>
        <p class="footer-credits">
          第三方资源声明：中文界面与正文字体采用 <strong>HarmonyOS Sans SC</strong>（遵循 HarmonyOS Sans Fonts License Agreement，随应用原样分发）；英文与数字采用 <strong>Inter</strong>（SIL OFL 1.1）；表情基于 <strong>Microsoft Fluent Emoji Color</strong>（MIT License）；液态玻璃组件与光学物理参数基于 <strong>bilalgursen/liquid-glass</strong> 与 <strong>LiquidGlass-Vue</strong>（MIT License）。
        </p>
      </div>
    </footer>

    <!-- 全屏图片灯箱（液态玻璃悬浮控制钮） -->
    <div
      v-if="lightboxShot"
      class="lightbox"
      role="dialog"
      aria-modal="true"
      aria-label="截图预览"
      @click.self="closeLightbox"
    >
      <GlassButton class="lb-ctrl lb-close" aria-label="关闭预览" @click="closeLightbox">✕</GlassButton>
      <GlassButton class="lb-ctrl lb-prev" aria-label="上一张" @click="stepLightbox(-1)">‹</GlassButton>
      <figure class="lb-figure">
        <img :src="lightboxShot.src" :alt="lightboxShot.title" />
        <figcaption>{{ lightboxShot.title }}</figcaption>
      </figure>
      <GlassButton class="lb-ctrl lb-next" aria-label="下一张" @click="stepLightbox(1)">›</GlassButton>
    </div>
  </div>
</template>
