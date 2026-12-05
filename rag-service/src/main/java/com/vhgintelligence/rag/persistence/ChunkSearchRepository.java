package com.vhgintelligence.rag.persistence;

import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcOperations;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

@Repository
public class ChunkSearchRepository {

    private static final RowMapper<RetrievedChunk> ROW_MAPPER = (rs, rowNum) ->
            new RetrievedChunk(rs.getObject("document_id", UUID.class),
                    rs.getString("filename"), rs.getInt("chunk_index"),
                    rs.getString("content"), rs.getDouble("relevance"));

    public List<RetrievedChunk> search(JdbcOperations jdbc, UUID tenantId,
                                       List<Double> embedding, int limit) {
        String vector = toVectorLiteral(embedding);
        return jdbc.query("""
                select c.document_id, d.filename, c.chunk_index, c.content,
                       (1 - (c.embedding <=> ?::vector))::double precision as relevance
                  from chunks c
                  join documents d on d.tenant_id = c.tenant_id and d.id = c.document_id
                 where c.tenant_id = ? and c.embedding is not null and d.status = 'READY'
                 order by c.embedding <=> ?::vector
                 limit ?
                """, ROW_MAPPER, vector, tenantId, vector, limit);
    }

    private String toVectorLiteral(List<Double> values) {
        if (values.isEmpty() || values.stream().anyMatch(value -> value == null || !Double.isFinite(value))) {
            throw new IllegalArgumentException("Query embedding must contain finite values");
        }
        return values.toString();
    }
}
