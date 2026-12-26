# VHG Intelligence — Multi-Tenant Knowledge Platform

VHG Intelligence helps organizations turn internal documents into trusted, role-aware knowledge. Employees can find the material they are allowed to see and ask questions in natural language, with answers linked to their source documents.

The product is being developed as a secure workspace for multiple organizations. Each organization manages its own knowledge, while platform administrators handle tenant onboarding and lifecycle.

## Product experience

The Angular application currently includes:

- OIDC sign-in through the VHG gateway, with server-managed browser sessions.
- A workspace overview and tenant selector for users with multiple active memberships.
- Tenant onboarding for platform admins, including initial roles and an invitation for the first tenant admin.
- Member and role administration for platform admins and tenant admins.
- A document library for listing, uploading, and deleting documents, with explicit role audiences and processing status.
- Single-turn chat with numbered source excerpts, loading/error states, and tenant-scoped access.

Chat messages remain in browser memory for the current page and are cleared when the active tenant changes; conversation history and streaming are not implemented. Platform-admin suspend, restore, and offboard screens are also still in development. The local invitation email flow has been verified with Mailpit; production email requires a configured SMTP provider and verified sender domain.

## Product capabilities

- **Private organization workspaces:** Tenant identity is derived from validated authentication, and tenant data is isolated in storage and retrieval.
- **Role-aware knowledge:** Documents carry an explicit audience of tenant roles. Document APIs and chat retrieval enforce those grants.
- **Traceable answers:** Chat searches authorized document chunks and returns source references with generated answers.
- **Document lifecycle:** Uploads move through asynchronous extraction, chunking, embedding, and readiness states. Users can monitor status and remove documents.
- **Tenant administration:** The UI supports tenant creation with initial roles and admin invitation, plus member and role management. Backend suspend, restore, audit, and offboarding/purge workflows exist; their platform-admin UI screens remain in progress.
- **Operational controls:** Processing uses retries, leases, dead-letter routing, and metrics to make failures observable and recoverable.

## Vision

Make organizational knowledge accessible at the moment people need it while preserving the ownership, permissions, and context that make it trustworthy.

## Architecture

```mermaid
flowchart LR
    Client[Web or API client] --> Gateway[API Gateway]
    Gateway <--> Auth[Auth Service\nOIDC and tenant identity]
    Gateway --> Redis[(Redis BFF sessions)]
    Gateway --> Service[RAG Service]
    Auth --> AuthDB[(PostgreSQL auth schema)]
    Service --> DB[(PostgreSQL + pgvector)]
    Service --> Objects[(S3-compatible object storage)]
    Service --> Outbox[Transactional outbox]
    Outbox --> Kafka[(Apache Kafka)]
    Kafka --> Worker[Ingestion Worker]
    Worker --> Objects
    Worker --> Voyage[Voyage AI embeddings]
    Worker --> DB
    Service --> Voyage
    Service --> Groq[Groq chat completions]
```

The `rag-service` owns authenticated APIs, tenant and document lifecycle, authorization, chat orchestration, and retrieval. It records document metadata and an outbox event transactionally. A relay publishes versioned events to Kafka, where the separate `ingestion-worker` processes documents and persists vectors. Chat uses the same tenant- and role-scoped database to retrieve source material before generating an answer.

## Sequence diagrams

### Request security and tenant authorization

```mermaid
sequenceDiagram
    actor User
    participant Gateway as API Gateway
    participant Service as RAG Service
    participant Registry as Tenant registry
    participant DB as PostgreSQL with RLS

    User->>Gateway: API request + HttpOnly session cookie
    Gateway->>Gateway: Resolve BFF session and access token
    Gateway->>Gateway: Validate token signature and claims
    Note over Gateway: Admin routes also require the configured platform-admin role
    Gateway->>Service: Forward request + access token; remove client tenant header
    Service->>Service: Independently validate bearer token
    Service->>Service: Read tenant_id and tenant_roles from validated token claims
    Service->>Registry: Require tenant status ACTIVE
    Registry-->>Service: Tenant is active
    Service->>DB: Open tenant-scoped transaction
    Note over DB: SET LOCAL app.tenant_id, so RLS limits visible rows
    Service->>DB: Apply claim roles to document-audience checks
    DB-->>Service: Authorized result
    Service-->>Gateway: API response
    Gateway-->>User: Response
```

