# AgentCart AI task checklist

Status **Phase 4 assistant workspace implemented**. Live Groq verification requires a configured key. Final verification and GitHub publication await approval. See [PLAN.md](PLAN.md) for the design.

## Approval gate

- [x] Inspect Java, Maven, Node.js, npm, Git, MySQL and Docker in the selected Codex Cloud workspace.
- [x] Draft the architecture, API, database model, agent workflow, testing strategy and implementation sequence.
- [x] Obtain user approval for Phase 1 and Phase 2.
- [x] Obtain approval for Phase 3 Groq integration.
- [x] Obtain approval for the full assistant frontend.
- [ ] Obtain approval for final verification and GitHub publication.

## Phase 1 · Environment and skeleton

- [x] Verify Java 17 JDK and Maven Wrapper inside the chosen build environment.
- [x] Pin compatible Spring Boot, springdoc, Node/Vite and MySQL versions. Generate the npm lockfile and verify a clean install.
- [x] Initialize a Git repository and scaffold the Spring Boot backend and React/Vite/Tailwind frontend.
- [x] Configure MySQL in Docker Compose, a same-origin frontend proxy and environment-based settings. Add placeholder variable names to `.env.example` and ignore local secrets.
- [x] Verify that Spring Boot connects to MySQL, Swagger UI opens and the Vite build completes.

## Phase 2 · Catalog

- [x] Create the Flyway schema and seed products with representative prices, inventory and specifications.
- [x] Implement product lookup, paginated search, recommendations and comparison.
- [x] Add catalog and recommendation tests for filtering, availability, ordering and unknown IDs.
- [x] Verify OpenAPI generation and confirm the catalog API returns seeded product data and comparable specification fields.

## Cart and simulated checkout delivered in Phase 2

- [x] Bootstrap anonymous sessions, enforce session ownership and protect writes with CSRF.
- [x] Implement absolute cart quantities, removals, budget settings and validation.
- [x] Persist expiring checkout proposals and expose a frozen review snapshot.
- [x] Implement explicit approval and rejection endpoints and simulated receipts.
- [x] Revalidate price, stock, budget and cart revision in the order transaction. Verify duplicate approval, stale proposals, rejection, expiry and competing checkouts against MySQL.
- [x] Demonstrate that a proposal alone leaves stock and orders untouched and a successful approval creates exactly one receipt.

## Phase 3 · Groq agent

- [x] Configure a documented native tool-calling model, server-side key lookup, bounded timeouts and retries, and sanitized provider errors.
- [x] Publish and validate eleven tool schemas. Execute the existing Java services through the allowlist.
- [x] Correlate native tool calls and structured results, enforce round and batch limits, and preserve completed effects on partial failure.
- [x] Add session-scoped chat, history and reset endpoints and bound preference retention.
- [x] Require matching one-use write confirmations and preserve separate storefront approval.
- [x] Expose grounded assistant text, referenced product data, cart state, review path and execution summaries.
- [x] Execute 19 new deterministic tests. All 27 tests passed in Maven `clean verify`, with zero failures, errors or skips. The count includes all eight existing tests, six Groq transport tests, eleven tool and orchestration tests, and two new MockMvc/MySQL tests.
- [x] Verify the Vite production build and both Chromium journeys. The handoff opened the exact saved proposal for its owner, rejected a second session, and used the original approval button.
- [x] Verify the unconfigured backend returns HTTP 503 with `UNCONFIGURED` while commerce remains usable.
- [ ] Run the separate `GroqLiveIT` test with a valid key. The Cloud environment had no key, so no live call was made.

## Phase 4 · Assistant workspace

- [x] Integrate chat, history, reset and provider availability.
- [x] Render backend product cards, comparison specs and per-reply tool activity.
- [x] Show exact proposed cart or checkout-preparation actions and require one confirmation per grant.
- [x] Synchronize cart and budget, and open the exact checkout proposal in the existing review screen.
- [x] Keep manual commerce available when the key is missing. Restrict scripted assistant fixtures to browser tests.

- [x] Rerun 27 backend tests against MySQL, pass five frontend unit tests and three Chromium scenarios, and build the production bundle.
- [x] Capture the desktop, mobile and labeled assistant-test screenshots and link them in [README.md](README.md#phase-4-verification-and-screenshots).

## Final verification and handoff

- [x] Run the 27 backend tests with MySQL, five frontend tests and three Chromium scenarios from a clean source copy. Install from the npm lockfile and build the production frontend.
- [x] Verify both Flyway migrations and 30 seeded products in a fresh MySQL schema.
- [x] Document Windows setup, Git bundle transfer, and the commands for publishing to an empty GitHub repository.
- [ ] Run the documented setup on Windows.
- [ ] Run the separate live Groq test with a valid key.
- [ ] Publish to GitHub after approval.
