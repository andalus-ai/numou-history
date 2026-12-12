# Numou History
Historical knowledge foundation for chronology, events, people, collectives, places, evidence, media, and reusable timeline projections.

## Current modules
- chronology: historical date value objects, BCE/CE year numbering, Gregorian/Julian adapters, and calendar-aware range comparison.
- events: canonical historical event and period domain models, lifecycle, nested-period validation, and event-period temporal relations.
- entities: historical people, civilizations/cultures/polities/institutions, places, time-bounded names and location assertions, affiliations, event links, and typed graph relationships.
- graph-spi: tenant-aware relationship and projection-outbox persistence contracts.
- graph-application: trusted-tenant relationship use cases, lease-aware projection dispatcher/worker, authorized rebuild/reconciliation operations, and vendor-neutral observability contracts.
- graph-postgres-adapter: authoritative append-only PostgreSQL relationship revisions, RLS isolation, transactional projection event capture, fenced outbox delivery, read-only operational health snapshots, append-only repair audit persistence, and version-fenced rebuild lifecycle persistence.
- graph-neo4j-adapter: optional, disposable Neo4j projection for graph traversal; never the system of record.
- source: tenant-scoped historical source catalog, immutable source revisions, claim registry, typed predicate/object assertions bound to immutable claim revisions with chronology-native valid-time ranges, precise evidence locators pinned to exact immutable source revisions, contradictory/supporting evidence links, qualitative methodology-bound source assessments, append-only editorial review decisions for source assessments and claim evidence, claim-revision-bound evidence reviews, acceptance gating on currently accepted supporting evidence, bibliographic editions, contributor attributions, archival holdings, institution-scoped catalog identifiers, directed source-to-source citation/provenance relationships, and bounded authorization-aware citation graph discovery.

- source/source-domain: framework-neutral source, claim, and evidence models with immutable revisions and precise evidence locators.
- source/source-spi: tenant-aware source/provenance persistence contract.
- source/source-application: trusted-tenant, authorization-aware source catalog, claim/evidence use cases, and bounded breadth-first citation graph read projections.
- source/source-postgres-adapter: authoritative PostgreSQL persistence with forced RLS and append-only revision/evidence records.
- Claim lifecycle: immutable editorial revisions, explicit DRAFT/IN_REVIEW/ACCEPTED/REJECTED/SUPERSEDED transitions, optimistic revision fencing, actor/reason attribution, and cycle-safe supersession links. Existing claims are backfilled into the lifecycle history by migration V7. Migration V8 aligns durable ingestion persistence with the current idempotency-key and extraction-attempt domain while retaining legacy dispatch metadata. Migration V9 pins each evidence record to a specific immutable source revision with a same-tenant composite foreign key; legacy evidence is anchored to the source revision current at migration time. Migration V10 adds append-only editorial reviews bound to an exact claim revision. Migration V11 assigns database-generated review sequence numbers so review history and the effective decision are ordered by append order rather than application timestamps; review writes lock and fence against concurrent claim revision changes. Migration V10 adds immutable claim-evidence editorial reviews bound to the exact claim revision and evidence/claim pair; accepting a claim requires at least one currently accepted SUPPORTS item for that claim revision.

M14 claim record-time reads: claim revisions can be queried as of a record-time instant; PostgreSQL enforces non-decreasing record timestamps so a historical editorial snapshot is reproducible. This is transaction/record time, not the assertion's historical valid time.\n\nM13 claim relationships: immutable, directed edges bind exact claim revisions with SUPPORTS, CONTRADICTS, QUALIFIES, and DERIVES_FROM semantics. Contradiction editorial decisions are append-only and attributed; they may accept one account, preserve both as plausible, remain unresolved, or withdraw the relationship without deleting either claim. PostgreSQL validates same-tenant revision references, prevents duplicate contradiction pairs, serializes resolution sequence assignment, and enforces forced RLS.

