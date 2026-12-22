(function () {
  const internal = window.test_driver_internal;
  const Request = window.XMLHttpRequest;
  const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));
  const STEP_MS = 40;

  // The control server moves one finger, so a test that needs a mouse, a pen, a wheel,
  // a keyboard or a second finger has no valid result here.
  function unsupported(reason) {
    window.top.__report({ unsupported: reason });
    return new Promise(() => {});
  }

  function replaceAll(target, path) {
    for (const [name, value] of Object.entries(target)) {
      if (typeof value === "function") target[name] = () => unsupported(path + name);
      else if (value && typeof value === "object") replaceAll(value, `${path}${name}.`);
    }
  }

  function toDevicePixels(view, x, y) {
    for (let w = view; w !== w.top; w = w.parent) {
      const frame = w.frameElement;
      const box = frame.getBoundingClientRect();
      x += box.left + frame.clientLeft;
      y += box.top + frame.clientTop;
    }
    const top = view.top;
    const viewport = top.visualViewport || { offsetLeft: 0, offsetTop: 0, scale: 1 };
    const scale = top.devicePixelRatio * viewport.scale;
    return { x: (x - viewport.offsetLeft) * scale, y: (y - viewport.offsetTop) * scale };
  }

  function touch(action, view, x, y) {
    return new Promise((resolve, reject) => {
      const request = new Request();
      request.open("POST", "http://web-platform.test:18800/touch");
      request.onload = resolve;
      request.onerror = () => reject(new Error("touch was not sent"));
      request.send(JSON.stringify({ action, ...toDevicePixels(view, x, y) }));
    });
  }

  function center(element) {
    const view = element.ownerDocument.defaultView;
    const box = element.getClientRects()[0];
    return {
      x: (Math.max(0, box.left) + Math.min(view.innerWidth, box.right)) / 2,
      y: (Math.max(0, box.top) + Math.min(view.innerHeight, box.bottom)) / 2,
    };
  }

  const finger = { down: false, x: 0, y: 0 };

  function destination(action) {
    if (action.origin === "pointer") return { x: finger.x + action.x, y: finger.y + action.y };
    if (!action.origin || action.origin === "viewport") return { x: action.x, y: action.y };
    const origin = center(action.origin);
    return { x: origin.x + action.x, y: origin.y + action.y };
  }

  async function perform(action, view, duration) {
    if (action.type === "pointerMove") {
      const from = { x: finger.x, y: finger.y };
      const to = destination(action);
      const steps = finger.down ? Math.max(1, Math.round(duration / STEP_MS)) : 0;
      for (let i = 1; i <= steps; i++) {
        const part = i / steps;
        await touch("MOVE", view, from.x + (to.x - from.x) * part, from.y + (to.y - from.y) * part);
      }
      Object.assign(finger, to);
    } else if (action.type === "pointerDown") {
      finger.down = true;
      await touch("DOWN", view, finger.x, finger.y);
    } else if (action.type === "pointerUp") {
      finger.down = false;
      await touch("UP", view, finger.x, finger.y);
    }
  }

  replaceAll(internal, "");
  internal.in_automation = true;

  internal.click = async function (element, coords) {
    const view = element.ownerDocument.defaultView;
    const clicked = new Promise((resolve) =>
      view.addEventListener("click", resolve, { once: true, capture: true })
    );
    await touch("DOWN", view, coords.x, coords.y);
    await touch("UP", view, coords.x, coords.y);
    await Promise.race([clicked, sleep(1000)]);
  };

  internal.action_sequence = async function (sources, context) {
    const view = context || window;
    const active = sources.filter((s) => s.actions.some((a) => a.type !== "pause"));
    const wrong = active.find((s) => s.type !== "pointer" || s.parameters.pointerType !== "touch");
    if (wrong) return unsupported(wrong.type === "pointer" ? wrong.parameters.pointerType : wrong.type);
    if (active.length > 1) return unsupported("second finger");

    const ticks = Math.max(...sources.map((s) => s.actions.length));
    for (let i = 0; i < ticks; i++) {
      const started = performance.now();
      const duration = Math.max(0, ...sources.map((s) => s.actions[i]?.duration || 0));
      const action = active[0]?.actions[i];
      if (action) await perform(action, view, duration);
      const left = duration - (performance.now() - started);
      if (left > 0) await sleep(left);
    }
  };
})();
