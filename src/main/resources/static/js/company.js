import { api, day, h, METRICS, money, percent, RATIOS, toast, trace } from "./util.js";
import { columns } from "./charts.js";
import { ask } from "./assistant.js";

const VIEWS = {
  Revenue: [["revenue", "Revenue"]],
  "Net income": [["netIncome", "Net income"]],
  "Assets and liabilities": [["totalAssets", "Total assets"], ["totalLiabilities", "Total liabilities"]],
};

export async function companyPage(ticker, signal, onWatchChange) {
  const path = "/companies/" + encodeURIComponent(ticker);
  // The first request fetches from SEC when needed, and the rest then read the stored copy.
  const profile = await api(path, { signal });
  const [financials, ratios, changes, filings] = await Promise.all(
    ["/financials", "/ratios", "/changes", "/filings?limit=12"].map((p) => api(path + p, { signal })));
  const years = financials.years;
  const state = { year: years[0]?.fiscalYear, view: "Revenue" };
  const page = h("div", { className: "page" });
  page.style.display = "contents";

  const render = () => {
    page.replaceChildren(head(), ...(years.length ? [figures(), overview(), statement()] : [empty()]), filingList());
  };

  function head() {
    const meta = [
      profile.exchange ? `${profile.exchange}: ${profile.ticker}` : profile.ticker,
      profile.industry,
      years.length ? `latest fiscal year ended ${day(years[0].periodEnd)}` : null,
    ].filter(Boolean).join(", ");
    const watch = h("button", { type: "button", className: "button primary", onclick: async () => {
      watch.disabled = true;
      try {
        if (profile.watched) await api("/watchlist/" + encodeURIComponent(profile.ticker), { method: "DELETE" });
        else await api("/watchlist", { method: "POST", headers: { "Content-Type": "application/json" }, body: JSON.stringify({ ticker: profile.ticker }) });
        profile.watched = !profile.watched;
        toast(profile.watched ? `Watching ${profile.ticker}. New filings will appear under Alerts.` : `Stopped watching ${profile.ticker}.`);
        onWatchChange();
      } catch (error) { toast(error.message); }
      render();
    } }, profile.watched ? "Stop watching" : "Watch");
    const refresh = h("button", { type: "button", className: "button", onclick: async () => {
      refresh.disabled = true;
      refresh.textContent = "Refreshing…";
      try {
        const result = await api(path + "/refresh", { method: "POST" });
        toast(result.newFilings ? `Refreshed. ${result.newFilings} new filings.` : "Refreshed. No new filings.");
        onWatchChange();
        dispatchEvent(new HashChangeEvent("hashchange"));
      } catch (error) {
        toast(error.message);
        render();
      }
    } }, "Refresh");
    return h("div", { className: "company-head" },
      h("div", {}, h("h1", {}, profile.name), h("p", {}, meta + ".")),
      h("div", { className: "actions" }, watch, refresh,
        years.length > 0 && h("button", { type: "button", className: "button", onclick: () =>
          ask(`Explain ${profile.ticker}'s latest results in plain words. What stands out, good and bad?`) }, "Explain"),
        h("a", { className: "button", href: `#/compare/${profile.ticker}` }, "Compare"),
        h("a", { className: "button", href: `/api${path}/export.csv`, download: true }, "Export CSV")));
  }

  function figures() {
    const i = years.findIndex((y) => y.fiscalYear === state.year);
    const now = years[i];
    const before = years[i + 1]?.fiscalYear === now.fiscalYear - 1 ? years[i + 1] : null;
    const ratio = ratios.years[i];
    const change = (key) => {
      const a = now.figures[key]?.amount;
      const b = before?.figures[key]?.amount;
      if (a === undefined || !(b > 0)) return "Fiscal " + now.fiscalYear;
      const rate = (a - b) / b;
      return `${rate >= 0 ? "▲" : "▼"} ${Math.abs(rate * 100).toFixed(1)}% on ${before.fiscalYear}`;
    };
    const item = (label, value, note) => h("div", {}, h("dt", {}, label), h("dd", {}, value, h("small", {}, note)));
    return h("dl", { className: "figures", "aria-label": "Key figures for fiscal " + now.fiscalYear },
      ["revenue", "netIncome", "totalAssets", "totalLiabilities"].map((key) => {
        const label = METRICS.find((m) => m[0] === key)[1];
        return item(label, trace(label, now.fiscalYear, now.figures[key]), change(key));
      }),
      item("Net margin", percent(ratio.netMargin), "Net income ÷ revenue"),
      item("Liabilities to assets", percent(ratio.liabilitiesToAssets), "Fiscal " + now.fiscalYear));
  }

  function choose(year) {
    const focus = document.activeElement?.closest(".chart") ? ".chart .hit[aria-pressed=true]" : ".year[aria-pressed=true]";
    state.year = year;
    render();
    requestAnimationFrame(() => page.querySelector(focus)?.focus({ preventScroll: true }));
  }

  function overview() {
    const ordered = [...years].reverse();
    const chart = columns({
      label: state.view + " by fiscal year",
      years: ordered.map((y) => y.fiscalYear),
      series: VIEWS[state.view].map(([key, name], k) => ({
        name, color: `var(--series-${k + 1})`, values: ordered.map((y) => y.figures[key]?.amount),
      })),
      chosen: state.year,
      onChoose: choose,
    });
    return h("div", { className: "sheet split" },
      h("section", { "aria-label": "History" },
        h("div", { className: "heading-row" }, h("h2", {}, state.view + " by fiscal year"),
          h("div", { className: "choices", role: "group", "aria-label": "Figure to chart" },
            Object.keys(VIEWS).map((view) => h("button", { type: "button", "aria-pressed": String(view === state.view),
              onclick: () => { state.view = view; render(); page.querySelector(".choices [aria-pressed=true]").focus(); } }, view)))),
        chart),
      h("div", { className: "reading" },
        h("section", {}, h("h2", {}, `Indicators for ${years[0].fiscalYear}`),
          h("ul", {}, ratios.indicators.map((i) => h("li", {},
            h("div", { className: "row" }, i.name, h("span", { className: i.tone }, i.rating)), h("p", {}, i.rule)))),
          h("p", { className: "note" }, "Simple fixed rules, not credit ratings.")),
        h("section", {}, h("h2", {}, `Large changes in ${years[0].fiscalYear}`),
          changes.length
            ? h("ul", {}, changes.map((c) => h("li", {}, h("div", { className: "row" }, h("span", { className: c.tone }, c.title)), h("p", {}, c.detail))))
            : h("p", { className: "note" }, "Nothing moved enough to flag."))));
  }

  function statement() {
    const mark = (year) => (year === state.year ? "chosen" : undefined);
    const derived = years.some((y) => Object.values(y.figures).some((f) => f.derived));
    return h("section", { className: "sheet" }, h("h2", {}, "Annual figures and ratios"),
      h("p", { className: "muted" }, "Select any amount to see the filing it came from."),
      h("div", { className: "scroll", tabindex: 0, role: "region", "aria-label": "Annual figures table" }, h("table", {},
        h("thead", {}, h("tr", {}, h("th", { scope: "col" }, "Fiscal year"), years.map((y) => h("th", { scope: "col", className: mark(y.fiscalYear) },
          h("button", { type: "button", className: "year", "aria-pressed": String(y.fiscalYear === state.year), onclick: () => choose(y.fiscalYear) }, String(y.fiscalYear)))))),
        h("tbody", {}, METRICS.filter(([key]) => years.some((y) => y.figures[key])).map(([key, label]) => h("tr", {}, h("th", { scope: "row" }, label),
          years.map((y) => h("td", { className: mark(y.fiscalYear) }, trace(label, y.fiscalYear, y.figures[key])))))),
        h("tbody", { className: "ratios" }, RATIOS.filter(([key]) => ratios.years.some((r) => r[key] !== null)).map(([key, label, format]) =>
          h("tr", {}, h("th", { scope: "row" }, label), ratios.years.map((r) => h("td", { className: mark(r.fiscalYear) }, format(r[key])))))))),
      h("p", { className: "note" }, (derived ? "* Worked out by FinScope because the company does not report it directly. " : "")
        + "Each year shows the most recently filed value. When a company sells or spins off a business it restates only recent years, so growth across older years can look exaggerated."));
  }

  function empty() {
    return h("section", { className: "sheet" }, h("h2", {}, "No annual figures available"),
      h("p", { className: "note" }, "FinScope reads US dollar figures tagged under US accounting rules. This company may report under international rules or may not have filed an annual report yet. Its filings are listed below."));
  }

  function filingList() {
    return h("section", { className: "sheet" },
      h("div", { className: "heading-row" }, h("h2", {}, "Recent filings"),
        h("a", { href: profile.secUrl, target: "_blank", rel: "noopener" }, "All filings on SEC.gov")),
      h("div", { className: "scroll" }, h("table", { className: "filings" },
        h("thead", {}, h("tr", {}, ["Filed", "Form", "What it is", "Period"].map((t) => h("th", { scope: "col" }, t)))),
        h("tbody", {}, filings.map((f) => h("tr", {}, h("td", {}, day(f.filedOn)),
          h("td", {}, h("a", { href: f.url, target: "_blank", rel: "noopener" }, f.form)), h("td", {}, f.title),
          h("td", {}, f.reportDate ? day(f.reportDate) : "–")))))),
      h("p", { className: "note" }, `Checked with SEC ${new Date(profile.refreshedAt).toLocaleString("en-US", { dateStyle: "medium", timeStyle: "short" })}.`));
  }

  render();
  return { title: profile.name, node: page };
}
