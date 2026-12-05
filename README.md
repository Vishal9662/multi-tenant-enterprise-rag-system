# VHG Intelligence — Multi-Tenant Enterprise RAG Platform

**A secure, scalable, production-oriented Retrieval-Augmented Generation (RAG) platform for enterprise knowledge systems.**

VHG Intelligence explores how organizations can securely ingest, manage, and query their own knowledge through AI, with an architectural focus on tenant isolation, asynchronous processing, reliability, and independent scalability.

> **Architecture status:** The diagrams describe the intended target architecture. Specific capabilities and production guarantees should be considered implemented only when supported by code, tests, and deployment evidence.

## Vision

Build an enterprise knowledge platform that transforms internal documents into accessible, context-aware AI experiences while preserving strict boundaries between organizations.

## Purpose and Goals

VHG Intelligence aims to demonstrate the engineering principles behind enterprise RAG beyond a basic chatbot:

- Tenant isolation enforced across document processing, storage, and retrieval.
- Asynchronous document ingestion that decouples uploads from processing.
- Context-grounded answers with relevant source attribution.
- Independent scaling of ingestion workloads and query services.
- Resilient processing with idempotency, retries, and failure handling.
- Observable, measurable, and extensible architecture.

## Architecture at a Glance
![vhg-architecture-overview.png](../../vhg-architecture-overview.png)
VHG Intelligence architecture overview

The target design uses independently deployable services for distinct responsibilities. Kafka decouples document ingestion from processing, while the query path remains synchronous to support low-latency interactions.

```mermaid
flowchart TB
    Client[Client Applications] --> Gateway[API Gateway]
    Gateway --> Ingestion[Ingestion Service]
    Gateway --> RAG[RAG Query Service]
    Ingestion --> Objects[(S3-compatible Object Storage)]
    Ingestion --> Kafka[(Apache Kafka)]
    Kafka --> Workers[Document Processing Workers]
    Workers --> Objects
    Workers --> DB[(PostgreSQL + pgvector)]
    RAG --> DB
    RAG --> Embed[Embedding Model]
    RAG --> LLM[LLM Provider]
```

## Technology Stack

| Technology | Responsibility |
|---|---|
| Java 21 | Core application development |
| Spring Boot | Application framework for services |
| Spring Cloud Gateway | API routing and entry point |
| Apache Kafka | Asynchronous event streaming and workload decoupling |
| PostgreSQL | Relational persistence and document metadata |
| pgvector | Vector storage and similarity search |
| SeaweedFS (local) | S3-compatible storage for original document files |
| AWS SDK for Java 2.x | S3 client boundary, configurable for SeaweedFS or hosted S3 |
| Embedding model | Hosted Voyage AI `voyage-4` (1024D); local BGE-M3 remains an opt-in Compose profile |
| LLM provider | Generate answers from retrieved context |
| Docker | Containerized development and deployment |
| Observability tooling | Logs, metrics, traces, and operational visibility |

The exact embedding model, LLM provider, and supporting infrastructure may vary by deployment and implementation needs.

## Key Architectural Decisions

### 1. Microservices with explicit responsibilities

- **API Gateway:** Entry point and request routing.
- **Ingestion Service:** Document submission and ingestion coordination.
- **Document Processing Workers:** Parsing, chunking, embedding, and persistence.
- **RAG Query Service:** Retrieval orchestration and answer generation.

Services should be separated where independent deployment, scaling, or ownership justifies the operational cost. Microservices alone do not guarantee scalability or reliability.

### 2. Asynchronous ingestion with Kafka

Document processing can be expensive and variable in duration. Kafka buffers ingestion events and decouples client-facing APIs from background processing.

Production considerations include idempotent consumers, bounded retries, dead-letter handling, event versioning, consumer log monitoring, and reliable event publication. An outbox pattern can help address consistency between database writes and event publication.

### 3. Tenant isolation as a security boundary

Tenant identity must be validated and enforced server-side. Documents, chunks, processing events, and retrieval operations must remain associated with an authorized tenant. Similarity searches must apply tenant scope before returning candidate content.

Database-level protections, such as PostgreSQL row-level security, may provide defense in depth where appropriate. Gateway checks alone are not sufficient; downstream services must also enforce access boundaries.

