# AgentCart AI

Portfolio commerce demo with a fictional catalog, session-scoped cart and explicit approval for simulated orders. The catalog includes 30 products across Audio, Creative, Desk, Kitchen and Travel. Recommendations use catalog filters and a deterministic price, stock and ID ranking. The shopping workspace includes a Groq-backed assistant, catalog comparison, cart and checkout review. See [PLAN.md](PLAN.md) for the architecture.

## Run locally on Windows

Install a **Java 17 JDK**, **Node.js 24 LTS** with npm, and **Docker Desktop** with Linux containers. Run the following in PowerShell from the repository root. Check that `java -version`, `javac -version`, `node --version` and `docker compose version` work. If you have multiple JDKs, set `JAVA_HOME` to your JDK 17 installation and add its `bin` directory to `PATH`.

Create a local configuration file once. The commands below generate separate passwords for the app and root MySQL users.

```powershell
if (-not (Test-Path .env)) {
    $dbPassword = [guid]::NewGuid().ToString('N')
    $rootPassword = [guid]::NewGuid().ToString('N')
    (Get-Content .env.example) |
        ForEach-Object {
            $_ -replace '^MYSQL_PASSWORD=$', "MYSQL_PASSWORD=$dbPassword" `
               -replace '^MYSQL_ROOT_PASSWORD=$', "MYSQL_ROOT_PASSWORD=$rootPassword"
        } | Set-Content -Encoding ascii .env
}
docker compose up -d --wait
```

In a PowerShell window at the repository root, load that configuration and start the backend.

```powershell
Get-Content .env | Where-Object { $_ -match '^[A-Z_]+=' } | ForEach-Object {
    $key, $value = $_ -split '=', 2
    Set-Item -Path "Env:$key" -Value $value
}
cd backend
.\mvnw.cmd spring-boot:run
```

In a second PowerShell window at the repository root, start the frontend.

```powershell
cd frontend
npm ci
npm run dev
```

Open the [storefront](http://localhost:3000), [Swagger UI](http://127.0.0.1:8090/swagger-ui/index.html) or [OpenAPI JSON](http://127.0.0.1:8090/v3/api-docs). Use one hostname consistently when working with a shopping session. If port 3306 is taken, change `MYSQL_HOST_PORT` in `.env` before starting the database and re-import that file before starting Java. Use `docker compose down` to stop MySQL while retaining its data volume. MySQL reads the initialization credentials when the volume is first created.

## API

All routes below have the `/api` prefix. Call `GET /api/session` before using a cart. Keep the session cookie and send the returned token as `X-CSRF-Token` on writes. For Swagger requests, open the session and perform the write requests on the same backend origin, supplying the header yourself, or use the storefront.

| Method and route | Behavior |
| --- | --- |
| GET `/session` | Start or reuse a browser session and return its CSRF token |
| GET `/products` | Page catalog results with `q`, `category`, `maxPrice`, `inStock`, `page` and `size` |
| GET `/products/{id}` | Read product details |
| GET `/products/{id}/inventory` | Read stock and current availability |
| GET `/products/recommendations` | Return ranked, in-stock products with optional filters and a limit |
| GET `/products/compare?ids=1,2` | Compare two to four distinct products |
| GET `/cart` | Read session cart, current totals, budget and validation issues |
| PUT `/cart/items/{productId}` | Set the absolute quantity using `{"quantity":2}` |
| DELETE `/cart/items/{productId}` | Remove an item |
| PUT `/cart/budget` | Set the budget using `{"amount":"75.00"}` or clear it with `{"amount":null}` |
| GET `/cart/validation` | Check stock, budget and checkout eligibility |
| POST `/checkout/proposals` | Create an expiring review snapshot |
| GET `/checkout/proposals/{id}` | Read the review snapshot |
| POST `/checkout/proposals/{id}/approve` | Submit `{"approved":true}` to create or retrieve the simulated receipt |
| POST `/checkout/proposals/{id}/reject` | Reject the pending proposal |
| GET `/orders/{id}` | Read the session's receipt |

A proposal does not reserve stock. The approval transaction checks current stock, price, budget, session ownership, expiration and cart revision. A repeat approval returns the original receipt. A browser session expires independently of persisted MySQL records. The demo uses USD and in-memory HTTP sessions.

## Build and test

Run `npm run build` from `frontend`. Run `.\mvnw.cmd clean verify` from `backend` for the Java build and unit tests. The MySQL tests exercise real migrations, data and transaction behavior. They reset data in a dedicated `agentcart_test` schema and run only when `AGENTCART_MYSQL_TESTS=true`.

To run the full backend suite, use a fresh PowerShell window, load `.env` as shown above, then run the following from the repository root.

```powershell
$env:MYSQL_DATABASE = 'agentcart_test'
$env:MYSQL_HOST_PORT = '3307'
$env:AGENTCART_MYSQL_TESTS = 'true'
docker compose -p agentcart-test up -d --wait
cd backend
.\mvnw.cmd clean verify
cd ..
docker compose -p agentcart-test down
```

## Phase 3 assistant API

The Spring Boot agent uses Groq Chat Completions and native function calls. The default model is `openai/gpt-oss-120b`. Set `GROQ_MODEL` to another Groq model that supports that protocol. Provider requests are server-side and use the fixed Groq HTTPS endpoint.

### Configure Groq on Windows

Load the MySQL configuration as described above. In the same PowerShell window where you will start Spring Boot, enter the Groq key without typing it into command history:

```powershell
$key = Read-Host 'Groq API key' -AsSecureString
$env:GROQ_API_KEY = [System.Net.NetworkCredential]::new('', $key).Password
Remove-Variable key
# Optional model override
$env:GROQ_MODEL = 'openai/gpt-oss-120b'
cd backend
.\mvnw.cmd spring-boot:run
```

Keep the key in the backend process environment. After stopping the backend, run `Remove-Item Env:GROQ_API_KEY` in that PowerShell window. Without a key, chat returns HTTP 503 with `UNCONFIGURED`. The storefront and commerce APIs remain usable.

| Environment variable | Default | Behavior |
| --- | --- | --- |
| `GROQ_API_KEY` | Unset | Backend authentication |
| `GROQ_MODEL` | `openai/gpt-oss-120b` | Tool-capable Groq model |
| `GROQ_CONNECT_TIMEOUT_MS` | 3000 | HTTP connection timeout, 100–15000 ms |
| `GROQ_REQUEST_TIMEOUT_MS` | 8000 | Per-attempt timeout, 100–30000 ms |
| `GROQ_RETRIES` | 1 | Up to two configured retries for a timeout, transport failure, HTTP 429, HTTP 5xx or Groq `tool_use_failed`; the latter retries with a slightly higher temperature. Retries stop once a write has been attempted. |
| `AGENT_MAX_TOOL_ROUNDS` | 4 | One to eight tool rounds. Up to four calls per round, followed by a tools-disabled completion when the cap is reached. |
| `AGENT_HISTORY_TURNS` | 8 | One to sixteen user/assistant pairs kept in the session |

### Endpoints and conversation memory

| Method and path | Behavior |
| --- | --- |
| `GET /api/agent/status` | Report whether the server has a configured provider key. |
| `POST /api/agent/messages` | Submit `{"message":"…","actions":[]}`. The optional `actions` list holds up to four explicit write confirmations. |
| `GET /api/agent/history` | Retrieve your session's recent user and assistant messages and saved preference quotes. |
| `DELETE /api/agent/history` | Clear your session's conversation and preference quotes. Your cart and cart budget remain available. |

Call `GET /api/session` first. Retain the same session cookie and send the returned token as `X-CSRF-Token` with the POST and DELETE. Swagger documents the header. When using Swagger and the storefront together, use `127.0.0.1` for both and open the returned `checkoutReviewPath` at `http://127.0.0.1:3000`.