M15 claim graph projection: source-owned PostgreSQL triggers append immutable, sequenced, versioned projection events in the same transaction as claim revisions, structured assertions, claim relationships, and contradiction decisions. A graph worker consumes the tenant-scoped outbox with fenced leases, bounded retries, and audited replay; Neo4j projects revision-specific claim and assertion nodes plus relationship/decision links into active and staging generations. The existing durable rebuild lifecycle can replay either the relationship outbox or claim outbox using an explicit source selector.\n\nM15 claim graph projection: source-owned PostgreSQL triggers append immutable, versioned projection events in the same transaction as claim revisions, structured assertions, claim relationships, and contradiction decisions. A graph worker consumes the tenant-scoped outbox with fenced leases, bounded retries, and audited replay; Neo4j projects revision-specific claim and assertion nodes plus relationship/decision links into active and staging generations.\n\nM12 structured claims: each claim revision may carry one immutable typed assertion with a stable predicate, typed entity-reference/literal object, and optional valid-time range using chronology-native calendar and precision values. Narrative statements remain intact; revisions retain independent assertion history.

M5 architecture and explicit deferrals: [HISTORY-M5-SOURCES-PROVENANCE.md](../docs/architecture/HISTORY-M5-SOURCES-PROVENANCE.md).

## Architecture
An event, person, collective, or place is recorded once. Global, regional, civilization, biography, political, economic, scientific, religious, military, cultural, and comparative timelines are projections over canonical records, not separate entity stores.
Historical valid time is distinct from record time and publication time. Calendar identity and partial-date precision are preserved. Quantified uncertainty uses explicit earliest/latest bounds; an unquantified approximation flag is never silently expanded into an invented date interval. Geo's GeoPoint is reused for coordinates; History owns the historical meaning and temporal validity of location assertions.
PostgreSQL is authoritative. Neo4j is optional and rebuildable from the durable projection outbox. The Neo4j generation registry supports isolated BUILDING/READY/ACTIVE/RETAINED lifecycle records, atomic compare-and-set activation, and rollback by reactivating a retained generation. Outbox projection dual-writes to active and BUILDING/READY generations under a shared pointer lock; rebuild replay is generation-targeted and fenced; inspection and validation can target a candidate before activation. Host runtime wiring, scheduler/metrics, retention policy, and operational runbooks remain required before production enablement.

## Build
```bash
mvn -B -ntp -f geo/pom.xml install
mvn -B -ntp -f pom.xml verify
mvn -B -ntp -f chronology/pom.xml install
mvn -B -ntp -f source/pom.xml verify
```

The history reactor is intentionally isolated from the repository's other Maven reactor roots. PostgreSQL and Neo4j adapter integration tests use Testcontainers and run in the History CI workflow. Migrations V2–V3 cover atomic event capture, lease fencing, retry accounting, and audited dead-letter replay; V5 adds immutable operator audit entries for graph reconciliation repairs; V6 adds durable rebuild pause/resume/cancel/fail/retry state, lifecycle-version fencing, and actor-attributed transition audit.

## Graph projection operations
Operational metrics and recovery procedures are documented in [Historical graph projection operations](../docs/runbooks/HISTORICAL-GRAPH-PROJECTION-OPERATIONS.md). Metrics are exposed through framework-neutral application ports; the deployment runtime supplies its telemetry adapter and alert rules.

### Staged graph-generation operations
The M4 graph projection includes a resumable generation orchestrator. A caller supplies a stable operation UUID; PostgreSQL journals the selected generation, rebuild run, captured active-generation precondition, lifecycle phase, and failure diagnostics. The coordinator advances one bounded step per invocation and can be resumed after process interruption. The host runtime must schedule repeated calls and provide maintenance authorization. Automatic deletion of retained generations is deliberately deferred; keep prior generations until an audited retention/cleanup policy is deployed.

## Data integrity contracts
Cross-module invariants for temporal semantics, evidence-backed claims, immutable corrections, tenant authorization, projections, exports, and regression testing are defined in [Historical data integrity contracts](docs/architecture/HISTORY-DATA-INTEGRITY-CONTRACTS.md).
