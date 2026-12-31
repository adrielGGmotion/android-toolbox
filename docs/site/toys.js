// The three things to play with: the tiles, the volume buttons and the equalizer.
// They do what the app does, with its own numbers. Shared with script.js: night, still, plugs, put, show.
const make = (tag, cls) => Object.assign(document.createElement(tag), { className: cls });

// Tiles
const handset = document.querySelector("#handset");
const view = handset.querySelector(".view");
const over = handset.querySelector(".over");
const tiles = new Map([...document.querySelectorAll(".tile")].map((tile) => [tile.dataset.tile, tile]));
const on = (id) => tiles.get(id).getAttribute("aria-pressed") === "true";
const flip = (id, to) => tiles.get(id).setAttribute("aria-pressed", to);
const shapes = { font: "-text", density: "-size", rotate: "-wide" }; // One real screen each, so one at a time.
const layers = {}; // What lies over the screen now.

function screenName() {
  const shape = Object.keys(shapes).find(on);
  return `site/screen-${on("dark") ? "dark" : "light"}${shape ? shapes[shape] : ""}.webp`;
}

let wanted;
async function changeScreen() {
  const name = screenName();
  if (name === wanted) return;
  wanted = name;
  const next = new Image();
  next.src = name;
  next.alt = "The first screen of the app";
  await next.decode().catch(() => {});
  if (wanted !== name) return;
  const old = view.querySelector("picture, img");
  handset.classList.toggle("wide", on("rotate"));
  const screen = handset.firstElementChild;
  screen.classList.toggle("night-screen", on("dark"));
  screen.classList.toggle("day-screen", !on("dark"));
  old.after(next);
  if (still.matches) return old.remove();
  next.animate({ opacity: [0, 1] }, 220).onfinish = () => old.remove();
}

function layer(id, build) {
  if (on(id) === !!layers[id]) return;
  if (!on(id)) {
    layers[id].remove();
    delete layers[id];
    return;
  }
  const part = (layers[id] = make("i", `o-${id}`));
  build?.(part);
  over.append(part);
}

function readingLine(part) {
  const grip = make("b", "");
  part.append(grip);
  let from = null;
  grip.addEventListener("pointerdown", (e) => {
    grip.setPointerCapture(e.pointerId);
    from = [e, parseFloat(part.style.getPropertyValue("--y") || 0.38)];
    e.preventDefault();
  });
  grip.addEventListener("pointermove", (e) => {
    if (!from) return;
    const moved = (e.clientY - from[0].clientY) / (view.getBoundingClientRect().height * 0.88);
    part.style.setProperty("--y", Math.min(1, Math.max(0, from[1] + moved)));
  });
  for (const end of ["pointerup", "pointercancel"]) grip.addEventListener(end, () => (from = null));
}

// The little meter: the time and this screen's real refresh rate.
function meter(part) {
  let frames = 0, since = performance.now();
  const text = (hz) => (part.textContent = `${new Date().toTimeString().slice(0, 8)}  ${hz} Hz`);
  text("…");
  requestAnimationFrame(function count(now) {
    if (!part.isConnected) return;
    frames++;
    if (now - since > 1000) {
      text(Math.round((frames * 1000) / (now - since)));
      frames = 0;
      since = now;
    }
    requestAnimationFrame(count);
  });
}

function showTiles() {
  changeScreen();
  const filters = [on("mono") && "grayscale(1) contrast(1.25)", on("red") && "url(#look-red)"].filter(Boolean);
  view.style.filter = filters.join(" ");
  handset.classList.toggle("shrunk", on("shrink"));
  for (const id of ["dots", "grid", "cross", "cover", "texture", "dim"]) layer(id);
  layer("guide", readingLine);
  layer("meter", meter);
  const battery = view.querySelector(".battery");
  battery.textContent = on("fakebat") ? 69 : 100;
  battery.style.setProperty("--level", on("fakebat") ? "69%" : "100%");
}

for (const [id, tile] of tiles) {
  tile.addEventListener("click", () => {
    const to = !on(id);
    if (to && id in shapes) for (const other in shapes) flip(other, false);
    flip(id, to);
    showTiles();
  });
}
flip("dark", night.matches);
wanted = screenName();
night.addEventListener("change", () => { flip("dark", night.matches); showTiles(); });
// The other screens come once the phone is near, so a tile never waits.
new IntersectionObserver(([seen], watch) => {
  if (!seen.isIntersecting) return;
  watch.disconnect();
  for (const day of ["light", "dark"]) for (const shape of ["", ...Object.values(shapes)]) new Image().src = `site/screen-${day}${shape}.webp`;
}, { rootMargin: "300px" }).observe(handset);

// The clocks on both phones
const clocks = document.querySelectorAll(".status time");
function tick() {
  const now = new Date();
  for (const clock of clocks) clock.textContent = `${now.getHours()}:${String(now.getMinutes()).padStart(2, "0")}`;
  setTimeout(tick, 60000 - (now % 60000));
}
tick();

