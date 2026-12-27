# Historical knowledge and operational audit boundary

## Purpose

This contract defines what belongs in Numou History and what remains owned by operational Numou capabilities. It prevents History from becoming a generic audit platform, event bus, event store, workflow journal, or security logging system.

The boundary is semantic, not based on the word "event". A historical event, an operational audit record, a domain integration event, and a workflow execution record are different artifacts even when they describe the same real-world action.

## 1. Four distinct record classes

| Record class | Meaning | Canonical owner | History treatment |
|---|---|---|---|
| Historical event | An attributed assertion that an occurrence, state, or period existed in the historical world. It may be disputed, approximate, revised, or supported by multiple sources. | `numou-history/events` | Canonical historical domain record. |
| Operational audit record | Evidence that an actor or system performed or attempted an operation against a platform resource, including outcome and authorization context. | Shared Numou audit capability / owning platform security boundary | Not re-owned or copied wholesale. History may reference an authorized audit record when it is itself relevant historical evidence. |
| Domain integration event | A versioned notification that an owning domain committed a business state transition for other systems to consume. | Producing domain module and its event/outbox infrastructure | May be consumed through an explicit, versioned ingestion contract; never becomes the canonical owner of the producing domain state. |
| Workflow execution record | A durable record of workflow instance state, task attempts, retries, timers, and execution outcomes. | Gamelan / workflow capability | Not reimplemented. History may reference an execution or ingest a selected outcome as historical material when there is a defined use case. |

A database row, message, or API payload is not a historical event merely because it contains a timestamp or an event-like name.

## 2. Ownership rules

### Historical event ownership

The History `events` capability owns historical event and period semantics:

- What occurrence or period is being asserted.
- Its historical subject, participants, place, and relationships.
- Valid-time expressions and chronology precision.
- Attribution and links to claims, sources, and evidence.
- Historical revisions and competing interpretations.

A historical event is not a command log. It does not prove that a platform operation occurred merely because an application emitted a message.

### Operational audit ownership

The shared audit/security capability and the owning operational service retain responsibility for:

- Actor and service-principal activity.
- Authentication and authorization decisions.
- Resource access and administrative actions.
- Command attempts, outcomes, and failure reasons.
- Security-relevant metadata and tamper-evident retention.
- Audit access controls, retention schedules, legal holds, and export.

History must not create a competing `audit_event`, `activity_log`, or generic append-only action journal to store these records. Do not copy raw audit payloads into historical event tables as a shortcut.

### Domain integration event ownership

The producing domain remains authoritative for its business state and event semantics. It is responsible for:

- Defining the event as part of its public integration contract.
- Assigning stable event identity and schema version.
- Publishing only committed transitions.
- Capturing publication intent atomically with the owning state change (normally a transactional outbox).
- Defining delivery guarantees, replay, compatibility, and deprecation policy.
- Enforcing tenant scope and classifying data before publication.

History is a consumer, not the producer or broker of these events. It must not require producers to depend on History.

### Workflow ownership

Workflow definitions, orchestration state, task attempts, retries, timers, and execution logs remain with Gamelan or the designated workflow platform. History may retain a reference to a workflow execution or a deliberately curated outcome, but it must not duplicate the workflow journal.

## 3. When operational information may become historical knowledge

An operational record may be relevant to historical research, institutional memory, or a historical timeline. That does not change its canonical owner.

Promote or ingest it only through an explicit use case that answers all of the following:

1. **Historical relevance:** What historical question or timeline does this material support?
2. **Authority:** Which system remains the canonical source of the original record?
3. **Attribution:** Which actor, organization, system, or source is responsible for the assertion?
4. **Temporal meaning:** Which timestamp means occurrence/effective time, observation time, record time, and publication time? Do not collapse them.
5. **Evidence:** Is the original record, immutable revision, document, or source locator retained and referenceable?
6. **Authorization:** Is the tenant, actor, and intended audience allowed to access the material in History?
7. **Data minimization:** Are secrets, credentials, session tokens, unnecessary personal data, and unrelated payload fields excluded?
8. **Correction:** How are source corrections, revocations, deletions, and retractions represented without silently rewriting historical provenance?
9. **Retention:** Which owner controls retention, legal hold, archival preservation, and erasure obligations?
10. **Idempotency:** Can the same source record be delivered repeatedly without creating duplicate historical records?

A selected operational record may be represented as a source artifact, a claim with provenance, or a historical event assertion depending on its semantics. It must not be copied blindly into the event aggregate.

## 4. Ingestion contract

Any future operational/domain-event ingestion adapter must be an outer-boundary adapter. Do not add a generic event-bus dependency to chronology, events, entities, source-domain, or graph domain contracts.

The ingestion boundary must preserve at least:

| Field | Requirement |
|---|---|
| Producer identity | Stable identifier for the owning service/domain. |
| Source record identity | Stable identifier in the producer's namespace. |
| Event type and schema version | Explicit, versioned contract; unknown versions fail closed or enter quarantine. |
| Tenant scope | Resolved and validated from trusted producer envelope/transport identity; never accepted from an end-user History query payload. |
| Occurred/effective time | Optional and explicitly typed; never inferred from delivery time. |
| Observed time | When the producer or observer observed the occurrence, if known. |
| Produced/recorded time | Producer-side record time, preserved separately from History receipt time. |
| Received time | Assigned by History infrastructure at ingestion. |
| Attribution | Actor/service-principal reference where permitted; do not copy authentication secrets. |
| Payload classification | Data classification and field allowlist suitable for historical retention. |
| Provenance reference | Stable pointer to the canonical source record/revision or archival artifact. |
| Idempotency key | Deterministic producer-scoped identity, protected by a uniqueness constraint. |
| Correction/retraction reference | Explicit reference to the prior source record and correction semantics, where supported. |

