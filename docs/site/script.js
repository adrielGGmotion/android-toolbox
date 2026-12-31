// The outlet: plug a look in and the page wears it. Colors go one at a time, dots go with any.
const root = document.documentElement;
const strip = document.querySelector(".strip");
const rocker = document.querySelector(".rocker");
const plugs = [...document.querySelectorAll("button.socket")];
const isIn = (plug) => plug.getAttribute("aria-pressed") === "true";
const night = matchMedia("(prefers-color-scheme: dark)");
let power = true;

function sway(plug) {
  plug.classList.remove("sway");
  void plug.offsetWidth;
  plug.classList.add("sway");
}

function put(plug, to) {
  if (isIn(plug) === to) return;
  plug.setAttribute("aria-pressed", to);
  sway(plug);
}

function show() {
  const live = power ? plugs.filter(isIn).map((plug) => plug.dataset.look) : [];
  const look = live.find((name) => name !== "dots");
  // Some looks turn light into dark. On a dark page they come the other way round, so nothing lights up.
  const dark = night.matches && document.getElementById(`look-${look}-dark`) ? "-dark" : "";
  root.style.filter = look ? `url(#look-${look}${dark})` : "";
  root.classList.toggle("filtered", !!look);
  root.classList.toggle("dots", live.includes("dots"));
  const any = plugs.some(isIn);
  rocker.disabled = !any;
  rocker.setAttribute("aria-pressed", any && power);
  strip.classList.toggle("off", !power);
}

for (const plug of plugs) {
  plug.addEventListener("click", () => {
    const to = !isIn(plug);
    if (to && plug.dataset.look !== "dots") for (const other of plugs) if (other.dataset.look !== "dots") put(other, false);
    put(plug, to);
    if (to) power = true;
    show();
  });
}

night.addEventListener("change", show);

rocker.addEventListener("click", () => {
  power = !power;
  plugs.filter(isIn).forEach(sway);
  show();
});

// The way out, like on the volume buttons.
const way = ["ArrowUp", "ArrowUp", "ArrowDown", "ArrowUp"];
let last = [];
addEventListener("keydown", (e) => {
  if (e.target.matches?.("input")) return; // There the arrows move a slider.
  last = [...last, e.key].slice(-way.length);
  if (last.join() !== way.join()) return;
  for (const plug of plugs) put(plug, false);
  power = true;
  show();
});

// Material 3 Expressive's slow spatial spring, for things that change size.
function spring(damping, stiffness) {
  const w = Math.sqrt(stiffness), fade = damping * w, turn = w * Math.sqrt(1 - damping * damping);
  const time = 7 / fade;
  const at = (t) => 1 - Math.exp(-fade * t) * (Math.cos(turn * t) + (fade / turn) * Math.sin(turn * t));
  const points = Array.from({ length: 41 }, (_, i) => (i === 40 ? 1 : at((i / 40) * time)).toFixed(4));
  const smooth = CSS.supports("transition-timing-function", "linear(0, 1)");
  return { duration: time * 1000, easing: smooth ? `linear(${points})` : "cubic-bezier(0.2, 1.1, 0.4, 1)" };
}
const size = spring(0.8, 200);
const still = matchMedia("(prefers-reduced-motion: reduce)");

// All the tools: two groups to a row, and the open one lies under both.
const board = document.querySelector(".groups");
const wide = matchMedia("(min-width: 861px)");
const groups = [...document.querySelectorAll(".tab")].map((tab) => ({ tab, button: tab.firstElementChild, panel: tab.nextElementSibling, open: false }));

// Shares the tools out, so 6 of them become 3 and 3 and not 5 and 1. 60 columns split evenly by 1 to 5.
function share(list) {
  const items = [...list.children].filter((item) => !item.hidden);
  for (const most of [2, 3, 4, 5]) {
    const rows = Math.ceil(items.length / most);
    let next = 0;
    for (let row = 0; row < rows; row++) {
      const here = Math.ceil((items.length - next) / (rows - row));
      for (let i = 0; i < here; i++) items[next++].style.setProperty(`--of${most}`, 60 / here);
    }
  }
}
for (const group of groups) {
  group.panel.querySelectorAll("li").forEach((item, i) => item.style.setProperty("--i", i));
  group.panel.querySelectorAll("ul").forEach(share);
}

function mark(group, open) {
  group.open = open;
  group.tab.classList.toggle("open", open);
  group.button.setAttribute("aria-expanded", open);
}

function stop(group) {
  for (const animation of group.panel.getAnimations()) animation.cancel();
  group.panel.style.zIndex = "";
}

function resize(group, from, to, then) {
  const gap = (height) => `${Math.min(8, height)}px`;
  const animation = group.panel.animate({ height: [`${from}px`, `${to}px`], marginBottom: [gap(from), gap(to)] }, size);
  animation.onfinish = then;
}

function snap(group, open) {
  stop(group);
  mark(group, open);
  group.panel.hidden = !open;
}

function turn(group, open) {
  if (group.open === open) return;
  if (still.matches) return snap(group, open);
  const { panel } = group;
  const from = panel.hidden ? 0 : panel.offsetHeight;
  stop(group);
  mark(group, open);
  if (open) {
    panel.hidden = false;
    resize(group, from, panel.offsetHeight);
  } else {
    panel.animate({ opacity: [1, 0] }, { duration: 200, delay: 80, fill: "forwards" });
    resize(group, from, 0, () => { stop(group); panel.hidden = true; });
  }
}

// From one list to the one beside it: the same card, in another color and size.
function swap(old, group) {
  if (still.matches) return snap(old, false), snap(group, true);
  const from = old.panel.offsetHeight;
  stop(old);
  stop(group);
  mark(old, false);
  mark(group, true);
  group.panel.hidden = false;
  const to = group.panel.offsetHeight;
  group.panel.style.zIndex = 1;
  group.panel.animate({ opacity: [0, 1] }, 150).onfinish = () => snap(old, false);
  resize(group, from, to);
  resize(old, from, to);
}

groups.forEach((group, i) => {
  group.button.addEventListener("click", () => {
    const beside = groups[i ^ 1];
    if (!board.classList.contains("pairs")) turn(group, !group.open);
    else if (group.open) snap(beside, false), turn(group, false);
    else if (beside.open) swap(beside, group);
    else turn(group, true);
  });
});

function lay() {
  const pairs = wide.matches && !search.value.trim();
  board.classList.toggle("pairs", pairs);
  if (pairs) groups.forEach((group, i) => { if (i % 2 && group.open && groups[i - 1].open) snap(group, false); });
}

// Search
const search = document.querySelector("#search");
search.addEventListener("input", () => {
  const words = search.value.trim().toLowerCase();
  let any = false;
  if (!words) for (const group of groups) snap(group, false);
  lay();
  for (const group of groups) {
    let here = 0;
    for (const list of group.panel.querySelectorAll("ul")) {
      let shown = 0;
      for (const item of list.children) {
        item.hidden = !item.textContent.toLowerCase().includes(words);
        if (!item.hidden) shown++;
      }
      list.hidden = list.previousElementSibling.hidden = !shown;
      share(list);
      here += shown;
    }
    group.tab.hidden = !here;
    if (words && here) {
      if (group.open) stop(group);
      else turn(group, true);
    } else snap(group, false);
    any ||= here > 0;
  }
  document.querySelector(".none").hidden = any;
});
wide.addEventListener("change", lay);
lay();
