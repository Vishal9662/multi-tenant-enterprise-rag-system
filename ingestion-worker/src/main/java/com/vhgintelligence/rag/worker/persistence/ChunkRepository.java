package com.vhgintelligence.rag.worker.persistence;

import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.List;
import java.util.UUID;
import java.nio.charset.StandardCharsets;
import org.springframework.jdbc.core.BatchPreparedStatementSetter;
import org.springframework.jdbc.core.JdbcOperations;
import org.springframework.stereotype.Repository;

@Repository
public class ChunkRepository {

    public void insertAll(JdbcOperations jdbc, UUID tenantId, UUID documentId,
                          long processingGeneration, String embeddingProvider,
                          String embeddingModel, String embeddingVersion, int embeddingDimension,
                          List<DocumentChunk> chunks) {
        jdbc.batchUpdate("""
                insert into chunks (id, tenant_id, document_id, chunk_index, content, token_count,
                                    embedding, processing_generation, embedding_provider,
                                    embedding_model, embedding_version, embedding_dimension)
                values (?, ?, ?, ?, ?, ?, ?::vector, ?, ?, ?, ?, ?)
                """, new BatchPreparedStatementSetter() {
            @Override
            public void setValues(PreparedStatement statement, int index) throws SQLException {
                DocumentChunk chunk = chunks.get(index);
                statement.setObject(1, deterministicChunkId(tenantId, documentId, index));
                statement.setObject(2, tenantId);
                statement.setObject(3, documentId);
                statement.setInt(4, index);
                statement.setString(5, chunk.content());
                statement.setInt(6, chunk.tokenCount());
                statement.setString(7, toVectorLiteral(chunk.embedding()));
                statement.setLong(8, processingGeneration);
                statement.setString(9, embeddingProvider);
                statement.setString(10, embeddingModel);
                statement.setString(11, embeddingVersion);
                statement.setInt(12, embeddingDimension);
            }

            @Override
            public int getBatchSize() {
                return chunks.size();
            }
        });
    }

    static UUID deterministicChunkId(UUID tenantId, UUID documentId, int chunkIndex) {
        String identity = tenantId + ":" + documentId + ":" + chunkIndex;
        return UUID.nameUUIDFromBytes(identity.getBytes(StandardCharsets.UTF_8));
    }

    private String toVectorLiteral(List<Double> vector) {
        StringBuilder literal = new StringBuilder("[");
        for (int index = 0; index < vector.size(); index++) {
            if (index > 0) {
                literal.append(',');
            }
            literal.append(vector.get(index));
        }
        return literal.append(']').toString();
    }

    public record DocumentChunk(String content, int tokenCount, List<Double> embedding) {
    }
}