### 4. Retrieval-Augmented Generation

The query workflow embeds the question, retrieves relevant tenant-authorized chunks, builds context, and asks an LLM to generate a grounded response. Source references and retrieval quality should be treated as explicit concerns rather than assumed properties of an LLM response.

### 5. Reliability and observability

The target design accounts for model-provider errors, database interruptions, duplicate events, and failed document processing through timeouts, bounded retries, backpressure, idempotency, and diagnosable failure states.

Useful operational signals include ingestion duration, Kafka consumer lag, processing failures, retrieval latency, LLM latency, and retrieval/answer quality metrics.

## Sequence Diagrams

### Document Ingestion — Asynchronous

```mermaid
sequenceDiagram
    actor Client
    participant Gateway as API Gateway
    participant Ingestion as Ingestion Service
    participant Store as S3-compatible Object Storage
    participant DB as PostgreSQL
    participant Kafka
    participant Worker as Processing Worker

    Client->>Gateway: Submit document
    Gateway->>Ingestion: Forward authorized request
    Ingestion->>DB: Create tenant-scoped UPLOADING metadata
    Ingestion->>Store: Store original using generated tenant/document key
    Ingestion->>DB: Mark document STORED
    Ingestion->>Kafka: Publish ingestion event
    Ingestion-->>Client: Accepted + processing ID
    Kafka->>Worker: Deliver event
    Worker->>Worker: Parse and chunk document
    Worker->>Worker: Generate embeddings
    Worker->>DB: Persist chunks and vectors
    Worker->>DB: Update processing status
```

The upload endpoint stores the original file and metadata, then reports `STORED`. The status change
and `DOCUMENT_STORED` outbox event commit together. A scheduled relay publishes versioned events to
Kafka with at-least-once delivery. The separate ingestion worker consumes those events, extracts
text, chunks it, obtains 1024D Voyage `voyage-4` embeddings (key from `VHG_EMBEDDING_API_KEY`), and writes chunks under
tenant RLS before marking documents `READY`. Processing is idempotent because events can be
redelivered.

### RAG Query — Synchronous

```mermaid
sequenceDiagram
    actor Client
    participant Gateway as API Gateway
    participant RAG as RAG Query Service
    participant Embed as Embedding Model
    participant DB as PostgreSQL + pgvector
    participant LLM as LLM Provider

    Client->>Gateway: Submit question
    Gateway->>RAG: Forward authenticated request
    RAG->>Embed: Generate query embedding
    Embed-->>RAG: Query vector
    RAG->>DB: Tenant-scoped similarity search
    DB-->>RAG: Relevant authorized chunks
    RAG->>LLM: Question + retrieved context
    LLM-->>RAG: Generated answer
    RAG-->>Gateway: Answer + source references
    Gateway-->>Client: Response
```

The query path remains synchronous for interactive latency; asynchronous messaging is primarily used for ingestion and other background workloads.

## Security and Governance

- Authentication and authorization at appropriate service boundaries.
- Server-validated tenant identity and tenant-aware access control.
- Tenant-scoped retrieval and vector searches.
- Secure secrets management and encrypted communication.
- Auditability for sensitive operations.
- Careful handling of prompt injection and untrusted document content.

## Scalability and Quality Attributes

The architecture is intended to support independent worker scaling, Kafka backlog monitoring, database and vector-index optimization, structured logs, distributed tracing, and retrieval evaluation. These qualities must be validated through tests and measurements rather than inferred from technology choices.

## Architectural Principles

- **Security by design:** Tenant isolation is a system-wide invariant.
- **Asynchronous where appropriate:** Long-running work is decoupled from client requests.
- **Clear service boundaries:** Responsibilities and data access are explicit.
- **Failure-aware engineering:** Dependencies can fail; recovery behavior is designed.
- **Observable behavior:** Critical workflows are measurable and diagnosable.
- **Evidence-driven optimization:** Performance and retrieval quality are tested.
- **Documented trade-offs:** Decisions include rationale and consequences.

---

**VHG Intelligence** — Engineering enterprise knowledge systems with secure multi-tenancy, distributed processing, and reliable AI retrieval.
