/** Builds an element. Text always goes in as text, never as HTML. */
export function h(tag, props = {}, ...children) {
  const node = document.createElement(tag);
  for (const [name, value] of Object.entries(props)) {
    if (value === undefined || value === null || value === false) continue;
    if (name.startsWith("on")) node.addEventListener(name.slice(2), value);
    else node.setAttribute(name === "className" ? "class" : name, value === true ? "" : value);
  }
  node.append(...children.flat().filter((c) => c !== null && c !== undefined && c !== false));
  return node;
}

export function svg(tag, props = {}, ...children) {
  const node = document.createElementNS("http://www.w3.org/2000/svg", tag);
  for (const [name, value] of Object.entries(props)) {
    if (name.startsWith("on")) node.addEventListener(name.slice(2), value);
    else node.setAttribute(name, value);
  }
  node.append(...children);
  return node;
}

export async function api(path, options = {}) {
  let response;
  try {
    response = await fetch("/api" + path, options);
  } catch (error) {
    if (error.name === "AbortError") throw error;
    throw new Error("FinScope is not running. Start it, then reload this page.");
  }
  if (!response.ok) {
    const problem = await response.json().catch(() => ({}));
    throw new Error(problem.detail || "Something went wrong. Try again.");
  }
  return response.status === 204 ? null : response.json();
}

export function money(value, digits = 2) {
  if (value === undefined || value === null) return "–";
  const size = Math.abs(value);
  const [scale, unit] = size >= 1e12 ? [1e12, "T"] : size >= 1e9 ? [1e9, "B"] : [1e6, "M"];
  return (value < 0 ? "-$" : "$") + (size / scale).toFixed(digits) + unit;
}

export const percent = (v) => (v === null || v === undefined ? "–" : (v * 100).toFixed(1) + "%");
export const times = (v) => (v === null || v === undefined ? "–" : v.toFixed(2) + "×");

export function day(iso) {
  return new Date(iso.length === 10 ? iso + "T12:00:00" : iso)
    .toLocaleDateString("en-US", { year: "numeric", month: "short", day: "numeric" });
}

let toastTimer;
export function toast(message) {
  const node = document.getElementById("toast");
  node.textContent = message;
  clearTimeout(toastTimer);
  toastTimer = setTimeout(() => { node.textContent = ""; }, 5000);
}

export const METRICS = [
  ["revenue", "Revenue"], ["netIncome", "Net income"], ["operatingIncome", "Operating income"],
  ["operatingCashFlow", "Operating cash flow"], ["totalAssets", "Total assets"],
  ["totalLiabilities", "Total liabilities"], ["equity", "Shareholders’ equity"],
  ["currentAssets", "Current assets"], ["currentLiabilities", "Current liabilities"],
  ["longTermDebt", "Long-term debt"],
];

export const RATIOS = [
  ["netMargin", "Net margin", percent], ["operatingMargin", "Operating margin", percent],
  ["returnOnAssets", "Return on assets", percent], ["returnOnEquity", "Return on equity", percent],
  ["liabilitiesToAssets", "Liabilities to assets", percent], ["currentRatio", "Current ratio", times],
  ["debtToEquity", "Long-term debt to equity", times], ["revenueGrowth", "Revenue growth", percent],
  ["netIncomeGrowth", "Net income growth", percent],
];

/** A figure that opens its source when clicked. */
export function trace(label, year, figure) {
  if (!figure) return document.createTextNode("–");
  const button = h("button", { type: "button", className: "trace", title: "Show source" },
    money(figure.amount) + (figure.derived ? "*" : ""));
  button.addEventListener("click", () => {
    const box = document.getElementById("source");
    box.replaceChildren(
      h("strong", {}, "$" + figure.amount.toLocaleString("en-US")),
      h("p", {}, `${label}, fiscal ${year}`),
      h("p", { className: "muted" }, figure.derived
        ? `Not reported directly. Worked out as ${figure.concept.replace(" - ", " minus ")}.`
        : `Reported as ${figure.concept}`),
      h("p", { className: "muted" }, `Form ${figure.form}, filed ${day(figure.filedOn)}`),
      h("p", {}, h("a", { href: figure.sourceUrl, target: "_blank", rel: "noopener" }, "Open the filing on SEC.gov")));
    box.showPopover();
    const at = button.getBoundingClientRect();
    const left = Math.min(at.left, document.documentElement.clientWidth - box.offsetWidth - 16);
    const below = at.bottom + box.offsetHeight + 16 < innerHeight;
    box.style.left = Math.max(16, left) + scrollX + "px";
    box.style.top = (below ? at.bottom + 6 : at.top - box.offsetHeight - 6) + scrollY + "px";
  });
  return button;
}
