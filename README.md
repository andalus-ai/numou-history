# Numou History

Historical knowledge foundation for chronology, events, people, collectives, places, evidence, media, and reusable timeline projections.

## Current modules

- `chronology`: historical date value objects, BCE/CE year numbering, calendar adapters, and calendar-aware range comparison.
- `events`: canonical historical event and period domain models, lifecycle, nested-period validation, and event-period temporal relations.
- `entities`: historical people, civilizations/cultures/polities/institutions, places, time-bounded names and location assertions, affiliations, event links, and typed graph relationships.
- `graph-spi`: tenant-aware relationship and projection-outbox persistence contracts.
- `graph-application`: trusted-tenant relationship use cases, lease-aware projection dispatcher/worker, authorized rebuild/reconciliation operations, and vendor-neutral observability contracts.
- `graph-postgres-adapter`: authoritative append-only PostgreSQL relationship revisions, RLS isolation, transactional projection event capture, fenced outbox delivery, operational health snapshots, repair audit persistence, and version-fenced rebuild lifecycle persistence.
- `graph-neo4j-adapter`: optional, disposable Neo4j projection for graph traversal; never the system of record.
- `source`: tenant-scoped source catalog, immutable source revisions, claim registry, structured assertions, evidence, source assessments, editorial reviews, bibliographic metadata, archival holdings, and provenance relationships.

