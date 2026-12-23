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

  function apply() {
    document.documentElement.dataset.theme = preference === "system"
      ? (device.matches ? "dark" : "light") : preference;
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
  });
})();
