# Module catalog and ownership

This document is the authoritative module catalog for `numou-history`. Update it whenever a Maven module is added, removed, renamed, or changes ownership. Keep the root `README.md` as the public overview and `AGENTS.md` as the implementation policy index; do not duplicate this catalog in either file.

## Architectural invariants

1. **Canonical records have one owner.** Events, historical entities, chronology, and source/claim/evidence records are authored by their owning capability only.
2. **PostgreSQL is authoritative.** Neo4j, search indexes, timeline views, and other read models are disposable projections that can be rebuilt from durable authoritative data.
3. **Domain semantics stay framework-neutral.** Frameworks, transports, schedulers, databases, and vendor SDKs belong in application integration or adapter modules.
4. **SPI contracts point inward.** Domain code must not depend on persistence adapters, graph vendors, transport frameworks, or host runtime implementations.
5. **Cross-capability references do not duplicate aggregates.** A capability may refer to another capability's stable identifier and public contract; it must not create a shadow copy of its canonical model.
6. **Tenant and authorization context are trusted inputs.** Resolve them from host-provided context and enforce authorization at every read/write boundary; never trust tenant identifiers supplied in ordinary request payloads.
7. **Historical assertions remain attributable and revisable without erasure.** Preserve immutable revisions, evidence provenance, temporal dimensions, and editorial decisions.

## Current Maven module catalog

| Maven module | Responsibility and ownership | Current dependency boundary |
|---|---|---|
| `chronology` | Framework-free historical date, calendar, precision, range, and uncertainty semantics. | Standalone domain foundation; no runtime or persistence dependency. |
| `events` | Canonical historical event and period domain models, lifecycle, nesting, and temporal relations. | Depends on `chronology`. |
| `entities` | Historical people, collectives, institutions, polities, cultures, places, names, affiliations, and typed relationships. | Depends on `chronology`, `events`, and shared `numou-geo-domain`; does not own Geo primitives. |
| `source/source-domain` | Framework-neutral historical source, source revision, claim, assertion, evidence, assessment, and provenance domain. | Depends on `chronology`. |
| `source/source-spi` | Persistence and query ports for source and provenance use cases. | Depends on `source-domain`. |
| `source/source-application` | Source catalog, claim/evidence, ingestion, and provenance application use cases. | Depends on `source-spi`; host services are supplied through ports/context. |
| `source/source-postgres-adapter` | Authoritative PostgreSQL persistence, migrations, tenant isolation, and append-only source/provenance storage. | Implements `source-spi`; owns database-specific code and migrations. |
| `graph-spi` | Tenant-aware historical relationship and projection persistence contracts. | Depends on `entities`; contains no graph-vendor implementation. |
| `graph-application` | Authorization-aware relationship use cases, projection dispatch/worker, rebuild and reconciliation orchestration, and observability ports. | Depends on `graph-spi` and `entities`. |
| `graph-postgres-adapter` | Authoritative PostgreSQL relationship revisions, transactional outbox, leases, rebuild lifecycle, and repair audit persistence. | Implements graph persistence contracts; owns PostgreSQL migrations and SQL. |
| `graph-neo4j-adapter` | Optional, rebuildable Neo4j projection and graph traversal adapter. | Depends on graph application contracts; must never become authoritative. |

The root Maven reactor aggregates the modules above. The nested `source` reactor also supports its documented standalone build sequence. The catalog describes actual current modules, not a promise that every capability must be split into its own Maven artifact.

## Capability ownership

| Concept or capability | Owner | Non-owner guidance |
|---|---|---|
| Historical dates, calendar identity, precision, and uncertainty | `chronology` | Events, entities, and sources reuse chronology types; do not redefine date semantics. |
| Historical events and periods | `events` | Timeline, research, and graph views reference event identifiers; they do not create alternate event stores. |
| Historical identity, names, affiliations, and place assertions | `entities` | Other capabilities reference canonical entity identifiers and typed contracts. |
| Source catalog, immutable source revisions, claims, evidence, assessments, and provenance | `source` | Research workflows organize and reference these records; they do not own duplicate source or claim aggregates. |
| Historical relationship persistence and graph projection lifecycle | `graph-* ` | Graph is a read/relationship capability, not a replacement for canonical event, entity, or source ownership. |
| Operational audit, security access logs, workflow execution history, financial records, and business event transport | Respective shared Numou/platform capabilities | History may retain authorized references or ingest selected historical material; it must not become the generic operational audit/event bus. |
| Geospatial primitives | `numou-geo` | History owns historical meaning and temporal validity of place assertions, not duplicate coordinate primitives. |
| Document/blob storage, identity, tenant context, authorization, scheduling, and telemetry | Shared Numou capabilities or host runtime | Depend on stable contracts/adapters; do not build local competing platforms. |

