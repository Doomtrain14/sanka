(() => {
  // The old toggle also saved its default, so it cannot identify an explicit choice.
  const key = "sanka_web_appearance";
  const device = matchMedia("(prefers-color-scheme: dark)");
  let preference = "system";
  try {
    const saved = localStorage.getItem(key);
    if (saved === "light" || saved === "dark") preference = saved;
  } catch (error) {
    console.warn("Appearance storage is unavailable.", error);
  }

  function syncBrandMarks(theme) {
    const dark = theme === "dark";
    const swap = (val) => {
      if (!val) return val;
      return dark
        ? val.replace(/\/static\/sanka-mark(?!-dark)(-|\.)/g, "/static/sanka-mark-dark$1")
        : val.replace(/\/static\/sanka-mark-dark(-|\.)/g, "/static/sanka-mark$1");
    };
    document.querySelectorAll('img[src*="/static/sanka-mark"]').forEach(img => {
      const nextSrc = swap(img.getAttribute("src"));
      if (nextSrc && nextSrc !== img.getAttribute("src")) img.setAttribute("src", nextSrc);
      const nextSrcset = swap(img.getAttribute("srcset"));
      if (nextSrcset && nextSrcset !== img.getAttribute("srcset")) img.setAttribute("srcset", nextSrcset);
    });
    const fav = document.querySelector('link[rel="icon"][href*="/static/sanka-mark"]');
    if (fav) {
      const nextHref = swap(fav.getAttribute("href"));
      if (nextHref && nextHref !== fav.getAttribute("href")) fav.setAttribute("href", nextHref);
    }
  }

  function apply() {
    const theme = preference === "system"
      ? (device.matches ? "dark" : "light") : preference;
    document.documentElement.dataset.theme = theme;
    syncBrandMarks(theme);
  }

  // Crossfades the whole page between themes as one GPU snapshot instead of repainting every element's colors.
  function applyAnimated() {
    const reduce = matchMedia("(prefers-reduced-motion: reduce)").matches;
    if (!document.startViewTransition || reduce) return apply();
    document.startViewTransition(apply);
  }

  apply();
  device.addEventListener("change", apply);

  // Prevent pinch-to-zoom and double-tap zoom on mobile browsers (including iOS Safari, which ignores user-scalable=no for gestures).
  if (matchMedia("(pointer: coarse)").matches || "ontouchstart" in window) {
    const blockGesture = event => event.preventDefault();
    document.addEventListener("gesturestart", blockGesture, { passive: false });
    document.addEventListener("gesturechange", blockGesture, { passive: false });
    document.addEventListener("touchmove", event => {
      if (event.touches && event.touches.length > 1) event.preventDefault();
    }, { passive: false });
  }

  document.addEventListener("DOMContentLoaded", () => {
    syncBrandMarks(document.documentElement.dataset.theme);
    const selectors = document.querySelectorAll(".appearance");
    selectors.forEach(select => {
      select.value = preference;
      select.addEventListener("change", () => {
        preference = select.value;
        applyAnimated();
        selectors.forEach(other => other.value = preference);
        try {
          localStorage.setItem(key, preference);
        } catch (error) {
          console.warn("Appearance will only apply to this page.", error);
        }
      });
    });

    document.querySelectorAll('input[type="password"]').forEach(input => {
      const toggle = document.createElement("button");
      toggle.type = "button";
      toggle.className = "reveal";
      toggle.setAttribute("aria-label", "Show password");
      toggle.setAttribute("aria-controls", input.id);
      toggle.addEventListener("click", () => {
        const show = input.type === "password";
        input.type = show ? "text" : "password";
        toggle.setAttribute("aria-label", show ? "Hide password" : "Show password");
      });
      const wrap = document.createElement("div");
      wrap.className = "password-field";
      input.replaceWith(wrap);
      wrap.append(input, toggle);
    });

    document.querySelectorAll("select").forEach(enhanceSelect);
  });

  // Replaces the OS dropdown popup with a themed listbox. The native <select> stays in the DOM as the
  // source of truth (ids, .value, change/input events), so page scripts keep working unchanged.
  // The menu is a top-layer popover so it renders above modal dialogs; browsers without popover keep the native select.
  function enhanceSelect(select) {
    if (select.dataset.enhanced || !HTMLElement.prototype.hasOwnProperty("popover")) return;
    select.dataset.enhanced = "1";
    const proto = HTMLSelectElement.prototype;
    const valueDesc = Object.getOwnPropertyDescriptor(proto, "value");
    const indexDesc = Object.getOwnPropertyDescriptor(proto, "selectedIndex");
    const getIndex = () => indexDesc.get.call(select);
    const uid = "sel-" + Math.random().toString(36).slice(2, 9);

    const button = document.createElement("button");
    button.type = "button";
    button.className = "select-btn " + select.className;
    button.setAttribute("role", "combobox");
    button.setAttribute("aria-haspopup", "listbox");
    button.setAttribute("aria-expanded", "false");
    button.setAttribute("aria-controls", uid);
    const valueText = document.createElement("span");
    valueText.id = uid + "-value";
    button.append(valueText);

    const menu = document.createElement("div");
    menu.id = uid;
    menu.className = "select-menu";
    menu.setAttribute("role", "listbox");
    menu.popover = "auto";

    const label = select.id ? document.querySelector(`label[for="${CSS.escape(select.id)}"]`) : null;
    const ariaLabel = select.getAttribute("aria-label") || "";
    if (label) {
      label.id ||= uid + "-label";
      button.setAttribute("aria-labelledby", `${label.id} ${valueText.id}`);
      menu.setAttribute("aria-labelledby", label.id);
    } else if (ariaLabel) {
      menu.setAttribute("aria-label", ariaLabel);
    }

    select.classList.add("select-native");
    select.tabIndex = -1;
    select.setAttribute("aria-hidden", "true");
    select.after(button);
    const wrapLabel = select.closest("label");
    (select.closest("dialog") || document.body).append(menu);
    const associatedLabel = label || wrapLabel;
    if (associatedLabel) {
      associatedLabel.addEventListener("click", event => {
        if (button.contains(event.target) || menu.contains(event.target)) return;
        event.preventDefault();
        button.focus();
        if (!isOpen()) open();
      });
    }

    let active = -1;
    let typed = "";
    let typedTimer = 0;

    function sync() {
      const option = select.options[getIndex()];
      valueText.textContent = option ? option.text : "";
      if (!label && ariaLabel) button.setAttribute("aria-label", `${ariaLabel}: ${valueText.textContent}`);
      button.disabled = select.disabled;
    }
    Object.defineProperty(select, "value", {
      configurable: true,
      get() { return valueDesc.get.call(this); },
      set(v) { valueDesc.set.call(this, v); sync(); }
    });
    Object.defineProperty(select, "selectedIndex", {
      configurable: true,
      get() { return indexDesc.get.call(this); },
      set(v) { indexDesc.set.call(this, v); sync(); }
    });
    select.addEventListener("change", sync);
    select.addEventListener("focus", () => button.focus());
    select.form?.addEventListener("reset", () => setTimeout(sync));
    new MutationObserver(sync).observe(select, { attributes: true, attributeFilter: ["disabled"], childList: true, subtree: true });
    sync();

    function render() {
      menu.replaceChildren(...[...select.options].map((option, i) => {
        const item = document.createElement("div");
        item.id = `${uid}-o${i}`;
        item.dataset.index = String(i);
        item.setAttribute("role", "option");
        item.setAttribute("aria-selected", String(i === getIndex()));
        if (option.disabled) item.setAttribute("aria-disabled", "true");
        item.textContent = option.text;
        return item;
      }));
    }

    function setActive(i) {
      const items = menu.children;
      if (!items.length) return;
      active = Math.max(0, Math.min(items.length - 1, i));
      for (let j = 0; j < items.length; j++) items[j].classList.toggle("is-active", j === active);
      button.setAttribute("aria-activedescendant", items[active].id);
      // Scroll only the menu; scrollIntoView would also nudge scrollable ancestors such as dialogs.
      const item = items[active];
      if (item.offsetTop < menu.scrollTop) menu.scrollTop = item.offsetTop - 4;
      else if (item.offsetTop + item.offsetHeight > menu.scrollTop + menu.clientHeight) {
        menu.scrollTop = item.offsetTop + item.offsetHeight - menu.clientHeight + 4;
      }
    }

    function step(from, dir) {
      const options = select.options;
      for (let i = from + dir; i >= 0 && i < options.length; i += dir) {
        if (!options[i].disabled) return i;
      }
      return from;
    }

    function place() {
      const r = button.getBoundingClientRect();
      const below = innerHeight - r.bottom - 10;
      const above = r.top - 10;
      menu.style.maxHeight = Math.max(120, Math.min(320, Math.max(below, above))) + "px";
      menu.style.minWidth = Math.min(r.width, innerWidth - 16) + "px";
      menu.style.maxWidth = Math.max(r.width, Math.min(360, innerWidth - 16)) + "px";
      const h = menu.offsetHeight;
      const w = menu.offsetWidth;
      const up = h > below && above > below;
      menu.classList.toggle("is-up", up);
      menu.style.top = (up ? Math.max(8, r.top - 4 - h) : r.bottom + 4) + "px";
      menu.style.left = Math.max(8, Math.min(r.left, innerWidth - 8 - w)) + "px";
    }

    const isOpen = () => menu.matches(":popover-open");
    const onScroll = event => {
      if (menu.contains(event.target)) return;
      const r = button.getBoundingClientRect();
      if (r.bottom < 0 || r.top > innerHeight) close();
      else place();
    };

    function open() {
      if (button.disabled || isOpen()) return;
      render();
      menu.showPopover();
      button.setAttribute("aria-expanded", "true");
      place();
      setActive(Math.max(0, getIndex()));
      addEventListener("scroll", onScroll, true);
      addEventListener("resize", close);
    }

    function close() {
      if (isOpen()) menu.hidePopover();
    }

    menu.addEventListener("toggle", event => {
      if (event.newState !== "closed") return;
      button.setAttribute("aria-expanded", "false");
      button.removeAttribute("aria-activedescendant");
      removeEventListener("scroll", onScroll, true);
      removeEventListener("resize", close);
    });

    function choose(i) {
      const option = select.options[i];
      if (!option || option.disabled) return;
      const changed = getIndex() !== i;
      indexDesc.set.call(select, i);
      sync();
      close();
      button.focus({ preventScroll: true });
      if (changed) {
        select.dispatchEvent(new Event("input", { bubbles: true }));
        select.dispatchEvent(new Event("change", { bubbles: true }));
      }
    }

    function typeahead(key) {
      clearTimeout(typedTimer);
      typed += key.toLowerCase();
      typedTimer = setTimeout(() => typed = "", 600);
      const options = [...select.options];
      const start = isOpen() ? active : getIndex();
      const order = options.map((_, k) => (start + 1 + k) % options.length);
      const match = order.find(k => !options[k].disabled && options[k].text.toLowerCase().startsWith(typed));
      if (match === undefined) return;
      if (isOpen()) setActive(match);
      else choose(match);
    }

    // A click on the button while open has already light-dismissed the menu; don't reopen it.
    // Enter/Space that chose an option must not also activate the button afterwards.
    let openAtPointerDown = false;
    let suppressKeyClick = false;
    let dismissClick = false;
    button.addEventListener("pointerdown", () => openAtPointerDown = isOpen());
    button.addEventListener("keyup", event => {
      if (event.key === " " || event.key === "Enter") setTimeout(() => suppressKeyClick = false);
    });
    button.addEventListener("click", event => {
      const wasOpen = openAtPointerDown;
      openAtPointerDown = false;
      if (event.detail === 0 && suppressKeyClick) return;
      if (wasOpen || isOpen()) close();
      else open();
    });
    // Like a native dropdown, the first click outside only closes the menu (e.g. it must not close a dialog behind it).
    document.addEventListener("pointerdown", event => {
      dismissClick = isOpen() && !menu.contains(event.target) && !button.contains(event.target);
    }, true);
    window.addEventListener("click", event => {
      if (!dismissClick) return;
      dismissClick = false;
      event.preventDefault();
      event.stopPropagation();
    }, true);

    button.addEventListener("keydown", event => {
      const { key } = event;
      if (!isOpen()) {
        if (key === "ArrowDown" || key === "ArrowUp") {
          event.preventDefault();
          open();
        } else if (key.length === 1 && key !== " " && !event.ctrlKey && !event.metaKey && !event.altKey) {
          typeahead(key);
        }
        return;
      }
      const handlers = {
        ArrowDown: () => setActive(step(active, 1)),
        ArrowUp: () => setActive(step(active, -1)),
        Home: () => setActive(step(-1, 1)),
        End: () => setActive(step(select.options.length, -1)),
        PageDown: () => setActive(active + 5),
        PageUp: () => setActive(active - 5),
        Enter: () => choose(active),
        " ": () => typed ? typeahead(" ") : choose(active),
        Escape: () => close(),
        Tab: () => { close(); return true; }
      };
      if (handlers[key]) {
        if (key === "Enter" || key === " ") suppressKeyClick = true;
        const passThrough = handlers[key]();
        if (!passThrough) {
          event.preventDefault();
          event.stopPropagation();
        }
      } else if (key.length === 1 && !event.ctrlKey && !event.metaKey && !event.altKey) {
        typeahead(key);
      }
    });

    menu.addEventListener("pointerdown", event => event.preventDefault());
    menu.addEventListener("pointermove", event => {
      const item = event.target.closest('[role="option"]');
      if (item && Number(item.dataset.index) !== active) setActive(Number(item.dataset.index));
    });
    menu.addEventListener("click", event => {
      event.preventDefault();
      event.stopPropagation();
      const item = event.target.closest('[role="option"]');
      if (item) choose(Number(item.dataset.index));
    });
    select.closest("dialog")?.addEventListener("close", close);
  }
})();
