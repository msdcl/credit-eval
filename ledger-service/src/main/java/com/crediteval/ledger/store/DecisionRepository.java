package com.crediteval.ledger.store;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

public interface DecisionRepository extends JpaRepository<DecisionEntity, UUID> {
    Optional<DecisionEntity> findByDecisionId(String decisionId);
    boolean existsByDecisionId(String decisionId);
}
