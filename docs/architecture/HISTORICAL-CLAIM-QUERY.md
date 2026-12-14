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

Pages are bounded to 100 claims. The adapter fetches at most one additional row to determine whether another page exists. Ordering is deterministic by selected revision record time descending and claim UUID descending. The opaque-at-API-boundary cursor contains that pair and is applied as a keyset predicate; clients must treat it as an opaque continuation token.

The query uses immutable revision identity, and predicate assertions are joined by exact claim revision. The API returns the selected claim and revision together so callers cannot accidentally treat a current claim head as the historical snapshot selected by the query.

## Runtime integration

The application and SPI remain framework-neutral. A deployment may expose this service through an optional runtime adapter (including Quarkus 4), but HTTP transport, authentication integration, serialization, health checks, and telemetry belong outside the domain and persistence contracts.
