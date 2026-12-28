import { api, day, h, toast } from "./util.js";
import { companyPage } from "./company.js";
import { comparePage } from "./compare.js";
import { setUpSearch } from "./search.js";
import { ask, setUpAssistant } from "./assistant.js";

const main = document.getElementById("main");
let watched = [];
let current = null;
let onScreen = [];
let loading;
let shown = location.hash;

async function sidebar() {
  try {
    const [list, alerts] = await Promise.all([api("/watchlist"), api("/alerts?limit=30")]);
    watched = list;
    document.getElementById("watchlist").replaceChildren(...(list.length
      ? list.map((w) => h("li", {}, h("a", { href: "#/company/" + w.ticker, "aria-current": w.ticker === current ? "page" : undefined }, w.ticker)))
      : [h("li", { className: "note" }, "Open a company and select Watch to follow it here.")]));
    document.getElementById("alerts").replaceChildren(...(alerts.length
      ? alerts.map((a) => h("li", { className: a.read ? "read" : undefined }, h("strong", {}, a.ticker + " "),
        h("a", { href: a.sourceUrl, target: "_blank", rel: "noopener" }, a.title),
        h("p", { className: "muted" }, a.detail + (a.type === "FINANCIAL_CHANGE" ? "" : ` Seen ${day(a.createdAt)}.`)),
        h("button", { type: "button", className: "link", "aria-label": `Explain: ${a.ticker} ${a.title}`,
          onclick: () => ask(`Explain this alert for ${a.ticker}: ${a.title}. ${a.detail}`) }, "Explain")))
      : [h("li", { className: "note" }, "New filings and large changes at companies you watch appear here.")]));
    document.getElementById("mark-read").hidden = !alerts.some((a) => !a.read);
  } catch (error) {
    toast(error.message);
  }
}

const goCompare = (tickers) => { location.hash = "#/compare/" + tickers.join(","); };

async function route() {
  loading?.abort();
  const request = loading = new AbortController();
  document.getElementById("source").hidePopover();
  const [, view, argument = ""] = decodeURIComponent(location.hash).split("/");
  const comparing = view === "compare";
  current = comparing ? null : (argument || watched[0]?.ticker || "AAPL").toUpperCase();
  for (const [id, on] of [["nav-company", !comparing], ["nav-compare", comparing]]) {
    document.getElementById(id).toggleAttribute("aria-current", on);
  }
  onScreen = comparing ? [...new Set(argument.split(",").filter(Boolean))].slice(0, 4) : [current];
  main.setAttribute("aria-busy", "true");
  if (!main.childElementCount) main.replaceChildren(h("p", {}, "Fetching filings from SEC…"));
  try {
    const page = comparing
      ? await comparePage(onScreen, request.signal, goCompare)
      : await companyPage(current, request.signal, sidebar);
    if (request.signal.aborted) return;
    main.replaceChildren(page.node);
    if (shown !== location.hash) scrollTo(0, 0);
    shown = location.hash;
    document.title = page.title + " | FinScope";
  } catch (error) {
    if (error.name === "AbortError" || request.signal.aborted) return;
    main.replaceChildren(h("div", { role: "alert" }, h("h1", {}, "Could not open " + (current ?? "this page")), h("p", {}, error.message)));
  }
  main.setAttribute("aria-busy", "false");
  sidebar();
}

document.getElementById("mark-read").addEventListener("click", async () => {
  try {
    await api("/alerts/read", { method: "POST" });
  } catch (error) {
    toast(error.message);
  }
  sidebar();
});
setUpAssistant(() => onScreen);
setUpSearch((ticker) => { location.hash = "#/company/" + ticker; });
addEventListener("hashchange", route);
setInterval(sidebar, 60_000);
await sidebar();
route();
