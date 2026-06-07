package com.crediteval.ledger.store;

import java.io.Serializable;
import java.time.LocalDate;
import java.util.Objects;
import java.util.UUID;

/**
 * Composite primary key for {@link DecisionEntity}.
 *
 * Declarative range partitioning in Postgres requires the partition key
 * ({@code partitionDate}) to be part of the primary key, so the ledger's surrogate
 * {@code id} is paired with the partition date.
 */
public class DecisionId implements Serializable {

    private UUID id;
    private LocalDate partitionDate;

    public DecisionId() {
    }

    public DecisionId(UUID id, LocalDate partitionDate) {
        this.id = id;
        this.partitionDate = partitionDate;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof DecisionId that)) return false;
        return Objects.equals(id, that.id) && Objects.equals(partitionDate, that.partitionDate);
    }

    @Override
    public int hashCode() {
        return Objects.hash(id, partitionDate);
    }
}
