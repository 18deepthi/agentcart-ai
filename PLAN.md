# AgentCart AI implementation plan

Status **Phase 4 assistant workspace implemented**. The commerce stack, Groq integration and assistant UI are in place. Live Groq verification depends on a configured key. Final local verification is complete. GitHub publication awaits approval.

## Implemented and verified

- The repository is `/workspace/agentcart-ai`. A full Azul Zulu JDK 17.0.17 is configured locally. Maven Wrapper 3.3.4 runs Maven 3.9.12. The backend compiles with `--release 17` and produces Java class-file version 61.
- The backend uses Spring Boot 3.5.9, Spring Data JPA, Flyway 11.20.3, MySQL 8.4.9 and springdoc 2.8.15. The storefront uses React 19.2.3, Vite 7.3.1 and Tailwind CSS 4.1.18. The lockfile installed and built with Node 24.22.3 and npm 11.19.1.
- The MySQL Compose service is healthy. Flyway applied V1 and V2. SQL verified six business tables and the Flyway history table, plus 30 products across five categories with six products in each.
- Maven `clean verify` passed with eight tests, zero failures, zero errors and zero skips. The run included two JUnit/Mockito tests and six MockMvc tests against a dedicated MySQL database. The suite exercised migration, seed data, catalog filters, inventory, budget and CSRF validation, ownership isolation, expired/stale proposals, price changes, idempotent approval and concurrent stock contention.
- A headless Chromium smoke test completed catalog filtering, recommendation, comparison, budget rejection, proposal rejection, explicit approval and receipt retrieval. SQL confirmed an approved proposal, one simulated order and its order item, with the purchased product stock reduced from 17 to 16.
- Checkout reviews expire after 10 minutes. The application uses in-memory anonymous sessions and one currency (USD). MySQL persists the catalog, cart, proposal and order records. Windows run instructions are in [README.md](README.md). Validation was executed in Linux.

Phase 3 verification used a dedicated MySQL database and mocked Groq responses. Maven `clean verify` passed 27 tests with no failures, errors or skips, including all eight existing tests. The Vite production build passed. The configured Cloud process had no Groq key, so the separate live test was outside this run.