## Dependency rules

- `chronology` is the lowest-level History domain module and must not depend on events, entities, source, graph, or infrastructure.
- `events` may depend on chronology, but not on entities, source, graph adapters, or host runtime.
- `entities` may depend on chronology, events, and shared Geo domain primitives. It must not depend on source persistence or graph vendors.
- `source-domain` may depend on chronology. It must not depend on source SPI, application, database, graph, transport, or AI implementation.
- `source-spi` depends on source domain; source application depends on SPI/domain contracts; source adapters implement SPI.
- `graph-spi` defines ports. Graph application orchestrates through those ports. PostgreSQL and Neo4j adapters implement infrastructure boundaries and must not be dependencies of domain modules.
- No capability may depend on an adapter from another capability. Cross-capability integration must use stable domain identifiers, public SPI/application contracts, or versioned integration events.
- Avoid cyclic Maven dependencies. If two capabilities need each other, move the shared semantic contract to the proper lower-level owner or introduce an explicit integration contract.
- Do not introduce a module solely to achieve a four-layer naming pattern. Split only when ownership, independent reuse, lifecycle, or dependency direction materially benefits.

## Planned boundaries — not yet modules

The following are candidate capabilities, not existing Maven modules. Do not add them until their domain ownership, public contracts, persistence needs, and reuse case are justified:

- Research collections and research workflow.
- Timeline and comparative historical query projections.
- Search and retrieval adapters.
- Historical geography and map projections.
- External archive/source ingestion connectors.
- Transport/API integration and host runtime wiring.

These capabilities should consume canonical records and projections. They must not introduce competing event, entity, source, claim, or evidence stores.


## Historical knowledge versus operational records

The detailed contract is [Historical knowledge and operational audit boundary](HISTORICAL-KNOWLEDGE-AUDIT-BOUNDARY.md). The ownership summary is:

| Record class | Canonical owner | History responsibility |
|---|---|---|
| Historical events and periods | `events` | Own historical occurrence/period semantics, attribution, chronology, revisions, and relationships. |
| Operational audit records | Shared Numou audit/security capability and owning service | Do not duplicate the audit journal, access logs, retention, or audit authorization. Reference only when specifically relevant and authorized. |
| Domain integration events | Producing domain plus shared event/outbox infrastructure | Optional consumer through an explicit versioned ingestion adapter; never own producer state or publish producer events. |
| Workflow execution records | Gamelan / workflow capability | Reference selected outcomes when useful; do not duplicate workflow execution journals. |

No current History module is a generic audit, event-bus, event-store, or workflow module. An ingestion adapter is a future boundary, not permission to add a broker dependency to domain modules. Operational material may become historical source/evidence or a historical event assertion only through an explicit use case with provenance, temporal semantics, tenant authorization, data minimization, idempotency, correction, and retention rules.

## Change checklist

For every module or ownership change:

1. Update this catalog and the root Maven reactor (and nested reactor where applicable).
2. Record the module's single responsibility, owned concepts, public contracts, and allowed dependencies.
3. Check dependency direction and detect cycles; adapters must remain at the outer boundary.
4. Reuse existing Numou capabilities before adding local abstractions for identity, tenant, Geo, documents, money, workflow, audit, or observability.
5. Add architecture tests or build checks where practical to enforce forbidden dependencies.
6. Preserve database ownership, append-only history, tenant isolation, and migration compatibility.
7. Update README and relevant architecture contracts only when externally meaningful behavior or semantics change.
8. Run the affected module tests and the root reactor verification; report unavailable Docker-backed tests explicitly rather than treating skipped tests as passed.
