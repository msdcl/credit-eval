package com.crediteval.ledger.store;

import jakarta.persistence.*;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/**
 * One recorded underwriting decision in the append-only ledger.
 *
 * The table is range-partitioned by {@code partition_date}; Postgres requires the
 * partition key to be part of the primary key, so the key is the composite
 * {@code (id, partitionDate)} (see {@link DecisionId}). Both are assigned by the
 * application before insert rather than database-generated, which keeps partition
 * routing explicit and avoids generated-value semantics inside a composite key.
 */
@Entity
@Table(name = "decisions")
@IdClass(DecisionId.class)
public class DecisionEntity {

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Id
    @Column(name = "partition_date", nullable = false, updatable = false)
    private LocalDate partitionDate;

    @Column(name = "decision_id", nullable = false)
    private String decisionId;

    @Column(name = "application_id", nullable = false)
    private String applicationId;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "payload", columnDefinition = "jsonb", nullable = false)
    private String payload;

    @Column(name = "received_at", nullable = false)
    private Instant receivedAt = Instant.now();

    public UUID getId() { return id; }
    public void setId(UUID id) { this.id = id; }
    public LocalDate getPartitionDate() { return partitionDate; }
    public void setPartitionDate(LocalDate partitionDate) { this.partitionDate = partitionDate; }
    public String getDecisionId() { return decisionId; }
    public void setDecisionId(String decisionId) { this.decisionId = decisionId; }
    public String getApplicationId() { return applicationId; }
    public void setApplicationId(String applicationId) { this.applicationId = applicationId; }
    public String getPayload() { return payload; }
    public void setPayload(String payload) { this.payload = payload; }
    public Instant getReceivedAt() { return receivedAt; }
    public void setReceivedAt(Instant receivedAt) { this.receivedAt = receivedAt; }
}
