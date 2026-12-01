# 0008 - Local BGE-M3 dense embeddings

- **Status:** Accepted
- **Date:** 2026-11-28
- **Deciders:** Project owner
- **Related:** [0000](0000-architecture-shape.md) · [0001](0001-tenant-isolation-model.md)

## Context

The project needs document and query embeddings for RAG. The current `chunks.embedding` column is
`vector(1536)`, while the user prefers a free Hugging Face model and does not want Ollama. Hosted
Hugging Face inference does not provide a reliable free allowance for free accounts.

## Decision

1. Use the MIT-licensed `BAAI/bge-m3` dense embedding model. Its dense output has 1024 dimensions.
2. Download and run the model locally in a CPU container using the official FlagEmbedding library;
   do not route document text through a hosted inference provider.
3. Change `chunks.embedding` to `vector(1024)` through an additive Flyway migration that fails
   rather than silently discarding any non-null vectors. Re-embed existing rows before retrying the
   migration if the guard finds old vectors.
4. Use the same model for document and query embeddings. Groq is the preferred separate provider
   for future LLM generation.

## Consequences

**Positive**
- No per-token hosted inference bill and document text stays on the local stack.
- BGE-M3 supports multilingual dense retrieval and vectors fit a typed pgvector column.
- Embedding model can be updated locally without changing provider APIs.

**Negative**
- The model weights are about 2.27 GB and CPU inference consumes local memory and compute.
- Hosted inference is not available as a free fallback; local model readiness is a dependency.
- Changing model/dimension in the future requires re-embedding and index rebuild.

## Alternatives considered

| Alternative | Why rejected |
|---|---|
| Hosted Hugging Face Inference Providers | Free accounts currently have no included credits; usage requires paid credits. |
| Gemini free embedding tier | Free-tier prompts may be used to improve Google products; user chose local Hugging Face model. |
| Ollama | User explicitly does not want Ollama. |
| Keep `vector(1536)` | BGE-M3 dense vectors are 1024-dimensional and cannot be inserted into the typed column. |

## Verification

- BGE-M3 model card lists dense dimension 1024 and MIT license.
- Apply V6 on Compose with the existing-vector guard and verify the local model returns 1024 floats.
- Worker integration is implemented. Model image/runtime and V6 migration verification remain pending; tests remain paused under D16.