The gateway and service both verify the JWT. Tenant identity comes from the token rather than a caller-supplied header. Platform-admin operations use their configured token role; tenant content operations also require an active tenant and apply tenant and document-role authorization.

### Document ingestion through the transactional outbox and Kafka

```mermaid
sequenceDiagram
    actor User
    participant Gateway as API Gateway
    participant Service as RAG Service
    participant DB as PostgreSQL
    participant Store as S3-compatible storage
    participant Relay as Outbox relay
    participant Kafka
    participant Worker as Ingestion Worker
    participant Embed as Voyage AI

    User->>Gateway: Upload file + audienceRoles
    Gateway->>Service: Authenticated upload
    Service->>Service: Validate audience roles against the caller's tenant_roles claim
    Service->>DB: Insert UPLOADING metadata and audience role names
    Service->>Store: Save original document
    Service->>DB: Transaction: mark STORED + insert DOCUMENT_STORED outbox event
    Service-->>User: Accepted with document ID and status
    Relay->>DB: Claim pending outbox event
    DB-->>Relay: Versioned event with tenant, document, and event IDs
    Relay->>Kafka: Publish to document-ingestion topic
    Kafka-->>Relay: Publish acknowledged
    Relay->>DB: Mark event published
    Kafka->>Worker: Deliver event
    Worker->>Worker: Validate fields and atomically claim document
    alt Processing succeeds
        Note over Worker: Claim includes fencing token, generation, and expiring lease
        Worker->>Store: Read original document
        Store-->>Worker: Document bytes
        Worker->>Worker: Bounded extraction and chunking
        loop Configured embedding batches
            Worker->>Embed: Embed document chunks
            Embed-->>Worker: Vectors
            Worker->>Worker: Validate count, dimensions, and finite values
        end
        Worker->>DB: Transaction: verify claim, replace chunks, mark READY, clear claim
        DB-->>Worker: Commit
        Worker-->>Kafka: Return successfully and commit the listener record
    else Processing fails
        Worker->>Worker: Classify processing exception
        alt Transient failure and attempts remain
            Worker->>Worker: Retry listener with exponential backoff
            Note over Worker: Successful retry completes and commits the record
        else Permanent failure or retries exhausted
            Worker->>Kafka: Publish event to configured DLT
            Kafka-->>Worker: DLT publish acknowledged
            Worker-->>Kafka: Recovery completes and listener commits the record
        end
    end
```

The outbox keeps the document state change and event creation in one database transaction. If publishing fails, the relay defers the event for another attempt. Worker finalization keeps the previous indexed chunks until the new set and `READY` status commit together.

### Chat and source retrieval

```mermaid
sequenceDiagram
    actor User
    participant Gateway as API Gateway
    participant Service as RAG Service
    participant DB as PostgreSQL + pgvector
    participant Embed as Voyage AI
    participant LLM as Groq Chat Completions

    User->>Gateway: Chat question + HttpOnly session cookie
    Gateway->>Service: Forward authenticated request + access token
    Service->>Service: Read tenant_id and tenant_roles from validated token claims
    Service->>LLM: Start chat turn and determine whether retrieval is needed
    alt Direct response needs no document search
        LLM-->>Service: Direct answer
        Service-->>Gateway: Answer with no document sources
    else Search is required
        LLM-->>Service: Search query
        Service->>Embed: Embed search query
        Embed-->>Service: Query vector
        Service->>DB: Tenant-, role-, and audience-filtered similarity search
        Note over DB: RLS applies tenant scope and the query applies document audience roles
        DB-->>Service: Ranked authorized chunks
        Service->>Service: Select and diversify source chunks
        Service->>LLM: Continue turn with retrieved context
        LLM-->>Service: Grounded answer
        Service-->>Gateway: Answer with source references
    end
    Gateway-->>User: Chat response
```

The query path filters by tenant and the caller's effective roles before selected chunks are sent to the language model. Responses include source document and chunk references for traceability.

## Document and answer flow

