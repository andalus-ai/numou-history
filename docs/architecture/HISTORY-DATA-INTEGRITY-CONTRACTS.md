# Historical Data Integrity Contracts

This document defines cross-module invariants for historical records. It complements the source/provenance and graph-projection architecture; it does not introduce a second system of record.

## 1. Three independent time dimensions

Every assertion that can change over time must keep these dimensions distinct:

- **Valid time**: when the assertion is considered true in the historical world.
- **Record time**: when the platform accepted the assertion or revision.
- **Publication time**: when a public-facing projection made the assertion visible.

Do not derive one dimension from another. Preserve unknown, approximate, open-ended, and partially specified dates without silently coercing them to exact instants. Claim revision as-of queries are record-time snapshots, not valid-time queries; revision record timestamps must be non-decreasing. Calendar identity and BCE/CE semantics must survive serialization and projection.

## 2. Assertions, claims, and evidence

A historical claim is not the same thing as an event or entity.

- Claims are attributable assertions about a subject and predicate, optionally qualified by object, scope, and valid-time interval.
- A structured assertion is attached to exactly one immutable claim revision. Its subject must match the claim's immutable subject; its predicate is a stable code; its object is explicitly typed as an entity reference or literal.
- Valid-time endpoints reuse `chronology` date values and preserve calendar identity, precision, approximation, and source expression. Missing valid time remains missing; record time must not be substituted for it.
- A later claim revision may carry a new assertion. Prior revision assertions remain queryable and immutable; stale revisions cannot receive new assertions.
- Evidence links identify the exact source revision and locator supporting or contradicting a claim.
- A locator must be stable within its source revision (page, folio, paragraph, timestamp, archival identifier, or another typed locator).
- Source assessments must retain their methodology, assessor, assessment time, and revision; a score without methodology is not portable evidence.
- Contradictory evidence is first-class. Never overwrite an earlier claim merely because a later source disagrees.

A claim without evidence may be recorded as an explicitly unsubstantiated editorial assertion, but must never be represented as source-verified.

### Claim-to-claim relationships and contradiction handling

- Relationship edges bind exact claim revisions, not mutable claim heads. Older revisions remain linkable after later revisions exist.
- Relationship kinds are directional: SUPPORTS, CONTRADICTS, QUALIFIES, and DERIVES_FROM. Claim lifecycle SUPERSEDED remains the sole supersession mechanism; do not duplicate it as another edge type.
- CONTRADICTS is symmetric for duplicate detection, while its stored orientation remains stable for actor-facing decisions.
- A contradiction is not a verdict. Editorial decisions are append-only and can accept either side, preserve both as plausible, remain unresolved, or withdraw only the relationship. They never rewrite, delete, or auto-reject either claim.
- Every relationship endpoint must reference an exact same-tenant immutable claim revision. Resolution history is sequence-ordered under a row lock and database-generated record time.

## 3. Immutability and correction

Treat source revisions, evidence locators, published review decisions, and historical relationship revisions as immutable facts.

Corrections create new revisions or superseding decisions. They do not mutate prior evidence or erase the audit trail. A correction must identify:

- the target record and prior revision;
- the actor and authorization context;
- the reason and supporting evidence;
- the new revision or superseding decision;
- the record time of the correction.

Idempotent command handling must ensure a retried correction cannot create duplicate revisions or duplicate domain events.

## 4. Tenant and authorization boundaries

Tenant identity comes from trusted runtime context, never from an untrusted request field. Every persistence operation, citation traversal, graph read, export, repair, and rebuild must preserve tenant scope.

Authorization must be evaluated for the requested operation and resource scope. A citation graph traversal must not reveal the existence, identifiers, counts, or metadata of inaccessible sources through nodes, edges, pagination totals, or error differences.

Background workers must carry an explicit trusted tenant context and revalidate authorization for operator-triggered actions. Administrative repair and rebuild operations require actor attribution and durable audit records.

## 5. Canonical storage and projections

PostgreSQL remains authoritative. Neo4j and timeline/search projections are disposable read models.

- Persist each canonical claim revision, structured assertion, claim relationship, and contradiction decision with its projection-outbox event in one PostgreSQL transaction. The source adapter owns event capture; graph adapters own delivery and projection.\n- Claim projection events are tenant-scoped and versioned. Delivery workers use dedicated credentials and a worker-only RLS policy; tenant-facing application roles must not receive direct outbox read/update privileges.
- Use stable event identity, event type/schema version, and aggregate revision/sequence to make projection delivery idempotent. Multiple event types may share a claim aggregate revision; event keys, not aggregate ID/revision alone, are unique.
- Lease claims and acknowledgements must be fenced so an expired worker cannot acknowledge work claimed by a newer worker.
- Replays must preserve the original event identity and be bounded, observable, and audited.
- Rebuilds must target an explicit generation, validate it before activation, and use compare-and-set activation against the captured active-generation precondition. Rebuild cursors must identify their outbox stream explicitly; claim and relationship streams have independent high-water sequences and may not share a run ID.
- Failed or cancelled rebuilds must not disturb the active generation.

A projection is never permitted to become the source of truth for historical claims, source revisions, or editorial decisions.

## 6. Read and export consistency

Public timeline projections must expose enough provenance to explain why an item appears, while applying the caller's authorization policy.

Pagination must use a deterministic ordering with a stable tie-breaker. Cursors must be opaque, bounded, and scoped to the query and tenant; changing filters or tenant context must not reuse a cursor.

Exports must declare their snapshot/consistency semantics, include a schema/version marker, and avoid silently mixing revisions observed at unrelated points in time. Large exports must be bounded or streamed and must not bypass authorization checks.

## 7. Required verification

The implementation should maintain tests for the following invariants:

| Area | Required regression case |
|---|---|
| Temporal semantics | BCE/CE, partial dates, calendar identity, unknown bounds, and valid-time overlap |
| Evidence | Exact revision + locator; supporting and contradicting evidence; deleted/missing source handling |
| Revisions | Append-only correction; stable revision ordering; duplicate command replay |
| Authorization | Cross-tenant reads, citation traversal, pagination totals, exports, and operator actions |
| Outbox | Atomic capture, duplicate delivery, lease expiry, stale acknowledgement, bounded retry |
| Rebuild | Resume after interruption, generation fencing, validation failure, activation race, rollback |
| Read models | Deterministic ordering, cursor scope, stale projection visibility |
| Audit | Actor, reason, target revision, and outcome for repair/replay/rebuild transitions |

Prefer PostgreSQL/Testcontainers integration tests for transaction, RLS, locking, and lease behavior. Unit tests alone cannot prove database-enforced tenant isolation or concurrent fencing.

## 8. Module ownership

- `chronology` owns date/calendar semantics.
- `events` and `entities` own canonical historical domain records and relationships.
- `source` owns source catalog, source revisions, claims, evidence, assessments, and provenance.
- `graph-*` owns relationship persistence contracts and disposable graph projections.
- Shared document storage owns source binaries; History stores references and precise locators, not duplicate document storage.
- Host applications own runtime authentication, trusted tenant context, scheduling, telemetry adapters, retention policy, and public API composition.

Do not add a parallel identity, tenancy, document, geospatial, finance, or workflow implementation inside History when the corresponding shared Numou capability is the owner.
