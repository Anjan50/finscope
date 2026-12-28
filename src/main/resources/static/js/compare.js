import { api, h, METRICS, RATIOS, trace } from "./util.js";
import { lines } from "./charts.js";
import { ask } from "./assistant.js";

const MAX = 4;

export async function comparePage(tickers, signal, go) {
  const page = h("div");
  page.style.display = "contents";
  const input = h("input", { type: "text", placeholder: "Add a ticker", "aria-label": "Ticker to add", maxlength: 16, autocapitalize: "characters" });
  const form = h("form", { className: "compare-form", onsubmit: (e) => {
    e.preventDefault();
    const next = input.value.trim().toUpperCase().replace(".", "-");
    if (next && !tickers.includes(next)) go([...tickers, next]);
  } },
    tickers.map((t) => h("span", { className: "chip" }, t,
      h("button", { type: "button", "aria-label": "Remove " + t, onclick: () => go(tickers.filter((x) => x !== t)) }, "×"))),
    tickers.length < MAX && [input, h("button", { className: "button" }, "Add")],
    tickers.length > 1 && h("button", { type: "button", className: "button", onclick: () =>
      ask(`Compare ${tickers.join(", ")} in plain words. How do they differ on growth, profit and debt?`) }, "Explain"),
    tickers.length > 1 && h("a", { className: "button", href: "/api/compare/export.csv?tickers=" + encodeURIComponent(tickers.join(",")), download: true }, "Export CSV"));
  const head = h("div", {}, h("h1", {}, "Compare companies"), form);
  if (tickers.length < 2) {
    page.append(head, h("p", { className: "muted" }, tickers.length
      ? "Add at least one more company to compare."
      : "Add two to four companies by ticker, such as AAPL and MSFT."));
    return { title: "Compare", node: page };
  }

  let companies;
  try {
    companies = await api("/compare?tickers=" + encodeURIComponent(tickers.join(",")), { signal });
  } catch (error) {
    if (error.name === "AbortError") throw error;
    page.append(head, h("p", { role: "alert" }, error.message));
    return { title: "Compare", node: page };
  }

  let metric = "revenue";
  const chartBox = h("section", { className: "sheet" });
  const drawChart = () => {
    const years = [...new Set(companies.flatMap((c) => c.years.map((y) => y.fiscalYear)))].sort();
    const name = METRICS.find((m) => m[0] === metric)[1];
    chartBox.replaceChildren(
      h("div", { className: "heading-row" }, h("h2", {}, name + " by fiscal year"),
        h("div", { className: "choices", role: "group", "aria-label": "Figure to chart" }, METRICS.filter(([key]) =>
          ["revenue", "netIncome", "operatingCashFlow", "totalAssets", "totalLiabilities"].includes(key)).map(([key, label]) =>
          h("button", { type: "button", "aria-pressed": String(key === metric), onclick: () => {
            metric = key;
            drawChart();
            chartBox.querySelector("[aria-pressed=true]").focus();
          } }, label)))),
      lines({ label: name + " by fiscal year", years, series: companies.map((c, k) => ({
        name: c.ticker, color: `var(--series-${k + 1})`,
        values: years.map((y) => c.years.find((s) => s.fiscalYear === y)?.figures[metric]?.amount),
      })) }));
  };
  drawChart();

  const row = (label, cell) => h("tr", {}, h("th", { scope: "row" }, label), companies.map((c) => h("td", {}, cell(c))));
  const table = h("section", { className: "sheet" }, h("h2", {}, "Latest fiscal year"),
    h("div", { className: "scroll" }, h("table", {},
      h("thead", {}, h("tr", {}, h("th", { scope: "col" }, "Company"), companies.map((c) => h("th", { scope: "col" }, h("a", { href: "#/company/" + c.ticker }, c.name))))),
      h("tbody", {}, row("Fiscal year", (c) => String(c.years[0]?.fiscalYear ?? "–")), row("Year ended", (c) => c.years[0]?.periodEnd ?? "–"),
        METRICS.map(([key, label]) => row(label, (c) => trace(`${c.ticker} ${label.toLowerCase()}`, c.years[0]?.fiscalYear, c.years[0]?.figures[key])))),
      h("tbody", { className: "ratios" }, RATIOS.map(([key, label, format]) => row(label, (c) => format(c.ratios[0]?.[key])))),
      h("tbody", { className: "ratios" }, ["Profitability", "Revenue trend", "Liability exposure"].map((name) => row(name, (c) => {
        const found = c.indicators.find((i) => i.name === name);
        return found ? h("span", { className: found.tone }, found.rating) : "–";
      }))))),
    h("p", { className: "note" }, "Fiscal years end on different dates, so the same year number can cover different months. An asterisk marks a figure worked out by FinScope. Banks and insurers rarely report current assets."));
  page.append(head, chartBox, table);
  return { title: "Compare " + companies.map((c) => c.ticker).join(", "), node: page };
}
