(function () {
  'use strict';

  // 1. 深浅色主题切换
  var themeBtn = document.getElementById('theme-toggle');
  if (themeBtn) {
    themeBtn.addEventListener('click', function () {
      var cur = document.documentElement.getAttribute('data-theme');
      var next = cur === 'dark' ? 'light' : 'dark';
      document.documentElement.setAttribute('data-theme', next);
      try { localStorage.setItem('memo-theme', next); } catch (e) {}
    });
  }

  // 2. Hero 三屏联动切换焦点
  var trio = document.getElementById('hero-trio');
  if (trio) {
    var frames = Array.prototype.slice.call(trio.querySelectorAll('.device-frame'));
    frames.forEach(function (frame) {
      frame.addEventListener('click', function () {
        if (frame.classList.contains('device-center')) return;
        var currentCenter = trio.querySelector('.device-center');
        if (!currentCenter) return;
        if (frame.classList.contains('device-left')) {
          frame.classList.remove('device-left');
          frame.classList.add('device-center');
          currentCenter.classList.remove('device-center');
          currentCenter.classList.add('device-left');
        } else if (frame.classList.contains('device-right')) {
          frame.classList.remove('device-right');
          frame.classList.add('device-center');
          currentCenter.classList.remove('device-center');
          currentCenter.classList.add('device-right');
        }
      });
    });
  }

  // 3. 交互式场景预览 Tabs
  var tabs = Array.prototype.slice.call(document.querySelectorAll('.showcase-tab'));
  var previewImg = document.getElementById('showcase-img');
  var previewCap = document.getElementById('showcase-caption');
  tabs.forEach(function (tab) {
    tab.addEventListener('click', function () {
      if (tab.classList.contains('is-active')) return;
      tabs.forEach(function (t) {
        t.classList.remove('is-active');
        t.setAttribute('aria-selected', 'false');
      });
      tab.classList.add('is-active');
      tab.setAttribute('aria-selected', 'true');
      var src = tab.getAttribute('data-img');
      var cap = tab.getAttribute('data-caption');
      if (previewImg && src) {
        previewImg.classList.add('is-switching');
        setTimeout(function () {
          previewImg.src = src;
          previewImg.alt = cap || '界面预览';
          previewImg.classList.remove('is-switching');
        }, 140);
      }
      if (previewCap && cap) previewCap.textContent = cap;
    });
  });

  // 4. 截图画廊分类筛选
  var filterPills = Array.prototype.slice.call(document.querySelectorAll('.filter-pill'));
  var shotCards = Array.prototype.slice.call(document.querySelectorAll('.shot-card'));
  filterPills.forEach(function (pill) {
    pill.addEventListener('click', function () {
      var cat = pill.getAttribute('data-filter');
      filterPills.forEach(function (p) {
        p.classList.remove('is-active');
        p.setAttribute('aria-selected', 'false');
      });
      pill.classList.add('is-active');
      pill.setAttribute('aria-selected', 'true');
      shotCards.forEach(function (card) {
        var match = cat === 'all' || card.getAttribute('data-cat') === cat;
        card.classList.toggle('is-hidden', !match);
        if (match) card.classList.add('is-visible');
      });
    });
  });

  // 5. 全屏截图灯箱
  var lb = document.getElementById('lightbox');
  var lbImg = document.getElementById('lb-img');
  var lbCap = document.getElementById('lb-cap');
  var lbClose = document.getElementById('lb-close');
  var lbPrev = document.getElementById('lb-prev');
  var lbNext = document.getElementById('lb-next');
  var visibleCards = [];
  var currentIdx = 0;

  function showLightbox(idx) {
    if (!visibleCards.length || !lb || !lbImg) return;
    currentIdx = (idx + visibleCards.length) % visibleCards.length;
    var card = visibleCards[currentIdx];
    lbImg.src = card.getAttribute('data-src') || '';
    lbImg.alt = card.getAttribute('data-title') || '';
    if (lbCap) lbCap.textContent = card.getAttribute('data-title') || '';
    lb.hidden = false;
    document.body.style.overflow = 'hidden';
  }

  function closeLightbox() {
    if (!lb) return;
    lb.hidden = true;
    document.body.style.overflow = '';
  }

  shotCards.forEach(function (card) {
    card.addEventListener('click', function () {
      visibleCards = shotCards.filter(function (c) { return !c.classList.contains('is-hidden'); });
      var idx = visibleCards.indexOf(card);
      if (idx >= 0) showLightbox(idx);
    });
  });

  if (lbClose) lbClose.addEventListener('click', closeLightbox);
  if (lbPrev) lbPrev.addEventListener('click', function () { showLightbox(currentIdx - 1); });
  if (lbNext) lbNext.addEventListener('click', function () { showLightbox(currentIdx + 1); });
  if (lb) {
    lb.addEventListener('click', function (e) {
      if (e.target === lb) closeLightbox();
    });
  }
  document.addEventListener('keydown', function (e) {
    if (!lb || lb.hidden) return;
    if (e.key === 'Escape') closeLightbox();
    else if (e.key === 'ArrowLeft') showLightbox(currentIdx - 1);
    else if (e.key === 'ArrowRight') showLightbox(currentIdx + 1);
  });

  // 6. 一键复制（命令 / SHA-256）
  document.querySelectorAll('[data-copy-target]').forEach(function (btn) {
    btn.addEventListener('click', function () {
      var target = document.getElementById(btn.getAttribute('data-copy-target'));
      if (!target) return;
      var text = target.textContent.trim();
      var orig = btn.textContent;
      var done = function () {
        btn.textContent = '已复制';
        setTimeout(function () { btn.textContent = orig; }, 1600);
      };
      if (navigator.clipboard && navigator.clipboard.writeText) {
        navigator.clipboard.writeText(text).then(done).catch(done);
      } else {
        var ta = document.createElement('textarea');
        ta.value = text;
        ta.style.position = 'fixed';
        ta.style.opacity = '0';
        document.body.appendChild(ta);
        ta.select();
        try { document.execCommand('copy'); } catch (e) {}
        document.body.removeChild(ta);
        done();
      }
    });
  });

  // 7. 滚动显现动画
  var reveals = Array.prototype.slice.call(document.querySelectorAll('.reveal'));
  if ('IntersectionObserver' in window) {
    var io = new IntersectionObserver(function (entries) {
      entries.forEach(function (entry) {
        if (entry.isIntersecting) {
          entry.target.classList.add('is-visible');
          io.unobserve(entry.target);
        }
      });
    }, { threshold: 0.08, rootMargin: '0px 0px -30px 0px' });
    reveals.forEach(function (el) { io.observe(el); });
  } else {
    reveals.forEach(function (el) { el.classList.add('is-visible'); });
  }

  // 8. 自动同步最新 GitHub Release 信息（静态版本作为即时兜底）
  fetch('https://api.github.com/repos/cndichengyu/memo-notes/releases/latest', {
    headers: { Accept: 'application/vnd.github+json' }
  })
    .then(function (r) { return r.ok ? r.json() : null; })
    .then(function (rel) {
      if (!rel || !rel.tag_name) return;
      var tag = rel.tag_name;
      var apk = (rel.assets || []).find(function (a) { return /\.apk$/i.test(a.name || ''); });
      var navVer = document.getElementById('nav-ver');
      var dlVer = document.getElementById('dl-version');
      var heroLabel = document.getElementById('hero-dl-label');
      var heroSize = document.getElementById('hero-size');
      var dlMeta = document.getElementById('dl-meta');
      var cardLabel = document.getElementById('card-dl-label');

      if (navVer) navVer.textContent = tag;
      if (dlVer) dlVer.textContent = tag;
      if (heroLabel) heroLabel.textContent = '下载 Android APK · ' + tag;

      if (apk && apk.browser_download_url) {
        ['nav-dl', 'hero-dl', 'card-dl'].forEach(function (id) {
          var a = document.getElementById(id);
          if (a) a.href = apk.browser_download_url;
        });
        if (cardLabel) cardLabel.textContent = '下载 ' + apk.name;
        if (apk.size) {
          var mb = (apk.size / 1e6).toFixed(1) + ' MB';
          if (heroSize) heroSize.textContent = mb;
          if (dlMeta) dlMeta.textContent = 'Android 8.0+ · 约 ' + mb + ' · 完全免费 · GPL-3.0 开源';
        }
      }
    })
    .catch(function () {});
})();