The `entities` module reuses the shared `numou-geo-domain` artifact from [numou-geo](https://github.com/andalus-ai/numou-geo). It does not copy or redefine GeoPoint or other geospatial primitives.

## Historical integrity milestones

- **M12 — Structured claims:** each claim revision may carry one immutable typed assertion with a stable predicate, typed entity-reference/literal object, and optional valid-time range using chronology-native calendar and precision values. Narrative statements remain intact.
- **M13 — Claim relationships:** immutable, directed edges bind exact claim revisions with SUPPORTS, CONTRADICTS, QUALIFIES, and DERIVES_FROM semantics. Contradiction decisions are append-only and attributed; competing claims and evidence are preserved.
- **M14 — Claim record-time reads:** claim revisions can be queried as of a record-time instant. PostgreSQL enforces non-decreasing record timestamps so historical editorial snapshots are reproducible. This is record time, not historical valid time.
- **M15 — Claim graph projection:** source-owned PostgreSQL triggers append immutable, sequenced, versioned projection events in the same transaction as claim revisions, structured assertions, claim relationships, and contradiction decisions. A graph worker consumes the tenant-scoped outbox with fenced leases, bounded retries, and audited replay. Neo4j projects revision-specific claim/assertion nodes and relationship/decision links into active and staging generations. Rebuilds explicitly select the relationship or claim outbox stream.
- **M16 — Authorized claim query:** tenant-authorized search supports subject, predicate, status, narrative text, record-time snapshots, and calendar-explicit day-precision valid-time filters. PostgreSQL selects the exact immutable claim revision and predicate assertion; bounded keyset pagination uses a stable record-time/claim identity cursor. Query results are not graph-completeness claims.
- **M17 — Revision-pinned evidence provenance:** historical claim query results can hydrate each evidence link with the exact immutable source edition it cites and the latest editorial review for the selected claim revision. Claim and source visibility are independently authorized; evidence hydration is bounded and PostgreSQL-authoritative.
- **M18 — Atomic query snapshots:** claim selection, evidence hydration, exact source-edition resolution, and review selection run in one tenant-scoped PostgreSQL REPEATABLE READ transaction. Claim/source authorization is evaluated before the page is returned; failures roll back the read unit of work.
- **M19 — Stable multi-page query snapshots:** keyset cursors carry a per-tenant commit-ordered revision watermark. Subsequent pages exclude claims/revisions committed after the first page, even when their record timestamps are backdated.

## Architecture

An event, person, collective, or place is recorded once. Global, regional, civilization, biography, political, economic, scientific, religious, military, cultural, and comparative timelines are projections over canonical records, not separate entity stores.

Historical valid time is distinct from record time and publication time. Calendar identity and partial-date precision are preserved. Quantified uncertainty uses explicit earliest/latest bounds; an unquantified approximation flag is never silently expanded into an invented date interval. Geo's GeoPoint is reused for coordinates; History owns the historical meaning and temporal validity of location assertions.

PostgreSQL is authoritative. Neo4j is optional and rebuildable from the durable projection outbox. Generation lifecycle supports isolated BUILDING/READY/ACTIVE/RETAINED generations, atomic compare-and-set activation, and rollback. Host runtime wiring, scheduling, metrics, retention policy, and operational runbooks remain required before production enablement.

## Build and verification

The History reactor is intentionally isolated from the Geo reactor. Install the shared Geo domain artifact first, then install chronology for the standalone source build or verify the complete History reactor:

```bash
git clone --depth 1 https://github.com/andalus-ai/numou-geo.git .external/numou-geo
mvn -B -ntp -f .external/numou-geo/geo-domain/pom.xml install
mvn -B -ntp -f chronology/pom.xml install
mvn -B -ntp -f pom.xml verify
mvn -B -ntp -f source/pom.xml verify
```

The graph CI workflow checks out the pinned Numou source revision and installs `core/parent` plus `core/bom` locally before installing Geo `geo-domain`; this avoids requiring cross-repository GitHub Packages access just to resolve the Numou SNAPSHOT parent/BOM. Update the pinned Numou revision when the shared Maven parent or BOM contract changes. PostgreSQL and Neo4j adapter integration tests use Testcontainers; a successful build with container tests skipped is not equivalent to a Docker-backed integration pass.

## Graph projection operations

Operational metrics and recovery procedures are documented in [Historical graph projection operations](docs/runbooks/HISTORICAL-GRAPH-PROJECTION-OPERATIONS.md). Metrics are exposed through framework-neutral application ports; the deployment runtime supplies telemetry adapters and alert rules.

## Data integrity contracts

Cross-module invariants for temporal semantics, evidence-backed claims, immutable corrections, tenant authorization, projections, exports, and regression testing are defined in [Historical data integrity contracts](docs/architecture/HISTORY-DATA-INTEGRITY-CONTRACTS.md).


### Secure historical query continuation (M20)

The application exposes `searchWithToken` for transport-facing pagination. Clients preserve the opaque, versioned HMAC-SHA-256 continuation token unchanged; the codec binds it to trusted tenant identity, a SHA-256 fingerprint of the normalized filters and page size, the key ID, the record-time/claim keyset position, the commit-ordered snapshot watermark, and an expiry. Configure a host-managed key provider with at least 256-bit secrets. During rotation, retain previous verification keys for no longer than the configured maximum token lifetime. Never log tokens or accept tenant identity from a token.


### M21 query hot-path indexes

The PostgreSQL query adapter selects the latest snapshot-visible claim revision by the per-tenant commit sequence, not by rescanning revision order. Migration V17 adds `(tenant_id, claim_id, record_sequence DESC)` for that bounded lookup and `(tenant_id, subject_kind, subject_id, claim_id)` for subject-filtered discovery. Existing indexes already cover claim-evidence hydration and latest review lookup; do not add duplicate indexes for those paths. The PostgreSQL integration suite checks that the planner can use both new indexes. Validate with representative tenant cardinalities and `EXPLAIN (ANALYZE, BUFFERS)` before adding further indexes; avoid indexing free-text `ILIKE '%term%'` without a separately designed text-search contract.


### M22 — Batched provenance hydration

Historical query pages hydrate evidence/source/review provenance with one bounded PostgreSQL batch query instead of one database round trip per claim. Evidence limits remain per claim (100 returned, one look-ahead row to detect overflow); source visibility is still checked for every returned source. Claim selection and batched hydration remain inside the same tenant-scoped REPEATABLE READ snapshot. This removes the database-side N+1 pattern without weakening provenance or authorization guarantees.