// The song. Nothing loads before the first press of play.
const sound = document.querySelector(".sound");
const play = document.querySelector(".play");
const media = document.querySelector("#media");
const loudness = () => (media.value / media.max) ** 2;
const bands = [60, 230, 910, 3600, 14000];
const level = [6, 4, 0, 0, 2];
let audio, master, knobs, song;

async function start() {
  audio = new AudioContext();
  audio.resume();
  const soft = new GainNode(audio, { gain: 0.6 });
  // The first and last also carry everything below and above them.
  knobs = bands.map((hz, i) => new BiquadFilterNode(audio, i === 0 ? { type: "lowshelf", frequency: 110 } : i === 4 ? { type: "highshelf", frequency: 8000 } : { type: "peaking", frequency: hz, Q: 0.8 }));
  knobs.forEach((knob, i) => (knob.gain.value = level[i]));
  const guard = new DynamicsCompressorNode(audio, { threshold: -4, knee: 0, ratio: 20, attack: 0.002, release: 0.12 });
  master = new GainNode(audio, { gain: loudness() });
  [soft, ...knobs, guard, master, audio.destination].reduce((a, b) => a.connect(b));
  const file = await fetch("site/lets-go-fishin.mp3");
  const buffer = await audio.decodeAudioData(await file.arrayBuffer());
  song = new AudioBufferSourceNode(audio, { buffer, loop: true, loopStart: 0.08, loopEnd: 0.08 + 12.201156 });
  song.connect(soft);
  song.start(0, 0.08);
}

let playing = false;
function setPlaying(to) {
  playing = to;
  if (to) audio ? audio.resume() : start().catch(() => { audio = null; setPlaying(false); });
  else audio?.suspend();
  sound.classList.toggle("playing", to);
  play.setAttribute("aria-label", to ? "Pause the song" : "Play the song");
  play.lastElementChild.firstElementChild.setAttribute("href", `site/icons.svg#${to ? "pause" : "play_arrow"}`);
}
play.addEventListener("click", () => setPlaying(!playing));
document.addEventListener("visibilitychange", () => { if (document.hidden && playing) setPlaying(false); });

// The curve, like CurveView in the app: 5 points, 12 up and 12 down.
const chart = document.querySelector(".curve svg");
const inputs = [...document.querySelectorAll(".curve input")];
const ready = [...document.querySelectorAll(".ready button")];
const px = (i) => 18 + (324 * (i + 0.5)) / 5;
const py = (v) => 176 - ((v + 12) / 24) * 150;
const seen = [...level];
chart.innerHTML =
  `<rect class="zero" x="8" y="${py(0) - 0.5}" width="344" height="1"/><path class="fill"/><path class="line"/>` +
  bands.map((hz, i) => `<g data-i="${i}"><circle class="dot" cx="${px(i)}" r="11"/><text class="value" x="${px(i)}"></text><text x="${px(i)}" y="202">${hz < 1000 ? hz : `${hz / 1000}k`}</text><circle class="hit" cx="${px(i)}" r="26"/></g>`).join("");
const points = [...chart.querySelectorAll("g")];

function draw() {
  let line = `M4 ${py(seen[0])}H${px(0)}`;
  for (let i = 1; i < 5; i++) {
    const m = (px(i - 1) + px(i)) / 2;
    line += `C${m} ${py(seen[i - 1])} ${m} ${py(seen[i])} ${px(i)} ${py(seen[i])}`;
  }
  line += "H356";
  chart.querySelector(".line").setAttribute("d", line);
  chart.querySelector(".fill").setAttribute("d", `${line}V176H4Z`);
  points.forEach((point, i) => {
    const y = py(seen[i]), v = Math.round(seen[i]);
    for (const circle of point.querySelectorAll("circle")) circle.setAttribute("cy", y);
    const value = point.querySelector(".value");
    value.textContent = v ? (v > 0 ? `+${v}` : v) : "";
    value.setAttribute("y", y + (seen[i] > 8 ? 34 : -20));
  });
}

