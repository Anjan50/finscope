import { api, h } from "./util.js";
import { markdown } from "./markdown.js";

const panel = document.getElementById("assistant");
const toggle = document.getElementById("ask");
const log = document.getElementById("chat");
const starters = document.getElementById("starters");
const form = document.getElementById("question");
const input = form.elements.message;
const send = document.getElementById("send");

let viewing = () => [];
let enabled;
let conversation = null;
let sources = new Map();
let running = null;

/** Opens the panel and asks, from a button elsewhere on the page. */
export function ask(text) {
  open(true).then(() => { if (enabled) submit(text); });
}

export function setUpAssistant(tickersOnScreen) {
  viewing = tickersOnScreen;
  toggle.addEventListener("click", () => open(panel.hidden));
  document.getElementById("close-chat").addEventListener("click", () => open(false));
  document.getElementById("new-chat").addEventListener("click", reset);
  panel.addEventListener("keydown", (e) => { if (e.key === "Escape") open(false); });
  form.addEventListener("submit", (e) => { e.preventDefault(); running ? running.abort() : submit(input.value); });
  input.addEventListener("keydown", (e) => {
    if (e.key !== "Enter" || e.shiftKey || e.isComposing) return;
    e.preventDefault();
    if (!running) submit(input.value);
  });
  addEventListener("hashchange", () => { if (!panel.hidden && enabled && !log.childElementCount) suggest(); });
}

async function open(show) {
  panel.hidden = !show;
  toggle.setAttribute("aria-expanded", String(show));
  document.body.classList.toggle("chatting", show);
  if (!show) { toggle.focus(); return; }
  if (!enabled) {
    try {
      enabled = (await api("/assistant")).enabled;
      form.hidden = !enabled;
      if (!enabled) starters.replaceChildren(setup());
    } catch (error) {
      form.hidden = true;
      starters.replaceChildren(h("p", { role: "alert" }, error.message));
      return;
    }
  }
  if (enabled) {
    input.focus();
    if (!log.childElementCount) suggest();
  }
}

function setup() {
  return h("div", { className: "setup" }, h("h3", {}, "Add your Claude API key"),
    h("ol", {},
      h("li", {}, "Create a key in the ", h("a", { href: "https://platform.claude.com/settings/keys", target: "_blank", rel: "noopener" }, "Claude Console"), "."),
      h("li", {}, "In the FinScope folder, open the file named .env, or create it."),
      h("li", {}, "Add this line with your key: ", h("code", {}, "ANTHROPIC_API_KEY=your-key")),
      h("li", {}, "Restart FinScope.")),
    h("p", { className: "note" }, "The key stays on this computer and is only sent to Anthropic. Usage is billed to your Console account."));
}

function reset() {
  running?.abort();
  conversation = null;
  sources = new Map();
  log.replaceChildren();
  if (enabled) { suggest(); input.focus(); }
}

const choices = (questions) => h("ul", { className: "suggestions" },
  questions.map((q) => h("li", {}, h("button", { type: "button", onclick: () => submit(q) }, q))));

async function suggest() {
  const tickers = viewing();
  try {
    const questions = await api("/assistant/suggestions?tickers=" + encodeURIComponent(tickers.join(",")));
    if (log.childElementCount || tickers.join() !== viewing().join()) return;
    starters.replaceChildren(h("p", {}, "Ask about any company’s figures. Answers link to the SEC filings they use."), choices(questions));
  } catch {
    starters.replaceChildren(h("p", {}, "Ask about any company’s figures."));
  }
}

async function submit(text) {
  const message = text.trim();
  if (!message || running) return;
  const request = running = new AbortController();
  input.value = "";
  starters.replaceChildren();
  log.querySelectorAll(".suggestions").forEach((s) => s.remove());
  const body = h("div", { className: "body" });
  const status = h("p", { className: "status" }, "Thinking…");
  const answer = h("div", { className: "answer" }, body, status);
  log.append(h("p", { className: "asked" }, message), answer);
  log.setAttribute("aria-busy", "true");
  send.textContent = "Stop";
  log.scrollTop = log.scrollHeight;

  let written = "";
  let finished = false;
  const draw = () => {
    const pinned = log.scrollHeight - log.scrollTop - log.clientHeight < 60;
    // Follow-up questions arrive in a tag at the end, which may still be half written.
    body.replaceChildren(...markdown(written.replace(/<next>[\s\S]*$|<(n(e(x(t)?)?)?)?$/, ""), sources));
    if (pinned) log.scrollTop = log.scrollHeight;
  };
  const fail = (reason) => { finished = true; status.className = "status failed"; status.textContent = reason; };
  const on = {
    conversation: (d) => { conversation = d.id; },
    lookup: (d) => { status.textContent = d.text + "…"; if (written) written += "\n\n"; },
    source: (d) => sources.set(d.id, d),
    text: (d) => { written += d.text; status.textContent = "Writing…"; draw(); },
    failed: (d) => fail(d.message),
    done: () => {
      finished = true;
      status.remove();
      const used = [...new Set([...body.querySelectorAll(".cite")].map((a) => Number(a.textContent)))].sort((a, b) => a - b);
      if (used.length) {
        answer.append(h("details", {}, h("summary", {}, used.length === 1 ? "1 source" : used.length + " sources"),
          h("ul", {}, used.map((id) => h("li", {}, id + ". ", h("a", { href: sources.get(id).url, target: "_blank", rel: "noopener" }, sources.get(id).label))))));
      }
      const next = written.match(/<next>([\s\S]*?)(<\/next>|$)/)?.[1].split("|").map((q) => q.trim()).filter(Boolean).slice(0, 3);
      if (next?.length) answer.append(choices(next));
      log.scrollTop = log.scrollHeight;
    },
  };
  try {
    await stream({ conversation, message, viewing: viewing().join(",") }, request.signal, (event, data) => on[event]?.(data));
    if (!finished) fail("The connection closed before the answer finished. Try again.");
  } catch (error) {
    fail(error.name === "AbortError" ? "Stopped." : error.message);
    if (error.name === "AbortError") status.className = "status";
    if (error.expired) conversation = null;
  }
  if (running === request) running = null;
  log.setAttribute("aria-busy", "false");
  send.textContent = "Ask";
}

/** Reads server-sent events from a POST, which the browser's own EventSource cannot do. */
async function stream(question, signal, onEvent) {
  let response;
  try {
    response = await fetch("/api/assistant/chat", { method: "POST", signal,
      headers: { "Content-Type": "application/json", Accept: "text/event-stream, application/problem+json" }, body: JSON.stringify(question) });
  } catch (error) {
    if (error.name === "AbortError") throw error;
    throw new Error("FinScope is not running. Start it, then try again.");
  }
  if (!response.ok) {
    const problem = await response.json().catch(() => ({}));
    throw Object.assign(new Error(problem.detail || "Something went wrong. Try again."), { expired: response.status === 404 });
  }
  const reader = response.body.pipeThrough(new TextDecoderStream()).getReader();
  let waiting = "";
  for (;;) {
    const { value, done } = await reader.read();
    if (done) return;
    const events = (waiting + value).split("\n\n");
    waiting = events.pop();
    for (const event of events) {
      const field = (name) => event.split("\n").filter((l) => l.startsWith(name + ":")).map((l) => l.slice(name.length + 1).trim()).join("\n");
      if (field("event")) onEvent(field("event"), JSON.parse(field("data")));
    }
  }
}
