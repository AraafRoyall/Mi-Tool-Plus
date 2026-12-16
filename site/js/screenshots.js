/* ==========================================================================
   Mi Tool Plus — Screenshot Gallery Filters & Lightbox Modal
   ========================================================================== */

(() => {
  'use strict';

  const filterBtns = document.querySelectorAll('[data-filter]');
  const cards = Array.from(document.querySelectorAll('.shot-card'));

  const lightbox = document.getElementById('lightbox');
  const lbImg = document.getElementById('lightboxImg');
  const lbTitle = document.getElementById('lightboxTitle');
  const lbCat = document.getElementById('lightboxCat');
  const lbCaption = document.getElementById('lightboxCaption');
  const lbPrev = document.getElementById('lightboxPrev');
  const lbNext = document.getElementById('lightboxNext');
  const lbClose = document.getElementById('lightboxClose');

  let activeIndex = 0;
  let lastFocusedEl = null;
  const previousInertState = new Map();

  function setBackgroundInert(makeInert) {
    if (!lightbox) return;
    if (makeInert) {
      previousInertState.clear();
      Array.from(document.body.children).forEach((el) => {
        if (el === lightbox || el.tagName === 'SCRIPT') return;
        previousInertState.set(el, Boolean(el.inert));
        el.inert = true;
      });
    } else {
      previousInertState.forEach((wasInert, el) => {
        if (el.isConnected) {
          el.inert = wasInert;
        }
      });
      previousInertState.clear();
    }
  }

  function getFocusableInLightbox() {
    if (!lightbox) return [];
    return Array.from(
      lightbox.querySelectorAll(
        'button:not([disabled]), [href], input:not([disabled]), select:not([disabled]), textarea:not([disabled]), [tabindex]:not([tabindex="-1"])'
      )
    ).filter((el) => !el.hasAttribute('hidden'));
  }

  function visibleCards() {
    return cards.filter((c) => !c.classList.contains('is-hidden'));
  }

  function showLightboxAt(idx) {
    const list = visibleCards();
    if (!list.length || !lightbox) return;
    activeIndex = (idx + list.length) % list.length;
    const card = list[activeIndex];
    const img = card.querySelector('img');
    const title = card.querySelector('.shot-title')?.textContent || '';
    const cat = card.querySelector('.shot-cat')?.textContent || '';
    const caption = card.querySelector('.shot-caption')?.textContent || '';

    const wasOpen = lightbox.classList.contains('is-open');
    if (lbImg && img) {
      const fullSrc = img.dataset.fullSrc || img.getAttribute('src');
      if (wasOpen) {
        lbImg.classList.add('is-switching');
        setTimeout(() => {
          lbImg.src = fullSrc;
          lbImg.alt = img.getAttribute('alt');
          lbImg.classList.remove('is-switching');
        }, 120);
      } else {
        lbImg.src = fullSrc;
        lbImg.alt = img.getAttribute('alt');
      }
    }
    if (lbTitle) lbTitle.textContent = title;
    if (lbCat) lbCat.textContent = cat;
    if (lbCaption) lbCaption.textContent = caption;

    if (!wasOpen) {
      lastFocusedEl = document.activeElement;
      setBackgroundInert(true);
    }
    lightbox.inert = false;
    lightbox.classList.add('is-open');
    lightbox.setAttribute('aria-hidden', 'false');
    document.body.style.overflow = 'hidden';
    window.__miLocoScroll?.stop?.();
    if (!wasOpen) {
      setTimeout(() => {
        const focusables = getFocusableInLightbox();
        (lbClose || focusables[0] || lightbox)?.focus();
      }, 40);
    }
  }

  function closeLightbox() {
    if (!lightbox) return;
    const restoreTarget = lastFocusedEl;
    lastFocusedEl = null;
    lightbox.classList.remove('is-open');
    lightbox.setAttribute('aria-hidden', 'true');
    lightbox.inert = true;
    setBackgroundInert(false);
    document.body.style.overflow = '';
    window.__miLocoScroll?.start?.();
    if (restoreTarget && restoreTarget.isConnected && typeof restoreTarget.focus === 'function') {
      restoreTarget.focus();
    }
  }

  // Category filter pills
  filterBtns.forEach((btn) => {
    btn.addEventListener('click', () => {
      const filter = btn.dataset.filter;
      filterBtns.forEach((b) => {
        const active = b === btn;
        b.classList.toggle('is-active', active);
        b.setAttribute('aria-selected', String(active));
      });
      cards.forEach((card) => {
        const match = filter === 'all' || card.dataset.cat === filter;
        card.classList.toggle('is-hidden', !match);
        if (match) card.classList.add('is-visible');
      });
    });
  });

  // Card clicks
  cards.forEach((card) => {
    card.addEventListener('click', () => {
      const list = visibleCards();
      const idx = list.indexOf(card);
      showLightboxAt(idx >= 0 ? idx : 0);
    });
  });

  // Workbench "View Screenshot" buttons jump directly into the Lightbox
  document.querySelectorAll('[data-open-shot]').forEach((btn) => {
    btn.addEventListener('click', () => {
      const shotId = btn.dataset.openShot;
      // Ensure "All" is active so every screenshot is reachable
      const allFilter = document.querySelector('[data-filter="all"]');
      if (allFilter && !allFilter.classList.contains('is-active')) {
        allFilter.click();
      }
      const list = visibleCards();
      const idx = list.findIndex((c) => c.dataset.shotId === shotId);
      showLightboxAt(idx >= 0 ? idx : 0);
    });
  });

  lbPrev?.addEventListener('click', () => showLightboxAt(activeIndex - 1));
  lbNext?.addEventListener('click', () => showLightboxAt(activeIndex + 1));
  lbClose?.addEventListener('click', closeLightbox);

  lightbox?.addEventListener('click', (e) => {
    if (e.target === lightbox) closeLightbox();
  });

  document.addEventListener('keydown', (e) => {
    if (!lightbox?.classList.contains('is-open')) return;
    if (e.key === 'Escape') {
      e.preventDefault();
      closeLightbox();
      return;
    }
    if (e.key === 'Tab') {
      const focusables = getFocusableInLightbox();
      if (!focusables.length) {
        e.preventDefault();
        lightbox.focus();
        return;
      }
      const first = focusables[0];
      const last = focusables[focusables.length - 1];
      const active = document.activeElement;
      if (e.shiftKey) {
        if (active === first || !lightbox.contains(active)) {
          e.preventDefault();
          last.focus();
        }
      } else if (active === last || !lightbox.contains(active)) {
        e.preventDefault();
        first.focus();
      }
      return;
    }
    if (e.key === 'ArrowLeft') showLightboxAt(activeIndex - 1);
    if (e.key === 'ArrowRight') showLightboxAt(activeIndex + 1);
  });
})();