let running;
function setBand(i, v, now) {
  level[i] = v;
  inputs[i].value = v;
  if (now || still.matches) seen[i] = v;
  knobs?.[i].gain.setTargetAtTime(v, audio.currentTime, 0.03);
  for (const button of ready) button.setAttribute("aria-pressed", button.dataset.shape === level.join());
}
function glide() {
  const from = [...seen], began = performance.now();
  cancelAnimationFrame(running);
  running = requestAnimationFrame(function step(now) {
    const t = Math.min(1, Math.max(0, now - began) / 260), k = 1 - (1 - t) ** 3;
    from.forEach((v, i) => (seen[i] = v + (level[i] - v) * k));
    draw();
    if (t < 1) running = requestAnimationFrame(step);
  });
}
for (const button of ready) button.addEventListener("click", () => { button.dataset.shape.split(",").forEach((v, i) => setBand(i, +v)); glide(); });
inputs.forEach((input, i) => {
  input.addEventListener("input", () => { setBand(i, +input.value, true); draw(); });
  input.addEventListener("focus", () => points[i].classList.toggle("focus", input.matches(":focus-visible")));
  input.addEventListener("blur", () => points[i].classList.remove("focus"));
});
points.forEach((point, i) => {
  const hit = point.lastElementChild;
  hit.addEventListener("pointerdown", (e) => {
    e.preventDefault();
    cancelAnimationFrame(running);
    level.forEach((v, n) => (seen[n] = v));
    hit.setPointerCapture(e.pointerId);
    point.classList.add("held");
  });
  hit.addEventListener("pointermove", (e) => {
    if (!hit.hasPointerCapture(e.pointerId)) return;
    const box = chart.getBoundingClientRect();
    const y = ((e.clientY - box.top) / box.height) * 210;
    setBand(i, Math.max(-12, Math.min(12, Math.round(((176 - y) / 150) * 24 - 12))), true);
    draw();
  });
  hit.addEventListener("lostpointercapture", () => point.classList.remove("held"));
});
level.forEach((v, i) => setBand(i, v, true));
draw();

// Volume desk
const desk = document.querySelector("#desk");
for (const input of desk.querySelectorAll("input")) {
  const row = input.closest("label");
  const fill = () => {
    row.querySelector("output").textContent = `${input.value} of ${input.max}`;
    row.querySelector(".slider").style.setProperty("--v", input.value / input.max);
    if (input === media) master?.gain.setTargetAtTime(loudness(), audio.currentTime, 0.03);
  };
  input.addEventListener("input", fill);
  fill();
}

// Volume tricks. The volume still moves with each press, like in the app.
const lines = [...document.querySelectorAll(".patterns li")];
let pressed = "", pause;

function say(text) {
  desk.querySelector(".say")?.remove();
  const note = make("p", "say");
  note.textContent = text;
  note.setAttribute("role", "status");
  desk.querySelector(".view").append(note);
  if (!still.matches) note.animate({ opacity: [0, 1], transform: ["translateY(16px)", "none"] }, { duration: 300, easing: size.easing });
  setTimeout(() => note.remove(), 1800);
}

function screenshot() {
  const screen = desk.querySelector(".screen");
  const copy = make("div", "shot");
  desk.querySelector(".say")?.remove();
  copy.append(desk.querySelector(".view").cloneNode(true));
  copy.inert = true;
  for (const twin of copy.querySelectorAll("[id]")) twin.removeAttribute("id");
  screen.append(copy);
  const small = "scale(0.3)";
  const edge = "0 0 0 12px #fff, 0 30px 90px 30px #0008";
  copy.animate([
    { transform: "none", boxShadow: edge, offset: 0 },
    { transform: small, boxShadow: edge, offset: 0.2, easing: "linear" },
    { transform: small, boxShadow: edge, opacity: 1, offset: 0.85 },
    { transform: `translateX(-40%) ${small}`, boxShadow: edge, opacity: 0, offset: 1 },
  ], { duration: 2200, easing: "cubic-bezier(0.2, 0, 0, 1)" }).onfinish = () => copy.remove();
}

const acts = {
  DU() { say(desk.classList.toggle("lit") ? "Flashlight on" : "Flashlight off"); },
  UUDD() { setPlaying(!playing); say(playing ? "Playing" : "Paused"); },
  DDUU: screenshot,
  UUDU() {
    desk.classList.remove("lit");
    if (playing) setPlaying(false);
    for (const plug of plugs) put(plug, false);
    show();
    for (const id of tiles.keys()) flip(id, id === "dark" && night.matches);
    showTiles();
    say("Everything off");
  },
};

function markLines() {
  for (const line of lines) {
    const fits = pressed && line.dataset.keys.startsWith(pressed);
    [...line.querySelectorAll("svg")].forEach((arrow, i) => arrow.classList.toggle("hit", fits && i < pressed.length));
  }
}

const known = lines.map((line) => line.dataset.keys);
[...desk.querySelectorAll(".keys-side button")].forEach((button, i) => {
  button.addEventListener("click", () => {
    i ? media.stepDown() : media.stepUp();
    media.dispatchEvent(new Event("input"));
    button.classList.add("down");
    setTimeout(() => button.classList.remove("down"), 120);
    pressed += i ? "D" : "U";
    // What came before may be anything. Only the end that can still become a pattern counts.
    while (!known.some((keys) => keys.startsWith(pressed))) pressed = pressed.slice(1);
    markLines();
    clearTimeout(pause);
    const line = lines[known.indexOf(pressed)];
    if (line) {
      pressed = "";
      line.classList.add("done");
      setTimeout(() => line.classList.remove("done"), 900);
      acts[line.dataset.keys]();
    }
    pause = setTimeout(() => { pressed = ""; markLines(); }, 1200);
  });
});
