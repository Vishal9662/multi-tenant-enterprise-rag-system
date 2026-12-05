import logging
import os
from contextlib import asynccontextmanager

import numpy as np
from fastapi import FastAPI, Header, HTTPException
from pydantic import BaseModel, Field, field_validator

logging.basicConfig(level=os.getenv("LOG_LEVEL", "INFO"))
logger = logging.getLogger("vhg.embedding")
MODEL_ID = os.getenv("EMBEDDING_MODEL_ID", "BAAI/bge-m3")
MODEL_REVISION = os.getenv("EMBEDDING_MODEL_REVISION", "5617a9f61b028005a4858fdac845db406aefb181")
VECTOR_DIMENSIONS = 1024

model = None


@asynccontextmanager
async def lifespan(app):
    global model
    from FlagEmbedding import BGEM3FlagModel
    from huggingface_hub import snapshot_download

    model_path = snapshot_download(repo_id=MODEL_ID, revision=MODEL_REVISION)
    model = BGEM3FlagModel(model_path, use_fp16=False, devices=["cpu"])
    logger.info("Embedding model ready: model=%s revision=%s dimensions=%d device=cpu",
                MODEL_ID, MODEL_REVISION, VECTOR_DIMENSIONS)
    yield


app = FastAPI(title="VHG BGE-M3 Embedding Service", docs_url=None, redoc_url=None, lifespan=lifespan)


class EmbedRequest(BaseModel):
    texts: list[str] = Field(min_length=1, max_length=16)

    @field_validator("texts")
    @classmethod
    def validate_texts(cls, values):
        if any(not text.strip() or len(text) > 30000 for text in values):
            raise ValueError("Each text must be non-empty and at most 30000 characters")
        return values


class EmbedResponse(BaseModel):
    model: str
    dimensions: int
    embeddings: list[list[float]]


@app.get("/health")
def health():
    return {"status": "UP", "model": MODEL_ID, "revision": MODEL_REVISION,
            "dimensions": VECTOR_DIMENSIONS, "loaded": model is not None}


@app.post("/embed", response_model=EmbedResponse)
def embed(request: EmbedRequest,
          x_tenant_id: str | None = Header(default=None),
          x_document_id: str | None = Header(default=None)):
    if model is None:
        raise HTTPException(status_code=503, detail="Embedding model is not ready")
    logger.info("Embedding request: tenantId=%s documentId=%s textCount=%d",
                x_tenant_id or "-", x_document_id or "-", len(request.texts))
    try:
        output = model.encode(
            request.texts,
            batch_size=min(len(request.texts), 16),
            max_length=8192,
            return_dense=True,
            return_sparse=False,
            return_colbert_vecs=False,
        )["dense_vecs"]
        vectors = np.asarray(output, dtype=np.float32)
        if vectors.shape != (len(request.texts), VECTOR_DIMENSIONS):
            raise ValueError(f"Unexpected embedding shape: {vectors.shape}")
        logger.info("Embedding request completed: tenantId=%s documentId=%s vectorCount=%d dimensions=%d",
                    x_tenant_id or "-", x_document_id or "-", len(vectors), VECTOR_DIMENSIONS)
        return EmbedResponse(model=MODEL_ID, dimensions=VECTOR_DIMENSIONS,
                             embeddings=vectors.tolist())
    except Exception as exc:
        logger.exception("Embedding request failed: tenantId=%s documentId=%s textCount=%d",
                         x_tenant_id or "-", x_document_id or "-", len(request.texts))
        raise HTTPException(status_code=502, detail="Embedding inference failed") from exc
