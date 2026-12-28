import { api, h } from "./util.js";

export function setUpSearch(open) {
  const input = document.getElementById("search");
  const list = document.getElementById("results");
  let matches = [];
  let active = -1;
  let timer;
  let request;

  const close = () => {
    list.hidden = true;
    active = -1;
    input.setAttribute("aria-expanded", "false");
    input.removeAttribute("aria-activedescendant");
  };
  const pick = (ticker) => {
    clearTimeout(timer);
    request?.abort();
    input.value = "";
    close();
    input.blur();
    open(ticker);
  };
  const highlight = (index) => {
    active = index;
    [...list.querySelectorAll("[role=option]")].forEach((li, i) => li.setAttribute("aria-selected", String(i === index)));
    if (index >= 0) input.setAttribute("aria-activedescendant", "result-" + index);
  };
  const show = (children) => {
    list.replaceChildren(...children);
    list.hidden = false;
    input.setAttribute("aria-expanded", "true");
  };

  async function run() {
    const text = input.value.trim();
    request?.abort();
    if (!text) return close();
    request = new AbortController();
    try {
      matches = await api("/companies/search?limit=8&q=" + encodeURIComponent(text), { signal: request.signal });
      if (matches.length) {
        show(matches.map((m, i) => h("li", { id: "result-" + i, role: "option", "aria-selected": "false",
          onpointerdown: (e) => { e.preventDefault(); pick(m.ticker); } }, h("b", {}, m.ticker), h("span", {}, m.name))));
        highlight(0);
        return;
      }
      const directory = await api("/directory", { signal: request.signal });
      active = -1;
      show([h("li", { className: "note" }, directory.complete ? "No company matches."
        : `No match among the ${directory.tickers} built-in companies. Set SEC_CONTACT to search every company listed with SEC.`)]);
    } catch (error) {
      if (error.name !== "AbortError") show([h("li", { className: "note" }, error.message)]);
    }
  }

  input.addEventListener("input", () => {
    matches = [];
    clearTimeout(timer);
    timer = setTimeout(run, 150);
  });
  input.addEventListener("blur", close);
  input.addEventListener("keydown", (e) => {
    if (e.key === "Escape") return close();
    if (e.key === "Enter") {
      e.preventDefault();
      if (matches[active]) pick(matches[active].ticker);
      return;
    }
    if (matches.length && (e.key === "ArrowDown" || e.key === "ArrowUp")) {
      e.preventDefault();
      highlight((active + (e.key === "ArrowDown" ? 1 : -1) + matches.length) % matches.length);
    }
  });
}
