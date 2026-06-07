package com.crediteval.ledger.store;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface DecisionRepository extends JpaRepository<DecisionEntity, DecisionId> {
    Optional<DecisionEntity> findByDecisionId(String decisionId);
    boolean existsByDecisionId(String decisionId);
}
