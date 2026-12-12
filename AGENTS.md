# Numou History — Agent Guidance

## Architecture ownership
- Keep `chronology` framework-free. It owns historical calendar identity, BCE/CE numbering, date precision, interval semantics, and calendar conversion.
- Keep PostgreSQL authoritative for source, claim, evidence, and relationship records. Neo4j remains a disposable projection.
- Reuse shared Numou capabilities for identity, tenancy, documents, geospatial primitives, workflow, and observability; do not create parallel implementations here.

## Temporal integrity
- Preserve calendar identity and date precision. Never interpret a partial year/month as an exact day.
- Use astronomical year numbering internally (1 CE = 1, 1 BCE = 0); do not introduce a displayed year zero.
- Do not infer uncertainty bounds from words such as circa/about/around. Require explicit inclusive bounds.
- Cross-calendar comparisons and conversions must use registered adapters and the shared absolute-day axis. Unknown calendars return an empty result rather than a guessed conversion.
- When an uncertainty interval is converted across calendars, preserve the complete inclusive interval and document any precision normalization (converted endpoints are exact days).

## Evidence and revision integrity
- Pin evidence to immutable source revisions and retain typed locators.
- Reviews are append-only, attributed to an actor, reasoned, and fenced to the claim revision they review.
- Claim acceptance requires accepted supporting evidence for the exact current claim revision.
- Tenant identity comes from trusted context. Enforce tenant boundaries in both application logic and database constraints/RLS.

## Delivery
- Make production-ready changes with focused tests and documentation.
- Keep one coherent PR per milestone; include compatibility and migration notes where relevant.
- Run the narrow module verification first, then the relevant reactor/CI checks. Never claim skipped integration tests passed.
