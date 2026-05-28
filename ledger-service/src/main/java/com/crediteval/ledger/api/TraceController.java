package com.crediteval.ledger.api;

import com.crediteval.ledger.store.DecisionStore;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class TraceController {

    private final DecisionStore store;

    public TraceController(DecisionStore store) {
        this.store = store;
    }

    @GetMapping("/decisions/{decisionId}/trace")
    public ResponseEntity<String> trace(@PathVariable String decisionId) {
        return store.findTrace(decisionId)
                .map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.notFound().build());
    }
}