The adapter must:

- Authenticate the producer and validate its authority to publish the event type for the tenant.
- Validate schema version and payload size before persistence.
- Apply an allowlist/transform rather than persisting arbitrary producer payloads.
- Enforce tenant-scoped idempotency using producer identity + source record identity (and event identity when one source record can produce multiple distinct facts).
- Persist receipt/deduplication state atomically with the accepted ingestion result.
- Quarantine malformed, unauthorized, unsupported, or ambiguous records with bounded metadata and an attributable reason; do not partially publish them.
- Preserve original source identity and exact source revision references.
- Expose retry/replay as an authorized, audited operation; replay must preserve original identity and be safe under duplicate delivery.
- Apply backpressure and bounded retry; never require synchronous availability of History for the producer's business transaction.
- Avoid making a broker offset, delivery timestamp, or History receipt timestamp a substitute for source occurrence time.

A future ingestion module is not authorized by this document alone. Define its SPI, storage, threat model, and use cases before implementation.

## 5. Corrections, deletion, and retention

- The producer remains authoritative for corrections to its operational record. History records a correction/retraction reference or a new attributed assertion; it does not silently rewrite the imported evidence.
- A historical interpretation may be superseded while the original claim, source revision, and editorial decision remain traceable.
- A privacy deletion or legal restriction must follow the owning data controller's policy and applicable law. Append-only does not mean retaining unlawfully or indefinitely; use approved redaction/tombstone/cryptographic-erasure strategies without fabricating a surviving claim of availability.
- Retention policy for operational audit records remains with the audit/security owner. History must not extend or shorten that policy by making an unreviewed copy.
- Historical archival preservation is a separate policy with explicit authority, access scope, licensing, and legal-hold semantics.
- Never store credentials, access tokens, secret keys, session cookies, or raw authentication material in historical records, evidence excerpts, logs, or projection events.

## 6. Security and tenant isolation

- Tenant identity and producer authority come from trusted runtime authentication and service identity, not arbitrary message fields alone.
- Validate that the producer is authorized for the tenant and event namespace before accepting a record.
- Apply authorization to ingestion, discovery, query, export, replay, and correction paths.
- Do not expose inaccessible source record existence, event counts, identifiers, or quarantine details across tenant boundaries.
- Keep operational audit access separate from historical research access; a user who can research a historical event does not automatically gain access to the original operational audit record.
- Store references to protected source records where possible and resolve them through the source owner's authorization boundary.
- Keep access decisions and administrative replay/reprocessing audit trails in the shared audit/security capability, not in a new History-local audit subsystem.

## 7. Dependency and integration direction

The dependency direction is:

```text
Producing domain
  ├── owns business state and domain semantics
  └── publishes versioned integration event
        └── shared event transport / outbox infrastructure
              └── History ingestion adapter (optional)
                    ├── validates producer, tenant, schema and policy
                    ├── deduplicates and records ingestion receipt
                    └── invokes History application contracts
                          ├── events / entities (canonical historical models)
                          └── source (claims, evidence and provenance)

Shared audit/security capability
  └── owns operational audit records and their retention/access policy

Gamelan / workflow capability
  └── owns workflow definitions, execution state and task journal
```

Rules:

- Producers must not depend on History APIs, persistence modules, or database schemas.
- History domain modules must not depend on message brokers, audit adapters, workflow engines, or producer-specific SDKs.
- History ingestion adapters depend inward on History application/domain contracts and outward on shared transport contracts.
- History must not query another service's private database or consume its internal tables as an integration mechanism.
- Cross-domain references use stable public identifiers and versioned contracts.
- Avoid a History-local generic event store, event bus, audit module, or workflow engine.
- If integration requires a shared event envelope, that contract belongs to shared Numou event infrastructure, not to History.

## 8. Required tests and operational controls

| Area | Required verification |
|---|---|
| Semantic classification | Historical event, operational audit record, domain integration event, and workflow record cannot be confused by timestamp/name alone. |
| Producer authentication | Untrusted producer, revoked producer, and unauthorized tenant are rejected. |
| Schema evolution | Supported version accepted; unknown/incompatible version quarantined without partial writes. |
| Idempotency | Duplicate and out-of-order delivery do not create duplicate historical records. |
| Atomic receipt | Accepted ingestion result and deduplication key commit atomically. |
| Time semantics | Occurrence, observation, producer record, History receipt, and publication times remain distinct. |
| Provenance | Every imported assertion resolves to an authorized producer record/revision or source artifact. |
| Data minimization | Secret and disallowed fields are rejected or removed before durable storage. |
| Authorization | Tenant isolation applies to ingest, query, export, quarantine inspection, and replay. |
| Corrections | Retraction and correction preserve attribution and prior provenance without silently rewriting the source. |
| Resilience | Retry, replay, backpressure, producer outage, and History outage do not corrupt producer transactions. |
| Retention | Audit retention remains producer/audit-owner controlled; History archival policy is explicit and independently tested. |

Do not claim production readiness for an ingestion connector until database-backed idempotency, tenant authorization, replay fencing, retention, and failure recovery are tested against the actual adapters and runtime.
