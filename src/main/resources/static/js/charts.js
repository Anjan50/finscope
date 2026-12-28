import { h, svg, money } from "./util.js";

const HEIGHT = 300;
const PAD = { top: 24, right: 12, bottom: 28, left: 56 };

/** Round axis steps that cover every value and always include zero. */
export function ticks(values) {
  const max = Math.max(0, ...values);
  const min = Math.min(0, ...values);
  const rough = (max - min || 1) / 4;
  const power = 10 ** Math.floor(Math.log10(rough));
  const step = [1, 2, 2.5, 5, 10].map((m) => m * power).find((s) => s >= rough);
  const result = [];
  for (let i = Math.floor(min / step); i <= Math.ceil(max / step); i++) result.push(i * step);
  return result;
}

function axisLabel(value, all) {
  if (value === 0) return "$0";
  const top = Math.max(...all.map(Math.abs));
  const [scale, unit] = top >= 1e12 ? [1e12, "T"] : top >= 1e9 ? [1e9, "B"] : [1e6, "M"];
  return (value < 0 ? "-$" : "$") + +(Math.abs(value) / scale).toFixed(2) + unit;
}

function frame(root, label, all) {
  const width = Math.max(300, root.clientWidth || 700);
  const y = (v) => PAD.top + (HEIGHT - PAD.top - PAD.bottom) * (1 - (v - all[0]) / (all.at(-1) - all[0]));
  const plot = svg("svg", { viewBox: `0 0 ${width} ${HEIGHT}`, role: "group", "aria-label": label });
  for (const tick of all) {
    plot.append(
      svg("line", { x1: PAD.left, x2: width - PAD.right, y1: y(tick), y2: y(tick), class: tick === 0 ? "axis" : "grid" }),
      svg("text", { x: PAD.left - 8, y: y(tick) + 4, "text-anchor": "end" }, axisLabel(tick, all)));
  }
  return { width, y, plot };
}

function tooltip(root, x, width, title, rows, shape) {
  root.querySelector(".tip")?.remove();
  const tip = h("div", { className: "tip" }, title, rows.map(([color, value, name]) => {
    const key = h("span", { className: "key " + shape });
    key.style.background = color;
    return h("div", {}, key, h("strong", {}, value), name);
  }));
  root.append(tip);
  const at = (x / width) * root.clientWidth;
  tip.style.left = Math.max(0, Math.min(at - tip.offsetWidth / 2, root.clientWidth - tip.offsetWidth)) + "px";
}

function legend(series, shape) {
  return h("ul", { className: "legend" }, series.map((s) => {
    const key = h("span", { className: "key " + shape });
    key.style.background = s.color;
    return h("li", {}, key, s.name);
  }));
}

/** Rounded at the data end, square at zero. */
function bar(x, width, zero, end) {
  const r = Math.min(4, width / 2, Math.abs(end - zero));
  const s = end < zero ? 1 : -1;
  return `M${x},${zero}V${end + s * r}Q${x},${end} ${x + r},${end}H${x + width - r}Q${x + width},${end} ${x + width},${end + s * r}V${zero}Z`;
}

/** Keeps a chart drawn to fit its container. */
function responsive(draw) {
  const root = h("div", { className: "chart" });
  let last = 0;
  new ResizeObserver(() => {
    if (root.clientWidth !== last) {
      last = root.clientWidth;
      draw(root);
    }
  }).observe(root);
  return root;
}