Phase 4 verification reran all 27 backend tests, ran five frontend tests and passed three headless Chromium scenarios. Chromium verified the real unconfigured state and session isolation, the mobile viewport, and a labeled deterministic assistant journey through actual cart and checkout HTTP endpoints. The production frontend build passed. The [README screenshots](README.md#phase-4-verification-and-screenshots) show these app states. No live model calls were made.

The earlier environment readings below are retained as the initial baseline.

## Environment inspection

| Component | Command | Observed result |
| --- | --- | --- |
| Java | `java -version` | OpenJDK 21.0.13 |
| Java compiler | `javac -version` | Command unavailable on PATH |
| Maven | `mvn -v` | Command unavailable on PATH |
| Node.js | `node --version` | 24.22.3 |
| npm | `npm --version` | 11.19.1 |
| Git | `git --version` | 2.56.1 |
| MySQL | `mysql --version`, `mysqld --version` | Both commands unavailable on PATH. Docker reported no running containers. |
| Docker | `docker --version`, `docker version` server probe | Client and server 29.9.2. The daemon responded. |
| Docker Compose | `docker compose version` | 2.40.3 |

These results describe the Cloud shell at `/workspace`. The user's physical computer was outside the inspection scope. The implemented versions and verification are listed above.

## Architecture

Use a single Spring Boot modular monolith and one MySQL database. Organize Java packages by feature. React, Vite and Tailwind CSS provide catalog browsing, comparison, the cart and checkout review. The assistant panel uses that API for conversations, structured product results and tool activity. REST controllers and agent tool handlers use the same application services. Spring Data JPA owns persistence, a versioned Flyway migration owns the schema, and springdoc exposes OpenAPI and Swagger UI.

```text
React UI ── REST ── Spring Boot controllers
                         │
                         ├── Agent orchestrator ── Groq API
                         │        │
                         │        └── Allowlisted Java tool handlers
                         │                    │
                         └──────── Application services
                                             │
                                        JPA → MySQL
```

For the portfolio demo, use an anonymous server-side session to scope cart, chat context, checkout proposals and receipts. Use a same-origin frontend proxy, a protected session cookie and CSRF protection for state-changing requests. Store seed products and inventory with a single configured currency. Treat the budget as an optional cart limit and enforce it at checkout. Checkout is simulated and requires explicit human approval from the review screen. Read `GROQ_API_KEY` and the selected model ID from server-side configuration.

## Folder structure

```text
agentcart-ai/
├── PLAN.md
├── TASKS.md
├── README.md
├── .gitignore
├── .env.example
├── compose.yaml
├── backend/
│   ├── Dockerfile
│   ├── pom.xml
│   ├── mvnw, mvnw.cmd, .mvn/
│   └── src/
│       ├── main/java/com/agentcart/
│       │   ├── catalog/
│       │   ├── cart/
│       │   ├── checkout/
│       │   ├── agent/        # Groq client, orchestrator and tool handlers
│       │   └── config/
│       ├── main/resources/
│       │   ├── application.yml
│       │   └── db/migration/
│       └── test/java/com/agentcart/
└── frontend/
    ├── Dockerfile
    ├── package.json
    ├── package-lock.json
    └── src/
        ├── api/
        └── features/{catalog,compare,cart,agent,checkout}/
```

The tree describes the target repository. The Java application, MySQL Compose service and React storefront are present. The `agent/` package now contains the Groq transport, tool registry, orchestrator and conversation API. Application Dockerfiles remain planned. The React frontend includes `src/assistant.jsx`, shared comparison and formatting modules, and a headless browser suite.

## Database schema

Use BIGINT surrogate keys, UTC timestamps, positive integral quantities, foreign keys, and DECIMAL(12,2) for money mapped to Java BigDecimal. Serialize monetary amounts as decimal strings with an explicit currency in API responses.

| Table | Main fields and constraints |
| --- | --- |
| `products` | `id` PK, `sku` unique, `name`, `description`, `category` indexed, `specs` JSON, `unit_price` non-negative, `stock_quantity` non-negative, `active` |
| `carts` | `id` PK, opaque `owner_token` unique, nullable positive `budget_amount`, `revision`, `updated_at` |
| `cart_items` | `cart_id` FK, `product_id` FK, `quantity` positive, composite PK on cart and product |
| `checkout_proposals` | `id` PK, `cart_id` FK/index, `cart_revision`, nullable `budget_amount`, immutable `items_snapshot` JSON, `total`, `currency`, `status` (PENDING, REJECTED, APPROVED), `created_at`, `expires_at` |
| `orders` | `id` PK, `proposal_id` FK/unique, `cart_id` FK/index, `total`, `currency`, `created_at` |
| `order_items` | `order_id` FK, `product_id` FK, `sku_snapshot`, `name_snapshot`, `unit_price`, `quantity`, composite PK on order and product |

Each cart line or budget edit takes the cart lock and increments the revision when it changes state. Stock remains available until checkout is approved. A proposal freezes product IDs, titles, quantities and prices for review. On approval, lock the cart and proposal, then relevant products in ID order. In one transaction, validate ownership, pending status, expiry, revision, prices, active products, budget and stock. Create the simulated order and its lines, decrement stock, clear the cart lines, advance the cart revision and mark the proposal approved. If validation fails, leave inventory and orders untouched and surface the reason. Reapproval of an approved proposal returns its original receipt. The unique order-to-proposal constraint provides a database-level duplicate guard.

## REST API

All paths below use the `/api` prefix. Cart and checkout routes derive ownership from the session.

| Method and path | Purpose |
| --- | --- |
| GET `/session` | Bootstrap the demo session and retrieve the CSRF token |
| GET `/products` | Search and filter by query, category and maximum price with pagination |
| GET `/products/{id}` | Retrieve catalog details, specifications and availability |
| GET `/products/{id}/inventory` | Retrieve available stock and availability |
| GET `/products/recommendations` | Rank active, available products by query and optional category and price constraints |
| GET `/products/compare?ids=…` | Compare two to four catalog products with aligned specification fields |
| GET `/cart` | Retrieve item quantities, current prices, budget, total and revision |
| PUT `/cart/items/{productId}` | Set an absolute positive quantity |
| DELETE `/cart/items/{productId}` | Remove a line |
| PUT `/cart/budget` | Set or clear the optional budget |
| GET `/cart/validation` | Report empty cart, availability, stock shortages and budget status |
| POST `/checkout/proposals` | Validate and create an expiring proposal without reserving inventory |
| GET `/checkout/proposals/{id}` | Retrieve the frozen review snapshot and status |
| POST `/checkout/proposals/{id}/approve` | Require `{"approved":true}` to create or retrieve the simulated order after explicit human confirmation |
| POST `/checkout/proposals/{id}/reject` | Reject a pending proposal |
| GET `/orders/{id}` | Retrieve the session's simulated receipt |
| GET `/agent/status` | Report whether provider credentials are configured |
| POST `/agent/messages` | Accept a shopping message and optional confirmed actions. Return grounded text, typed commerce data and tool summaries |
| GET `/agent/history` | Retrieve the session's conversation history and saved preferences |
| DELETE `/agent/history` | Reset the session's assistant memory |

Use standard problem details with stable domain codes for invalid input (400), unavailable or unowned resources (404), and stock, price, budget, revision or proposal-state conflicts (409). Use 201 for proposal creation and 200 for approval receipts, including repeat approvals. Document schemas, errors and the approval requirement in OpenAPI. Publish Swagger UI locally.

## Phase 3 Groq tool-calling workflow

1. `AgentController` verifies session ownership and CSRF and serializes conversation operations within a session. `Conversation` stores bounded public turns and up to six verbatim preference quotes. The current cart budget remains under the cart service.
2. `AgentService` submits context and the eleven function schemas registered by `AgentTools` to Groq's chat completions endpoint. The configured model defaults to `llama-3.3-70b-versatile`. `GroqClient` parses native calls and applies bounded transport retries for transient failures before a write is attempted.
3. `AgentTools` rejects unknown tools, arguments that violate schemas and write calls without an exact one-use confirmation in the current request. It delegates to the existing catalog, cart and checkout services. Each structured result is sent back to Groq with the matching `tool_call_id`. A read-only turn can surface validated proposed writes for the UI. Clicking confirmation sends one exact grant in a new request.
4. `TurnResults` renders the model's evidence selection using Java service results, and surfaces confirmed effects and tool errors. The response includes product data, a cart snapshot, a pending proposal and the review path when available. An upstream failure after a tool call returns the completed effects with a partial status.
5. The proposal link opens the existing checkout screen. The user's click invokes the original approval endpoint, which rechecks current stock, price, budget, revision and ownership. The agent registry only exposes preparation.

The implemented tool schemas and request examples are in [README.md](README.md). All tool and product data remains untrusted. Structured write confirmations and the allowlist enforce authority independently of model behavior.

## Testing strategy

- **JUnit 5 and Mockito** cover recommendation filtering and deterministic ordering, cart totals and budget boundaries, stock validation, malformed tool arguments, unknown tools, tool-call correlation, loop limits and provider failures.
- **MockMvc** covers request validation, response bodies and status codes, session isolation, CSRF on state changes, checkout approval and the absence of checkout approval from the agent tool contract.
- **MySQL integration tests** run migrations against MySQL and exercise transactional rollback, exact-once approval receipts, stock and price changes, expiry and simultaneous approvals of competing carts. Use a Docker-backed MySQL test profile for this suite.
- **Agent protocol tests** use recorded or stubbed provider responses and assert that a structured tool call executes Java service logic and produces a correlated tool response. Run a separately identified live Groq smoke test when a key and supported model are available. Verify a tool execution through its structured result and, for a mutation, the persisted cart change.
- **Frontend and end-to-end verification** run the Vite production build and walk through discovery, recommendation, comparison, cart edits, validation and review. Exercise rejection and approval, refresh the receipt, and confirm that manual shopping still works during a provider error.

## Implementation phases

1. **Environment and skeleton.** Completed the Java 17, Maven Wrapper, React, MySQL and OpenAPI setup.
2. **Catalog and commerce.** Delivered catalog search, filtering, inventory, recommendations, comparison, session cart, explicit checkout approval and order receipts.
3. **Agent backend.** Implemented the Groq transport, tool registry and loop, conversation API and existing checkout handoff. Deterministic tests cover the protocol and guardrails. Live validation awaits a configured key.
4. **Assistant frontend.** Delivered the responsive shopping workspace, per-reply tool activity, confirmation controls and checkout handoff. Browser fixtures cover the configured assistant path independently of live Groq.
5. **Portfolio handoff.** Verified the clean source snapshot and prepared the Git transfer instructions. Windows execution and live Groq remain pending. Publish after approval.

See [TASKS.md](TASKS.md) for phase exit checks.
