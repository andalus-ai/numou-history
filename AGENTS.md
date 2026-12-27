# Repository implementation guidance

## Repository map

- The authoritative module inventory, concept ownership matrix, current Maven dependency boundaries, and proposed (not-yet-created) capabilities are in [Module catalog and ownership](docs/architecture/MODULE-CATALOG.md).
- Consult that catalog before adding, moving, splitting, or duplicating a module or domain concept. Update it in the same change when ownership or dependencies change.
- This file is the implementation policy index. The root README is the public overview; architecture contracts and runbooks contain detailed designs and operations.

## Architecture

- Keep PostgreSQL authoritative; Neo4j and other timeline/search graphs are disposable projections.
- Preserve module ownership: `chronology` owns date/calendar semantics; `events` and `entities` own canonical records; `source` owns source catalog, claims, evidence, assessments, and provenance.
- Reuse existing domain types and capabilities. Do not duplicate calendar, tenant, identity, document-storage, geospatial, or workflow implementations.
- Reuse `numou-geo-domain` for geospatial primitives. Do not create a History-local GeoPoint or copy Geo domain code into this repository.
- Keep domain modules framework-neutral. Put runtime adapters and orchestration in application/adapter modules.

## Historical knowledge versus operational records

- Distinguish historical events from operational audit records, domain integration events, and workflow execution records; see [Historical knowledge and operational audit boundary](docs/architecture/HISTORICAL-KNOWLEDGE-AUDIT-BOUNDARY.md).
- `events` owns historical event and period semantics only. It is not an operational activity log, command journal, or generic event store.
- Shared Numou audit/security capabilities and owning services retain operational audit records, access logs, audit authorization, retention, and legal-hold policy.
- Producing domains own business state and versioned integration-event semantics; shared event/outbox infrastructure owns transport. Producers must not depend on History.
- Gamelan / workflow capabilities own workflow definitions, execution state, retries, timers, and task journals. Do not duplicate them in History.
- History may ingest selected operational/domain material only through an explicit authorized use case and adapter with source attribution, exact provenance, separate temporal dimensions, tenant-scoped idempotency, schema validation, data minimization, correction/retraction handling, and bounded replay.
- Never add broker, audit-platform, or workflow-engine dependencies to chronology, events, entities, source-domain, or graph domain contracts.
- Do not copy raw audit payloads or secrets into historical records. Reference protected source records and resolve them through the owner's authorization boundary where possible.

## Historical integrity

- Preserve valid time, record time, and publication time as distinct dimensions. Claim as-of reads use record time only; enforce monotonic revision record timestamps so the selected revision is deterministic.
- Never infer exact dates or confidence windows from approximate or partial historical expressions.
- Bind evidence and structured assertions to exact immutable revisions.
- Treat revisions, evidence, editorial decisions, structured assertions, claim relationships, contradiction resolutions, and projection event content as append-only.
- Capture graph projection events from authoritative source writes in the same PostgreSQL transaction; never publish directly from application memory.
- Keep source-owned outbox capture independent of graph adapter dependencies. Graph workers may consume the source outbox but must not make Neo4j authoritative.
- Claim graph projection events are tenant-scoped; delivery workers use a dedicated database principal and explicit worker RLS context, with lease-token fencing and audited replay.
- Rebuild jobs must select the matching outbox stream (`RELATIONSHIPS` or `CLAIMS`); never replay a claim stream using relationship cursors or share a rebuild run ID across streams.
- Claim relationships reference exact immutable revisions; never duplicate lifecycle supersession with a second relationship type.
- Contradiction resolution preserves both claims and records an attributed editorial disposition; never infer truth or erase competing evidence.
- Enforce tenant isolation in PostgreSQL with forced RLS and tenant-scoped foreign keys.
- Fence concurrent writes using expected revisions and database row locks.

## Historical claim queries

- Resolve tenant identity only from trusted host context; never accept tenant IDs from query payloads.
- Authorize claim discovery and every returned claim before exposing results.
- Use bounded keyset pagination with a stable (recorded_at, claim_id) cursor; do not use unbounded offsets.
- Keep record-time filters separate from historical valid-time filters. A valid-time point query must be day-precision and calendar-explicit; never expand partial dates into invented intervals.
- Query PostgreSQL as the authoritative source. Neo4j search is optional acceleration only and must expose projection freshness/watermarks before results can be treated as complete.
- Bind predicate filters to the exact immutable claim revision selected by the record-time query.