1. An authenticated user uploads a document and selects the audience roles that may access it.
2. The service stores the original in S3-compatible storage and saves tenant-scoped metadata in PostgreSQL.
3. The document state and ingestion event are written together; the event relay publishes to Kafka.
4. The worker claims the document, extracts supported content, creates bounded overlapping chunks, and requests embeddings.
5. The worker validates the embedding response and atomically replaces chunks before marking the document ready. Failed processing retains the original and the last successfully indexed chunks.
6. On a chat request, the service reads the caller's tenant and roles from validated token claims, searches only authorized chunks, and returns an answer with source references.

## Security and reliability

- Tenant identity comes from the validated JWT `tenant_id` claim; client-supplied tenant headers are not trusted.
- User identity for tenant membership is matched using the token issuer and subject.
- PostgreSQL RLS is enabled for tenant-owned records. The application database role is separate from the schema-owner role used by Flyway.
- Document audience checks apply to listing, reading, deleting, and retrieval for chat.
- Ingestion uses atomic document claims, processing tokens and generations, expiring leases, and fenced finalization to prevent stale workers from publishing results.
- Chunk replacement and the `READY` transition share one database transaction.
- Event validation separates permanent malformed messages from retryable processing failures; permanent failures are routed to a dead-letter topic.
- Input size, extracted text, chunk counts, embedding batches, provider concurrency, request rate, timeouts, retries, and circuit-breaker behavior are configurable.
- Original document contents and extracted text are excluded from application logs.

## Technology

| Area | Technology |
|---|---|
| Language and runtime | Java 21 |
| Application framework | Spring Boot 4.1.1, Spring Cloud 2025.1.3 |
| API gateway | Spring Cloud Gateway WebFlux |
| Authentication | OIDC/OAuth2 auth service; gateway and APIs validate JWTs |
| Messaging | Apache Kafka with a PostgreSQL transactional outbox |
| Persistence and vector search | PostgreSQL 17, pgvector, Flyway |
| Original document storage | S3 API via AWS SDK for Java 2.x; SeaweedFS locally |
| Document extraction | Apache Tika |
| Embeddings | Voyage AI `voyage-4`, 1024-dimensional vectors |
| Answer generation | Groq Chat Completions API; configurable model |
| Metrics | Micrometer and Prometheus registry |
| Build | Maven multi-module project |

## Local development

Requirements: Java 21, Docker with Compose, and the provider credentials configured in the local environment.

```powershell
Copy-Item .env.example .env
docker compose up -d postgres seaweedfs kafka redis mailpit
.\mvnw.cmd clean verify
```

Start each application in a separate terminal:

```powershell
.\mvnw.cmd -pl auth-service spring-boot:run -Dspring-boot.run.profiles=dev
.\mvnw.cmd -pl rag-service spring-boot:run -Dspring-boot.run.profiles=dev
.\mvnw.cmd -pl rag-gateway spring-boot:run -Dspring-boot.run.profiles=dev
.\mvnw.cmd -pl ingestion-worker spring-boot:run
```

The worker and chat service use Voyage embeddings by default. For Compose, set `VHG_EMBEDDING_API_KEY` and `VHG_GROQ_API_KEY` in `.env`; for Maven-launched applications, set them in the process environment. JWT verification uses the configured issuer JWKS endpoint; the `dev` service profile supports local development configuration.

### Angular UI

After the local auth service, RAG service, and gateway are running, start the UI in another terminal. The development proxy forwards API and OIDC requests to the gateway on port 8080.

```powershell
cd vhg-ui
npm.cmd ci
npm.cmd start
```

Open `http://localhost:4200`. To run the UI component tests and production build:

```powershell
npm.cmd test -- --watch=false
npm.cmd run build
```

## Project layout

```text
vhg-ui/            Angular workspace: login, tenant onboarding, members, documents, and chat
  src/app/components/ Feature-organized standalone Angular components
auth-service/      OIDC login, invitations, tenant memberships, and role administration
rag-gateway/       Authenticated API gateway
rag-service/       Tenant, document, authorization, chat, and retrieval APIs
ingestion-worker/  Asynchronous Kafka document processor
docker-compose.yml Local PostgreSQL, SeaweedFS, Kafka, and worker infrastructure
```

## Build and tests

```powershell
.\mvnw.cmd clean verify
```

The integration tests use Testcontainers and require Docker.

---

**VHG Intelligence** — secure, tenant-aware knowledge access with AI grounded in organizational documents.
