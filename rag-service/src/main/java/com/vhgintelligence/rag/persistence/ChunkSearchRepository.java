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
                                       List<Double> embedding, int limit,
                                       List<String> allowedRoles) {
        if (allowedRoles == null || allowedRoles.isEmpty()) {
            return List.of();
        }
        String vector = toVectorLiteral(embedding);
        String placeholders = String.join(",", allowedRoles.stream().map(r -> "?").toList());
        Object[] args = new Object[5 + allowedRoles.size()];
        args[0] = vector;
        args[1] = tenantId;
        args[2] = tenantId;
        for (int i = 0; i < allowedRoles.size(); i++) args[3 + i] = allowedRoles.get(i);
        args[3 + allowedRoles.size()] = vector;
        args[4 + allowedRoles.size()] = limit;
        return jdbc.query("""
                select c.document_id, d.filename, c.chunk_index, c.content,
                       (1 - (c.embedding <=> ?::vector))::double precision as relevance
                  from chunks c
                  join documents d on d.tenant_id = c.tenant_id and d.id = c.document_id
                 where c.tenant_id = ? and c.embedding is not null and d.status = 'READY'
                   and exists (
                       select 1 from document_audience_roles dar
                       join tenant_roles r on r.id = dar.role_id and r.tenant_id = dar.tenant_id
                      where dar.tenant_id = ? and dar.document_id = d.id and r.name in (%s))
                 order by c.embedding <=> ?::vector
                 limit ?
                """.formatted(placeholders), ROW_MAPPER, args);
    }

    private String toVectorLiteral(List<Double> values) {
        if (values.isEmpty() || values.stream().anyMatch(value -> value == null || !Double.isFinite(value))) {
            throw new IllegalArgumentException("Query embedding must contain finite values");
        }
        return values.toString();
    }
}