export function columns({ label, years, series, chosen, onChoose }) {
  const values = series.flatMap((s) => s.values.filter((v) => v !== undefined));
  if (!values.length) return h("p", { className: "note" }, "This company does not report this figure.");
  const all = ticks(values);
  const chart = responsive((root) => {
    const { width, y, plot } = frame(root, label, all);
    const slot = (width - PAD.left - PAD.right) / years.length;
    const thick = Math.min(24, (slot * 0.7) / series.length);
    years.forEach((year, i) => {
      const middle = PAD.left + slot * (i + 0.5);
      const group = svg("g");
      const fill = (color) => (year === chosen ? color : `color-mix(in oklab, ${color} 45%, var(--sheet))`);
      series.forEach((s, k) => {
        const value = s.values[i];
        if (!value) return;
        const x = middle - (thick * series.length + 2 * (series.length - 1)) / 2 + k * (thick + 2);
        group.append(svg("path", { d: bar(x, thick, y(0), y(value)), fill: fill(s.color) }));
      });
      const only = series.length === 1 && year === chosen ? series[0].values[i] : undefined;
      if (only !== undefined) {
        plot.append(svg("text", { x: middle, y: y(only) + (only < 0 ? 16 : -8), "text-anchor": "middle", class: "strong" }, money(only, 1)));
      }
      const rows = series.map((s) => [s.color, money(s.values[i]), s.name]);
      const show = () => tooltip(root, middle, width, "Fiscal " + year, rows, "");
      const hit = svg("rect", {
        x: PAD.left + slot * i, y: PAD.top, width: slot, height: HEIGHT - PAD.top - PAD.bottom, class: "hit",
        tabindex: 0, role: "button", "aria-pressed": year === chosen,
        "aria-label": `Fiscal ${year}: ${rows.map((r) => `${r[2]} ${r[1]}`).join(", ")}`,
        onpointerenter: show, onfocus: show,
        onpointerleave: () => root.querySelector(".tip")?.remove(), onblur: () => root.querySelector(".tip")?.remove(),
        onclick: () => onChoose(year),
        onkeydown: (e) => { if (e.key === "Enter" || e.key === " ") { e.preventDefault(); onChoose(year); } },
      });
      plot.append(group, svg("text", { x: middle, y: HEIGHT - 8, "text-anchor": "middle", class: year === chosen ? "strong" : "" },
        slot < 40 ? "’" + String(year).slice(2) : year), hit);
    });
    root.replaceChildren(plot);
  });
  return series.length > 1 ? h("div", {}, chart, legend(series, "")) : chart;
}

export function lines({ label, years, series }) {
  const values = series.flatMap((s) => s.values.filter((v) => v !== undefined));
  if (!values.length) return h("p", { className: "note" }, "None of these companies report this figure.");
  const all = ticks(values);
  const chart = responsive((root) => {
    const { width, y, plot } = frame(root, label, all);
    const inner = width - PAD.left - PAD.right - 24;
    const x = (i) => PAD.left + 12 + (years.length > 1 ? (inner * i) / (years.length - 1) : inner / 2);
    years.forEach((year, i) => plot.append(svg("text", { x: x(i), y: HEIGHT - 8, "text-anchor": "middle" },
      inner / years.length < 40 ? "’" + String(year).slice(2) : year)));
    for (const s of series) {
      let path = "";
      s.values.forEach((v, i) => { if (v !== undefined) path += (path && s.values[i - 1] !== undefined ? "L" : "M") + x(i) + "," + y(v); });
      plot.append(svg("path", { d: path, fill: "none", stroke: s.color, "stroke-width": 2, "stroke-linejoin": "round", "stroke-linecap": "round" }));
      const end = s.values.findLastIndex((v) => v !== undefined);
      if (end >= 0) plot.append(svg("circle", { cx: x(end), cy: y(s.values[end]), r: 5, fill: s.color, stroke: "var(--sheet)", "stroke-width": 2 }));
    }
    const cross = svg("line", { y1: PAD.top, y2: HEIGHT - PAD.bottom, class: "axis", visibility: "hidden" });
    plot.append(cross);
    let at = years.length - 1;
    const show = (i) => {
      at = i;
      cross.setAttribute("x1", x(i));
      cross.setAttribute("x2", x(i));
      cross.setAttribute("visibility", "visible");
      tooltip(root, x(i), width, "Fiscal " + years[i], series.map((s) => [s.color, money(s.values[i]), s.name]), "line");
    };
    const hide = () => { cross.setAttribute("visibility", "hidden"); root.querySelector(".tip")?.remove(); };
    plot.append(svg("rect", {
      x: PAD.left, y: PAD.top, width: width - PAD.left - PAD.right, height: HEIGHT - PAD.top - PAD.bottom, class: "hit",
      tabindex: 0, role: "img", "aria-label": label + ". The table below lists the latest values.",
      onpointermove: (e) => {
        const box = plot.getBoundingClientRect();
        const px = ((e.clientX - box.left) / box.width) * width;
        show(Math.max(0, Math.min(years.length - 1, Math.round(((px - PAD.left - 12) / inner) * (years.length - 1)))));
      },
      onpointerleave: hide, onblur: hide, onfocus: () => show(at),
      onkeydown: (e) => {
        const move = { ArrowLeft: -1, ArrowRight: 1 }[e.key];
        if (move) { e.preventDefault(); show(Math.max(0, Math.min(years.length - 1, at + move))); }
      },
    }));
    root.replaceChildren(plot);
  });
  return h("div", {}, chart, legend(series, "line"));
}
