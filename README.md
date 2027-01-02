# FinScope

Company financials from SEC filings, with a source for every figure. A Java and Spring Boot backend fetches filings from SEC EDGAR, stores ten years of annual figures, calculates ratios, watches companies for new filings, and serves a REST API and dashboard. An optional assistant, built on the Claude API, answers questions about the figures and links to the filings it used.

## Demo

https://github.com/user-attachments/assets/69d0f4db-b001-4ed7-9ced-0a791e181ac9

The demo runs for 2 minutes 35 seconds, with captions and a voice-over. You can also [watch it on YouTube](https://youtu.be/XhhiXlrydXQ) or [download it](https://github.com/Anjan50/finscope/raw/main/docs/demo.mp4). It uses live SEC data. No Claude API key was connected, so it shows the assistant's suggested questions but not an answer.

## What it does

- **Find a company** by name or ticker.
- **See a year at a glance:** revenue, net income, assets, liabilities and margins, with the change from the year before.
- **Trace any number** to its source: the exact value, the form, the filing date and a link to the filing on SEC.gov.
- **Follow ten years of history** in a chart and a full table, with profit margins, returns, debt ratios and growth calculated in Java.
- **Get a quick reading** of profitability, growth and liabilities from simple fixed rules, with large changes flagged.
- **Open recent filings,** described in plain words.
- **Watch companies.** FinScope checks for new filings every 15 minutes and lists them under Alerts, along with large changes.
- **Compare two to four companies** on one chart and in one table.
- **Export to CSV** for any company or comparison.
- **Ask questions in plain words.** The optional assistant looks up the same figures and links its answers to filings. **Explain** buttons ask about a company, a comparison or an alert.
- **Use the REST API** from other programs, with interactive documentation.

## Run it

You need Java 21 or newer. Nothing else: the Maven wrapper and an embedded database are included.

```powershell
.\mvnw.cmd spring-boot:run
```

Open <http://localhost:8090>. API documentation is at <http://localhost:8090/swagger-ui.html>.

### Turn on the assistant

Create an API key in the [Claude Console](https://platform.claude.com/settings/keys). Copy `.env.example` to `.env`, put the key after `ANTHROPIC_API_KEY=`, and restart FinScope. Git ignores `.env`, and the key never reaches the browser.

Each question is billed to your Console account. The assistant uses Claude Opus 5.6, which needs an account with 30-day data retention. To use a cheaper model, add `AI_MODEL=claude-sonnet-5-6` to `.env`. Your questions and the figures needed to answer them are sent to Anthropic.

### Search every listed company

SEC asks automated clients to name a contact and refuses its full company list to those that do not. Without one, search covers 98 built-in companies. To search all of them, add a contact to `.env` and restart:

```
SEC_CONTACT=you@example.com
```

It is sent to SEC in the `User-Agent` header and nowhere else.

### Run with PostgreSQL

Copy `.env.example` to `.env`, set `DB_PASSWORD`, then:

```powershell
docker compose up --build
```

## API

| Method | Path | Purpose |
|---|---|---|
| GET | `/api/companies/search?q=apple` | Search by name or ticker |
| GET | `/api/companies/AAPL` | Company profile |
| GET | `/api/companies/AAPL/financials` | Ten years of figures, each with its source |
| GET | `/api/companies/AAPL/ratios` | Ratios by year, and indicators |
| GET | `/api/companies/AAPL/changes` | Large changes in the latest year |
| GET | `/api/companies/AAPL/filings?form=10-K` | Filings with links to SEC |
| GET | `/api/companies/AAPL/export.csv` | Spreadsheet report |
| POST | `/api/companies/AAPL/refresh` | Fetch from SEC now |
| GET | `/api/compare?tickers=AAPL,MSFT` | Compare two to four companies |
| GET | `/api/compare/export.csv?tickers=AAPL,MSFT` | Comparison as a spreadsheet |
| GET, POST | `/api/watchlist` | List or add, with body `{"ticker":"AAPL"}` |
| DELETE | `/api/watchlist/AAPL` | Stop watching |
| GET | `/api/alerts?unread=true` | New filings and large changes |
| POST | `/api/alerts/read` | Mark all alerts read |
| GET | `/api/assistant` | Whether the assistant is on |
| GET | `/api/assistant/suggestions?tickers=AAPL` | Questions worth asking |
| POST | `/api/assistant/chat` | Ask a question, answered as server-sent events |
| GET | `/api/directory` | How many tickers search covers |

Errors use the standard `application/problem+json` format.

## How it works

```
Dashboard ── REST API ── CompanyService ──┬── SecClient ── SEC EDGAR
                              │           └── StatementExtractor
                              ├── PostgreSQL or H2
                              ├── AlertService ◄── FilingMonitor (every 15 minutes)
                              └── AssistantTools ◄── Assistant ── Claude API
```

The first request for a company fetches its data from SEC. Later requests read the stored copy for 24 hours.

| Problem | Approach |
|---|---|
| Companies report the same figure under different tags | [`Metric`](src/main/java/com/finscope/financials/Metric.java) lists tags in order of preference. Walmart's contract revenue, for example, leaves out membership fees, so total revenue comes first. When the two conflict, the one that equals operating income plus expenses wins. |
| Some companies never report total liabilities | It is worked out as assets minus total equity, and marked as derived. |
| Later filings restate earlier years | The most recently filed value wins. |
| Fiscal years are named differently | A year ending in January 2026 is fiscal 2026 at Nvidia and fiscal 2025 at Target. [`StatementExtractor`](src/main/java/com/finscope/financials/StatementExtractor.java) learns each company's habit from its own filings. |
| SEC allows 10 requests a second | All requests pass through one pacer. Temporary failures are retried, refusals are not. |
| Many people open a new company at once | A lock for each company means one fetch, shared by all. |
| SEC is down | Stored data is served, however old. |
| A slow SEC response could hold a database connection | Network calls happen before the transaction opens. |
| The same alert could be raised twice | Each alert has a unique key, enforced by the database. |

### The assistant

Claude gets four read-only tools: find a company, read its figures, list its filings, and read the watchlist. It decides which to call, and [`Assistant`](src/main/java/com/finscope/assistant/Assistant.java) runs them and streams the answer.

| Problem | Approach |
|---|---|
| Models misremember numbers | Claude is told to take figures only from the tools, which return the same data and ratios as the dashboard. |
| Models invent links | Claude cites a source number. The server holds the matching SEC link, and a number it never issued is dropped. |
| A chat resends its history each time | The history only grows, so prompt caching applies. |
| Someone closes the page mid-answer | The request to Claude stops, so the rest is not paid for. |
| A question could loop through lookups | Eight rounds at most. |
| A safety check wrongly declines a question | Another Claude model answers instead, through the API's fallback setting. |

## Tests

```powershell
.\mvnw.cmd test
```

Extraction tests use trimmed copies of real SEC responses. API tests run the whole application against real PostgreSQL, started automatically without Docker, and local stand-ins for SEC and Claude, so they need no key and cost nothing.

## Limits

- **One user, no login.** The watchlist is shared by everyone who can reach the server, so it accepts connections from the local machine only. Add authentication before setting `BIND_ADDRESS` to anything else.
- **US accounting rules and US dollars only.** Foreign companies that report under international rules show filings but no figures.
- **Growth across restated years can mislead.** After a spin-off, a company restates only recent years. GE's revenue appears to halve between fiscal 2021 and 2022 for this reason.
- **The assistant can be wrong.** It sees annual figures, not the text of filings, so it can say what changed but not why management says it changed.
- **Chats are held in memory** and end when FinScope restarts.
- **Locks are held in memory.** Running several copies of the server would need a shared lock.
- **Indicators are simple fixed rules**, not credit ratings or investment advice.

Figures come from SEC EDGAR. FinScope is not affiliated with SEC. The Public Sans typeface is included under the SIL Open Font License.

## License

[MIT](LICENSE)