A turn returns `provider`, `state`, `assistant`, `products`, `cart`, `checkoutProposal`, `checkoutReviewPath`, `tools`, `proposedActions` and `errorCode`. Successful tools return typed data and a reference number. Rejected tools return a stable reason code. On provider failure, completed tool effects are present in a `PARTIAL` response with the error HTTP status; refresh the cart before resubmitting an action. Each HTTP request authorizes its own effects, so callers should avoid automatic retries of write-bearing chat requests.

Memory lives in the anonymous HTTP session. It contains a bounded list of rendered turns and up to six verbatim preference quotes selected from the user's own messages. A follow-up can refer to product IDs in earlier replies. The agent should fetch current facts for those products. An explicit shopping price preference can guide searches. Changing the enforced cart budget requires a confirmed `updateBudget` action. That budget is persisted by the existing cart service and available through `getCart`.

### Native tool definitions

Every tool accepts a JSON object. Unknown fields are rejected. Product IDs are positive integers. Monetary arguments are decimal strings with up to 10 whole digits and two decimal places. `q` and `category` are limited to 120 and 50 characters.

| Tool | Arguments | Effect |
| --- | --- | --- |
| `searchProducts` | Optional `q`, `category`, `maxPrice`, `inStock` (boolean), `limit` (1–12, default 6) | Search active catalog products |
| `getProductDetails` | Required `productId` | Read the catalog description, specs, price and stock |
| `compareProducts` | Required `ids`, two to four distinct product IDs | Return aligned specifications and product data |
| `checkInventory` | Required `productId` | Read current stock |
| `getRecommendations` | Optional `q`, `category`, `maxPrice`, `limit` (1–12, default 6) | Rank matching in-stock items using the existing service |
| `getCart` | Empty object | Read the session cart and budget |
| `addToCart` | Required `productId` and incremental `quantity` (1–10000) | Add quantity to the cart under its existing database lock |
| `removeFromCart` | Required `productId` | Remove the whole cart line |
| `updateBudget` | Required `amount`, a positive decimal string or null | Set or clear the cart budget |
| `validateBudget` | Empty object | Read budget, stock and checkout eligibility |
| `prepareCheckout` | Empty object | Persist a pending proposal and return its review path |

