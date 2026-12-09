(() => {
  const reader = document.getElementById('reader-app');
  if (!reader) return '';
  const html = document.documentElement;
  const settings = window.novelsAndroid || (window.novelsAndroid = {
    setInk(enabled) {
      this.ink = enabled;
      document.documentElement.toggleAttribute('data-novels-android-ink', enabled);
    },
    page(direction) {
      const stage = document.getElementById('page-area');
      if (!stage || document.querySelector('dialog[open]')) return;
      let active = document.activeElement;
      while (active?.contentDocument?.activeElement) active = active.contentDocument.activeElement;
      if (active?.matches('input, textarea, select, [contenteditable]:not([contenteditable="false"])')) return;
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

    const tools = reader.querySelector('.reader-toolbar-right');
    if (tools) {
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
      html[data-novels-android-reader] .reader-toolbar-hidden .reader-toolbar {
        display: none !important;
      }
      html[data-novels-android-reader] a[href='novels-reader://download'] {
        width: auto !important;
        padding: 0 8px !important;
        font-size: 13px !important;
      }
      html[data-novels-android-reader] a[href='novels-reader://download']::before { display: none; }
      html[data-novels-android-ink] *, html[data-novels-android-ink] *::before,
      html[data-novels-android-ink] *::after {
        animation: none !important;
        transition: none !important;
        scroll-behavior: auto !important;
      }
    `;
    document.head.append(style);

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