## Evidence provenance query

- Resolve every claim evidence link to the exact immutable source revision pinned by `source_revision`; never substitute the source's current revision.
- Bind the latest evidence review to the selected immutable claim revision, using database review sequence rather than caller timestamps for ordering.
- Execute claim selection and provenance hydration through one tenant-scoped PostgreSQL REPEATABLE READ unit of work; do not open separate connections for the two halves of a query page.
- Multi-page historical queries must pin the first page's per-tenant commit-ordered revision watermark in the continuation cursor. Never rely on caller timestamps alone to exclude rows committed after page one.
- Expose transport continuation through the versioned HMAC-SHA-256 cursor codec; bind tokens to the trusted tenant, canonical filter fingerprint, page size, key ID, issue time, and expiry.
- Keep cursor signing keys in host-managed secret storage, require at least 256 bits, use constant-time MAC comparison, and retain previous verification keys only for the maximum cursor lifetime during rotation.
- Never log continuation tokens or accept a client-supplied typed cursor at the transport boundary; decode against the trusted tenant and unchanged query filters before executing the next page.
- Keep claim and source authorization checks inside the read-unit-of-work callback, before returning any page; roll back and fail closed on denial or provenance overflow.
- Treat the read session as callback-scoped; never retain it or use it after the transaction completes.
- Authorize both claim visibility and each cited source's visibility before returning excerpts or source metadata.
- Bound evidence hydration independently from claim page size; fail closed rather than silently truncating provenance.
- Preserve evidence relation, locator type, locator, excerpt, source revision, and review decision as distinct provenance fields.
- Do not interpret an evidence review as proof of historical truth; it is an attributed editorial assessment.
- Keep PostgreSQL as the authoritative provenance read path; any graph projection must expose its watermark and must not replace source revision pinning.

## Database changes

- Add forward-only Flyway migrations; never rewrite a migration already released on main.
- Add same-tenant foreign keys, constraints, indexes, forced RLS policies, and append-only triggers for new authoritative records.
- Prefer database-generated timestamps for persisted record-time metadata.
- Test migrations and transaction/RLS/locking behavior with PostgreSQL Testcontainers.

## Build and verification

- Java 21, Maven, UTF-8.
- Install the external Geo dependency before the History reactor: `mvn -B -ntp -f .external/numou-geo/geo-domain/pom.xml install`. The Geo POM resolves the shared Numou Maven parent from GitHub Packages; grant this repository read access to that package or configure the `NUMOU_PACKAGES_READ_TOKEN` repository secret with `read:packages` access.
- Root reactor: `mvn -B -ntp -f pom.xml verify`.
- Standalone source reactor: install chronology first with `mvn -B -ntp -f chronology/pom.xml install`, then `mvn -B -ntp -f source/pom.xml verify`.
- Do not report PostgreSQL or Neo4j integration tests as passed when Testcontainers skipped because Docker is unavailable.
- CI integration-test classes must not use `disabledWithoutDocker=true`; require Docker explicitly in the workflow and fail the build if Testcontainers cannot connect, rather than silently skipping database coverage.
- Update README and architecture contracts when a milestone changes public domain semantics.

- Keep historical query hot-path indexes aligned with the actual SQL predicates/order: snapshot-visible revision lookup uses `(tenant_id, claim_id, record_sequence DESC)`; subject filters use `(tenant_id, subject_kind, subject_id, claim_id)`. Reuse existing evidence and review indexes rather than duplicating them. Require EXPLAIN-based integration coverage and production-like cardinality measurements before adding indexes.

## Historical query provenance batching (M22)

- Hydrate provenance for the selected page with one bounded batch operation inside the existing PostgreSQL REPEATABLE READ unit of work; do not issue one evidence query per claim.
- Apply the evidence limit independently per claim (101 rows fetched to detect overflow against the 100-row public bound); fail closed on overflow, unexpected claim IDs, or evidence mapped to another claim.
- Keep exact source-revision joins, selected-claim-revision review selection, tenant predicates, and source authorization for every returned provenance item.
- The batch operation accepts only the selected page (maximum 100 claims) and returns immutable per-claim collections. Empty pages must not issue SQL.
- Keep the older single-claim repository separate until wiring and usage have been audited; do not delete a public SPI merely because the query service no longer uses it.