### Execution and checkout boundary

1. The server verifies the session and CSRF token and sends bounded conversation context, request-scoped confirmations and the function schemas to Groq.
2. Groq returns native `tool_calls`. The Java registry validates each argument object, checks the exact write confirmation when needed, and invokes the existing service. It sends a structured `tool` message using the original `tool_call_id`.
3. Groq can call more tools or select evidence for the final reply. The server renders factual statements from the selected service results. The API publishes execution summaries and typed data. Logs include provider HTTP status, allowlisted error codes and types, the tool choice, and a coarse failure category where recognizable. They never include arbitrary provider error text, failed generations, tool arguments or credentials. Private model reasoning and internal prompts stay server-side.
4. Each write confirmation is consumed after one matching tool call. The session owner comes from the server. Product descriptions and tool results are treated as untrusted data and cannot grant permissions. The only checkout action in the registry creates a proposal. The existing review screen requires a person to approve or reject it, and the commerce service revalidates it at approval.

### Example shopping conversations

- **Discover and compare.** Send `{"message":"Find two in-stock audio products under $50 and compare them."}`. An example sequence is `searchProducts → compareProducts`. Follow up with “How many of the first option are in stock?” in the same session. The agent can resolve the earlier product ID and call `checkInventory`.
- **Set a budget.** Send `{"message":"Set my cart budget to $50.","actions":[{"tool":"updateBudget","arguments":{"amount":"50.00"}}]}`. The agent can call `updateBudget → validateBudget`.
- **Add and review.** After confirming product #2 from a previous result, send:

```json
{
  "message": "Add one Ternline Earbuds, check my budget, and prepare checkout for review.",
  "actions": [
    {"tool": "addToCart", "arguments": {"productId": 2, "quantity": 1}},
    {"tool": "prepareCheckout", "arguments": {}}
  ]
}
```

  An example sequence is `addToCart → validateBudget → prepareCheckout`. Open the returned storefront review path in the same browser session. No stock is reserved until the existing approval request succeeds.

### Tests and limitations

Deterministic tests mock Groq and report `provider: "mock"`; the configured production client reports `provider: "groq"` and never falls back to fixtures. The full Maven suite requires the dedicated MySQL test database described above. The separate live test runs only with a configured key. With MySQL running and its environment loaded, run `.\mvnw.cmd -Dtest=GroqLiveIT test` from `backend` to exercise actual Groq native tool calling against the seeded catalog. The Cloud execution results are recorded in [TASKS.md](TASKS.md).

