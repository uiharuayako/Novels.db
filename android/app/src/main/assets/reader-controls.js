(() => {
  // A download attribute bypasses WebView's URL handler. Hand the link to
  // native navigation before Chromium fetches a second copy of the original.
  if (!window.__novelsDownloadListener) {
    window.__novelsDownloadListener = true;
    document.addEventListener('click', event => {
      const link = event.target.closest?.('a[download][href]');
      if (!link || event.defaultPrevented || link.origin !== location.origin ||
          !/\/download\/(?:book\/[a-f0-9]{32}|file)$/.test(link.pathname)) return;
      event.preventDefault();
      location.assign(link.href);
    });
  }
  const reader = document.getElementById('reader-app');
  if (!reader) return '';
  const html = document.documentElement;
  const stage = document.getElementById('page-area');
  let finishMotion;
  const settings = window.novelsAndroid || (window.novelsAndroid = {
    setInk(enabled) {
      this.ink = enabled;
      document.documentElement.toggleAttribute('data-novels-android-ink', enabled);
      if (enabled) finishMotion?.();
    },
    useNativeBack() {
      const back = reader.querySelector('.reader-toolbar-left a');
      if (!back) return;
      back.href = 'novels-reader://back';
      back.title = '返回上一页';
      back.setAttribute('aria-label', back.title);
    },
    page(direction) {
      const stage = document.getElementById('page-area');
      if (!stage || document.querySelector('dialog[open]')) return;
      let active = document.activeElement;
      while (active?.contentDocument?.activeElement) active = active.contentDocument.activeElement;
      if (active?.matches('input, textarea, select, [contenteditable]:not([contenteditable="false"])')) return;
      if (reader.classList.contains('reader-paged-mode') && (active?.matches('button, a[href]')
        || active?.ownerDocument.getSelection()?.isCollapsed === false)) return;
      // Use the site's own PageUp / PageDown handlers, including its section and progress logic.
      stage.dispatchEvent(new KeyboardEvent('keydown', {
        key: direction < 0 ? 'PageUp' : 'PageDown', bubbles: true, cancelable: true
      }));
    }
  });
  if (!document.getElementById('novels-android-reader-style')) {
    html.setAttribute('data-novels-android-reader', '');
    reader.classList.add('reader-toolbar-hidden');
    const sidebar = document.getElementById('reader-sidebar');
    if (sidebar && !sidebar.classList.contains('is-hidden')) document.getElementById('reader-close-sidebar')?.click();

    const title = document.getElementById('reader-title');
    const meta = document.getElementById('reader-meta');
    const books = document.getElementById('reader-booklist');
    const outline = document.getElementById('reader-toc-list');
    const progress = document.getElementById('reader-progress-label');
    const range = document.getElementById('reader-progress-range');
    if (!window.__novelsReaderInfoListening) {
      window.__novelsReaderInfoListening = true;
      let activePort;
      let activeObserver;
      window.addEventListener('message', (event) => {
        const port = event.ports[0];
        if (event.data !== 'novels-reader-info' || event.source || !port) return;
        activePort?.close?.();
        activeObserver?.disconnect();
        activePort = port;
        const clean = (text) => String(text ?? '').replace(/\s+/g, ' ').trim().slice(0, 256);
        let previous;
        const send = () => {
          const format = meta?.querySelector('.reader-format-tag')?.textContent;
          const name = title?.textContent;
          let left, right;
          if (format?.trim().toUpperCase() === 'EPUB') {
            const rendition = stage?.querySelector('.reader-epub-slot-frame') ? window.rendition : null;
            left = rendition?.book?.title || name;
            const position = rendition?.getPosition?.();
            const heading = outline?.querySelector('[aria-current="location"]');
            right = heading?.dataset.sectionIndex === String(position?.chapterDocIndex)
              ? heading.textContent : position?.chapterTitle;
          } else if (format) {
            const path = books?.querySelector('[aria-current="true"] small')?.textContent;
            const parts = path?.split('/').filter(Boolean) || [];
            left = meta.querySelector('.reader-folder-name')?.textContent || parts[parts.length - 2] || '未归类';
            right = parts[parts.length - 1] || name;
          }
          const data = JSON.stringify({ left: clean(left), right: clean(right),
            document: clean(stage?.dataset.openedDocument),
            progress: clean(range?.disabled ? '' : progress?.textContent) });
          if (data !== previous) {
            previous = data;
            activePort.postMessage(data);
          }
        };
        const observer = new MutationObserver(send);
        activeObserver = observer;
        for (const element of [title, meta, books, outline, progress]) {
          if (element) observer.observe(element, { subtree: true, childList: true, characterData: true,
            attributeFilter: ['aria-current'] });
        }
        if (range) observer.observe(range, { attributeFilter: ['disabled'] });
        if (stage) observer.observe(stage, { attributeFilter: ['data-opened-document'] });
        send();
      });
    }

    const tools = reader.querySelector('.reader-toolbar-right');
    // The Web reader updates its own link on every book change. Keep the
    // native picker only for older servers and shared pages without that link.
    if (tools && (!document.getElementById('reader-download') || window.RECOLL_READER?.shared)) {
      const download = document.createElement('a');
      download.href = 'novels-reader://download';
      download.className = 'reader-button';
      download.textContent = '下载原件';
      tools.prepend(download);
    }
    const style = document.createElement('style');
    style.id = 'novels-android-reader-style';
    style.textContent = `
      html[data-novels-android-reader] .reader-toolbar-peek,
      html[data-novels-android-reader] .reader-progress-step,
      html[data-novels-android-reader] .reader-progress-label,
      html[data-novels-android-reader] .reader-toolbar-hidden .reader-progress-footer,
      html[data-novels-android-reader] .reader-toolbar-hidden .reader-toolbar {
        display: none !important;
      }
      html[data-novels-android-reader] a[href='novels-reader://download'] {
        width: auto !important;
        padding: 0 8px !important;
        font-size: 13px !important;
      }
      html[data-novels-android-reader] a[href='novels-reader://download']::before { display: none; }
      html[data-novels-android-reader] .reader-stage-shell { overflow: clip; }
      html[data-novels-android-ink] *, html[data-novels-android-ink] *::before,
      html[data-novels-android-ink] *::after {
        animation: none !important;
        transition: none !important;
        scroll-behavior: auto !important;
      }
    `;
    document.head.append(style);

    if (stage) {
      const bound = new WeakSet();
      let slide;
      let releasedSwipe;
      let finishScroll;
      let pendingTurn;
      let motionVersion = 0;
      const translation = (offset, paged) => paged ? `${offset}px` : `0px ${offset}px`;
      const duration = (distance, extent) => 145 + 205 * Math.min(1, Math.abs(distance) / Math.max(1, extent));
      const endSlide = (offset, paged) => {
        slide?.cancel();
        slide = null;
        if (offset && !settings.ink) {
          slide = stage.animate([{ translate: translation(offset, paged) }, { translate: '0px' }], {
            duration: paged ? 135 + 115 * Math.min(1, Math.abs(offset) / Math.max(1, stage.clientWidth * 0.28))
              : duration(offset, stage.clientHeight),
            easing: paged ? 'cubic-bezier(.2,.64,.32,1)' : 'cubic-bezier(.215,.61,.355,1)',
          });
        }
        stage.style.removeProperty('translate');
      };
      finishMotion = () => {
        motionVersion++;
        releasedSwipe = null;
        finishScroll?.();
        endSlide(0, false);
      };
      document.addEventListener('visibilitychange', () => {
        if (document.hidden) finishMotion();
      });

      // The server still decides whether to turn and asks for one viewport of scrolling.
      // Only replace that request's animation when it follows the current Android swipe.
      const clampScroll = (top) => Math.max(0, Math.min(stage.scrollHeight - stage.clientHeight, top));
      stage.scrollBy = function (options, ...rest) {
        finishScroll?.();
        const swipe = releasedSwipe;
        if (!swipe || swipe.paged || settings.ink || options?.behavior !== 'smooth') {
          return Element.prototype.scrollBy.call(this, options, ...rest);
        }
        releasedSwipe = null;
        const initial = stage.scrollTop;
        const end = clampScroll(initial + options.top);
        const preview = clampScroll(initial - swipe.offset);
        const start = end >= initial ? Math.max(initial, Math.min(end, preview))
          : Math.min(initial, Math.max(end, preview));
        stage.scrollTop = start;
        stage.style.removeProperty('translate');
        if (start === end) return;

        const documentId = stage.dataset.openedDocument;
        const startedAt = performance.now();
        const settleDuration = duration(end - start, options.top);
        let frame;
        finishScroll = () => {
          cancelAnimationFrame(frame);
          finishScroll = null;
          if (stage.dataset.openedDocument === documentId) stage.scrollTop = end;
        };
        const tick = (now) => {
          const fraction = Math.max(0, Math.min(1, (now - startedAt) / settleDuration));
          if (fraction >= 1 || stage.dataset.openedDocument !== documentId) {
            finishScroll();
            return;
          }
          const eased = 1 - (1 - fraction) ** 3;
          stage.scrollTop = start + (end - start) * eased;
          frame = requestAnimationFrame(tick);
        };
        frame = requestAnimationFrame(tick);
      };

      settings.animatePagedTurn = (event, direction, turn) => {
        const swipe = releasedSwipe?.event === event ? releasedSwipe : null;
        if (swipe) swipe.claimed = true;
        else finishMotion();
        const version = motionVersion;
        const animate = !settings.ink;
        const documentId = stage.dataset.openedDocument;
        const run = async () => {
          let moved;
          try {
            moved = await turn();
          } finally {
            if (swipe && releasedSwipe === swipe) releasedSwipe = null;
            if (version === motionVersion) {
              let offset = 0;
              if (animate && !settings.ink && stage.dataset.openedDocument === documentId
                  && reader.classList.contains('reader-paged-mode')) {
                const width = stage.clientWidth;
                // With one live viewport, longer previews hand off to a shorter incoming slide.
                const entry = swipe ? Math.max(width * 0.12, width * 0.28 - Math.abs(swipe.offset) * 0.55) : width * 0.24;
                if (moved) offset = direction * entry;
                else if (moved === false) offset = swipe?.offset || 0;
              }
              endSlide(offset, true);
            }
          }
        };
        // Keep the renderer's asynchronous chapter changes in input order. New input
        // supersedes presentation of earlier turns without dropping their navigation.
        const next = (pendingTurn ? pendingTurn.then(run, run) : run()).finally(() => {
          if (pendingTurn === next) pendingTurn = null;
        });
        pendingTurn = next;
        return next;
      };
      settings.animatePagedSwipe = (event, direction, turn) => releasedSwipe?.event === event && !settings.ink
        ? settings.animatePagedTurn(event, direction, turn) : turn();

      const bind = (target, widthForTarget) => {
        if (bound.has(target)) return;
        bound.add(target);
        let gesture;
        const source = target.ownerDocument || target;
        const canReadGesture = (event) => !document.querySelector('dialog[open]')
          && document.getElementById('reader-settings-panel')?.hidden !== false
          && (!sidebar || sidebar.classList.contains('is-hidden'))
          && source.getSelection()?.isCollapsed !== false
          && !event.target.closest?.('a, img, button, input, textarea, select, label, summary, [role="button"], [contenteditable], .kookit-note, .kookit-note-icon, .kookit-word-def, .kookit-word-tooltip');
        target.addEventListener('touchstart', (event) => {
          finishMotion();
          gesture = null;
          if (event.touches.length !== 1 || !canReadGesture(event)) return;
          const { screenX: x, screenY: y } = event.touches[0];
          const paged = reader.classList.contains('reader-paged-mode');
          const preview = stage.hasAttribute('data-android-swipe-preview')
            && (paged || !stage.querySelector('.reader-chm-iframe'));
          gesture = { x, y, time: event.timeStamp, axis: '', offset: 0, paged, preview, version: motionVersion };
        }, { capture: true, passive: true });
        target.addEventListener('touchmove', (event) => {
          if (!gesture || gesture.version !== motionVersion || settings.ink || event.touches.length !== 1) return;
          const dx = event.touches[0].screenX - gesture.x;
          const dy = event.touches[0].screenY - gesture.y;
          if (!gesture.axis && Math.max(Math.abs(dx), Math.abs(dy)) > 12) {
            gesture.axis = Math.abs(dx) > Math.abs(dy) * 1.3 ? 'horizontal' : 'vertical';
          }
          if (gesture.axis !== 'horizontal' || !gesture.preview) return;
          // Preview motion on the renderer's axis without changing saved progress.
          const limit = Math.max(1, widthForTarget()) * (gesture.paged ? 0.28 : 0.4);
          const offset = gesture.paged ? limit * Math.tanh(dx / limit) : Math.max(-limit, Math.min(limit, dx));
          gesture.offset = gesture.paged ? offset : stage.scrollTop - clampScroll(stage.scrollTop - offset);
          stage.style.translate = translation(gesture.offset, gesture.paged);
        }, { capture: true, passive: true });
        target.addEventListener('touchend', (event) => {
          const start = gesture;
          gesture = null;
          if (!start || start.version !== motionVersion) return;
          if (event.changedTouches.length !== 1) {
            endSlide(start.offset, start.paged);
            return;
          }
          const { clientX, screenX: x, screenY: y } = event.changedTouches[0];
          const width = Math.max(1, widthForTarget());
          const relativeX = clientX / width;
          const dx = Math.abs(x - start.x);
          const dy = Math.abs(y - start.y);
          if (!settings.ink && dx >= Math.max(48, width * 0.12) && dx > dy * 1.3 && canReadGesture(event)) {
            const swipe = releasedSwipe = { event, offset: start.offset, paged: start.paged };
            // The existing touchend listener runs after capture and can claim this preview.
            setTimeout(() => {
              if (releasedSwipe !== swipe || swipe.claimed) return;
              releasedSwipe = null;
              endSlide(swipe.offset, swipe.paged);
            }, 0);
          } else {
            endSlide(start.offset, start.paged);
          }
          if (!start.axis && event.timeStamp - start.time <= 280
              && dx < 12 && dy < 12
              && relativeX >= 0.35 && relativeX <= 0.65 && canReadGesture(event)) {
            const toggle = reader.classList.contains('reader-toolbar-hidden')
              ? 'reader-show-toolbar' : 'reader-toggle-toolbar';
            const button = document.getElementById(toggle);
            if (!button) return;
            event.preventDefault();
            event.stopImmediatePropagation();
            button.click();
          }
        }, { capture: true, passive: false });
        target.addEventListener('touchcancel', () => {
          if (gesture?.version === motionVersion) endSlide(gesture.offset, gesture.paged);
          gesture = null;
        }, { capture: true, passive: true });
      };
      const bindFrame = (frame) => {
        const root = frame.contentDocument?.documentElement;
        if (root) bind(root, () => root.clientWidth);
      };
      bind(stage, () => stage.clientWidth);
      stage.addEventListener('load', (event) => {
        if (event.target instanceof HTMLIFrameElement) bindFrame(event.target);
      }, true);
      // TXT chunks can rewrite an iframe in place. Its Document survives doc.open(),
      // but the root and the listeners are replaced before the reader marks it loaded.
      new MutationObserver((updates) => {
        for (const { target } of updates) {
          if (target instanceof HTMLIFrameElement && target.dataset.readerContentLoaded === 'yes') bindFrame(target);
        }
      }).observe(stage, { subtree: true, attributeFilter: ['data-reader-content-loaded'] });
      stage.querySelectorAll('iframe').forEach(bindFrame);
    }

    // The current scroll reader requests smooth scroll in JavaScript. Keep its viewport
    // distance, iframe handling and pagination, but make the jump immediate in E Ink mode.
    for (const [target, method] of [[Element.prototype, 'scrollBy'], [Element.prototype, 'scrollTo'],
      [window, 'scrollBy'], [window, 'scrollTo']]) {
      const original = target[method];
      target[method] = function (options, ...rest) {
        const next = settings.ink && options && typeof options === 'object'
          ? { ...options, behavior: 'instant' } : options;
        return original.call(this, next, ...rest);
      };
    }
  }
  return reader.dataset.mode || 'book';
})()
