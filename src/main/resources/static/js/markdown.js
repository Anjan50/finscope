import { h } from "./util.js";

/** Bold text and [3] citations. A number that matches no known source is left out. */
function inline(text, sources) {
  return text.split(/(\*\*[^*]+\*\*|\s*\[\d+(?:\s*,\s*\d+)*\])/).map((part) => {
    if (part.startsWith("**") && part.endsWith("**") && part.length > 4) return h("strong", {}, inline(part.slice(2, -2), sources));
    if (!/^\s*\[\d+(\s*,\s*\d+)*\]$/.test(part)) return part;
    // A word joiner keeps the citation on the same line as the figure it belongs to.
    return part.match(/\d+/g).map((id) => {
      const source = sources.get(Number(id));
      return source && ["\u2060", h("a", { className: "cite", href: source.url, target: "_blank", rel: "noopener",
        title: source.label, "aria-label": "Source: " + source.label }, id)];
    });
  }).flat(2);
}

const cells = (line) => line.replace(/^\||\|$/g, "").split("|").map((c) => c.trim());

/** Turns the small set of Markdown the assistant is asked to use into elements, never into raw HTML. */
export function markdown(text, sources) {
  const blocks = [];
  let open = null;
  for (const raw of text.split("\n")) {
    const line = raw.trim();
    const item = line.match(/^(?:([-*])|\d+\.)\s+(.*)/);
    const kind = !line ? null : line.startsWith("|") ? "table" : item ? (item[1] ? "ul" : "ol") : "p";
    if (!kind) { open = null; continue; }
    if (open?.kind !== kind) blocks.push(open = { kind, lines: [] });
    open.lines.push(item ? item[2] : line.replace(/^#+\s+/, ""));
  }
  return blocks.map(({ kind, lines }) => {
    if (kind === "p") return h("p", {}, inline(lines.join(" "), sources));
    if (kind !== "table") return h(kind, {}, lines.map((l) => h("li", {}, inline(l, sources))));
    const [head, ...rows] = lines.filter((l) => !/^\|[\s:|-]+$/.test(l)).map(cells);
    if (!head) return "";
    return h("div", { className: "scroll", tabindex: 0, role: "region", "aria-label": "Table" }, h("table", {},
      h("thead", {}, h("tr", {}, head.map((c) => h("th", { scope: "col" }, inline(c, sources))))),
      h("tbody", {}, rows.map((r) => h("tr", {}, r.map((c, i) => h(i ? "td" : "th", i ? {} : { scope: "row" }, inline(c, sources))))))));
  });
}