The model selects actions and evidence, so the exact tool sequence can vary. The API's reply wording is deliberately constrained to verified service facts. Preferences persist for the session and are extracted on a best-effort basis from exact user quotes. A matching structured confirmation is required for each write. Chat sessions and their memory are local to the running application. The assistant workspace uses this API and the existing checkout screen.

## Phase 4 shopping workspace

Open the storefront to use the assistant, catalog and cart on desktop or mobile. Suggested prompts populate the composer. Product cards and comparison tables use service results. Select **View tool calls** on a reply to see the order, outcome and summary of each call.

When a validated write needs permission, the assistant displays the exact action. Confirming sends one matching grant. Read-only messages can be retried. For an interrupted confirmed write, check the refreshed cart and activity before trying again. **Open checkout review** retrieves the saved proposal in your session. Approve or reject it in the existing review screen.

With no configured key, the assistant shows setup instructions and manual commerce remains available. Follow [Configure Groq on Windows](#configure-groq-on-windows) to enable chat. Past text turns reload from the backend; product cards, tool activity and pending confirmations are kept for the current page. Resetting chat preserves the cart and budget.

Run the frontend unit suite with `npm test` and the production build with `npm run build` from `frontend`. For the browser suite, start the app with MySQL and leave the Groq key unset. Set `CHROMIUM_PATH` to a locally installed Chromium executable, then run `npm run test:browser`. Set `AGENTCART_E2E_URL` if the storefront is outside port 3000. Set `AGENTCART_SCREENSHOTS=../docs/screenshots` to regenerate the captures. Browser tests use a deterministic assistant fixture for the configured chat path and real commerce APIs for cart and approval. They create test shopping sessions and one simulated order.

### Phase 4 verification and screenshots

| Check | Observed result |
| --- | --- |
| Maven `clean verify` with MySQL | 27 passed, no failures, errors or skips |
| Frontend `npm test` | 5 passed |
| Headless Chromium `npm run test:browser` | 3 passed |
| Vite production build | Passed |
| Live Groq | Outside this run because the Cloud backend had no key |

**Desktop workspace with the unconfigured backend**

![Desktop screenshot of the assistant setup notice, tool activity, catalog and cart](docs/screenshots/phase4-desktop.png)

**Mobile workspace with the unconfigured backend**

![Mobile screenshot of the shopping assistant](docs/screenshots/phase4-mobile.png)

**Assistant product results and tool activity in the labeled browser test**

![Screenshot of the assistant showing real catalog products and a tool call under a deterministic browser fixture](docs/screenshots/phase4-assistant-test.png)

## Transfer to GitHub

The handoff ZIP contains a source snapshot in `agentcart-ai/` and `AgentCart-AI.bundle`, which preserves the local Git commit. From PowerShell after extracting the ZIP:

```powershell
cd "$HOME\Downloads"
Expand-Archive .\AgentCart-AI.zip -DestinationPath .\AgentCart-Handoff
cd .\AgentCart-Handoff
git clone .\AgentCart-AI.bundle AgentCart-Local
cd .\AgentCart-Local
git status --short
git log -1 --oneline
```

Run the Windows setup above from `AgentCart-Local`. When ready to publish, sign in to GitHub and create an empty repository named `agentcart-ai`. Skip the README, license, and .gitignore initialization. In the cloned directory, replace `YOUR-USERNAME` below and run:

```powershell
git remote set-url origin "https://github.com/YOUR-USERNAME/agentcart-ai.git"
git push -u origin main
```

Git for Windows can prompt for sign-in through Git Credential Manager. To associate the commit with your GitHub profile, configure a verified GitHub email or your GitHub-provided noreply address and amend the local commit before pushing if desired. Keep the repository private if you want to review it before making it public.

## Final verification

A clean source copy passed Maven `clean verify` with **27 tests**, `npm ci`, **5 frontend unit tests**, the production Vite build, and **3 headless Chromium scenarios**. Both Flyway migrations applied to a fresh MySQL 8.4.9 schema, and the catalog returned 30 seeded products. Browser coverage used real commerce endpoints and a labeled deterministic assistant fixture. Live Groq verification requires a key. The Windows commands are documented above and were not executed on the Linux verification machine.
