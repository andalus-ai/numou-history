# Historical claim query contract

## Authority and isolation

PostgreSQL is the authoritative query store. The query adapter sets the trusted tenant in transaction-local PostgreSQL context and every query includes the tenant key. Tenant identity is supplied by the host's authenticated tenant context, never by the query DTO. The application service checks discovery permission and then checks read permission for every returned claim.

Neo4j is not used as the authoritative source for this API. A future graph-accelerated query must disclose the active generation and projection high-water mark, and must not claim completeness beyond the reconciled outbox watermark.

## Filters

The query supports:
- Narrative text matching against the selected immutable claim revision.
- Exact subject kind and subject identifier.
- Exact stable predicate code, bound to the assertion attached to the selected claim revision.
- Editorial status.
- Record-time upper bound, selecting the latest revision recorded at or before that instant.
- Historical valid-time point lookup, requiring a day-precision date and matching the assertion's calendar identity and inclusive range.

Record time and historical valid time are independent. A record-time bound does not imply a valid-time bound. A valid-time point query never expands a partial input date; partial year/month dates must be handled by a separate range-query contract. Assertions without a bounded valid-time range do not match a valid-time point query.

## Pagination

Pages are bounded to 100 claims. The adapter fetches at most one additional row to determine whether another page exists. Ordering is deterministic by selected revision record time descending and claim UUID descending. The continuation cursor carries that pair plus a tenant-scoped record-sequence watermark captured on the first page. Every subsequent page constrains selected revisions to that same watermark, excluding claims and revisions committed after page one even when their caller-supplied record time sorts behind the cursor. The database allocates this sequence only after acquiring a tenant advisory transaction lock held until commit, ensuring per-tenant allocation order follows commit order. Clients must treat the complete cursor as opaque and preserve it unchanged. The transport-facing `searchWithToken` boundary accepts an opaque, versioned HMAC-SHA-256 token and returns the next token; it does not accept a caller-constructed typed cursor. The token authenticates the trusted tenant, a SHA-256 fingerprint of every normalized filter and the page size, the key ID, the keyset position, the commit-ordered watermark, and issue/expiry times. The codec uses constant-time MAC comparison, rejects malformed, expired, tampered, cross-tenant, and filter-mismatched tokens, and supports verification with previous key IDs during rotation. Hosts must supply at least 256-bit signing keys from secret management and retain old verification keys only through the maximum token lifetime. Tokens must not be logged.

The query uses immutable revision identity, and predicate assertions are joined by exact claim revision. The API returns the selected claim and revision together so callers cannot accidentally treat a current claim head as the historical snapshot selected by the query.

## Evidence provenance

Each query hit may include a bounded evidence list. Every evidence row is joined to `historical_source_revision` using the evidence row's exact `source_revision`; it must never be resolved through the mutable `historical_source.current_revision` pointer. The returned source metadata therefore describes the edition actually cited, even when the catalog has since been revised.

For each evidence item, the adapter selects the latest editorial review for the query's selected claim revision using the database-assigned `review_sequence`. Review timestamps are descriptive metadata, not an ordering primitive. Evidence without a review for that revision remains visible with no review decision; absence of a review is not an implicit rejection.

The application authorizes the claim and every cited source independently before returning excerpts or source metadata. Evidence hydration has its own 100-item bound; an overflow is an error rather than silent truncation. A review decision is an attributed editorial assessment and must not be represented as objective proof that the claim is true.

The claim search and provenance hydration execute through one tenant-scoped PostgreSQL read transaction at REPEATABLE READ isolation. The transaction-local tenant context is established before the first data query; claim selection, exact source-edition hydration, and review selection therefore share one MVCC snapshot. Claim and source authorization checks run inside the read-unit-of-work callback before a page is returned. If any authorization check or hydration bound fails, the transaction is rolled back and no partial page is returned. The callback-scoped session must not escape the callback. This guarantees database snapshot consistency, but it does not make external authorization systems transactionally consistent with PostgreSQL; hosts must supply authorization decisions with their own freshness semantics.

## Runtime integration

The application and SPI remain framework-neutral. A deployment may expose this service through an optional runtime adapter (including Quarkus 4), but HTTP transport, authentication integration, serialization, health checks, and telemetry belong outside the domain and persistence contracts.


### M21 query hot-path indexes

The PostgreSQL query adapter selects the latest snapshot-visible claim revision by the per-tenant commit sequence, not by rescanning revision order. Migration V17 adds `(tenant_id, claim_id, record_sequence DESC)` for that bounded lookup and `(tenant_id, subject_kind, subject_id, claim_id)` for subject-filtered discovery. Existing indexes already cover claim-evidence hydration and latest review lookup; do not add duplicate indexes for those paths. The PostgreSQL integration suite checks that the planner can use both new indexes. Validate with representative tenant cardinalities and `EXPLAIN (ANALYZE, BUFFERS)` before adding further indexes; avoid indexing free-text `ILIKE '%term%'` without a separately designed text-search contract.


## Batched provenance hydration (M22)

The selected page (at most 100 claims) is hydrated through one SQL statement. The statement supplies each selected claim ID and its exact selected revision, joins evidence to the immutable source revision pinned by each evidence row, and selects the latest review for that exact claim revision using `review_sequence`. A window function applies the evidence bound independently per claim and fetches one look-ahead row (101) so the application can fail closed rather than silently truncate. Empty pages do not execute a provenance query.

The application authorizes each claim before hydration and each cited source before returning the page. It rejects provenance keyed to an unselected claim or evidence attached to a different claim. The batch query executes on the same connection and REPEATABLE READ snapshot as claim selection; batching is a round-trip optimization, not a change to source-of-truth, snapshot, tenant, or authorization semantics. External authorization systems retain their own freshness semantics.
